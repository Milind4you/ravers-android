-- CONTRACT section 6 (server side): history kid/ctr, QR window from app_config via key_for_verify,
-- find_replay, log_decline, register_till takeover guard.

-- ---------------------------------------------------------------- history kid/ctr, key_for_verify window
do $$
declare
    payer uuid := tst.mk_user('00000012-0000-4000-8000-000000000001', 'payer12@test');
    staff uuid := tst.mk_user('00000012-0000-4000-8000-000000000002', 'staff12@test');
    orgu  uuid := tst.mk_user('00000012-0000-4000-8000-000000000003', 'org12@test');
    e     int  := tst.mk_event('t12');
    org   uuid := tst.mk_org('Org 12');
    v     uuid;
    t     uuid;
    v_kid bigint;
    wid   uuid;
    ts    bigint := extract(epoch from now())::bigint;
    j     jsonb;
    p1    uuid;
    p2    uuid;
    x     jsonb;
begin
    v := tst.mk_vendor(e, org, 'Bar 12');
    perform tst.mk_staff(staff, e, 'staff', null, v);
    perform tst.mk_staff(orgu, e, 'organizer', org, null, '1212');
    t := tst.mk_till(staff, e, v, 't12-till');
    v_kid := tst.mk_key(payer, 't12-key');
    wid := tst.wallet_of(payer);
    perform tst.topup(payer, e, 1000);
    p1 := (public.wallet_svc_redeem(t, staff, v_kid, 7, wid, e, 100, 'h1', ts)->>'payment_id')::uuid;
    p2 := (public.wallet_svc_redeem(t, staff, v_kid, 8, wid, e, 40, 'h2', ts)->>'payment_id')::uuid;
    perform tst.ok(public.wallet_svc_reverse_payment(t, staff, p2, '1212', 'test'), 'reverse p2');

    -- history: payment rows carry kid + ctr; other rows do not
    j := public.wallet_svc_get_wallet(payer);
    select h into x from jsonb_array_elements(j->'history') h where h->>'type' = 'payment' and (h->>'id')::uuid = p1;
    perform tst.eq((x->>'kid')::bigint, v_kid, 'history payment kid');
    perform tst.eq((x->>'ctr')::bigint, 7::bigint, 'history payment ctr');
    perform tst.eq(jsonb_typeof(x->'kid'), 'number', 'kid is a JSON number');
    perform tst.eq(jsonb_typeof(x->'ctr'), 'number', 'ctr is a JSON number');
    select h into x from jsonb_array_elements(j->'history') h where h->>'type' = 'payment' and (h->>'id')::uuid = p2;
    perform tst.eq((x->>'ctr')::bigint, 8::bigint, 'reversed payment row keeps its ctr');
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') h
                     where h->>'type' <> 'payment' and (h ? 'kid' or h ? 'ctr')), 0::bigint,
                   'topup / reversal rows have no kid/ctr');
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') h where h->>'type' in ('topup', 'reversal')), 2::bigint,
                   'topup and reversal rows present');

    -- key_for_verify returns the QR window from app_config
    j := public.wallet_svc_key_for_verify(v_kid);
    perform tst.ok(j, 'key_for_verify');
    perform tst.eq((j->>'qr_max_age_s')::bigint, 180::bigint, 'default qr_max_age_s');
    perform tst.eq((j->>'qr_max_future_s')::bigint, 60::bigint, 'default qr_max_future_s');
    perform tst.eq(jsonb_typeof(j->'qr_max_age_s'), 'number', 'window is a JSON number');
    perform tst.cfg('qr_max_age_s', '30');
    perform tst.cfg('qr_max_future_s', '5');
    j := public.wallet_svc_key_for_verify(v_kid);
    perform tst.eq((j->>'qr_max_age_s')::bigint, 30::bigint, 'app_config qr_max_age_s is returned');
    perform tst.eq((j->>'qr_max_future_s')::bigint, 5::bigint, 'app_config qr_max_future_s is returned');
    -- unusable values come back as JSON null (the edge falls back to env), never an error
    perform tst.cfg('qr_max_age_s', '"180"');
    perform tst.cfg('qr_max_future_s', '-1');
    j := public.wallet_svc_key_for_verify(v_kid);
    perform tst.ok(j, 'key_for_verify with bad window config');
    perform tst.eq(j->'qr_max_age_s', 'null'::jsonb, 'string window -> null');
    perform tst.eq(j->'qr_max_future_s', 'null'::jsonb, 'negative window -> null');
    -- the bound is the edge's (MAX_QR_WINDOW_S = 999999): every value returned is one the edge accepts
    perform tst.cfg('qr_max_age_s', '999999');
    perform tst.eq((public.wallet_svc_key_for_verify(v_kid)->>'qr_max_age_s')::bigint, 999999::bigint, 'window 999999 is returned');
    perform tst.cfg('qr_max_age_s', '1000000');
    perform tst.eq(public.wallet_svc_key_for_verify(v_kid)->'qr_max_age_s', 'null'::jsonb, 'window 1000000 (beyond the edge bound) -> null');
    perform tst.cfg('qr_max_age_s', '999999999');
    perform tst.eq(public.wallet_svc_key_for_verify(v_kid)->'qr_max_age_s', 'null'::jsonb, 'window 999999999 -> null');
    perform tst.cfg('qr_max_age_s', '0');
    perform tst.eq((public.wallet_svc_key_for_verify(v_kid)->>'qr_max_age_s')::bigint, 0::bigint, 'window 0 is returned');
    perform tst.cfg('qr_max_future_s', '1.5');
    perform tst.eq(public.wallet_svc_key_for_verify(v_kid)->'qr_max_future_s', 'null'::jsonb, 'fractional window -> null');
    delete from wallet.app_config where key = 'qr_max_future_s';
    perform tst.eq(public.wallet_svc_key_for_verify(v_kid)->'qr_max_future_s', 'null'::jsonb, 'missing window -> null');
    insert into wallet.app_config (key, value) values ('qr_max_future_s', '60');
    perform tst.cfg('qr_max_age_s', '180');
    perform tst.code(public.wallet_svc_key_for_verify(987654321), 'WALLET_FROZEN', 'unknown kid still WALLET_FROZEN');
