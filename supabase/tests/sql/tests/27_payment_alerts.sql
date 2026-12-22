-- Payment alerts for super admins (202612200035).
--   * payment_alerts() lists the payments something went wrong with, one entry per payment, for super admins only.
--     state: needs_you (a person has to look), on_its_way / returned (the automatic refund), sorted (a person did it).
--   * payment_alert_set(id, sorted) marks a payment as sorted, or undoes that. When Cashfree refused the refund,
--     sorted also stops the automatic tries (the buyer may have been paid back another way) and undo starts them
--     again. It never starts a refund that was never planned, and leaves one that is on its way alone.
--   * Nothing about the buyer is in the list.

-- Nothing from earlier tests is due here.
update wallet.gateway_orders set next_check_at = null, refund_check_at = null
 where next_check_at is not null or refund_check_at is not null;
insert into vault.decrypted_secrets (name, decrypted_secret) values ('gateway_check_key', 'key-27');
update wallet.app_config set value = 'true'::jsonb where key = 'wallet_enabled'; -- for everybody, as on live

-- Calls a public RPC as user p_user through role authenticated (like PostgREST), then switches back.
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

-- The seeded super admin (the owner) unless another user is given.
create function pg_temp.list(p_user uuid default '0000000f-0000-4000-8000-000000000001') returns jsonb language sql as $$
    select pg_temp.as_user(p_user, 'select public.payment_alerts()');
$$;

create function pg_temp.set_sorted(p_id bigint, p_sorted boolean, p_user uuid default '0000000f-0000-4000-8000-000000000001')
returns jsonb language sql as $$
    select pg_temp.as_user(p_user, format('select public.payment_alert_set(%L, %L)', p_id, p_sorted));
$$;

-- The entry of one payment, or null. Fails when a payment has more than one.
create function pg_temp.card(p_order text, p_payment text default null) returns jsonb language plpgsql as $$
declare j jsonb;
begin
    select jsonb_agg(x) into j from jsonb_array_elements(pg_temp.list()->'alerts') x
     where x->>'gateway_order_id' = p_order and x->>'payment_id' = coalesce(p_payment, 'pay_' || p_order);
    if jsonb_array_length(j) > 1 then
        raise exception 'ASSERT FAILED: % has % entries: %', p_order, jsonb_array_length(j), j;
    end if;
    return j->0;
end;
$$;

create function pg_temp.state(p_order text, p_payment text default null) returns text language sql as $$
    select pg_temp.card(p_order, p_payment)->>'state';
$$;

create function pg_temp.sort(p_order text, p_sorted boolean, p_user uuid default '0000000f-0000-4000-8000-000000000001')
returns jsonb language sql as $$
    select pg_temp.set_sorted((pg_temp.card(p_order)->>'id')::bigint, p_sorted, p_user);
$$;

create function pg_temp.gw(p_order text) returns wallet.gateway_orders language sql stable as $$
    select * from wallet.gateway_orders where gateway_order_id = p_order;
$$;

-- What the 5-minute job gets to send back now.
create function pg_temp.due() returns text[] language sql as $$
    select coalesce(array_agg(x->>'order_id' order by x->>'order_id'), '{}')
      from jsonb_array_elements(public.wallet_svc_claim_gateway_checks('key-27', 50)->'refunds') x;
$$;

create function pg_temp.result(p_order text, p_status text) returns jsonb language sql as $$
    select public.wallet_svc_gateway_refund_result(p_order, p_status);
$$;

-- A payment that bought nothing, as credit_gateway_order leaves it: planned = our records prove it, so it is due.
create function pg_temp.mk(p_order text, p_planned boolean, p_age interval default '10 minutes') returns void language sql as $$
    insert into wallet.gateway_orders (kind, ref_id, amount, gateway, gateway_order_id, status, outcome, paid_payment_id,
                                       paid_at, created_at, expires_at, next_check_at, refund_check_at)
    values ('order', gen_random_uuid(), 499, 'cashfree', p_order, 'paid', 'needs_refund', 'pay_' || p_order,
            now() - p_age, now() - p_age - interval '1 hour', now() - p_age, null, case when p_planned then now() end);
    select wallet_private.gateway_alert('gateway_payment_unapplied', g.id,
        jsonb_build_object('gateway_order_id', p_order, 'payment_id', 'pay_' || p_order, 'kind', 'order',
                           'ref_id', g.ref_id, 'amount', 499))
      from wallet.gateway_orders g where g.gateway_order_id = p_order;
