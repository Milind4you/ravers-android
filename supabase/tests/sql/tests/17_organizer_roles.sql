-- Organizer roles (202611170007; docs/superpowers/specs/2026-11-17-organizer-roles-design.md, "Database"):
-- party admins (wallet.party_admins), super admin (wallet.admins), party-tagged admin receipts,
-- wallet_role / organizer_overview / party_admin_set. wallet_enabled is switched on for the role RPCs
-- and off again at the end.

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

-- ---------------------------------------------------------------- schema, privileges
do $$
declare
    f text;
begin
    perform tst.eq(to_regclass('wallet.party_admins') is not null, true, 'party_admins exists');
    perform tst.eq((select relrowsecurity from pg_class where oid = 'wallet.party_admins'::regclass), true, 'party_admins RLS on');
    perform tst.eq(has_table_privilege('authenticated', 'wallet.party_admins', 'SELECT'), false,
                   'party_admins not selectable by authenticated');
    perform tst.eq(has_table_privilege('anon', 'wallet.party_admins', 'SELECT'), false, 'party_admins not selectable by anon');
    perform tst.eq(has_table_privilege('authenticated', 'wallet.party_admins', 'INSERT'), false,
                   'party_admins not writable by authenticated');
    perform tst.eq((select data_type from information_schema.columns
                     where table_schema = 'wallet' and table_name = 'admin_receipts' and column_name = 'eid'), 'integer',
                   'admin_receipts.eid int');
    perform tst.eq((select is_nullable from information_schema.columns
                     where table_schema = 'wallet' and table_name = 'admin_receipts' and column_name = 'eid'), 'YES',
                   'admin_receipts.eid nullable (older receipts)');
    perform tst.eq(exists (select 1 from pg_indexes where schemaname = 'wallet' and tablename = 'admin_receipts'
                            and indexdef like '%(eid, admin_user)%'), true, 'admin_receipts index (eid, admin_user)');
    perform tst.eq(to_regprocedure('wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint)'),
                   null::regprocedure, 'old 8-arg admin_receive dropped');
    perform tst.eq(to_regprocedure('public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint)'),
                   null::regprocedure, 'old 8-arg wrapper dropped');

    foreach f in array array['public.organizer_overview()', 'public.party_admin_set(integer, text, boolean)'] loop
        perform tst.eq((select prosecdef from pg_proc where oid = f::regprocedure), true, f || ' security definer');
        perform tst.eq((select 'search_path=""' = any(proconfig) from pg_proc where oid = f::regprocedure), true, f || ' search_path');
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), true, 'authenticated executes ' || f);
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, 'anon cannot execute ' || f);
        perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), false, 'service_role cannot execute ' || f);
    end loop;
    f := 'public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint, integer)';
    perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), true, 'service_role executes the 9-arg wrapper');
    perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), false, '9-arg wrapper: not authenticated');
    perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, '9-arg wrapper: not anon');
    foreach f in array array['wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint, integer)',
                             'wallet_private.is_party_admin(uuid, integer)'] loop
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), false, f || ': not authenticated');
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, f || ': not anon');
    end loop;
end;
$$;

-- ---------------------------------------------------------------- receive, role, overview, set
do $$
declare
    sup    uuid := '0000000f-0000-4000-8000-000000000001';  -- seeded owner: super admin
    pa1    uuid := tst.mk_user('00000017-0000-4000-8000-000000000001', 'pa1.17@test');
    pa2    uuid := tst.mk_user('00000017-0000-4000-8000-000000000002', 'pa2.17@test');
    usr    uuid := tst.mk_user('00000017-0000-4000-8000-000000000003', 'user17@test');
    payer  uuid := tst.mk_user('00000017-0000-4000-8000-000000000004', 'payer17@test');
    newb   uuid := tst.mk_user('00000017-0000-4000-8000-000000000005', 'New.Admin17@test');
    e1     int  := tst.mk_event('t17-one');
    e2     int  := tst.mk_event('t17-two');
    e3     int  := tst.mk_event('t17-closed');
    v_kid  bigint;
    wid    uuid;
    ts     bigint := extract(epoch from now())::bigint;
    j      jsonb;
    p      jsonb;
    rid    uuid;
    n_log  bigint;
    n_rcpt bigint;
