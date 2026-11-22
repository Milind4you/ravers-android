-- Edge checkout helpers (202611220013): gateway_ref_total, checkout_customer, fail_gateway_order,
-- gateway_amount_alert, payment_config.

create function pg_temp.mk_order(p_user uuid, p_total int) returns uuid language sql as $$
    insert into public.orders (user_id, items, shipping_address, total, payment_method, checkout_source)
    values (p_user, jsonb_build_array(jsonb_build_object('id', 'l1', 'product', jsonb_build_object('id', 'sin-1'),
                                                         'quantity', 1)),
            '{"city": "Pune"}'::jsonb, p_total, 'upi', 'direct')
    returning id;
$$;

-- ---------------------------------------------------------------- privileges
do $$
declare
    f text;
begin
    foreach f in array array['public.wallet_svc_gateway_ref_total(uuid, text, uuid)',
                             'public.wallet_svc_checkout_customer(uuid, text)',
                             'public.wallet_svc_fail_gateway_order(text)',
                             'public.wallet_svc_gateway_amount_alert(text, text, numeric, text)',
                             'public.wallet_svc_payment_config()'] loop
        perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), true, 'service_role executes ' || f);
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), false, 'authenticated cannot run ' || f);
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, 'anon cannot run ' || f);
    end loop;
end;
$$;

-- ---------------------------------------------------------------- ref total, customer, fail, amount alert, config
do $$
declare
    u   uuid := tst.mk_user('00000023-0000-4000-8000-000000000001', 'u1.23@test');
    o   uuid := tst.mk_user('00000023-0000-4000-8000-000000000002', 'u2.23@test');
    ord uuid := pg_temp.mk_order(u, 4999);
    j   jsonb;
    gid uuid;
