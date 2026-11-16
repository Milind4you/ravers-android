-- reverse_payment: PIN, lockout, ALREADY_REVERSED, wrong event, after close; refunds go back to the
-- exact lots the payment drew from (restore_lots).
do $$
declare
    payer uuid := tst.mk_user('00000005-0000-4000-8000-000000000001', 'payer5@test');
    staff uuid := tst.mk_user('00000005-0000-4000-8000-000000000002', 'staff5@test');
    sup   uuid := tst.mk_user('00000005-0000-4000-8000-000000000003', 'sup5@test');
    adm   uuid := tst.mk_user('00000005-0000-4000-8000-000000000004', 'admin5@test');
    sup2  uuid := tst.mk_user('00000005-0000-4000-8000-000000000005', 'sup5b@test');
    staff_b uuid := tst.mk_user('00000005-0000-4000-8000-000000000006', 'staff5b@test');
    e     int  := tst.mk_event('t05');
    e2    int  := tst.mk_event('t05-other');
    org   uuid := tst.mk_org('Org 05');
    v     uuid;
    v2    uuid;
    t     uuid;
    t_lock uuid;
    t_e2  uuid;
    v_kid bigint;
    wid   uuid;
    ts    bigint := extract(epoch from now())::bigint;
    j     jsonb;
    p1    uuid;
    p2    uuid;
    p3    uuid;
    p_e2  uuid;
    i     int;
