-- Token checkout: spend_tokens_for_order / spend_tokens_for_ticket (202611170003), called as the
-- signed-in user (role authenticated + request.jwt.claim.sub, like PostgREST). Orders and tickets are
-- inserted as superuser (the app inserts them through RPCs outside this suite).

-- Calls an RPC as user p_user through role authenticated, then switches back. TEST ONLY (session temp).
create function pg_temp.spend_as(p_user uuid, p_fn text, p_id uuid) returns jsonb language plpgsql as $$
declare j jsonb;
begin
    perform set_config('request.jwt.claim.sub', coalesce(p_user::text, ''), false);
    execute 'set role authenticated';
    execute format('select public.%I($1)', p_fn) into j using p_id;
    execute 'reset role';
    perform set_config('request.jwt.claim.sub', '', false);
    return j;
end;
$$;

create function pg_temp.mk_order(p_user uuid, p_items jsonb, p_total int) returns uuid language sql as $$
    insert into public.orders (user_id, items, shipping_address, total, payment_method, checkout_source)
    values (p_user, p_items, '{"city": "Bengaluru"}'::jsonb, p_total, 'upi', 'direct')
    returning id;
$$;

create function pg_temp.item(p_product text, p_price int, p_qty int) returns jsonb language sql immutable as $$
    select jsonb_build_object('id', 'line-' || p_product,
                              'product', jsonb_build_object('id', p_product, 'name', upper(p_product), 'price', p_price),
                              'quantity', p_qty);
$$;

create function pg_temp.mk_ticket(p_user uuid, p_event text, p_tier text, p_price int, p_qty int) returns uuid language sql as $$
    insert into public.tickets (user_id, event_id, event, tier, quantity, total)
    values (p_user, p_event, jsonb_build_object('id', p_event, 'name', upper(p_event)),
            jsonb_build_object('id', p_tier, 'name', p_tier, 'price', p_price), p_qty, p_price * p_qty)
    returning id;
$$;

-- ---------------------------------------------------------------- functions, grants, price table
do $$
declare
    f text;
begin
    foreach f in array array['public.spend_tokens_for_order(uuid)', 'public.spend_tokens_for_ticket(uuid)'] loop
        perform tst.eq((select prosecdef from pg_proc where oid = f::regprocedure), true, f || ' security definer');
        perform tst.eq((select 'search_path=""' = any(proconfig) from pg_proc where oid = f::regprocedure), true, f || ' search_path');
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), true, 'authenticated executes ' || f);
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, 'anon cannot execute ' || f);
        perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), false, 'service_role cannot execute ' || f);
        perform tst.eq(exists (select 1 from pg_proc p, aclexplode(coalesce(p.proacl, acldefault('f', p.proowner))) a
                                where p.oid = f::regprocedure and a.grantee = 0), false, f || ' not granted to PUBLIC');
    end loop;
    perform tst.eq(has_function_privilege('service_role', 'wallet_private.charge_tokens(uuid, bigint, text, uuid, text)', 'EXECUTE'),
                   false, 'charge_tokens: no EXECUTE for service_role');
    perform tst.eq((select count(*) from pg_proc p, aclexplode(p.proacl) a
                     where p.oid = 'wallet_private.charge_tokens(uuid, bigint, text, uuid, text)'::regprocedure
                       and a.grantee <> p.proowner), 0::bigint, 'charge_tokens: granted to nobody but its owner');
    perform tst.eq(pg_get_constraintdef((select oid from pg_constraint where conname = 'orders_payment_method_check')) like '%tokens%',
                   true, 'orders_payment_method_check allows tokens');
    -- the seed carries the app catalog (11 + 10 rows checked in 00/below)
    perform tst.eq((select price from wallet.catalog_prices where kind = 'product' and ref = 'sin-1'), 4999::bigint, 'seed: sin-1 price');
    perform tst.eq((select price from wallet.catalog_prices where kind = 'pass' and ref = 'evt-void-frequency:pit'), 1299::bigint,
                   'seed: void frequency front pit price');
    perform tst.eq((select count(*) from wallet.catalog_prices where kind = 'pass'), 10::bigint, 'seed: 10 pass prices');
    perform tst.eq((select count(*) from wallet.catalog_prices where kind = 'product'), 10::bigint, 'seed: 10 product prices');
