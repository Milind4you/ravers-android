-- close_event (forfeiture, idempotency, permissions) and settlement (totals, fee rounding).
do $$
declare
    p1    uuid := tst.mk_user('00000006-0000-4000-8000-000000000001', 'p6a@test');
    p2    uuid := tst.mk_user('00000006-0000-4000-8000-000000000002', 'p6b@test');
    p3    uuid := tst.mk_user('00000006-0000-4000-8000-000000000003', 'p6c@test');
    p4    uuid := tst.mk_user('00000006-0000-4000-8000-000000000004', 'p6d@test');
    staff uuid := tst.mk_user('00000006-0000-4000-8000-000000000005', 's6@test');
    ou1   uuid := tst.mk_user('00000006-0000-4000-8000-000000000006', 'ou6a@test');
    ou2   uuid := tst.mk_user('00000006-0000-4000-8000-000000000007', 'ou6b@test');
    adm   uuid := tst.mk_user('00000006-0000-4000-8000-000000000008', 'adm6@test');
    rando uuid := tst.mk_user('00000006-0000-4000-8000-000000000009', 'rando6@test');
    e     int  := tst.mk_event('t06');
    o1    uuid := tst.mk_org('Org 06 A');
    o2    uuid := tst.mk_org('Org 06 B');
    o3    uuid := tst.mk_org('Org 06 C (no sales)');
    v1    uuid;
    v2    uuid;
    v3    uuid;
    t1    uuid;
    t2    uuid;
    k1    bigint;
    k2    bigint;
    w1    uuid;
    w2    uuid;
    ts    bigint := extract(epoch from now())::bigint;
    j     jsonb;
    j2    jsonb;
    pay   uuid;
    n     bigint;
    r     record;
