-- Money that bought nothing goes back to the bank (202612200034).
--   * A Cashfree payment marked 'needs_refund' is due for a refund at once when our records show that it bought
--     nothing: another Cashfree payment or Rave Tokens paid for that pass or order, the order was cancelled, or the
--     pass or order is gone. Anything else (an order marked paid or shipped by hand) stays with a person: alert only.
--   * claim_gateway_checks hands the due refunds out with the unpaid orders and holds each: 4 minutes in the first
--     hour after the payment, an hour in the first day, then a day, and no more after 6 months.
--   * gateway_refund_result books Cashfree's answer: 'done' takes the money out of the books once, 'cancelled' stops
--     and alerts, 'refused' alerts once and is tried again.
-- The last block leaves one refund on its way: run.sh checks that the undo refuses then.

-- Nothing from earlier tests is due here.
update wallet.gateway_orders set next_check_at = null, refund_check_at = null
 where next_check_at is not null or refund_check_at is not null;
insert into vault.decrypted_secrets (name, decrypted_secret) values ('gateway_check_key', 'key-26');

-- An order, and a pass (each for a new buyer: a buyer has one booking per party).
create function pg_temp.mk_order(p_user uuid default '00000026-0000-4000-8000-000000000001') returns uuid language sql as $$
    insert into public.orders (user_id, items, shipping_address, total, payment_method, checkout_source)
    values (p_user, '[{"id": "l1", "product": {"id": "t26-tee", "name": "TEE"}, "quantity": 2}]', '{"city": "Pune"}',
            1998, 'upi', 'direct')
    returning id;
$$;

create function pg_temp.mk_ticket(p_tier text default 'ga') returns uuid language sql as $$
    insert into public.tickets (user_id, event_id, event, tier, quantity, total)
    values (tst.mk_user(gen_random_uuid(), 'b' || gen_random_uuid() || '@test'), 't26-party', '{"id": "t26-party", "name": "T26"}',
            jsonb_build_object('id', p_tier, 'name', p_tier, 'price', 499), 2, 998)
    returning id;
$$;

-- Opens a payment for a pass or order; the one before it is given up on, as when a buyer tries again later.
create function pg_temp.open(p_kind text, p_ref uuid, p_order text, p_gateway text default 'cashfree')
returns void language plpgsql as $$
declare
    v_user uuid := coalesce((select user_id from public.orders where id = p_ref), (select user_id from public.tickets where id = p_ref));
begin
    update wallet.gateway_orders set expires_at = now() - interval '1 minute'
     where kind = p_kind and ref_id = p_ref and status = 'created';
    perform tst.ok(public.wallet_svc_open_gateway_order(v_user, p_kind, p_ref, case p_kind when 'order' then 1998 else 998 end,
                                                        p_gateway, p_order, now() + interval '30 minutes'), 'open ' || p_order);
end;
$$;

-- The money arrives: what credit_gateway_order made of it.
create function pg_temp.pay(p_order text) returns text language sql as $$
    select public.wallet_svc_credit_gateway_order(p_order, 'pay_' || p_order,
        (select amount from wallet.gateway_orders where gateway_order_id = p_order), 'upi')->>'status';
$$;

-- The buyer pays for an order with Rave Tokens in the app.
create function pg_temp.spend_order(p_user uuid, p_order uuid) returns jsonb language plpgsql as $$
declare j jsonb;
begin
    perform set_config('request.jwt.claim.sub', p_user::text, false);
    execute 'set role authenticated';
    execute 'select public.spend_tokens_for_order($1)' into j using p_order;
    execute 'reset role';
    perform set_config('request.jwt.claim.sub', '', false);
    return j;
end;
$$;

create function pg_temp.gw(p_order text) returns wallet.gateway_orders language sql stable as $$
    select * from wallet.gateway_orders where gateway_order_id = p_order;
$$;

create function pg_temp.claim(p_key text default 'key-26', p_limit int default 50) returns jsonb language sql as $$
    select public.wallet_svc_claim_gateway_checks(p_key, p_limit);
$$;

create function pg_temp.result(p_order text, p_status text) returns jsonb language sql as $$
    select public.wallet_svc_gateway_refund_result(p_order, p_status);
