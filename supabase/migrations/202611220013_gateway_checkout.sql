-- Cashfree payments, step 3: the small SQL the edge pay / confirm / webhook routes need on top of
-- 202611220012 (docs/superpowers/specs/2026-11-21-cashfree-payments-design.md, "Edge routes" and
-- "Builder's calls"). All service_role only, through public wrappers.
--
-- gateway_ref_total(user, kind, ref): the client-written total of the caller's order / ticket (kind order |
--   ticket), so the edge can create the Cashfree order for it; open_gateway_order then re-checks it against
--   wallet.catalog_prices (PRICE_MISMATCH). Someone else's or a missing row is NOT_FOUND. {ok, amount}.
-- checkout_customer(user, phone): the Cashfree customer details. A non-null phone must already be the
--   normalised 10 digits (the edge strips +91 / 0) and is saved to public.profiles.phone (no profile row:
--   nothing saved, the phone is still returned). Returns {ok, phone (the given one, else the profile's raw
--   phone, else null; the edge normalises it), email (the profile's, else the auth email, else null)}.
-- fail_gateway_order(gateway_order_id): marks a 'created' gateway order 'failed' (the Cashfree order could
--   not be created, or Cashfree says it expired / was terminated) so the ref can get a new one. A row in any
--   other state is left alone. {ok, status} | NOT_FOUND.
-- gateway_amount_alert(gateway_order_id, payment_id, paid_amount numeric, currency text): a signed payment
--   that cannot be credited: an amount that is not a whole positive number of rupees (it cannot reach
--   credit_gateway_order, bigint), a missing amount (null), or a currency other than INR. Records the same
--   'gateway_amount_mismatch' alert credit_gateway_order would (once per payment id; detail adds currency)
--   and answers AMOUNT_MISMATCH; nothing is credited. NOT_FOUND for an unknown gateway order.
-- payment_config(): {ok, token_loads_enabled} (app_config token_loads_enabled; missing or not a boolean
--   reads as false). The edge refuses top-ups in cashfree_production when it is false.
--
-- Reverse with 202611220013_gateway_checkout.down.sql.

create function wallet_private.gateway_ref_total(p_user uuid, p_kind text, p_ref uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_total bigint;
begin
    if p_user is null or p_ref is null or p_kind is null or p_kind not in ('order', 'ticket') then
        return wallet_private.err('BAD_REQUEST');
    end if;
    if p_kind = 'order' then
        select o.total into v_total from public.orders o where o.id = p_ref and o.user_id = p_user;
    else
        select t.total into v_total from public.tickets t where t.id = p_ref and t.user_id = p_user;
    end if;
    if v_total is null then
        return wallet_private.err('NOT_FOUND');
    end if;
    return jsonb_build_object('ok', true, 'amount', v_total);
end;
$$;

create function wallet_private.checkout_customer(p_user uuid, p_phone text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_phone text;
    v_email text;
begin
    if p_user is null or (p_phone is not null and p_phone !~ '^[0-9]{10}$') then
        return wallet_private.err('BAD_REQUEST');
    end if;
    if p_phone is not null then
        update public.profiles pr set phone = p_phone where pr.id = p_user and pr.phone is distinct from p_phone;
    end if;
    select nullif(btrim(pr.phone), ''), nullif(btrim(pr.email), '') into v_phone, v_email
      from public.profiles pr where pr.id = p_user;
    if v_email is null then
        select nullif(btrim(u.email), '') into v_email from auth.users u where u.id = p_user;
    end if;
    return jsonb_build_object('ok', true, 'phone', coalesce(p_phone, v_phone), 'email', v_email);
end;
$$;

create function wallet_private.fail_gateway_order(p_gateway_order_id text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_status text;
begin
    update wallet.gateway_orders g set status = 'failed'
     where g.gateway_order_id = p_gateway_order_id and g.status = 'created';
    select g.status into v_status from wallet.gateway_orders g where g.gateway_order_id = p_gateway_order_id;
    if v_status is null then
        return wallet_private.err('NOT_FOUND');
    end if;
    return jsonb_build_object('ok', true, 'status', v_status);
end;
$$;

create function wallet_private.gateway_amount_alert(p_gateway_order_id text, p_payment_id text, p_paid_amount numeric,
                                                   p_currency text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r record;
begin
    if coalesce(p_payment_id, '') = '' or length(p_payment_id) > 128 then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select g.id, g.amount into r from wallet.gateway_orders g where g.gateway_order_id = p_gateway_order_id;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    perform wallet_private.gateway_alert('gateway_amount_mismatch', r.id,
        jsonb_build_object('gateway_order_id', p_gateway_order_id, 'payment_id', p_payment_id,
                           'amount', r.amount, 'paid_amount', p_paid_amount, 'currency', p_currency));
    return wallet_private.err('AMOUNT_MISMATCH');
end;
$$;

create function wallet_private.payment_config()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select jsonb_build_object('ok', true, 'token_loads_enabled',
                              coalesce(wallet_private.cfg('token_loads_enabled') = 'true'::jsonb, false));
$$;

-- ===========================================================================
-- public wrappers (service_role only)
-- ===========================================================================

create function public.wallet_svc_gateway_ref_total(p_user uuid, p_kind text, p_ref uuid)
returns jsonb language sql stable security definer set search_path = ''
as $$ select wallet_private.gateway_ref_total(p_user, p_kind, p_ref); $$;

create function public.wallet_svc_checkout_customer(p_user uuid, p_phone text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.checkout_customer(p_user, p_phone); $$;

create function public.wallet_svc_fail_gateway_order(p_gateway_order_id text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.fail_gateway_order(p_gateway_order_id); $$;

create function public.wallet_svc_gateway_amount_alert(p_gateway_order_id text, p_payment_id text, p_paid_amount numeric,
                                                       p_currency text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.gateway_amount_alert(p_gateway_order_id, p_payment_id, p_paid_amount, p_currency); $$;

create function public.wallet_svc_payment_config()
returns jsonb language sql stable security definer set search_path = ''
as $$ select wallet_private.payment_config(); $$;

-- ===========================================================================
-- Privileges
-- ===========================================================================

revoke all on function wallet_private.gateway_ref_total(uuid, text, uuid)               from public, anon, authenticated, service_role;
revoke all on function wallet_private.checkout_customer(uuid, text)                     from public, anon, authenticated, service_role;
revoke all on function wallet_private.fail_gateway_order(text)                          from public, anon, authenticated, service_role;
revoke all on function wallet_private.gateway_amount_alert(text, text, numeric, text)         from public, anon, authenticated, service_role;
revoke all on function wallet_private.payment_config()                                  from public, anon, authenticated, service_role;

revoke all on function public.wallet_svc_gateway_ref_total(uuid, text, uuid)            from public, anon, authenticated;
revoke all on function public.wallet_svc_checkout_customer(uuid, text)                  from public, anon, authenticated;
revoke all on function public.wallet_svc_fail_gateway_order(text)                       from public, anon, authenticated;
revoke all on function public.wallet_svc_gateway_amount_alert(text, text, numeric, text)      from public, anon, authenticated;
revoke all on function public.wallet_svc_payment_config()                               from public, anon, authenticated;
grant execute on function public.wallet_svc_gateway_ref_total(uuid, text, uuid)         to service_role;
grant execute on function public.wallet_svc_checkout_customer(uuid, text)               to service_role;
grant execute on function public.wallet_svc_fail_gateway_order(text)                    to service_role;
grant execute on function public.wallet_svc_gateway_amount_alert(text, text, numeric, text)   to service_role;
grant execute on function public.wallet_svc_payment_config()                            to service_role;