begin
    v1 := tst.mk_vendor(e, o1, 'Bar 06');
    v2 := tst.mk_vendor(e, o2, 'Stall 06');
    v3 := tst.mk_vendor(e, o3, 'Empty 06');
    perform tst.mk_staff(staff, e, 'supervisor', o1, null, '1357');
    perform tst.mk_staff(ou1, e, 'organizer', o1);
    perform tst.mk_staff(ou2, e, 'organizer', o2);
    insert into wallet.admins (user_id) values (adm);
    t1 := tst.mk_till(staff, e, v1, 't06-till-1');
    t2 := tst.mk_till(staff, e, v2, 't06-till-2');
    k1 := tst.mk_key(p1, 't06-k1');
    k2 := tst.mk_key(p2, 't06-k2');
    w1 := tst.wallet_of(p1);
    w2 := tst.wallet_of(p2);
    perform tst.topup(p1, e, 1000);
    perform tst.topup(p2, e, 500);
    perform tst.topup(p3, e, 300);   -- never spends
    perform tst.ok(public.wallet_svc_create_topup(p4, e, 100, 'dummy', 'dummy_order_t06_p4'), 'p4 wallet');
    perform tst.topup(p4, e, 100);
    -- p4 spends everything: a zero-balance purse at close

    perform tst.approved(public.wallet_svc_redeem(t1, staff, k1, 1, w1, e, 333, 'a1', ts), false, 'p1 333 @ A');
    perform tst.approved(public.wallet_svc_redeem(t2, staff, k1, 2, w1, e, 167, 'a2', ts), false, 'p1 167 @ B');
    pay := (public.wallet_svc_redeem(t1, staff, k2, 1, w2, e, 101, 'b1', ts)->>'payment_id')::uuid;
    perform tst.ok(public.wallet_svc_reverse_payment(t1, staff, pay, '1357', 'refund'), 'reverse p2 101 @ A');
    perform tst.approved(public.wallet_svc_redeem(t2, staff, k2, 2, w2, e, 99, 'b2', ts), false, 'p2 99 @ B');
    perform tst.approved(public.wallet_svc_redeem(t2, staff, tst.mk_key(p4, 't06-k4'), 1, tst.wallet_of(p4), e, 100, 'd1', ts),
                         false, 'p4 spends all');

    -- settlement permissions
    perform tst.code(public.wallet_svc_settlement(rando, e), 'FORBIDDEN', 'settlement: random user');
    perform tst.code(public.wallet_svc_settlement(staff, e), 'FORBIDDEN', 'settlement: supervisor');
    perform tst.code(public.wallet_svc_settlement(adm, -5), 'NOT_FOUND', 'settlement: unknown event');

    -- fee 0
    j := public.wallet_svc_settlement(adm, e);
    perform tst.ok(j, 'settlement admin');
    perform tst.eq((j->>'eid')::int, e, 'settlement eid');
    perform tst.eq((j->>'fee_bps')::int, 0, 'default fee 0');
    perform tst.eq(jsonb_array_length(j->'organizers'), 3, 'all organizers of the event');
    select x.* into r from jsonb_to_recordset(j->'organizers')
        as x(organizer_id uuid, name text, gross bigint, reversed bigint, net_collected bigint, fee bigint, payable bigint, payments bigint)
     where x.organizer_id = o1;
    perform tst.eq(r.gross, 434::bigint, 'A gross');
    perform tst.eq(r.reversed, 101::bigint, 'A reversed');
    perform tst.eq(r.net_collected, 333::bigint, 'A net');
    perform tst.eq(r.fee, 0::bigint, 'A fee 0');
    perform tst.eq(r.payable, 333::bigint, 'A payable');
    perform tst.eq(r.payments, 1::bigint, 'A posted payments');
    perform tst.eq(r.name, 'Org 06 A', 'A name');
    select x.* into r from jsonb_to_recordset(j->'organizers')
        as x(organizer_id uuid, gross bigint, reversed bigint, net_collected bigint, fee bigint, payable bigint, payments bigint)
     where x.organizer_id = o2;
    perform tst.eq(r.gross, 366::bigint, 'B gross');
    perform tst.eq(r.net_collected, 366::bigint, 'B net');
    perform tst.eq(r.payments, 3::bigint, 'B posted payments');
    select x.* into r from jsonb_to_recordset(j->'organizers')
        as x(organizer_id uuid, gross bigint, payable bigint, payments bigint)
     where x.organizer_id = o3;
    perform tst.eq(r.gross, 0::bigint, 'C gross 0');
    perform tst.eq(r.payments, 0::bigint, 'C payments 0');
    perform tst.eq(j->'totals', '{"gross": 800, "reversed": 101, "net_collected": 699, "fee": 0, "payable": 699, "payments": 4}'::jsonb, 'totals fee 0');

    -- settlement agrees with the ledger
    for r in select x.organizer_id, x.net_collected
               from jsonb_to_recordset(j->'organizers') as x(organizer_id uuid, net_collected bigint) loop
        select coalesce(sum(le.amount), 0) into n
          from wallet.ledger_entries le join wallet.ledger_txns t on t.id = le.txn_id
         where le.account_type = 'organizer_payable' and le.account_id = r.organizer_id::text and t.eid = e;
        perform tst.eq(n, r.net_collected, 'ledger organizer_payable = net_collected for ' || r.organizer_id);
    end loop;

    -- an organizer sees only their own row
    j2 := public.wallet_svc_settlement(ou1, e);
    perform tst.ok(j2, 'settlement organizer');
    perform tst.eq(jsonb_array_length(j2->'organizers'), 1, 'organizer sees one row');
    perform tst.eq((j2->'organizers'->0->>'organizer_id')::uuid, o1, 'own row');
    perform tst.eq((j2->'totals'->>'payable')::bigint, 333::bigint, 'own totals');

    -- global fee 100 bps (1%): floor(333*100/10000)=3, floor(366*100/10000)=3
    perform tst.cfg('platform_fee_bps', '100');
    j := public.wallet_svc_settlement(adm, e);
    perform tst.eq((j->>'fee_bps')::int, 100, 'global fee bps');
    perform tst.eq(j->'totals'->'fee', '6'::jsonb, 'fee 3 + 3');
    perform tst.eq(j->'totals'->'payable', '693'::jsonb, 'payable 330 + 363');
    -- per-event fee 250 bps overrides: floor(8.325)=8, floor(9.15)=9
    update wallet.events set platform_fee_bps = 250 where eid = e;
    j := public.wallet_svc_settlement(adm, e);
    perform tst.eq((j->>'fee_bps')::int, 250, 'event fee bps');
    perform tst.eq((select (x->>'fee')::bigint from jsonb_array_elements(j->'organizers') x where (x->>'organizer_id')::uuid = o1), 8::bigint, 'A fee floor(8.325)');
    perform tst.eq((select (x->>'payable')::bigint from jsonb_array_elements(j->'organizers') x where (x->>'organizer_id')::uuid = o1), 325::bigint, 'A payable 325');
    perform tst.eq((select (x->>'fee')::bigint from jsonb_array_elements(j->'organizers') x where (x->>'organizer_id')::uuid = o2), 9::bigint, 'B fee floor(9.15)');
    perform tst.eq((select (x->>'payable')::bigint from jsonb_array_elements(j->'organizers') x where (x->>'organizer_id')::uuid = o2), 357::bigint, 'B payable 357');
    perform tst.eq(j->'totals'->'fee', '17'::jsonb, 'total fee 17');
    perform tst.eq(j->'totals'->'payable', '682'::jsonb, 'total payable 682');
    -- 9999 bps: fee never exceeds net, all integer
    update wallet.events set platform_fee_bps = 9999 where eid = e;
    j := public.wallet_svc_settlement(adm, e);
    perform tst.eq((select (x->>'fee')::bigint from jsonb_array_elements(j->'organizers') x where (x->>'organizer_id')::uuid = o1), 332::bigint, 'A fee floor(332.9667)');
    update wallet.events set platform_fee_bps = 0 where eid = e;
    perform tst.cfg('platform_fee_bps', '0');
    perform tst.eq((public.wallet_svc_settlement(adm, e)->>'forfeited_total')::bigint, 0::bigint, 'nothing forfeited before close');

    -- close_event permissions and timing
    perform tst.code(public.wallet_svc_close_event(rando, e), 'FORBIDDEN', 'close: random user');
    perform tst.code(public.wallet_svc_close_event(staff, e), 'FORBIDDEN', 'close: supervisor');
    perform tst.code(public.wallet_svc_close_event(adm, -5), 'NOT_FOUND', 'close: unknown event');
    perform tst.code(public.wallet_svc_close_event(ou1, e), 'BAD_REQUEST', 'close: organizer too early');
    perform tst.code(public.wallet_svc_close_event(ou1, e, true), 'BAD_REQUEST', 'close: organizer cannot force');
    perform tst.code(public.wallet_svc_close_event(adm, e, false), 'BAD_REQUEST', 'close: admin without force too early');
    update wallet.events set starts_at = now() - interval '10 hours', ends_at = now() - interval '119 minutes' where eid = e;
    perform tst.code(public.wallet_svc_close_event(ou1, e), 'BAD_REQUEST', 'close: inside grace');
    perform tst.eq((select status from wallet.events where eid = e), 'open', 'still open');
    perform tst.eq((select count(*) from wallet.purses where eid = e and status = 'closed'), 0::bigint, 'declines closed nothing');

    update wallet.events set ends_at = now() - interval '120 minutes' where eid = e;
    j := public.wallet_svc_close_event(ou1, e);
    perform tst.ok(j, 'close');
    perform tst.eq((j->>'purses_closed')::bigint, 4::bigint, 'purses_closed (including the empty one)');
    -- p1: 1000-333-167 = 500; p2: 500-101+101-99 = 401; p3: 300; p4: 0
    perform tst.eq((j->>'forfeited_total')::bigint, 1201::bigint, 'forfeited_total');
    perform tst.eq(j->'already_closed', 'false'::jsonb, 'first close');
    perform tst.eq((select forfeited from wallet.purses where wallet_id = w1 and eid = e), 500::bigint, 'p1 forfeited exact remainder');
    perform tst.eq((select forfeited from wallet.purses where wallet_id = w2 and eid = e), 401::bigint, 'p2 forfeited exact remainder');
    perform tst.eq((select forfeited from wallet.purses p where p.wallet_id = tst.wallet_of(p3) and eid = e), 300::bigint, 'p3 forfeited');
    perform tst.eq((select forfeited from wallet.purses p where p.wallet_id = tst.wallet_of(p4) and eid = e), 0::bigint, 'p4 nothing');
    perform tst.eq((select count(*) from wallet.purses where eid = e and (balance <> 0 or status <> 'closed')), 0::bigint, 'all purses 0 + closed');
    perform tst.eq((select status from wallet.events where eid = e), 'closed', 'event closed');
    perform tst.eq((select closed_at is not null from wallet.events where eid = e), true, 'closed_at');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'forfeit' and eid = e), 3::bigint, 'one forfeit txn per non-empty purse');
    perform tst.eq((select sum(le.amount) from wallet.ledger_entries le join wallet.ledger_txns t on t.id = le.txn_id
                     where t.eid = e and t.kind = 'forfeit' and le.account_type = 'forfeited_revenue' and le.account_id = 'ravers'),
                   1201::numeric, 'forfeited_revenue +1201');
    perform tst.eq(exists (select 1 from wallet.alerts where kind = 'event_closed' and subject = e::text), true, 'close alert');

    -- idempotent
    j2 := public.wallet_svc_close_event(ou1, e);
    perform tst.ok(j2, 'close again');
    perform tst.eq(j2->'purses_closed', j->'purses_closed', 'same purses_closed');
    perform tst.eq(j2->'forfeited_total', j->'forfeited_total', 'same forfeited_total');
    perform tst.eq(j2->'already_closed', 'true'::jsonb, 'already closed');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'forfeit' and eid = e), 3::bigint, 'no new forfeit txns');
    perform tst.eq((select count(*) from wallet.alerts where kind = 'event_closed' and subject = e::text), 1::bigint, 'one close alert');
    perform tst.ok(public.wallet_svc_close_event(adm, e, true), 'admin force on a closed event is a no-op');

    -- after close
    perform tst.code(public.wallet_svc_redeem(t1, staff, k1, 9, w1, e, 10, 'late', ts), 'EVENT_CLOSED', 'redeem after close');
    perform tst.eq((public.wallet_svc_settlement(adm, e)->>'forfeited_total')::bigint, 1201::bigint, 'settlement forfeited_total');
    perform tst.eq((public.wallet_svc_settlement(adm, e)->'totals'->>'net_collected')::bigint, 699::bigint, 'settlement unchanged by close');
    j := public.wallet_svc_get_wallet(p3);
    perform tst.eq((select (x->>'amount')::bigint from jsonb_array_elements(j->'history') x where x->>'type' = 'forfeit'), 300::bigint,
                   'forfeit in history');
    perform tst.eq((select x->>'status' from jsonb_array_elements(j->'purses') x where (x->>'eid')::int = e), 'closed', 'purse closed in get_wallet');
    perform tst.eq((select (x->>'forfeited')::bigint from jsonb_array_elements(j->'purses') x where (x->>'eid')::int = e), 300::bigint,
                   'forfeited in get_wallet');
    perform tst.code(public.wallet_svc_create_topup(p3, e, 100, 'dummy', 'dummy_order_t06_late'), 'EVENT_CLOSED', 'no top-up after close');
    perform tst.eq(exists (select 1 from jsonb_array_elements(public.wallet_svc_open_events()->'events') x where (x->>'eid')::int = e),
                   false, 'closed event not offered');
