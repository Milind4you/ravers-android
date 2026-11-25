-- Undo 0017: rebuild the legacy global token system from its original iOS SQL, then reload rows
-- from db-backups/2026-11-25_legacy_tokens_backup.json by hand if needed.
--   1) Run Ravers-ios/supabase/migrations/202611160001_global_tokens.sql
--   2) Run Ravers-ios/supabase/migrations/202611160002_token_checkout.sql
--   3) Run Ravers-ios/supabase/deploy_global_tokens.sql (gateway top-up functions)
-- public.connection_test and wallet_private.lot_expiry_before_0009 were test/backup tables and are not restored.
select 1;