end;
$$;

-- ---------------------------------------------------------------- orders
do $$
declare
    u    uuid := tst.mk_user('00000014-0000-4000-8000-000000000001', 'checkout14@test');
    u2   uuid := tst.mk_user('00000014-0000-4000-8000-000000000002', 'checkout14b@test');
    us   uuid := tst.mk_user('00000014-0000-4000-8000-000000000003', 'checkout14s@test');
    wid  uuid;
    o    uuid;
    o2   uuid;
    j    jsonb;
    n    bigint;
begin
    perform tst.eq(tst.topup(u, 5000), 5000::bigint, 'u funded 5000');
    wid := tst.wallet_of(u);

    -- order_paid_in_full: SIN-1 x1 = 4999
    o := pg_temp.mk_order(u, jsonb_build_array(pg_temp.item('sin-1', 4999, 1)), 4999);
    j := pg_temp.spend_as(u, 'spend_tokens_for_order', o);
    perform tst.ok(j, 'order_paid_in_full');
    perform tst.eq((j->>'balance')::bigint, 1::bigint, 'order_paid_in_full: balance 1');
    perform tst.eq(j ? 'paid_at', true, 'order_paid_in_full: paid_at returned');
    perform tst.eq(tst.balance(u), 1::bigint, 'order_paid_in_full: wallet balance 1');
    perform tst.eq((select payment_status || '/' || payment_method from public.orders where id = o), 'paid/tokens',
                   'order_paid_in_full: order paid with tokens');
    perform tst.eq((select e.amount from wallet.ledger_entries e join wallet.ledger_txns t on t.id = e.txn_id
                     where t.kind = 'order' and t.ref_id = o and e.account_type = 'store_revenue' and e.account_id = 'ravers'),
                   4999::bigint, 'order_paid_in_full: store_revenue +4999');
    perform tst.eq((select e.amount from wallet.ledger_entries e join wallet.ledger_txns t on t.id = e.txn_id
                     where t.kind = 'order' and t.ref_id = o and e.account_type = 'purse' and e.account_id = wid::text),
                   -4999::bigint, 'order_paid_in_full: purse -4999');
    perform tst.eq((select -sum(amount)::bigint from wallet.lot_spends where kind = 'order' and ref_id = o), 4999::bigint,
                   'order_paid_in_full: lot_spends 4999');
    perform tst.eq((select h->>'type' from jsonb_array_elements(public.wallet_svc_get_wallet(u)->'history') h
                     where (h->>'id')::uuid = o), 'order', 'order_paid_in_full: in wallet history');

    -- order_idempotent: second call ok, nothing debited again
    j := pg_temp.spend_as(u, 'spend_tokens_for_order', o);
    perform tst.ok(j, 'order_idempotent');
    perform tst.eq((j->>'balance')::bigint, 1::bigint, 'order_idempotent: balance unchanged');
    perform tst.eq(tst.balance(u), 1::bigint, 'order_idempotent: wallet balance 1');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'order' and ref_id = o), 1::bigint, 'order_idempotent: one txn');

    -- order_short: 600 against SIN-1 -> INSUFFICIENT_FUNDS, order still pending, nothing written
    perform tst.eq(tst.topup(u2, 600), 600::bigint, 'u2 funded 600');
    o2 := pg_temp.mk_order(u2, jsonb_build_array(pg_temp.item('sin-1', 4999, 1)), 4999);
    perform tst.code(pg_temp.spend_as(u2, 'spend_tokens_for_order', o2), 'INSUFFICIENT_FUNDS', 'order_short');
    perform tst.eq((select payment_status || '/' || payment_method from public.orders where id = o2), 'pending/upi', 'order_short: still pending');
    perform tst.eq(tst.balance(u2), 600::bigint, 'order_short: balance 600');
    perform tst.eq((select count(*) from wallet.lot_spends where ref_id = o2), 0::bigint, 'order_short: no lot_spends');
    perform tst.eq((select count(*) from wallet.ledger_txns where ref_id = o2), 0::bigint, 'order_short: no txn');

    -- order_not_owner: u2 cannot pay (or learn about) u's order; u cannot pay u2's
    perform tst.code(pg_temp.spend_as(u2, 'spend_tokens_for_order', o), 'NOT_FOUND', 'order_not_owner (paid order)');
    perform tst.code(pg_temp.spend_as(u, 'spend_tokens_for_order', o2), 'NOT_FOUND', 'order_not_owner (pending order)');
    perform tst.code(pg_temp.spend_as(u, 'spend_tokens_for_order', gen_random_uuid()), 'NOT_FOUND', 'unknown order');
    perform tst.code(pg_temp.spend_as(null, 'spend_tokens_for_order', o2), 'BAD_REQUEST', 'no signed-in user');
    perform tst.code(pg_temp.spend_as(u2, 'spend_tokens_for_order', null), 'BAD_REQUEST', 'null order id');
    perform tst.eq(tst.balance(u2), 600::bigint, 'u2 balance untouched');

    -- order_price_mismatch: client edited the item price to 1 and the total to 1
    perform tst.eq(tst.topup(us, 5000), 5000::bigint, 'us funded 5000');
    o := pg_temp.mk_order(us, jsonb_build_array(pg_temp.item('sin-1', 1, 1)), 1);
    perform tst.code(pg_temp.spend_as(us, 'spend_tokens_for_order', o), 'PRICE_MISMATCH', 'order_price_mismatch');
    perform tst.eq(tst.balance(us), 5000::bigint, 'order_price_mismatch: no debit');
    perform tst.eq((select payment_status from public.orders where id = o), 'pending', 'order_price_mismatch: still pending');
    -- unknown product -> PRICE_MISMATCH
    o := pg_temp.mk_order(us, jsonb_build_array(pg_temp.item('no-such-product', 100, 1)), 100);
    perform tst.code(pg_temp.spend_as(us, 'spend_tokens_for_order', o), 'PRICE_MISMATCH', 'unknown product');
    -- the total must match exactly (no padding the total either)
    o := pg_temp.mk_order(us, jsonb_build_array(pg_temp.item('catalog-a', 1999, 1)), 2000);
    perform tst.code(pg_temp.spend_as(us, 'spend_tokens_for_order', o), 'PRICE_MISMATCH', 'total above the catalog price');
    -- malformed quantity -> BAD_REQUEST
    o := pg_temp.mk_order(us, jsonb_build_array(jsonb_set(pg_temp.item('catalog-a', 1999, 1), '{quantity}', '"two"')), 1999);
    perform tst.code(pg_temp.spend_as(us, 'spend_tokens_for_order', o), 'BAD_REQUEST', 'non-numeric quantity');
    o := pg_temp.mk_order(us, jsonb_build_array(pg_temp.item('catalog-a', 1999, 0)), 0);
    perform tst.code(pg_temp.spend_as(us, 'spend_tokens_for_order', o), 'BAD_REQUEST', 'zero quantity');
    o := pg_temp.mk_order(us, jsonb_build_array(jsonb_set(pg_temp.item('catalog-a', 1999, 1), '{quantity}', '1.5')), 2998);
    perform tst.code(pg_temp.spend_as(us, 'spend_tokens_for_order', o), 'BAD_REQUEST', 'fractional quantity');
    perform tst.eq(tst.balance(us), 5000::bigint, 'refused orders debit nothing');

    -- several lines: catalog-a x2 + catalog-c x1 = 3998 + 3499 = 7497 > 5000 -> short; 1999 x2 = 3998 fits
    o := pg_temp.mk_order(us, jsonb_build_array(pg_temp.item('catalog-a', 1999, 2), pg_temp.item('catalog-c', 3499, 1)), 7497);
    perform tst.code(pg_temp.spend_as(us, 'spend_tokens_for_order', o), 'INSUFFICIENT_FUNDS', 'multi-line order short');
    o := pg_temp.mk_order(us, jsonb_build_array(pg_temp.item('catalog-a', 1999, 2)), 3998);
    perform tst.eq((pg_temp.spend_as(us, 'spend_tokens_for_order', o)->>'balance')::bigint, 1002::bigint, 'quantity 2 charged 3998');

    -- not pending (card-paid / failed / cancelled) -> BAD_REQUEST, nothing debited
    o := pg_temp.mk_order(us, jsonb_build_array(pg_temp.item('catalog-a', 1999, 1)), 1999);
    update public.orders set payment_status = 'paid' where id = o;
    perform tst.code(pg_temp.spend_as(us, 'spend_tokens_for_order', o), 'BAD_REQUEST', 'card-paid order');
    o := pg_temp.mk_order(us, jsonb_build_array(pg_temp.item('catalog-a', 1999, 1)), 1999);
    update public.orders set status = 'Cancelled' where id = o;
    perform tst.code(pg_temp.spend_as(us, 'spend_tokens_for_order', o), 'BAD_REQUEST', 'cancelled order');
    perform tst.eq(tst.balance(us), 1002::bigint, 'not-pending orders debit nothing');

    -- an expired lot does not pay: expire us's only lot -> INSUFFICIENT_FUNDS and the lot is forfeited
    update wallet.lots set expires_at = now() - interval '1 second' where wallet_id = tst.wallet_of(us) and status = 'open';
    o := pg_temp.mk_order(us, jsonb_build_array(pg_temp.item('catalog-a', 1999, 1)), 1999);
    perform tst.code(pg_temp.spend_as(us, 'spend_tokens_for_order', o), 'INSUFFICIENT_FUNDS', 'expired lot does not pay');
    perform tst.eq((select count(*) from wallet.lots where wallet_id = tst.wallet_of(us) and status = 'expired'), 1::bigint,
                   'spend expired the lot first');

    -- user with no wallet at all
    perform tst.mk_user('00000014-0000-4000-8000-000000000004', 'checkout14n@test');
    o := pg_temp.mk_order('00000014-0000-4000-8000-000000000004', jsonb_build_array(pg_temp.item('catalog-a', 1999, 1)), 1999);
    perform tst.code(pg_temp.spend_as('00000014-0000-4000-8000-000000000004', 'spend_tokens_for_order', o),
                     'INSUFFICIENT_FUNDS', 'no wallet');
    perform tst.eq((select count(*) from wallet.wallets where user_id = '00000014-0000-4000-8000-000000000004'), 0::bigint,
                   'no wallet created by a refused spend');