begin
    v := tst.mk_vendor(e, org, 'Bar 05');
    v2 := tst.mk_vendor(e2, org, 'Bar 05 other');
    perform tst.mk_staff(staff, e, 'staff', null, v);
    perform tst.mk_staff(sup, e, 'supervisor', org, null, '4321');
    perform tst.mk_staff(sup2, e2, 'supervisor', org, null, '8765');
    perform tst.mk_staff(staff, e2, 'staff', null, v2);
    perform tst.mk_staff(staff_b, e, 'staff', null, v);
    insert into wallet.admins (user_id) values (adm);
    t := tst.mk_till(staff, e, v, 't05-till');
    t_lock := tst.mk_till(staff_b, e, v, 't05-till-lock');
    t_e2 := tst.mk_till(staff, e2, v2, 't05-till-e2');
    v_kid := tst.mk_key(payer, 't05-key');
    wid := tst.wallet_of(payer);
    perform tst.topup(payer, 1000);
    perform tst.topup(payer, 500);

    j := public.wallet_svc_redeem(t, staff, v_kid, 1, wid, e, 200, 'r1', ts);
    perform tst.approved(j, false, 'pay 200');
    p1 := (j->>'payment_id')::uuid;
    p2 := (public.wallet_svc_redeem(t, staff, v_kid, 2, wid, e, 50, 'r2', ts)->>'payment_id')::uuid;
    p3 := (public.wallet_svc_redeem(t, staff, v_kid, 3, wid, e, 25, 'r3', ts)->>'payment_id')::uuid;
    p_e2 := (public.wallet_svc_redeem(t_e2, staff, v_kid, 4, wid, e2, 40, 'r4', ts)->>'payment_id')::uuid;
    perform tst.eq(tst.balance(payer), 1185::bigint, 'balance 1185');

    -- bad PIN
    perform tst.code(public.wallet_svc_reverse_payment(t, staff, p1, '0000', 'oops'), 'PIN_INVALID', 'bad PIN');
    perform tst.code(public.wallet_svc_reverse_payment(t, staff, p1, null, 'oops'), 'PIN_INVALID', 'null PIN');
    perform tst.code(public.wallet_svc_reverse_payment(t, staff, p1, '8765', 'oops'), 'PIN_INVALID', 'PIN of another event''s supervisor');
    perform tst.eq((select status from wallet.payments where id = p1), 'posted', 'still posted');
    perform tst.eq(tst.balance(payer), 1185::bigint, 'bad PIN: balance unchanged');
    -- non-staff cannot even try
    perform tst.code(public.wallet_svc_reverse_payment(t, payer, p1, '4321', 'x'), 'TILL_NOT_AUTHORISED', 'non-staff');

    -- good PIN (staff at the till, supervisor's PIN)
    j := public.wallet_svc_reverse_payment(t, staff, p1, '4321', 'wrong drink');
    perform tst.ok(j, 'reversal');
    perform tst.eq(j->>'status', 'reversed', 'reversal status');
    perform tst.eq((j->>'payment_id')::uuid, p1, 'reversal payment_id');
    perform tst.eq((j->>'balance')::bigint, 1385::bigint, 'balance restored');
    perform tst.eq(tst.balance(payer), 1385::bigint, 'balance 1385');
    -- the refund restores exactly the lot_spends of the payment, recorded as reversal rows
    perform tst.eq((select string_agg(ls.lot_id::text || ':' || (-ls.amount)::text, ',' order by ls.lot_id)
                      from wallet.lot_spends ls where ls.kind = 'payment' and ls.ref_id = p1),
                   (select string_agg(ls.lot_id::text || ':' || ls.amount::text, ',' order by ls.lot_id)
                      from wallet.lot_spends ls join wallet.reversals r on r.id = ls.ref_id
                     where ls.kind = 'reversal' and r.payment_id = p1), 'reversal rows mirror the payment''s lot_spends');
    perform tst.eq((select status from wallet.payments where id = p1), 'reversed', 'payment reversed');
    perform tst.eq((select supervisor_user from wallet.reversals where payment_id = p1), sup, 'supervisor recorded');
    perform tst.eq((select reason from wallet.reversals where payment_id = p1), 'wrong drink', 'reason recorded');
    perform tst.eq((select string_agg(le.account_type || ':' || le.amount, ',' order by le.amount)
                      from wallet.ledger_entries le join wallet.ledger_txns x on x.id = le.txn_id
                      join wallet.reversals r on r.id = x.ref_id
                     where x.kind = 'reversal' and r.payment_id = p1), 'organizer_payable:-200,purse:200', 'reversal ledger');
    perform tst.eq((select le.account_id from wallet.ledger_entries le join wallet.ledger_txns x on x.id = le.txn_id
                      join wallet.reversals r on r.id = x.ref_id
                     where x.kind = 'reversal' and r.payment_id = p1 and le.account_type = 'purse'), wid::text,
                   'reversal credits the universal purse');
    perform tst.eq(exists (select 1 from wallet.alerts where kind = 'payment_reversed' and subject = p1::text), true, 'reversal alert');
    j := public.wallet_svc_get_wallet(payer);
    perform tst.eq(exists (select 1 from jsonb_array_elements(j->'history') x where x->>'type' = 'reversal' and (x->>'amount')::bigint = 200),
                   true, 'reversal in history');

    -- twice
    perform tst.code(public.wallet_svc_reverse_payment(t, staff, p1, '4321', 'again'), 'ALREADY_REVERSED', 'already reversed');
    perform tst.eq(tst.balance(payer), 1385::bigint, 'no double refund');
    perform tst.code(public.wallet_svc_reverse_payment(t, staff, gen_random_uuid(), '4321', 'x'), 'NOT_FOUND', 'unknown payment');
    -- a payment of another event, from this event's till
    perform tst.code(public.wallet_svc_reverse_payment(t, staff, p_e2, '4321', 'x'), 'REVERSAL_NOT_ALLOWED', 'other event payment');
    -- regression: re-scanning the reversed QR (same till + order) must not read as "Already paid"
    perform tst.code(public.wallet_svc_redeem(t, staff, v_kid, 1, wid, e, 200, 'r1', ts), 'ALREADY_REVERSED', 'replay of a reversed payment');
    perform tst.eq(tst.balance(payer), 1385::bigint, 'replay of reversed payment: balance unchanged');
    perform tst.eq((select count(*) from wallet.payments where kid = v_kid and ctr = 1), 1::bigint, 'no new payment row');
    perform tst.eq((select code from wallet_private.decline_log where till_id = t order by id desc limit 1), 'ALREADY_REVERSED', 'decline logged');
    -- the same code at another till is still CODE_USED
    perform tst.code(public.wallet_svc_redeem(t_lock, staff_b, v_kid, 1, wid, e, 200, 'r1', ts), 'CODE_USED', 'reversed code at another till');
    -- the reversed order cannot be paid again with a new code (unique till+order)
    perform tst.code(public.wallet_svc_redeem(t, staff, v_kid, 5, wid, e, 200, 'r1', ts), 'ORDER_ALREADY_PAID', 'reversed order id');

    -- lockout after 5 failures on one till (staff_b; this also locks staff_b for the event)
    for i in 1..4 loop
        perform tst.code(public.wallet_svc_reverse_payment(t_lock, staff_b, p2, '1111', 'x'), 'PIN_INVALID', 'lock attempt ' || i);
    end loop;
    perform tst.code(public.wallet_svc_reverse_payment(t_lock, staff_b, p2, '1111', 'x'), 'PIN_LOCKED', '5th failure locks');
    perform tst.code(public.wallet_svc_reverse_payment(t_lock, staff_b, p2, '4321', 'x'), 'PIN_LOCKED', 'good PIN while locked');
    -- the till lock holds for any user of that till
    perform tst.code(public.wallet_svc_reverse_payment(t_lock, sup, p2, '4321', 'x'), 'PIN_LOCKED', 'locked till, other user');
    perform tst.eq((select status from wallet.payments where id = p2), 'posted', 'locked: not reversed');
    perform tst.eq(exists (select 1 from wallet.alerts where kind = 'pin_locked' and subject = t_lock::text), true, 'pin_locked alert');
    perform tst.eq((select locked_until > now() + interval '14 minutes' and locked_until <= now() + interval '15 minutes'
                      from wallet_private.pin_attempts where till_id = t_lock), true, 'locked for 15 minutes');
    -- staff_b is locked on every till of the event; another user on another till is not
    perform tst.code(public.wallet_svc_reverse_payment(t, staff_b, p2, '4321', 'x'), 'PIN_LOCKED', 'locked user, other till');
    perform tst.ok(public.wallet_svc_reverse_payment(t, staff, p2, '4321', 'x'), 'other till + other user not locked');
    -- lock expires
    update wallet_private.pin_attempts set locked_until = now() - interval '1 second' where till_id = t_lock;
    update wallet_private.pin_user_attempts set locked_until = now() - interval '1 second' where eid = e and user_id = staff_b;
    perform tst.code(public.wallet_svc_reverse_payment(t_lock, staff_b, p3, '1111', 'x'), 'PIN_INVALID', 'after expiry the count restarts');
    perform tst.eq((select failures from wallet_private.pin_attempts where till_id = t_lock), 1, 'failures restarted at 1');
    perform tst.eq((select failures from wallet_private.pin_user_attempts where eid = e and user_id = staff_b), 1, 'user failures restarted at 1');
    perform tst.ok(public.wallet_svc_reverse_payment(t_lock, staff_b, p3, '4321', 'x'), 'good PIN after expiry');
    perform tst.eq((select failures from wallet_private.pin_attempts where till_id = t_lock), 0, 'success resets failures');
    perform tst.eq((select failures from wallet_private.pin_user_attempts where eid = e and user_id = staff_b), 0, 'success resets user failures');
    perform tst.eq(tst.balance(payer), 1460::bigint, 'all e payments reversed: 1500 - 40');
end;
$$;

-- Reversal after the event closed is not allowed.
do $$
declare
    payer uuid := tst.mk_user('00000005-0000-4000-8000-000000000011', 'payer5c@test');
    staff uuid := tst.mk_user('00000005-0000-4000-8000-000000000012', 'staff5c@test');
    orgu  uuid := tst.mk_user('00000005-0000-4000-8000-000000000013', 'org5c@test');
    e     int  := tst.mk_event('t05-close');
    org   uuid := tst.mk_org('Org 05c');
    v     uuid;
    t     uuid;
    v_kid bigint;
    wid   uuid;
    p1    uuid;
    p2    uuid;
    ts    bigint := extract(epoch from now())::bigint;
begin
    v := tst.mk_vendor(e, org, 'Bar 05c');
    perform tst.mk_staff(staff, e, 'staff', null, v);
    perform tst.mk_staff(orgu, e, 'organizer', org, null, '2468');
    t := tst.mk_till(staff, e, v, 't05c-till');
    v_kid := tst.mk_key(payer, 't05c-key');
    wid := tst.wallet_of(payer);
    perform tst.topup(payer, 300);
    p1 := (public.wallet_svc_redeem(t, staff, v_kid, 1, wid, e, 100, 'c1', ts)->>'payment_id')::uuid;
    p2 := (public.wallet_svc_redeem(t, staff, v_kid, 2, wid, e, 100, 'c2', ts)->>'payment_id')::uuid;
    -- organizer's PIN works too
    perform tst.ok(public.wallet_svc_reverse_payment(t, staff, p2, '2468', 'x'), 'organizer PIN');
    -- past ends_at + grace (not yet closed): no more reversals
    update wallet.events set starts_at = now() - interval '10 hours', ends_at = now() - interval '3 hours' where eid = e;
    perform tst.code(public.wallet_svc_reverse_payment(t, staff, p1, '2468', 'late'), 'REVERSAL_NOT_ALLOWED', 'past grace');
    -- closed
    perform tst.ok(public.wallet_svc_close_event(orgu, e), 'close');
    perform tst.code(public.wallet_svc_reverse_payment(t, staff, p1, '2468', 'late'), 'REVERSAL_NOT_ALLOWED', 'after close');
    perform tst.eq((select status from wallet.payments where id = p1), 'posted', 'payment still posted');
    perform tst.eq(tst.balance(payer), 200::bigint, 'closing the event does not touch the balance');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'forfeit' and eid = e), 0::bigint, 'nothing forfeited at close');
