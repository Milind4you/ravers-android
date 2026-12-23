-- Who can do what at a party (202612230038): super admin, organizer, member with editing on, member with
-- editing off, somebody from another party, a stranger and a signed-out caller. Run by run.sh.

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

create function pg_temp.party(p_id text, p_name text default 'T38 PARTY') returns jsonb language sql as $$
    select jsonb_build_object(
        'id', p_id, 'name', p_name, 'venue', 'Hall', 'city', 'Pune', 'address', '1 Test Road',
        'starts_at', date_trunc('minute', now() + interval '10 days'),
        'ends_at', date_trunc('minute', now() + interval '10 days 7 hours'),
        'genres', jsonb_build_array('Techno'), 'about', 'About.', 'about_title', 'ROOM', 'poster_path', p_id || '/poster.jpg',
        'lineup', jsonb_build_array(jsonb_build_object('time', '21:00', 'artist', 'ARTIST', 'is_headline', true)),
        'passes', jsonb_build_array(jsonb_build_object('id', 'ga', 'name', 'General', 'price', 500, 'capacity', 10,
                                                       'perks', jsonb_build_array('Floor'), 'zone_id', 'floor')),
        'venue_plan', '{"min_x": -10, "max_x": 10, "min_z": -5, "max_z": 20,
                        "stage": {"x0": -5, "z0": -4, "x1": 5, "z1": 0},
                        "zones": [{"id": "floor", "name": "FLOOR", "color": "#5CE1E6",
                                   "area": {"x0": -8, "z0": 2, "x1": 8, "z1": 12}, "elevation": 0, "capacity": 200,
                                   "view": "Centre", "entry": "Gate A", "includes": ["Bars"], "crowd_density": 1.5}],
                        "landmarks": [{"label": "BAR", "x": -9, "z": 6}], "default_zone": "floor"}'::jsonb);
$$;
create function pg_temp.save(p_user uuid, p_id text, p_name text) returns jsonb language sql as
$$ select pg_temp.as_user(p_user, format('select public.party_save(%L::jsonb)', pg_temp.party(p_id, p_name)::text)) $$;
create function pg_temp.status(p_user uuid, p_id text, p_status text) returns jsonb language sql as
$$ select pg_temp.as_user(p_user, format('select public.party_set_status(%L, %L)', p_id, p_status)) $$;
create function pg_temp.sales(p_user uuid, p_eid int) returns jsonb language sql as
$$ select pg_temp.as_user(p_user, format('select public.party_sales(%L)', p_eid)) $$;
create function pg_temp.team(p_user uuid, p_eid int, p_email text, p_add boolean) returns jsonb language sql as
$$ select pg_temp.as_user(p_user, format('select public.party_admin_set(%L, %L, %L)', p_eid, p_email, p_add)) $$;
create function pg_temp.sw(p_user uuid, p_eid int, p_who uuid, p_on boolean) returns jsonb language sql as
$$ select pg_temp.as_user(p_user, format('select public.party_member_edit_set(%L, %L, %L)', p_eid, p_who, p_on)) $$;
create function pg_temp.door(p_user uuid, p_eid int) returns jsonb language sql as
$$ select pg_temp.as_user(p_user, format('select public.party_check_in_stats(%L)', p_eid)) $$;
-- The caller's own view of a party, and of one member of it.
create function pg_temp.view(p_user uuid, p_eid int) returns jsonb language sql as
$$ select x from jsonb_array_elements(pg_temp.as_user(p_user, 'select public.organizer_overview()')->'parties') x
    where (x->>'eid')::int = p_eid $$;
