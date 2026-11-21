-- Universal tokens: lots schema, purse -> lot migration, drift view; FIFO spend, spending across events,
-- expiry (expire_lots), reversal into an expired lot, get_wallet shape.
do $$
declare
    u     uuid := tst.mk_user('00000013-0000-4000-8000-000000000001', 'lots13@test');
    u2    uuid := tst.mk_user('00000013-0000-4000-8000-000000000002', 'lots13b@test');
    ea    int  := tst.mk_event('t13-a');
    eb    int  := tst.mk_event('t13-b');
    wid   uuid;
    wid2  uuid;
    n     int;
    r     record;
    v_bad boolean;
begin
    perform tst.eq(tst.legacy_purse(u, ea, 700), 700::bigint, 'legacy purse A funded');
    perform tst.eq(tst.legacy_purse(u, eb, 300), 300::bigint, 'legacy purse B funded');
    wid := tst.wallet_of(u);
    perform tst.eq(
        (select sum(e.amount)::bigint from wallet.ledger_entries e where e.account_id = wid::text || ':' || ea), 700::bigint, 'ledger A before');

    -- a wallet whose purse is empty is not migrated
    perform tst.legacy_purse(u2, ea, 100);
    wid2 := tst.wallet_of(u2);

    perform tst.eq(wallet_private.migrate_purses_to_lots() >= 2, true, 'migration reports lots created');

    -- one open lot, 1000, expiring 12 months from now (202611210009)
    perform tst.eq((select count(*) from tst.lots_of(wid)), 1::bigint, 'one lot');
    select * into r from tst.lots_of(wid);
    perform tst.eq(r.remaining, 1000::bigint, 'lot remaining');
    perform tst.eq(r.status, 'open', 'lot open');
    perform tst.eq(abs(extract(epoch from (r.expires_at - (now() + interval '12 months')))) < 60, true, 'expiry = now + 12 months');
    perform tst.eq((select amount from wallet.lots where wallet_id = wid and amount = 1000), 1000::bigint, 'lot amount');
    perform tst.eq((select topup_id from wallet.lots where wallet_id = wid and amount = 1000), null::uuid, 'migrated lot has no topup');

    -- purses closed, forfeited unchanged, balance moved
    perform tst.eq((select count(*) from wallet.purses where wallet_id = wid and status = 'closed' and balance = 0 and forfeited = 0),
                   2::bigint, 'both purses closed, forfeited unchanged');
    perform tst.eq((select sum(e.amount)::bigint from wallet.ledger_entries e where e.account_id = wid::text), 1000::bigint, 'ledger universal = 1000');
    perform tst.eq((select coalesce(sum(e.amount), 0)::bigint from wallet.ledger_entries e where e.account_id = wid::text || ':' || ea), 0::bigint, 'ledger A = 0');
    perform tst.eq((select coalesce(sum(e.amount), 0)::bigint from wallet.ledger_entries e where e.account_id = wid::text || ':' || eb), 0::bigint, 'ledger B = 0');
    perform tst.eq((select count(*) from wallet.ledger_txns t where t.kind = 'adjustment' and t.eid in (ea, eb)), 3::bigint, 'one adjustment per purse (+u2)');
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'no drift');

    -- idempotent: nothing left to move
    perform tst.eq(wallet_private.migrate_purses_to_lots(), 0, 'second run is a no-op');
    perform tst.eq((select count(*) from wallet.purses where wallet_id = wid and migrated_to_lots), 2::bigint, 'migrated purses flagged');
    perform tst.eq((select remaining from tst.lots_of(wid)), 1000::bigint, 'lot unchanged after re-run');

    -- constraints
    begin
        insert into wallet.lots (wallet_id, amount, remaining, expires_at) values (wid, 100, 101, now());
        v_bad := false;
    exception when check_violation then v_bad := true; end;
    perform tst.eq(v_bad, true, 'remaining > amount rejected');
    begin
        insert into wallet.lots (wallet_id, amount, remaining, expires_at) values (wid, 100, -1, now());
        v_bad := false;
    exception when check_violation then v_bad := true; end;
    perform tst.eq(v_bad, true, 'negative remaining rejected');
    begin
        insert into wallet.lots (wallet_id, amount, remaining, expires_at, status) values (wid, 100, 100, now(), 'weird');
        v_bad := false;
    exception when check_violation then v_bad := true; end;
    perform tst.eq(v_bad, true, 'bad lot status rejected');
    begin
        insert into wallet.lot_spends (lot_id, kind, amount) values ((select id from wallet.lots where wallet_id = wid limit 1), 'payment', 0);
        v_bad := false;
    exception when check_violation then v_bad := true; end;
    perform tst.eq(v_bad, true, 'zero lot_spend rejected');
    begin
        insert into wallet.catalog_prices (kind, ref, price) values ('product', 'x', 0);
        v_bad := false;
    exception when check_violation then v_bad := true; end;
    perform tst.eq(v_bad, true, 'zero price rejected');

    -- widened ledger types accepted; topups.eid nullable
    begin  -- probes are rolled back so no store/ticket revenue rows persist
        perform wallet_private.ledger_post('adjustment', null, null, 'purse', wid::text, 'store_revenue', 'ravers', 1);
        perform wallet_private.ledger_post('adjustment', null, null, 'purse', wid::text, 'ticket_revenue', 'ravers', 1);
        raise exception using errcode = 'P0001', message = 'rollback-probe';
    exception when raise_exception then
        if sqlerrm <> 'rollback-probe' then raise; end if;
    end;
    insert into wallet.topups (wallet_id, eid, amount, gateway, gateway_order_id) values (wid, null, 100, 'dummy', 'dummy_order_t13_noeid');
    delete from wallet.topups where gateway_order_id = 'dummy_order_t13_noeid';
    perform tst.eq(wallet_private.cfg_int('token_lot_months'), 12::bigint, 'token_lot_months = 12');

    -- drift view detects a lot with no ledger backing
    update wallet.lots set remaining = remaining - 1 where wallet_id = wid and amount = 1000;
    perform tst.eq((select count(*) from wallet_private.balance_drift), 1::bigint, 'lot/ledger drift detected');
    update wallet.lots set remaining = remaining + 1 where wallet_id = wid and amount = 1000;
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'drift cleared');
end $$;

