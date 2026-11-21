-- Party capacity, sold out, payment gating and cancel refunds as Rave Tokens (202611210011;
-- docs/superpowers/specs/2026-11-21-editable-parties-design.md, "Builder's calls").
--   * BEFORE INSERT on public.tickets: a ticket for a party must be for a published party whose
--     wallet.events row is open and for one of its passes (else PARTY_UNAVAILABLE, RVR04), and the pass
--     must have room: paid + pending booked in the last 30 minutes + the new quantity <= capacity (else
--     SOLD_OUT, RVR03). Tickets for events with no parties row are untouched.
--   * spend_tokens_for_ticket refuses the same ({ok:false, code: PARTY_UNAVAILABLE | SOLD_OUT}).
--   * party_set_status(.., 'cancelled') refunds every paid ticket once: token-paid gets its exact lots
--     back (restore_lots, test reclass undone), card/UPI-paid gets a new 12-month lot that extends the
--     balance; ledger 'refund' ticket_revenue -> purse. Pending tickets are cancelled with no credit.
--   * get_wallet history: type 'refund', label 'Party cancelled', amount = tokens refunded.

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

create function pg_temp.spend(p_user uuid, p_ticket uuid) returns jsonb language sql as $$
    select pg_temp.as_user(p_user, format('select public.spend_tokens_for_ticket(%L::uuid)', p_ticket));
$$;

-- A valid party with the given passes and no venue plan.
create function pg_temp.party(p_id text, p_passes jsonb) returns jsonb language sql as $$
    select jsonb_build_object(
        'id', p_id, 'name', upper(p_id), 'venue', 'Hall 21', 'city', 'Pune',
        'starts_at', date_trunc('minute', now() + interval '10 days'),
        'ends_at', date_trunc('minute', now() + interval '10 days 7 hours'),
        'passes', p_passes);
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

-- 'ok', or '<sqlstate> <message>' when the insert is refused.
create function pg_temp.try_ticket(p_user uuid, p_event text, p_tier text, p_price int, p_qty int, p_pay text,
                                   p_age interval default '0'::interval)
returns text language plpgsql as $$
begin
    perform pg_temp.mk_ticket(p_user, p_event, p_tier, p_price, p_qty, p_pay, p_age);
    return 'ok';
exception when others then
    return sqlstate || ' ' || sqlerrm;
end;
$$;

-- Net ledger amount on (type, id) over the txns referencing p_refs.
create function pg_temp.net(p_type text, p_id text, p_refs uuid[]) returns bigint language sql stable as $$
    select coalesce(sum(e.amount), 0)::bigint
      from wallet.ledger_entries e join wallet.ledger_txns x on x.id = e.txn_id
     where e.account_type = p_type and e.account_id = p_id and x.ref_id = any(p_refs);
$$;

-- ---------------------------------------------------------------- schema, privileges
do $$
begin
    perform tst.eq((select count(*) from pg_trigger
                     where tgrelid = 'public.tickets'::regclass and not tgisinternal and tgname = 'tickets_party_gate'),
                   1::bigint, 'tickets_party_gate trigger on public.tickets');
    perform tst.eq(to_regclass('wallet.ticket_refunds') is not null, true, 'wallet.ticket_refunds exists');
    perform tst.eq((select relrowsecurity from pg_class where oid = 'wallet.ticket_refunds'::regclass), true,
                   'ticket_refunds RLS on');
    perform tst.eq(has_table_privilege('authenticated', 'wallet.ticket_refunds', 'SELECT'), false,
                   'authenticated cannot read ticket_refunds');
    perform tst.eq(has_table_privilege('service_role', 'wallet.ticket_refunds', 'INSERT'), false,
                   'service_role cannot write ticket_refunds');
    perform tst.eq(pg_get_constraintdef((select oid from pg_constraint where conname = 'ledger_txns_kind_check'))
                   like '%''refund''%', true, 'ledger kind refund');
    perform tst.eq(has_function_privilege('authenticated', 'wallet_private.refund_ticket(uuid)', 'EXECUTE'), false,
                   'refund_ticket: not authenticated');
    perform tst.eq(has_function_privilege('service_role', 'wallet_private.refund_ticket(uuid)', 'EXECUTE'), false,
                   'refund_ticket: not service_role');
    perform tst.eq(has_function_privilege('authenticated', 'public.spend_tokens_for_ticket(uuid)', 'EXECUTE'), true,
                   'spend_tokens_for_ticket still executable by authenticated');
