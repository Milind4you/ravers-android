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
declare e int; o uuid; v uuid; i int;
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
    perform tst.mk_key('$PAYER_A', 'conc-key-a');
    perform tst.mk_key('$PAYER_B', 'conc-key-b');
    perform tst.mk_key('$PAYER_C', 'conc-key-c');
    perform tst.eq(tst.topup('$PAYER_A', e, 1000), 1000::bigint, 'payer A topup');
    perform tst.eq(tst.topup('$PAYER_B', e, 1000), 1000::bigint, 'payer B topup');
    perform tst.eq(tst.topup('$PAYER_C', e, 1000), 1000::bigint, 'payer C topup');
end
\$\$;
SQL

EID="$("${QV[@]}" -c "select eid from wallet.events where event_ref = 'conc'")"
TS="$(date +%s)"
kid_of() { "${QV[@]}" -c "select k.kid from wallet.device_keys k join wallet.wallets w on w.id = k.wallet_id where w.user_id = '$1' and k.status = 'active' order by k.kid desc limit 1"; }
wid_of() { "${QV[@]}" -c "select id from wallet.wallets where user_id = '$1'"; }
till_of() { "${QV[@]}" -c "select id from wallet.tills where device_id = 'conc-till-$1'"; }
bal_of() { "${QV[@]}" -c "select balance from wallet.purses where wallet_id = '$1' and eid = $EID"; }

# Start every worker at the same instant so they really contend.
GO="$("${QV[@]}" -c "select (clock_timestamp() + interval '2 seconds')::text")"

# redeem_bg OUTFILE TILL KID CTR WID AMOUNT ORDER  (runs as service_role, like the Edge Functions)
redeem_bg() {
    "${QV[@]}" \
        -c "select pg_sleep(greatest(0, extract(epoch from ('$GO'::timestamptz - clock_timestamp()))))" \
        -c "set role service_role" \
        -c "select public.wallet_svc_redeem('$2', '$STAFF', $3, $4, '$5', $EID, $6, '$7', $TS)" \
        > "$1" 2>&1 &
}

count() { cat "$OUT"/"$1"_*.txt | grep -c "$2" || true; }

# ---------------------------------------------------------------- (a) 50 x 100 against a purse of 1000
KID_A="$(kid_of "$PAYER_A")"; WID_A="$(wid_of "$PAYER_A")"
for i in $(seq 1 50); do
    till="$(till_of $(( (i - 1) % 10 + 1 )))"
    redeem_bg "$OUT/a_$i.txt" "$till" "$KID_A" "$i" "$WID_A" 100 "conc-a-order-$i"
done
wait
check "(a) 50 parallel redeems: exactly 10 APPROVED" 10 "$(count a '"status": "APPROVED"')"
check "(a) 50 parallel redeems: 40 INSUFFICIENT_BALANCE" 40 "$(count a 'INSUFFICIENT_BALANCE')"
check "(a) no SQL errors" 0 "$(count a 'ERROR')"
check "(a) final balance 0" 0 "$(bal_of "$WID_A")"
check "(a) 10 payment rows, 1000 debited" "10|1000" "$("${QV[@]}" -c "select count(*) || '|' || sum(amount) from wallet.payments where wallet_id = '$WID_A'")"
check "(a) balance_after values are 900..0, each once" "900,800,700,600,500,400,300,200,100,0" \
    "$("${QV[@]}" -c "select string_agg(balance_after::text, ',' order by balance_after desc) from wallet.payments where wallet_id = '$WID_A'")"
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
check "rejected txns were not persisted" 0 "$("${QV[@]}" -c "select count(*) from wallet.ledger_txns where kind = 'adjustment'")"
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