end;
$$;

-- Regression: a reversal must stay inside the payee organizer. Two organizers share one event.
do $$
declare
    payer   uuid := tst.mk_user('00000005-0000-4000-8000-000000000021', 'payer5x@test');
    cash_a  uuid := tst.mk_user('00000005-0000-4000-8000-000000000022', 'cash5xa@test');
    cash_b  uuid := tst.mk_user('00000005-0000-4000-8000-000000000023', 'cash5xb@test');
    sup_a   uuid := tst.mk_user('00000005-0000-4000-8000-000000000024', 'sup5xa@test');
    org_b_u uuid := tst.mk_user('00000005-0000-4000-8000-000000000025', 'org5xb@test');
    sup_vb  uuid := tst.mk_user('00000005-0000-4000-8000-000000000026', 'sup5xvb@test');
    sup_any uuid := tst.mk_user('00000005-0000-4000-8000-000000000027', 'sup5xany@test');
    adm     uuid := tst.mk_user('00000005-0000-4000-8000-000000000028', 'adm5x@test');
    e       int  := tst.mk_event('t05-xorg');
    o_a     uuid := tst.mk_org('Org 05 A');
    o_b     uuid := tst.mk_org('Org 05 B');
    v_a     uuid;
    v_b     uuid;
    t_a     uuid;
    t_b     uuid;
    v_kid   bigint;
    wid     uuid;
    ts      bigint := extract(epoch from now())::bigint;
    pa      uuid;
    pb1     uuid;
    pb2     uuid;
    pb3     uuid;
    pb4     uuid;
    n       numeric;
