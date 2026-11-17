-- flags_for / get_wallet_flags: global flag, beta list, staff list, admin.
do $$
declare
    u    uuid := tst.mk_user('00000009-0000-4000-8000-000000000001', 'flags-u@test');
    beta uuid := tst.mk_user('00000009-0000-4000-8000-000000000002', 'flags-beta@test');
    st   uuid := tst.mk_user('00000009-0000-4000-8000-000000000003', 'flags-staff@test');
    adm  uuid := tst.mk_user('00000009-0000-4000-8000-000000000004', 'flags-admin@test');
    e    int  := tst.mk_event('t09');
    e2   int  := tst.mk_event('t09-b');
    org  uuid := tst.mk_org('Org 09');
    v    uuid;
    v_other uuid;
    v2a  uuid;
    v2b  uuid;
    j    jsonb;
    v_beta_before jsonb;
begin
    v := tst.mk_vendor(e, org, 'Bar 09');
    v_other := tst.mk_vendor(e, org, 'Food 09');          -- same event, not this staff member's vendor
    v2a := tst.mk_vendor(e2, org, 'B Bar');
    v2b := tst.mk_vendor(e2, org, 'A Food');
    insert into wallet.vendors (eid, organizer_id, name, status) values (e2, org, 'Closed stall', 'disabled');
    perform tst.mk_staff(st, e, 'staff', null, v);
    perform tst.mk_staff(st, e2, 'supervisor', org);
    insert into wallet.admins (user_id) values (adm);
    select value into v_beta_before from wallet.app_config where key = 'wallet_beta_users';

    j := public.wallet_svc_flags_for(u);
    perform tst.eq(j, '{"wallet_enabled": false, "staff": [], "is_admin": false, "party_admin": false}'::jsonb, 'default flags');
    perform tst.eq(j ? 'ok', false, 'same shape as get_wallet_flags (no ok key)');

    -- beta list
    update wallet.app_config set value = value || jsonb_build_array(beta::text) where key = 'wallet_beta_users';
    perform tst.eq(public.wallet_svc_flags_for(beta)->'wallet_enabled', 'true'::jsonb, 'beta user enabled');
    perform tst.eq(public.wallet_svc_flags_for(u)->'wallet_enabled', 'false'::jsonb, 'non-beta user still disabled');
    perform tst.eq(public.wallet_svc_flags_for(null)->'wallet_enabled', 'false'::jsonb, 'no user disabled');

    -- global switch
    perform tst.cfg('wallet_enabled', 'true');
    perform tst.eq(public.wallet_svc_flags_for(u)->'wallet_enabled', 'true'::jsonb, 'global on: everyone');
    perform tst.eq(public.wallet_svc_flags_for(null)->'wallet_enabled', 'true'::jsonb, 'global on: even without a user');
    perform tst.cfg('wallet_enabled', 'false');
    perform tst.eq(public.wallet_svc_flags_for(u)->'wallet_enabled', 'false'::jsonb, 'global off again');

    -- staff list
    j := public.wallet_svc_flags_for(st);
    perform tst.eq(jsonb_array_length(j->'staff'), 2, 'two staff rows');
    perform tst.eq(j->'staff'->0, jsonb_build_object('eid', e, 'event_ref', 't09', 'event_name', 'T09', 'event_status', 'open',
                                                     'role', 'staff', 'vendor_id', v,
                                                     'vendors', jsonb_build_array(jsonb_build_object('id', v, 'name', 'Bar 09'))),
                   'staff row 1: only their own vendor');
    perform tst.eq(j->'staff'->1, jsonb_build_object('eid', e2, 'event_ref', 't09-b', 'event_name', 'T09-B', 'event_status', 'open',
                                                     'role', 'supervisor', 'vendor_id', null,
                                                     'vendors', jsonb_build_array(jsonb_build_object('id', v2b, 'name', 'A Food'),
                                                                                  jsonb_build_object('id', v2a, 'name', 'B Bar'))),
                   'staff row 2: all active vendors, sorted, disabled excluded');
    perform tst.eq(j->'is_admin', 'false'::jsonb, 'staff not admin');
    perform tst.eq(public.wallet_svc_flags_for(adm)->'is_admin', 'true'::jsonb, 'admin flag');
end;
$$;

-- get_wallet_flags reads auth.uid()
set role authenticated;
select set_config('request.jwt.claim.sub', '00000009-0000-4000-8000-000000000002', false);
do $$
begin
    perform tst.eq(public.get_wallet_flags()->'wallet_enabled', 'true'::jsonb, 'get_wallet_flags: beta user');
    perform tst.eq(public.get_wallet_flags()->'staff', '[]'::jsonb, 'get_wallet_flags: no staff');
end;
$$;
select set_config('request.jwt.claim.sub', '00000009-0000-4000-8000-000000000003', false);
do $$
begin
    perform tst.eq(public.get_wallet_flags()->'wallet_enabled', 'false'::jsonb, 'get_wallet_flags: staff not in beta');
    perform tst.eq(jsonb_array_length(public.get_wallet_flags()->'staff'), 2, 'get_wallet_flags: staff rows');
end;
$$;
select set_config('request.jwt.claim.sub', '00000009-0000-4000-8000-000000000004', false);
do $$
begin
    perform tst.eq(public.get_wallet_flags()->'is_admin', 'true'::jsonb, 'get_wallet_flags: admin');
end;
$$;
select set_config('request.jwt.claim.sub', '', false);
do $$
begin
    perform tst.eq(public.get_wallet_flags(), '{"wallet_enabled": false, "staff": [], "is_admin": false, "party_admin": false}'::jsonb,
                   'get_wallet_flags without a user');
end;
$$;
reset role;

-- restore the beta list
update wallet.app_config set value = value - '00000009-0000-4000-8000-000000000002' where key = 'wallet_beta_users';