-- Separate transaction (now() differs): a later migration run gets its own lot and expiry.
do $$
declare
    u   uuid := '00000013-0000-4000-8000-000000000001';
    wid uuid := tst.wallet_of(u);
    ec  int;
begin
    ec := tst.mk_event('t13-c');
    perform tst.legacy_purse(u, ec, 400);
    perform tst.eq(wallet_private.migrate_purses_to_lots() >= 1, true, 'second migration creates a lot');
    perform tst.eq((select count(*) from tst.lots_of(wid)), 2::bigint, 'two lots after second migration');
    perform tst.eq((select remaining from wallet.lots where wallet_id = wid order by created_at limit 1), 1000::bigint, 'first lot untouched');
    perform tst.eq((select remaining from wallet.lots where wallet_id = wid order by created_at desc limit 1), 400::bigint, 'second lot 400');
    -- 202611210009: the newer load extends the older lot, so both share the later expiry
    perform tst.eq((select max(expires_at) = min(expires_at) from tst.lots_of(wid)), true, 'older lot extended to the new load');
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'no drift after second migration');

end $$;

-- ---------------------------------------------------------------- fifo_spend
do $$
declare
    payer uuid := tst.mk_user('00000013-0000-4000-8000-000000000011', 'lots13f@test');
    staff uuid := tst.mk_user('00000013-0000-4000-8000-000000000012', 'lots13fs@test');
    e     int  := tst.mk_event('t13-fifo');
    org   uuid := tst.mk_org('Org 13 fifo');
    v     uuid;
    t     uuid;
    k     bigint;
    wid   uuid;
    l1    uuid;
    l2    uuid;
    j     jsonb;
    ts    bigint := extract(epoch from now())::bigint;
begin
    v := tst.mk_vendor(e, org, 'Bar 13 fifo');
    perform tst.mk_staff(staff, e, 'staff', null, v);
    t := tst.mk_till(staff, e, v, 't13-fifo-till');
    k := tst.mk_key(payer, 't13-fifo-key');
    wid := tst.wallet_of(payer);
    perform tst.topup(payer, 500);
    perform tst.topup(payer, 500);
    -- the later-created lot expires first: spend order is by expiry, not creation
    select id into l2 from wallet.lots where wallet_id = wid order by created_at, id limit 1;
    select id into l1 from wallet.lots where wallet_id = wid and id <> l2;
    update wallet.lots set expires_at = now() + interval '10 days' where id = l1;
    update wallet.lots set expires_at = now() + interval '80 days' where id = l2;

    j := public.wallet_svc_redeem(t, staff, k, 1, wid, 0, 700, 'f1', ts);
    perform tst.approved(j, false, 'redeem 700');
    perform tst.eq((j->>'balance')::bigint, 300::bigint, 'balance 300');
    perform tst.eq((select remaining from wallet.lots where id = l1), 0::bigint, 'soonest lot emptied first');
    perform tst.eq((select remaining from wallet.lots where id = l2), 300::bigint, 'later lot keeps 300');
    perform tst.eq((select string_agg(ls.amount::text, ',' order by ls.id) from wallet.lot_spends ls
                     where ls.kind = 'payment' and ls.ref_id = (j->>'payment_id')::uuid), '-500,-200', 'lot_spends in FIFO order');
    perform tst.eq((select lot_id from wallet.lot_spends where kind = 'payment' and ref_id = (j->>'payment_id')::uuid order by id limit 1),
                   l1, 'first lot_spend on the soonest lot');
    perform tst.eq((select status from wallet.lots where id = l1), 'open', 'an emptied lot stays open (it was spent, not expired)');