end;
$$;

-- ---------------------------------------------------------------- tickets
do $$
declare
    u   uuid := tst.mk_user('00000014-0000-4000-8000-000000000011', 'ticket14@test');
    u2  uuid := tst.mk_user('00000014-0000-4000-8000-000000000012', 'ticket14b@test');
    wid uuid;
    t   uuid;
    t2  uuid;
    j   jsonb;
begin
    perform tst.eq(tst.topup(u, 4000), 4000::bigint, 'ticket user funded 4000');
    wid := tst.wallet_of(u);

    -- ticket_paid: VOID FREQUENCY Front Pit x1
    t := pg_temp.mk_ticket(u, 'evt-void-frequency', 'pit', 1299, 1);
    j := pg_temp.spend_as(u, 'spend_tokens_for_ticket', t);
    perform tst.ok(j, 'ticket_paid');
    perform tst.eq((j->>'balance')::bigint, 2701::bigint, 'ticket_paid: balance 2701');
    perform tst.eq((select payment_status || '/' || status from public.tickets where id = t), 'paid/Confirmed', 'ticket_paid: confirmed');
    perform tst.eq((select e.amount from wallet.ledger_entries e join wallet.ledger_txns x on x.id = e.txn_id
                     where x.kind = 'ticket' and x.ref_id = t and e.account_type = 'ticket_revenue' and e.account_id = 'ravers'),
                   1299::bigint, 'ticket_paid: ticket_revenue +1299');
    perform tst.eq((select x.eid from wallet.ledger_txns x where x.kind = 'ticket' and x.ref_id = t), null::int,
                   'ticket_paid: no wallet event needed');
    perform tst.eq((select -sum(amount)::bigint from wallet.lot_spends where kind = 'ticket' and ref_id = t), 1299::bigint,
                   'ticket_paid: lot_spends 1299');

    -- idempotent
    j := pg_temp.spend_as(u, 'spend_tokens_for_ticket', t);
    perform tst.ok(j, 'ticket idempotent');
    perform tst.eq((j->>'balance')::bigint, 2701::bigint, 'ticket idempotent: balance unchanged');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'ticket' and ref_id = t), 1::bigint, 'ticket idempotent: one txn');

    -- pending_test_booking_payable: a pending (test-mode) booking for another event, quantity 2
    t2 := pg_temp.mk_ticket(u, 'evt-bassment-004', 'p1', 899, 2);
    j := pg_temp.spend_as(u, 'spend_tokens_for_ticket', t2);
    perform tst.ok(j, 'pending_test_booking_payable');
    perform tst.eq((j->>'balance')::bigint, 903::bigint, 'pending_test_booking_payable: balance 903');
    perform tst.eq((select payment_status || '/' || status from public.tickets where id = t2), 'paid/Confirmed',
                   'pending_test_booking_payable: confirmed');

    -- price mismatch: tier price edited to 1 / unknown tier / unknown event
    t2 := pg_temp.mk_ticket(u, 'evt-bassment-005', 'deck', 1, 1);
    perform tst.code(pg_temp.spend_as(u, 'spend_tokens_for_ticket', t2), 'PRICE_MISMATCH', 'ticket price edited');
    delete from public.tickets where id = t2;
    -- an unknown tier of a party is refused at booking now (PARTY_UNAVAILABLE, 202611210011)
    begin
        t2 := pg_temp.mk_ticket(u, 'evt-bassment-005', 'nope', 500, 1);
        raise exception 'ASSERT FAILED: unknown tier booked';
    exception when sqlstate 'RVR04' then
        null;
    end;
    t2 := pg_temp.mk_ticket(u, 'evt-unknown', 'p1', 899, 1);
    perform tst.code(pg_temp.spend_as(u, 'spend_tokens_for_ticket', t2), 'PRICE_MISMATCH', 'unknown event');
    perform tst.eq(tst.balance(u), 903::bigint, 'ticket mismatches debit nothing');

    -- not owner / unknown / not pending
    t2 := pg_temp.mk_ticket(u2, 'evt-bassment-005', 'p1', 899, 1);
    perform tst.code(pg_temp.spend_as(u, 'spend_tokens_for_ticket', t2), 'NOT_FOUND', 'ticket not owner');
    perform tst.code(pg_temp.spend_as(u2, 'spend_tokens_for_ticket', t), 'NOT_FOUND', 'paid ticket not owner');
    perform tst.code(pg_temp.spend_as(u, 'spend_tokens_for_ticket', gen_random_uuid()), 'NOT_FOUND', 'unknown ticket');
    update public.tickets set payment_status = 'paid', status = 'Confirmed', code = 'CARD-1' where id = t2;
    perform tst.code(pg_temp.spend_as(u2, 'spend_tokens_for_ticket', t2), 'BAD_REQUEST', 'card-paid ticket');
    perform tst.code(pg_temp.spend_as(u2, 'spend_tokens_for_ticket', null), 'BAD_REQUEST', 'null ticket id');
    perform tst.eq(tst.balance(u), 903::bigint, 'refused tickets debit nothing');
    perform tst.eq((select count(*) from wallet.wallets where user_id = u2), 0::bigint, 'u2 still has no wallet');
