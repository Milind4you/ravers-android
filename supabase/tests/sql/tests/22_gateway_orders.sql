-- Gateway orders and the idempotent credit (202611220012; docs/superpowers/specs/2026-11-21-cashfree-payments-design.md,
-- "Server" and "Builder's calls").
--   * wallet.gateway_orders: one row per gateway (Cashfree) order for a top-up, a store order or a party
--     pass; at most one 'created' row per (kind, ref_id).
--   * open_gateway_order checks the ref (owner, pending, catalog price = amount, party gate) and reuses an
--     unexpired 'created' row; an expired one is marked 'expired' and a new one is made.
--   * credit_gateway_order is idempotent on the gateway order: a top-up goes through credit_topup (a
--     12-month lot), an order / ticket is marked paid with its payment_method and posts one
--     'gateway_payment' txn gateway_clearing -> store_revenue / ticket_revenue. A ticket the party no longer
--     takes (cancelled, sold out, ticket Cancelled) is refunded as Rave Tokens (refund_ticket).
--   * expire_gateway_orders marks 'created' rows 5 minutes past expires_at 'expired'.

create function pg_temp.as_user(p_user uuid, p_sql text) returns jsonb language plpgsql as $$
declare j jsonb;
begin
    perform set_config('request.jwt.claim.sub', coalesce(p_user::text, ''), false);
    execute 'set role authenticated';
    execute p_sql into j;
    execute 'reset role';
    perform set_config('request.jwt.claim.sub', '', false);
    return j;
end;
$$;

create function pg_temp.save(p_user uuid, p jsonb) returns jsonb language sql as $$
    select pg_temp.as_user(p_user, format('select public.party_save(%L::jsonb)', p::text));
$$;

create function pg_temp.set_status(p_user uuid, p_id text, p_status text) returns jsonb language sql as $$
    select pg_temp.as_user(p_user, format('select public.party_set_status(%L, %L)', p_id, p_status));
$$;

create function pg_temp.party(p_id text, p_passes jsonb) returns jsonb language sql as $$
    select jsonb_build_object(
        'id', p_id, 'name', upper(p_id), 'venue', 'Hall 22', 'city', 'Pune',
        'starts_at', date_trunc('minute', now() + interval '10 days'),
        'ends_at', date_trunc('minute', now() + interval '10 days 7 hours'),
        'passes', p_passes, 'is_new', true);
$$;

create function pg_temp.pass(p_id text, p_price int, p_capacity int) returns jsonb language sql immutable as $$
    select jsonb_build_object('id', p_id, 'name', upper(p_id), 'price', p_price, 'capacity', p_capacity);
$$;

create function pg_temp.mk_ticket(p_user uuid, p_event text, p_tier text, p_price int, p_qty int, p_pay text,
                                  p_age interval default '0'::interval)
returns uuid language sql as $$
    insert into public.tickets (user_id, event_id, event, tier, quantity, total, payment_status, status, booked_at)
    values (p_user, p_event, jsonb_build_object('id', p_event, 'name', upper(p_event)),
            jsonb_build_object('id', p_tier, 'name', p_tier, 'price', p_price), p_qty, p_price * p_qty,
            p_pay, case p_pay when 'paid' then 'Confirmed' else 'Pending' end, now() - p_age)
    returning id;
$$;

create function pg_temp.mk_order(p_user uuid, p_items jsonb, p_total int) returns uuid language sql as $$
    insert into public.orders (user_id, items, shipping_address, total, payment_method, checkout_source)
    values (p_user, p_items, '{"city": "Bengaluru"}'::jsonb, p_total, 'upi', 'direct')
    returning id;
$$;

create function pg_temp.item(p_product text, p_qty int) returns jsonb language sql immutable as $$
    select jsonb_build_object('id', 'line-' || p_product,
                              'product', jsonb_build_object('id', p_product, 'name', upper(p_product)),
                              'quantity', p_qty);
$$;

create function pg_temp.open(p_user uuid, p_kind text, p_ref uuid, p_amount bigint, p_order text,
                             p_expires timestamptz default now() + interval '30 minutes')
returns jsonb language sql as $$
    select public.wallet_svc_open_gateway_order(p_user, p_kind, p_ref, p_amount, 'cashfree', p_order, p_expires);
$$;

-- Net ledger amount on (type, id) over the txns referencing p_refs.
create function pg_temp.net(p_type text, p_id text, p_refs uuid[]) returns bigint language sql stable as $$
    select coalesce(sum(e.amount), 0)::bigint
      from wallet.ledger_entries e join wallet.ledger_txns x on x.id = e.txn_id
     where e.account_type = p_type and e.account_id = p_id and x.ref_id = any(p_refs);