$$;

insert into wallet.catalog_prices (kind, ref, price) values
    ('product', 't27-tee', 999), ('product', 't27-cap', 400), ('pass', 't27-party:ga', 499);
insert into public.parties (id, name, venue, city, starts_at, ends_at, passes, status)
values ('t27-party', 'T27', 'Hall 27', 'Pune', now() + interval '10 days', now() + interval '10 days 7 hours',
        '[{"id": "ga", "name": "GA", "price": 499, "capacity": 50}]', 'published');
insert into wallet.events (event_ref, name, starts_at, ends_at)
values ('t27-party', 'T27', now() + interval '10 days', now() + interval '10 days 7 hours');

-- u1 buys; u2 is an ordinary user; u3 runs the party; u4 is a second super admin; u5 is a guest.
select tst.mk_user(('00000027-0000-4000-8000-00000000000' || n)::uuid, 'u' || n || '.27@hidden.test') from generate_series(1, 5) n;
update auth.users set is_anonymous = true where id = '00000027-0000-4000-8000-000000000005';
insert into wallet.admins (user_id) values ('00000027-0000-4000-8000-000000000004');
insert into wallet.party_admins (user_id, eid) select '00000027-0000-4000-8000-000000000003', eid from wallet.events where event_ref = 't27-party';

-- ---------------------------------------------------------------- who may call them
do $$
declare
    f text;
    u uuid;
begin
    perform pg_temp.mk('t27_who', false);
    foreach f in array array['public.payment_alerts()', 'public.payment_alert_set(bigint, boolean)'] loop
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), true, 'authenticated calls ' || f);
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, 'anon cannot call ' || f);
        perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), false, 'service_role has no use for ' || f);
        perform tst.eq((select p.prosecdef and 'search_path=""' = any(p.proconfig) from pg_proc p where p.oid = f::regprocedure),
                       true, f || ' is security definer with an empty search_path');
    end loop;
    foreach u in array array[null, '00000027-0000-4000-8000-000000000001', '00000027-0000-4000-8000-000000000002',
                             '00000027-0000-4000-8000-000000000003', '00000027-0000-4000-8000-000000000005']::uuid[] loop
        perform tst.eq(pg_temp.list(u), '{"ok": false, "code": "NOT_ADMIN"}'::jsonb, 'no list for ' || coalesce(u::text, 'nobody'));
        perform tst.eq(pg_temp.set_sorted((pg_temp.card('t27_who')->>'id')::bigint, true, u), '{"ok": false, "code": "NOT_ADMIN"}'::jsonb,
                       'no marking for ' || coalesce(u::text, 'nobody'));
    end loop;
    perform tst.eq(pg_temp.state('t27_who'), 'needs_you', 'and nothing changed');
    perform tst.ok(pg_temp.list('00000027-0000-4000-8000-000000000004'), 'every super admin gets the list');
end;
$$;

begin;
update wallet.app_config set value = 'false'::jsonb where key = 'wallet_enabled';
do $$
begin
    perform tst.code(pg_temp.list('00000027-0000-4000-8000-000000000004'), 'WALLET_DISABLED', 'wallet off: no list');
    perform tst.code(pg_temp.set_sorted(1, true, '00000027-0000-4000-8000-000000000004'), 'WALLET_DISABLED', 'wallet off: no marking');
end;
$$;
rollback;

-- ---------------------------------------------------------------- a pass paid twice: the server does it all
do $$
declare
    t uuid;
    o uuid;
    s text;