begin
    v_a := tst.mk_vendor(e, o_a, 'A Bar 05');
    v_b := tst.mk_vendor(e, o_b, 'B Bar 05');
    perform tst.mk_staff(cash_a, e, 'staff', null, v_a);
    perform tst.mk_staff(cash_b, e, 'staff', null, v_b);
    perform tst.mk_staff(sup_a, e, 'supervisor', o_a, null, '1111');
    perform tst.mk_staff(org_b_u, e, 'organizer', o_b, null, '2222');
    perform tst.mk_staff(sup_vb, e, 'supervisor', null, v_b, '3333');   -- scoped through its vendor
    perform tst.mk_staff(sup_any, e, 'supervisor', null, null, '4444'); -- no organizer scope at all
    perform tst.mk_staff(adm, e, 'supervisor', o_a, null, '5555');
    insert into wallet.admins (user_id) values (adm);
    t_a := tst.mk_till(cash_a, e, v_a, 't05x-a');
    t_b := tst.mk_till(cash_b, e, v_b, 't05x-b');
    v_kid := tst.mk_key(payer, 't05x-key');
    wid := tst.wallet_of(payer);
    perform tst.topup(payer, 1000);
    pa  := (public.wallet_svc_redeem(t_a, cash_a, v_kid, 1, wid, e, 100, 'xa1', ts)->>'payment_id')::uuid;
    pb1 := (public.wallet_svc_redeem(t_b, cash_b, v_kid, 2, wid, e, 100, 'xb1', ts)->>'payment_id')::uuid;
    pb2 := (public.wallet_svc_redeem(t_b, cash_b, v_kid, 3, wid, e, 100, 'xb2', ts)->>'payment_id')::uuid;
    pb3 := (public.wallet_svc_redeem(t_b, cash_b, v_kid, 4, wid, e, 100, 'xb3', ts)->>'payment_id')::uuid;
    pb4 := (public.wallet_svc_redeem(t_b, cash_b, v_kid, 5, wid, e, 100, 'xb4', ts)->>'payment_id')::uuid;
    perform tst.eq(tst.balance(payer), 500::bigint, 'paid 500');

    -- A's till + A's PIN cannot touch B's payment
    perform tst.code(public.wallet_svc_reverse_payment(t_a, sup_a, pb1, '1111', 'x'), 'REVERSAL_NOT_ALLOWED', 'A till reverses B payment');
    perform tst.code(public.wallet_svc_reverse_payment(t_a, cash_a, pb1, '1111', 'x'), 'REVERSAL_NOT_ALLOWED', 'A cashier reverses B payment');
    -- A's supervisor PIN is not valid at B's till; neither is an unscoped supervisor's
    perform tst.code(public.wallet_svc_reverse_payment(t_b, cash_b, pb1, '1111', 'x'), 'PIN_INVALID', 'A PIN at B till');
    perform tst.code(public.wallet_svc_reverse_payment(t_b, cash_b, pb1, '4444', 'x'), 'PIN_INVALID', 'unscoped supervisor PIN');
    perform tst.eq((select count(*) from wallet.payments where eid = e and status = 'reversed'), 0::bigint, 'nothing reversed yet');
    perform tst.eq(tst.balance(payer), 500::bigint, 'balance unchanged');

    -- B's own approvers work at B's till: vendor-scoped supervisor, B's organizer, and an admin
    perform tst.ok(public.wallet_svc_reverse_payment(t_b, cash_b, pb1, '3333', 'x'), 'B vendor supervisor');
    perform tst.ok(public.wallet_svc_reverse_payment(t_b, cash_b, pb2, '2222', 'x'), 'B organizer');
    perform tst.ok(public.wallet_svc_reverse_payment(t_b, cash_b, pb3, '5555', 'x'), 'admin approver');
    perform tst.eq((select supervisor_user from wallet.reversals where payment_id = pb3), adm, 'admin recorded');
    -- A's own payment at A's till
    perform tst.ok(public.wallet_svc_reverse_payment(t_a, cash_a, pa, '1111', 'x'), 'A reverses own payment');
    perform tst.eq(tst.balance(payer), 900::bigint, '4 reversals');
    perform tst.eq((select status from wallet.payments where id = pb4), 'posted', 'pb4 untouched');

    -- organizer_payable(B) only moved by B's reversals: 400 - 300 = 100
    select sum(le.amount) into n from wallet.ledger_entries le join wallet.ledger_txns x on x.id = le.txn_id
     where le.account_type = 'organizer_payable' and le.account_id = o_b::text and x.eid = e;
    perform tst.eq(n, 100::numeric, 'B payable 100');
    select sum(le.amount) into n from wallet.ledger_entries le join wallet.ledger_txns x on x.id = le.txn_id
     where le.account_type = 'organizer_payable' and le.account_id = o_a::text and x.eid = e;
    perform tst.eq(n, 0::numeric, 'A payable 0');