$$;

create function pg_temp.gw(p_order text) returns wallet.gateway_orders language sql stable as $$
    select * from wallet.gateway_orders where gateway_order_id = p_order;
$$;

-- ---------------------------------------------------------------- schema, privileges, config
do $$
declare
    f text;
begin
    perform tst.eq(to_regclass('wallet.gateway_orders') is not null, true, 'wallet.gateway_orders exists');
    perform tst.eq((select relrowsecurity from pg_class where oid = 'wallet.gateway_orders'::regclass), true,
                   'gateway_orders RLS on');
    perform tst.eq(has_table_privilege('authenticated', 'wallet.gateway_orders', 'SELECT'), false,
                   'authenticated cannot read gateway_orders');
    perform tst.eq(has_table_privilege('service_role', 'wallet.gateway_orders', 'SELECT'), true,
                   'service_role reads gateway_orders');
    perform tst.eq(has_table_privilege('service_role', 'wallet.gateway_orders', 'INSERT'), false,
                   'service_role cannot write gateway_orders directly');
    perform tst.eq((select indexdef from pg_indexes where schemaname = 'wallet' and indexname = 'gateway_orders_one_open')
                   like 'CREATE UNIQUE INDEX%(kind, ref_id) WHERE (status = ''created''::text)', true,
                   'partial unique index: one created row per (kind, ref_id)');
    perform tst.eq((select value from wallet.app_config where key = 'token_loads_enabled'), 'true'::jsonb,
                   'token_loads_enabled defaults to true');
    perform tst.eq(pg_get_constraintdef((select oid from pg_constraint where conname = 'orders_payment_method_check')),
                   'CHECK ((payment_method = ANY (ARRAY[''upi''::text, ''card''::text, ''tokens''::text, ''netbanking''::text, ''wallet''::text])))',
                   'orders_payment_method_check widened with netbanking and wallet');
    perform tst.eq((select is_nullable from information_schema.columns
                     where table_schema = 'public' and table_name = 'tickets' and column_name = 'payment_method'),
                   'YES', 'tickets.payment_method is nullable');
    perform tst.eq(pg_get_constraintdef((select oid from pg_constraint where conname = 'tickets_payment_method_check')),
                   'CHECK (((payment_method IS NULL) OR (payment_method = ANY (ARRAY[''upi''::text, ''card''::text, ''tokens''::text, ''netbanking''::text, ''wallet''::text]))))',
                   'tickets_payment_method_check: null or the orders methods');
    perform tst.eq(pg_get_constraintdef((select oid from pg_constraint where conname = 'ledger_txns_kind_check'))
                   like '%''gateway_payment''%', true, 'ledger kind gateway_payment');
    foreach f in array array['public.wallet_svc_open_gateway_order(uuid, text, uuid, bigint, text, text, timestamptz)',
                             'public.wallet_svc_credit_gateway_order(text, text, bigint, text)',
                             'public.wallet_svc_gateway_order_status(text)'] loop
        perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), true, 'service_role executes ' || f);
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), false, 'authenticated cannot execute ' || f);
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, 'anon cannot execute ' || f);
    end loop;
    perform tst.eq(has_function_privilege('service_role', 'wallet_private.expire_gateway_orders()', 'EXECUTE'), true,
                   'service_role executes expire_gateway_orders');
    -- no pg_cron locally: the schedule is skipped, the migration still applies
    perform tst.eq(exists (select 1 from pg_extension where extname = 'pg_cron'), false, 'no pg_cron in the test db');
end;
$$;

-- ---------------------------------------------------------------- (a) open: checks, reuse, expiry
do $$
declare
    u   uuid := tst.mk_user('00000022-0000-4000-8000-000000000001', 'u1.22@test');
    o   uuid := tst.mk_user('00000022-0000-4000-8000-000000000002', 'u2.22@test');
    ord uuid := pg_temp.mk_order(u, jsonb_build_array(pg_temp.item('sin-1', 2)), 9998);
    bad uuid := pg_temp.mk_order(u, jsonb_build_array(pg_temp.item('no-such-product', 1)), 100);
    j   jsonb;
    j2  jsonb;
    j3  jsonb;