$$;

create function pg_temp.alerts(p_kind text, p_order text) returns bigint language sql stable as $$
    select count(*) from wallet.alerts where kind = p_kind and subject = (pg_temp.gw(p_order)).id::text;
$$;

-- Net ledger amount of an account over these payments.
create function pg_temp.net(p_account text, p_orders text[]) returns bigint language sql stable as $$
    select coalesce(sum(e.amount), 0)::bigint
      from wallet.ledger_entries e join wallet.ledger_txns x on x.id = e.txn_id
      join wallet.gateway_orders g on g.id = x.ref_id
     where e.account_type = p_account and g.gateway_order_id = any(p_orders);
$$;

insert into wallet.catalog_prices (kind, ref, price) values
    ('product', 't26-tee', 999), ('pass', 't26-party:ga', 499), ('pass', 't26-party:full', 499);
insert into public.parties (id, name, venue, city, starts_at, ends_at, passes, status)
values ('t26-party', 'T26', 'Hall 22', 'Pune', now() + interval '10 days', now() + interval '10 days 7 hours',
        '[{"id": "ga", "name": "GA", "price": 499, "capacity": 50}, {"id": "full", "name": "FULL", "price": 499, "capacity": 2}]',
        'published');
insert into wallet.events (event_ref, name, starts_at, ends_at)
values ('t26-party', 'T26', now() + interval '10 days', now() + interval '10 days 7 hours');
select tst.mk_user('00000026-0000-4000-8000-000000000001', 'u1.26@test');

-- ---------------------------------------------------------------- privileges
do $$
declare
    f text;
    who text;
begin
    f := 'public.wallet_svc_gateway_refund_result(text, text)';
    perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), true, 'service_role executes ' || f);
    perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), false, 'authenticated cannot run ' || f);
    perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, 'anon cannot run ' || f);
    foreach who in array array['anon', 'authenticated', 'service_role'] loop
        foreach f in array array['wallet_private.run_gateway_checks(text)', 'wallet_private.claim_gateway_checks(text, int)',
                                 'wallet_private.gateway_refund_result(text, text)', 'wallet_private.plan_bank_refund()'] loop
            perform tst.eq(has_function_privilege(who, f, 'EXECUTE'), false, who || ' cannot run ' || f);
        end loop;
    end loop;
end;
$$;

-- ---------------------------------------------------------------- a pass paid twice, from start to end
do $$
declare
    t uuid := pg_temp.mk_ticket();
