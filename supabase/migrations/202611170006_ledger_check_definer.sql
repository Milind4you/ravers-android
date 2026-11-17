-- Fix: token checkout failed with "permission denied for table ledger_entries".
--
-- wallet_private.ledger_check_balanced() is the commit-time (deferred) check behind the constraint triggers
-- ledger_entries_balanced / ledger_txns_balanced. Deferred triggers fire at COMMIT, after the SECURITY
-- DEFINER RPC that wrote the ledger has returned, so the check runs as the calling role. That was fine while
-- only service_role (Edge Functions) wrote the ledger; spend_tokens_for_order / spend_tokens_for_ticket are
-- called through PostgREST as `authenticated`, which has no SELECT on wallet.ledger_entries, so every token
-- payment rolled back at commit. Same for the sign-up test-token grant (runs as supabase_auth_admin).
--
-- The check now runs as the function owner. It only reads entries of the txn being inserted and raises or
-- returns null, so definer rights expose nothing. Trigger functions cannot be called directly; EXECUTE is
-- still revoked from everyone. Reverse with 202611170006_ledger_check_definer.down.sql.

alter function wallet_private.ledger_check_balanced() security definer;
revoke all on function wallet_private.ledger_check_balanced() from public, anon, authenticated, service_role;