begin
    perform tst.code(pg_temp.open(u, 'nope', ord, 9998, 't22_bad_kind'), 'BAD_REQUEST', 'unknown kind');
    perform tst.code(pg_temp.open(u, 'order', ord, 0, 't22_zero'), 'BAD_REQUEST', 'zero amount');
    perform tst.code(pg_temp.open(u, 'order', ord, 9998, 't22_past', now() - interval '1 minute'), 'BAD_REQUEST',
                     'expires_at in the past');
    perform tst.code(pg_temp.open(o, 'order', ord, 9998, 't22_other'), 'NOT_FOUND', 'another user''s order');
    perform tst.code(pg_temp.open(u, 'order', gen_random_uuid(), 9998, 't22_none'), 'NOT_FOUND', 'unknown order');
    perform tst.code(pg_temp.open(u, 'order', ord, 9000, 't22_cheap'), 'PRICE_MISMATCH', 'amount below the catalog price');
    perform tst.code(pg_temp.open(u, 'order', bad, 100, 't22_noprice'), 'PRICE_MISMATCH', 'product without a catalog price');
    perform tst.eq((select count(*) from wallet.gateway_orders where user_id = u), 0::bigint, 'refusals write nothing');

    j := pg_temp.open(u, 'order', ord, 9998, 't22_ord_1');
    perform tst.ok(j, 'open order');
    perform tst.eq((j->>'reused')::boolean, false, 'first open is new');
    perform tst.eq(j->>'gateway_order_id', 't22_ord_1', 'first open keeps the given order id');
    perform tst.eq((pg_temp.gw('t22_ord_1')).status, 'created', 'row created');
    perform tst.eq((pg_temp.gw('t22_ord_1')).amount, 9998::bigint, 'row amount');

    j2 := pg_temp.open(u, 'order', ord, 9998, 't22_ord_2');
    perform tst.ok(j2, 'open again');
    perform tst.eq((j2->>'reused')::boolean, true, 'second open reuses');
    perform tst.eq(j2->>'id', j->>'id', 'same row');
    perform tst.eq(j2->>'gateway_order_id', 't22_ord_1', 'reused gateway order id');
    perform tst.eq(pg_temp.gw('t22_ord_2') is null, true, 'no second row');

    -- same gateway order id for a different ref is refused
    perform tst.code(pg_temp.open(u, 'order', bad, 100, 't22_ord_1'), 'PRICE_MISMATCH', 'price checked first');
    perform tst.code(pg_temp.open(o, 'order', pg_temp.mk_order(o, jsonb_build_array(pg_temp.item('sin-1', 1)), 4999),
                                  4999, 't22_ord_1'), 'BAD_REQUEST', 'gateway order id taken by another ref');

    -- expired: a new row, the old one marked expired
    update wallet.gateway_orders set expires_at = now() - interval '1 second' where gateway_order_id = 't22_ord_1';
    j3 := pg_temp.open(u, 'order', ord, 9998, 't22_ord_3');
    perform tst.ok(j3, 'open after expiry');
    perform tst.eq((j3->>'reused')::boolean, false, 'open after expiry is new');
    perform tst.eq(j3->>'gateway_order_id', 't22_ord_3', 'new gateway order id');
    perform tst.eq((pg_temp.gw('t22_ord_1')).status, 'expired', 'old row expired');
    perform tst.eq((select count(*) from wallet.gateway_orders where kind = 'order' and ref_id = ord and status = 'created'),
                   1::bigint, 'one created row');

    -- status getter
    j := public.wallet_svc_gateway_order_status('t22_ord_3');
    perform tst.ok(j, 'status');
    perform tst.eq(j->>'status', 'created', 'status: created');
    perform tst.eq(j->>'kind', 'order', 'status: kind');
    perform tst.eq((j->>'ref_id')::uuid, ord, 'status: ref');
    perform tst.eq((j->>'user_id')::uuid, u, 'status: user');
    perform tst.eq((j->>'amount')::bigint, 9998::bigint, 'status: amount');
    perform tst.code(public.wallet_svc_gateway_order_status('t22_nope'), 'NOT_FOUND', 'status: unknown');
end;
$$;

-- ---------------------------------------------------------------- (b) credit an order: paid, ledger, replay, mismatch
do $$
declare
    u    uuid := '00000022-0000-4000-8000-000000000001';
    ord  uuid := (select ref_id from wallet.gateway_orders where gateway_order_id = 't22_ord_3');
    gid  uuid := (select id from wallet.gateway_orders where gateway_order_id = 't22_ord_3');
    gid1 uuid := (select id from wallet.gateway_orders where gateway_order_id = 't22_ord_1');
    j    jsonb;
    n_alerts bigint;