end;
$$;

-- ---------------------------------------------------------------- frozen wallet
do $$
declare
    u   uuid := tst.mk_user('00000014-0000-4000-8000-000000000021', 'frozen14@test');
    o   uuid;
    t   uuid;
begin
    perform tst.eq(tst.topup(u, 5000), 5000::bigint, 'frozen user funded');
    update wallet.wallets set status = 'frozen', frozen_reason = 'lost phone' where user_id = u;
    o := pg_temp.mk_order(u, jsonb_build_array(pg_temp.item('catalog-a', 1999, 1)), 1999);
    perform tst.code(pg_temp.spend_as(u, 'spend_tokens_for_order', o), 'FROZEN', 'frozen_wallet (order)');
    t := pg_temp.mk_ticket(u, 'evt-void-frequency', 'p1', 799, 1);
    perform tst.code(pg_temp.spend_as(u, 'spend_tokens_for_ticket', t), 'FROZEN', 'frozen_wallet (ticket)');
    perform tst.eq(tst.balance(u), 5000::bigint, 'frozen_wallet: no debit');
    perform tst.eq((select payment_status from public.orders where id = o), 'pending', 'frozen_wallet: order pending');
    perform tst.eq((select payment_status from public.tickets where id = t), 'pending', 'frozen_wallet: ticket pending');
