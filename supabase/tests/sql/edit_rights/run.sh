#!/usr/bin/env bash
# Party edit rights (202612230038), on a local database that has the live organizer rules. Local Postgres only.
#   supabase/tests/sql/edit_rights/run.sh
# Env (defaults): PGBIN=/Applications/Postgres.app/Contents/Versions/latest/bin PGHOST=127.0.0.1 PGPORT=54329
#                 PGUSER=postgres IOS_MIG=<iOS repo>/supabase/migrations (Host a Party lives there)
# Drops + recreates EDIT_TEST_DB (edit_rights_test): setup, up, up again, tests, down, compare, up.
# ONLY_TEST=1 runs the tests without the migration (they must fail).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
SQL="$(cd "$HERE/.." && pwd)"
M="$(cd "$HERE/../../../migrations" && pwd)"
IOS_MIG="${IOS_MIG:-$(cd "$M/../../.." && pwd)/ios/supabase/migrations}"
PGBIN="${PGBIN:-/Applications/Postgres.app/Contents/Versions/latest/bin}"
export PGHOST="${PGHOST:-127.0.0.1}" PGPORT="${PGPORT:-54329}" PGUSER="${PGUSER:-postgres}"
export PGOPTIONS="-c client_min_messages=error"
DB="${EDIT_TEST_DB:-edit_rights_test}"
unset PGPASSWORD PGSERVICE
case "$PGHOST" in
    127.0.0.1|localhost|::1|/*) ;;
    *) echo "refusing to run against non-local host $PGHOST"; exit 2 ;;
esac
sql() { "$PGBIN/psql" -X -q -At -v ON_ERROR_STOP=1 "$@" >/dev/null; }
up() { ls "$M/$1"_*.sql | grep -v '\.down\.sql$'; }

sql -d postgres -c "drop database if exists $DB" -c "create database $DB"
export PGDATABASE="$DB"
sql -f "$SQL/bootstrap.sql"
sql -c "create or replace function storage.foldername(name text) returns text[] language sql immutable as
          \$\$ select (string_to_array(name, '/'))[1 : array_length(string_to_array(name, '/'), 1) - 1] \$\$;
        grant usage on schema storage to authenticated;
        grant select, insert, update, delete on storage.objects to authenticated;"
for f in 202611050001 202611050002 202611170001 202611170002 202611170003 202611170004 202611170005 202611170006 \
         202611170007 202611170008 202611210009 202611210010 202611210011 202611220012 202611220013 202611240015 \
         202611260018 202611260019 202611260020 202611260021 202611260022; do
    sql -f "$(up $f)"
done
# From these two only the functions the organizer rules use (the rest needs the social tables).
awk '/function public.organizer_overview\(/{p=1} p{print} p&&/^\$\$;/{exit}' "$(up 202611270025)" | sql
awk '/function wallet_private.rate_limit\(/{p=1} p{print} p&&/^\$function\$;/{exit}' "$(up 202611270027)" | sql
sql -f "$IOS_MIG/202612140001_host_party_approval.sql"
sql -f "$(up 202612150028)"
sql -f "$SQL/helpers.sql"

if [ "${ONLY_TEST:-}" = 1 ]; then sql -f "$HERE/test.sql"; exit; fi

snapshot() {
    "$PGBIN/psql" -X -q -At -v ON_ERROR_STOP=1 -c "
      select p.oid::regprocedure::text || E'\n' || pg_get_functiondef(p.oid) || coalesce(p.proacl::text, '-')
        from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname in ('public', 'wallet_private') and p.prokind = 'f'
      union all select conrelid::regclass::text || ' ' || conname || ' ' || pg_get_constraintdef(oid) from pg_constraint
                 where conrelid in ('wallet.admin_role_log'::regclass, 'wallet.party_admins'::regclass)
      union all select 'column ' || column_name || ' ' || data_type from information_schema.columns
                 where table_schema = 'wallet' and table_name = 'party_admins'
      order by 1"
}
UP="$(up 202612230038)"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/edit_rights.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
snapshot > "$WORK/before"
sql -1 -f "$UP"
sql -1 -f "${UP%.sql}.down.sql"
snapshot > "$WORK/down"
diff "$WORK/before" "$WORK/down" >/dev/null || { echo "FAIL  down: the old rules are not back"; diff "$WORK/before" "$WORK/down" | head -40; exit 1; }
echo "PASS  up, then down puts back exactly the old rules"
sql -1 -f "$UP"
snapshot > "$WORK/up1"
sql -1 -f "$UP"
snapshot > "$WORK/up2"
cmp -s "$WORK/up1" "$WORK/up2" || { echo "FAIL  running it twice changes something"; exit 1; }
echo "PASS  up can run twice"
sql -f "$HERE/test.sql"
echo "PASS  who can do what"
sql -1 -f "${UP%.sql}.down.sql"
echo "PASS  down works after switches were used (the log is kept)"
sql -1 -f "$UP"
echo "PASS  up again"