create function pg_temp.member(p_user uuid, p_eid int, p_who uuid) returns jsonb language sql as
$$ select a from jsonb_array_elements(pg_temp.view(p_user, p_eid)->'admins') a where (a->>'user_id')::uuid = p_who $$;
-- Drafts and posters the user can reach through RLS.
create function pg_temp.sees(p_user uuid, p_id text) returns bigint language sql as
$$ select pg_temp.as_user(p_user, format('select to_jsonb(count(*)) from public.parties where id = %L', p_id))::bigint $$;
create function pg_temp.poster(p_user uuid, p_id text) returns boolean language plpgsql as $$
begin
    perform pg_temp.as_user(p_user, format(
        $q$ with i as (insert into storage.objects (bucket_id, name) values ('party-posters', %L) returning 1) select to_jsonb(count(*)) from i $q$,
        p_id || '/' || gen_random_uuid() || '.jpg'));
    return true;
exception when insufficient_privilege then
    execute 'reset role';
    perform set_config('request.jwt.claim.sub', '', false);
    return false;
end;
$$;

do $$
declare f text;
begin
    foreach f in array array['wallet_private.is_party_organizer(uuid, integer)', 'wallet_private.can_manage_team(uuid, integer)',
                             'wallet_private.can_edit_party(uuid, text)'] loop
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), false, f || ': not authenticated');
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, f || ': not anon');
    end loop;
    foreach f in array array['public.party_member_edit_set(integer, uuid, boolean)', 'public.party_admin_set(integer, text, boolean)',
                             'public.party_sales(integer)', 'public.organizer_overview()'] loop
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), true, f || ': authenticated');
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, f || ': not anon');
        perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), false, f || ': not service_role');
        perform tst.eq((select prosecdef and 'search_path=""' = any(proconfig) from pg_proc where oid = f::regprocedure), true, f || ': definer, empty path');
    end loop;
end;
$$;

do $$
declare
    sup   uuid := tst.mk_user('00000038-0000-4000-8000-000000000001', 'sup@t38.test');
    org   uuid := tst.mk_user('00000038-0000-4000-8000-000000000002', 'org@t38.test');    -- made p-pass with a pass
    host  uuid := tst.mk_user('00000038-0000-4000-8000-000000000003', 'host@t38.test');   -- asked to host p-host
    m_on  uuid := tst.mk_user('00000038-0000-4000-8000-000000000004', 'on@t38.test');
    m_off uuid := tst.mk_user('00000038-0000-4000-8000-000000000005', 'off@t38.test');
    who   uuid := tst.mk_user('00000038-0000-4000-8000-000000000006', 'stranger@t38.test');
    extra uuid := tst.mk_user('00000038-0000-4000-8000-000000000007', 'extra@t38.test');
    e_pass int; e_host int; e_sup int;
    j jsonb; u uuid; v_log bigint; n int;