end;
$$;

-- ---------------------------------------------------------------- find_replay
do $$
declare
    payer  uuid := tst.mk_user('00000012-0000-4000-8000-000000000011', 'payer12r@test');
    staff  uuid := tst.mk_user('00000012-0000-4000-8000-000000000012', 'staff12r@test');
    staff2 uuid := tst.mk_user('00000012-0000-4000-8000-000000000013', 'staff12r2@test');
    orgu   uuid := tst.mk_user('00000012-0000-4000-8000-000000000014', 'org12r@test');
    rando  uuid := tst.mk_user('00000012-0000-4000-8000-000000000015', 'rando12r@test');
    e      int  := tst.mk_event('t12r');
    org    uuid := tst.mk_org('Org 12r');
    v1     uuid;
    v2     uuid;
    t1     uuid;
    t2     uuid;
    v_kid  bigint;
    wid    uuid;
    ts     bigint := extract(epoch from now())::bigint;
    j      jsonb;
    p1     uuid;
    p2     uuid;
    n_rate bigint;
    n_decl bigint;
begin
    v1 := tst.mk_vendor(e, org, 'Bar 12r');
    v2 := tst.mk_vendor(e, org, 'Stall 12r');
    perform tst.mk_staff(staff, e, 'staff', null, v1);
    perform tst.mk_staff(staff2, e, 'staff', null, v2);
    perform tst.mk_staff(orgu, e, 'organizer', org, null, '3434');
    t1 := tst.mk_till(staff, e, v1, 't12r-till-1');
    t2 := tst.mk_till(staff2, e, v2, 't12r-till-2');
    v_kid := tst.mk_key(payer, 't12r-key');
    wid := tst.wallet_of(payer);
    perform tst.topup(payer, e, 1000);

    -- nothing paid yet
    j := public.wallet_svc_find_replay(t1, staff, v_kid, 1, 'o1', 100);
    perform tst.eq(j, '{"ok": true, "found": false}'::jsonb, 'nothing to replay yet');

    j := public.wallet_svc_redeem(t1, staff, v_kid, 1, wid, e, 100, 'o1', ts);
    perform tst.approved(j, false, 'pay 100');
    p1 := (j->>'payment_id')::uuid;

    select coalesce(sum(count), 0) into n_rate from wallet_private.till_rate where till_id = t1;
    select count(*) into n_decl from wallet_private.decline_log where till_id = t1;
    j := public.wallet_svc_find_replay(t1, staff, v_kid, 1, 'o1', 100);
    perform tst.eq(j, jsonb_build_object('ok', true, 'found', true, 'status', 'APPROVED', 'payment_id', p1,
                                         'amount', 100, 'balance', 900, 'replay', true), 'replay found');
    perform tst.eq((select coalesce(sum(count), 0) from wallet_private.till_rate where till_id = t1), n_rate, 'find_replay does not touch till_rate');
    perform tst.eq((select count(*) from wallet_private.decline_log where till_id = t1), n_decl, 'find_replay logs nothing');
    perform tst.eq(tst.balance(payer, e), 900::bigint, 'find_replay does not debit');

    -- scoped to the exact (kid, ctr) + till + order, and to an authorised till/user
    perform tst.eq(public.wallet_svc_find_replay(t1, staff, v_kid, 1, 'o2', 100)->>'found', 'false', 'other order');
    perform tst.eq(public.wallet_svc_find_replay(t1, staff, v_kid, 2, 'o1', 100)->>'found', 'false', 'other ctr');
    perform tst.eq(public.wallet_svc_find_replay(t1, staff, v_kid + 1000, 1, 'o1', 100)->>'found', 'false', 'other kid');
    perform tst.eq(public.wallet_svc_find_replay(t2, staff2, v_kid, 1, 'o1', 100)->>'found', 'false', 'other till');
    perform tst.eq(public.wallet_svc_find_replay(t1, rando, v_kid, 1, 'o1', 100)->>'found', 'false', 'user not staff');
    perform tst.eq(public.wallet_svc_find_replay(t1, staff2, v_kid, 1, 'o1', 100)->>'found', 'false', 'staff of another vendor');
    perform tst.eq(public.wallet_svc_find_replay(gen_random_uuid(), staff, v_kid, 1, 'o1', 100)->>'found', 'false', 'unknown till');
    perform tst.eq(public.wallet_svc_find_replay(t1, orgu, v_kid, 1, 'o1', 100)->>'found', 'true', 'organizer at the till');
    perform tst.code(public.wallet_svc_find_replay(t1, staff, v_kid, 1, 'bad order', 100), 'BAD_REQUEST', 'bad order id');
    perform tst.code(public.wallet_svc_find_replay(t1, staff, v_kid, 1, null, 100), 'BAD_REQUEST', 'null order id');
    perform tst.code(public.wallet_svc_find_replay(t1, staff, null, 1, 'o1', 100), 'BAD_REQUEST', 'null kid');
    perform tst.code(public.wallet_svc_find_replay(null, staff, v_kid, 1, 'o1', 100), 'BAD_REQUEST', 'null till');

    -- a reversed payment is reported as such (the edge declines ALREADY_REVERSED)
    p2 := (public.wallet_svc_redeem(t1, staff, v_kid, 2, wid, e, 50, 'o2', ts)->>'payment_id')::uuid;
    perform tst.ok(public.wallet_svc_reverse_payment(t1, staff, p2, '3434', 'test'), 'reverse p2');
    perform tst.eq(public.wallet_svc_find_replay(t1, staff, v_kid, 2, 'o2', 50),
                   '{"ok": true, "found": true, "status": "REVERSED"}'::jsonb, 'reversed payment');

    -- the point of the lookup: still found after the wallet is frozen (keys revoked)
    perform tst.ok(public.wallet_svc_freeze_wallet(orgu, wid, 'lost phone'), 'freeze');
    perform tst.code(public.wallet_svc_redeem(t1, staff, v_kid, 1, wid, e, 100, 'o1', ts), 'WALLET_FROZEN', 'redeem itself declines (the edge does the lookup)');
    perform tst.eq(public.wallet_svc_find_replay(t1, staff, v_kid, 1, 'o1', 100)->>'payment_id', p1::text, 'replay found while frozen');

    -- the signed amount is part of the match: same kid/ctr/till/order with another amount is CODE_USED
    perform tst.eq(public.wallet_svc_find_replay(t1, staff, v_kid, 1, 'o1', 999),
                   '{"ok": true, "found": true, "status": "CODE_USED"}'::jsonb, 'other amount -> CODE_USED');
    perform tst.eq(public.wallet_svc_find_replay(t1, staff, v_kid, 2, 'o2', 999),
                   '{"ok": true, "found": true, "status": "CODE_USED"}'::jsonb, 'reversed, other amount -> CODE_USED');
    perform tst.code(public.wallet_svc_find_replay(t1, staff, v_kid, 1, 'o1', null), 'BAD_REQUEST', 'null amount');
    perform tst.code(public.wallet_svc_find_replay(t1, staff, v_kid, 1, 'o1', 0), 'BAD_REQUEST', 'zero amount');

    -- a disabled till finds nothing
    update wallet.tills set status = 'disabled' where id = t1;
    perform tst.eq(public.wallet_svc_find_replay(t1, staff, v_kid, 1, 'o1', 100)->>'found', 'false', 'disabled till');
