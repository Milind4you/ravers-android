#!/usr/bin/env bash
# Concurrency + commit-time tests. Called by run.sh (needs PGHOST/PGPORT/PGUSER/PGDATABASE and PSQL_BIN).
# Prints "PASS <name>" / "FAIL <name>" lines; exits non-zero on any failure.
set -uo pipefail

PSQL_BIN="${PSQL_BIN:-psql}"
Q=("$PSQL_BIN" -X -q -v ON_ERROR_STOP=1)
QV=("$PSQL_BIN" -X -q -At -v ON_ERROR_STOP=1)
OUT="$(mktemp -d "${TMPDIR:-/tmp}/wallet_conc.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
FAILS=0

ok()  { echo "PASS $1"; }
bad() { echo "FAIL $1"; shift; [ $# -gt 0 ] && printf '      %s\n' "$@"; FAILS=$((FAILS + 1)); }
check() { # check NAME EXPECTED ACTUAL
    if [ "$2" = "$3" ]; then ok "$1"; else bad "$1" "expected: $2" "actual:   $3"; fi
}

STAFF=000000c0-0000-4000-8000-000000000001
PAYER_A=000000c0-0000-4000-8000-0000000000a1
PAYER_B=000000c0-0000-4000-8000-0000000000b1
PAYER_C=000000c0-0000-4000-8000-0000000000c1

"${Q[@]}" <<SQL || { bad "concurrency setup"; exit 1; }
select tst.cfg('redeem_rate_per_min', '100000');
do \$\$
declare e int; e2 int; o uuid; v uuid; v2 uuid; i int;
begin
    perform tst.mk_user('$STAFF', 'conc-staff@test');
    perform tst.mk_user('$PAYER_A', 'conc-a@test');
    perform tst.mk_user('$PAYER_B', 'conc-b@test');
    perform tst.mk_user('$PAYER_C', 'conc-c@test');
    e := tst.mk_event('conc');
    o := tst.mk_org('Conc Org');
    v := tst.mk_vendor(e, o, 'Conc Bar');
    perform tst.mk_staff('$STAFF', e, 'organizer', o);
    for i in 1..20 loop
        perform tst.mk_till('$STAFF', e, v, 'conc-till-' || i);
    end loop;
    -- a second event: one universal balance is spent at both events' tills
    e2 := tst.mk_event('conc-b');
    v2 := tst.mk_vendor(e2, o, 'Conc Bar B');
    perform tst.mk_staff('$STAFF', e2, 'organizer', o);
    for i in 1..5 loop
        perform tst.mk_till('$STAFF', e2, v2, 'conc-tillb-' || i);
    end loop;
    perform tst.mk_key('$PAYER_A', 'conc-key-a');
    perform tst.mk_key('$PAYER_B', 'conc-key-b');
    perform tst.mk_key('$PAYER_C', 'conc-key-c');
    perform tst.eq(tst.topup('$PAYER_A', 1000), 1000::bigint, 'payer A topup');
    perform tst.eq(tst.topup('$PAYER_B', 1000), 1000::bigint, 'payer B topup');
    perform tst.eq(tst.topup('$PAYER_C', 1000), 1000::bigint, 'payer C topup');
end
\$\$;
SQL

EID="$("${QV[@]}" -c "select eid from wallet.events where event_ref = 'conc'")"
TS="$(date +%s)"
kid_of() { "${QV[@]}" -c "select k.kid from wallet.device_keys k join wallet.wallets w on w.id = k.wallet_id where w.user_id = '$1' and k.status = 'active' order by k.kid desc limit 1"; }
wid_of() { "${QV[@]}" -c "select id from wallet.wallets where user_id = '$1'"; }
till_of() { "${QV[@]}" -c "select id from wallet.tills where device_id = 'conc-till-$1'"; }
tillb_of() { "${QV[@]}" -c "select id from wallet.tills where device_id = 'conc-tillb-$1'"; }
bal_of() { "${QV[@]}" -c "select coalesce(sum(remaining), 0) from wallet.lots where wallet_id = '$1' and status = 'open'"; }

# Start every worker at the same instant so they really contend.
GO="$("${QV[@]}" -c "select (clock_timestamp() + interval '2 seconds')::text")"

# redeem_bg OUTFILE TILL KID CTR WID AMOUNT ORDER [QR_EID]  (runs as service_role, like the Edge Functions)
redeem_bg() {
    "${QV[@]}" \
        -c "select pg_sleep(greatest(0, extract(epoch from ('$GO'::timestamptz - clock_timestamp()))))" \
        -c "set role service_role" \
        -c "select public.wallet_svc_redeem('$2', '$STAFF', $3, $4, '$5', ${8:-$EID}, $6, '$7', $TS)" \
        > "$1" 2>&1 &
}

count() { cat "$OUT"/"$1"_*.txt | grep -c "$2" || true; }

# ---------------------------------------------------------------- (a) 50 x 100 against a balance of 1000,
# spread over two events' tills with universal QRs (eid 0)
KID_A="$(kid_of "$PAYER_A")"; WID_A="$(wid_of "$PAYER_A")"
for i in $(seq 1 50); do
    if [ $((i % 2)) -eq 1 ]; then till="$(till_of $(( (i - 1) / 2 % 5 + 1 )))"; else till="$(tillb_of $(( (i - 1) / 2 % 5 + 1 )))"; fi
    redeem_bg "$OUT/a_$i.txt" "$till" "$KID_A" "$i" "$WID_A" 100 "conc-a-order-$i" 0
done
wait
check "(a) 50 parallel redeems: exactly 10 APPROVED" 10 "$(count a '"status": "APPROVED"')"
check "(a) 50 parallel redeems: 40 INSUFFICIENT_BALANCE" 40 "$(count a 'INSUFFICIENT_BALANCE')"
check "(a) no SQL errors" 0 "$(count a 'ERROR')"
check "(a) final balance 0" 0 "$(bal_of "$WID_A")"
check "(a) 10 payment rows, 1000 debited" "10|1000" "$("${QV[@]}" -c "select count(*) || '|' || sum(amount) from wallet.payments where wallet_id = '$WID_A'")"
check "(a) balance_after values are 900..0, each once" "900,800,700,600,500,400,300,200,100,0" \
    "$("${QV[@]}" -c "select string_agg(balance_after::text, ',' order by balance_after desc) from wallet.payments where wallet_id = '$WID_A'")"
check "(a) lots never negative" "0" "$("${QV[@]}" -c "select count(*) from wallet.lots where wallet_id = '$WID_A' and remaining < 0")"
check "(a) lots sum = ledger" "0|0" "$("${QV[@]}" -c "select (select coalesce(sum(remaining), 0) from wallet.lots where wallet_id = '$WID_A' and status = 'open') || '|' || (select coalesce(sum(amount), 0) from wallet.ledger_entries where account_type = 'purse' and account_id = '$WID_A')")"
check "(a) no drift, ledger balanced" "" "$("${QV[@]}" -c "select tst.check_ledger()" 2>&1)"

# ---------------------------------------------------------------- (b) same (kid,ctr) from 20 tills
GO="$("${QV[@]}" -c "select (clock_timestamp() + interval '2 seconds')::text")"
KID_B="$(kid_of "$PAYER_B")"; WID_B="$(wid_of "$PAYER_B")"
for i in $(seq 1 20); do
    redeem_bg "$OUT/b_$i.txt" "$(till_of "$i")" "$KID_B" 7 "$WID_B" 100 "conc-b-order-$i"
done
wait
check "(b) same code at 20 tills: exactly 1 APPROVED" 1 "$(count b '"status": "APPROVED"')"
check "(b) same code at 20 tills: 19 CODE_USED" 19 "$(count b 'CODE_USED')"
check "(b) no SQL errors" 0 "$(count b 'ERROR')"
check "(b) debited once (balance 900)" 900 "$(bal_of "$WID_B")"
check "(b) one payment row" 1 "$("${QV[@]}" -c "select count(*) from wallet.payments where kid = $KID_B and ctr = 7")"
check "(b) no drift, ledger balanced" "" "$("${QV[@]}" -c "select tst.check_ledger()" 2>&1)"

# ---------------------------------------------------------------- (c) 10 identical retries
GO="$("${QV[@]}" -c "select (clock_timestamp() + interval '2 seconds')::text")"
KID_C="$(kid_of "$PAYER_C")"; WID_C="$(wid_of "$PAYER_C")"; TILL_C="$(till_of 1)"
for i in $(seq 1 10); do
    redeem_bg "$OUT/c_$i.txt" "$TILL_C" "$KID_C" 42 "$WID_C" 100 "conc-c-order"
done
wait
check "(c) 10 identical retries: all APPROVED" 10 "$(count c '"status": "APPROVED"')"
check "(c) exactly 1 original (replay false)" 1 "$(count c '"replay": false')"
check "(c) 9 replays (replay true)" 9 "$(count c '"replay": true')"
check "(c) every response reports balance 900" 10 "$(count c '"balance": 900')"
check "(c) no SQL errors" 0 "$(count c 'ERROR')"
check "(c) one debit (balance 900)" 900 "$(bal_of "$WID_C")"
check "(c) one payment row" 1 "$("${QV[@]}" -c "select count(*) from wallet.payments where till_id = '$TILL_C' and order_id = 'conc-c-order'")"
check "(c) no drift, ledger balanced" "" "$("${QV[@]}" -c "select tst.check_ledger()" 2>&1)"

# ---------------------------------------------------------------- (d) one gateway payment id on two orders
PAYER_D=000000c0-0000-4000-8000-0000000000d1
"${Q[@]}" -c "
do \$\$
begin
    perform tst.mk_user('$PAYER_D', 'conc-d@test');
    perform tst.ok(public.wallet_svc_create_topup('$PAYER_D', $EID, 500, 'dummy', 'conc_d_o1'), 'd o1');
    perform tst.ok(public.wallet_svc_create_topup('$PAYER_D', $EID, 500, 'dummy', 'conc_d_o2'), 'd o2');
end
\$\$" > "$OUT/d_setup.txt" 2>&1 || bad "(d) setup" "$(cat "$OUT/d_setup.txt")"
WID_D="$(wid_of "$PAYER_D")"
for round in 1 2 3; do
    GO="$("${QV[@]}" -c "select (clock_timestamp() + interval '1 second')::text")"
    [ "$round" -gt 1 ] && "${QV[@]}" -c "select tst.ok(public.wallet_svc_create_topup('$PAYER_D', $EID, 500, 'dummy', 'conc_d_o1_r$round'), 'd o1 r$round'), tst.ok(public.wallet_svc_create_topup('$PAYER_D', $EID, 500, 'dummy', 'conc_d_o2_r$round'), 'd o2 r$round')" > /dev/null
    sfx=""; [ "$round" -gt 1 ] && sfx="_r$round"
    for o in o1 o2; do
        "${QV[@]}" \
            -c "select pg_sleep(greatest(0, extract(epoch from ('$GO'::timestamptz - clock_timestamp()))))" \
            -c "set role service_role" \
            -c "select public.wallet_svc_credit_topup('conc_d_${o}${sfx}', 'conc_d_pay_same_r$round', 500)" \
            > "$OUT/d_${round}_${o}.txt" 2>&1 &
    done
    wait
done
check "(d) same payment id on two orders x3: 3 credited" 3 "$(count d '"status": "credited"')"
check "(d) same payment id on two orders x3: 3 TOPUP_INVALID" 3 "$(count d 'TOPUP_INVALID')"
check "(d) no SQL errors (no unique_violation)" 0 "$(count d 'ERROR')"
check "(d) credited once per round (balance 1500)" 1500 "$(bal_of "$WID_D")"
check "(d) reuse alerts written" 3 "$("${QV[@]}" -c "select count(*) from wallet.alerts where kind = 'topup_payment_reused' and detail->>'gateway_payment_id' like 'conc_d_pay_same_%'")"
check "(d) no drift, ledger balanced" "" "$("${QV[@]}" -c "select tst.check_ledger()" 2>&1)"

# ---------------------------------------------------------------- (e) two cashiers race to register one NEW device_id
# Without the per-device lock both would see "no such device" and the loser's upsert would silently
# overwrite the winner's till (the takeover the guard forbids).
CASH_E1=000000c0-0000-4000-8000-0000000000e1
CASH_E2=000000c0-0000-4000-8000-0000000000e2
"${Q[@]}" -c "
do \$\$
declare v uuid;
begin
    select id into v from wallet.vendors where name = 'Conc Bar';
    perform tst.mk_user('$CASH_E1', 'conc-e1@test');
    perform tst.mk_user('$CASH_E2', 'conc-e2@test');
    perform tst.mk_staff('$CASH_E1', $EID, 'staff', null, v);
    perform tst.mk_staff('$CASH_E2', $EID, 'staff', null, v);
end
\$\$" > "$OUT/e_setup.txt" 2>&1 || bad "(e) setup" "$(cat "$OUT/e_setup.txt")"
VEND_E="$("${QV[@]}" -c "select id from wallet.vendors where name = 'Conc Bar'")"
for round in 1 2 3 4 5; do
    GO="$("${QV[@]}" -c "select (clock_timestamp() + interval '1 second')::text")"
    for u in "$CASH_E1" "$CASH_E2"; do
        "${QV[@]}" \
            -c "select pg_sleep(greatest(0, extract(epoch from ('$GO'::timestamptz - clock_timestamp()))))" \
            -c "set role service_role" \
            -c "select public.wallet_svc_register_till('$u', $EID, '$VEND_E', 'conc-race-$round', tst.pubkey('race-$u'))" \
            > "$OUT/e_${round}_${u}.txt" 2>&1 &
    done
    wait
done
check "(e) same new device from two cashiers x5: 5 registered" 5 "$(count e '"ok": true')"
check "(e) same new device from two cashiers x5: 5 TILL_NOT_AUTHORISED" 5 "$(count e 'TILL_NOT_AUTHORISED')"
check "(e) no SQL errors (no unique_violation)" 0 "$(count e 'ERROR')"
check "(e) each device keeps its winner's key" 5 \
    "$("${QV[@]}" -c "select count(*) from wallet.tills where device_id like 'conc-race-%' and public_key = tst.pubkey('race-' || registered_by::text)")"

# ---------------------------------------------------------------- (f) 11 parallel declines at one till
# Each decline counts the till's declines this minute. Unserialised, concurrent transactions do not
# see each other's rows, so none may count > 10 and the till_decline_burst alert is missed.
"${Q[@]}" -c "
do \$\$
declare v uuid; i int;
begin
    select id into v from wallet.vendors where name = 'Conc Bar';
    for i in 1..3 loop
        perform tst.mk_till('$STAFF', $EID, v, 'conc-burst-' || i);
    end loop;
end
\$\$" > "$OUT/f_setup.txt" 2>&1 || bad "(f) setup" "$(cat "$OUT/f_setup.txt")"
for round in 1 2 3; do
    TILL_F="$("${QV[@]}" -c "select id from wallet.tills where device_id = 'conc-burst-$round'")"
    # Keep each round inside one clock minute (the alert window).
    "${QV[@]}" -c "select pg_sleep(case when extract(second from clock_timestamp()) >= 55 then 61 - extract(second from clock_timestamp()) else 0 end)" > /dev/null
    GO="$("${QV[@]}" -c "select (clock_timestamp() + interval '1 second')::text")"
    for i in $(seq 1 11); do
        "${QV[@]}" \
            -c "select pg_sleep(greatest(0, extract(epoch from ('$GO'::timestamptz - clock_timestamp()))))" \
            -c "set role service_role" \
            -c "select public.wallet_svc_log_decline('$TILL_F', 'BAD_SIGNATURE')" \
            > "$OUT/f_${round}_$i.txt" 2>&1 &
    done
    wait
done
check "(f) 3 x 11 parallel declines: all logged" 33 "$(count f '"ok": true')"
check "(f) no SQL errors" 0 "$(count f 'ERROR')"
check "(f) exactly one burst alert per till" "1,1,1" \
    "$("${QV[@]}" -c "select string_agg(n::text, ',') from (select (select count(*) from wallet.alerts a where a.kind = 'till_decline_burst' and a.subject = t.id::text) as n from wallet.tills t where t.device_id like 'conc-burst-%' order by t.device_id) x")"

# ---------------------------------------------------------------- (g) a till redeem races a store spend
# Balance 1000: one redeem of 700 and one spend_tokens_for_order costing 700 at the same instant. Both
# draw the same lots, so exactly one may succeed; the balance ends at 300 with no drift. x5 rounds.
PAYER_G=000000c0-0000-4000-8000-0000000000e1
"${Q[@]}" -c "
insert into wallet.catalog_prices (kind, ref, price) values ('product', 'conc-race-700', 700) on conflict do nothing;
do \$\$ begin
    perform tst.mk_user('$PAYER_G', 'conc-g@test');
    perform tst.mk_key('$PAYER_G', 'conc-key-g');
end \$\$" > "$OUT/g_setup.txt" 2>&1 || bad "(g) setup" "$(cat "$OUT/g_setup.txt")"
KID_G="$(kid_of "$PAYER_G")"
for round in 1 2 3 4 5; do
    "${QV[@]}" -c "select tst.topup('$PAYER_G', 1000 - (select coalesce(sum(remaining), 0) from wallet.lots l join wallet.wallets w on w.id = l.wallet_id where w.user_id = '$PAYER_G' and l.status = 'open')::bigint)" \
        > "$OUT/g_top_$round.txt" 2>&1 || bad "(g) round $round top-up" "$(cat "$OUT/g_top_$round.txt")"
    WID_G="$(wid_of "$PAYER_G")"
    ORDER_G="$("${QV[@]}" -c "insert into public.orders (user_id, items, shipping_address, total, payment_method, checkout_source)
        values ('$PAYER_G', '[{\"id\": \"l1\", \"product\": {\"id\": \"conc-race-700\", \"price\": 700}, \"quantity\": 1}]',
                '{}', 700, 'upi', 'direct') returning id" | head -1)"
    GO="$("${QV[@]}" -c "select (clock_timestamp() + interval '1 second')::text")"
    redeem_bg "$OUT/g_redeem_$round.txt" "$(till_of 2)" "$KID_G" "$((100 + round))" "$WID_G" 700 "conc-g-order-$round" 0
    "${QV[@]}" \
        -c "select pg_sleep(greatest(0, extract(epoch from ('$GO'::timestamptz - clock_timestamp()))))" \
        -c "select set_config('request.jwt.claim.sub', '$PAYER_G', false)" \
        -c "set role authenticated" \
        -c "select public.spend_tokens_for_order('$ORDER_G')" \
        > "$OUT/g_spend_$round.txt" 2>&1 &
    wait
    won="$(( $(grep -c '"status": "APPROVED"' "$OUT/g_redeem_$round.txt" || true) + $(grep -c '"ok": true' "$OUT/g_spend_$round.txt" || true) ))"
    lost="$(( $(grep -c 'INSUFFICIENT_BALANCE' "$OUT/g_redeem_$round.txt" || true) + $(grep -c 'INSUFFICIENT_FUNDS' "$OUT/g_spend_$round.txt" || true) ))"
    check "(g) round $round: exactly one of redeem / store spend wins" "1|1" "$won|$lost"
    check "(g) round $round: balance 300" 300 "$(bal_of "$WID_G")"
    check "(g) round $round: order paid iff the spend won" \
        "$(grep -c '"ok": true' "$OUT/g_spend_$round.txt" || true)" \
        "$("${QV[@]}" -c "select count(*) from public.orders where id = '$ORDER_G' and payment_status = 'paid' and payment_method = 'tokens'")"
done
check "(g) no SQL errors" 0 "$(count g 'ERROR')"
check "(g) no drift, ledger balanced" "" "$("${QV[@]}" -c "select tst.check_ledger()" 2>&1)"
"${Q[@]}" -c "delete from wallet.catalog_prices where ref = 'conc-race-700'" > /dev/null

# ---------------------------------------------------------------- (h) one QR at tills AND admin receives
# The same (kid, ctr) taken by 10 tills and 10 admin receives at the same instant: one shared (kid, ctr)
# space under one per-key lock, so exactly one charge in total, everything else CODE_USED. x3 rounds.
PAYER_H=000000c0-0000-4000-8000-0000000000f1
ADMIN_H=0000000f-0000-4000-8000-000000000001
"${Q[@]}" -c "
do \$\$ begin
    perform tst.mk_user('$PAYER_H', 'conc-h@test');
    perform tst.mk_key('$PAYER_H', 'conc-key-h');
    perform tst.eq(tst.topup('$PAYER_H', 1000), 1000::bigint, 'payer H topup');
    perform tst.eq(wallet_private.is_admin('$ADMIN_H'), true, 'seeded owner is admin');
end \$\$" > "$OUT/h_setup.txt" 2>&1 || bad "(h) setup" "$(cat "$OUT/h_setup.txt")"
KID_H="$(kid_of "$PAYER_H")"; WID_H="$(wid_of "$PAYER_H")"
for round in 1 2 3; do
    GO="$("${QV[@]}" -c "select (clock_timestamp() + interval '2 seconds')::text")"
    for i in $(seq 1 10); do
        redeem_bg "$OUT/h_${round}_till_$i.txt" "$(till_of "$i")" "$KID_H" "$((200 + round))" "$WID_H" 100 "conc-h-$round-$i" 0
        "${QV[@]}" \
            -c "select pg_sleep(greatest(0, extract(epoch from ('$GO'::timestamptz - clock_timestamp()))))" \
            -c "set role service_role" \
            -c "select public.wallet_svc_admin_receive('$ADMIN_H', $KID_H, $((200 + round)), '$WID_H', 0, 100, 'conc-h-adm-$round-$i', $TS, $EID)" \
            > "$OUT/h_${round}_adm_$i.txt" 2>&1 &
    done
    wait
    check "(h) round $round: exactly 1 APPROVED across tills and admin" 1 "$(cat "$OUT"/h_${round}_*.txt | grep -c '"status": "APPROVED"' || true)"
    check "(h) round $round: 19 CODE_USED" 19 "$(cat "$OUT"/h_${round}_*.txt | grep -c 'CODE_USED' || true)"
done
check "(h) no SQL errors" 0 "$(count h 'ERROR')"
check "(h) charged once per round (balance 700)" 700 "$(bal_of "$WID_H")"
check "(h) one charge per (kid, ctr)" "3" "$("${QV[@]}" -c "select (select count(*) from wallet.payments where kid = $KID_H) + (select count(*) from wallet.admin_receipts where kid = $KID_H)")"
check "(h) no drift, ledger balanced" "" "$("${QV[@]}" -c "select tst.check_ledger()" 2>&1)"

# ---------------------------------------------------------------- (i) 20 buyers race for the last pass
# A published party's pass has capacity 5 with 4 paid: 20 bookings at the same instant. The tickets insert
# trigger takes the party row FOR UPDATE, so exactly one fits and 19 get SOLD_OUT. x3 rounds.
uid_i() { printf '000000c1-0000-4000-8000-%012d' "$1"; }
for round in 1 2 3; do
    PARTY_I="conc-last-$round"
    "${Q[@]}" -c "
    do \$\$
    declare i int;
    begin
        insert into wallet.events (event_ref, name, starts_at, ends_at)
        values ('$PARTY_I', 'CONC LAST', now() + interval '1 day', now() + interval '1 day 6 hours');
        insert into public.parties (id, name, venue, city, starts_at, ends_at, passes, status)
        values ('$PARTY_I', 'CONC LAST', 'Hall', 'Pune', now() + interval '1 day', now() + interval '1 day 6 hours',
                '[{\"id\": \"last\", \"name\": \"LAST\", \"price\": 500, \"capacity\": 5}]', 'published');
        for i in 1..24 loop
            perform tst.mk_user(('000000c1-0000-4000-8000-' || lpad(($round * 100 + i)::text, 12, '0'))::uuid,
                                'conc-i-$round-' || i || '@test');
        end loop;
        for i in 21..24 loop
            insert into public.tickets (user_id, event_id, event, tier, quantity, total, payment_status, status)
            values (('000000c1-0000-4000-8000-' || lpad(($round * 100 + i)::text, 12, '0'))::uuid, '$PARTY_I',
                    '{\"id\": \"$PARTY_I\"}', '{\"id\": \"last\", \"price\": 500}', 1, 500, 'paid', 'Confirmed');
        end loop;
    end \$\$" > "$OUT/i_setup_$round.txt" 2>&1 || bad "(i) round $round setup" "$(cat "$OUT/i_setup_$round.txt")"
    GO="$("${QV[@]}" -c "select (clock_timestamp() + interval '2 seconds')::text")"
    for i in $(seq 1 20); do
        "${QV[@]}" \
            -c "select pg_sleep(greatest(0, extract(epoch from ('$GO'::timestamptz - clock_timestamp()))))" \
            -c "insert into public.tickets (user_id, event_id, event, tier, quantity, total)
                values ('$(uid_i $((round * 100 + i)))', '$PARTY_I', '{\"id\": \"$PARTY_I\"}',
                        '{\"id\": \"last\", \"price\": 500}', 1, 500) returning 'BOOKED'" \
            > "$OUT/i_${round}_$i.txt" 2>&1 &
    done
    wait
    check "(i) round $round: exactly 1 booking" 1 "$(cat "$OUT"/i_${round}_*.txt | grep -c '^BOOKED' || true)"
    check "(i) round $round: 19 SOLD_OUT" 19 "$(cat "$OUT"/i_${round}_*.txt | grep -c '^ERROR:  SOLD_OUT' || true)"
    check "(i) round $round: 5 held, remaining 0" "5|0" \
        "$("${QV[@]}" -c "select (select sum(quantity) from public.tickets where event_id = '$PARTY_I') || '|' ||
                                  (public.party_pass_remaining()->'$PARTY_I'->>'last')")"
done
check "(i) no other SQL errors" 0 "$(cat "$OUT"/i_*_*.txt | grep 'ERROR' | grep -vc 'SOLD_OUT' || true)"

# ---------------------------------------------------------------- commit-time ledger checks
out="$("${Q[@]}" -c "
do \$\$
declare t uuid;
begin
    insert into wallet.ledger_txns (kind) values ('adjustment') returning id into t;
    insert into wallet.ledger_entries (txn_id, account_type, account_id, amount) values (t, 'platform_fee', 'ravers', 5);
end
\$\$" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'unbalanced'; then
    ok "unbalanced txn (+5 only) rejected at commit"
else
    bad "unbalanced txn (+5 only) rejected at commit" "$out"
fi
out="$("${Q[@]}" -c "begin" -c "insert into wallet.ledger_txns (kind) values ('adjustment')" -c "commit" 2>&1)"
if printf '%s' "$out" | grep -q 'unbalanced'; then
    ok "txn with no entries rejected at commit"
else
    bad "txn with no entries rejected at commit" "$out"
fi
check "rejected txns were not persisted" 0 "$("${QV[@]}" -c "select count(*) from wallet.ledger_txns where kind = 'adjustment' and eid is null")"
if "${Q[@]}" -c "
do \$\$
declare t uuid;
begin
    insert into wallet.ledger_txns (kind) values ('adjustment') returning id into t;
    insert into wallet.ledger_entries (txn_id, account_type, account_id, amount) values
        (t, 'platform_fee', 'ravers', 5), (t, 'payout_clearing', 'ravers', -5);
end
\$\$" > "$OUT/balanced.txt" 2>&1; then
    ok "balanced adjustment txn commits"
else
    bad "balanced adjustment txn commits" "$(cat "$OUT/balanced.txt")"
fi

"${Q[@]}" -c "select tst.cfg('redeem_rate_per_min', '60')" > /dev/null
[ "$FAILS" -eq 0 ]