begin
    perform pg_temp.open('ticket', t, 't26_first');
    perform pg_temp.open('ticket', t, 't26_second');
    perform tst.eq(pg_temp.pay('t26_second'), 'paid', 'the second try pays for the pass');
    perform tst.eq((pg_temp.gw('t26_second')).refund_check_at, null, 'nothing to send back yet');
    perform tst.eq(pg_temp.pay('t26_first'), 'needs_refund', 'then the first one goes through as well');
    perform tst.eq((select payment_status || '/' || status from public.tickets where id = t), 'paid/Confirmed', 'the pass stays');
    perform tst.eq((pg_temp.gw('t26_first')).refund_check_at, now(), 'the extra payment is due at once');
    perform tst.eq((pg_temp.gw('t26_first')).refund_status, null, 'not asked for yet');
    perform tst.eq(pg_temp.net('ticket_revenue', '{t26_first,t26_second}'), 1996::bigint, 'the books hold both payments');

    perform tst.eq(pg_temp.claim('key-27'), '{"ok": false, "code": "UNAUTHENTICATED"}'::jsonb, 'a wrong key gets nothing');
    perform tst.eq((pg_temp.gw('t26_first')).refund_check_at, now(), 'and it is still due');
    perform tst.eq(pg_temp.claim(), '{"ok": true, "orders": [], "refunds": [{"order_id": "t26_first", "amount": 998, "sent": false}]}'::jsonb,
                   'the job gets the extra payment, in full, and not the one that bought the pass');
    perform tst.eq(pg_temp.claim()->'refunds', '[]'::jsonb, 'held: a second run gets nothing');
    perform tst.eq((pg_temp.gw('t26_first')).refund_check_at, now() + interval '4 minutes', 'no answer: due again before the next run');

    perform tst.eq(pg_temp.result('t26_first', 'pending'), '{"ok": true, "replay": false}'::jsonb, 'Cashfree took it on');
    perform tst.eq((pg_temp.gw('t26_first')).refund_status, 'pending', 'on its way');
    perform tst.eq(pg_temp.net('ticket_revenue', '{t26_first,t26_second}'), 1996::bigint, 'on its way: the books do not change yet');
    update wallet.gateway_orders set refund_check_at = now() where gateway_order_id = 't26_first';
    perform tst.eq(pg_temp.claim()->'refunds', '[{"order_id": "t26_first", "amount": 998, "sent": true}]'::jsonb,
                   'the next run only has to ask how it went');

    perform tst.eq(pg_temp.result('t26_first', 'done'), '{"ok": true, "replay": false}'::jsonb, 'the money is back');
    perform tst.eq((pg_temp.gw('t26_first')).refund_status, 'done', 'done');
    perform tst.eq((pg_temp.gw('t26_first')).refund_check_at, null, 'done: nothing more to ask');
    perform tst.eq(pg_temp.net('ticket_revenue', '{t26_first,t26_second}'), 998::bigint, 'the books hold one payment');
    perform tst.eq(pg_temp.net('gateway_clearing', '{t26_first,t26_second}'), -998::bigint, 'and Cashfree owes us one');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'refund' and ref_id = (pg_temp.gw('t26_first')).id),
                   1::bigint, 'one refund entry');

    perform tst.eq(pg_temp.result('t26_first', 'done'), '{"ok": true, "replay": true}'::jsonb, 'told twice');
    perform tst.eq(pg_temp.result('t26_first', 'cancelled'), '{"ok": true, "replay": true}'::jsonb, 'a late other answer');
    perform tst.eq((pg_temp.gw('t26_first')).refund_status, 'done', 'stays done');
    perform tst.eq(pg_temp.net('ticket_revenue', '{t26_first,t26_second}'), 998::bigint, 'booked once');
    perform tst.eq(pg_temp.alerts('gateway_refund_failed', 't26_first'), 0::bigint, 'nothing for a person to do');
    perform tst.eq((select payment_status || '/' || status from public.tickets where id = t), 'paid/Confirmed', 'the pass is still there');
    perform tst.eq(pg_temp.pay('t26_first'), 'needs_refund', 'Cashfree reports the payment again');
    perform tst.eq((pg_temp.gw('t26_first')).refund_check_at, null, 'it is not sent back again');
end;
$$;

-- ---------------------------------------------------------------- the other payments that bought nothing
do $$
declare
    u uuid := '00000026-0000-4000-8000-000000000001';
    r uuid;
    r2 uuid;