begin
    -- gateway_ref_total: the caller's own row only
    j := public.wallet_svc_gateway_ref_total(u, 'order', ord);
    perform tst.ok(j, 'own order total');
    perform tst.eq((j->>'amount')::bigint, 4999::bigint, 'order total');
    perform tst.code(public.wallet_svc_gateway_ref_total(o, 'order', ord), 'NOT_FOUND', 'another user''s order');
    perform tst.code(public.wallet_svc_gateway_ref_total(u, 'ticket', ord), 'NOT_FOUND', 'not a ticket');
    perform tst.code(public.wallet_svc_gateway_ref_total(u, 'topup', ord), 'BAD_REQUEST', 'top-ups have no ref total');

    -- checkout_customer: no profile row -> the auth email, the given phone (not saved)
    j := public.wallet_svc_checkout_customer(u, null);
    perform tst.ok(j, 'customer without a profile');
    perform tst.eq(j->>'phone', null, 'no phone anywhere');
    perform tst.eq(j->>'email', 'u1.23@test', 'auth email');
    perform tst.code(public.wallet_svc_checkout_customer(u, '+919876543210'), 'BAD_REQUEST', 'phone must be normalised');
    perform tst.code(public.wallet_svc_checkout_customer(u, '98765'), 'BAD_REQUEST', 'phone must be 10 digits');
    insert into public.profiles (id, email, phone) values (u, 'me@profile.test', '');
    perform tst.eq(public.wallet_svc_checkout_customer(u, null)->>'phone', null, 'empty profile phone is none');
    j := public.wallet_svc_checkout_customer(u, '9876543210');
    perform tst.eq(j->>'phone' || '/' || (j->>'email'), '9876543210/me@profile.test', 'given phone, profile email');
    perform tst.eq((select phone from public.profiles where id = u), '9876543210', 'phone saved to the profile');
    perform tst.eq(public.wallet_svc_checkout_customer(u, null)->>'phone', '9876543210', 'profile phone next time');

    -- fail_gateway_order: created -> failed, the ref can be opened again; other states untouched
    j := public.wallet_svc_open_gateway_order(u, 'order', ord, 4999, 'cashfree', 't23_ord_1', now() + interval '30 minutes');
    perform tst.ok(j, 'open');
    gid := (j->>'id')::uuid;
    j := public.wallet_svc_fail_gateway_order('t23_ord_1');
    perform tst.eq(j->>'status', 'failed', 'marked failed');
    perform tst.eq(public.wallet_svc_fail_gateway_order('t23_ord_1')->>'status', 'failed', 'failing again is a no-op');
    perform tst.code(public.wallet_svc_fail_gateway_order('t23_nope'), 'NOT_FOUND', 'unknown gateway order');
    j := public.wallet_svc_open_gateway_order(u, 'order', ord, 4999, 'cashfree', 't23_ord_2', now() + interval '30 minutes');
    perform tst.eq((j->>'reused')::boolean, false, 'a failed order is not reused');
    perform tst.ok(public.wallet_svc_credit_gateway_order('t23_ord_2', 'pay_23_1', 4999, 'upi'), 'credit');
    perform tst.eq(public.wallet_svc_fail_gateway_order('t23_ord_2')->>'status', 'paid', 'a paid order stays paid');

    -- gateway_amount_alert: one alert per payment id, AMOUNT_MISMATCH, nothing credited
    perform tst.code(public.wallet_svc_gateway_amount_alert('t23_ord_1', 'pay_23_frac', 4999.5, 'INR'), 'AMOUNT_MISMATCH', 'alert');
    perform tst.code(public.wallet_svc_gateway_amount_alert('t23_ord_1', 'pay_23_frac', 4999.5, 'INR'), 'AMOUNT_MISMATCH', 'again');
    perform tst.eq((select count(*) from wallet.alerts where kind = 'gateway_amount_mismatch' and subject = gid::text),
                   1::bigint, 'alerted once');
    perform tst.eq((select detail->>'paid_amount' from wallet.alerts where kind = 'gateway_amount_mismatch'
                     and subject = gid::text), '4999.5', 'alert carries the reported amount');
    perform tst.code(public.wallet_svc_gateway_amount_alert('t23_nope', 'p', 1, 'INR'), 'NOT_FOUND', 'unknown order');
    perform tst.code(public.wallet_svc_gateway_amount_alert('t23_ord_1', '', 1, 'INR'), 'BAD_REQUEST', 'payment id required');
    -- a signed payment in another currency / with no amount: alerted the same way, once per payment id
    perform tst.code(public.wallet_svc_gateway_amount_alert('t23_ord_1', 'pay_23_usd', 4999, 'USD'), 'AMOUNT_MISMATCH', 'USD');
    perform tst.code(public.wallet_svc_gateway_amount_alert('t23_ord_1', 'pay_23_none', null, null), 'AMOUNT_MISMATCH', 'none');
    perform tst.eq((select detail->>'currency' || '/' || (detail->>'paid_amount') from wallet.alerts
                     where kind = 'gateway_amount_mismatch' and detail->>'payment_id' = 'pay_23_usd'), 'USD/4999', 'currency in detail');
    perform tst.eq((select count(*) from wallet.alerts where kind = 'gateway_amount_mismatch' and subject = gid::text),
                   3::bigint, 'one alert per payment id');
    perform tst.eq((select status from wallet.gateway_orders where gateway_order_id = 't23_ord_1'), 'failed', 'not credited');

    -- payment_config
    perform tst.eq((public.wallet_svc_payment_config()->>'token_loads_enabled')::boolean, true, 'token loads on by default');
    update wallet.app_config set value = 'false'::jsonb where key = 'token_loads_enabled';
    perform tst.eq((public.wallet_svc_payment_config()->>'token_loads_enabled')::boolean, false, 'token loads off');
    update wallet.app_config set value = '"yes"'::jsonb where key = 'token_loads_enabled';
    perform tst.eq((public.wallet_svc_payment_config()->>'token_loads_enabled')::boolean, false, 'not a boolean reads off');
    update wallet.app_config set value = 'true'::jsonb where key = 'token_loads_enabled';
end;
$$;
