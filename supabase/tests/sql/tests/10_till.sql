-- register_till rules, till_context, till_sync.
do $$
declare
    st_v1  uuid := tst.mk_user('00000010-0000-4000-8000-000000000001', 'till-sv1@test');
    st_any uuid := tst.mk_user('00000010-0000-4000-8000-000000000002', 'till-sany@test');
    sup    uuid := tst.mk_user('00000010-0000-4000-8000-000000000003', 'till-sup@test');
    rando  uuid := tst.mk_user('00000010-0000-4000-8000-000000000004', 'till-rando@test');
    other  uuid := tst.mk_user('00000010-0000-4000-8000-000000000005', 'till-other@test');
    e      int  := tst.mk_event('t10');
    e2     int  := tst.mk_event('t10-b');
    org    uuid := tst.mk_org('Org 10');
    v1     uuid;
    v2     uuid;
    v_e2   uuid;
    v_off  uuid;
    t      uuid;
    t2     uuid;
    j      jsonb;
begin
    v1 := tst.mk_vendor(e, org, 'Bar 10');
    v2 := tst.mk_vendor(e, org, 'Stall 10');
    v_e2 := tst.mk_vendor(e2, org, 'Bar 10 b');
    v_off := tst.mk_vendor(e, org, 'Closed stall 10');
    update wallet.vendors set status = 'disabled' where id = v_off;
    perform tst.mk_staff(st_v1, e, 'staff', null, v1);
    perform tst.mk_staff(st_any, e, 'staff');
    perform tst.mk_staff(sup, e, 'supervisor', null, null, '1111');
    perform tst.mk_staff(other, e2, 'staff', null, v_e2);
    insert into wallet.menu_items (vendor_id, name, price, sort, active) values
        (v1, 'Beer', 300, 2, true), (v1, 'Water', 50, 1, true), (v1, 'Old item', 999, 0, false), (v2, 'Fries', 150, 1, true);

    -- register_till rules
    perform tst.code(public.wallet_svc_register_till(rando, e, v1, 'd10-x', tst.pubkey('d10-x')), 'TILL_NOT_AUTHORISED', 'non-staff');
    perform tst.code(public.wallet_svc_register_till(other, e, v1, 'd10-x', tst.pubkey('d10-x')), 'TILL_NOT_AUTHORISED', 'staff of other event');
    perform tst.code(public.wallet_svc_register_till(st_v1, e, v2, 'd10-x', tst.pubkey('d10-x')), 'TILL_NOT_AUTHORISED', 'staff, other vendor');
    perform tst.code(public.wallet_svc_register_till(st_v1, e, v_e2, 'd10-x', tst.pubkey('d10-x')), 'WRONG_EVENT', 'vendor of another event');
    perform tst.code(public.wallet_svc_register_till(st_v1, e, gen_random_uuid(), 'd10-x', tst.pubkey('d10-x')), 'NOT_FOUND', 'unknown vendor');
    perform tst.code(public.wallet_svc_register_till(sup, e, v_off, 'd10-x', tst.pubkey('d10-x')), 'TILL_NOT_AUTHORISED', 'disabled vendor');
    perform tst.code(public.wallet_svc_register_till(st_v1, e, v1, 'd10-x', decode('04', 'hex')), 'BAD_REQUEST', 'bad key');
    perform tst.code(public.wallet_svc_register_till(st_v1, e, v1, '', tst.pubkey('d10-x')), 'BAD_REQUEST', 'empty device id');
    perform tst.eq((select count(*) from wallet.tills where device_id = 'd10-x'), 0::bigint, 'declines created no till');

    j := public.wallet_svc_register_till(st_v1, e, v1, 'd10-a', tst.pubkey('d10-a'));
    perform tst.ok(j, 'staff registers own vendor');
    t := (j->>'till_id')::uuid;
    perform tst.ok(public.wallet_svc_register_till(st_any, e, v2, 'd10-b', tst.pubkey('d10-b')), 'staff without vendor: any vendor');
    j := public.wallet_svc_register_till(sup, e, v2, 'd10-c', tst.pubkey('d10-c'));
    perform tst.ok(j, 'supervisor registers');
    t2 := (j->>'till_id')::uuid;
    perform tst.eq((select registered_by from wallet.tills where id = t), st_v1, 'registered_by');

    -- re-registering the device updates eid/vendor/key, keeps the id
    j := public.wallet_svc_register_till(sup, e, v1, 'd10-c', tst.pubkey('d10-c-new'));
    perform tst.eq((j->>'till_id')::uuid, t2, 're-register keeps till_id');
    perform tst.eq((select vendor_id from wallet.tills where id = t2), v1, 're-register updates vendor');
    perform tst.eq((select public_key from wallet.tills where id = t2), tst.pubkey('d10-c-new'), 're-register updates key');
    -- a disabled till stays disabled on re-register
    update wallet.tills set status = 'disabled' where id = t2;
    perform tst.ok(public.wallet_svc_register_till(sup, e, v1, 'd10-c', tst.pubkey('d10-c')), 're-register disabled');
    perform tst.eq((select status from wallet.tills where id = t2), 'disabled', 'still disabled');
    -- moving a device to another event (user must be staff there)
    perform tst.code(public.wallet_svc_register_till(sup, e2, v_e2, 'd10-c', tst.pubkey('d10-c')), 'TILL_NOT_AUTHORISED', 'move without staff');
    -- takeover guard: staff of e2 who did not register the device may not move it (CONTRACT section 6)
    perform tst.code(public.wallet_svc_register_till(other, e2, v_e2, 'd10-c', tst.pubkey('d10-c-other')), 'TILL_NOT_AUTHORISED', 'takeover by other staff');
    perform tst.eq((select registered_by from wallet.tills where id = t2), sup, 'takeover refused: registered_by unchanged');
    perform tst.eq((select eid from wallet.tills where id = t2), e, 'takeover refused: eid unchanged');
    perform tst.mk_staff(sup, e2, 'supervisor');
    perform tst.ok(public.wallet_svc_register_till(sup, e2, v_e2, 'd10-c', tst.pubkey('d10-c')), 'move to e2 by its registrant');
    perform tst.eq((select eid from wallet.tills where id = t2), e2, 're-register updates eid');

    -- till_context
    j := public.wallet_svc_till_context(t, st_v1);
    perform tst.ok(j, 'till_context');
    perform tst.eq((j->>'till_id')::uuid, t, 'context till');
    perform tst.eq((j->>'eid')::int, e, 'context eid');
    perform tst.eq((j->>'vendor_id')::uuid, v1, 'context vendor');
    perform tst.eq((j->>'organizer_id')::uuid, org, 'context organizer');
    perform tst.eq(j->>'role', 'staff', 'context role');
    perform tst.eq(decode(j->>'public_key_b64', 'base64'), tst.pubkey('d10-a'), 'context key');
    perform tst.eq(position(E'\n' in j->>'public_key_b64'), 0, 'context key has no line breaks');
    perform tst.eq(public.wallet_svc_till_context(t, sup)->>'role', 'supervisor', 'supervisor role');
    perform tst.code(public.wallet_svc_till_context(t, rando), 'TILL_NOT_AUTHORISED', 'context non-staff');
    perform tst.code(public.wallet_svc_till_context(t, other), 'WRONG_EVENT', 'context staff of another event');
    perform tst.code(public.wallet_svc_till_context(gen_random_uuid(), st_v1), 'TILL_NOT_AUTHORISED', 'context unknown till');
    perform tst.code(public.wallet_svc_till_context(t2, other), 'TILL_NOT_AUTHORISED', 'context disabled till');

    -- till_sync
    j := public.wallet_svc_till_sync(t, st_v1);
    perform tst.ok(j, 'till_sync');
    perform tst.eq(j->'till', jsonb_build_object('id', t, 'eid', e, 'vendor_id', v1, 'vendor_name', 'Bar 10', 'organizer_id', org), 'sync till');
    perform tst.eq(j->'event'->>'name', 'T10', 'sync event name');
    perform tst.eq(j->'event'->>'status', 'open', 'sync event status');
    perform tst.eq((j->'event'->>'eid')::int, e, 'sync event eid');
    perform tst.eq(j->'event' ? 'ends_at', true, 'sync ends_at');
    perform tst.eq((select jsonb_agg(x->>'name') from jsonb_array_elements(j->'menu') x), '["Water", "Beer"]'::jsonb, 'active menu, sorted');
    perform tst.eq((j->'menu'->0->>'price')::bigint, 50::bigint, 'menu price integer');
    perform tst.eq(j->'menu'->0 ? 'id', true, 'menu id');
    perform tst.eq(j->>'role', 'staff', 'sync role');
    perform tst.eq((j->>'server_time_ms')::bigint > 1700000000000, true, 'sync server_time_ms');
    perform tst.code(public.wallet_svc_till_sync(t, rando), 'TILL_NOT_AUTHORISED', 'sync non-staff');
    j := public.wallet_svc_till_payments(t, st_v1, 20);
    perform tst.eq(j->'payments', '[]'::jsonb, 'no payments yet');
end;
$$;
