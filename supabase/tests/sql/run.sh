#!/usr/bin/env bash
# Wallet DB test suite (local Postgres only). Usage:
#   supabase/tests/sql/run.sh
# Env (defaults): PGBIN=/Applications/Postgres.app/Contents/Versions/latest/bin PGHOST=127.0.0.1 PGPORT=54329
#                 PGUSER=postgres WALLET_TEST_DB=wallet_test
# Drops + recreates WALLET_TEST_DB, applies bootstrap, up migrations (numeric order), seed, runs tests/*.sql
# and the concurrency tests. Universal-only data (top-ups without an event) cannot go back to per-event
# purses, so the down scripts are then checked on WALLET_TEST_DB_rev: a fresh database with a legacy
# per-event balance that the up migrations move into a lot; downs run in reverse order (asserting the
# balance returns to its purse and nothing is left behind) and the up scripts are applied again.
set -uo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
SUPA="$(cd "$HERE/../.." && pwd)"
MIG="$SUPA/migrations"
PGBIN="${PGBIN:-/Applications/Postgres.app/Contents/Versions/latest/bin}"
export PGHOST="${PGHOST:-127.0.0.1}" PGPORT="${PGPORT:-54329}" PGUSER="${PGUSER:-postgres}"
DB="${WALLET_TEST_DB:-wallet_test}"
export PGDATABASE="$DB"
unset PGPASSWORD PGSERVICE