begin
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_nope', 'pay_x', 9998, 'upi'), 'NOT_FOUND', 'unknown order');
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_ord_3', 'pay_22_1', 9999, 'upi'), 'AMOUNT_MISMATCH',
                     'wrong amount');
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_ord_3', 'pay_22_1', 9998, 'paylater'), 'BAD_REQUEST',
                     'unknown payment method');
    perform tst.eq((pg_temp.gw('t22_ord_3')).status, 'created', 'mismatch: still created');
    perform tst.eq((select payment_status from public.orders where id = ord), 'pending', 'mismatch: order still pending');
    perform tst.eq((select count(*) from wallet.ledger_txns where ref_id = gid), 0::bigint, 'mismatch: no ledger');

    j := public.wallet_svc_credit_gateway_order('t22_ord_3', 'pay_22_1', 9998, 'netbanking');
    perform tst.ok(j, 'credit order');
    perform tst.eq((j->>'replay')::boolean, false, 'first credit');
    perform tst.eq(j->>'status', 'paid', 'credit order: paid');
    perform tst.eq((select payment_status || '/' || payment_method || '/' || status from public.orders where id = ord),
                   'paid/netbanking/Placed', 'order paid by netbanking');
    perform tst.eq((pg_temp.gw('t22_ord_3')).status, 'paid', 'gateway order paid');
    perform tst.eq((pg_temp.gw('t22_ord_3')).paid_payment_id, 'pay_22_1', 'payment id stored');
    perform tst.eq((pg_temp.gw('t22_ord_3')).payment_method, 'netbanking', 'payment method stored');
    perform tst.eq((pg_temp.gw('t22_ord_3')).paid_at is not null, true, 'paid_at set');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'gateway_payment' and ref_id = gid), 1::bigint,
                   'one gateway_payment txn');
    perform tst.eq(pg_temp.net('gateway_clearing', 'ravers', array[gid]), -9998::bigint, 'gateway_clearing -9998');
    perform tst.eq(pg_temp.net('store_revenue', 'ravers', array[gid]), 9998::bigint, 'store_revenue +9998');

    j := public.wallet_svc_credit_gateway_order('t22_ord_3', 'pay_22_1', 9998, 'netbanking');
    perform tst.ok(j, 'credit again');
    perform tst.eq((j->>'replay')::boolean, true, 'second credit is a replay');
    perform tst.eq(j->>'status', 'paid', 'replay: paid');
    perform tst.eq((select count(*) from wallet.ledger_txns where ref_id = gid), 1::bigint, 'replay: still one txn');
    -- a replay with the wrong amount is still refused
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_ord_3', 'pay_22_1', 1, 'upi'), 'AMOUNT_MISMATCH',
                     'replay with a wrong amount');

    -- the paid order can no longer be opened
    perform tst.code(pg_temp.open(u, 'order', ord, 9998, 't22_ord_4'), 'BAD_REQUEST', 'paid order cannot be opened');

    -- the same payment id on another gateway order is refused and alerted
    select count(*) into n_alerts from wallet.alerts where kind = 'gateway_payment_reused';
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_ord_1', 'pay_22_1', 9998, 'upi'), 'BAD_REQUEST',
                     'payment id reused');
    perform tst.eq((select count(*) from wallet.alerts where kind = 'gateway_payment_reused'), n_alerts + 1,
                   'payment reuse alerted');
    perform tst.eq((pg_temp.gw('t22_ord_1')).status, 'expired', 'reused payment: row unchanged');

    -- a late payment on the expired order of an order paid since: money tracked, flagged for a refund
    j := public.wallet_svc_credit_gateway_order('t22_ord_1', 'pay_22_late', 9998, 'upi');
    perform tst.ok(j, 'late credit on an expired order');
    perform tst.eq(j->>'status', 'needs_refund', 'late credit: needs_refund');
    perform tst.eq((pg_temp.gw('t22_ord_1')).status, 'paid', 'late credit: gateway order paid');
    perform tst.eq((select payment_method from public.orders where id = ord), 'netbanking', 'late credit: order unchanged');
    perform tst.eq(exists (select 1 from wallet.alerts where kind = 'gateway_payment_unapplied' and subject = gid1::text),
                   true, 'late credit alerted');
    perform tst.eq(pg_temp.net('gateway_clearing', 'ravers', array[gid1]), -9998::bigint, 'late credit: clearing -9998');
    perform tst.eq(pg_temp.net('store_revenue', 'ravers', array[gid1]), 9998::bigint, 'late credit: store_revenue +9998');
    j := public.wallet_svc_credit_gateway_order('t22_ord_1', 'pay_22_late', 9998, 'upi');
    perform tst.eq((j->>'replay')::boolean, true, 'late credit replay');
    perform tst.eq(j->>'status', 'needs_refund', 'late credit replay keeps its outcome');
    perform tst.eq((select count(*) from wallet.ledger_txns where ref_id = gid1), 1::bigint, 'late credit: one txn');
end;
$$;