end;
$$;

-- ---------------------------------------------------------------- redeem replay must match the amount
-- A (kid, ctr) already paid at this till for this order with ANOTHER amount is not the same QR:
-- CODE_USED, never "Already paid" with the stored (smaller) amount.
do $$
declare
    payer uuid := tst.mk_user('00000012-0000-4000-8000-000000000041', 'payer12a@test');
    staff uuid := tst.mk_user('00000012-0000-4000-8000-000000000042', 'staff12a@test');
    orgu  uuid := tst.mk_user('00000012-0000-4000-8000-000000000043', 'org12a@test');
    e     int  := tst.mk_event('t12a');
    org   uuid := tst.mk_org('Org 12a');
    v     uuid;
    t     uuid;
    v_kid bigint;
    wid   uuid;
    ts    bigint := extract(epoch from now())::bigint;
    j     jsonb;
    p1    uuid;
    p2    uuid;
    n_decl bigint;
begin
    v := tst.mk_vendor(e, org, 'Bar 12a');
    perform tst.mk_staff(staff, e, 'staff', null, v);
    perform tst.mk_staff(orgu, e, 'organizer', org, null, '5656');
    t := tst.mk_till(staff, e, v, 't12a-till');
    v_kid := tst.mk_key(payer, 't12a-key');
    wid := tst.wallet_of(payer);
    perform tst.topup(payer, e, 2000);

    j := public.wallet_svc_redeem(t, staff, v_kid, 5, wid, e, 10, 'ordB', ts);
    perform tst.approved(j, false, 'pay 10');
    p1 := (j->>'payment_id')::uuid;

    -- the verifier's case: same kid/ctr/till/order, amount 1000 -> was APPROVED replay amount 10
    select count(*) into n_decl from wallet_private.decline_log where till_id = t;
    perform tst.code(public.wallet_svc_redeem(t, staff, v_kid, 5, wid, e, 1000, 'ordB', ts), 'CODE_USED', 'other amount is not a replay');
    perform tst.eq((select count(*) from wallet_private.decline_log where till_id = t and code = 'CODE_USED'), 1::bigint, 'CODE_USED logged');
    perform tst.eq(tst.balance(payer, e), 1990::bigint, 'nothing more debited');
    perform tst.eq((select count(*) from wallet.payments where wallet_id = wid), 1::bigint, 'still one payment');
    -- the true replay (same amount) still gets the original approval
    j := public.wallet_svc_redeem(t, staff, v_kid, 5, wid, e, 10, 'ordB', ts);
    perform tst.approved(j, true, 'same amount replays');
    perform tst.eq((j->>'payment_id')::uuid, p1, 'replay payment id');
    perform tst.eq((j->>'amount')::bigint, 10::bigint, 'replay amount');
    perform tst.eq((j->>'balance')::bigint, 1990::bigint, 'replay balance');

    -- a reversed payment: same amount -> ALREADY_REVERSED; another amount -> CODE_USED
    p2 := (public.wallet_svc_redeem(t, staff, v_kid, 6, wid, e, 20, 'ordC', ts)->>'payment_id')::uuid;
    perform tst.ok(public.wallet_svc_reverse_payment(t, staff, p2, '5656', 'test'), 'reverse p2');
    perform tst.code(public.wallet_svc_redeem(t, staff, v_kid, 6, wid, e, 20, 'ordC', ts), 'ALREADY_REVERSED', 'reversed, same amount');
    perform tst.code(public.wallet_svc_redeem(t, staff, v_kid, 6, wid, e, 21, 'ordC', ts), 'CODE_USED', 'reversed, other amount');
    perform tst.eq(tst.balance(payer, e), 1990::bigint, 'balance after reversal');