begin
    insert into public.tickets (user_id, event_id, event, tier, quantity, total)
    values ('00000027-0000-4000-8000-000000000001', 't27-party', '{"id": "t27-party", "name": "T27"}',
            '{"id": "ga", "name": "GA", "price": 499}', 2, 998) returning id into t;
    foreach s in array array['t27_first', 't27_second'] loop
        update wallet.gateway_orders set expires_at = now() - interval '1 minute' where ref_id = t and status = 'created';
        perform tst.ok(public.wallet_svc_open_gateway_order('00000027-0000-4000-8000-000000000001', 'ticket', t, 998, 'cashfree', s,
                                                            now() + interval '30 minutes'), 'open ' || s);
    end loop;
    perform tst.ok(public.wallet_svc_credit_gateway_order('t27_second', 'pay_t27_second', 998, 'upi'), 'the pass is paid');
    perform tst.eq(pg_temp.card('t27_second'), null, 'a good payment is no alert');
    perform tst.ok(public.wallet_svc_credit_gateway_order('t27_first', 'pay_t27_first', 998, 'upi'), 'and paid again');

    perform tst.eq(pg_temp.card('t27_first') - 'id', jsonb_build_object(
        'kind', 'gateway_payment_unapplied', 'state', 'on_its_way', 'retrying', false, 'bought', 'ticket', 'party', 'T27',
        'items', '[{"name": "GA", "quantity": 2}]'::jsonb, 'amount', 998, 'gateway_order_id', 't27_first',
        'payment_id', 'pay_t27_first', 'created_at', now()), 'the whole entry: what, how much, which payment');
    perform tst.code(pg_temp.sort('t27_first', true), 'REFUND_ON_ITS_WAY', 'planned: nothing to sort');
    perform tst.eq((pg_temp.gw('t27_first')).refund_check_at, now(), 'and the refund stays planned');

    perform tst.eq(pg_temp.due(), '{t27_first}'::text[], 'the job takes it');
    perform tst.eq(pg_temp.state('t27_first'), 'on_its_way', 'being asked for');
    perform pg_temp.result('t27_first', 'pending');
    perform tst.eq(pg_temp.state('t27_first'), 'on_its_way', 'Cashfree has it');
    perform tst.code(pg_temp.sort('t27_first', true), 'REFUND_ON_ITS_WAY', 'sent: nothing to sort');
    perform pg_temp.result('t27_first', 'done');
    perform tst.eq(pg_temp.state('t27_first'), 'returned', 'back at the bank');
    perform tst.eq(pg_temp.card('t27_first')->>'closed_at', to_jsonb(now())#>>'{}', 'with the time it was booked');
    perform tst.code(pg_temp.sort('t27_first', true), 'REFUND_ON_ITS_WAY', 'returned: nothing to sort');
    perform tst.eq((select count(*) from wallet.alerts where sorted_at is not null or sorted_by is not null), 0::bigint, 'nobody sorted anything');

    -- a third payment on the order that was sent back: the refund of the other payment says nothing about this one
    perform tst.ok(public.wallet_svc_credit_gateway_order('t27_first', 'pay_t27_extra', 998, 'upi'), 'one more');
    perform tst.eq(pg_temp.card('t27_first', 'pay_t27_extra')->>'kind', 'gateway_duplicate_payment', 'its own entry');
    perform tst.eq(pg_temp.state('t27_first', 'pay_t27_extra'), 'needs_you', 'a person sends it back');
    perform tst.eq(pg_temp.state('t27_first'), 'returned', 'the first one stays returned');

    -- a shop order: every line, in order
    insert into public.orders (user_id, items, shipping_address, total, payment_method, checkout_source)
    values ('00000027-0000-4000-8000-000000000001',
            '[{"id": "l1", "product": {"id": "t27-tee", "name": "TEE"}, "size": "L", "quantity": 2},
              {"id": "l2", "product": {"id": "t27-cap", "name": "CAP"}, "quantity": 1}]',
            '{"fullName": "Hidden Person", "phone": "9990002727", "line1": "7 Hidden Lane", "city": "Pune"}', 2398, 'upi', 'direct')
    returning id into o;
    perform tst.ok(public.wallet_svc_open_gateway_order('00000027-0000-4000-8000-000000000001', 'order', o, 2398, 'cashfree', 't27_order',
                                                        now() + interval '30 minutes'), 'open the shop order');
    update public.orders set status = 'Shipped' where id = o;
    perform tst.ok(public.wallet_svc_credit_gateway_order('t27_order', 'pay_t27_order', 2398, 'upi'), 'paid after it was shipped by hand');
    perform tst.eq(pg_temp.card('t27_order') - 'id', jsonb_build_object(
        'kind', 'gateway_payment_unapplied', 'state', 'needs_you', 'retrying', false, 'bought', 'order',
        'items', '[{"name": "TEE", "size": "L", "quantity": 2}, {"name": "CAP", "quantity": 1}]'::jsonb, 'amount', 2398,
        'gateway_order_id', 't27_order', 'payment_id', 'pay_t27_order', 'created_at', now()), 'left to a person');

    -- the names come from the buyer's app: very long ones are cut
    update public.orders set items = jsonb_build_array(jsonb_build_object(
        'product', jsonb_build_object('id', 't27-tee', 'name', repeat('x', 500)), 'size', repeat('y', 500), 'quantity', 1)) where id = o;
    update public.tickets set event = jsonb_build_object('id', 't27-party', 'name', repeat('x', 500)),
                              tier = jsonb_build_object('id', 'ga', 'name', repeat('y', 500)) where id = t;
    perform tst.eq(length(pg_temp.card('t27_order')->'items'->0->>'name') || '/' || length(pg_temp.card('t27_order')->'items'->0->>'size'),
                   '80/20', 'product and size');
    perform tst.eq(length(pg_temp.card('t27_first')->>'party') || '/' || length(pg_temp.card('t27_first')->'items'->0->>'name'),
                   '80/80', 'party and pass');

    -- gone: the payment stays in the list without its lines
    delete from public.orders where id = o;
    perform tst.eq(pg_temp.card('t27_order') ? 'items', false, 'the order is gone');
    perform tst.eq(pg_temp.card('t27_order')->>'bought', 'order', 'it was a shop order');