end;
$$;

-- ---------------------------------------------------------------- (a) gating and capacity
do $$
declare
    sup uuid := '0000000f-0000-4000-8000-000000000001';
    b1  uuid := tst.mk_user('00000021-0000-4000-8000-000000000001', 'b1.21@test');
    b2  uuid := tst.mk_user('00000021-0000-4000-8000-000000000002', 'b2.21@test');
    b3  uuid := tst.mk_user('00000021-0000-4000-8000-000000000003', 'b3.21@test');
    b4  uuid := tst.mk_user('00000021-0000-4000-8000-000000000004', 'b4.21@test');
    b5  uuid := tst.mk_user('00000021-0000-4000-8000-000000000005', 'b5.21@test');
    b6  uuid := tst.mk_user('00000021-0000-4000-8000-000000000006', 'b6.21@test');
    p   jsonb := pg_temp.party('t21-cap', jsonb_build_array(pg_temp.pass('ga', 499, 2), pg_temp.pass('vip', 799, 5)));
    t1  uuid;
    t6  uuid;
begin
    perform tst.ok(pg_temp.save(sup, p || '{"is_new": true}'), 'draft saved');
    perform tst.eq(pg_temp.try_ticket(b1, 't21-cap', 'ga', 499, 1, 'pending'), 'RVR04 PARTY_UNAVAILABLE',
                   'a draft cannot be booked');
    perform tst.ok(pg_temp.set_status(sup, 't21-cap', 'published'), 'publish');

    -- capacity 2: a stale pending (31 min) never counts
    perform tst.eq(pg_temp.try_ticket(b1, 't21-cap', 'ga', 499, 1, 'pending', interval '31 minutes'), 'ok', 'stale pending booked');
    perform tst.eq(pg_temp.try_ticket(b2, 't21-cap', 'ga', 499, 1, 'paid'), 'ok', 'booking 1 of 2 (paid)');
    perform tst.eq(pg_temp.try_ticket(b3, 't21-cap', 'ga', 499, 1, 'pending'), 'ok', 'booking 2 of 2 (fresh pending)');
    perform tst.eq(pg_temp.try_ticket(b4, 't21-cap', 'ga', 499, 1, 'pending'), 'RVR03 SOLD_OUT', 'third booking: SOLD_OUT');
    perform tst.eq(pg_temp.try_ticket(b4, 't21-cap', 'ga', 499, 1, 'paid'), 'RVR03 SOLD_OUT', 'a paid insert is refused too');
    perform tst.eq((select count(*) from public.tickets where event_id = 't21-cap'), 3::bigint, 'refused bookings wrote nothing');
    -- quantity counts, and other passes are independent
    perform tst.eq(pg_temp.try_ticket(b4, 't21-cap', 'vip', 799, 6, 'pending'), 'RVR03 SOLD_OUT', 'quantity 6 over capacity 5');
    perform tst.eq(pg_temp.try_ticket(b4, 't21-cap', 'vip', 799, 5, 'pending'), 'ok', 'quantity 5 fits capacity 5');
    -- a pass the party does not sell
    perform tst.eq(pg_temp.try_ticket(b5, 't21-cap', 'nope', 499, 1, 'pending'), 'RVR04 PARTY_UNAVAILABLE', 'unknown pass');
    -- a capacity raise makes room at once
    perform tst.ok(pg_temp.save(sup, jsonb_set(p, '{passes,0,capacity}', '3')), 'capacity raise');
    perform tst.eq(pg_temp.try_ticket(b5, 't21-cap', 'ga', 499, 1, 'pending'), 'ok', 'booking after the raise');
    perform tst.eq(pg_temp.try_ticket(b6, 't21-cap', 'ga', 499, 1, 'pending'), 'RVR03 SOLD_OUT', 'full again');
    perform tst.eq((public.party_pass_remaining()->'t21-cap'), '{"ga": 0, "vip": 0}'::jsonb, 'remaining agrees');

    -- events with no parties row behave as before
    perform tst.eq(tst.mk_event('t21-legacy') is not null, true, 'an event with no party');
    perform tst.eq(pg_temp.try_ticket(b1, 't21-legacy', 'anything', 300, 20, 'pending'), 'ok', 'legacy event: no gate');

    -- spend: a stale pending ticket whose place was taken is SOLD_OUT, nothing debited
    perform tst.eq(tst.topup(b1, 1000), 1000::bigint, 'b1 funded');
    select id into t1 from public.tickets where user_id = b1 and event_id = 't21-cap';
    perform tst.code(pg_temp.spend(b1, t1), 'SOLD_OUT', 'spend: stale pending, pass full');
    perform tst.eq(tst.balance(b1), 1000::bigint, 'SOLD_OUT debits nothing');
    perform tst.eq((select payment_status from public.tickets where id = t1), 'pending', 'SOLD_OUT leaves it pending');
    perform tst.ok(pg_temp.save(sup, jsonb_set(p, '{passes,0,capacity}', '4')), 'room for one more');
    perform tst.ok(pg_temp.spend(b1, t1), 'spend: the stale ticket fits after a raise');
    perform tst.eq(tst.balance(b1), 501::bigint, 'b1 paid 499');

    -- spend: unpublished, then a removed pass
    p := jsonb_set(p, '{passes,0,capacity}', '4');
    p := jsonb_set(p, '{passes}', (p->'passes') || pg_temp.pass('xtra', 900, 3));
    perform tst.ok(pg_temp.save(sup, p), 'add pass xtra');
    perform tst.eq(tst.topup(b6, 2000), 2000::bigint, 'b6 funded');
    t6 := pg_temp.mk_ticket(b6, 't21-cap', 'xtra', 900, 1, 'pending');
    perform tst.ok(pg_temp.set_status(sup, 't21-cap', 'draft'), 'unpublish');
    perform tst.code(pg_temp.spend(b6, t6), 'PARTY_UNAVAILABLE', 'spend: unpublished party');
    perform tst.eq(pg_temp.try_ticket(b6, 't21-cap', 'vip', 799, 1, 'pending'), 'RVR04 PARTY_UNAVAILABLE',
                   'unpublished party cannot be booked');
    perform tst.ok(pg_temp.set_status(sup, 't21-cap', 'published'), 'republish');
    perform tst.ok(pg_temp.save(sup, jsonb_set(p, '{passes}', (p->'passes') - 2)), 'remove unsold pass xtra');
    perform tst.code(pg_temp.spend(b6, t6), 'PARTY_UNAVAILABLE', 'spend: pass no longer sold');
    perform tst.eq(tst.balance(b6), 2000::bigint, 'PARTY_UNAVAILABLE debits nothing');
    perform tst.eq((select payment_status || '/' || status from public.tickets where id = t6), 'pending/Pending',
                   'refused spend leaves the ticket pending');
    -- other users' tickets still answer NOT_FOUND first (ids are not revealed)
    perform tst.code(pg_temp.spend(b5, t6), 'NOT_FOUND', 'spend: not the owner');
