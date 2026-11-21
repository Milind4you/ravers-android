-- Editable parties (202611210010; docs/superpowers/specs/2026-11-21-editable-parties-design.md):
-- public.parties, party_save / party_set_status (super admins only), publish keeps wallet.events and
-- wallet.catalog_prices in step, the sold-pass lock, party_pass_remaining, RLS on drafts, the seed and the
-- party-posters Storage helper.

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

-- Counts parties with id p_id visible to p_role (anon / authenticated as p_user) through RLS.
create function pg_temp.visible(p_role text, p_user uuid, p_id text) returns bigint language plpgsql as $$
declare n bigint;
begin
    perform set_config('request.jwt.claim.sub', coalesce(p_user::text, ''), false);
    execute format('set role %I', p_role);
    select count(*) into n from public.parties where id = p_id;
    execute 'reset role';
    perform set_config('request.jwt.claim.sub', '', false);
    return n;
end;
$$;

create function pg_temp.save(p_user uuid, p jsonb) returns jsonb language sql as $$
    select pg_temp.as_user(p_user, format('select public.party_save(%L::jsonb)', p::text));
$$;

create function pg_temp.set_status(p_user uuid, p_id text, p_status text) returns jsonb language sql as $$
    select pg_temp.as_user(p_user, format('select public.party_set_status(%L, %L)', p_id, p_status));
$$;

create function pg_temp.remaining() returns jsonb language plpgsql as $$
declare j jsonb;
begin
    execute 'set role anon';
    select public.party_pass_remaining() into j;
    execute 'reset role';
    return j;
end;
$$;

-- A valid party: two passes in a two-zone room.
create function pg_temp.party(p_id text) returns jsonb language sql as $$
    select jsonb_build_object(
        'id', p_id, 'name', 'T20 PARTY', 'venue', 'Hall 20', 'city', 'Pune', 'address', '1 Test Road',
        'starts_at', date_trunc('minute', now() + interval '10 days'),
        'ends_at', date_trunc('minute', now() + interval '10 days 7 hours'),
        'genres', jsonb_build_array('Techno'), 'about', 'About the room.', 'about_title', 'THE ROOM',
        'poster_path', p_id || '/poster.jpg',
        'lineup', jsonb_build_array(jsonb_build_object('time', '21:00', 'artist', 'ARTIST', 'is_headline', true)),
        'passes', jsonb_build_array(
            jsonb_build_object('id', 'ga', 'name', 'General', 'price', 500, 'capacity', 10,
                               'perks', jsonb_build_array('Floor'), 'zone_id', 'floor'),
            jsonb_build_object('id', 'vip', 'name', 'VIP', 'price', 1500, 'capacity', 5,
                               'perks', jsonb_build_array('Deck', 'Bar'), 'zone_id', 'deck')),
        'venue_plan', '{"min_x": -10, "max_x": 10, "min_z": -5, "max_z": 20,
                        "stage": {"x0": -5, "z0": -4, "x1": 5, "z1": 0},
                        "zones": [{"id": "floor", "name": "FLOOR", "color": "#5CE1E6",
                                   "area": {"x0": -8, "z0": 2, "x1": 8, "z1": 12}, "elevation": 0, "capacity": 200,
                                   "view": "Centre", "entry": "Gate A", "includes": ["Bars"], "crowd_density": 1.5},
                                  {"id": "deck", "name": "DECK", "color": "#FFC34D",
                                   "area": {"x0": -4, "z0": 14, "x1": 4, "z1": 18}, "elevation": 2, "capacity": 40,
                                   "view": "Above", "entry": "Gate B", "includes": ["Bar"]}],
                        "landmarks": [{"label": "BAR", "x": -9, "z": 6}],
                        "default_zone": "floor"}'::jsonb);
$$;

create function pg_temp.mk_ticket(p_user uuid, p_event text, p_tier text, p_price int, p_qty int, p_pay text,
                                  p_age interval default '0'::interval)