end;
$$;

-- ---------------------------------------------------------------- spend_across_events
do $$
declare
    payer uuid := tst.mk_user('00000013-0000-4000-8000-000000000021', 'lots13x@test');
    staff uuid := tst.mk_user('00000013-0000-4000-8000-000000000022', 'lots13xs@test');
    ea    int  := tst.mk_event('t13-x-a');
    eb    int  := tst.mk_event('t13-x-b');
    oa    uuid := tst.mk_org('Org 13 x A');
    ob    uuid := tst.mk_org('Org 13 x B');
    va    uuid;
    vb    uuid;
    ta    uuid;
    tb    uuid;
    k     bigint;
    wid   uuid;
    ja    jsonb;
    jb    jsonb;
    ts    bigint := extract(epoch from now())::bigint;
begin
    va := tst.mk_vendor(ea, oa, 'Bar 13 A');
    vb := tst.mk_vendor(eb, ob, 'Bar 13 B');
    perform tst.mk_staff(staff, ea, 'staff', null, va);
    perform tst.mk_staff(staff, eb, 'staff', null, vb);
    ta := tst.mk_till(staff, ea, va, 't13-x-till-a');
    tb := tst.mk_till(staff, eb, vb, 't13-x-till-b');
    k := tst.mk_key(payer, 't13-x-key');
    wid := tst.wallet_of(payer);
    perform tst.eq(tst.topup(payer, 1000), 1000::bigint, 'one top-up');

    ja := public.wallet_svc_redeem(ta, staff, k, 1, wid, 0, 200, 'xa', ts);
    jb := public.wallet_svc_redeem(tb, staff, k, 2, wid, 0, 300, 'xb', ts);
    perform tst.approved(ja, false, 'pay 200 at event A');
    perform tst.approved(jb, false, 'pay 300 at event B');
    perform tst.eq((jb->>'balance')::bigint, 500::bigint, 'balance = total - 500');
    perform tst.eq(tst.balance(payer), 500::bigint, 'universal balance 500');
    perform tst.eq((select eid from wallet.payments where id = (ja->>'payment_id')::uuid), ea, 'A payment on event A');
    perform tst.eq((select eid from wallet.payments where id = (jb->>'payment_id')::uuid), eb, 'B payment on event B');
    perform tst.eq((select sum(le.amount) from wallet.ledger_entries le join wallet.ledger_txns x on x.id = le.txn_id
                     where le.account_type = 'organizer_payable' and le.account_id = ob::text and x.eid = eb), 300::numeric,
                   'B organizer payable on event B');
end;
$$;

-- ---------------------------------------------------------------- expired_lot_not_spendable
do $$
declare
    payer uuid := tst.mk_user('00000013-0000-4000-8000-000000000031', 'lots13e@test');
    staff uuid := tst.mk_user('00000013-0000-4000-8000-000000000032', 'lots13es@test');
    e     int  := tst.mk_event('t13-exp');
    org   uuid := tst.mk_org('Org 13 exp');
    v     uuid;
    t     uuid;
    k     bigint;
    wid   uuid;
    lot   uuid;
    n_fr  numeric;
    ts    bigint := extract(epoch from now())::bigint;