begin
    -- paid with Rave Tokens while the UPI payment was still open
    perform tst.topup(u, 5000);
    r := pg_temp.mk_order();
    perform pg_temp.open('order', r, 't26_tokens');
    perform tst.ok(pg_temp.spend_order(u, r), 'paid with tokens');
    perform tst.eq(pg_temp.pay('t26_tokens'), 'needs_refund', 'tokens, then the UPI payment');
    perform tst.eq((pg_temp.gw('t26_tokens')).refund_check_at, now(), 'tokens paid for it: the UPI payment goes back');

    -- cancelled before the money arrived
    r := pg_temp.mk_order();
    perform pg_temp.open('order', r, 't26_cancelled');
    update public.orders set status = 'Cancelled' where id = r;
    perform tst.eq(pg_temp.pay('t26_cancelled'), 'needs_refund', 'cancelled order');
    perform tst.eq((pg_temp.gw('t26_cancelled')).refund_check_at, now(), 'cancelled order: the money goes back');

    -- the pass or order is gone
    r := pg_temp.mk_order();
    perform pg_temp.open('order', r, 't26_gone_order');
    delete from public.orders where id = r;
    perform tst.eq(pg_temp.pay('t26_gone_order'), 'needs_refund', 'order gone');
    perform tst.eq((pg_temp.gw('t26_gone_order')).refund_check_at, now(), 'order gone: the money goes back');
    r := pg_temp.mk_ticket();
    perform pg_temp.open('ticket', r, 't26_gone_pass');
    delete from public.tickets where id = r;
    perform tst.eq(pg_temp.pay('t26_gone_pass'), 'needs_refund', 'pass gone');
    perform tst.eq((pg_temp.gw('t26_gone_pass')).refund_check_at, now(), 'pass gone: the money goes back');

    -- the party filled up: the first payment becomes Rave Tokens as before, a second one is extra
    r := pg_temp.mk_ticket('full');
    perform pg_temp.open('ticket', r, 't26_full_1');
    perform pg_temp.open('ticket', r, 't26_full_2');
    update public.tickets set booked_at = now() - interval '40 minutes' where id = r; -- no longer holds its places
    r2 := pg_temp.mk_ticket('full');
    update public.tickets set payment_status = 'paid', status = 'Confirmed' where id = r2;
    perform tst.eq(pg_temp.pay('t26_full_1'), 'refunded_as_tokens', 'party full: Rave Tokens, as before');
    perform tst.eq((pg_temp.gw('t26_full_1')).refund_check_at, null, 'and not to the bank as well');
    perform tst.eq(pg_temp.pay('t26_full_2'), 'needs_refund', 'the second payment for it');
    perform tst.eq((pg_temp.gw('t26_full_2')).refund_check_at, now(), 'goes back to the bank');

    perform tst.eq((select array_agg(x->>'order_id' order by x->>'order_id') from jsonb_array_elements(pg_temp.claim()->'refunds') x),
                   '{t26_cancelled,t26_full_2,t26_gone_order,t26_gone_pass,t26_tokens}'::text[], 'the job gets these five');
end;
$$;

-- ---------------------------------------------------------------- left to a person: this can be the real payment
do $$
declare
    r uuid;
    s text;
begin
    foreach s in array array['Confirmed', 'Shipped', 'Delivered'] loop
        r := pg_temp.mk_order();
        perform pg_temp.open('order', r, 't26_hand_' || s);
        update public.orders set status = s where id = r;
        perform tst.eq(pg_temp.pay('t26_hand_' || s), 'needs_refund', s || ' by hand, then the payment');
        perform tst.eq((pg_temp.gw('t26_hand_' || s)).refund_check_at, null, s || ' by hand: not sent back');
    end loop;

    r := pg_temp.mk_order();
    perform pg_temp.open('order', r, 't26_hand_paid');
    perform pg_temp.open('order', r, 't26_hand_paid_2');
    update public.orders set payment_status = 'paid' where id = r;
    perform tst.eq(pg_temp.pay('t26_hand_paid'), 'needs_refund', 'order marked paid by hand, then the payment');
    perform tst.eq((pg_temp.gw('t26_hand_paid')).refund_check_at, null, 'order marked paid by hand: not sent back');
    perform tst.eq(pg_temp.pay('t26_hand_paid_2'), 'needs_refund', 'and a second one');
    perform tst.eq((pg_temp.gw('t26_hand_paid_2')).refund_check_at, null, 'the first one is no proof: a person looks at both');

    r := pg_temp.mk_ticket();
    perform pg_temp.open('ticket', r, 't26_hand_pass');
    update public.tickets set payment_status = 'paid', status = 'Confirmed' where id = r;
    perform tst.eq(pg_temp.pay('t26_hand_pass'), 'needs_refund', 'pass marked paid by hand, then the payment');
    perform tst.eq((pg_temp.gw('t26_hand_pass')).refund_check_at, null, 'pass marked paid by hand: not sent back');

    perform tst.eq(pg_temp.claim()->'refunds', '[]'::jsonb, 'the job gets none of them');
    perform tst.eq(pg_temp.alerts('gateway_payment_unapplied', 't26_hand_pass'), 1::bigint, 'the alert tells a person, as before');
end;
$$;

-- ---------------------------------------------------------------- never
do $$
declare
    r uuid;
    n int := 0;