end;
$$;

-- ---------------------------------------------------------------- (b) cancel refunds as Rave Tokens
do $$
declare
    sup  uuid := '0000000f-0000-4000-8000-000000000001';
    c1   uuid := tst.mk_user('00000021-0000-4000-8000-0000000000c1', 'card.21@test');
    k1   uuid := tst.mk_user('00000021-0000-4000-8000-0000000000d1', 'tokens.21@test');
    k2   uuid;
    pn   uuid := tst.mk_user('00000021-0000-4000-8000-0000000000e1', 'pending.21@test');
    p    jsonb := pg_temp.party('t21-cancel', jsonb_build_array(pg_temp.pass('ga', 499, 10), pg_temp.pass('vip', 799, 10)));
    v_eid int;
    tc   uuid;
    tk   uuid;
    tk2  uuid;
    tp   uuid;
    wc   uuid;
    wk   uuid;
    wk2  uuid;
    lot0 uuid;
    lotr uuid;
    lots_before jsonb;
    j    jsonb;
    rc   uuid;
    rk   uuid;
    rk2  uuid;
begin
    perform tst.ok(pg_temp.save(sup, p || '{"is_new": true}'), 'save');
    perform tst.ok(pg_temp.set_status(sup, 't21-cancel', 'published'), 'publish');
    v_eid := (select eid from wallet.events where event_ref = 't21-cancel');

    -- card buyer: an older balance due in a month, and a card-paid ga ticket (499)
    perform tst.eq(tst.topup(c1, 100), 100::bigint, 'c1 has 100');
    wc := tst.wallet_of(c1);
    select id into lot0 from wallet.lots where wallet_id = wc;
    update wallet.lots set expires_at = now() + interval '1 month' where id = lot0;
    tc := pg_temp.mk_ticket(c1, 't21-cancel', 'ga', 499, 1, 'paid');

    -- token buyer: 1000, pays vip 799 with tokens
    perform tst.eq(tst.topup(k1, 1000), 1000::bigint, 'k1 has 1000');
    wk := tst.wallet_of(k1);
    select jsonb_agg(jsonb_build_array(l.id, l.remaining, l.expires_at, l.status) order by l.id) into lots_before
      from wallet.lots l where l.wallet_id = wk;
    tk := pg_temp.mk_ticket(k1, 't21-cancel', 'vip', 799, 1, 'pending');
    perform tst.ok(pg_temp.spend(k1, tk), 'k1 pays with tokens');
    perform tst.eq(tst.balance(k1), 201::bigint, 'k1 spent 799');

    -- token buyer on test tokens (sandbox): the spend's test reclass must be undone by the refund
    perform tst.cfg('test_tokens_enabled', 'true');
    k2 := tst.mk_user('00000021-0000-4000-8000-0000000000d2', 'testtokens.21@test');
    perform tst.cfg('test_tokens_enabled', 'false');
    wk2 := tst.wallet_of(k2);
    perform tst.eq(tst.balance(k2), 10000::bigint, 'k2 has its test tokens');
    tk2 := pg_temp.mk_ticket(k2, 't21-cancel', 'vip', 799, 1, 'pending');
    perform tst.ok(pg_temp.spend(k2, tk2), 'k2 pays with test tokens');
    perform tst.eq(pg_temp.net('test_funding', 'ravers', array[tk2]), 799::bigint, 'k2 spend reclassed to test_funding');

    -- pending buyer: no wallet, no credit
    tp := pg_temp.mk_ticket(pn, 't21-cancel', 'ga', 499, 2, 'pending');

    -- cancel
    j := pg_temp.set_status(sup, 't21-cancel', 'cancelled');
    perform tst.ok(j, 'cancel');
    perform tst.eq((j->>'changed')::boolean, true, 'cancel changed');
    perform tst.eq((select status from wallet.events where eid = v_eid), 'closed', 'wallet.events closed');
    perform tst.eq((select count(*) from public.tickets where event_id = 't21-cancel' and status = 'Cancelled'), 4::bigint,
                   'all four tickets Cancelled');
    perform tst.eq((select count(*) from wallet.ticket_refunds where party_id = 't21-cancel'), 3::bigint, 'three refunds');
    perform tst.eq(exists (select 1 from wallet.ticket_refunds where ticket_id = tp), false, 'pending ticket: no refund');
    perform tst.eq(exists (select 1 from wallet.wallets where user_id = pn), false, 'pending buyer: no wallet made');

    -- card buyer: a new 499 lot (12 months) that extends the older lot
    select r.id, r.lot_id into rc, lotr from wallet.ticket_refunds r where r.ticket_id = tc;
    perform tst.eq((select method || '/' || amount from wallet.ticket_refunds where id = rc), 'card/499', 'card refund row');
    perform tst.eq((select amount || '/' || remaining || '/' || status from wallet.lots where id = lotr), '499/499/open',
                   'card refund: a new 499 lot');
    perform tst.eq((select expires_at from wallet.lots where id = lotr), now() + interval '12 months', 'refund lot: 12 months');
    perform tst.eq((select expires_at from wallet.lots where id = lot0), now() + interval '12 months',
                   'refund lot extended the older balance');
    perform tst.eq((select is_test from wallet.lots where id = lotr), false, 'refund lot is real tokens');
    perform tst.eq(tst.balance(c1), 599::bigint, 'c1 balance 100 + 499');
    perform tst.eq(pg_temp.net('purse', wc::text, array[rc]), 499::bigint, 'card refund: purse +499');
    perform tst.eq(pg_temp.net('ticket_revenue', 'ravers', array[rc]), -499::bigint, 'card refund: ticket_revenue -499');
    perform tst.eq((select kind from wallet.ledger_txns where ref_id = rc), 'refund', 'card refund: ledger kind refund');

    -- token buyer: the exact lots back, no new lot
    select r.id into rk from wallet.ticket_refunds r where r.ticket_id = tk;
    perform tst.eq((select method || '/' || amount || '/' || (lot_id is null) from wallet.ticket_refunds where id = rk),
                   'tokens/799/true', 'token refund row');
    perform tst.eq((select jsonb_agg(jsonb_build_array(l.id, l.remaining, l.expires_at, l.status) order by l.id)
                      from wallet.lots l where l.wallet_id = wk), lots_before, 'token refund: original lots restored');
    perform tst.eq(tst.balance(k1), 1000::bigint, 'k1 back to 1000');
    perform tst.eq((select sum(amount)::bigint from wallet.lot_spends where kind = 'reversal' and ref_id = rk), 799::bigint,
                   'token refund: reversal lot_spends');
    perform tst.eq(pg_temp.net('ticket_revenue', 'ravers', array[tk, rk]), 0::bigint, 'k1: ticket_revenue nets to 0');

    -- test-token buyer: lots back and the reclass undone
    select r.id into rk2 from wallet.ticket_refunds r where r.ticket_id = tk2;
    perform tst.eq(tst.balance(k2), 10000::bigint, 'k2 back to 10000');
    perform tst.eq(pg_temp.net('test_funding', 'ravers', array[tk2, rk2]), 0::bigint, 'k2: test reclass undone');
    perform tst.eq(pg_temp.net('ticket_revenue', 'ravers', array[tk2, rk2]), 0::bigint, 'k2: ticket_revenue nets to 0');
    perform tst.eq((select count(*) from wallet.lots where wallet_id = wk2), 1::bigint, 'k2: no new lot');

    perform tst.check_ledger();

    -- (c) cancelling again changes nothing; refunding a ticket twice changes nothing
    j := pg_temp.set_status(sup, 't21-cancel', 'cancelled');
    perform tst.ok(j, 'cancel again');
    perform tst.eq((j->>'changed')::boolean, false, 'cancel again: unchanged');
    perform tst.eq(wallet_private.refund_ticket(tc), false, 'refund_ticket again: card ticket');
    perform tst.eq(wallet_private.refund_ticket(tk), false, 'refund_ticket again: token ticket');
    perform tst.eq(wallet_private.refund_ticket(tp), false, 'refund_ticket: pending ticket never');
    perform tst.eq((select count(*) from wallet.ticket_refunds where party_id = 't21-cancel'), 3::bigint, 'still three refunds');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'refund' and ref_id in (rc, rk, rk2)), 3::bigint,
                   'one refund txn per ticket');
    perform tst.eq(tst.balance(c1), 599::bigint, 'c1 unchanged');
    perform tst.eq(tst.balance(k1), 1000::bigint, 'k1 unchanged');

    -- after cancel: no booking, no payment
    perform tst.eq(pg_temp.try_ticket(tst.mk_user('00000021-0000-4000-8000-0000000000f1', 'late.21@test'),
                                      't21-cancel', 'ga', 499, 1, 'pending'), 'RVR04 PARTY_UNAVAILABLE',
                   'cancelled party cannot be booked');
    perform tst.code(pg_temp.spend(pn, tp), 'BAD_REQUEST', 'cancelled pending ticket cannot be paid');
    perform tst.code(pg_temp.spend(k1, tk), 'BAD_REQUEST', 'a refunded ticket is not a paid replay');

    -- (d) history: "Party cancelled · N tokens refunded" (label + amount; the app formats N)
    j := public.wallet_svc_get_wallet(c1);
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') h
                     where h->>'type' = 'refund' and h->>'label' = 'Party cancelled' and (h->>'amount')::bigint = 499
                       and h->>'id' = rc::text), 1::bigint, 'c1 history: refund 499');
    j := public.wallet_svc_get_wallet(k1);
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') h
                     where h->>'type' = 'refund' and h->>'label' = 'Party cancelled' and (h->>'amount')::bigint = 799),
                   1::bigint, 'k1 history: refund 799');
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') h
                     where h->>'type' = 'ticket' and (h->>'amount')::bigint = 799), 1::bigint, 'k1 history keeps the ticket spend');
    perform tst.eq((j->>'balance')::bigint, 1000::bigint, 'k1 get_wallet balance');