begin
    v := tst.mk_vendor(e, org, 'Bar 13 exp');
    perform tst.mk_staff(staff, e, 'staff', null, v);
    t := tst.mk_till(staff, e, v, 't13-exp-till');
    k := tst.mk_key(payer, 't13-exp-key');
    wid := tst.wallet_of(payer);
    perform tst.topup(payer, 400);
    select id into lot from wallet.lots where wallet_id = wid;
    update wallet.lots set expires_at = now() - interval '1 second' where id = lot;
    perform tst.eq(tst.balance(payer), 0::bigint, 'an expired lot is not spendable');

    -- consume_lots skips it: the till sees INSUFFICIENT_BALANCE (its code for INSUFFICIENT_FUNDS)
    perform tst.code(public.wallet_svc_redeem(t, staff, k, 1, wid, 0, 100, 'e1', ts), 'INSUFFICIENT_BALANCE', 'redeem against an expired lot');
    perform tst.eq((select remaining from wallet.lots where id = lot), 400::bigint, 'nothing taken from the expired lot');
    -- consume_lots itself raises INSUFFICIENT_FUNDS
    begin
        perform wallet_private.consume_lots(wid, 100, 'payment', gen_random_uuid());
        raise exception 'ASSERT FAILED: consume_lots should have raised';
    exception when sqlstate 'RVR02' then
        perform tst.eq(sqlerrm, 'INSUFFICIENT_FUNDS', 'consume_lots raises INSUFFICIENT_FUNDS');
    end;

    select coalesce(sum(amount), 0) into n_fr from wallet.ledger_entries where account_type = 'forfeited_revenue';
    perform tst.eq(wallet_private.expire_lots(), 1, 'expire_lots() expires one lot');
    perform tst.eq((select coalesce(sum(amount), 0) from wallet.ledger_entries where account_type = 'forfeited_revenue') - n_fr,
                   400::numeric, 'forfeited_revenue +400');
    perform tst.eq((select remaining || '/' || status from wallet.lots where id = lot), '0/expired', 'lot expired with remaining 0');
    perform tst.eq((select count(*) from wallet.ledger_txns x where x.kind = 'forfeit' and x.ref_id = lot and x.eid is null), 1::bigint,
                   'one forfeit txn per lot, no event');
    perform tst.eq(wallet_private.expire_lots(), 0, 'expire_lots() again is a no-op');
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'no drift after expiry');
end;
$$;

-- ---------------------------------------------------------------- reverse_into_expired_lot
do $$
declare
    payer uuid := tst.mk_user('00000013-0000-4000-8000-000000000041', 'lots13r@test');
    staff uuid := tst.mk_user('00000013-0000-4000-8000-000000000042', 'lots13rs@test');
    sup   uuid := tst.mk_user('00000013-0000-4000-8000-000000000043', 'lots13rsup@test');
    e     int  := tst.mk_event('t13-rev');
    org   uuid := tst.mk_org('Org 13 rev');
    v     uuid;
    t     uuid;
    k     bigint;
    wid   uuid;
    lot   uuid;
    pid   uuid;
    j     jsonb;
    ts    bigint := extract(epoch from now())::bigint;
begin
    v := tst.mk_vendor(e, org, 'Bar 13 rev');
    perform tst.mk_staff(staff, e, 'staff', null, v);
    perform tst.mk_staff(sup, e, 'supervisor', org, null, '1313');
    t := tst.mk_till(staff, e, v, 't13-rev-till');
    k := tst.mk_key(payer, 't13-rev-key');
    wid := tst.wallet_of(payer);
    perform tst.topup(payer, 500);
    select id into lot from wallet.lots where wallet_id = wid;
    pid := (public.wallet_svc_redeem(t, staff, k, 1, wid, 0, 300, 'r1', ts)->>'payment_id')::uuid;
    perform tst.eq((select remaining from wallet.lots where id = lot), 200::bigint, 'paid 300');

    -- the lot expires: 200 forfeited
    update wallet.lots set expires_at = now() - interval '1 second' where id = lot;
    perform tst.eq(wallet_private.expire_lots(wid), 1, 'lot expired');
    perform tst.eq((select remaining || '/' || status from wallet.lots where id = lot), '0/expired', 'expired lot holds nothing');

    -- the refund goes back to that same lot ...
    j := public.wallet_svc_reverse_payment(t, staff, pid, '1313', 'late refund');
    perform tst.ok(j, 'reverse into the expired lot');
    perform tst.eq((select remaining from wallet.lots where id = lot), 300::bigint, 'lot remaining 300 after reversal');
    perform tst.eq((select status from wallet.lots where id = lot), 'open', 'reopened until the next sweep');
    perform tst.eq((j->>'balance')::bigint, 0::bigint, 'spendable balance stays 0 (lot is past expiry)');
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'no drift after reversal');
    perform tst.eq((select count(*) from wallet.lot_spends where lot_id = lot and kind = 'reversal' and amount = 300), 1::bigint,
                   'reversal lot_spend +300');

    -- ... and the next sweep forfeits it
    perform tst.eq(wallet_private.expire_lots(), 1, 'next expire_lots forfeits it');
    perform tst.eq((select remaining || '/' || status from wallet.lots where id = lot), '0/expired', 'expired again');
    perform tst.eq((select sum(le.amount) from wallet.ledger_entries le join wallet.ledger_txns x on x.id = le.txn_id
                     where x.kind = 'forfeit' and x.ref_id = lot and le.account_type = 'forfeited_revenue'), 500::numeric,
                   'forfeited 200 + 300');
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'drift empty');
end;
$$;

