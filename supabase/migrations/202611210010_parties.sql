-- Editable parties (docs/superpowers/specs/2026-11-21-editable-parties-design.md, "Database").
--
-- public.parties holds every party the app lists. id is the party's event ref (= wallet.events.event_ref =
-- the app's Event.id). anon and authenticated read published and cancelled parties through RLS; a super
-- admin (wallet_private.is_admin) also reads drafts. Nobody writes the table directly: a super admin
-- writes through two SECURITY DEFINER RPCs, everyone else gets NOT_ADMIN.
--
--   public.party_save(p jsonb) -> {ok:true, id, status}
--                               | {ok:false, code: NOT_ADMIN | BAD_REQUEST | PASS_SOLD, field?, index?, pass_id?}
--     Creates a draft or updates a party (its status is kept; p.status is ignored). p has the table's
--     columns: id, name, venue, city, address, starts_at, ends_at, genres, about, about_title, poster_path,
--     lineup, passes, venue_plan. Create and update are explicit: "is_new": true creates (refused with
--     BAD_REQUEST, field id, when the id is a party or a wallet.events event_ref already); without it the
--     party must exist (else BAD_REQUEST, field id). Once a party has a wallet.events row, every save syncs
--     catalog_prices and the open events row, draft or not.
--     A cancelled party is final (BAD_REQUEST, field status).
--   public.party_set_status(p_id, p_status) -> {ok:true, id, status, changed}
--                               | {ok:false, code: NOT_ADMIN | BAD_REQUEST (field status) | NOT_FOUND | validation}
--     draft -> published (re-runs validation and the sold-pass lock), published -> draft (allowed with paid tickets: wallet.events stays open, holders
--     keep the party from their ticket snapshot), draft|published -> cancelled (closes wallet.events;
--     a never-published draft cannot be cancelled). Cancelled is final.
--   public.party_pass_remaining() -> {"<party_id>": {"<pass_id>": remaining}} for published and cancelled
--     parties; remaining = capacity - (paid quantity + pending quantity booked in the last 30 minutes), >= 0.
--   public.is_party_editor() -> whether the caller is a super admin (used by RLS and the Storage policies).
--   wallet_private.pass_sold(p_party, p_pass) -> paid quantity (the sold-pass lock).
--
-- Validation (wallet_private.party_problem; the app mirrors it). field names the bad input, index the
-- array position (0-based) for lineup / passes / zones / landmarks:
--   id ^[a-z0-9-]{3,64}$; name 1-80; venue 1-120; city 1-60; address <= 200; about <= 2000;
--   about_title <= 40; starts_at, ends_at timestamps with ends_at > starts_at; genres <= 10 strings 1-40;
--   poster_path 'bundled:<name>' or '<party id>/<file>'; lineup <= 40 of {time 1-16, artist 1-80,
--   is_headline bool}; passes 1-20 of {id ^[a-z0-9-]{1,32}$ unique, name 1-60, price whole rupees
--   1-1,000,000, capacity whole 1-100,000, perks <= 10 strings 1-80, zone_id null or a plan zone (needs a
--   plan)}; venue_plan null (the app's built-in room) or {min_x < max_x, min_z < max_z (span <= 500 m),
--   stage {x0 < x1, z0 < z1} inside the room, zones 1-20 of {id ^[a-z0-9-]{1,32}$ unique, name 1-40,
--   color #RRGGBB, area {x0 < x1, z0 < z1} inside the room, elevation 0-20, capacity whole 1-100,000, view /
--   entry <= 60, includes <= 10 strings 1-60, crowd_density > 0 and <= 10}, landmarks <= 20 of {label
--   1-20, x, z inside the room}, default_zone null or a zone id}.
--
-- Publishing keeps the rest in step, in the same transaction (wallet_private.party_sync): wallet.events is
-- upserted by event_ref (name, starts_at, ends_at; a new row is open; the eid of an existing row never
-- changes; a closed row is not reopened or changed) and wallet.catalog_prices gets kind 'pass',
-- ref '<id>:<pass id>' per pass. A pass removed from a party keeps its price row. A pass with paid tickets
-- can't change price or be removed and its capacity can't fall below the paid quantity (PASS_SOLD).
--
-- Seed: the three curated parties (PartyStore.curatedEvents(), the built-in warehouse plan, posters as
-- 'bundled:<imageName>'), published. Their wallet.events rows are reused (eids never change); where one is
-- missing it is created with the app's fixed doors. Their catalog_prices rows are added where missing.
--
-- Storage: bucket party-posters (public read; JPEG / PNG / WebP, <= 5 MB); select, insert, update and
-- delete of its objects only for super admins (public.is_party_editor()). Skipped where there is no
-- storage schema.
-- Reverse with 202611210010_parties.down.sql.

-- ===========================================================================
-- Schema
-- ===========================================================================