begin
    -- the test gateway holds no money
    r := pg_temp.mk_ticket();
    perform pg_temp.open('ticket', r, 't26_dummy_1', 'dummy');
    perform pg_temp.open('ticket', r, 't26_dummy_2', 'dummy');
    perform tst.eq(pg_temp.pay('t26_dummy_2') || '/' || pg_temp.pay('t26_dummy_1'), 'paid/needs_refund', 'paid twice in test mode');
    perform tst.eq((pg_temp.gw('t26_dummy_1')).refund_check_at, null, 'test mode: nothing to send back');

    -- a payment that bought something: the table itself refuses a refund, whoever asks for it
    begin
        update wallet.gateway_orders set refund_check_at = now() where gateway_order_id = 't26_second';
    exception when check_violation then n := n + 1;
    end;
    begin
        update wallet.gateway_orders set refund_status = 'done' where gateway_order_id = 't26_second';
    exception when check_violation then n := n + 1;
    end;
    begin
        insert into wallet.gateway_orders (kind, ref_id, amount, gateway, gateway_order_id, expires_at, refund_check_at)
        values ('order', r, 1, 'cashfree', 't26_unpaid', now(), now());
    exception when check_violation then n := n + 1;
    end;
    perform tst.eq(n, 3, 'a good payment and an unpaid order can never be sent back');
    perform tst.code(pg_temp.result('t26_second', 'done'), 'NOT_FOUND', 'no refund to book for a good payment');
    perform tst.eq(pg_temp.net('ticket_revenue', '{t26_second}'), 998::bigint, 'its money stays in the books');
end;
$$;

-- ---------------------------------------------------------------- when it is tried again
create function pg_temp.mk(p_order text, p_age interval, p_due interval default '-1 minute', p_sent text default null)
returns void language sql as $$
    insert into wallet.gateway_orders (kind, ref_id, amount, gateway, gateway_order_id, status, outcome, paid_payment_id,
                                       paid_at, created_at, expires_at, next_check_at, refund_status, refund_check_at)
    values ('order', gen_random_uuid(), 499, 'cashfree', p_order, 'paid', 'needs_refund', 'pay_' || p_order,
            now() - p_age, now() - p_age - interval '1 hour', now() - p_age, null, p_sent, now() + p_due);
$$;

do $$
begin
    perform pg_temp.mk('t26_59m', interval '59 minutes', interval '-3 minutes');
    perform pg_temp.mk('t26_61m', interval '61 minutes', interval '-5 minutes');
    perform pg_temp.mk('t26_23h', interval '23 hours', interval '-4 minutes', 'pending');
    perform pg_temp.mk('t26_25h', interval '25 hours', interval '-2 minutes');
    perform pg_temp.mk('t26_5mo', interval '5 months');
    perform pg_temp.mk('t26_7mo', interval '7 months');
    perform pg_temp.mk('t26_later', interval '2 hours', interval '1 second');
    perform tst.eq(pg_temp.claim(p_limit => 2)->'refunds',
                   '[{"order_id": "t26_61m", "amount": 499, "sent": false}, {"order_id": "t26_23h", "amount": 499, "sent": true}]'::jsonb,
                   'longest waiting first, and no more than asked for');
    perform tst.eq(jsonb_array_length(pg_temp.claim()->'refunds'), 4, 'then the others, but not the one due later');
    perform tst.eq((pg_temp.gw('t26_59m')).refund_check_at, now() + interval '4 minutes', 'first hour: every run');
    perform tst.eq((pg_temp.gw('t26_61m')).refund_check_at, now() + interval '1 hour', 'first day: every hour');
    perform tst.eq((pg_temp.gw('t26_23h')).refund_check_at, now() + interval '1 hour', 'first day, on its way: every hour');
    perform tst.eq((pg_temp.gw('t26_25h')).refund_check_at, now() + interval '1 day', 'after that: every day');
    perform tst.eq((pg_temp.gw('t26_5mo')).refund_check_at, now() + interval '1 day', 'for as long as Cashfree takes refunds');
    perform tst.eq((pg_temp.gw('t26_7mo')).refund_check_at, null, 'after 6 months: this was the last try');
end;
$$;