begin
    perform tst.cfg('wallet_enabled', 'true');
    perform tst.eq(wallet_private.is_admin(sup), true, 'owner is super admin (seed)');
    insert into wallet.party_admins (eid, user_id, added_by) values (e1, pa1, sup), (e1, pa2, sup);
    update wallet.events set name = 'T17 ONE', starts_at = now() - interval '2 hours' where eid = e1;
    update wallet.events set status = 'closed', closed_at = now() where eid = e3;
    v_kid := tst.mk_key(payer, 't17-payer');
    wid := tst.wallet_of(payer);
    perform tst.eq(tst.topup(payer, 2000), 2000::bigint, 'payer has 2000');

    perform tst.eq(wallet_private.is_party_admin(pa1, e1), true, 'pa1 admin of e1');
    perform tst.eq(wallet_private.is_party_admin(pa1, e2), false, 'pa1 not admin of e2');
    perform tst.eq(wallet_private.is_party_admin(sup, e2), true, 'super admin is admin of every party');
    perform tst.eq(wallet_private.is_party_admin(usr, e1), false, 'user is no party admin');
    perform tst.eq(wallet_private.is_party_admin(null, e1), false, 'null user');
    perform tst.eq((wallet_private.flags_for(pa1)->>'party_admin')::boolean, true, 'flags_for: pa1 party_admin');
    perform tst.eq((wallet_private.flags_for(usr)->>'party_admin')::boolean, false, 'flags_for: user not party_admin');
    perform tst.eq((wallet_private.flags_for(pa1)->>'is_admin')::boolean, false, 'flags_for: pa1 not super');

    -- party_admin_receive
    j := public.wallet_svc_admin_receive(pa1, v_kid, 1, wid, 0, 300, 'p17-o1', ts, e1);
    perform tst.approved(j, false, 'party_admin_receive');
    rid := (j->>'receipt_id')::uuid;
    perform tst.eq((select eid from wallet.admin_receipts where id = rid), e1, 'receipt eid = e1');
    perform tst.eq(tst.balance(payer), 1700::bigint, 'payer -300');
    perform tst.eq((select x.eid from wallet.ledger_txns x where x.kind = 'admin_receipt' and x.ref_id = rid), e1,
                   'ledger txn carries the party eid');

    -- party_admin_other_party
    perform tst.code(public.wallet_svc_admin_receive(pa1, v_kid, 2, wid, 0, 300, 'p17-o2', ts, e2), 'NOT_ADMIN',
                     'party_admin_other_party');
    perform tst.eq(tst.balance(payer), 1700::bigint, 'other party: balance unchanged');

    -- super_admin_any_party
    perform tst.eq(exists (select 1 from wallet.party_admins where eid = e2), false, 'e2 has no party admins');
    j := public.wallet_svc_admin_receive(sup, v_kid, 3, wid, 0, 200, 'p17-s1', ts, e2);
    perform tst.approved(j, false, 'super_admin_any_party');
    perform tst.eq((select eid from wallet.admin_receipts where id = (j->>'receipt_id')::uuid), e2, 'super receipt eid = e2');
    perform tst.eq(tst.balance(payer), 1500::bigint, 'payer -200');

    -- user_refused
    perform tst.code(public.wallet_svc_admin_receive(usr, v_kid, 4, wid, 0, 100, 'p17-u1', ts, e1), 'NOT_ADMIN', 'user_refused');

    -- closed_party_refused (party admin of e3, and a super admin; unknown party too)
    insert into wallet.party_admins (eid, user_id, added_by) values (e3, pa2, sup);
    perform tst.code(public.wallet_svc_admin_receive(pa2, v_kid, 4, wid, 0, 100, 'p17-c1', ts, e3), 'PARTY_CLOSED',
                     'closed_party_refused');
    perform tst.code(public.wallet_svc_admin_receive(sup, v_kid, 4, wid, 0, 100, 'p17-c1', ts, e3), 'PARTY_CLOSED',
                     'closed party refused for super admin');
    perform tst.code(public.wallet_svc_admin_receive(sup, v_kid, 4, wid, 0, 100, 'p17-c1', ts, 999999), 'PARTY_CLOSED',
                     'unknown party refused');
    perform tst.code(public.wallet_svc_admin_receive(sup, v_kid, 4, wid, 0, 100, 'p17-c1', ts, null), 'BAD_REQUEST',
                     'no party');
    perform tst.eq(tst.balance(payer), 1500::bigint, 'refusals: balance unchanged');
    delete from wallet.party_admins where eid = e3;

    -- receive_replay_same_party
    j := public.wallet_svc_admin_receive(pa2, v_kid, 5, wid, 0, 400, 'p17-r1', ts, e1);
    perform tst.approved(j, false, 'pa2 receives 400');
    j := public.wallet_svc_admin_receive(pa2, v_kid, 5, wid, 0, 400, 'p17-r1', ts, e1);
    perform tst.approved(j, true, 'receive_replay_same_party');
    perform tst.eq((select count(*) from wallet.admin_receipts where kid = v_kid and ctr = 5), 1::bigint, 'one receipt');
    perform tst.eq(tst.balance(payer), 1100::bigint, 'charged once');
    -- pa1 takes one more at e1 (pa1 total 300 + 100 = 400; pa2 400 + 50 = 450)
    perform tst.approved(public.wallet_svc_admin_receive(pa1, v_kid, 6, wid, 0, 100, 'p17-o3', ts, e1), false, 'pa1 100');
    perform tst.approved(public.wallet_svc_admin_receive(pa2, v_kid, 7, wid, 0, 50, 'p17-r2', ts, e1), false, 'pa2 50');

    -- replay_after_party_closed: the exact retry keeps its approval; a new receipt is refused
    update wallet.events set status = 'closed', closed_at = now() where eid = e1;
    j := public.wallet_svc_admin_receive(pa2, v_kid, 5, wid, 0, 400, 'p17-r1', ts, e1);
    perform tst.approved(j, true, 'replay_after_party_closed');
    perform tst.code(public.wallet_svc_admin_receive(pa2, v_kid, 8, wid, 0, 10, 'p17-r3', ts, e1), 'PARTY_CLOSED',
                     'new receipt at a closed party');
    perform tst.eq(tst.balance(payer), 950::bigint, 'closed party: nothing charged');
    update wallet.events set status = 'open', closed_at = null where eid = e1;

    -- party admin replay lookup finds its own receipt
    j := public.wallet_svc_admin_find_replay(pa2, v_kid, 5, 'p17-r1', 400);
    perform tst.ok(j, 'party admin find_replay');
    perform tst.eq(j->>'status', 'APPROVED', 'find_replay: approved');
    perform tst.eq((j->>'found')::boolean, true, 'find_replay: found');
    perform tst.eq(public.wallet_svc_admin_find_replay(pa1, v_kid, 5, 'p17-r1', 400)->>'status', 'CODE_USED',
                   'find_replay: another admin''s receipt is CODE_USED');
    perform tst.code(public.wallet_svc_admin_find_replay(usr, v_kid, 5, 'p17-r1', 400), 'NOT_ADMIN', 'find_replay: user');

    -- party admin receipts list: its own rows, with the party
    j := public.wallet_svc_admin_receipts(pa2);
    perform tst.ok(j, 'party admin receipts');
    perform tst.eq(jsonb_array_length(j->'receipts'), 2, 'pa2 has two receipts');
    perform tst.eq((select count(*) from jsonb_array_elements(j->'receipts') x
                     where (x->>'eid')::int = e1 and x->>'party_name' = 'T17 ONE'), 2::bigint, 'rows carry eid and party name');
    perform tst.eq((select count(*) from jsonb_array_elements(j->'receipts') x
                     where x->>'order_id' in ('p17-r1', 'p17-r2')), 2::bigint, 'only pa2''s own receipts');
    perform tst.code(public.wallet_svc_admin_receipts(usr), 'NOT_ADMIN', 'receipts: user');
    j := public.wallet_svc_admin_receipts(sup);
    perform tst.eq((select (x->>'eid')::int from jsonb_array_elements(j->'receipts') x where x->>'order_id' = 'p17-s1'), e2,
                   'super admin receipts carry eid');

    -- wallet_role_values
    perform tst.eq(pg_temp.as_user(usr, 'select to_jsonb(public.wallet_role())'), '"user"'::jsonb, 'wallet_role user');
    perform tst.eq(pg_temp.as_user(pa1, 'select to_jsonb(public.wallet_role())'), '"admin"'::jsonb, 'wallet_role party admin');
    perform tst.eq(pg_temp.as_user(sup, 'select to_jsonb(public.wallet_role())'), '"super_admin"'::jsonb,
                   'wallet_role super admin');

    -- overview_scoping: party admin sees only e1, with both e1 admins and their totals
    j := pg_temp.as_user(pa1, 'select public.organizer_overview()');
    perform tst.ok(j, 'overview as pa1');
    perform tst.eq(j->>'role', 'admin', 'overview role admin');
    perform tst.eq(jsonb_array_length(j->'parties'), 1, 'pa1 sees one party');
    p := j->'parties'->0;
    perform tst.eq((p->>'eid')::int, e1, 'pa1 party is e1');
    perform tst.eq(p->>'event_ref', 't17-one', 'event_ref');
    perform tst.eq(p->>'name', 'T17 ONE', 'party name');
    perform tst.eq(p->>'status', 'open', 'party status');
    perform tst.eq(p ? 'starts_at', true, 'starts_at present');
    perform tst.eq((p->>'total')::bigint, 850::bigint, 'e1 total 300 + 400 + 100 + 50');
    perform tst.eq(jsonb_array_length(p->'admins'), 2, 'e1 has both admins');
    perform tst.eq((p->'admins'->0->>'user_id')::uuid, pa2, 'pa2 first (450)');
    perform tst.eq((p->'admins'->0->>'total')::bigint, 450::bigint, 'pa2 total');
    perform tst.eq((p->'admins'->0->>'receipts')::int, 2, 'pa2 receipts');
    perform tst.eq(p->'admins'->0->>'email', 'pa2.17@test', 'pa2 email');
    perform tst.eq(p->'admins'->0 ? 'last_at', true, 'last_at present');
    perform tst.eq(p->'admins'->0 ? 'name', true, 'name key present');
    perform tst.eq((p->'admins'->1->>'user_id')::uuid, pa1, 'pa1 second (400)');
    perform tst.eq((p->'admins'->1->>'total')::bigint, 400::bigint, 'pa1 total');
    perform tst.eq((p->'admins'->1->>'receipts')::int, 2, 'pa1 receipts');

    -- super admin sees every event; e2 lists the super admin who took a payment there
    j := pg_temp.as_user(sup, 'select public.organizer_overview()');
    perform tst.ok(j, 'overview as super');
    perform tst.eq(j->>'role', 'super_admin', 'overview role super_admin');
    perform tst.eq(jsonb_array_length(j->'parties')::bigint, (select count(*) from wallet.events), 'super sees all events');
    perform tst.eq((select string_agg(x->>'eid', ',' order by o) from jsonb_array_elements(j->'parties') with ordinality t(x, o)),
                   (select string_agg(eid::text, ',' order by starts_at, eid) from wallet.events), 'parties by starts_at');
    p := (select x from jsonb_array_elements(j->'parties') x where (x->>'eid')::int = e2);
    perform tst.eq((p->>'total')::bigint, 200::bigint, 'e2 total');
    perform tst.eq(jsonb_array_length(p->'admins'), 1, 'e2: one admin (the super admin who took payments)');
    perform tst.eq((p->'admins'->0->>'user_id')::uuid, sup, 'e2 admin is super');
    p := (select x from jsonb_array_elements(j->'parties') x where (x->>'eid')::int = e3);
    perform tst.eq((p->>'total')::bigint, 0::bigint, 'e3 total 0');
    perform tst.eq(p->'admins', '[]'::jsonb, 'e3 no admins');

    -- overview_user_refused
    perform tst.code(pg_temp.as_user(usr, 'select public.organizer_overview()'), 'NOT_ADMIN', 'overview_user_refused');

    -- party_admin_set
    n_log := (select count(*) from wallet.admin_role_log);
    perform tst.code(pg_temp.as_user(sup, format('select public.party_admin_set(%s, %L, true)', e2, 'nobody17@test')),
                     'NO_SUCH_USER', 'set_unknown_email');
    perform tst.code(pg_temp.as_user(pa1, format('select public.party_admin_set(%s, %L, true)', e1, 'user17@test')),
                     'NOT_ADMIN', 'set_by_admin');
    perform tst.code(pg_temp.as_user(usr, format('select public.party_admin_set(%s, %L, true)', e1, 'user17@test')),
                     'NOT_ADMIN', 'set by user');
    perform tst.code(pg_temp.as_user(sup, format('select public.party_admin_set(%s, %L, true)', 999999, 'user17@test')),
                     'NOT_FOUND', 'set: unknown party');
    perform tst.eq((select count(*) from wallet.admin_role_log), n_log, 'refusals not logged');

    j := pg_temp.as_user(sup, format('select public.party_admin_set(%s, %L, true)', e2, 'new.admin17@TEST'));
    perform tst.ok(j, 'add by email (case-insensitive)');
    perform tst.eq(wallet_private.is_party_admin(newb, e2), true, 'newb added to e2');
    perform tst.eq(pg_temp.as_user(newb, 'select to_jsonb(public.wallet_role())'), '"admin"'::jsonb, 'newb role admin');
    perform tst.eq((select added_by from wallet.party_admins where eid = e2 and user_id = newb), sup, 'added_by');
    j := pg_temp.as_user(newb, 'select public.organizer_overview()');
    perform tst.eq(jsonb_array_length(j->'parties'), 1, 'newb sees one party');
    perform tst.eq(jsonb_array_length(j->'parties'->0->'admins'), 2, 'e2: newb (0) and super (200)');
    perform tst.eq((j->'parties'->0->'admins'->1->>'total')::bigint, 0::bigint, 'newb total 0 listed last');
    perform tst.ok(pg_temp.as_user(sup, format('select public.party_admin_set(%s, %L, true)', e2, 'new.admin17@test')),
                   'add again (no-op)');
    perform tst.ok(pg_temp.as_user(sup, format('select public.party_admin_set(%s, %L, false)', e2, 'new.admin17@test')),
                   'remove');
    perform tst.eq(wallet_private.is_party_admin(newb, e2), false, 'newb removed');
    perform tst.eq(pg_temp.as_user(newb, 'select to_jsonb(public.wallet_role())'), '"user"'::jsonb, 'newb back to user');
    perform tst.eq((select string_agg(action, ',' order by id) from wallet.admin_role_log where target = newb),
                   'party_add,party_remove', 'add + remove logged once each');
    perform tst.eq((select actor from wallet.admin_role_log where target = newb order by id desc limit 1), sup, 'log actor');

    -- receipts with a party: n_rcpt sanity
    n_rcpt := (select count(*) from wallet.admin_receipts where eid in (e1, e2));
    perform tst.eq(n_rcpt, 5::bigint, 'five party receipts');

    -- wallet off for the caller: role RPCs decline
    perform tst.cfg('wallet_enabled', 'false');
    perform tst.code(pg_temp.as_user(pa1, 'select public.organizer_overview()'), 'WALLET_DISABLED', 'overview: wallet off');
    perform tst.eq(pg_temp.as_user(pa1, 'select to_jsonb(public.wallet_role())'), '"user"'::jsonb, 'role: wallet off');
end;
$$;
