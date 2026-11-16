#!/usr/bin/env bash
# Wallet DB test suite (local Postgres only). Usage:
#   supabase/tests/sql/run.sh
# Env (defaults): PGBIN=/Applications/Postgres.app/Contents/Versions/latest/bin PGHOST=127.0.0.1 PGPORT=54329
#                 PGUSER=postgres WALLET_TEST_DB=wallet_test
# Drops + recreates WALLET_TEST_DB, applies bootstrap, up migrations, seed, runs tests/*.sql,
# the concurrency tests, the down scripts (asserting nothing is left behind) and the up scripts again.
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
must "create database" "${PSQL[@]}" -d postgres -c "drop database if exists $DB" -c "create database $DB"
must "bootstrap (Supabase stubs)" sql -f "$HERE/bootstrap.sql"
snapshot_objects > "$WORK/baseline.txt" || { fail "baseline snapshot"; summary; exit 1; }
[ "$(wc -l < "$WORK/baseline.txt")" -gt 20 ] || { fail "baseline snapshot looks empty"; summary; exit 1; }
must "up: 202611050001_wallet_core" sql -f "$MIG/202611050001_wallet_core.sql"
must "up: 202611050002_wallet_functions" sql -f "$MIG/202611050002_wallet_functions.sql"
must "up: 202611170001_universal_tokens" sql -f "$MIG/202611170001_universal_tokens.sql"
must "owner auth user" sql -c "insert into auth.users (id, email, email_confirmed_at) values ('0000000f-0000-4000-8000-000000000001', '$OWNER_EMAIL', now())"
must "seed: wallet_sandbox.sql" sql -v owner_email="$OWNER_EMAIL" -f "$SUPA/seed/wallet_sandbox.sql"
must "seed: re-run is idempotent" sql -v owner_email="$OWNER_EMAIL" -f "$SUPA/seed/wallet_sandbox.sql"
run_step "seed: missing owner_email aborts without changes" bash -c '
    out="$("$0" -X -v ON_ERROR_STOP=1 -f "$1" 2>&1)"; echo "$out" | grep -q "pass -v owner_email"' \
    "$PGBIN/psql" "$SUPA/seed/wallet_sandbox.sql"
must "test helpers" sql -f "$HERE/helpers.sql"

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

# ---------------------------------------------------------------- down, verify, up again
run_step "drop test helpers" sql -c 'drop schema tst cascade'
run_step "down: 202611170001_universal_tokens" sql -f "$MIG/202611170001_universal_tokens.down.sql"
run_step "down: 202611050002_wallet_functions" sql -f "$MIG/202611050002_wallet_functions.down.sql"
run_step "down: 202611050001_wallet_core" sql -f "$MIG/202611050001_wallet_core.down.sql"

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

run_step "re-apply up: 202611050001_wallet_core" sql -f "$MIG/202611050001_wallet_core.sql"
run_step "re-apply up: 202611050002_wallet_functions" sql -f "$MIG/202611050002_wallet_functions.sql"
run_step "re-apply up: 202611170001_universal_tokens" sql -f "$MIG/202611170001_universal_tokens.sql"
run_step "re-applied schema works" sql -c "
    do \$\$ begin
      if (public.wallet_svc_open_events()->>'ok') <> 'true' then raise exception 'open_events failed'; end if;
      if (select count(*) from wallet.app_config) <> 11 then raise exception 'app_config not seeded'; end if;
    end \$\$"

summary
[ "${#FAILED[@]}" -eq 0 ]