-- ---------------------------------------------------------------- Cashfree says no, or stops
do $$
declare
    j      jsonb;
    v_next timestamptz := (pg_temp.gw('t26_59m')).refund_check_at;
begin
    perform tst.eq(pg_temp.result('t26_59m', 'refused'), '{"ok": true, "replay": false}'::jsonb, 'refused');
    perform pg_temp.result('t26_59m', 'refused');
    perform tst.eq(pg_temp.alerts('gateway_refund_failed', 't26_59m'), 1::bigint, 'refused: a person is told once');
    perform tst.eq((pg_temp.gw('t26_59m')).refund_status, null, 'refused: still not asked for');
    perform tst.eq((pg_temp.gw('t26_59m')).refund_check_at, v_next, 'refused: the next try stays planned');
    perform pg_temp.result('t26_59m', 'done');
    perform tst.eq((pg_temp.gw('t26_59m')).refund_status, 'done', 'and it can still work out');

    perform pg_temp.result('t26_23h', 'refused');
    perform tst.eq((pg_temp.gw('t26_23h')).refund_status, 'pending', 'asking about it was refused: still on its way');

    perform tst.eq(pg_temp.result('t26_61m', 'cancelled'), '{"ok": true, "replay": false}'::jsonb, 'stopped at Cashfree');
    perform tst.eq((pg_temp.gw('t26_61m')).refund_status, 'cancelled', 'stopped');
    perform tst.eq((pg_temp.gw('t26_61m')).refund_check_at, null, 'stopped: the job leaves it alone');
    perform tst.eq(pg_temp.net('store_revenue', '{t26_61m}'), 0::bigint, 'stopped: nothing left the books');
    select detail into j from wallet.alerts where kind = 'gateway_refund_failed' and subject = (pg_temp.gw('t26_61m')).id::text;
    perform tst.eq(j, jsonb_build_object('gateway_order_id', 't26_61m', 'payment_id', 'pay_t26_61m', 'kind', 'order',
                                         'ref_id', (pg_temp.gw('t26_61m')).ref_id, 'amount', 499, 'status', 'cancelled'),
                   'a person is told which payment');
    perform tst.eq(pg_temp.result('t26_61m', 'done'), '{"ok": true, "replay": true}'::jsonb, 'stopped stays stopped');
    perform tst.eq((pg_temp.gw('t26_61m')).refund_status, 'cancelled', 'stopped stays stopped in the table');

    perform tst.code(pg_temp.result('t26_nope', 'done'), 'NOT_FOUND', 'unknown order');
    perform tst.code(pg_temp.result('t26_25h', 'SUCCESS'), 'BAD_REQUEST', 'unknown answer');
    perform tst.code(pg_temp.result('t26_25h', null), 'BAD_REQUEST', 'no answer');
    perform tst.eq((pg_temp.gw('t26_25h')).refund_status, null, 'nothing changed');
end;
$$;

update wallet.gateway_orders set refund_check_at = null where refund_check_at is not null;

-- ---------------------------------------------------------------- the job (pg_net stubbed: it records the call)
begin;
create schema net;
create table net.calls (url text);
create function net.http_post(url text, body jsonb default '{}', params jsonb default '{}', headers jsonb default '{}',
                              timeout_milliseconds int default 2000)
returns bigint language sql as $$ insert into net.calls values (url) returning 7::bigint; $$;
do $$
begin
    perform tst.eq(wallet_private.run_gateway_checks('https://fn.test/check'), null, 'nothing due');
    perform pg_temp.mk('t26_job_later', interval '10 minutes', interval '1 minute');
    perform tst.eq(wallet_private.run_gateway_checks('https://fn.test/check'), null, 'a refund due later: not yet');
    perform pg_temp.mk('t26_job', interval '10 minutes');
    perform tst.eq(wallet_private.run_gateway_checks('https://fn.test/check'), 7::bigint, 'only a refund is due: called');
    perform tst.eq((select count(*) from net.calls), 1::bigint, 'one call');
end;
$$;
rollback;

select pg_temp.mk('t26_on_its_way', interval '2 days', interval '1 day', 'pending');
delete from vault.decrypted_secrets;