end;
$$;

-- ---------------------------------------------------------------- client_cannot_update_paid
-- As the signed-in owner, a direct UPDATE on orders / tickets is refused (SELECT-only grant): only the
-- SECURITY DEFINER spend RPCs can mark a row paid.
do $$
declare
    u     uuid := '00000014-0000-4000-8000-000000000021';
    o     uuid := (select id from public.orders where user_id = '00000014-0000-4000-8000-000000000021' limit 1);
    t     uuid := (select id from public.tickets where user_id = '00000014-0000-4000-8000-000000000021' limit 1);
    v_err text;
begin
    perform set_config('request.jwt.claim.sub', u::text, false);
    execute 'set role authenticated';
    perform tst.eq((select count(*) from public.orders where id = o), 1::bigint, 'owner can read own order');
    perform tst.eq((select count(*) from public.orders where user_id <> u), 0::bigint, 'owner reads only own orders');
    begin
        update public.orders set payment_status = 'paid', payment_method = 'tokens' where id = o;
        v_err := 'no error';
    exception when insufficient_privilege then v_err := sqlerrm; end;
    perform tst.eq(v_err like 'permission denied%', true, 'client_cannot_update_paid (orders): ' || v_err);
    begin
        update public.tickets set payment_status = 'paid', status = 'Confirmed' where id = t;
        v_err := 'no error';
    exception when insufficient_privilege then v_err := sqlerrm; end;
    perform tst.eq(v_err like 'permission denied%', true, 'client_cannot_update_paid (tickets): ' || v_err);
    begin
        insert into wallet.lot_spends (lot_id, kind, ref_id, amount) values (gen_random_uuid(), 'order', o, -1);
        v_err := 'no error';
    exception when insufficient_privilege then v_err := sqlerrm; end;
    perform tst.eq(v_err like 'permission denied%', true, 'client cannot write lot_spends: ' || v_err);
    execute 'reset role';
    perform set_config('request.jwt.claim.sub', '', false);
    perform tst.eq((select payment_status from public.orders where id = o), 'pending', 'order still pending after refused update');
end;
$$;