returns uuid language sql as $$
    insert into public.tickets (user_id, event_id, event, tier, quantity, total, payment_status, status, booked_at)
    values (p_user, p_event, jsonb_build_object('id', p_event, 'name', upper(p_event)),
            jsonb_build_object('id', p_tier, 'name', p_tier, 'price', p_price), p_qty, p_price * p_qty,
            p_pay, case p_pay when 'paid' then 'Confirmed' else 'Pending' end, now() - p_age)
    returning id;
$$;

-- Asserts a BAD_REQUEST / PASS_SOLD result naming p_field.
create function pg_temp.field(p_res jsonb, p_code text, p_field text, p_msg text) returns void language plpgsql as $$
begin
    perform tst.code(p_res, p_code, p_msg);
    if (p_res->>'field') is distinct from p_field then
        raise exception 'ASSERT FAILED: % expected field %, got %', p_msg, p_field, p_res;
    end if;
end;
$$;

-- ---------------------------------------------------------------- schema, privileges
do $$
declare
    f text;
begin
    perform tst.eq(to_regclass('public.parties') is not null, true, 'parties exists');
    perform tst.eq((select relrowsecurity from pg_class where oid = 'public.parties'::regclass), true, 'parties RLS on');
    foreach f in array array['anon', 'authenticated'] loop
        perform tst.eq(has_table_privilege(f, 'public.parties', 'SELECT'), true, f || ' selects parties');
        perform tst.eq(has_table_privilege(f, 'public.parties', 'INSERT') or has_table_privilege(f, 'public.parties', 'UPDATE')
                       or has_table_privilege(f, 'public.parties', 'DELETE') or has_table_privilege(f, 'public.parties', 'TRUNCATE'),
                       false, f || ' cannot write parties');
    end loop;
    perform tst.eq(exists (select 1 from information_schema.columns
                            where table_schema = 'public' and table_name = 'parties' and column_name = 'poster_path'),
                   true, 'parties.poster_path');

    foreach f in array array['public.party_save(jsonb)', 'public.party_set_status(text, text)',
                             'public.party_pass_remaining()', 'public.is_party_editor()',
                             'wallet_private.pass_sold(text, text)'] loop
        perform tst.eq((select prosecdef from pg_proc where oid = f::regprocedure), true, f || ' security definer');
        perform tst.eq((select 'search_path=""' = any(proconfig) from pg_proc where oid = f::regprocedure), true, f || ' search_path');
    end loop;
    foreach f in array array['public.party_save(jsonb)', 'public.party_set_status(text, text)', 'public.is_party_editor()'] loop
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), true, 'authenticated executes ' || f);
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, 'anon cannot execute ' || f);
    end loop;
    perform tst.eq(has_function_privilege('anon', 'public.party_pass_remaining()', 'EXECUTE'), true, 'anon executes party_pass_remaining');
    perform tst.eq(has_function_privilege('authenticated', 'public.party_pass_remaining()', 'EXECUTE'), true,
                   'authenticated executes party_pass_remaining');
    perform tst.eq(has_function_privilege('authenticated', 'wallet_private.pass_sold(text, text)', 'EXECUTE'), false,
                   'pass_sold: not authenticated');
    perform tst.eq(has_function_privilege('anon', 'wallet_private.pass_sold(text, text)', 'EXECUTE'), false, 'pass_sold: not anon');

    -- Storage: bucket and policies (the local stub has the same tables; Storage itself is not tested here).
    perform tst.eq((select public from storage.buckets where id = 'party-posters'), true, 'party-posters bucket is public');
    perform tst.eq((select file_size_limit from storage.buckets where id = 'party-posters'), 5242880::bigint, 'poster max 5 MB');
    perform tst.eq((select allowed_mime_types from storage.buckets where id = 'party-posters'),
                   array['image/jpeg', 'image/png', 'image/webp'], 'poster mime types');
    perform tst.eq((select count(*) from pg_policies where schemaname = 'storage' and tablename = 'objects'
                     and policyname like 'party\_posters\_%' and coalesce(qual, '') || coalesce(with_check, '') like '%is_party_editor%'
                     and coalesce(qual, with_check) like '%party-posters%'),
                   4::bigint, 'party-posters select/insert/update/delete policies call is_party_editor');