end;
$$;

-- Admin force-close before the end.
do $$
declare
    p   uuid := tst.mk_user('00000006-0000-4000-8000-000000000021', 'p6f@test');
    adm uuid := tst.mk_user('00000006-0000-4000-8000-000000000022', 'adm6f@test');
    e   int  := tst.mk_event('t06-force');
    j   jsonb;
begin
    insert into wallet.admins (user_id) values (adm);
    perform tst.topup(p, e, 250);
    j := public.wallet_svc_close_event(adm, e, true);
    perform tst.ok(j, 'admin force close');
    perform tst.eq((j->>'forfeited_total')::bigint, 250::bigint, 'force: forfeited');
    perform tst.eq((j->>'purses_closed')::bigint, 1::bigint, 'force: purses');
end;
$$;

-- Regression: an organizer staff row without organizer_id must never see or act for every organizer.
do $$
declare
    ou    uuid := tst.mk_user('00000006-0000-4000-8000-000000000031', 'ou6null@test');
    ok_u  uuid := tst.mk_user('00000006-0000-4000-8000-000000000032', 'ou6ok@test');
    payer uuid := tst.mk_user('00000006-0000-4000-8000-000000000033', 'p6null@test');
    e     int  := tst.mk_event('t06-nullorg');
    o1    uuid := tst.mk_org('Org 06 null One');
    o2    uuid := tst.mk_org('Org 06 null Two');
    caught boolean := false;
