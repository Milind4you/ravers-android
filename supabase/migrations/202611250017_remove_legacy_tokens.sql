-- 0017 remove the legacy iOS "global token" system and leftover test tables.
-- Rave Tokens live in the wallet schema (0001-0013); neither app nor any repo Edge Function uses these.
-- Their rows (test data only; the Cashfree payments in them were sandbox) were saved to
-- db-backups/2026-11-25_legacy_tokens_backup.json before this ran.
-- Kept on purpose: public.token_catalog and order_begin/confirm_gateway_payment, still used by the
-- older order-payment / cashfree-webhook Edge Functions.

drop trigger if exists guard_profile_token_totals on public.profiles;
drop trigger if exists sync_profile_token_totals on public.token_accounts;

drop view if exists public.token_receiver_summary;

drop function if exists public.global_token_abort_gateway_checkout(p_id uuid);
drop function if exists public.global_token_actor();
drop function if exists public.global_token_admin_data();
drop function if exists public.global_token_attach_checkout(p_id uuid, p_session_id text, p_url text);
drop function if exists public.global_token_begin_paid_topup(p_user uuid, p_id uuid, p_amount integer, p_gateway text);
drop function if exists public.global_token_cancel_payment(p_id uuid);
drop function if exists public.global_token_cancel_topup(p_id uuid);
drop function if exists public.global_token_checkout(p_id uuid, p_kind text, p_payload jsonb);
drop function if exists public.global_token_confirm_gateway_topup(p_gateway text, p_session_id text, p_payment_id text, p_amount_paise bigint, p_currency text);
drop function if exists public.global_token_create_payment(p_id uuid, p_amount integer, p_minutes integer);
drop function if exists public.global_token_ensure(p_user uuid);
drop function if exists public.global_token_expire(p_user uuid);
drop function if exists public.global_token_fail_gateway_topup(p_gateway text, p_session_id text, p_status text);
drop function if exists public.global_token_is_admin();
drop function if exists public.global_token_redeem(p_qr text, p_confirm boolean);
drop function if exists public.global_token_request_topup(p_id uuid, p_amount integer);
drop function if exists public.global_token_review_topup(p_id uuid, p_confirm boolean, p_reference text);
drop function if exists public.global_token_set_receiver(p_identifier text, p_enabled boolean);
drop function if exists public.global_token_snapshot();
drop function if exists public.guard_profile_token_totals();
drop function if exists public.sync_profile_token_totals();

drop table if exists public.token_account_ledger;
drop table if exists public.token_payment_intents;
drop table if exists public.token_purchases;
drop table if exists public.token_receiver_approvals;
drop table if exists public.token_topups;
drop table if exists public.token_admin_audit;
drop table if exists public.token_admins;
drop table if exists public.token_accounts;
drop table if exists public.connection_test;
drop table if exists wallet_private.lot_expiry_before_0009;

-- Token totals copied onto profiles by the old system; the wallet keeps balances itself.
alter table public.profiles
  drop column if exists token_balance,
  drop column if exists token_reserved,
  drop column if exists token_total_added,
  drop column if exists token_total_sent,
  drop column if exists token_total_received,
  drop column if exists token_total_spent;

comment on table public.token_catalog is 'STORE · Optional stock limits for store products (empty = unlimited). Used by the order-payment checkout.';