end;
$$;

-- ---------------------------------------------------------------- (f) the seed equals the old catalog
do $$
declare
    r record;
    n int;
begin
    select count(*) into n from public.parties
     where id in ('evt-void-frequency', 'evt-bassment-004', 'evt-bassment-005') and status = 'published';
    perform tst.eq(n, 3, 'seed: 3 published parties');

    for r in select * from (values
            ('evt-void-frequency', 'VOID FREQUENCY', 'Warehouse 7, Peenya Industrial Area', 'Bengaluru', 'bundled:party-1',
             '{Techno,Industrial}'::text[], 4, 'p1,p2,pit,deck', 799),
            ('evt-bassment-004', 'BASSMENT 004', 'The Bunker, Lower Parel', 'Mumbai', 'bundled:party-2',
             '{Drum & Bass,Bass}'::text[], 2, 'p1,pit,deck', 899),
            ('evt-bassment-005', 'BASSMENT 005', 'The Cellar, Okhla Phase III', 'Delhi', 'bundled:party-3',
             '{House}'::text[], 2, 'p1,pit,deck', 899)
        ) as t(id, name, venue, city, poster, genres, lineup_n, pass_ids, from_price)
    loop
        perform tst.eq((select p.name from public.parties p where p.id = r.id), r.name, 'seed name ' || r.id);
        perform tst.eq((select p.venue from public.parties p where p.id = r.id), r.venue, 'seed venue ' || r.id);
        perform tst.eq((select p.city from public.parties p where p.id = r.id), r.city, 'seed city ' || r.id);
        perform tst.eq((select p.poster_path from public.parties p where p.id = r.id), r.poster, 'seed poster ' || r.id);
        perform tst.eq((select p.genres from public.parties p where p.id = r.id), r.genres, 'seed genres ' || r.id);
        perform tst.eq((select jsonb_array_length(p.lineup) from public.parties p where p.id = r.id), r.lineup_n, 'seed lineup ' || r.id);
        perform tst.eq((select string_agg(x->>'id', ',' order by o) from public.parties p,
                               jsonb_array_elements(p.passes) with ordinality as a(x, o) where p.id = r.id),
                       r.pass_ids, 'seed pass ids ' || r.id);
        perform tst.eq((select min((x->>'price')::int) from public.parties p, jsonb_array_elements(p.passes) x where p.id = r.id),
                       r.from_price, 'seed from price ' || r.id);
        -- every pass price equals its catalog_prices row
        perform tst.eq((select count(*) from public.parties p cross join lateral jsonb_array_elements(p.passes) x
                         left join wallet.catalog_prices c on c.kind = 'pass' and c.ref = p.id || ':' || (x->>'id')
                        where p.id = r.id and c.price is distinct from (x->>'price')::bigint), 0::bigint,
                       'seed prices = catalog_prices ' || r.id);
        -- dates are the wallet.events row's, and the eid is the seeded one
        perform tst.eq((select count(*) from public.parties p join wallet.events e on e.event_ref = p.id
                         where p.id = r.id and e.starts_at = p.starts_at and e.ends_at = p.ends_at and e.name = p.name),
                       1::bigint, 'seed dates = wallet.events ' || r.id);
        -- the built-in warehouse plan, with the pass zones of venuePlanFor()
        perform tst.eq((select string_agg(z->>'id', ',' order by o) from public.parties p,
                               jsonb_array_elements(p.venue_plan->'zones') with ordinality as a(z, o) where p.id = r.id),
                       'pit,floor,deck', 'seed zones ' || r.id);
        perform tst.eq((select count(*) from public.parties p cross join lateral jsonb_array_elements(p.passes) x
                         where p.id = r.id and x->>'zone_id' is distinct from
                               case x->>'id' when 'pit' then 'pit' when 'deck' then 'deck' else 'floor' end),
                       0::bigint, 'seed pass zones ' || r.id);
        perform tst.eq(wallet_private.party_problem(to_jsonb(p.*)), null::jsonb, 'seed party passes validation ' || r.id)
          from public.parties p where p.id = r.id;
    end loop;
    perform tst.eq((select array_agg(e.event_ref order by e.eid) from wallet.events e
                     where e.event_ref in ('evt-void-frequency', 'evt-bassment-004', 'evt-bassment-005')),
                   array['evt-void-frequency', 'evt-bassment-004', 'evt-bassment-005'], 'seed eids in catalog order');
    perform tst.eq((select x from public.parties p cross join lateral jsonb_array_elements(p.passes) x
                     where p.id = 'evt-void-frequency' and x->>'id' = 'pit'),
                   '{"id": "pit", "name": "Front Pit", "perks": ["First 8 m from the stage, barrier access"], "price": 1299,
                     "zone_id": "pit", "capacity": 30}'::jsonb, 'seed VOID FREQUENCY pit pass');
    perform tst.eq((select about from public.parties where id = 'evt-void-frequency'),
                   'Raw industrial techno inside a working warehouse. One room, one system, zero phones on the floor. '
                   || 'Strict door, pass and ID only.', 'seed VOID FREQUENCY about');
    perform tst.eq((select lineup->3 from public.parties where id = 'evt-void-frequency'),
                   '{"time": "03:00", "artist": "ARKA b2b NULLPOINT", "is_headline": true}'::jsonb, 'seed headline slot');
