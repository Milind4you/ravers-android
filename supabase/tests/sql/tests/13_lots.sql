-- Universal tokens step 1: lots schema, purse -> lot migration, drift view.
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
    perform tst.eq(tst.topup(u, ea, 700), 700::bigint, 'purse A funded (old per-event functions)');
    perform tst.eq(tst.topup(u, eb, 300), 300::bigint, 'purse B funded');
    wid := tst.wallet_of(u);
    perform tst.eq(
        (select sum(e.amount)::bigint from wallet.ledger_entries e where e.account_id = wid::text || ':' || ea), 700::bigint, 'ledger A before');

    -- a wallet whose purse is empty is not migrated
    perform tst.topup(u2, ea, 100);
    wid2 := tst.wallet_of(u2);

    perform tst.eq(wallet_private.migrate_purses_to_lots() >= 2, true, 'migration reports lots created');

    -- one open lot, 1000, expiring 3 months from now
    perform tst.eq((select count(*) from tst.lots_of(wid)), 1::bigint, 'one lot');
    select * into r from tst.lots_of(wid);
    perform tst.eq(r.remaining, 1000::bigint, 'lot remaining');
    perform tst.eq(r.status, 'open', 'lot open');
    perform tst.eq(abs(extract(epoch from (r.expires_at - (now() + interval '3 months')))) < 60, true, 'expiry = now + 3 months');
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
    perform tst.eq(wallet_private.cfg_int('token_lot_months'), 3::bigint, 'token_lot_months = 3');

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
    perform tst.topup(u, ec, 400);
    perform tst.eq(wallet_private.migrate_purses_to_lots() >= 1, true, 'second migration creates a lot');
    perform tst.eq((select count(*) from tst.lots_of(wid)), 2::bigint, 'two lots after second migration');
    perform tst.eq((select remaining from tst.lots_of(wid) order by expires_at limit 1), 1000::bigint, 'first lot untouched');
    perform tst.eq((select remaining from tst.lots_of(wid) order by expires_at desc limit 1), 400::bigint, 'second lot 400');
    perform tst.eq((select max(expires_at) > min(expires_at) from tst.lots_of(wid)), true, 'second lot expires later');
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'no drift after second migration');

end $$;
