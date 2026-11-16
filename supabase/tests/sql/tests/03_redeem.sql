-- redeem (universal balance): approve, replay, CODE_USED, ORDER_ALREADY_PAID, eid 0 at any event's till,
-- and every decline path.
do $$
declare
    payer  uuid := tst.mk_user('00000003-0000-4000-8000-000000000001', 'payer3@test');
    payer2 uuid := tst.mk_user('00000003-0000-4000-8000-000000000002', 'payer3b@test');
    staff  uuid := tst.mk_user('00000003-0000-4000-8000-000000000003', 'staff3@test');
    staff2 uuid := tst.mk_user('00000003-0000-4000-8000-000000000004', 'staff3b@test');
    rando  uuid := tst.mk_user('00000003-0000-4000-8000-000000000005', 'rando3@test');
    orgu   uuid := tst.mk_user('00000003-0000-4000-8000-000000000006', 'org3@test');
    e      int  := tst.mk_event('t03');
    e2     int  := tst.mk_event('t03-other');
    org    uuid := tst.mk_org('Org 03');
    v1     uuid;
    v2     uuid;
    v3     uuid;
    t1     uuid;
    t2     uuid;
    t3     uuid;
    t_rate uuid;
    t_burst uuid;
    v_kid    bigint;
    v_kid2   bigint;
    v_kid_p2 bigint;
    wid    uuid;
    wid2   uuid;
    ts     bigint := extract(epoch from now())::bigint;
    j      jsonb;
    p1     uuid;
    i      int;