end;
$$;

-- ---------------------------------------------------------------- save, publish, validation, sold lock, status
do $$
declare
    sup  uuid := '0000000f-0000-4000-8000-000000000001';  -- seeded owner: super admin
    usr  uuid := tst.mk_user('00000020-0000-4000-8000-000000000001', 'user20@test');
    pa   uuid := tst.mk_user('00000020-0000-4000-8000-000000000002', 'pa20@test');
    b1   uuid := tst.mk_user('00000020-0000-4000-8000-000000000003', 'buyer1.20@test');
    b2   uuid := tst.mk_user('00000020-0000-4000-8000-000000000004', 'buyer2.20@test');
    b3   uuid := tst.mk_user('00000020-0000-4000-8000-000000000005', 'buyer3.20@test');
    p    jsonb := pg_temp.party('t20-party');
    j    jsonb;
    v_eid int;
    eid5 int := (select e.eid from wallet.events e where e.event_ref = 'evt-bassment-005');
begin
    insert into wallet.party_admins (eid, user_id) values (eid5, pa);

    -- (a) only a super admin may save or change status
    perform tst.code(pg_temp.save(usr, p), 'NOT_ADMIN', 'user cannot save');
    perform tst.code(pg_temp.save(pa, p), 'NOT_ADMIN', 'party admin cannot save');
    perform tst.code(pg_temp.save(null, p), 'NOT_ADMIN', 'no caller cannot save');
    perform tst.code(pg_temp.set_status(usr, 'evt-bassment-005', 'draft'), 'NOT_ADMIN', 'user cannot change status');
    perform tst.code(pg_temp.set_status(pa, 'evt-bassment-005', 'cancelled'), 'NOT_ADMIN', 'party admin cannot change status');
    perform tst.eq(exists (select 1 from public.parties where id = 't20-party'), false, 'nothing saved by non-admins');
    perform tst.eq((select status from public.parties where id = 'evt-bassment-005'), 'published', 'status unchanged by non-admins');
    perform tst.eq((pg_temp.as_user(sup, 'select to_jsonb(public.is_party_editor())'))::boolean, true, 'super admin edits posters');
    perform tst.eq((pg_temp.as_user(usr, 'select to_jsonb(public.is_party_editor())'))::boolean, false, 'user does not');
    perform tst.eq((pg_temp.as_user(pa, 'select to_jsonb(public.is_party_editor())'))::boolean, false, 'party admin does not');
    perform tst.eq((pg_temp.as_user(null, 'select to_jsonb(public.is_party_editor())'))::boolean, false, 'no caller does not');

    -- (d) validation, each with its field
    perform pg_temp.field(pg_temp.save(sup, p || jsonb_build_object('ends_at', p->'starts_at')), 'BAD_REQUEST', 'ends_at',
                          'ends_at = starts_at');
    perform pg_temp.field(pg_temp.save(sup, p || jsonb_build_object('ends_at', (p->>'starts_at')::timestamptz - interval '1 hour')),
                          'BAD_REQUEST', 'ends_at', 'ends_at before starts_at');
    perform pg_temp.field(pg_temp.save(sup, jsonb_set(p, '{passes,0,price}', '0')), 'BAD_REQUEST', 'passes.price', 'price 0');
    perform pg_temp.field(pg_temp.save(sup, jsonb_set(p, '{passes,0,price}', '499.5')), 'BAD_REQUEST', 'passes.price',
                          'fractional price');
    perform pg_temp.field(pg_temp.save(sup, jsonb_set(p, '{passes,1,id}', '"ga"')), 'BAD_REQUEST', 'passes.id', 'duplicate pass id');
    perform pg_temp.field(pg_temp.save(sup, jsonb_set(p, '{passes,1,zone_id}', '"balcony"')), 'BAD_REQUEST', 'passes.zone_id',
                          'zone_id not in the plan');
    perform pg_temp.field(pg_temp.save(sup, jsonb_set(p, '{venue_plan,zones,1,area,z1}', '25')), 'BAD_REQUEST',
                          'venue_plan.zones.area', 'zone outside the room');
    perform pg_temp.field(pg_temp.save(sup, jsonb_set(p, '{venue_plan,default_zone}', '"nope"')), 'BAD_REQUEST',
                          'venue_plan.default_zone', 'default zone not in the plan');
    perform pg_temp.field(pg_temp.save(sup, jsonb_set(p, '{passes}', '[]')), 'BAD_REQUEST', 'passes', 'no passes');
    perform pg_temp.field(pg_temp.save(sup, p || '{"id": "Bad Id"}'), 'BAD_REQUEST', 'id', 'bad id');
    perform pg_temp.field(pg_temp.save(sup, p || '{"name": "  "}'), 'BAD_REQUEST', 'name', 'blank name');
    perform pg_temp.field(pg_temp.save(sup, p || '{"starts_at": "not a date"}'), 'BAD_REQUEST', 'starts_at', 'bad date');
    perform pg_temp.field(pg_temp.save(sup, p || '{"poster_path": "other-party/x.jpg"}'), 'BAD_REQUEST', 'poster_path',
                          'poster outside the party folder');
    perform pg_temp.field(pg_temp.save(sup, (p - 'venue_plan')), 'BAD_REQUEST', 'passes.zone_id', 'zone_id needs a plan');
    perform tst.eq(exists (select 1 from public.parties where id = 't20-party'), false, 'nothing saved by invalid requests');

    -- (b) a draft is invisible to anon and users (the super admin sees it) and has no payments side
    -- create and update are explicit: is_new creates, its absence updates an existing party
    perform pg_temp.field(pg_temp.save(sup, p), 'BAD_REQUEST', 'id', 'update of a party that does not exist');
    perform pg_temp.field(pg_temp.save(sup, pg_temp.party('evt-bassment-004') || '{"is_new": true}'), 'BAD_REQUEST', 'id',
                          'is_new on a seeded party id');
    perform tst.eq(tst.mk_event('t20-orphan') is not null, true, 'an event with no party');
    perform pg_temp.field(pg_temp.save(sup, pg_temp.party('t20-orphan') || '{"is_new": true}'), 'BAD_REQUEST', 'id',
                          'a new party cannot take over an existing wallet.events row');
    perform tst.eq(exists (select 1 from public.parties where id = 't20-orphan'), false, 'orphan event not adopted');
    j := pg_temp.save(sup, p || '{"is_new": true}');
    perform tst.ok(j, 'super admin saves a draft');
    perform tst.eq(j->>'id', 't20-party', 'save returns the id');
    perform tst.eq((select status from public.parties where id = 't20-party'), 'draft', 'new party is a draft');
    perform tst.eq((select created_by from public.parties where id = 't20-party'), sup, 'created_by');
    perform tst.eq(pg_temp.visible('anon', null, 't20-party'), 0::bigint, 'draft invisible to anon');
    perform tst.eq(pg_temp.visible('authenticated', usr, 't20-party'), 0::bigint, 'draft invisible to a user');
    perform tst.eq(pg_temp.visible('authenticated', pa, 't20-party'), 0::bigint, 'draft invisible to a party admin');
    perform tst.eq(pg_temp.visible('authenticated', sup, 't20-party'), 1::bigint, 'draft visible to the super admin');
    perform tst.eq(exists (select 1 from wallet.events where event_ref = 't20-party'), false, 'draft: no wallet.events row');
    perform tst.eq(exists (select 1 from wallet.catalog_prices where ref like 't20-party:%'), false, 'draft: no catalog prices');
    perform tst.eq(pg_temp.remaining() ? 't20-party', false, 'draft not in party_pass_remaining');
    perform pg_temp.field(pg_temp.save(sup, p || '{"is_new": true}'), 'BAD_REQUEST', 'id', 'is_new on a taken id');
    perform tst.code(pg_temp.set_status(sup, 't20-nope', 'published'), 'NOT_FOUND', 'unknown party');
    perform pg_temp.field(pg_temp.set_status(sup, 't20-party', 'live'), 'BAD_REQUEST', 'status', 'unknown status');
    perform pg_temp.field(pg_temp.set_status(sup, 't20-party', 'cancelled'), 'BAD_REQUEST', 'status',
                          'a never-published draft cannot be cancelled');

    -- (c) publishing creates wallet.events and the catalog prices
    perform tst.ok(pg_temp.set_status(sup, 't20-party', 'published'), 'publish');
    perform tst.eq(pg_temp.visible('anon', null, 't20-party'), 1::bigint, 'published visible to anon');
    perform tst.eq(pg_temp.visible('authenticated', usr, 't20-party'), 1::bigint, 'published visible to a user');
    select e.eid into v_eid from wallet.events e where e.event_ref = 't20-party' and e.status = 'open'
       and e.name = 'T20 PARTY' and e.starts_at = (p->>'starts_at')::timestamptz and e.ends_at = (p->>'ends_at')::timestamptz;
    perform tst.eq(v_eid is not null, true, 'publish opened wallet.events with the party name and times');
    perform tst.eq((select price from wallet.catalog_prices where kind = 'pass' and ref = 't20-party:ga'), 500::bigint, 'ga price');
    perform tst.eq((select price from wallet.catalog_prices where kind = 'pass' and ref = 't20-party:vip'), 1500::bigint, 'vip price');
    perform tst.eq(pg_temp.remaining()->'t20-party', '{"ga": 10, "vip": 5}'::jsonb, 'remaining = capacity with no tickets');
    perform tst.ok(pg_temp.set_status(sup, 't20-party', 'published'), 'publish again is ok');

    -- an edit while published updates wallet.events in place and upserts prices
    p := jsonb_set(p || '{"name": "T20 RENAMED"}', '{passes,0,price}', '600');
    perform tst.ok(pg_temp.save(sup, p), 'edit while published');
    perform tst.eq((select e.eid from wallet.events e where e.event_ref = 't20-party' and e.name = 'T20 RENAMED'), v_eid,
                   'same eid, new name');
    perform tst.eq((select price from wallet.catalog_prices where kind = 'pass' and ref = 't20-party:ga'), 600::bigint, 'ga repriced');
    perform tst.eq((select updated_by from public.parties where id = 't20-party'), sup, 'updated_by');

    -- a seeded party keeps its eid through unpublish, publish and an edit
    perform tst.ok(pg_temp.set_status(sup, 'evt-bassment-005', 'draft'), 'unpublish a seeded party (it has tickets)');
    perform tst.eq((select status from wallet.events where eid = eid5), 'open', 'unpublish keeps wallet.events open');
    perform tst.eq(pg_temp.visible('anon', null, 'evt-bassment-005'), 0::bigint, 'unpublished party not listed');
    perform tst.ok(pg_temp.set_status(sup, 'evt-bassment-005', 'published'), 'republish a seeded party');
    j := (select to_jsonb(x) - 'status' - 'created_by' - 'updated_by' - 'created_at' - 'updated_at'
            from public.parties x where x.id = 'evt-bassment-005');
    perform tst.ok(pg_temp.save(sup, j || '{"about": "Edited."}'), 'edit a seeded party');
    perform tst.eq((select count(*) from wallet.events where event_ref = 'evt-bassment-005'), 1::bigint, 'one events row');
    perform tst.eq((select eid from wallet.events where event_ref = 'evt-bassment-005'), eid5, 'seeded eid unchanged');
    perform tst.ok(pg_temp.save(sup, j), 'restore the seeded party');

    -- (e) sold-pass lock: paid tickets lock price and removal, capacity may rise but not fall below sold
    perform pg_temp.mk_ticket(b1, 't20-party', 'ga', 600, 3, 'paid');
    perform pg_temp.mk_ticket(b2, 't20-party', 'ga', 600, 2, 'pending');                      -- holds 2 for 30 min
    perform pg_temp.mk_ticket(b3, 't20-party', 'vip', 1500, 1, 'pending', interval '31 minutes'); -- stale, never counts
    perform tst.eq(wallet_private.pass_sold('t20-party', 'ga'), 3, 'pass_sold counts paid only');
    perform tst.eq(wallet_private.pass_sold('t20-party', 'vip'), 0, 'pass_sold ignores pending');
    perform tst.eq(pg_temp.remaining()->'t20-party', '{"ga": 5, "vip": 5}'::jsonb, 'remaining = capacity - paid - fresh pending');
    perform pg_temp.field(pg_temp.save(sup, jsonb_set(p, '{passes,0,price}', '700')), 'PASS_SOLD', 'passes.price',
                          'price change on a sold pass');
    perform pg_temp.field(pg_temp.save(sup, jsonb_set(p, '{passes}', (p->'passes') - 0)), 'PASS_SOLD', 'passes',
                          'removing a sold pass');
    perform pg_temp.field(pg_temp.save(sup, jsonb_set(p, '{passes,0,capacity}', '2')), 'PASS_SOLD', 'passes.capacity',
                          'capacity below sold');
    perform tst.eq((select price from wallet.catalog_prices where kind = 'pass' and ref = 't20-party:ga'), 600::bigint,
                   'refused edit left the price');
    p := jsonb_set(p, '{passes,0,capacity}', '20');
    perform tst.ok(pg_temp.save(sup, p), 'capacity raise on a sold pass');
    perform tst.eq(pg_temp.remaining()->'t20-party'->'ga', '15'::jsonb, 'remaining after capacity raise');
    perform tst.ok(pg_temp.save(sup, jsonb_set(p, '{passes,1,price}', '1800')), 'reprice an unsold pass');
    perform tst.eq((select price from wallet.catalog_prices where kind = 'pass' and ref = 't20-party:vip'), 1800::bigint, 'vip repriced');
    p := jsonb_set(p, '{passes}', jsonb_build_array(p->'passes'->0));
    perform tst.ok(pg_temp.save(sup, p), 'remove an unsold pass');
    perform tst.eq((select price from wallet.catalog_prices where kind = 'pass' and ref = 't20-party:vip'), 1800::bigint,
                   'removed pass keeps its price row');
    perform tst.eq(pg_temp.remaining()->'t20-party', '{"ga": 15}'::jsonb, 'removed pass not in remaining');

    -- a draft edit of a party that has a wallet.events row reprices at once, so publish never reprices a
    -- pass sold in between (review finding 1)
    perform tst.ok(pg_temp.set_status(sup, 't20-party', 'draft'), 'unpublish before a draft reprice');
    p := p || jsonb_build_object('passes', jsonb_build_array(p->'passes'->0,
                  jsonb_build_object('id', 'xtra', 'name', 'Extra', 'price', 900, 'capacity', 5)));
    perform tst.ok(pg_temp.save(sup, p), 'draft edit adds a pass at 900');
    perform tst.eq((select price from wallet.catalog_prices where kind = 'pass' and ref = 't20-party:xtra'), 900::bigint,
                   'draft edit synced catalog_prices (party has a wallet.events row)');
    perform tst.ok(pg_temp.save(sup, jsonb_set(p, '{passes,1,price}', '950')), 'draft reprice of an unsold pass');
    perform tst.eq((select price from wallet.catalog_prices where kind = 'pass' and ref = 't20-party:xtra'), 950::bigint,
                   'draft reprice reaches catalog_prices at once');
    perform tst.ok(pg_temp.save(sup, p), 'back to 900 before the sale');
    perform tst.eq((select name from wallet.events where eid = v_eid), 'T20 RENAMED', 'draft edit keeps the open events row in step');
    -- a draft cannot be booked since 202611210011; a paid row can still arrive (e.g. a card capture of a
    -- booking made while published), so the lock is checked on a row inserted past the booking gate
    perform set_config('session_replication_role', 'replica', true);
    perform pg_temp.mk_ticket(tst.mk_user('00000020-0000-4000-8000-000000000006', 'buyer4.20@test'),
                              't20-party', 'xtra', 900, 1, 'paid');
    perform set_config('session_replication_role', 'origin', true);
    -- the stored price drifts from what was sold (as if the catalog had lagged): publish must refuse
    update public.parties set passes = jsonb_set(passes, '{1,price}', '1100') where id = 't20-party';
    perform pg_temp.field(pg_temp.set_status(sup, 't20-party', 'published'), 'PASS_SOLD', 'passes.price',
                          'publish runs the sold-pass check');
    perform tst.eq((select price from wallet.catalog_prices where kind = 'pass' and ref = 't20-party:xtra'), 900::bigint,
                   'refused publish left the sold price');
    perform tst.eq((select status from public.parties where id = 't20-party'), 'draft', 'refused publish left it a draft');
    perform tst.ok(pg_temp.save(sup, p), 'restore the sold price');
    perform tst.ok(pg_temp.set_status(sup, 't20-party', 'published'), 'publish after restoring');

    -- (g) unpublish with paid tickets is allowed: wallet.events stays open, the party leaves the feed
    perform tst.ok(pg_temp.set_status(sup, 't20-party', 'draft'), 'unpublish with paid tickets');
    perform tst.eq((select status from wallet.events where eid = v_eid), 'open', 'unpublished: wallet.events still open');
    perform tst.eq(pg_temp.visible('anon', null, 't20-party'), 0::bigint, 'unpublished: not listed');
    perform tst.eq(pg_temp.remaining() ? 't20-party', false, 'unpublished: not in remaining');
    perform tst.ok(pg_temp.save(sup, jsonb_set(p, '{about}', '"Draft edit."')), 'edit while draft');
    perform tst.ok(pg_temp.set_status(sup, 't20-party', 'published'), 'republish');

    -- cancel closes payments; a cancelled party stays visible and is final
    perform tst.ok(pg_temp.set_status(sup, 't20-party', 'cancelled'), 'cancel');
    perform tst.eq((select status from wallet.events where eid = v_eid), 'closed', 'cancel closed wallet.events');
    perform tst.eq((select closed_at is not null from wallet.events where eid = v_eid), true, 'closed_at set');
    perform tst.eq(pg_temp.visible('anon', null, 't20-party'), 1::bigint, 'cancelled still visible to anon');
    perform tst.eq(pg_temp.remaining() ? 't20-party', true, 'cancelled in remaining');
    perform tst.ok(pg_temp.set_status(sup, 't20-party', 'cancelled'), 'cancel again is ok');
    perform pg_temp.field(pg_temp.set_status(sup, 't20-party', 'published'), 'BAD_REQUEST', 'status', 'cancelled is final');
    perform pg_temp.field(pg_temp.save(sup, p), 'BAD_REQUEST', 'status', 'a cancelled party cannot be edited');
end;
$$;