begin
    perform tst.mk_vendor(e, o1, 'V1 06n');
    perform tst.mk_vendor(e, o2, 'V2 06n');
    perform tst.mk_staff(ok_u, e, 'organizer', o1);
    perform tst.topup(payer, e, 200);

    -- the schema refuses such a row
    begin
        perform tst.mk_staff(ou, e, 'organizer', null);
    exception when check_violation then
        caught := true;
    end;
    perform tst.eq(caught, true, 'organizer row without organizer_id rejected');
    perform tst.eq((select count(*) from wallet.staff where user_id = ou), 0::bigint, 'no row inserted');

    -- and the functions refuse it even if one slipped in (constraint dropped inside a rolled-back block)
    begin
        alter table wallet.staff drop constraint staff_organizer_has_org;
        perform tst.mk_staff(ou, e, 'organizer', null);
        perform tst.code(public.wallet_svc_settlement(ou, e), 'FORBIDDEN', 'settlement: organizer row with null organizer_id');
        perform tst.code(public.wallet_svc_close_event(ou, e, false), 'FORBIDDEN', 'close: organizer row with null organizer_id');
        perform tst.code(public.wallet_svc_freeze_wallet(ou, tst.wallet_of(payer), 'x'), 'FORBIDDEN', 'freeze: organizer row with null organizer_id');
        perform tst.code(public.wallet_svc_unfreeze_wallet(ou, tst.wallet_of(payer), 'x'), 'FORBIDDEN', 'unfreeze: organizer row with null organizer_id');
        raise exception using errcode = 'RVRTS', message = 'rollback';
    exception when sqlstate 'RVRTS' then
        null;
    end;
    perform tst.eq((select count(*) from pg_constraint where conname = 'staff_organizer_has_org'), 1::bigint, 'constraint restored');
    perform tst.eq((select status from wallet.wallets where id = tst.wallet_of(payer)), 'active', 'wallet not frozen');

    -- a proper organizer row still sees exactly its own organizer
    perform tst.eq(jsonb_array_length(public.wallet_svc_settlement(ok_u, e)->'organizers'), 1, 'scoped organizer sees one row');
end;
$$;