create table public.parties (
    id          text primary key check (id ~ '^[a-z0-9-]{3,64}$'),
    name        text not null,
    venue       text not null,
    city        text not null,
    address     text,
    starts_at   timestamptz not null,
    ends_at     timestamptz not null,
    genres      text[] not null default '{}',
    about       text,
    about_title text,
    poster_path text,
    lineup      jsonb not null default '[]'::jsonb check (jsonb_typeof(lineup) = 'array'),
    passes      jsonb not null default '[]'::jsonb check (jsonb_typeof(passes) = 'array'),
    venue_plan  jsonb check (venue_plan is null or jsonb_typeof(venue_plan) = 'object'),
    status      text not null default 'draft' check (status in ('draft', 'published', 'cancelled')),
    created_by  uuid,
    -- the last super admin to save or change the party; null = untouched since the seed
    updated_by  uuid,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now(),
    constraint parties_ends_after_starts check (ends_at > starts_at)
);
create index parties_status_idx on public.parties (status);

alter table public.parties enable row level security;
revoke all on public.parties from public, anon, authenticated, service_role;
grant select on public.parties to anon, authenticated, service_role;

-- ===========================================================================
-- Helpers
-- ===========================================================================

-- Whether the caller is a super admin. Executable by authenticated so RLS and Storage policies can call it.
create function public.is_party_editor()
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select coalesce(wallet_private.is_admin(auth.uid()), false);
$$;