end;
$$;

-- ---------------------------------------------------------------- (e) a token refund onto an expired lot
-- The ticket drew a whole lot that has expired by the cancel: restore_lots reopens it, and the refund must be
-- valid 12 months from now like a load (not forfeited by the next sweep). A different lot that expired with
-- tokens in it is forfeited as usual, not revived.
do $$
declare
    sup  uuid := '0000000f-0000-4000-8000-000000000001';
    k3   uuid := tst.mk_user('00000021-0000-4000-8000-0000000000d3', 'expired.21@test');
    w    uuid;
    la   uuid;
    lb   uuid;
    tk   uuid;
    rk   uuid;
begin
    perform tst.ok(pg_temp.save(sup, pg_temp.party('t21-expiry', jsonb_build_array(pg_temp.pass('ga', 799, 10)))
                                     || '{"is_new": true}'), 'save t21-expiry');
    perform tst.ok(pg_temp.set_status(sup, 't21-expiry', 'published'), 'publish t21-expiry');
    perform tst.eq(tst.topup(k3, 799), 799::bigint, 'k3 has 799');
    w := tst.wallet_of(k3);
    select id into la from wallet.lots where wallet_id = w;
    tk := pg_temp.mk_ticket(k3, 't21-expiry', 'ga', 799, 1, 'pending');
    perform tst.ok(pg_temp.spend(k3, tk), 'k3 pays its whole lot');
    perform tst.eq(tst.topup(k3, 100), 100::bigint, 'k3 loads 100 more');
    select id into lb from wallet.lots where wallet_id = w and id <> la;
    -- both lots run out before the cancel (lot B still holds 100)
    update wallet.lots set expires_at = now() - interval '1 day' where wallet_id = w;

    perform tst.ok(pg_temp.set_status(sup, 't21-expiry', 'cancelled'), 'cancel t21-expiry');
    select id into rk from wallet.ticket_refunds where ticket_id = tk;
    perform tst.eq((select remaining || '/' || status from wallet.lots where id = la), '799/open', 'lot A restored');
    perform tst.eq((select expires_at from wallet.lots where id = la), now() + interval '12 months',
                   'restored lot valid 12 months from now');
    perform tst.eq((select remaining || '/' || status from wallet.lots where id = lb), '0/expired',
                   'lot B (expired with tokens) forfeited, not revived');
    perform tst.eq(tst.balance(k3), 799::bigint, 'the refund is spendable');
    perform tst.eq(wallet_private.expire_lots(w), 0, 'no forfeit follows the refund');
    perform tst.eq(tst.balance(k3), 799::bigint, 'still 799 after a sweep');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'forfeit' and ref_id = la), 0::bigint,
                   'the refunded lot was never forfeited');
    perform tst.eq((public.wallet_svc_get_wallet(k3)->>'balance')::bigint, 799::bigint, 'get_wallet balance 799');
    perform tst.check_ledger();
end;
$$;