begin
    v1 := tst.mk_vendor(e, org, 'Bar 03');
    v2 := tst.mk_vendor(e, org, 'Stall 03');
    v3 := tst.mk_vendor(e2, org, 'Bar 03 other');
    perform tst.mk_staff(staff, e, 'staff', null, v1);
    perform tst.mk_staff(staff2, e, 'staff', null, v2);
    perform tst.mk_staff(orgu, e, 'organizer', org);
    perform tst.mk_staff(staff, e2, 'staff', null, v3);
    t1 := tst.mk_till(staff, e, v1, 't03-till-1');
    t2 := tst.mk_till(orgu, e, v2, 't03-till-2');
    t3 := tst.mk_till(staff, e2, v3, 't03-till-3');
    v_kid := tst.mk_key(payer, 't03-payer-key');
    v_kid_p2 := tst.mk_key(payer2, 't03-payer2-key');
    wid := tst.wallet_of(payer);
    wid2 := tst.wallet_of(payer2);
    perform tst.eq(tst.topup(payer, 1000), 1000::bigint, 'topup 1000');
    perform tst.eq(tst.topup(payer, 200), 1200::bigint, 'second topup adds to the one balance');

    -- approve
    j := public.wallet_svc_redeem(t1, staff, v_kid, 1, wid, e, 100, 'o1', ts);
    perform tst.approved(j, false, 'first redeem');
    perform tst.eq((j->>'balance')::bigint, 1100::bigint, 'balance after first redeem');
    perform tst.eq((j->>'amount')::bigint, 100::bigint, 'amount echoed');
    p1 := (j->>'payment_id')::uuid;
    perform tst.eq((select organizer_id from wallet.payments where id = p1), org, 'payment organizer');
    perform tst.eq((select vendor_id from wallet.payments where id = p1), v1, 'payment vendor');
    perform tst.eq((select staff_user from wallet.payments where id = p1), staff, 'payment staff_user');
    perform tst.eq((select signed_ts from wallet.payments where id = p1), ts, 'payment signed_ts');
    perform tst.eq((select balance_after from wallet.payments where id = p1), 1100::bigint, 'payment balance_after');
    perform tst.eq((select eid from wallet.payments where id = p1), e, 'payment eid is the till''s event');
    perform tst.eq((select le.account_id from wallet.ledger_entries le join wallet.ledger_txns t on t.id = le.txn_id
                     where t.ref_id = p1 and le.account_type = 'purse'), wid::text, 'payment debits the universal purse');
    perform tst.eq((select eid from wallet.ledger_txns where kind = 'payment' and ref_id = p1), e, 'payment txn eid');
    perform tst.eq((select sum(ls.amount) from wallet.lot_spends ls where ls.kind = 'payment' and ls.ref_id = p1), -100::numeric,
                   'lot_spends record the debit');
    perform tst.eq((select string_agg(le.account_type || ':' || le.amount, ',' order by le.amount)
                      from wallet.ledger_entries le join wallet.ledger_txns t on t.id = le.txn_id
                     where t.kind = 'payment' and t.ref_id = p1), 'purse:-100,organizer_payable:100', 'payment ledger');
    perform tst.eq((select le.account_id from wallet.ledger_entries le join wallet.ledger_txns t on t.id = le.txn_id
                     where t.ref_id = p1 and le.account_type = 'organizer_payable'), org::text, 'organizer_payable account');

    -- a second payment lowers the balance
    perform tst.approved(public.wallet_svc_redeem(t1, staff, v_kid, 2, wid, e, 50, 'o2', ts), false, 'second redeem');
    perform tst.eq(tst.balance(payer), 1050::bigint, 'balance 1050');

    -- same (v_kid,ctr) same till + order: replay with the ORIGINAL balance, no debit
    j := public.wallet_svc_redeem(t1, staff, v_kid, 1, wid, e, 100, 'o1', ts);
    perform tst.approved(j, true, 'replay');
    perform tst.eq((j->>'balance')::bigint, 1100::bigint, 'replay returns original balance_after');
    perform tst.eq((j->>'payment_id')::uuid, p1, 'replay returns original payment');
    perform tst.eq(tst.balance(payer), 1050::bigint, 'replay did not debit');

    -- same (v_kid,ctr) at another till, or same till with another order: CODE_USED
    perform tst.code(public.wallet_svc_redeem(t2, staff2, v_kid, 1, wid, e, 100, 'o1', ts), 'CODE_USED', 'other till');
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 1, wid, e, 100, 'o9', ts), 'CODE_USED', 'same till, other order');
    perform tst.eq(j->>'status', 'APPROVED', 'shape');
    j := public.wallet_svc_redeem(t2, staff2, v_kid, 1, wid, e, 100, 'o1', ts);
    perform tst.eq(j->>'status', 'DECLINED', 'decline status field');

    -- new code, same till + order: ORDER_ALREADY_PAID
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 3, wid, e, 100, 'o1', ts), 'ORDER_ALREADY_PAID', 'order already paid');
    -- the same order id at a different till is a different order
    perform tst.approved(public.wallet_svc_redeem(t2, staff2, v_kid, 4, wid, e, 100, 'o1', ts), false, 'same order id, other till');
    perform tst.eq(tst.balance(payer), 950::bigint, 'balance 950');

    -- INSUFFICIENT_BALANCE (the till's code for consume_lots' INSUFFICIENT_FUNDS) debits nothing
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 5, wid, e, 951, 'o5', ts), 'INSUFFICIENT_BALANCE', 'insufficient');
    perform tst.eq(tst.balance(payer), 950::bigint, 'insufficient: balance unchanged');
    perform tst.eq((select sum(ls.amount) from wallet.lot_spends ls join wallet.lots l on l.id = ls.lot_id where l.wallet_id = wid),
                   -250::numeric, 'insufficient: no lot_spends written');
    perform tst.eq(exists (select 1 from wallet.payments where kid = v_kid and ctr = 5), false, 'insufficient: no payment row');
    -- exact balance is fine, and the code that was declined can be used afterwards
    perform tst.approved(public.wallet_svc_redeem(t1, staff, v_kid, 5, wid, e, 950, 'o5', ts), false, 'spend exact balance');
    perform tst.eq(tst.balance(payer), 0::bigint, 'balance 0');
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 6, wid, e, 1, 'o6', ts), 'INSUFFICIENT_BALANCE', 'empty purse');
    -- a wallet that never loaded
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid_p2, 1, wid2, e, 10, 'o7', ts), 'INSUFFICIENT_BALANCE', 'no lots');
    perform tst.eq(tst.topup(payer, 500), 500::bigint, 'topup again 500');

    -- WRONG_EVENT: a non-zero QR eid other than the till's event (old clients)
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 10, wid, e2, 10, 'o10', ts), 'WRONG_EVENT', 'wrong event');
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 10, wid, -7, 10, 'o10', ts), 'WRONG_EVENT', 'unknown eid');
    perform tst.eq(tst.balance(payer), 500::bigint, 'wrong event: nothing debited');
    -- eid 0 (universal QR) is paid at any event's till; the till decides the event
    perform tst.approved(public.wallet_svc_redeem(t1, staff, v_kid, 31, wid, 0, 10, 'u1', ts), false, 'eid 0 at an e till');
    j := public.wallet_svc_redeem(t3, staff, v_kid, 30, wid, 0, 20, 'u2', ts);
    perform tst.approved(j, false, 'eid 0 at an e2 till');
    perform tst.eq((j->>'balance')::bigint, 470::bigint, 'one balance across events');
    perform tst.eq((select eid from wallet.payments where id = (j->>'payment_id')::uuid), e2, 'eid 0 payment recorded on the till''s event');
    perform tst.eq((select eid from wallet.ledger_txns where kind = 'payment' and ref_id = (j->>'payment_id')::uuid), e2,
                   'eid 0 ledger txn on the till''s event');

    -- TILL_NOT_AUTHORISED
    perform tst.code(public.wallet_svc_redeem(t1, rando, v_kid, 11, wid, e, 10, 'o11', ts), 'TILL_NOT_AUTHORISED', 'non-staff user');
    perform tst.code(public.wallet_svc_redeem(t1, staff2, v_kid, 11, wid, e, 10, 'o11', ts), 'TILL_NOT_AUTHORISED', 'staff of another vendor');
    perform tst.code(public.wallet_svc_redeem(gen_random_uuid(), staff, v_kid, 11, wid, e, 10, 'o11', ts), 'TILL_NOT_AUTHORISED', 'unknown till');
    perform tst.code(public.wallet_svc_redeem(t3, orgu, v_kid, 11, wid, e2, 10, 'o11', ts), 'TILL_NOT_AUTHORISED', 'organizer of other event');
    update wallet.tills set status = 'disabled' where id = t2;
    perform tst.code(public.wallet_svc_redeem(t2, staff2, v_kid, 11, wid, e, 10, 'o11', ts), 'TILL_NOT_AUTHORISED', 'disabled till');
    update wallet.tills set status = 'active' where id = t2;
    update wallet.vendors set status = 'disabled' where id = v2;
    perform tst.code(public.wallet_svc_redeem(t2, staff2, v_kid, 11, wid, e, 10, 'o11', ts), 'TILL_NOT_AUTHORISED', 'disabled vendor');
    update wallet.vendors set status = 'active' where id = v2;
    -- an organizer can work any till of the event
    perform tst.approved(public.wallet_svc_redeem(t1, orgu, v_kid, 11, wid, e, 10, 'o11', ts), false, 'organizer at vendor till');

    -- keys: unknown v_kid, revoked key, key of another wallet
    perform tst.code(public.wallet_svc_redeem(t1, staff, 999999999, 1, wid, e, 10, 'o12', ts), 'WALLET_FROZEN', 'unknown v_kid');
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid_p2, 12, wid, e, 10, 'o12', ts), 'WALLET_FROZEN', 'key of another wallet');
    v_kid2 := tst.mk_key(payer, 't03-payer-key-2');
    update wallet.device_keys set status = 'revoked' where kid = v_kid2;
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid2, 1, wid, e, 10, 'o12', ts), 'WALLET_FROZEN', 'revoked key');
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 12, gen_random_uuid(), e, 10, 'o12', ts), 'WALLET_FROZEN', 'unknown wid');

    -- amount > max_payment
    perform tst.eq(tst.topup(payer, 6000), 6460::bigint, 'top up beyond max_payment');
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 13, wid, e, 5001, 'o13', ts), 'AMOUNT_MISMATCH', 'amount > max_payment');
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 13, wid, e, 0, 'o13', ts), 'AMOUNT_MISMATCH', 'amount 0');
    perform tst.approved(public.wallet_svc_redeem(t1, staff, v_kid, 13, wid, e, 5000, 'o13', ts), false, 'amount = max_payment');
    perform tst.eq(tst.balance(payer), 1460::bigint, 'balance 1460');

    -- EVENT_CLOSED: past ends_at + grace, or status closed
    update wallet.events set ends_at = now() - interval '119 minutes', starts_at = now() - interval '8 hours' where eid = e;
    perform tst.approved(public.wallet_svc_redeem(t1, staff, v_kid, 14, wid, e, 10, 'o14', ts), false, 'still open inside the grace window');
    update wallet.events set ends_at = now() - interval '120 minutes' where eid = e;
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 15, wid, e, 10, 'o15', ts), 'EVENT_CLOSED', 'past ends_at + grace');
    update wallet.events set ends_at = now() + interval '6 hours', starts_at = now() - interval '1 hour' where eid = e;
    update wallet.events set status = 'closed' where eid = e2;
    perform tst.code(public.wallet_svc_redeem(t3, staff, v_kid, 15, wid, e2, 10, 'o15', ts), 'EVENT_CLOSED', 'event status closed');
    update wallet.events set status = 'open' where eid = e2;

    -- BAD_REQUEST shapes
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 16, wid, e, 10, 'bad order!', ts), 'BAD_REQUEST', 'order id charset');
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 16, wid, e, 10, repeat('x', 65), ts), 'BAD_REQUEST', 'order id length');
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 16, wid, e, 10, null, ts), 'BAD_REQUEST', 'null order id');
    perform tst.approved(public.wallet_svc_redeem(t1, staff, v_kid, 16, wid, e, 10, repeat('x', 64), ts), false, '64-char order id');

    -- declines are logged
    perform tst.eq((select count(*) from wallet_private.decline_log where till_id = t1 and code = 'INSUFFICIENT_BALANCE') >= 2, true,
                   'declines logged');

    -- RATE_LIMITED (counts every attempt, including declines)
    t_rate := tst.mk_till(staff, e, v1, 't03-till-rate');
    perform tst.cfg('redeem_rate_per_min', '3');
    perform tst.approved(public.wallet_svc_redeem(t_rate, staff, v_kid, 20, wid, e, 10, 'r1', ts), false, 'rate 1');
    perform tst.code(public.wallet_svc_redeem(t_rate, staff, v_kid, 21, wid, e2, 10, 'r2', ts), 'WRONG_EVENT', 'rate 2');
    perform tst.approved(public.wallet_svc_redeem(t_rate, staff, v_kid, 22, wid, e, 10, 'r3', ts), false, 'rate 3');
    perform tst.code(public.wallet_svc_redeem(t_rate, staff, v_kid, 23, wid, e, 10, 'r4', ts), 'RATE_LIMITED', 'rate 4 limited');
    perform tst.code(public.wallet_svc_redeem(t_rate, staff, v_kid, 20, wid, e, 10, 'r1', ts), 'RATE_LIMITED', 'even a replay is limited');
    perform tst.eq(exists (select 1 from wallet.payments where kid = v_kid and ctr = 23), false, 'rate limited: no payment');
    -- another till is not affected
    perform tst.approved(public.wallet_svc_redeem(tst.mk_till(staff, e, v1, 't03-till-rate-2'), staff, v_kid, 24, wid, e, 10, 'r5', ts), false, 'fresh till unaffected');
    perform tst.cfg('redeem_rate_per_min', '60');

    -- burst alert: > 10 declines in a minute at one till, one alert per minute
    t_burst := tst.mk_till(staff, e, v1, 't03-till-burst');
    for i in 1..11 loop
        perform tst.code(public.wallet_svc_redeem(t_burst, staff, v_kid, 100 + i, wid, e2, 10, 'b' || i, ts), 'WRONG_EVENT', 'burst ' || i);
    end loop;
    perform tst.eq((select count(*) from wallet.alerts where kind = 'till_decline_burst' and subject = t_burst::text), 1::bigint,
                   'one burst alert after 11 declines');
    perform tst.code(public.wallet_svc_redeem(t_burst, staff, v_kid, 200, wid, e2, 10, 'b12', ts), 'WRONG_EVENT', 'burst 12');
    perform tst.eq((select count(*) from wallet.alerts where kind = 'till_decline_burst' and subject = t_burst::text), 1::bigint,
                   'burst alert deduplicated per minute');
    perform tst.eq((select count(*) from wallet.alerts where kind = 'till_decline_burst' and subject = t2::text), 0::bigint,
                   'no burst alert for a till with few declines');

    -- history in get_wallet carries vendor names
    j := public.wallet_svc_get_wallet(payer);
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') x
                     where x->>'type' = 'payment' and x->>'vendor_name' = 'Bar 03') > 0, true, 'payment history vendor_name');
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') x
                     where x->>'type' = 'payment' and (x->>'label' is distinct from x->>'vendor_name' or x->'eid' is null)), 0::bigint,
                   'payment rows carry eid and label = vendor name');
    perform tst.eq(jsonb_array_length(j->'history') <= 50, true, 'history capped at 50');

    -- till_payments: wallet_id only for supervisor/organizer
    j := public.wallet_svc_till_payments(t1, staff, 5);
    perform tst.ok(j, 'till_payments');
    perform tst.eq(jsonb_array_length(j->'payments'), 5, 'till_payments limit');
    perform tst.eq(j->'payments'->0 ? 'wallet_id', false, 'staff sees no wallet_id');
    perform tst.eq(j->'payments'->0 ? 'order_id', true, 'order_id present');
    j := public.wallet_svc_till_payments(t1, orgu, 500);
    perform tst.eq((j->'payments'->0->>'wallet_id')::uuid, wid, 'organizer sees wallet_id');
    perform tst.eq(jsonb_array_length(j->'payments'), (select count(*)::int from wallet.payments where till_id = t1), 'all rows under limit 100');
    perform tst.code(public.wallet_svc_till_payments(t1, rando, 5), 'TILL_NOT_AUTHORISED', 'till_payments non-staff');

    -- payments always reconcile with lots
    perform tst.check_ledger();
end;
$$;
