# Task 1 report: lots schema and balance migration

## Implemented
- `supabase/migrations/202611170001_universal_tokens.sql`: tables wallet.lots / lot_spends / catalog_prices (RLS on, service_role select only), app_config `token_lot_months = 3`, topups.eid nullable, ledger account_type check widened (store_revenue, ticket_revenue), `wallet_private.balance_drift` rewritten (universal part: open lots vs ledger '<wid>'; legacy part kept for per-event purses still written by the 202611050002 functions, restricted to ledger accounts containing ':'), idempotent `wallet_private.migrate_purses_to_lots() returns int` (per open purse with balance > 0: adjustment purse_account -> '<wid>', purse set balance 0 / closed, forfeited untouched; one lot per wallet, merged into an existing open topup-less lot, expiry now() + token_lot_months months), called once at the end of the migration.
- `.down.sql`: moves lot remaining back to the latest-ending purse via adjustment, reopens closed purses on open events, restores old view/checks/eid not null, drops function/tables/config row. Refuses (explicit exception) if null-eid topups or store/ticket revenue entries exist.
- run.sh: new migration in apply / down / re-apply; app_config count 10 -> 11 after re-apply. helpers.sql: `tst.lots_of`.
- Tests: new `13_lots.sql`; 01_schema_privileges counts updated (20 tables, 11 config rows, 37 wallet_private functions); concurrency.sh "rejected txns were not persisted" now counts adjustments with `eid is null` (migration adjustments carry an eid).

## TDD
- RED: suite with the migration line removed from the apply list: `FAIL  test helpers` (tst.lots_of references missing wallet.lots), `passed: 8 failed: 1`.
- GREEN: `bash supabase/tests/sql/run.sh` -> `passed: 73   failed: 0  RESULT: PASS` (down scripts leave objects identical to baseline; re-apply works).

## Concerns
- Drift view keeps a legacy per-event branch so tests/concurrency using old functions stay drift-free; Task 2 can drop it once functions stop writing per-event purses.
- Down reopens only purses on open events; target purse for restored balance is forced open.
- No 202611050002 function bodies changed.