-- ---------------------------------------------------------------- (c) credit a party pass
do $$
declare
    sup uuid := '0000000f-0000-4000-8000-000000000001';
    b1  uuid := tst.mk_user('00000022-0000-4000-8000-000000000011', 'b1.22@test');
    b2  uuid := tst.mk_user('00000022-0000-4000-8000-000000000012', 'b2.22@test');
    t1  uuid;
    gid uuid;
    j   jsonb;
begin
    perform tst.ok(pg_temp.save(sup, pg_temp.party('t22-pass', jsonb_build_array(pg_temp.pass('ga', 499, 5)))), 'party saved');
    perform tst.ok(pg_temp.set_status(sup, 't22-pass', 'published'), 'published');
    t1 := pg_temp.mk_ticket(b1, 't22-pass', 'ga', 499, 2, 'pending');

    perform tst.code(pg_temp.open(b1, 'ticket', t1, 499, 't22_tkt_cheap'), 'PRICE_MISMATCH', 'ticket: price x quantity');
    perform tst.code(pg_temp.open(b2, 'ticket', t1, 998, 't22_tkt_other'), 'NOT_FOUND', 'ticket: another user');
    j := pg_temp.open(b1, 'ticket', t1, 998, 't22_tkt_1');
    perform tst.ok(j, 'open ticket');
    gid := (j->>'id')::uuid;

    j := public.wallet_svc_credit_gateway_order('t22_tkt_1', 'pay_22_t1', 998, 'upi');
    perform tst.ok(j, 'credit ticket');
    perform tst.eq(j->>'status', 'paid', 'ticket credit: paid');
    perform tst.eq((select payment_status || '/' || status || '/' || payment_method from public.tickets where id = t1),
                   'paid/Confirmed/upi', 'ticket paid, Confirmed, upi');
    perform tst.eq(pg_temp.net('gateway_clearing', 'ravers', array[gid]), -998::bigint, 'ticket: clearing -998');
    perform tst.eq(pg_temp.net('ticket_revenue', 'ravers', array[gid]), 998::bigint, 'ticket: ticket_revenue +998');
    perform tst.eq((select count(*) from wallet.ledger_txns where ref_id = gid), 1::bigint, 'ticket: one txn');
    j := public.wallet_svc_credit_gateway_order('t22_tkt_1', 'pay_22_t1', 998, 'upi');
    perform tst.eq((j->>'replay')::boolean, true, 'ticket replay');
    perform tst.eq((select count(*) from wallet.ledger_txns where ref_id = gid), 1::bigint, 'ticket replay: one txn');
    perform tst.code(pg_temp.open(b1, 'ticket', t1, 998, 't22_tkt_2'), 'BAD_REQUEST', 'paid ticket cannot be opened');
end;
$$;

-- ---------------------------------------------------------------- (d) the party no longer takes the ticket: refunded as tokens
do $$
declare
    sup uuid := '0000000f-0000-4000-8000-000000000001';
    b1  uuid := tst.mk_user('00000022-0000-4000-8000-000000000021', 'c1.22@test');
    b2  uuid := tst.mk_user('00000022-0000-4000-8000-000000000022', 'c2.22@test');
    b3  uuid := tst.mk_user('00000022-0000-4000-8000-000000000023', 'c3.22@test');
    tc  uuid;
    ts  uuid;
    gc  uuid;
    gs  uuid;
    rid uuid;
    lot uuid;
    w   uuid;
    j   jsonb;