begin
    perform tst.cfg('wallet_enabled', 'true');
    insert into wallet.admins (user_id) values (sup);

    -- Three parties: made with a pass, asked for through Host a Party, and made by a super admin.
    perform tst.ok(pg_temp.as_user(sup, $q$ select public.party_pass_set('org@t38.test', true) $q$), 'give a pass');
    perform tst.ok(pg_temp.as_user(org, format('select public.party_save(%L::jsonb)', (pg_temp.party('p-pass') || '{"is_new": true}')::text)), 'organizer makes the party');
    select eid into strict e_pass from wallet.events where event_ref = 'p-pass';
    perform tst.ok(pg_temp.save(org, 'p-pass', 'EDITED DRAFT'), 'the organizer edits their own draft');
    perform tst.ok(pg_temp.status(org, 'p-pass', 'published'), 'the organizer publishes');

    perform tst.ok(pg_temp.as_user(sup, format('select public.party_save(%L::jsonb)', (pg_temp.party('p-host') || '{"is_new": true}')::text)), 'super admin makes p-host');
    insert into public.host_party_requests (user_id, host_name, email, phone, party_name, description, category, city, venue,
                                            address, starts_at, ends_at, tiers, status, party_id)
    values (host, 'H', 'contact@else.test', '+919999999999', 'T38', 'd', 'House', 'Pune', 'Hall', '1 Road',
            now() + interval '10 days', now() + interval '11 days', '[]', 'approved', 'p-host');
    perform tst.ok(pg_temp.status(sup, 'p-host', 'published'), 'publish p-host');
    select eid into strict e_host from wallet.events where event_ref = 'p-host';
    perform tst.eq(exists (select 1 from wallet.party_admins where eid = e_host and user_id = host), true, 'publishing puts the host on the team');
    perform tst.eq((select can_edit from wallet.party_admins where eid = e_host and user_id = host), false, 'the organizer needs no switch');

    perform tst.ok(pg_temp.as_user(sup, format('select public.party_save(%L::jsonb)', (pg_temp.party('p-sup') || '{"is_new": true}')::text)), 'super admin makes p-sup');
    perform tst.ok(pg_temp.status(sup, 'p-sup', 'published'), 'publish p-sup');
    select eid into strict e_sup from wallet.events where event_ref = 'p-sup';

    -- The organizer builds the team. New members start with editing off.
    perform tst.ok(pg_temp.team(org, e_pass, 'on@t38.test', true), 'organizer adds a member');
    perform tst.ok(pg_temp.team(org, e_pass, 'off@t38.test', true), 'organizer adds another');
    perform tst.eq((select bool_or(can_edit) from wallet.party_admins where eid = e_pass), false, 'editing starts off');
    perform tst.code(pg_temp.save(m_on, 'p-pass', 'X'), 'NOT_ADMIN', 'before the switch: no edit');

    -- The switch: on, on again, off, on. Only real changes are logged.
    select count(*) into v_log from wallet.admin_role_log where action in ('edit_give', 'edit_revoke');
    j := pg_temp.sw(org, e_pass, m_on, true);
    perform tst.ok(j, 'organizer turns editing on');
    perform tst.eq(j->>'can_edit', 'true', 'the answer says on');
    perform tst.ok(pg_temp.sw(org, e_pass, m_on, true), 'on twice');
    perform tst.eq((select count(*) from wallet.admin_role_log where action in ('edit_give', 'edit_revoke')), v_log + 1, 'logged once');
    j := pg_temp.sw(sup, e_pass, m_on, false);
    perform tst.eq(j->>'can_edit', 'false', 'super admin turns it off');
    perform tst.code(pg_temp.save(m_on, 'p-pass', 'X'), 'NOT_ADMIN', 'off again: no edit');
    perform tst.ok(pg_temp.sw(sup, e_pass, m_on, true), 'super admin turns it on');
    perform tst.eq((select count(*) from wallet.admin_role_log where action in ('edit_give', 'edit_revoke')), v_log + 3, 'three changes logged');

    -- Everyone on the team works the door and takes payments.
    foreach u in array array[sup, org, m_on, m_off] loop
        perform tst.ok(pg_temp.door(u, e_pass), 'check in');
        perform tst.eq(wallet_private.is_party_admin(u, e_pass), true, 'take payments');
        perform tst.eq(pg_temp.view(u, e_pass) is not null, true, 'sees the party');
    end loop;

    -- Edit, publish, sales, posters: super admin, organizer, member with editing on.
    foreach u in array array[sup, org, m_on] loop
        perform tst.ok(pg_temp.save(u, 'p-pass', 'BY EDITOR'), 'saves');
        perform tst.ok(pg_temp.status(u, 'p-pass', 'draft'), 'unpublishes');
        perform tst.eq(pg_temp.sees(u, 'p-pass'), 1::bigint, 'sees the draft');
        perform tst.ok(pg_temp.status(u, 'p-pass', 'published'), 'publishes');
        perform tst.ok(pg_temp.sales(u, e_pass), 'sees sales');
        perform tst.eq(pg_temp.poster(u, 'p-pass'), true, 'changes the poster');
        perform tst.eq(pg_temp.view(u, e_pass)->>'can_edit', 'true', 'told they can edit');
    end loop;
    -- Everyone else is refused, and nothing changes.
    perform tst.ok(pg_temp.status(sup, 'p-pass', 'draft'), 'a draft for the refusals');
    foreach u in array array[m_off, host, who, null] loop
        perform tst.code(pg_temp.save(u, 'p-pass', 'HACKED'), 'NOT_ADMIN', 'save refused');
        perform tst.code(pg_temp.status(u, 'p-pass', 'published'), 'NOT_ADMIN', 'publish refused');
        perform tst.eq(pg_temp.sees(u, 'p-pass'), 0::bigint, 'draft hidden');
        perform tst.eq((pg_temp.sales(u, e_pass)->>'ok')::boolean, false, 'sales refused');
        perform tst.eq(pg_temp.poster(u, 'p-pass'), false, 'poster refused');
    end loop;
    perform tst.code(pg_temp.sales(m_off, e_pass), 'NOT_ADMIN', 'sales: member with editing off');
    perform tst.eq((select name || status from public.parties where id = 'p-pass'), 'BY EDITORdraft', 'nothing changed');
    perform tst.ok(pg_temp.status(sup, 'p-pass', 'published'), 'back on');

    -- An editor of one party can't touch another.
    perform tst.code(pg_temp.save(m_on, 'p-host', 'X'), 'NOT_ADMIN', 'another party: save');
    perform tst.code(pg_temp.save(org, 'p-host', 'X'), 'NOT_ADMIN', 'another party: organizer');
    perform tst.code(pg_temp.sales(org, e_host), 'NOT_ADMIN', 'another party: sales');
    perform tst.code(pg_temp.team(org, e_host, 'extra@t38.test', true), 'NOT_ADMIN', 'another party: team');
    perform tst.code(pg_temp.sw(org, e_host, host, true), 'NOT_ADMIN', 'another party: switch');

    -- The team and the switch: super admin and organizer only.
    foreach u in array array[m_on, m_off, host, who] loop
        perform tst.code(pg_temp.team(u, e_pass, 'extra@t38.test', true), 'NOT_ADMIN', 'add refused');
        perform tst.code(pg_temp.team(u, e_pass, 'off@t38.test', false), 'NOT_ADMIN', 'remove refused');
        perform tst.code(pg_temp.team(u, e_pass, 'org@t38.test', false), 'NOT_ADMIN', 'removing the organizer refused');
        perform tst.code(pg_temp.sw(u, e_pass, m_off, true), 'NOT_ADMIN', 'switch refused');
        perform tst.code(pg_temp.sw(u, e_pass, u, true), 'NOT_ADMIN', 'own switch refused');
    end loop;
    perform tst.eq((pg_temp.sw(null, e_pass, m_off, true)->>'ok')::boolean, false, 'signed out: switch refused');
    perform tst.eq((pg_temp.team(null, e_pass, 'extra@t38.test', true)->>'ok')::boolean, false, 'signed out: team refused');
    perform tst.eq((select count(*) from wallet.party_admins where eid = e_pass and not can_edit), 2::bigint, 'only one switch is on');

    -- Odd switches.
    perform tst.code(pg_temp.sw(org, e_pass, org, false), 'BAD_REQUEST', 'the organizer has no switch');
    perform tst.code(pg_temp.sw(sup, e_pass, org, false), 'BAD_REQUEST', 'not even for a super admin');
    perform tst.code(pg_temp.sw(org, e_pass, who, true), 'NOT_FOUND', 'somebody who is not on the team');
    perform tst.code(pg_temp.sw(org, e_pass, m_on, null), 'BAD_REQUEST', 'no value');
    perform tst.code(pg_temp.sw(sup, null, m_on, true), 'BAD_REQUEST', 'no party');
    perform tst.code(pg_temp.sw(sup, 999999, m_on, true), 'NOT_FOUND', 'unknown party');

    -- What the overview says about each person.
    perform tst.eq(pg_temp.view(sup, e_pass)->>'can_manage', 'true', 'super admin manages');
    perform tst.eq(pg_temp.view(org, e_pass)->>'can_manage', 'true', 'organizer manages');
    perform tst.eq(pg_temp.view(m_on, e_pass)->>'can_manage', 'false', 'editor does not manage');
    perform tst.eq(pg_temp.view(m_off, e_pass)->>'can_manage', 'false', 'member does not manage');
    perform tst.eq(pg_temp.view(m_off, e_pass)->>'can_edit', 'false', 'member can not edit');
    j := pg_temp.member(m_off, e_pass, org);
    perform tst.eq(concat(j->>'is_organizer', j->>'can_edit', j->>'is_party_admin'), 'truetruetrue', 'the organizer row');
    j := pg_temp.member(m_off, e_pass, m_on);
    perform tst.eq(concat(j->>'is_organizer', j->>'can_edit'), 'falsetrue', 'the editor row');
    j := pg_temp.member(m_off, e_pass, m_off);
    perform tst.eq(concat(j->>'is_organizer', j->>'can_edit'), 'falsefalse', 'the member row');
    perform tst.eq((pg_temp.member(sup, e_host, host)->>'is_organizer')::boolean, true, 'the host is the organizer of p-host');
    perform tst.eq(jsonb_array_length(pg_temp.view(sup, e_sup)->'admins'), 0, 'p-sup has nobody');

    -- Cancelling stays with super admins.
    foreach u in array array[org, m_on, m_off] loop
        perform tst.code(pg_temp.status(u, 'p-pass', 'cancelled'), 'NOT_ADMIN', 'cancel refused');
        perform tst.eq((pg_temp.as_user(u, $q$ select public.party_delete('p-pass') $q$)->>'ok')::boolean, false, 'delete refused');
    end loop;

    -- Removed and added again: editing starts off.
    perform tst.ok(pg_temp.team(org, e_pass, 'on@t38.test', false), 'organizer removes a member');
    perform tst.code(pg_temp.save(m_on, 'p-pass', 'X'), 'NOT_ADMIN', 'removed: no edit');
    perform tst.code(pg_temp.sw(org, e_pass, m_on, true), 'NOT_FOUND', 'removed: no switch');
    perform tst.ok(pg_temp.team(org, e_pass, 'on@t38.test', true), 'added again');
    perform tst.eq((select can_edit from wallet.party_admins where eid = e_pass and user_id = m_on), false, 'off again');

    -- The organizer can't remove themself; a super admin can remove them.
    perform tst.code(pg_temp.team(org, e_pass, 'org@t38.test', false), 'NOT_ADMIN', 'organizer removes themself: refused');
    perform tst.ok(pg_temp.team(sup, e_pass, 'org@t38.test', false), 'super admin removes the organizer');
    perform tst.code(pg_temp.save(org, 'p-pass', 'X'), 'NOT_ADMIN', 'a removed organizer can not edit');
    perform tst.code(pg_temp.team(org, e_pass, 'extra@t38.test', true), 'NOT_ADMIN', 'nor manage the team');
    perform tst.eq(wallet_private.is_party_organizer(org, e_pass), false, 'no longer the organizer');

    -- A party without an organizer: super admins set the switches. The limit of 4 holds.
    for n in 1..4 loop
        perform tst.mk_user(('00000038-0000-4000-8000-0000000001' || lpad(n::text, 2, '0'))::uuid, 'm' || n || '@t38.test');
        perform tst.ok(pg_temp.team(sup, e_sup, 'm' || n || '@t38.test', true), 'team of p-sup');
    end loop;
    perform tst.ok(pg_temp.sw(sup, e_sup, '00000038-0000-4000-8000-000000000101', true), 'super admin gives edit at p-sup');
    perform tst.ok(pg_temp.save('00000038-0000-4000-8000-000000000101', 'p-sup', 'BY M1'), 'they can edit p-sup');
    perform tst.code(pg_temp.team(sup, e_sup, 'extra@t38.test', true), 'TOO_MANY_RECEIVERS', 'the limit still holds');
    perform tst.code(pg_temp.team(sup, e_sup, 'nobody@t38.test', true), 'NO_SUCH_USER', 'unknown email');
end;
$$;