end;
$$;

-- ---------------------------------------------------------------- log_decline
do $$
declare
    staff uuid := tst.mk_user('00000012-0000-4000-8000-000000000021', 'staff12d@test');
    e     int  := tst.mk_event('t12d');
    org   uuid := tst.mk_org('Org 12d');
    v     uuid;
    t     uuid;
    t_q   uuid;
    i     int;
    c     text;
begin
    v := tst.mk_vendor(e, org, 'Bar 12d');
    perform tst.mk_staff(staff, e, 'staff', null, v);
    t := tst.mk_till(staff, e, v, 't12d-till');
    t_q := tst.mk_till(staff, e, v, 't12d-quiet');

    foreach c in array array['BAD_QR', 'BAD_SIGNATURE', 'EXPIRED', 'AMOUNT_MISMATCH', 'WALLET_FROZEN', 'WRONG_EVENT', 'ALREADY_REVERSED'] loop
        perform tst.eq(public.wallet_svc_log_decline(t_q, c), '{"ok": true}'::jsonb, 'log_decline ' || c);
    end loop;
    perform tst.eq((select string_agg(code, ',' order by id) from wallet_private.decline_log where till_id = t_q),
                   'BAD_QR,BAD_SIGNATURE,EXPIRED,AMOUNT_MISMATCH,WALLET_FROZEN,WRONG_EVENT,ALREADY_REVERSED', 'decline_log rows');
    perform tst.eq((select count(*) from wallet.alerts where kind = 'till_decline_burst' and subject = t_q::text), 0::bigint,
                   'no alert for 7 declines');
    perform tst.eq((select count(*) from wallet_private.till_rate where till_id = t_q), 0::bigint, 'edge declines do not use the rate budget');

    -- rejects junk
    perform tst.code(public.wallet_svc_log_decline(t, 'NOPE'), 'BAD_REQUEST', 'unknown code');
    perform tst.code(public.wallet_svc_log_decline(t, 'PIN_INVALID'), 'BAD_REQUEST', 'non-redeem code');
    perform tst.code(public.wallet_svc_log_decline(t, null), 'BAD_REQUEST', 'null code');
    perform tst.code(public.wallet_svc_log_decline(null, 'BAD_QR'), 'BAD_REQUEST', 'null till');
    perform tst.code(public.wallet_svc_log_decline(gen_random_uuid(), 'BAD_QR'), 'NOT_FOUND', 'unknown till');
    perform tst.eq((select count(*) from wallet_private.decline_log where till_id = t), 0::bigint, 'rejected calls log nothing');

    -- burst: > 10 edge declines in a minute at one till -> one alert
    for i in 1..11 loop
        perform tst.ok(public.wallet_svc_log_decline(t, 'BAD_SIGNATURE'), 'burst ' || i);
    end loop;
    perform tst.eq((select count(*) from wallet.alerts where kind = 'till_decline_burst' and subject = t::text), 1::bigint,
                   'one burst alert after 11 edge declines');
    perform tst.eq((select detail->>'last_code' from wallet.alerts where kind = 'till_decline_burst' and subject = t::text),
                   'BAD_SIGNATURE', 'alert names the code');
    perform tst.ok(public.wallet_svc_log_decline(t, 'EXPIRED'), 'burst 12');
    perform tst.eq((select count(*) from wallet.alerts where kind = 'till_decline_burst' and subject = t::text), 1::bigint,
                   'burst alert deduplicated per minute');
