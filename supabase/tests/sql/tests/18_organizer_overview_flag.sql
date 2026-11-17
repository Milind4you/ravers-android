-- Organizer overview admin flag (202611170008): each admin row carries is_party_admin, true only while that
-- person has a wallet.party_admins row for the party. A removed party admin who took payments, and a super
-- admin who took payments without being a party admin, stay listed with is_party_admin = false.
-- wallet_enabled is switched on for the role RPCs and off again at the end.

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

-- ---------------------------------------------------------------- privileges unchanged
do $$
declare
    f text := 'public.organizer_overview()';
begin
    perform tst.eq((select prosecdef from pg_proc where oid = f::regprocedure), true, f || ' security definer');
    perform tst.eq((select 'search_path=""' = any(proconfig) from pg_proc where oid = f::regprocedure), true, f || ' search_path');
    perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), true, 'authenticated executes ' || f);
    perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, 'anon cannot execute ' || f);
    perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), false, 'service_role cannot execute ' || f);
end;
$$;

-- ---------------------------------------------------------------- is_party_admin per admin row
do $$
declare
    sup    uuid := '0000000f-0000-4000-8000-000000000001';  -- seeded owner: super admin
    cur    uuid := tst.mk_user('00000018-0000-4000-8000-000000000001', 'current18@test');
    old    uuid := tst.mk_user('00000018-0000-4000-8000-000000000002', 'former18@test');
    idle   uuid := tst.mk_user('00000018-0000-4000-8000-000000000003', 'idle18@test');
    payer  uuid := tst.mk_user('00000018-0000-4000-8000-000000000004', 'payer18@test');
    e1     int  := tst.mk_event('t18-one');
    v_kid  bigint;
    wid    uuid;
    ts     bigint := extract(epoch from now())::bigint;
    j      jsonb;
    p      jsonb;
begin
    perform tst.cfg('wallet_enabled', 'true');
    insert into wallet.party_admins (eid, user_id, added_by) values (e1, cur, sup), (e1, old, sup), (e1, idle, sup);
    v_kid := tst.mk_key(payer, 't18-payer');
    wid := tst.wallet_of(payer);
    perform tst.eq(tst.topup(payer, 1000), 1000::bigint, 'payer has 1000');

    perform tst.approved(public.wallet_svc_admin_receive(cur, v_kid, 1, wid, 0, 300, 'p18-c1', ts, e1), false, 'current 300');
    perform tst.approved(public.wallet_svc_admin_receive(old, v_kid, 2, wid, 0, 200, 'p18-o1', ts, e1), false, 'former 200');
    perform tst.approved(public.wallet_svc_admin_receive(sup, v_kid, 3, wid, 0, 100, 'p18-s1', ts, e1), false, 'super 100');

    -- before removal: every party admin is flagged; the super admin (no party_admins row) is not
    j := pg_temp.as_user(sup, 'select public.organizer_overview()');
    perform tst.ok(j, 'overview as super');
    p := (select x from jsonb_array_elements(j->'parties') x where (x->>'eid')::int = e1);
    perform tst.eq(jsonb_array_length(p->'admins'), 4, 'four admin rows');
    perform tst.eq((select count(*) from jsonb_array_elements(p->'admins') a where a ? 'is_party_admin'), 4::bigint,
                   'every admin row has is_party_admin');
    perform tst.eq((select (a->>'is_party_admin')::boolean from jsonb_array_elements(p->'admins') a
                     where (a->>'user_id')::uuid = cur), true, 'current admin flagged');
    perform tst.eq((select (a->>'is_party_admin')::boolean from jsonb_array_elements(p->'admins') a
                     where (a->>'user_id')::uuid = old), true, 'former admin flagged before removal');
    perform tst.eq((select (a->>'is_party_admin')::boolean from jsonb_array_elements(p->'admins') a
                     where (a->>'user_id')::uuid = idle), true, 'admin without receipts flagged');
    perform tst.eq((select (a->>'is_party_admin')::boolean from jsonb_array_elements(p->'admins') a
                     where (a->>'user_id')::uuid = sup), false, 'super admin who took payments: not a party admin');
    perform tst.eq(jsonb_typeof(p->'admins'->0->'is_party_admin'), 'boolean'::text, 'is_party_admin is a JSON boolean');

    -- remove the admin with receipts and the one without
    perform tst.ok(pg_temp.as_user(sup, format('select public.party_admin_set(%s, %L, false)', e1, 'former18@test')),
                   'remove former');
    perform tst.ok(pg_temp.as_user(sup, format('select public.party_admin_set(%s, %L, false)', e1, 'idle18@test')),
                   'remove idle');

    j := pg_temp.as_user(sup, 'select public.organizer_overview()');
    p := (select x from jsonb_array_elements(j->'parties') x where (x->>'eid')::int = e1);
    perform tst.eq(jsonb_array_length(p->'admins'), 3, 'idle admin gone, former still listed (has receipts)');
    perform tst.eq((select (a->>'is_party_admin')::boolean from jsonb_array_elements(p->'admins') a
                     where (a->>'user_id')::uuid = old), false, 'removed admin with receipts: is_party_admin false');
    perform tst.eq((select (a->>'total')::bigint from jsonb_array_elements(p->'admins') a
                     where (a->>'user_id')::uuid = old), 200::bigint, 'former admin keeps the total');
    perform tst.eq((select count(*) from jsonb_array_elements(p->'admins') a where (a->>'user_id')::uuid = idle), 0::bigint,
                   'removed admin without receipts not listed');
    perform tst.eq((select (a->>'is_party_admin')::boolean from jsonb_array_elements(p->'admins') a
                     where (a->>'user_id')::uuid = cur), true, 'current admin still flagged');
    perform tst.eq((p->>'total')::bigint, 600::bigint, 'party total unchanged');

    -- the current party admin sees the same flags
    j := pg_temp.as_user(cur, 'select public.organizer_overview()');
    perform tst.ok(j, 'overview as party admin');
    p := j->'parties'->0;
    perform tst.eq((p->>'eid')::int, e1, 'party admin sees e1');
    perform tst.eq((select string_agg((a->>'user_id') || '=' || (a->>'is_party_admin'), ',' order by a->>'user_id')
                      from jsonb_array_elements(p->'admins') a),
                   (select string_agg(x, ',' order by x) from unnest(array[cur::text || '=true', old::text || '=false',
                                                                             sup::text || '=false']) x),
                   'party admin view: flags match');

    -- the former admin is refused (no longer an admin anywhere)
    perform tst.code(pg_temp.as_user(old, 'select public.organizer_overview()'), 'NOT_ADMIN', 'former admin refused');

    perform tst.cfg('wallet_enabled', 'false');
end;
$$;