begin
    -- cancelled party: the pending ticket was cancelled with no credit, then the payment lands
    perform tst.ok(pg_temp.save(sup, pg_temp.party('t22-cancel', jsonb_build_array(pg_temp.pass('ga', 499, 5)))), 'party saved');
    perform tst.ok(pg_temp.set_status(sup, 't22-cancel', 'published'), 'published');
    tc := pg_temp.mk_ticket(b1, 't22-cancel', 'ga', 499, 2, 'pending');
    j := pg_temp.open(b1, 'ticket', tc, 998, 't22_cnl_1');
    perform tst.ok(j, 'open before the cancel');
    gc := (j->>'id')::uuid;
    perform tst.ok(pg_temp.set_status(sup, 't22-cancel', 'cancelled'), 'party cancelled');
    perform tst.eq((select payment_status || '/' || status from public.tickets where id = tc), 'pending/Cancelled',
                   'pending ticket cancelled');
    perform tst.code(pg_temp.open(b1, 'ticket', tc, 998, 't22_cnl_2'), 'BAD_REQUEST', 'cancelled ticket cannot be opened');

    j := public.wallet_svc_credit_gateway_order('t22_cnl_1', 'pay_22_c1', 998, 'card');
    perform tst.ok(j, 'credit after the cancel');
    perform tst.eq(j->>'status', 'refunded_as_tokens', 'cancelled party: refunded as tokens');
    perform tst.eq((pg_temp.gw('t22_cnl_1')).status, 'paid', 'gateway order still marked paid');
    perform tst.eq((select payment_status || '/' || status || '/' || payment_method from public.tickets where id = tc),
                   'paid/Cancelled/card', 'ticket paid by card and Cancelled');
    select r.id, r.lot_id, r.wallet_id into rid, lot, w from wallet.ticket_refunds r where r.ticket_id = tc;
    perform tst.eq((select method || '/' || amount from wallet.ticket_refunds where id = rid), 'card/998', 'refund row');
    perform tst.eq((select amount from wallet.lots where id = lot), 998::bigint, 'new 998 lot');
    perform tst.eq((select expires_at from wallet.lots where id = lot), now() + interval '12 months', 'refund lot: 12 months');
    perform tst.eq(tst.balance(b1), 998::bigint, 'buyer holds 998 tokens');
    perform tst.eq(pg_temp.net('gateway_clearing', 'ravers', array[gc, rid]), -998::bigint, 'cancel: clearing -998');
    perform tst.eq(pg_temp.net('ticket_revenue', 'ravers', array[gc, rid]), 0::bigint, 'cancel: ticket_revenue nets to 0');
    perform tst.eq(pg_temp.net('purse', w::text, array[rid]), 998::bigint, 'cancel: purse +998');
    perform tst.eq((select kind from wallet.ledger_txns where ref_id = rid), 'refund', 'ledger kind refund');
    perform tst.eq((select h->>'type' from jsonb_array_elements(public.wallet_svc_get_wallet(b1)->'history') h
                     where (h->>'id')::uuid = rid), 'refund', 'history shows the refund');
    j := public.wallet_svc_credit_gateway_order('t22_cnl_1', 'pay_22_c1', 998, 'card');
    perform tst.eq((j->>'replay')::boolean, true, 'refund replay');
    perform tst.eq(j->>'status', 'refunded_as_tokens', 'refund replay keeps its outcome');
    perform tst.eq((select count(*) from wallet.ticket_refunds where ticket_id = tc), 1::bigint, 'one refund');
    perform tst.eq(tst.balance(b1), 998::bigint, 'replay: balance unchanged');

    -- sold out: the pending booking went stale and its place was sold before the payment landed
    perform tst.ok(pg_temp.save(sup, pg_temp.party('t22-sold', jsonb_build_array(pg_temp.pass('ga', 699, 1)))), 'party saved');
    perform tst.ok(pg_temp.set_status(sup, 't22-sold', 'published'), 'published');
    ts := pg_temp.mk_ticket(b2, 't22-sold', 'ga', 699, 1, 'pending', interval '40 minutes');
    j := pg_temp.open(b2, 'ticket', ts, 699, 't22_sold_1');
    perform tst.ok(j, 'open the stale booking (place still free)');
    gs := (j->>'id')::uuid;
    perform pg_temp.mk_ticket(b3, 't22-sold', 'ga', 699, 1, 'paid');
    j := public.wallet_svc_credit_gateway_order('t22_sold_1', 'pay_22_s1', 699, 'upi');
    perform tst.ok(j, 'credit a sold-out ticket');
    perform tst.eq(j->>'status', 'refunded_as_tokens', 'sold out: refunded as tokens');
    perform tst.eq((select payment_status || '/' || status from public.tickets where id = ts), 'paid/Cancelled',
                   'sold out: ticket Cancelled');
    perform tst.eq(tst.balance(b2), 699::bigint, 'sold out: buyer holds 699 tokens');
    perform tst.eq(pg_temp.net('gateway_clearing', 'ravers', array[gs]), -699::bigint, 'sold out: clearing -699');
end;
$$;

-- ---------------------------------------------------------------- (e) top-up: credit_topup, 12-month lot, replay
do $$
declare
    u   uuid := tst.mk_user('00000022-0000-4000-8000-000000000031', 't1.22@test');
    tid uuid;
    w   uuid;
    j   jsonb;