end;
$$;

-- ---------------------------------------------------------------- register_till takeover guard
do $$
declare
    cash_a uuid := tst.mk_user('00000012-0000-4000-8000-000000000031', 'cash12a@test');
    cash_b uuid := tst.mk_user('00000012-0000-4000-8000-000000000032', 'cash12b@test');
    sup    uuid := tst.mk_user('00000012-0000-4000-8000-000000000033', 'sup12@test');
    orgu   uuid := tst.mk_user('00000012-0000-4000-8000-000000000034', 'org12t@test');
    org2u  uuid := tst.mk_user('00000012-0000-4000-8000-000000000035', 'org12t2@test');
    adm    uuid := tst.mk_user('00000012-0000-4000-8000-000000000036', 'adm12@test');
    e      int  := tst.mk_event('t12t');
    e2     int  := tst.mk_event('t12t-other');
    org    uuid := tst.mk_org('Org 12t');
    org2   uuid := tst.mk_org('Org 12t two');
    v      uuid;
    v_b    uuid;
    v_o2   uuid;
    t      uuid;
    j      jsonb;
begin
    v := tst.mk_vendor(e, org, 'Bar 12t');
    v_b := tst.mk_vendor(e, org, 'Stall 12t');
    v_o2 := tst.mk_vendor(e2, org2, 'Bar of org2');
    perform tst.mk_staff(cash_a, e, 'staff', null, v);
    perform tst.mk_staff(cash_b, e, 'staff', null, v);
    perform tst.mk_staff(sup, e, 'supervisor');
    perform tst.mk_staff(orgu, e, 'organizer', org);
    perform tst.mk_staff(org2u, e2, 'organizer', org2);
    perform tst.mk_staff(org2u, e, 'staff');        -- org2's organizer also works a shift at e
    perform tst.mk_staff(adm, e, 'supervisor');
    insert into wallet.admins (user_id) values (adm);

    t := tst.mk_till(cash_a, e, v, 't12t-dev');

    -- another cashier of the same vendor cannot take the device over
    perform tst.code(public.wallet_svc_register_till(cash_b, e, v, 't12t-dev', tst.pubkey('t12t-b')), 'TILL_NOT_AUTHORISED', 'cashier takeover');
    perform tst.eq((select public_key from wallet.tills where id = t), tst.pubkey('till:t12t-dev'), 'key unchanged');
    perform tst.eq((select registered_by from wallet.tills where id = t), cash_a, 'registered_by unchanged');
    perform tst.eq(public.wallet_svc_till_context(t, cash_a)->>'public_key_b64',
                   wallet_private.b64(tst.pubkey('till:t12t-dev')), 'original till still verifies with its key');
    -- a supervisor (not an organizer) cannot either
    perform tst.code(public.wallet_svc_register_till(sup, e, v_b, 't12t-dev', tst.pubkey('t12t-sup')), 'TILL_NOT_AUTHORISED', 'supervisor takeover');
    -- an organizer of ANOTHER organizer cannot, neither at this event nor by moving it to their own
    perform tst.code(public.wallet_svc_register_till(org2u, e, v, 't12t-dev', tst.pubkey('t12t-o2')), 'TILL_NOT_AUTHORISED', 'other organizer, same event');
    perform tst.code(public.wallet_svc_register_till(org2u, e2, v_o2, 't12t-dev', tst.pubkey('t12t-o2')), 'TILL_NOT_AUTHORISED', 'other organizer, own event');
    perform tst.eq((select eid || '|' || vendor_id from wallet.tills where id = t), e || '|' || v, 'eid/vendor unchanged');
    perform tst.eq((select count(*) from wallet.tills where device_id = 't12t-dev'), 1::bigint, 'still one till row');

    -- the original registrant may re-register (key rotation)
    j := public.wallet_svc_register_till(cash_a, e, v, 't12t-dev', tst.pubkey('t12t-a2'));
    perform tst.eq((j->>'till_id')::uuid, t, 'registrant re-registers');
    perform tst.eq((select public_key from wallet.tills where id = t), tst.pubkey('t12t-a2'), 'registrant rotated the key');

    -- an organizer of the till's current organizer may
    j := public.wallet_svc_register_till(orgu, e, v_b, 't12t-dev', tst.pubkey('t12t-org'));
    perform tst.eq((j->>'till_id')::uuid, t, 'organizer re-registers');
    perform tst.eq((select vendor_id from wallet.tills where id = t), v_b, 'organizer moved it to the stall');
    perform tst.eq((select registered_by from wallet.tills where id = t), orgu, 'registered_by is now the organizer');
    -- ...after which the cashier is no longer its registrant
    perform tst.code(public.wallet_svc_register_till(cash_a, e, v, 't12t-dev', tst.pubkey('t12t-a3')), 'TILL_NOT_AUTHORISED', 'former registrant');

    -- an admin may (still needs a staff row for the target event)
    j := public.wallet_svc_register_till(adm, e, v, 't12t-dev', tst.pubkey('t12t-adm'));
    perform tst.eq((j->>'till_id')::uuid, t, 'admin re-registers');

    -- a till whose registrant was deleted (registered_by null): only organizer / admin
    update wallet.tills set registered_by = null where id = t;
    perform tst.code(public.wallet_svc_register_till(cash_a, e, v, 't12t-dev', tst.pubkey('t12t-a4')), 'TILL_NOT_AUTHORISED', 'orphan till, cashier');
    perform tst.ok(public.wallet_svc_register_till(orgu, e, v, 't12t-dev', tst.pubkey('t12t-org2')), 'orphan till, organizer');

    -- refused takeovers are not counted against the new-device limit and create nothing
    perform tst.eq((select count(*) from wallet.tills where registered_by = cash_b), 0::bigint, 'cash_b owns no till');
    perform tst.ok(public.wallet_svc_register_till(cash_b, e, v, 't12t-dev-b', tst.pubkey('t12t-dev-b')), 'cash_b registers own device');
end;
$$;
