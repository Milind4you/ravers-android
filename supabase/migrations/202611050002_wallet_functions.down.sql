-- Reverses 202611050002_wallet_functions.sql: drops the public wrappers, get_wallet_flags()
-- and every wallet_private function that migration created. Tables and the ledger trigger
-- functions belong to 202611050001_wallet_core and are left in place.

drop function if exists public.get_wallet_flags();
drop function if exists public.wallet_svc_log_decline(uuid, text);
drop function if exists public.wallet_svc_find_replay(uuid, uuid, bigint, bigint, text, bigint);
drop function if exists public.wallet_svc_flags_for(uuid);
drop function if exists public.wallet_svc_key_for_verify(bigint);
drop function if exists public.wallet_svc_settlement(uuid, int);
drop function if exists public.wallet_svc_close_event(uuid, int, boolean);
drop function if exists public.wallet_svc_unfreeze_wallet(uuid, uuid, text);
drop function if exists public.wallet_svc_freeze_wallet(uuid, uuid, text);
drop function if exists public.wallet_svc_reverse_payment(uuid, uuid, uuid, text, text);
drop function if exists public.wallet_svc_till_payments(uuid, uuid, int);
drop function if exists public.wallet_svc_redeem(uuid, uuid, bigint, bigint, uuid, int, bigint, text, bigint);
drop function if exists public.wallet_svc_till_sync(uuid, uuid);
drop function if exists public.wallet_svc_till_context(uuid, uuid);
drop function if exists public.wallet_svc_register_till(uuid, int, uuid, text, bytea);
drop function if exists public.wallet_svc_topup_owner(uuid);
drop function if exists public.wallet_svc_credit_topup(text, text, bigint);
drop function if exists public.wallet_svc_create_topup(uuid, int, bigint, text, text);
drop function if exists public.wallet_svc_open_events();
drop function if exists public.wallet_svc_get_wallet(uuid);
drop function if exists public.wallet_svc_register_key(uuid, bytea, text);

drop function if exists wallet_private.flags_for(uuid);
drop function if exists wallet_private.log_decline(uuid, text);
drop function if exists wallet_private.find_replay(uuid, uuid, bigint, bigint, text, bigint);
drop function if exists wallet_private.key_for_verify(bigint);
drop function if exists wallet_private.cfg_int_or_null(text);
drop function if exists wallet_private.settlement(uuid, int);
drop function if exists wallet_private.close_event(uuid, int, boolean);
drop function if exists wallet_private.unfreeze_wallet(uuid, uuid, text);
drop function if exists wallet_private.freeze_wallet(uuid, uuid, text);
drop function if exists wallet_private.reverse_payment(uuid, uuid, uuid, text, text);
drop function if exists wallet_private.till_payments(uuid, uuid, int);
drop function if exists wallet_private.redeem(uuid, uuid, bigint, bigint, uuid, int, bigint, text, bigint);
drop function if exists wallet_private.till_sync(uuid, uuid);
drop function if exists wallet_private.till_context(uuid, uuid);
drop function if exists wallet_private.register_till(uuid, int, uuid, text, bytea);
drop function if exists wallet_private.topup_owner(uuid);
drop function if exists wallet_private.credit_topup(text, text, bigint);
drop function if exists wallet_private.create_topup(uuid, int, bigint, text, text);
drop function if exists wallet_private.open_events();
drop function if exists wallet_private.get_wallet(uuid);
drop function if exists wallet_private.register_key(uuid, bytea, text);

drop function if exists wallet_private.redeem_decline(uuid, text);
drop function if exists wallet_private.till_auth(uuid, uuid);
drop function if exists wallet_private.ledger_post(text, uuid, int, text, text, text, text, bigint);
drop function if exists wallet_private.ensure_wallet(uuid);
drop function if exists wallet_private.is_valid_pubkey(bytea);
drop function if exists wallet_private.is_admin(uuid);
drop function if exists wallet_private.grace();
drop function if exists wallet_private.purse_account(uuid, int);
drop function if exists wallet_private.b64(bytea);
drop function if exists wallet_private.err(text);
drop function if exists wallet_private.now_ms();
drop function if exists wallet_private.cfg_int(text);
drop function if exists wallet_private.cfg(text);