begin
    j := public.wallet_svc_create_topup(u, 500, 'cashfree', 't22_top_1');
    perform tst.ok(j, 'create_topup');
    tid := (j->>'topup_id')::uuid;
    perform tst.code(pg_temp.open(u, 'topup', tid, 500, 't22_top_other'), 'BAD_REQUEST',
                     'top-up: gateway order id must be the top-up''s');
    perform tst.code(pg_temp.open(u, 'topup', tid, 400, 't22_top_1'), 'PRICE_MISMATCH', 'top-up: amount must match');
    perform tst.code(pg_temp.open('00000022-0000-4000-8000-000000000001', 'topup', tid, 500, 't22_top_1'), 'NOT_FOUND',
                     'top-up: another user');
    perform tst.ok(pg_temp.open(u, 'topup', tid, 500, 't22_top_1'), 'open top-up');

    j := public.wallet_svc_credit_gateway_order('t22_top_1', 'pay_22_top1', 500, 'upi');
    perform tst.ok(j, 'credit top-up');
    perform tst.eq(j->>'status', 'paid', 'top-up: paid');
    perform tst.eq((j->>'balance')::bigint, 500::bigint, 'top-up: balance');
    w := tst.wallet_of(u);
    perform tst.eq((select count(*) from wallet.lots where wallet_id = w), 1::bigint, 'one lot');
    perform tst.eq((select expires_at from wallet.lots where wallet_id = w),
                   (select credited_at from wallet.topups where id = tid) + interval '12 months', 'lot valid 12 months');
    perform tst.eq((select status || '/' || gateway_payment_id from wallet.topups where id = tid), 'credited/pay_22_top1',
                   'topups row credited');
    perform tst.eq((pg_temp.gw('t22_top_1')).status, 'paid', 'top-up gateway order paid');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'topup' and ref_id = tid), 1::bigint,
                   'one topup txn');
    j := public.wallet_svc_credit_gateway_order('t22_top_1', 'pay_22_top1', 500, 'upi');
    perform tst.eq((j->>'replay')::boolean, true, 'top-up replay');
    perform tst.eq((select count(*) from wallet.lots where wallet_id = w), 1::bigint, 'replay: still one lot');
    perform tst.eq(tst.balance(u), 500::bigint, 'replay: balance 500');
end;
$$;

-- ---------------------------------------------------------------- (f) expiry sweep
do $$
declare
    u  uuid := tst.mk_user('00000022-0000-4000-8000-000000000041', 'e1.22@test');
    o1 uuid := pg_temp.mk_order(u, jsonb_build_array(pg_temp.item('sin-1', 1)), 4999);
    o2 uuid := pg_temp.mk_order(u, jsonb_build_array(pg_temp.item('sin-1', 1)), 4999);
    n  int;
begin
    perform tst.ok(pg_temp.open(u, 'order', o1, 4999, 't22_exp_old'), 'open old');
    perform tst.ok(pg_temp.open(u, 'order', o2, 4999, 't22_exp_recent'), 'open recent');
    update wallet.gateway_orders set expires_at = now() - interval '6 minutes' where gateway_order_id = 't22_exp_old';
    update wallet.gateway_orders set expires_at = now() - interval '1 minute' where gateway_order_id = 't22_exp_recent';
    n := wallet_private.expire_gateway_orders();
    perform tst.eq(n >= 1, true, 'expired at least the old one');
    perform tst.eq((pg_temp.gw('t22_exp_old')).status, 'expired', 'old created row expired');
    perform tst.eq((pg_temp.gw('t22_exp_recent')).status, 'created', 'within the 5-minute grace: still created');
    perform tst.eq((pg_temp.gw('t22_ord_3')).status, 'paid', 'paid rows untouched');
    perform tst.eq((select payment_status from public.orders where id = o1), 'pending', 'the order stays pending');
    perform tst.eq(wallet_private.expire_gateway_orders(), 0, 'second sweep: nothing left');
end;
$$;

-- ---------------------------------------------------------------- (g) refused credits leave a trace; gateway alerts deduplicated
create function pg_temp.alerts(p_kind text, p_gw uuid) returns bigint language sql stable as $$
    select count(*) from wallet.alerts where kind = p_kind and subject = p_gw::text;
$$;

do $$
declare
    u   uuid := tst.mk_user('00000022-0000-4000-8000-000000000051', 'g1.22@test');
    ord uuid := pg_temp.mk_order(u, jsonb_build_array(pg_temp.item('sin-1', 1)), 4999);
    gid uuid;
    tid uuid;
    gt  uuid;
    gp  uuid := (select id from wallet.gateway_orders where gateway_order_id = 't22_ord_3');
    g1  uuid := (select id from wallet.gateway_orders where gateway_order_id = 't22_ord_1');
    a   jsonb;
    n   bigint;
    j   jsonb;