-- ---------------------------------------------------------------- get_wallet_shape
do $$
declare
    payer uuid := tst.mk_user('00000013-0000-4000-8000-000000000051', 'lots13g@test');
    wid   uuid;
    l_old uuid;
    l_soon uuid;
    l_late uuid;
    e     int;
    j     jsonb;
    x     jsonb;
begin
    perform tst.topup(payer, 100);
    perform tst.topup(payer, 500);
    perform tst.topup(payer, 800);
    wid := tst.wallet_of(payer);
    select id into l_old from wallet.lots where wallet_id = wid and amount = 100;
    select id into l_soon from wallet.lots where wallet_id = wid and amount = 500;
    select id into l_late from wallet.lots where wallet_id = wid and amount = 800;
    update wallet.lots set expires_at = now() - interval '1 minute' where id = l_old;
    update wallet.lots set expires_at = now() + interval '10 days' where id = l_soon;
    update wallet.lots set expires_at = now() + interval '80 days' where id = l_late;
    -- a legacy per-event forfeit (as the pre-universal close_event left it): ref = wallet id, event named
    e := tst.mk_event('t13-shape');
    perform tst.legacy_purse(payer, e, 150);
    perform wallet_private.ledger_post('forfeit', wid, e, 'purse', wallet_private.purse_account(wid, e),
                                       'forfeited_revenue', 'ravers', 150);
    update wallet.purses set forfeited = 150, balance = 0, status = 'closed' where wallet_id = wid and eid = e;

    j := public.wallet_svc_get_wallet(payer);
    perform tst.ok(j, 'get_wallet');
    perform tst.eq((j->>'wallet_id')::uuid, wid, 'wallet_id');
    perform tst.eq(j->>'status', 'active', 'status');
    perform tst.eq((j->>'balance')::bigint, 1300::bigint, 'balance excludes the expired lot');
    perform tst.eq((select status from wallet.lots where id = l_old), 'expired', 'get_wallet ran expire_lots first');
    perform tst.eq((j->'next_expiry'->>'amount')::bigint, 500::bigint, 'next_expiry.amount = soonest lot remaining');
    perform tst.eq((j->'next_expiry'->>'expires_at')::timestamptz, (select expires_at from wallet.lots where id = l_soon),
                   'next_expiry.expires_at');
    perform tst.eq(jsonb_array_length(j->'lots'), 2, 'only open lots listed');
    perform tst.eq(j->'lots'->0, jsonb_build_object('id', l_soon, 'amount', 500, 'remaining', 500,
                                                    'expires_at', (select expires_at from wallet.lots where id = l_soon)),
                   'lot shape, soonest first');
    select h into x from jsonb_array_elements(j->'history') h where h->>'type' = 'expired' and (h->>'amount')::bigint = 100;
    perform tst.eq((x->>'amount')::bigint, 100::bigint, 'history has an expired row');
    perform tst.eq(x->'eid', null::jsonb, 'expired row has no eid');
    perform tst.eq(x ? 'label', false, 'lot expiry row has no label');
    perform tst.eq((x->>'id')::uuid, (select id from wallet.ledger_txns where kind = 'forfeit' and ref_id = l_old), 'expired row id = forfeit txn');
    select h into x from jsonb_array_elements(j->'history') h where h->>'type' = 'expired' and (h->>'amount')::bigint = 150;
    perform tst.eq(x->>'label', 'T13-SHAPE', 'legacy forfeit row: expired, labelled with the event');
    perform tst.eq(x->'eid', null::jsonb, 'legacy forfeit row has no eid');
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') h where h->>'type' = 'expired'), 2::bigint,
                   'exactly the two expiry rows (other wallets'' forfeits excluded)');
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') h where h->>'type' = 'topup'), 4::bigint, 'four topup rows');
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') h
                     where h->>'type' not in ('topup', 'payment', 'reversal', 'expired', 'order', 'ticket')), 0::bigint,
                   'only known history types');
    perform tst.eq((j->>'server_time_ms')::bigint > 1700000000000, true, 'server_time_ms');
end;
$$;