end;
$$;

-- ---------------------------------------------------------------- Cashfree refuses: sorted stops the tries, undo starts them
do $$
declare
    v_id bigint;
begin
    perform pg_temp.mk('t27_refused', true);
    perform tst.eq(pg_temp.due(), '{t27_refused}'::text[], 'asked for');
    perform pg_temp.result('t27_refused', 'refused');
    perform tst.eq(pg_temp.card('t27_refused') - 'id', jsonb_build_object(
        'kind', 'gateway_refund_failed', 'state', 'needs_you', 'refund', 'refused', 'retrying', true, 'bought', 'order',
        'amount', 499, 'gateway_order_id', 't27_refused', 'payment_id', 'pay_t27_refused', 'created_at', now()),
        'one entry for its two alerts, and the server keeps trying');
    v_id := (pg_temp.card('t27_refused')->>'id')::bigint;
    perform tst.eq(v_id, (select min(id) from wallet.alerts where detail->>'gateway_order_id' = 't27_refused'), 'known by its first alert');

    perform tst.eq(pg_temp.set_sorted(v_id, true), '{"ok": true, "changed": true}'::jsonb, 'the buyer was paid back by hand');
    perform tst.eq(pg_temp.state('t27_refused'), 'sorted', 'sorted');
    perform tst.eq(pg_temp.card('t27_refused')->>'closed_at', to_jsonb(now())#>>'{}', 'with the time');
    perform tst.eq(pg_temp.card('t27_refused')->'retrying', 'false'::jsonb, 'the server stopped trying');
    perform tst.eq((pg_temp.gw('t27_refused')).refund_check_at, null, 'nothing planned any more');
    update wallet.gateway_orders set refund_check_at = now() where gateway_order_id = 't27_who'; -- another one is due
    perform tst.eq(pg_temp.due(), '{t27_who}'::text[], 'the job does not get it: the buyer is not paid twice');
    update wallet.gateway_orders set refund_check_at = null where gateway_order_id = 't27_who';
    perform tst.eq((select array_agg(distinct sorted_by) from wallet.alerts where detail->>'gateway_order_id' = 't27_refused'),
                   '{0000000f-0000-4000-8000-000000000001}'::uuid[], 'who did it, on both alerts');

    perform tst.eq(pg_temp.set_sorted(v_id, true, '00000027-0000-4000-8000-000000000004'), '{"ok": true, "changed": false}'::jsonb, 'told twice');
    perform tst.eq((select count(*) from wallet.alerts where sorted_by = '00000027-0000-4000-8000-000000000004'), 0::bigint, 'the first one keeps it');

    perform tst.eq(pg_temp.set_sorted(v_id, false), '{"ok": true, "changed": true}'::jsonb, 'undo');
    perform tst.eq(pg_temp.state('t27_refused'), 'needs_you', 'back on the list');
    perform tst.eq(pg_temp.card('t27_refused')->'retrying', 'true'::jsonb, 'and the server tries again');
    perform tst.eq((select count(*) from wallet.alerts where detail->>'gateway_order_id' = 't27_refused'
                       and (sorted_at is not null or sorted_by is not null)), 0::bigint, 'nobody sorted it');
    perform tst.eq(pg_temp.due(), '{t27_refused}'::text[], 'at the next run');
    perform tst.eq((pg_temp.gw('t27_refused')).refund_check_at, now() + interval '4 minutes', 'held for this run');
    perform tst.eq(pg_temp.set_sorted(v_id, false), '{"ok": true, "changed": false}'::jsonb, 'undo twice');
    perform tst.eq((pg_temp.gw('t27_refused')).refund_check_at, now() + interval '4 minutes', 'and the plan is left as it was');

    -- it works out after all, just before somebody taps
    perform pg_temp.result('t27_refused', 'pending');
    perform tst.eq(pg_temp.state('t27_refused'), 'on_its_way', 'Cashfree took it this time');
    perform tst.code(pg_temp.set_sorted(v_id, true), 'REFUND_ON_ITS_WAY', 'the person is told, so they do not pay it as well');
    perform tst.eq((pg_temp.gw('t27_refused')).refund_check_at is not null, true, 'and the server keeps following it');
    perform pg_temp.result('t27_refused', 'done');
    perform tst.eq(pg_temp.state('t27_refused'), 'returned', 'back at the bank');
end;
$$;

-- ---------------------------------------------------------------- the job was already asking when somebody tapped
do $$
declare
    s text;
begin
    foreach s in array array['t27_late_no', 't27_late_yes', 't27_late_stop'] loop
        perform pg_temp.mk(s, true, interval '2 days');
        perform pg_temp.result(s, 'refused');
        perform tst.eq(pg_temp.due() @> array[s], true, s || ': asked again');
        perform tst.eq(pg_temp.sort(s, true), '{"ok": true, "changed": true}'::jsonb, s || ': sorted in the meantime');
    end loop;

    perform pg_temp.result('t27_late_no', 'refused');
    perform tst.eq(pg_temp.state('t27_late_no'), 'sorted', 'refused once more: it stays sorted');
    perform tst.eq((pg_temp.gw('t27_late_no')).refund_check_at, null, 'and stopped');

    perform pg_temp.result('t27_late_yes', 'pending');
    perform tst.eq(pg_temp.state('t27_late_yes'), 'on_its_way', 'accepted after all: the money is going back, and the list says so');
    perform tst.eq((pg_temp.gw('t27_late_yes')).refund_check_at, now() + interval '1 day', 'so it is still followed up');
    perform pg_temp.result('t27_late_yes', 'done');
    perform tst.eq(pg_temp.state('t27_late_yes'), 'returned', 'to the end');

    perform pg_temp.result('t27_late_stop', 'cancelled');
    perform tst.eq(pg_temp.state('t27_late_stop'), 'needs_you', 'stopped by Cashfree: news, so it is back on the list');
    perform tst.eq(pg_temp.card('t27_late_stop')->>'refund', 'cancelled', 'with the latest answer');
end;
$$;

-- ---------------------------------------------------------------- a refund that Cashfree stopped, and one never planned
do $$
begin
    perform pg_temp.mk('t27_cancelled', true);
    perform pg_temp.result('t27_cancelled', 'cancelled');
    perform tst.eq(pg_temp.card('t27_cancelled')->>'state' || '/' || (pg_temp.card('t27_cancelled')->>'refund') || '/'
                   || (pg_temp.card('t27_cancelled')->>'retrying'), 'needs_you/cancelled/false', 'a person has to send it');
    perform tst.ok(pg_temp.sort('t27_cancelled', true), 'sorted');
    perform tst.ok(pg_temp.sort('t27_cancelled', false), 'undo');
    perform tst.eq((pg_temp.gw('t27_cancelled')).refund_check_at, null, 'undo does not ask for it again');

    -- somebody marked the order paid by hand: this can be the real payment, so the server must never send it back
    perform tst.eq(pg_temp.state('t27_who'), 'needs_you', 'a person has to look');
    perform tst.ok(pg_temp.sort('t27_who', true), 'sorted');
    perform tst.eq(pg_temp.state('t27_who'), 'sorted', 'off the list');
    perform tst.ok(pg_temp.sort('t27_who', false), 'undo');
    perform tst.eq(pg_temp.state('t27_who'), 'needs_you', 'back on the list');
    perform tst.eq((pg_temp.gw('t27_who')).refund_check_at, null, 'undo does not start a refund');
    perform tst.eq(pg_temp.due(), '{}'::text[], 'the job gets nothing');

    -- the last try, 6 months later: the server gives up and a person has to
    perform pg_temp.mk('t27_old', true, interval '7 months');
    perform pg_temp.due();
    perform tst.eq(pg_temp.state('t27_old'), 'needs_you', 'no answer and no more tries');
end;
$$;

-- ---------------------------------------------------------------- the other alerts about a payment
do $$
declare
    u uuid := '00000027-0000-4000-8000-000000000001';
    j jsonb;
    s text;
begin
    -- another amount, or another currency
    insert into wallet.gateway_orders (kind, ref_id, amount, gateway, gateway_order_id, expires_at)
    values ('order', gen_random_uuid(), 499, 'cashfree', 't27_amount', now() + interval '10 minutes');
    perform tst.code(public.wallet_svc_credit_gateway_order('t27_amount', 'pay_t27_amount', 400, 'upi'), 'AMOUNT_MISMATCH', 'too little');
    j := pg_temp.card('t27_amount');
    perform tst.eq(j->>'kind' || ' ' || (j->>'amount') || ' ' || (j->>'paid_amount') || ' ' || (j->>'state'),
                   'gateway_amount_mismatch 499 400 needs_you', 'what it costs and what came in');
    perform tst.code(public.wallet_svc_gateway_amount_alert('t27_amount', 'pay_t27_usd', 12.50, 'USD'), 'AMOUNT_MISMATCH', 'dollars');
    j := pg_temp.card('t27_amount', 'pay_t27_usd');
    perform tst.eq((j->>'paid_amount')::numeric || ' ' || (j->>'currency'), '12.50 USD', 'as it was paid');

    -- one Cashfree payment reported for two orders
    insert into wallet.gateway_orders (kind, ref_id, amount, gateway, gateway_order_id, expires_at)
    values ('order', gen_random_uuid(), 998, 'cashfree', 't27_reused', now() + interval '10 minutes');
    perform tst.code(public.wallet_svc_credit_gateway_order('t27_reused', 'pay_t27_second', 998, 'upi'), 'BAD_REQUEST', 'already used');
    perform tst.eq(pg_temp.card('t27_reused', 'pay_t27_second')->>'kind', 'gateway_payment_reused', 'used twice');

    -- a token load that could not be added: credit_topup and credit_gateway_order both write an alert, one payment
    perform tst.ok(public.wallet_svc_create_topup(u, 500, 'cashfree', 't27_load_1'), 'first load');
    perform tst.ok(public.wallet_svc_credit_topup('t27_load_1', 'pay_t27_load', 500), 'paid');
    j := public.wallet_svc_create_topup(u, 500, 'cashfree', 't27_load_2');
    perform tst.ok(public.wallet_svc_open_gateway_order(u, 'topup', (j->>'topup_id')::uuid, 500, 'cashfree', 't27_load_2',
                                                        now() + interval '30 minutes'), 'second load');
    perform tst.code(public.wallet_svc_credit_gateway_order('t27_load_2', 'pay_t27_load', 500, 'upi'), 'TOPUP_INVALID', 'same payment');
    perform tst.eq((select array_agg(kind order by id) from wallet.alerts where detail->>'gateway_order_id' = 't27_load_2'),
                   '{topup_payment_reused,gateway_topup_refused}'::text[], 'two alerts');
    j := pg_temp.card('t27_load_2', 'pay_t27_load');
    perform tst.eq(j->>'kind' || '/' || (j->>'bought') || '/' || (j->>'state'), 'gateway_topup_refused/topup/needs_you', 'one entry');
    perform tst.ok(pg_temp.set_sorted((j->>'id')::bigint, true), 'sorted');
    perform tst.eq((select count(*) from wallet.alerts where detail->>'gateway_order_id' = 't27_load_2' and sorted_at is null), 0::bigint, 'both alerts');

    -- a second payment for a load that was added already (the load has no gateway order)
    perform tst.ok(public.wallet_svc_credit_topup('t27_load_1', 'pay_t27_load_b', 500), 'paid again');
    j := pg_temp.card('t27_load_1', 'pay_t27_load_b');
    perform tst.eq(j->>'kind' || '/' || (j->>'bought') || '/' || (j->>'amount') || '/' || (j->>'state'),
                   'topup_duplicate_payment/topup/500/needs_you', 'the extra payment');

    -- sorting one payment leaves the other payments on the same order alone
    perform tst.ok(pg_temp.set_sorted((pg_temp.card('t27_amount')->>'id')::bigint, true), 'sorted');
    perform tst.eq(pg_temp.state('t27_amount') || '/' || pg_temp.state('t27_amount', 'pay_t27_usd'), 'sorted/needs_you', 'one of the two');

    -- other alerts are no payments
    insert into wallet.alerts (kind, subject) values ('pin_locked', 't27');
    perform tst.eq((select count(*) from jsonb_array_elements(pg_temp.list()->'alerts') x where x->>'kind' not like 'gateway\_%'
                       and x->>'kind' not like 'topup\_%'), 0::bigint, 'only payments are listed');
    perform tst.code(pg_temp.set_sorted((select max(id) from wallet.alerts where kind = 'pin_locked'), true), 'NOT_FOUND', 'and marked');
    perform tst.code(pg_temp.set_sorted(0, true), 'NOT_FOUND', 'unknown alert');
    perform tst.code(pg_temp.set_sorted(null, true), 'BAD_REQUEST', 'no alert');
    perform tst.code(pg_temp.set_sorted((pg_temp.card('t27_who')->>'id')::bigint, null), 'BAD_REQUEST', 'no choice');

    -- the buyer, and who sorted it, are not in the list
    update public.profiles set display_name = 'Hidden Person' where id = u;
    foreach s in array array['hidden', '9990002727', 'Pune', u::text, '0000000f-0000-4000-8000-000000000001'] loop
        perform tst.eq(position(lower(s) in lower(pg_temp.list()::text)), 0, s || ' is not in the list');
    end loop;
end;
$$;

-- ---------------------------------------------------------------- an admin's account is deleted
do $$
begin
    perform tst.ok(pg_temp.sort('t27_who', true, '00000027-0000-4000-8000-000000000004'), 'sorted by the second super admin');
    delete from auth.users where id = '00000027-0000-4000-8000-000000000004';
    perform tst.eq(pg_temp.state('t27_who'), 'sorted', 'it stays sorted');
    perform tst.eq((select sorted_by from wallet.alerts where detail->>'gateway_order_id' = 't27_who'), null, 'by nobody we know');
end;
$$;

-- ---------------------------------------------------------------- order and length of the list
begin;
delete from wallet.alerts;
insert into wallet.alerts (kind, subject, detail, created_at, sorted_at)
select 'gateway_duplicate_payment', 'x', jsonb_build_object('gateway_order_id', 'o' || n, 'payment_id', 'p' || n, 'amount', 1),
       now() - n * interval '1 minute', case when n % 2 = 0 then now() end
  from generate_series(1, 120) n;
do $$
declare
    j jsonb := pg_temp.list()->'alerts';
begin
    perform tst.eq(jsonb_array_length(j), 110, 'everything that needs somebody, and the latest 50 of the rest');
    perform tst.eq((select array_agg(x.v->>'gateway_order_id' order by x.n) from jsonb_array_elements(j) with ordinality x(v, n)
                     where x.n in (1, 2, 60, 61, 62, 110)), '{o1,o3,o119,o2,o4,o100}'::text[], 'what needs somebody first, newest first');
end;
$$;
delete from wallet.alerts;
select tst.eq(pg_temp.list(), '{"ok": true, "alerts": []}'::jsonb, 'nothing wrong: an empty list');
rollback;

update wallet.gateway_orders set refund_check_at = null where refund_check_at is not null;
delete from vault.decrypted_secrets;
update wallet.app_config set value = 'false'::jsonb where key = 'wallet_enabled';