begin
    gid := (pg_temp.open(u, 'order', ord, 4999, 't22_mm_1')->>'id')::uuid;

    -- AMOUNT_MISMATCH: an alert with both amounts, nothing else changes; a retry adds no second alert
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_mm_1', 'pay_22_mm', 5000, 'upi'), 'AMOUNT_MISMATCH',
                     'mismatch');
    perform tst.eq(pg_temp.alerts('gateway_amount_mismatch', gid), 1::bigint, 'mismatch alerted');
    select detail into a from wallet.alerts where kind = 'gateway_amount_mismatch' and subject = gid::text;
    perform tst.eq(a->>'gateway_order_id', 't22_mm_1', 'mismatch alert: gateway order id');
    perform tst.eq(a->>'payment_id', 'pay_22_mm', 'mismatch alert: payment id');
    perform tst.eq((a->>'amount')::bigint, 4999::bigint, 'mismatch alert: our amount');
    perform tst.eq((a->>'paid_amount')::bigint, 5000::bigint, 'mismatch alert: their amount');
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_mm_1', 'pay_22_mm', 5000, 'upi'), 'AMOUNT_MISMATCH',
                     'mismatch retry');
    perform tst.eq(pg_temp.alerts('gateway_amount_mismatch', gid), 1::bigint, 'mismatch retry: still one alert');
    perform tst.eq((pg_temp.gw('t22_mm_1')).status, 'created', 'mismatch: gateway order unchanged');
    perform tst.eq((select payment_status from public.orders where id = ord), 'pending', 'mismatch: order unchanged');
    perform tst.eq((select count(*) from wallet.ledger_txns where ref_id = gid), 0::bigint, 'mismatch: no ledger');
    -- another payment id is a separate alert
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_mm_1', 'pay_22_mm2', 1, 'upi'), 'AMOUNT_MISMATCH',
                     'mismatch, other payment');
    perform tst.eq(pg_temp.alerts('gateway_amount_mismatch', gid), 2::bigint, 'other payment id: second alert');

    -- TOPUP_INVALID from credit_topup: alerted once, nothing credited
    j := public.wallet_svc_create_topup(u, 300, 'cashfree', 't22_ti_1');
    tid := (j->>'topup_id')::uuid;
    gt := (pg_temp.open(u, 'topup', tid, 300, 't22_ti_1')->>'id')::uuid;
    update wallet.topups set status = 'failed' where id = tid;
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_ti_1', 'pay_22_ti', 300, 'upi'), 'TOPUP_INVALID',
                     'top-up refused by credit_topup');
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_ti_1', 'pay_22_ti', 300, 'upi'), 'TOPUP_INVALID',
                     'top-up refused again');
    perform tst.eq(pg_temp.alerts('gateway_topup_refused', gt), 1::bigint, 'top-up refusal alerted once');
    select detail into a from wallet.alerts where kind = 'gateway_topup_refused' and subject = gt::text;
    perform tst.eq(a->>'payment_id' || '/' || (a->>'amount') || '/' || (a->>'paid_amount') || '/' || (a->>'code'),
                   'pay_22_ti/300/300/TOPUP_INVALID', 'top-up refusal alert detail');
    perform tst.eq((pg_temp.gw('t22_ti_1')).status, 'created', 'top-up refusal: gateway order unchanged');
    perform tst.eq(tst.balance(u), 0::bigint, 'top-up refusal: no tokens');

    -- duplicate payment on a paid order and a reused payment id: retries add no second alert
    n := pg_temp.alerts('gateway_duplicate_payment', gp);
    perform tst.ok(public.wallet_svc_credit_gateway_order('t22_ord_3', 'pay_22_dup', 9998, 'upi'), 'duplicate payment');
    perform tst.ok(public.wallet_svc_credit_gateway_order('t22_ord_3', 'pay_22_dup', 9998, 'upi'), 'duplicate payment again');
    perform tst.eq(pg_temp.alerts('gateway_duplicate_payment', gp), n + 1, 'duplicate payment alerted once');
    perform tst.eq((select detail->>'payment_id' from wallet.alerts where kind = 'gateway_duplicate_payment'
                     and subject = gp::text and detail->>'payment_id' = 'pay_22_dup'), 'pay_22_dup',
                   'duplicate alert carries payment_id');
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_mm_1', 'pay_22_1', 4999, 'upi'), 'BAD_REQUEST', 'reused id');
    perform tst.code(public.wallet_svc_credit_gateway_order('t22_mm_1', 'pay_22_1', 4999, 'upi'), 'BAD_REQUEST', 'reused id again');
    perform tst.eq(pg_temp.alerts('gateway_payment_reused', gid), 1::bigint, 'reuse alerted once');
    perform tst.eq(pg_temp.alerts('gateway_payment_unapplied', g1), 1::bigint, 'unapplied alerted once (replayed in b)');
end;
$$;