-- A JSON string of lo..hi characters (trimmed length >= lo); absent / null is ok only when lo = 0.
create function wallet_private.party_str(v jsonb, lo int, hi int)
returns boolean
language sql
immutable
security definer
set search_path = ''
as $$
    select case when v is null or jsonb_typeof(v) = 'null' then lo = 0
                else jsonb_typeof(v) = 'string' and char_length(btrim(v #>> '{}')) >= lo
                     and char_length(v #>> '{}') <= hi end;
$$;

-- A JSON number, whole when p_whole, within lo..hi.
create function wallet_private.party_num(v jsonb, lo numeric, hi numeric, p_whole boolean)
returns boolean
language plpgsql
immutable
security definer
set search_path = ''
as $$
declare n numeric;
begin
    if v is null or jsonb_typeof(v) is distinct from 'number' then
        return false;
    end if;
    n := (v #>> '{}')::numeric;
    return n between lo and hi and (not p_whole or n = trunc(n));
end;
$$;

-- A rectangle {x0 < x1, z0 < z1} inside the plan's room.
create function wallet_private.party_area_ok(a jsonb, r jsonb)
returns boolean
language plpgsql
immutable
security definer
set search_path = ''
as $$
begin
    if a is null or jsonb_typeof(a) is distinct from 'object'
       or not wallet_private.party_num(a->'x0', -1e6, 1e6, false) or not wallet_private.party_num(a->'x1', -1e6, 1e6, false)
       or not wallet_private.party_num(a->'z0', -1e6, 1e6, false) or not wallet_private.party_num(a->'z1', -1e6, 1e6, false) then
        return false;
    end if;
    return (a->>'x0')::numeric < (a->>'x1')::numeric and (a->>'z0')::numeric < (a->>'z1')::numeric
       and (a->>'x0')::numeric >= (r->>'min_x')::numeric and (a->>'x1')::numeric <= (r->>'max_x')::numeric
       and (a->>'z0')::numeric >= (r->>'min_z')::numeric and (a->>'z1')::numeric <= (r->>'max_z')::numeric;
end;
$$;

-- null when p is a valid party, else {ok:false, code:'BAD_REQUEST', field, index?} (rules in the header).
create function wallet_private.party_problem(p jsonb)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_start timestamptz;
    v_end   timestamptz;
    v_plan  jsonb;
    v_zones text[] := '{}';
    v_ids   text[] := '{}';
    x       jsonb;
    y       jsonb;
    i       int;
begin
    if p is null or jsonb_typeof(p) is distinct from 'object' then
        return wallet_private.party_bad('party');
    end if;
    if jsonb_typeof(p->'id') is distinct from 'string' or (p->>'id') !~ '^[a-z0-9-]{3,64}$' then
        return wallet_private.party_bad('id');
    end if;
    if not wallet_private.party_str(p->'name', 1, 80) then return wallet_private.party_bad('name'); end if;
    if not wallet_private.party_str(p->'venue', 1, 120) then return wallet_private.party_bad('venue'); end if;
    if not wallet_private.party_str(p->'city', 1, 60) then return wallet_private.party_bad('city'); end if;
    if not wallet_private.party_str(p->'address', 0, 200) then return wallet_private.party_bad('address'); end if;
    if not wallet_private.party_str(p->'about', 0, 2000) then return wallet_private.party_bad('about'); end if;
    if not wallet_private.party_str(p->'about_title', 0, 40) then return wallet_private.party_bad('about_title'); end if;

    if jsonb_typeof(p->'starts_at') is distinct from 'string' then return wallet_private.party_bad('starts_at'); end if;
    begin
        v_start := (p->>'starts_at')::timestamptz;
    exception when others then
        return wallet_private.party_bad('starts_at');
    end;
    if jsonb_typeof(p->'ends_at') is distinct from 'string' then return wallet_private.party_bad('ends_at'); end if;
    begin
        v_end := (p->>'ends_at')::timestamptz;
    exception when others then
        return wallet_private.party_bad('ends_at');
    end;
    if v_start is null or not isfinite(v_start) then return wallet_private.party_bad('starts_at'); end if;
    if v_end is null or not isfinite(v_end) or v_end <= v_start then return wallet_private.party_bad('ends_at'); end if;

    if p->'genres' is not null and jsonb_typeof(p->'genres') <> 'null' then
        if jsonb_typeof(p->'genres') <> 'array' or jsonb_array_length(p->'genres') > 10 then
            return wallet_private.party_bad('genres');
        end if;
        for x in select * from jsonb_array_elements(p->'genres') loop
            if not wallet_private.party_str(x, 1, 40) then return wallet_private.party_bad('genres'); end if;
        end loop;
    end if;

    if not wallet_private.party_str(p->'poster_path', 0, 300) then return wallet_private.party_bad('poster_path'); end if;
    if nullif(p->>'poster_path', '') is not null
       and not ((p->>'poster_path') ~ '^bundled:[a-z0-9_-]{1,64}$'
                or ((p->>'poster_path') ~ '^[a-z0-9-]{3,64}/[A-Za-z0-9._-]{1,128}$'
                    and split_part(p->>'poster_path', '/', 1) = p->>'id')) then
        return wallet_private.party_bad('poster_path');
    end if;

    if p->'lineup' is not null and jsonb_typeof(p->'lineup') <> 'null' then
        if jsonb_typeof(p->'lineup') <> 'array' or jsonb_array_length(p->'lineup') > 40 then
            return wallet_private.party_bad('lineup');
        end if;
        for i in 0 .. jsonb_array_length(p->'lineup') - 1 loop
            x := p->'lineup'->i;
            if jsonb_typeof(x) <> 'object' or not wallet_private.party_str(x->'time', 1, 16)
               or not wallet_private.party_str(x->'artist', 1, 80)
               or coalesce(jsonb_typeof(x->'is_headline'), 'null') not in ('null', 'boolean') then
                return wallet_private.party_bad('lineup', i);
            end if;
        end loop;
    end if;

    -- venue plan
    v_plan := p->'venue_plan';
    if v_plan is not null and jsonb_typeof(v_plan) = 'null' then
        v_plan := null;
    end if;
    if v_plan is not null then
        if jsonb_typeof(v_plan) <> 'object'
           or not wallet_private.party_num(v_plan->'min_x', -500, 500, false)
           or not wallet_private.party_num(v_plan->'max_x', -500, 500, false)
           or not wallet_private.party_num(v_plan->'min_z', -500, 500, false)
           or not wallet_private.party_num(v_plan->'max_z', -500, 500, false)
           or (v_plan->>'min_x')::numeric >= (v_plan->>'max_x')::numeric
           or (v_plan->>'min_z')::numeric >= (v_plan->>'max_z')::numeric
           or (v_plan->>'max_x')::numeric - (v_plan->>'min_x')::numeric > 500
           or (v_plan->>'max_z')::numeric - (v_plan->>'min_z')::numeric > 500 then
            return wallet_private.party_bad('venue_plan');
        end if;
        if not wallet_private.party_area_ok(v_plan->'stage', v_plan) then
            return wallet_private.party_bad('venue_plan.stage');
        end if;
        if jsonb_typeof(v_plan->'zones') is distinct from 'array'
           or jsonb_array_length(v_plan->'zones') not between 1 and 20 then
            return wallet_private.party_bad('venue_plan.zones');
        end if;
        for i in 0 .. jsonb_array_length(v_plan->'zones') - 1 loop
            x := v_plan->'zones'->i;
            if jsonb_typeof(x) <> 'object' then return wallet_private.party_bad('venue_plan.zones', i); end if;
            if jsonb_typeof(x->'id') is distinct from 'string' or (x->>'id') !~ '^[a-z0-9-]{1,32}$'
               or (x->>'id') = any(v_zones) then
                return wallet_private.party_bad('venue_plan.zones.id', i);
            end if;
            v_zones := v_zones || (x->>'id');
            if not wallet_private.party_str(x->'name', 1, 40) then return wallet_private.party_bad('venue_plan.zones.name', i); end if;
            if jsonb_typeof(x->'color') is distinct from 'string' or (x->>'color') !~ '^#[0-9A-Fa-f]{6}$' then
                return wallet_private.party_bad('venue_plan.zones.color', i);
            end if;
            if not wallet_private.party_area_ok(x->'area', v_plan) then
                return wallet_private.party_bad('venue_plan.zones.area', i);
            end if;
            if coalesce(jsonb_typeof(x->'elevation'), 'null') <> 'null'
               and not wallet_private.party_num(x->'elevation', 0, 20, false) then
                return wallet_private.party_bad('venue_plan.zones.elevation', i);
            end if;
            if not wallet_private.party_num(x->'capacity', 1, 100000, true) then
                return wallet_private.party_bad('venue_plan.zones.capacity', i);
            end if;
            if not wallet_private.party_str(x->'view', 0, 60) then return wallet_private.party_bad('venue_plan.zones.view', i); end if;
            if not wallet_private.party_str(x->'entry', 0, 60) then return wallet_private.party_bad('venue_plan.zones.entry', i); end if;
            if coalesce(jsonb_typeof(x->'includes'), 'null') <> 'null' then
                if jsonb_typeof(x->'includes') <> 'array' or jsonb_array_length(x->'includes') > 10 then
                    return wallet_private.party_bad('venue_plan.zones.includes', i);
                end if;
                for y in select * from jsonb_array_elements(x->'includes') loop
                    if not wallet_private.party_str(y, 1, 60) then return wallet_private.party_bad('venue_plan.zones.includes', i); end if;
                end loop;
            end if;
            if coalesce(jsonb_typeof(x->'crowd_density'), 'null') <> 'null'
               and not (wallet_private.party_num(x->'crowd_density', 0, 10, false) and (x->>'crowd_density')::numeric > 0) then
                return wallet_private.party_bad('venue_plan.zones.crowd_density', i);
            end if;
        end loop;
        if coalesce(jsonb_typeof(v_plan->'landmarks'), 'null') <> 'null' then
            if jsonb_typeof(v_plan->'landmarks') <> 'array' or jsonb_array_length(v_plan->'landmarks') > 20 then
                return wallet_private.party_bad('venue_plan.landmarks');
            end if;
            for i in 0 .. jsonb_array_length(v_plan->'landmarks') - 1 loop
                x := v_plan->'landmarks'->i;
                if jsonb_typeof(x) <> 'object' or not wallet_private.party_str(x->'label', 1, 20)
                   or not wallet_private.party_num(x->'x', (v_plan->>'min_x')::numeric, (v_plan->>'max_x')::numeric, false)
                   or not wallet_private.party_num(x->'z', (v_plan->>'min_z')::numeric, (v_plan->>'max_z')::numeric, false) then
                    return wallet_private.party_bad('venue_plan.landmarks', i);
                end if;
            end loop;
        end if;
        if coalesce(jsonb_typeof(v_plan->'default_zone'), 'null') <> 'null'
           and (jsonb_typeof(v_plan->'default_zone') <> 'string' or not ((v_plan->>'default_zone') = any(v_zones))) then
            return wallet_private.party_bad('venue_plan.default_zone');
        end if;
    end if;

    -- passes
    if jsonb_typeof(p->'passes') is distinct from 'array' or jsonb_array_length(p->'passes') not between 1 and 20 then
        return wallet_private.party_bad('passes');
    end if;
    for i in 0 .. jsonb_array_length(p->'passes') - 1 loop
        x := p->'passes'->i;
        if jsonb_typeof(x) <> 'object' then return wallet_private.party_bad('passes', i); end if;
        if jsonb_typeof(x->'id') is distinct from 'string' or (x->>'id') !~ '^[a-z0-9-]{1,32}$' or (x->>'id') = any(v_ids) then
            return wallet_private.party_bad('passes.id', i);
        end if;
        v_ids := v_ids || (x->>'id');
        if not wallet_private.party_str(x->'name', 1, 60) then return wallet_private.party_bad('passes.name', i); end if;
        if not wallet_private.party_num(x->'price', 1, 1000000, true) then return wallet_private.party_bad('passes.price', i); end if;
        if not wallet_private.party_num(x->'capacity', 1, 100000, true) then
            return wallet_private.party_bad('passes.capacity', i);
        end if;
        if coalesce(jsonb_typeof(x->'perks'), 'null') <> 'null' then
            if jsonb_typeof(x->'perks') <> 'array' or jsonb_array_length(x->'perks') > 10 then
                return wallet_private.party_bad('passes.perks', i);
            end if;
            for y in select * from jsonb_array_elements(x->'perks') loop
                if not wallet_private.party_str(y, 1, 80) then return wallet_private.party_bad('passes.perks', i); end if;
            end loop;
        end if;
        if coalesce(jsonb_typeof(x->'zone_id'), 'null') <> 'null'
           and (jsonb_typeof(x->'zone_id') <> 'string' or not ((x->>'zone_id') = any(v_zones))) then
            return wallet_private.party_bad('passes.zone_id', i);
        end if;
    end loop;
    return null;
end;
$$;

-- {ok:false, code:'BAD_REQUEST', field[, index]}
create function wallet_private.party_bad(p_field text, p_index int default null)
returns jsonb
language sql
immutable
security definer
set search_path = ''
as $$
    select wallet_private.err('BAD_REQUEST') || jsonb_build_object('field', p_field)
           || case when p_index is null then '{}'::jsonb else jsonb_build_object('index', p_index) end;
$$;

-- Paid quantity of a party's pass (tickets whose payment_status is 'paid').
create function wallet_private.pass_sold(p_party text, p_pass text)
returns int
language sql
stable
security definer
set search_path = ''
as $$
    select coalesce(sum(t.quantity), 0)::int
      from public.tickets t
     where t.event_id = p_party and t.tier->>'id' = p_pass and t.payment_status = 'paid';
$$;

-- The sold-pass lock, null when ok: every pass id with paid tickets (in p_old or p_new) must be in p_new,
-- at the price it was sold at (its catalog price, else its p_old price), with capacity >= the paid quantity.
--   {ok:false, code:'PASS_SOLD', field: passes | passes.price | passes.capacity, pass_id[, sold]}
create function wallet_private.party_sold_problem(p_id text, p_old jsonb, p_new jsonb)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    x      jsonb;
    y      jsonb;
    v_sold int;
    v_ref  bigint;
begin
    for x in
        select distinct on (e->>'id') e
          from (select jsonb_array_elements(coalesce(p_old, '[]'::jsonb)) e
                union all
                select jsonb_array_elements(coalesce(p_new, '[]'::jsonb))) s
    loop
        v_sold := wallet_private.pass_sold(p_id, x->>'id');
        continue when v_sold = 0;
        y := null;
        select e into y from jsonb_array_elements(coalesce(p_new, '[]'::jsonb)) e where e->>'id' = x->>'id';
        if y is null then
            return wallet_private.err('PASS_SOLD') || jsonb_build_object('field', 'passes', 'pass_id', x->>'id');
        end if;
        v_ref := null;
        select c.price into v_ref from wallet.catalog_prices c where c.kind = 'pass' and c.ref = p_id || ':' || (x->>'id');
        if v_ref is null then
            select (e->>'price')::bigint into v_ref
              from jsonb_array_elements(coalesce(p_old, '[]'::jsonb)) e where e->>'id' = x->>'id';
        end if;
        if v_ref is not null and (y->>'price')::bigint <> v_ref then
            return wallet_private.err('PASS_SOLD') || jsonb_build_object('field', 'passes.price', 'pass_id', x->>'id');
        end if;
        if (y->>'capacity')::int < v_sold then
            return wallet_private.err('PASS_SOLD')
                   || jsonb_build_object('field', 'passes.capacity', 'pass_id', x->>'id', 'sold', v_sold);
        end if;
    end loop;
    return null;
end;
$$;

-- Brings wallet.events and wallet.catalog_prices in step with a published party (caller holds its row lock).
create function wallet_private.party_sync(p_id text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    r record;
begin
    select p.id, p.name, p.starts_at, p.ends_at, p.passes into strict r from public.parties p where p.id = p_id;
    insert into wallet.events (event_ref, name, starts_at, ends_at)
    values (r.id, r.name, r.starts_at, r.ends_at)
    on conflict (event_ref) do update
        set name = excluded.name, starts_at = excluded.starts_at, ends_at = excluded.ends_at
      where wallet.events.status = 'open';
    insert into wallet.catalog_prices (kind, ref, price)
    select 'pass', r.id || ':' || (x->>'id'), (x->>'price')::bigint
      from jsonb_array_elements(r.passes) x
    on conflict (kind, ref) do update set price = excluded.price;
end;
$$;

-- ===========================================================================
-- RPCs
-- ===========================================================================

-- The caller, when a signed-in, non-anonymous super admin; else null.
create function wallet_private.party_editor()
returns uuid
language sql
stable
security definer
set search_path = ''
as $$
    select u.id from auth.users u
     where u.id = auth.uid() and not coalesce(u.is_anonymous, false) and wallet_private.is_admin(u.id);
$$;

create function public.party_save(p jsonb)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := wallet_private.party_editor();
    v_problem jsonb;
    v_id      text;
    r         public.parties%rowtype;
begin
    if v_actor is null then
        return wallet_private.err('NOT_ADMIN');
    end if;
    v_problem := wallet_private.party_problem(p);
    if v_problem is not null then
        return v_problem;
    end if;
    v_id := p->>'id';

    -- Create and update are explicit: is_new creates (the id must be free, also in wallet.events, so a new
    -- party never takes over an existing event); without it the party must exist.
    select * into r from public.parties pt where pt.id = v_id for update;
    if coalesce(p->'is_new', 'false'::jsonb) = 'true'::jsonb then
        if found or exists (select 1 from wallet.events e where e.event_ref = v_id) then
            return wallet_private.party_bad('id');
        end if;
    elsif not found then
        return wallet_private.party_bad('id');
    end if;
    if r.status = 'cancelled' then
        return wallet_private.party_bad('status');
    end if;

    v_problem := wallet_private.party_sold_problem(v_id, r.passes, p->'passes');
    if v_problem is not null then
        return v_problem;
    end if;

    if r.id is null then
        insert into public.parties (id, name, venue, city, address, starts_at, ends_at, genres, about, about_title,
                                    poster_path, lineup, passes, venue_plan, status, created_by, updated_by)
        values (v_id, btrim(p->>'name'), btrim(p->>'venue'), btrim(p->>'city'), nullif(btrim(p->>'address'), ''),
                (p->>'starts_at')::timestamptz, (p->>'ends_at')::timestamptz,
                coalesce(array(select btrim(g) from jsonb_array_elements_text(coalesce(p->'genres', '[]'::jsonb)) g), '{}'),
                nullif(btrim(p->>'about'), ''), nullif(btrim(p->>'about_title'), ''), nullif(p->>'poster_path', ''),
                coalesce(nullif(p->'lineup', 'null'::jsonb), '[]'::jsonb), p->'passes',
                nullif(p->'venue_plan', 'null'::jsonb), 'draft', v_actor, v_actor);
    else
        update public.parties pt
           set name = btrim(p->>'name'), venue = btrim(p->>'venue'), city = btrim(p->>'city'),
               address = nullif(btrim(p->>'address'), ''),
               starts_at = (p->>'starts_at')::timestamptz, ends_at = (p->>'ends_at')::timestamptz,
               genres = coalesce(array(select btrim(g) from jsonb_array_elements_text(coalesce(p->'genres', '[]'::jsonb)) g), '{}'),
               about = nullif(btrim(p->>'about'), ''), about_title = nullif(btrim(p->>'about_title'), ''),
               poster_path = nullif(p->>'poster_path', ''),
               lineup = coalesce(nullif(p->'lineup', 'null'::jsonb), '[]'::jsonb), passes = p->'passes',
               venue_plan = nullif(p->'venue_plan', 'null'::jsonb),
               updated_by = v_actor, updated_at = now()
         where pt.id = v_id;
        -- Once the party has a wallet.events row (it has been published), every save keeps catalog_prices
        -- and the open events row in step, draft or not: publishing later never reprices a pass sold since.
        if r.status = 'published' or exists (select 1 from wallet.events e where e.event_ref = v_id) then
            perform wallet_private.party_sync(v_id);
        end if;
    end if;

    return jsonb_build_object('ok', true, 'id', v_id, 'status', coalesce(r.status, 'draft'));
end;
$$;

create function public.party_set_status(p_id text, p_status text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := wallet_private.party_editor();
    r         public.parties%rowtype;
    v_problem jsonb;
    v_eid     int;
begin
    if v_actor is null then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if p_id is null or p_status is null or p_status not in ('draft', 'published', 'cancelled') then
        return wallet_private.party_bad('status');
    end if;
    select * into r from public.parties pt where pt.id = p_id for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if r.status = p_status then
        return jsonb_build_object('ok', true, 'id', p_id, 'status', p_status, 'changed', false);
    end if;
    if r.status = 'cancelled' then
        return wallet_private.party_bad('status');
    end if;

    if p_status = 'published' then
        v_problem := coalesce(wallet_private.party_problem(to_jsonb(r)),
                              wallet_private.party_sold_problem(p_id, r.passes, r.passes));
        if v_problem is not null then
            return v_problem;
        end if;
        update public.parties pt set status = 'published', updated_by = v_actor, updated_at = now() where pt.id = p_id;
        perform wallet_private.party_sync(p_id);
    elsif p_status = 'draft' then
        -- Pass holders keep the party from their ticket snapshot; wallet.events stays as it is.
        update public.parties pt set status = 'draft', updated_by = v_actor, updated_at = now() where pt.id = p_id;
    else
        select e.eid into v_eid from wallet.events e where e.event_ref = p_id;
        if v_eid is null then
            return wallet_private.party_bad('status');  -- never published: nothing to cancel
        end if;
        update public.parties pt set status = 'cancelled', updated_by = v_actor, updated_at = now() where pt.id = p_id;
        v_problem := wallet_private.close_event(v_actor, v_eid, true);
        if (v_problem->>'ok') is distinct from 'true' then
            raise exception 'party_set_status: close_event failed for %: %', p_id, v_problem;
        end if;
    end if;
    return jsonb_build_object('ok', true, 'id', p_id, 'status', p_status, 'changed', true);
end;
$$;

create function public.party_pass_remaining()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select coalesce(jsonb_object_agg(p.id, (
               select coalesce(jsonb_object_agg(x->>'id', greatest(0, (x->>'capacity')::int - coalesce((
                          select sum(t.quantity)::int from public.tickets t
                           where t.event_id = p.id and t.tier->>'id' = x->>'id'
                             and (t.payment_status = 'paid'
                                  or (t.payment_status = 'pending' and t.status <> 'Cancelled'
                                      and t.booked_at > now() - interval '30 minutes'))), 0))), '{}'::jsonb)
                 from jsonb_array_elements(p.passes) x)), '{}'::jsonb)
      from public.parties p
     where p.status in ('published', 'cancelled');
$$;

-- ===========================================================================
-- RLS
-- ===========================================================================

create policy parties_select_anon on public.parties for select to anon
    using (status in ('published', 'cancelled'));
create policy parties_select_authenticated on public.parties for select to authenticated
    using (status in ('published', 'cancelled') or public.is_party_editor());

-- ===========================================================================
-- Seed: the curated catalog (PartyStore.curatedEvents(), VenueZones.kt WarehouseRoom, catalog_prices)
-- ===========================================================================

do $$
declare
    c_plan constant jsonb := '{
        "min_x": -20, "max_x": 20, "min_z": -7, "max_z": 32,
        "stage": {"x0": -9, "z0": -6, "x1": 9, "z1": 0},
        "zones": [
            {"id": "pit", "name": "FRONT PIT", "color": "#F2051F", "area": {"x0": -9, "z0": 1, "x1": 9, "z1": 8},
             "elevation": 0, "capacity": 150, "view": "Front centre", "entry": "Gate A",
             "includes": ["Barrier access", "Re-entry wristband"], "crowd_density": 2.4},
            {"id": "floor", "name": "MAIN FLOOR", "color": "#5CE1E6", "area": {"x0": -16, "z0": 10, "x1": 16, "z1": 22},
             "elevation": 0, "capacity": 600, "view": "Centre floor", "entry": "Gate A",
             "includes": ["Main floor", "All bars"], "crowd_density": 1.5},
            {"id": "deck", "name": "VIP DECK", "color": "#FFC34D", "area": {"x0": -8, "z0": 24.5, "x1": 8, "z1": 30.5},
             "elevation": 2.4, "capacity": 60, "view": "Above crowd", "entry": "Gate B",
             "includes": ["Private bar", "Seating", "Own toilets"], "crowd_density": 0.6}
        ],
        "landmarks": [{"label": "BAR", "x": -17.5, "z": 16}, {"label": "WATER", "x": 17.5, "z": 9},
                      {"label": "MEDIC", "x": 17.5, "z": 27}, {"label": "EXIT", "x": -15, "z": 30.5}],
        "default_zone": "floor"}';
    c_floor constant text := 'Centre floor, all bars';
    c_pit   constant text := 'First 8 m from the stage, barrier access';
    c_deck  constant text := 'Raised deck, private bar and seating';
    r record;
begin
    for r in select * from (values
        ('evt-void-frequency', 'VOID FREQUENCY', 'Warehouse 7, Peenya Industrial Area', 'Bengaluru',
         timestamptz '2026-11-28 21:00 Asia/Kolkata', '{Techno,Industrial}'::text[], 'bundled:party-1',
         'Raw industrial techno inside a working warehouse. One room, one system, zero phones on the floor. '
         || 'Strict door, pass and ID only.',
         jsonb_build_array(
             jsonb_build_object('time', '21:00', 'artist', 'NULLPOINT', 'is_headline', false),
             jsonb_build_object('time', '23:00', 'artist', 'Tremor Kaur', 'is_headline', false),
             jsonb_build_object('time', '01:00', 'artist', 'ARKA', 'is_headline', false),
             jsonb_build_object('time', '03:00', 'artist', 'ARKA b2b NULLPOINT', 'is_headline', true)),
         jsonb_build_array(
             jsonb_build_object('id', 'p1', 'name', 'Main Floor · Phase 1', 'price', 799, 'capacity', 42,
                                'perks', jsonb_build_array(c_floor), 'zone_id', 'floor'),
             jsonb_build_object('id', 'p2', 'name', 'Main Floor · Phase 2', 'price', 999, 'capacity', 120,
                                'perks', jsonb_build_array(c_floor), 'zone_id', 'floor'),
             jsonb_build_object('id', 'pit', 'name', 'Front Pit', 'price', 1299, 'capacity', 30,
                                'perks', jsonb_build_array(c_pit), 'zone_id', 'pit'),
             jsonb_build_object('id', 'deck', 'name', 'VIP Deck', 'price', 2499, 'capacity', 12,
                                'perks', jsonb_build_array(c_deck), 'zone_id', 'deck'))),
        ('evt-bassment-004', 'BASSMENT 004', 'The Bunker, Lower Parel', 'Mumbai',
         timestamptz '2026-11-29 21:00 Asia/Kolkata', '{Drum & Bass,Bass}'::text[], 'bundled:party-2', null,
         jsonb_build_array(
             jsonb_build_object('time', '22:00', 'artist', 'Kaali Hertz', 'is_headline', false),
             jsonb_build_object('time', '00:30', 'artist', 'SUBTXT', 'is_headline', true)),
         jsonb_build_array(
             jsonb_build_object('id', 'p1', 'name', 'Main Floor · Phase 1', 'price', 899, 'capacity', 18,
                                'perks', jsonb_build_array(c_floor), 'zone_id', 'floor'),
             jsonb_build_object('id', 'pit', 'name', 'Front Pit', 'price', 1399, 'capacity', 24,
                                'perks', jsonb_build_array(c_pit), 'zone_id', 'pit'),
             jsonb_build_object('id', 'deck', 'name', 'VIP Deck', 'price', 2799, 'capacity', 10,
                                'perks', jsonb_build_array(c_deck), 'zone_id', 'deck'))),
        ('evt-bassment-005', 'BASSMENT 005', 'The Cellar, Okhla Phase III', 'Delhi',
         timestamptz '2026-11-29 21:00 Asia/Kolkata', '{House}'::text[], 'bundled:party-3', null,
         jsonb_build_array(
             jsonb_build_object('time', '21:30', 'artist', 'Mira Sol', 'is_headline', false),
             jsonb_build_object('time', '00:00', 'artist', 'Deep Kavya', 'is_headline', true)),
         jsonb_build_array(
             jsonb_build_object('id', 'p1', 'name', 'Main Floor · Phase 1', 'price', 899, 'capacity', 18,
                                'perks', jsonb_build_array(c_floor), 'zone_id', 'floor'),
             jsonb_build_object('id', 'pit', 'name', 'Front Pit', 'price', 1399, 'capacity', 24,
                                'perks', jsonb_build_array(c_pit), 'zone_id', 'pit'),
             jsonb_build_object('id', 'deck', 'name', 'VIP Deck', 'price', 2799, 'capacity', 10,
                                'perks', jsonb_build_array(c_deck), 'zone_id', 'deck')))
        ) as t(id, name, venue, city, doors, genres, poster, about, lineup, passes)
    loop
        -- Reuse the party's wallet.events row (its eid, vendors, admins, receipts and tickets); create it with
        -- the app's fixed doors (21:00 IST, 7 hours) only where it is missing.
        insert into wallet.events (event_ref, name, starts_at, ends_at)
        values (r.id, r.name, r.doors, r.doors + interval '7 hours')
        on conflict (event_ref) do nothing;

        insert into public.parties (id, name, venue, city, address, starts_at, ends_at, genres, about, about_title,
                                    poster_path, lineup, passes, venue_plan, status, created_at, updated_at)
        select r.id, r.name, r.venue, r.city, null, e.starts_at, e.ends_at, r.genres, r.about, null,
               r.poster, r.lineup, r.passes, c_plan, 'published', now(), now()
          from wallet.events e where e.event_ref = r.id;

        insert into wallet.catalog_prices (kind, ref, price)
        select 'pass', r.id || ':' || (x->>'id'), (x->>'price')::bigint from jsonb_array_elements(r.passes) x
        on conflict (kind, ref) do nothing;
    end loop;
end;
$$;

-- ===========================================================================
-- Storage: party-posters (skipped where Supabase Storage is absent)
-- ===========================================================================

do $$
begin
    if to_regclass('storage.buckets') is null or to_regclass('storage.objects') is null then
        raise notice 'no storage schema: party-posters bucket not created';
        return;
    end if;
    insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
    values ('party-posters', 'party-posters', true, 5242880, array['image/jpeg', 'image/png', 'image/webp'])
    on conflict (id) do update
        set public = excluded.public, file_size_limit = excluded.file_size_limit,
            allowed_mime_types = excluded.allowed_mime_types;

    -- Public read is the bucket's public URL; listing and writes are for super admins only.
    create policy party_posters_select on storage.objects for select to authenticated
        using (bucket_id = 'party-posters' and public.is_party_editor());
    create policy party_posters_insert on storage.objects for insert to authenticated
        with check (bucket_id = 'party-posters' and public.is_party_editor());
    create policy party_posters_update on storage.objects for update to authenticated
        using (bucket_id = 'party-posters' and public.is_party_editor())
        with check (bucket_id = 'party-posters' and public.is_party_editor());
    create policy party_posters_delete on storage.objects for delete to authenticated
        using (bucket_id = 'party-posters' and public.is_party_editor());
end;
$$;

-- ===========================================================================
-- Privileges
-- ===========================================================================

revoke all on function wallet_private.party_str(jsonb, int, int)                    from public, anon, authenticated, service_role;
revoke all on function wallet_private.party_num(jsonb, numeric, numeric, boolean)   from public, anon, authenticated, service_role;
revoke all on function wallet_private.party_area_ok(jsonb, jsonb)                   from public, anon, authenticated, service_role;
revoke all on function wallet_private.party_problem(jsonb)                          from public, anon, authenticated, service_role;
revoke all on function wallet_private.party_bad(text, int)                          from public, anon, authenticated, service_role;
revoke all on function wallet_private.pass_sold(text, text)                         from public, anon, authenticated, service_role;
revoke all on function wallet_private.party_sold_problem(text, jsonb, jsonb)        from public, anon, authenticated, service_role;
revoke all on function wallet_private.party_sync(text)                              from public, anon, authenticated, service_role;
revoke all on function wallet_private.party_editor()                                from public, anon, authenticated, service_role;
grant execute on function wallet_private.party_problem(jsonb)        to service_role;
grant execute on function wallet_private.pass_sold(text, text)       to service_role;
-- party_sync writes wallet.events / catalog_prices for a party its caller has locked: only the RPCs call it.

revoke all on function public.is_party_editor()                from public, anon, authenticated, service_role;
revoke all on function public.party_save(jsonb)                from public, anon, authenticated, service_role;
revoke all on function public.party_set_status(text, text)     from public, anon, authenticated, service_role;
revoke all on function public.party_pass_remaining()           from public, anon, authenticated, service_role;
grant execute on function public.is_party_editor()             to authenticated;
grant execute on function public.party_save(jsonb)             to authenticated;
grant execute on function public.party_set_status(text, text)  to authenticated;
grant execute on function public.party_pass_remaining()        to anon, authenticated, service_role;