end;
$$;

-- Regression: a cashier cannot brute-force a supervisor PIN by registering fresh tills.
do $$
declare
    payer  uuid := tst.mk_user('00000005-0000-4000-8000-000000000031', 'payer5b@test');
    cash   uuid := tst.mk_user('00000005-0000-4000-8000-000000000032', 'cash5b@test');
    cash2  uuid := tst.mk_user('00000005-0000-4000-8000-000000000033', 'cash5b2@test');
    sup    uuid := tst.mk_user('00000005-0000-4000-8000-000000000034', 'sup5brute@test');
    e      int  := tst.mk_event('t05-brute');
    org    uuid := tst.mk_org('Org 05 brute');
    v      uuid;
    t0     uuid;
    tn     uuid;
    v_kid  bigint;
    pid    uuid;
    i      int;
    j      jsonb;
    ts     bigint := extract(epoch from now())::bigint;
begin
    v := tst.mk_vendor(e, org, 'Bar 05 brute');
    perform tst.mk_staff(cash, e, 'staff', null, v);
    perform tst.mk_staff(cash2, e, 'staff', null, v);
    perform tst.mk_staff(sup, e, 'supervisor', org, null, '0042');
    t0 := tst.mk_till(cash, e, v, 't05b-0');
    v_kid := tst.mk_key(payer, 't05b-key');
    perform tst.topup(payer, 1000);
    pid := (public.wallet_svc_redeem(t0, cash, v_kid, 1, tst.wallet_of(payer), e, 500, 'b1', ts)->>'payment_id')::uuid;

    -- one wrong guess per freshly registered till
    for i in 1..4 loop
        tn := tst.mk_till(cash, e, v, 't05b-' || i);
        perform tst.code(public.wallet_svc_reverse_payment(tn, cash, pid, lpad(i::text, 4, '0'), 'x'), 'PIN_INVALID', 'guess ' || i);
    end loop;
    -- 5th wrong guess (any till) locks the user for the event
    perform tst.code(public.wallet_svc_reverse_payment(t0, cash, pid, '0005', 'x'), 'PIN_LOCKED', '5th guess across tills locks');
    perform tst.code(public.wallet_svc_reverse_payment(t0, cash, pid, '0042', 'x'), 'PIN_LOCKED', 'right PIN while locked');
    perform tst.code(public.wallet_svc_reverse_payment(tn, cash, pid, '0042', 'x'), 'PIN_LOCKED', 'right PIN on another till while locked');
    perform tst.eq((select status from wallet.payments where id = pid), 'posted', 'not reversed');
    perform tst.eq(tst.balance(payer), 500::bigint, 'balance unchanged');
    perform tst.eq(exists (select 1 from wallet.alerts where kind = 'pin_locked' and subject = cash::text
                                                       and detail->>'scope' = 'user'), true, 'user lock alert');
    perform tst.eq((select locked_until > now() + interval '14 minutes' from wallet_private.pin_user_attempts
                     where eid = e and user_id = cash), true, 'user locked for 15 minutes');

    -- registering more throwaway tills is capped (5 new devices per hour for role staff)
    j := public.wallet_svc_register_till(cash, e, v, 't05b-6', tst.pubkey('t05b-6'));
    perform tst.code(j, 'RATE_LIMITED', '6th new till for a staff user');
    perform tst.eq((select count(*) from wallet.tills where device_id = 't05b-6'), 0::bigint, 'no till created');
    perform tst.eq(exists (select 1 from wallet.alerts where kind = 'till_registration_limit' and subject = cash::text), true,
                   'registration limit alert');
    perform tst.ok(public.wallet_svc_register_till(cash, e, v, 't05b-1', tst.pubkey('t05b-1-new')), 're-register an existing device');
    perform tst.ok(public.wallet_svc_register_till(cash2, e, v, 't05b-c2', tst.pubkey('t05b-c2')), 'other user unaffected');

    -- another cashier at the same till is not locked
    perform tst.ok(public.wallet_svc_reverse_payment(t0, cash2, pid, '0042', 'x'), 'other cashier, right PIN');
    perform tst.eq(tst.balance(payer), 1000::bigint, 'reversed');
end;
$$;
