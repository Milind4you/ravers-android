-- Reverses 202611220013_gateway_checkout.sql: drops the checkout helpers and their wrappers. Nothing else is
-- touched (gateway orders marked 'failed' stay failed; a saved profile phone stays saved).

drop function if exists public.wallet_svc_gateway_ref_total(uuid, text, uuid);
drop function if exists public.wallet_svc_checkout_customer(uuid, text);
drop function if exists public.wallet_svc_fail_gateway_order(text);
drop function if exists public.wallet_svc_gateway_amount_alert(text, text, numeric, text);
drop function if exists public.wallet_svc_payment_config();

drop function if exists wallet_private.gateway_ref_total(uuid, text, uuid);
drop function if exists wallet_private.checkout_customer(uuid, text);
drop function if exists wallet_private.fail_gateway_order(text);
drop function if exists wallet_private.gateway_amount_alert(text, text, numeric, text);
drop function if exists wallet_private.payment_config();