case "$PGHOST" in
    127.0.0.1|localhost|::1|/*) ;;
    *) echo "refusing to run against non-local host $PGHOST"; exit 2 ;;
esac

PSQL=("$PGBIN/psql" -X -q -v ON_ERROR_STOP=1)
OWNER_EMAIL="owner@wallet.test"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/wallet_sql_tests.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

PASSED=()
FAILED=()

pass() { PASSED+=("$1"); printf 'PASS  %s\n' "$1"; }
fail() { FAILED+=("$1"); printf 'FAIL  %s\n' "$1"; [ -n "${2:-}" ] && printf '%s\n' "$2" | tail -25 | sed 's/^/      /'; }

# run_step NAME CMD... : records PASS/FAIL from the exit status.
run_step() {
    local name="$1"; shift
    local out
    if out="$("$@" 2>&1)"; then pass "$name"; else fail "$name" "$out"; fi
}

# must NAME CMD... : setup step; abort the run on failure.
must() {
    local name="$1"; shift
    local out
    if out="$("$@" 2>&1)"; then pass "$name"; else fail "$name" "$out"; summary; exit 1; fi
}

sql()  { "${PSQL[@]}" "$@"; }
sqlv() { "${PSQL[@]}" -At "$@"; }

summary() {
    echo
    echo "================ wallet SQL suite ================"
    echo "passed: ${#PASSED[@]}   failed: ${#FAILED[@]}"
    if [ "${#FAILED[@]}" -gt 0 ]; then
        printf '  FAILED: %s\n' "${FAILED[@]}"
        echo "RESULT: FAIL"
    else
        echo "RESULT: PASS"
    fi
}

snapshot_objects() {
    sqlv -c "
      select 'schema ' || nspname from pg_namespace
       where nspname not in ('pg_catalog','information_schema','pg_toast') and nspname not like 'pg_temp%' and nspname not like 'pg_toast_temp%'
      union all
      select 'rel ' || n.nspname || '.' || c.relname || ' ' || c.relkind::text
        from pg_class c join pg_namespace n on n.oid = c.relnamespace
       where n.nspname not in ('pg_catalog','information_schema','pg_toast') and n.nspname not like 'pg_temp%'
      union all
      select 'proc ' || p.oid::regprocedure::text || ' ' || coalesce(p.proacl::text, '-')
        from pg_proc p join pg_namespace n on n.oid = p.pronamespace
       where n.nspname not in ('pg_catalog','information_schema')
      union all
      select 'type ' || n.nspname || '.' || t.typname
        from pg_type t join pg_namespace n on n.oid = t.typnamespace
       where n.nspname not in ('pg_catalog','information_schema','pg_toast') and n.nspname not like 'pg_temp%'
      union all
      select 'trigger ' || tgname from pg_trigger where not tgisinternal
      union all
      select 'policy ' || schemaname || '.' || tablename || '.' || policyname from pg_policies
      union all
      select 'acl schema ' || nspname || ' ' || coalesce(nspacl::text, '-') from pg_namespace
       where nspname in ('public','auth','extensions')
      order by 1"
}

echo "wallet SQL suite: db=$DB host=$PGHOST:$PGPORT"

# ---------------------------------------------------------------- setup
# Up migrations in numeric (= Supabase apply) order; downs run in reverse.
UPS=(202611050001_wallet_core 202611050002_wallet_functions 202611170001_universal_tokens
     202611170002_universal_tokens_functions 202611170003_token_checkout 202611170004_lot_expiry_cron
     202611170005_admin_receive_test_tokens 202611170006_ledger_check_definer
     202611170007_organizer_roles 202611170008_organizer_overview_admin_flag
     202611210009_token_validity_1y 202611210010_parties 202611210011_party_capacity_cancel
     202611220012_gateway_orders 202611220013_gateway_checkout 202611240015_account_deletion_keeps_records
     202612200033_payment_recheck 202612200034_bank_refunds 202612200035_payment_alerts)

must "create database" "${PSQL[@]}" -d postgres -c "drop database if exists $DB" -c "create database $DB"
must "bootstrap (Supabase stubs)" sql -f "$HERE/bootstrap.sql"
for m in "${UPS[@]}"; do must "up: $m" sql -f "$MIG/$m.sql"; done
must "owner auth user" sql -c "insert into auth.users (id, email, email_confirmed_at) values ('0000000f-0000-4000-8000-000000000001', '$OWNER_EMAIL', now())"
must "seed: wallet_sandbox.sql" sql -v owner_email="$OWNER_EMAIL" -f "$SUPA/seed/wallet_sandbox.sql"
must "seed: re-run is idempotent" sql -v owner_email="$OWNER_EMAIL" -f "$SUPA/seed/wallet_sandbox.sql"
run_step "seed: missing owner_email aborts without changes" bash -c '
    out="$("$0" -X -v ON_ERROR_STOP=1 -f "$1" 2>&1)"; echo "$out" | grep -q "pass -v owner_email"' \
    "$PGBIN/psql" "$SUPA/seed/wallet_sandbox.sql"
must "test helpers" sql -f "$HERE/helpers.sql"
# The seed turns test tokens on (sandbox project); the suite runs with them off so every new wallet starts
# empty. 15_admin_test_tokens switches them on where it needs them.
must "suite: test tokens off (the seed turned them on)" sql -c "
    do \$\$ begin
      if (select value from wallet.app_config where key = 'test_tokens_enabled') <> 'true'::jsonb then
        raise exception 'seed did not turn test tokens on';
      end if;
      update wallet.app_config set value = 'false'::jsonb where key = 'test_tokens_enabled';
    end \$\$"

# ---------------------------------------------------------------- SQL tests
shopt -s nullglob
for f in "$HERE"/tests/*.sql; do
    name="$(basename "$f")"
    if out="$(sql -v owner_email="$OWNER_EMAIL" -f "$f" 2>&1)"; then
        if out2="$(sql -c 'select tst.check_ledger()' 2>&1)"; then
            pass "$name (+ ledger balanced, no drift)"
        else
            fail "$name: ledger invariants after test" "$out2"
        fi
    else
        fail "$name" "$out"
    fi
done

# ---------------------------------------------------------------- concurrency + commit-time tests
conc_status=0
out="$(PSQL_BIN="$PGBIN/psql" bash "$HERE/concurrency.sh" 2>&1)" || conc_status=$?
while IFS= read -r line; do
    case "$line" in
        PASS\ *) pass "${line#PASS }" ;;
        FAIL\ *) fail "${line#FAIL }" ;;
    esac
done < <(printf '%s\n' "$out")
if [ "$conc_status" -ne 0 ]; then fail "concurrency.sh exited with $conc_status" "$out"; fi

run_step "ledger invariants after concurrency" sql -c 'select tst.check_ledger()'

# ---------------------------------------------------------------- the seed keeps super-admin price edits
# A super admin reprices a seeded pass; re-running wallet_sandbox.sql must not put the old price back.
must "seed: super admin reprices evt-bassment-004:deck" sql -c "
    select set_config('request.jwt.claim.sub', '0000000f-0000-4000-8000-000000000001', false);
    set role authenticated;
    do \$\$ begin
      if (public.party_save((select jsonb_set(to_jsonb(p) - 'status', '{passes,2,price}', '2900')
                               from public.parties p where p.id = 'evt-bassment-004'))->>'ok') <> 'true' then
        raise exception 'reprice failed';
      end if;
    end \$\$;
    reset role;"
must "seed: re-run after the edit" sql -v owner_email="$OWNER_EMAIL" -f "$SUPA/seed/wallet_sandbox.sql"
run_step "seed: re-run keeps the edited pass price" sql -c "
    do \$\$ begin
      if (select price from wallet.catalog_prices where kind = 'pass' and ref = 'evt-bassment-004:deck') <> 2900
         or (select (x->>'price')::int from public.parties p, jsonb_array_elements(p.passes) x
              where p.id = 'evt-bassment-004' and x->>'id' = 'deck') <> 2900 then
        raise exception 'seed re-run reverted the edited price';
      end if;
    end \$\$"

# ---------------------------------------------------------------- down refuses refunds on their way
# 202612200034's guard must raise (26_bank_refunds leaves a refund on its way to the bank); rolled back.
out="$("${PSQL[@]}" -1 -f "$MIG/202612200034_bank_refunds.down.sql" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'cannot reverse: refunds are still on their way to the bank'; then
    pass "down: 202612200034 refuses refunds on their way (rolled back)"
else
    fail "down: 202612200034 refuses refunds on their way (rolled back)" "$out"
fi

# ---------------------------------------------------------------- down refuses gateway orders
# 202611220012's guard must raise (22_gateway_orders made gateway orders and payments); rolled back.
out="$("${PSQL[@]}" -1 -f "$MIG/202611220012_gateway_orders.down.sql" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'cannot reverse: gateway orders or gateway payments exist'; then
    pass "down: 202611220012 refuses gateway orders (rolled back)"
else
    fail "down: 202611220012 refuses gateway orders (rolled back)" "$out"
fi
run_step "refused 0012 down left gateway orders in place" sql -c "
    do \$\$ begin
      if to_regclass('wallet.gateway_orders') is null
         or to_regprocedure('wallet_private.order_catalog_price(jsonb)') is null then
        raise exception 'rolled back too little';
      end if;
    end \$\$"

# ---------------------------------------------------------------- down refuses party cancel refunds
# 202611210011's guard must raise (21_party_cancel refunded tickets); rolled back.
out="$("${PSQL[@]}" -1 -f "$MIG/202611210011_party_capacity_cancel.down.sql" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'cannot reverse: party cancel refunds exist'; then
    pass "down: 202611210011 refuses party cancel refunds (rolled back)"
else
    fail "down: 202611210011 refuses party cancel refunds (rolled back)" "$out"
fi
run_step "refused 0011 down left the booking gate in place" sql -c "
    do \$\$ begin
      if to_regclass('wallet.ticket_refunds') is null
         or not exists (select 1 from pg_trigger where tgname = 'tickets_party_gate') then
        raise exception 'rolled back too little';
      end if;
    end \$\$"

# ---------------------------------------------------------------- down refuses parties made or edited
# 202611210010's guard must raise (20_parties made a party and edited the seeded ones); rolled back.
out="$("${PSQL[@]}" -1 -f "$MIG/202611210010_parties.down.sql" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'cannot reverse: parties other than the seed exist or a seed party was edited'; then
    pass "down: 202611210010 refuses non-seed or edited parties (rolled back)"
else
    fail "down: 202611210010 refuses non-seed or edited parties (rolled back)" "$out"
fi
run_step "refused 0010 down left parties in place" sql -c "
    do \$\$ begin
      if to_regclass('public.parties') is null or to_regprocedure('public.party_save(jsonb)') is null then
        raise exception 'rolled back too little';
      end if;
    end \$\$"

# ---------------------------------------------------------------- down refuses party admins / party receipts
# 202611170007's guard must raise (17_organizer_roles made party admins, party log rows and party receipts).
out="$("${PSQL[@]}" -1 -f "$MIG/202611170007_organizer_roles.down.sql" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'cannot reverse: party admins, party role changes or party receipts exist'; then
    pass "down: 202611170007 refuses party admins / party receipts (rolled back)"
else
    fail "down: 202611170007 refuses party admins / party receipts (rolled back)" "$out"
fi
run_step "refused 0007 down left organizer_overview in place" sql -c "
    do \$\$ begin
      if to_regprocedure('public.organizer_overview()') is null then raise exception 'rolled back too little'; end if;
    end \$\$"

# ---------------------------------------------------------------- down refuses admin receipts / test tokens
# 202611170005's guard must raise (15_admin_test_tokens made receipts and test grants); rolled back.
out="$("${PSQL[@]}" -1 -f "$MIG/202611170005_admin_receive_test_tokens.down.sql" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'cannot reverse: admin receipts or test tokens exist'; then
    pass "down: 202611170005 refuses admin receipts / test tokens (rolled back)"
else
    fail "down: 202611170005 refuses admin receipts / test tokens (rolled back)" "$out"
fi
run_step "refused 0005 down left admin_receive in place" sql -c "
    do \$\$ begin
      if to_regprocedure('wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint, int)') is null then
        raise exception 'rolled back too little';
      end if;
    end \$\$"

# ---------------------------------------------------------------- down refuses token-paid orders / tickets
# 202611170003's guard must raise (14_token_checkout paid orders and tickets with tokens); rolled back.
out="$("${PSQL[@]}" -1 -f "$MIG/202611170004_lot_expiry_cron.down.sql" -f "$MIG/202611170003_token_checkout.down.sql" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'cannot reverse: orders or tickets paid with tokens exist'; then
    pass "down: 202611170003 refuses token-paid orders/tickets (rolled back)"
else
    fail "down: 202611170003 refuses token-paid orders/tickets (rolled back)" "$out"
fi
run_step "refused 0003 down left the spend functions in place" sql -c "
    do \$\$ begin
      if to_regprocedure('public.spend_tokens_for_order(uuid)') is null then raise exception 'rolled back too little'; end if;
    end \$\$"

# ---------------------------------------------------------------- down refuses universal-only data
# The downs in ONE transaction: 202611170001's guard must raise (top-ups without an event exist) and
# everything is rolled back, leaving the test database as it was. 202611170003's down is left out: its own
# guard (checked above) would fire first.
out="$("${PSQL[@]}" -1 -f "$MIG/202611170004_lot_expiry_cron.down.sql" -f "$MIG/202611170002_universal_tokens_functions.down.sql" \
        -f "$MIG/202611170001_universal_tokens.down.sql" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'cannot reverse: topups without an event exist'; then
    pass "down: 202611170001 refuses universal-only data (rolled back)"
else
    fail "down: 202611170001 refuses universal-only data (rolled back)" "$out"
fi
run_step "refused down left the functions in place" sql -c "
    do \$\$ begin
      if to_regprocedure('wallet_private.consume_lots(uuid, bigint, text, uuid)') is null then raise exception 'rolled back too little'; end if;
    end \$\$"

# ---------------------------------------------------------------- down, verify, up again (fresh database)
export PGDATABASE="${DB}_rev"
LEGACY_USER=0000000f-0000-4000-8000-0000000000a1
must "create database ${DB}_rev" "${PSQL[@]}" -d postgres -c "drop database if exists ${DB}_rev" -c "create database ${DB}_rev"
must "rev: bootstrap (Supabase stubs)" sql -f "$HERE/bootstrap.sql"
snapshot_objects > "$WORK/baseline.txt" || { fail "baseline snapshot"; summary; exit 1; }
[ "$(wc -l < "$WORK/baseline.txt")" -gt 20 ] || { fail "baseline snapshot looks empty"; summary; exit 1; }
must "rev: up: 202611050001_wallet_core" sql -f "$MIG/202611050001_wallet_core.sql"
must "rev: up: 202611050002_wallet_functions" sql -f "$MIG/202611050002_wallet_functions.sql"
must "rev: owner auth user" sql -c "insert into auth.users (id, email, email_confirmed_at) values ('0000000f-0000-4000-8000-000000000001', '$OWNER_EMAIL', now())"
must "rev: seed" sql -v owner_email="$OWNER_EMAIL" -f "$SUPA/seed/wallet_sandbox.sql"
must "rev: legacy per-event balance (old functions)" sql -c "
    insert into auth.users (id, email, email_confirmed_at) values ('$LEGACY_USER', 'legacy@wallet.test', now());
    insert into wallet.events (event_ref, name, starts_at, ends_at)
    values ('rev-legacy', 'REV LEGACY', now() - interval '1 hour', now() + interval '6 hours');
    do \$\$
    declare v_eid int := (select eid from wallet.events where event_ref = 'rev-legacy');
    begin
      if (public.wallet_svc_create_topup('$LEGACY_USER', v_eid, 700, 'dummy', 'rev_legacy_order')->>'ok') <> 'true'
         or (public.wallet_svc_credit_topup('rev_legacy_order', 'rev_legacy_pay', 700)->>'balance')::bigint <> 700 then
        raise exception 'legacy top-up failed';
      end if;
    end \$\$"
# What 202611170005 replaces, so its down can be checked to put back exactly the previous versions.
snapshot_0005() {
    sqlv -c "
      select p.oid::regprocedure::text || E'\n' || pg_get_functiondef(p.oid) || coalesce(p.proacl::text, '-')
        from pg_proc p
       where p.oid in ('wallet_private.ensure_wallet(uuid)'::regprocedure, 'wallet_private.get_wallet(uuid)'::regprocedure,
                       'wallet_private.expire_lots(uuid)'::regprocedure, 'wallet_private.settlement(uuid, int)'::regprocedure,
                       'wallet_private.redeem(uuid, uuid, bigint, bigint, uuid, int, bigint, text, bigint)'::regprocedure,
                       'wallet_private.reverse_payment(uuid, uuid, uuid, text, text)'::regprocedure,
                       'wallet_private.charge_tokens(uuid, bigint, text, uuid, text)'::regprocedure)
      union all
      select conrelid::regclass::text || ' ' || conname || ' ' || pg_get_constraintdef(oid) from pg_constraint
       where conrelid in ('wallet.ledger_txns'::regclass, 'wallet.ledger_entries'::regclass, 'wallet.lot_spends'::regclass,
                          'wallet.lots'::regclass)
      union all
      select 'column ' || table_name || '.' || column_name from information_schema.columns
       where table_schema = 'wallet' and table_name = 'lots'
      union all
      select 'config ' || key || '=' || value::text from wallet.app_config
      order by 1"
}
# What 202611170007 replaces, so its down can be checked to put back exactly the previous versions.
snapshot_0007() {
    sqlv -c "
      select p.oid::regprocedure::text || E'\n' || pg_get_functiondef(p.oid) || coalesce(p.proacl::text, '-')
        from pg_proc p
       where p.oid in ('wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint)'::regprocedure,
                       'public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint)'::regprocedure,
                       'public.wallet_role()'::regprocedure, 'wallet_private.flags_for(uuid)'::regprocedure,
                       'wallet_private.admin_find_replay(uuid, bigint, bigint, text, bigint)'::regprocedure,
                       'wallet_private.admin_receipts(uuid)'::regprocedure)
      union all
      select conrelid::regclass::text || ' ' || conname || ' ' || pg_get_constraintdef(oid) from pg_constraint
       where conrelid in ('wallet.admin_receipts'::regclass, 'wallet.admin_role_log'::regclass)
      union all
      select 'column ' || table_name || '.' || column_name || ' ' || data_type from information_schema.columns
       where table_schema = 'wallet' and table_name in ('admin_receipts', 'admin_role_log')
      union all
      select 'index ' || indexname || ' ' || indexdef from pg_indexes
       where schemaname = 'wallet' and tablename in ('admin_receipts', 'admin_role_log')
      order by 1"
}
# What 202611170008 replaces (0007's organizer_overview), so its down can be checked to put it back exactly.
snapshot_0008() {
    sqlv -c "
      select p.oid::regprocedure::text || E'\n' || pg_get_functiondef(p.oid) || coalesce(p.proacl::text, '-')
        from pg_proc p
       where p.oid = 'public.organizer_overview()'::regprocedure"
}
# What 202611210011 replaces (get_wallet of 0005, spend_tokens_for_ticket of 0003, party_set_status of 0010,
# the ledger txn kinds), so its down can be checked to put them back exactly.
snapshot_0011() {
    sqlv -c "
      select p.oid::regprocedure::text || E'\n' || pg_get_functiondef(p.oid) || coalesce(p.proacl::text, '-')
        from pg_proc p
       where p.oid in ('wallet_private.get_wallet(uuid)'::regprocedure,
                       'public.spend_tokens_for_ticket(uuid)'::regprocedure,
                       'public.party_set_status(text, text)'::regprocedure)
      union all
      select conrelid::regclass::text || ' ' || conname || ' ' || pg_get_constraintdef(oid) from pg_constraint
       where conrelid = 'wallet.ledger_txns'::regclass
      union all
      select 'trigger ' || tgname from pg_trigger where tgrelid = 'public.tickets'::regclass and not tgisinternal
      order by 1"
}
# What 202611220012 replaces (spend_tokens_for_order of 0003, spend_tokens_for_ticket of 0011, the ledger txn
# kinds, the orders / tickets checks and columns, app_config), so its down can be checked to put them back exactly.
snapshot_0012() {
    sqlv -c "
      select p.oid::regprocedure::text || E'\n' || pg_get_functiondef(p.oid) || coalesce(p.proacl::text, '-')
        from pg_proc p
       where p.oid in ('public.spend_tokens_for_order(uuid)'::regprocedure,
                       'public.spend_tokens_for_ticket(uuid)'::regprocedure)
      union all
      select conrelid::regclass::text || ' ' || conname || ' ' || pg_get_constraintdef(oid) from pg_constraint
       where conrelid in ('wallet.ledger_txns'::regclass, 'public.orders'::regclass, 'public.tickets'::regclass)
      union all
      select 'column ' || table_name || '.' || column_name || ' ' || data_type from information_schema.columns
       where table_schema = 'public' and table_name in ('orders', 'tickets')
      union all
      select 'config ' || key || '=' || value::text from wallet.app_config
      order by 1"
}
# What 202612200034 replaces (the two job functions of 202612200033) and adds to, so its down can be checked to put
# everything back exactly.
snapshot_0034() {
    sqlv -c "
      select p.oid::regprocedure::text || E'\n' || pg_get_functiondef(p.oid) || coalesce(p.proacl::text, '-')
        from pg_proc p
       where p.oid in ('wallet_private.run_gateway_checks(text)'::regprocedure,
                       'wallet_private.claim_gateway_checks(text, int)'::regprocedure)
      union all
      select conrelid::regclass::text || ' ' || conname || ' ' || pg_get_constraintdef(oid) from pg_constraint
       where conrelid in ('wallet.gateway_orders'::regclass, 'wallet.alerts'::regclass)
      union all
      select 'column ' || table_name || '.' || column_name || ' ' || data_type from information_schema.columns
       where table_schema = 'wallet' and table_name = 'gateway_orders'
      union all
      select 'index ' || indexname || ' ' || indexdef from pg_indexes
       where schemaname = 'wallet' and tablename in ('gateway_orders', 'alerts')
      union all
      select 'trigger ' || tgname from pg_trigger where tgrelid = 'wallet.gateway_orders'::regclass and not tgisinternal
      order by 1"
}
# What 202612200035 replaces (gateway_refund_result of 202612200034) and adds to, so its down can be checked to put
# everything back exactly.
snapshot_0035() {
    sqlv -c "
      select p.oid::regprocedure::text || E'\n' || pg_get_functiondef(p.oid) || coalesce(p.proacl::text, '-')
        from pg_proc p
       where p.oid = 'wallet_private.gateway_refund_result(text, text)'::regprocedure
      union all
      select conname || ' ' || pg_get_constraintdef(oid) from pg_constraint where conrelid = 'wallet.alerts'::regclass
      union all
      select 'column ' || column_name || ' ' || data_type from information_schema.columns
       where table_schema = 'wallet' and table_name = 'alerts'
      order by 1"
}
for m in 202611170001_universal_tokens 202611170002_universal_tokens_functions 202611170003_token_checkout \
         202611170004_lot_expiry_cron 202611170005_admin_receive_test_tokens 202611170006_ledger_check_definer \
         202611170007_organizer_roles 202611170008_organizer_overview_admin_flag 202611210009_token_validity_1y \
         202611210010_parties 202611210011_party_capacity_cancel 202611220012_gateway_orders \
         202611220013_gateway_checkout 202612200033_payment_recheck 202612200034_bank_refunds \
         202612200035_payment_alerts; do
    if [ "$m" = 202611170005_admin_receive_test_tokens ]; then
        snapshot_0005 > "$WORK/before_0005.txt" || fail "snapshot before 0005"
    fi
    if [ "$m" = 202611170007_organizer_roles ]; then
        snapshot_0007 > "$WORK/before_0007.txt" || fail "snapshot before 0007"
    fi
    if [ "$m" = 202611170008_organizer_overview_admin_flag ]; then
        snapshot_0008 > "$WORK/before_0008.txt" || fail "snapshot before 0008"
    fi
    if [ "$m" = 202611210011_party_capacity_cancel ]; then
        snapshot_0011 > "$WORK/before_0011.txt" || fail "snapshot before 0011"
    fi
    if [ "$m" = 202611220012_gateway_orders ]; then
        snapshot_0012 > "$WORK/before_0012.txt" || fail "snapshot before 0012"
    fi
    if [ "$m" = 202612200034_bank_refunds ]; then
        snapshot_0034 > "$WORK/before_0034.txt" || fail "snapshot before 0034"
    fi
    if [ "$m" = 202612200035_payment_alerts ]; then
        snapshot_0035 > "$WORK/before_0035.txt" || fail "snapshot before 0035"
    fi
    must "rev: up: $m" sql -f "$MIG/$m.sql"
done
# 202611170005's down keeps the role audit trail: it refuses while admin_role_log has rows (rolled back).
out="$("${PSQL[@]}" -1 -c "insert into wallet.admin_role_log (actor, target, action)
        values ('0000000f-0000-4000-8000-000000000001', '0000000f-0000-4000-8000-000000000001', 'grant')" \
        -f "$MIG/202611170005_admin_receive_test_tokens.down.sql" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'cannot reverse: admin role changes are logged'; then
    pass "rev: 202611170005 down refuses while role changes are logged (rolled back)"
else
    fail "rev: 202611170005 down refuses while role changes are logged (rolled back)" "$out"
fi
# 202611210010 on a database whose events were seeded first: the 3 parties reuse those rows (eids 1-3).
run_step "rev: seeded parties reuse the seeded wallet.events rows" sql -c "
    do \$\$ begin
      if (select count(*) from public.parties p join wallet.events e on e.event_ref = p.id
           where e.eid between 1 and 3 and e.starts_at = p.starts_at and e.ends_at = p.ends_at) <> 3
         or (select count(*) from wallet.events where event_ref like 'evt-%') <> 3 then
        raise exception 'seeded parties do not match the seeded events';
      end if;
    end \$\$"
# 202611210010's down refuses once a seeded party has been edited (rolled back).
out="$("${PSQL[@]}" -1 -c "update public.parties set updated_by = '0000000f-0000-4000-8000-000000000001' where id = 'evt-bassment-004'" \
        -f "$MIG/202611210010_parties.down.sql" 2>&1)"
if [ $? -ne 0 ] && printf '%s' "$out" | grep -q 'cannot reverse: parties other than the seed exist or a seed party was edited'; then
    pass "rev: 202611210010 down refuses an edited seed party (rolled back)"
else
    fail "rev: 202611210010 down refuses an edited seed party (rolled back)" "$out"
fi
run_step "rev: legacy balance now a lot, no drift" sql -c "
    do \$\$ begin
      if (public.wallet_svc_get_wallet('$LEGACY_USER')->>'balance')::bigint is distinct from 700 then raise exception 'balance not 700'; end if;
      if exists (select 1 from wallet_private.balance_drift) then raise exception 'drift'; end if;
    end \$\$"

for ((i = ${#UPS[@]} - 1; i >= 0; i--)); do
    m="${UPS[$i]}"
    run_step "down: $m" sql -f "$MIG/$m.down.sql"
    if [ "$m" = 202612200035_payment_alerts ]; then
        snapshot_0035 > "$WORK/after_0035_down.txt" || fail "snapshot after 0035 down"
        if [ -s "$WORK/before_0035.txt" ] && diff -u "$WORK/before_0035.txt" "$WORK/after_0035_down.txt" > "$WORK/diff_0035.txt"; then
            pass "down: 202612200035 restores gateway_refund_result and wallet.alerts exactly"
        else
            fail "down: 202612200035 restores gateway_refund_result and wallet.alerts exactly" "$(cat "$WORK/diff_0035.txt" 2>/dev/null)"
        fi
    fi
    if [ "$m" = 202612200034_bank_refunds ]; then
        snapshot_0034 > "$WORK/after_0034_down.txt" || fail "snapshot after 0034 down"
        if [ -s "$WORK/before_0034.txt" ] && diff -u "$WORK/before_0034.txt" "$WORK/after_0034_down.txt" > "$WORK/diff_0034.txt"; then
            pass "down: 202612200034 restores the payment check and wallet.gateway_orders exactly"
        else
            fail "down: 202612200034 restores the payment check and wallet.gateway_orders exactly" "$(cat "$WORK/diff_0034.txt" 2>/dev/null)"
        fi
    fi
    if [ "$m" = 202611220012_gateway_orders ]; then
        snapshot_0012 > "$WORK/after_0012_down.txt" || fail "snapshot after 0012 down"
        if [ -s "$WORK/before_0012.txt" ] && diff -u "$WORK/before_0012.txt" "$WORK/after_0012_down.txt" > "$WORK/diff_0012.txt"; then
            pass "down: 202611220012 restores spend_tokens_for_order / _ticket, the checks, columns and config exactly"
        else
            fail "down: 202611220012 restores spend_tokens_for_order / _ticket, the checks, columns and config exactly" "$(cat "$WORK/diff_0012.txt" 2>/dev/null)"
        fi
    fi
    if [ "$m" = 202611210011_party_capacity_cancel ]; then
        snapshot_0011 > "$WORK/after_0011_down.txt" || fail "snapshot after 0011 down"
        if [ -s "$WORK/before_0011.txt" ] && diff -u "$WORK/before_0011.txt" "$WORK/after_0011_down.txt" > "$WORK/diff_0011.txt"; then
            pass "down: 202611210011 restores get_wallet, spend_tokens_for_ticket, party_set_status and the kinds exactly"
        else
            fail "down: 202611210011 restores get_wallet, spend_tokens_for_ticket, party_set_status and the kinds exactly" "$(cat "$WORK/diff_0011.txt" 2>/dev/null)"
        fi
    fi
    if [ "$m" = 202611170008_organizer_overview_admin_flag ]; then
        snapshot_0008 > "$WORK/after_0008_down.txt" || fail "snapshot after 0008 down"
        if [ -s "$WORK/before_0008.txt" ] && diff -u "$WORK/before_0008.txt" "$WORK/after_0008_down.txt" > "$WORK/diff_0008.txt"; then
            pass "down: 202611170008 restores 202611170007's organizer_overview exactly"
        else
            fail "down: 202611170008 restores 202611170007's organizer_overview exactly" "$(cat "$WORK/diff_0008.txt" 2>/dev/null)"
        fi
    fi
    if [ "$m" = 202611170007_organizer_roles ]; then
        snapshot_0007 > "$WORK/after_0007_down.txt" || fail "snapshot after 0007 down"
        if diff -u "$WORK/before_0007.txt" "$WORK/after_0007_down.txt" > "$WORK/diff_0007.txt"; then
            pass "down: 202611170007 restores the replaced functions, checks and columns exactly"
        else
            fail "down: 202611170007 restores the replaced functions, checks and columns exactly" "$(cat "$WORK/diff_0007.txt")"
        fi
    fi
    if [ "$m" = 202611170005_admin_receive_test_tokens ]; then
        snapshot_0005 > "$WORK/after_0005_down.txt" || fail "snapshot after 0005 down"
        if diff -u "$WORK/before_0005.txt" "$WORK/after_0005_down.txt" > "$WORK/diff_0005.txt"; then
            pass "down: 202611170005 restores the replaced functions, checks and config exactly"
        else
            fail "down: 202611170005 restores the replaced functions, checks and config exactly" "$(cat "$WORK/diff_0005.txt")"
        fi
    fi
    if [ "$m" = 202611170001_universal_tokens ]; then
        run_step "down: lot balance back in its per-event purse" sql -c "
            do \$\$ begin
              if (select p.balance from wallet.purses p join wallet.wallets w on w.id = p.wallet_id
                   where w.user_id = '$LEGACY_USER' and p.status = 'open') is distinct from 700 then
                raise exception 'purse not restored to 700';
              end if;
              if exists (select 1 from wallet_private.balance_drift) then raise exception 'drift after down'; end if;
            end \$\$"
    fi
done

left="$(sqlv -c "
    select string_agg(x, ', ') from (
      select 'schema ' || nspname as x from pg_namespace where nspname in ('wallet', 'wallet_private')
      union all
      select 'function ' || p.oid::regprocedure::text from pg_proc p
       where p.proname like 'wallet\_svc\_%' or p.proname = 'get_wallet_flags'
          or p.pronamespace::regnamespace::text in ('wallet', 'wallet_private')
      union all
      select 'relation ' || c.oid::regclass::text from pg_class c
       where c.relnamespace::regnamespace::text in ('wallet', 'wallet_private')
    ) s" 2>&1)"
if [ -z "$left" ]; then pass "down: no wallet objects remain"; else fail "down: no wallet objects remain" "$left"; fi

snapshot_objects > "$WORK/after_down.txt" || fail "post-down snapshot"
if diff -u "$WORK/baseline.txt" "$WORK/after_down.txt" > "$WORK/diff.txt"; then
    pass "down: database objects identical to pre-migration baseline"
else
    fail "down: database objects identical to pre-migration baseline" "$(cat "$WORK/diff.txt")"
fi

for m in "${UPS[@]}"; do run_step "re-apply up: $m" sql -f "$MIG/$m.sql"; done
run_step "re-applied schema works" sql -c "
    do \$\$ begin
      if (public.wallet_svc_open_events()->>'ok') <> 'true' then raise exception 'open_events failed'; end if;
      if (select count(*) from wallet.app_config) <> 14 then raise exception 'app_config not seeded'; end if;
      if (select value from wallet.app_config where key = 'test_tokens_enabled') <> 'false'::jsonb then
        raise exception 'test tokens on after a plain migration';
      end if;
      if wallet_private.expire_lots() <> 0 then raise exception 'expire_lots on an empty schema'; end if;
    end \$\$"

summary
[ "${#FAILED[@]}" -eq 0 ]
