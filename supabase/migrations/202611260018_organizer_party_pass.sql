-- Organizer party pass (docs/superpowers/specs/2026-11-26-organizer-party-pass-design.md).
--
-- A super admin gives an organizer a one-time pass to create one party (wallet.party_passes). Party admins
-- (wallet.party_admins) may now edit, publish and unpublish their own parties and their posters; cancelling
-- stays super admin only.
--
--   public.party_pass_set(p_email, p_enabled) -> {ok:true, changed} | {ok:false, code: NOT_ADMIN | BAD_REQUEST
--     | NO_SUCH_USER}. Super admin only. Gives (one unused pass at a time) or takes back the unused pass;
--     logged in wallet.admin_role_log as pass_give / pass_revoke. A super admin can't be given one (BAD_REQUEST).
--   public.party_passes_list() -> {ok:true, passes:[{id, user_id, email, name, granted_at, revoked_at, used_at,
--     used_party, used_party_name}]} newest first. Super admin only.
--   public.can_edit_party(p_id) -> whether the caller is a super admin or a party admin of party p_id
--     (used by the drafts RLS policy and the party-posters Storage policies).
--   public.party_save(p): super admin as before; "is_new" by a pass holder uses the pass (only once the save
--     would succeed), creates the open wallet.events row (party_sync) and makes the holder its party admin,
--     in one transaction (no pass -> NO_PASS); an existing party needs can_edit_party (else NOT_ADMIN). An
--     "is_new" save of an id the caller already created and can edit is answered ok (a retry).
--   public.party_set_status: draft / published for anyone who can edit the party; cancelled super admin only
--     (NOT_ADMIN).
--   public.wallet_role(): 'admin' also for a user with an unused pass. public.organizer_overview(): open to
--     pass holders too, with a top-level has_party_pass.
-- Reverse with 202611260018_organizer_party_pass.down.sql.

-- ===========================================================================
-- Schema
-- ===========================================================================

create table wallet.party_passes (
    id         uuid primary key default gen_random_uuid(),
    user_id    uuid not null references auth.users (id) on delete cascade,
    granted_by uuid references auth.users (id) on delete set null,
    granted_at timestamptz not null default now(),
    revoked_at timestamptz,
    used_at    timestamptz,
    used_party text,
    constraint party_passes_one_end check (revoked_at is null or used_at is null),
    constraint party_passes_used_party check ((used_at is null) = (used_party is null))
);
-- One unused pass per user.
create unique index party_passes_unused_idx on wallet.party_passes (user_id)
    where used_at is null and revoked_at is null;
create index party_passes_granted_by_idx on wallet.party_passes (granted_by);

alter table wallet.party_passes enable row level security;
revoke all on wallet.party_passes from public, anon, authenticated, service_role;
grant select on wallet.party_passes to service_role;
comment on table wallet.party_passes is
    'PARTY OPS · One-time passes a super admin gives an organizer to create one party (used_party = the party it made).';

alter table wallet.admin_role_log drop constraint admin_role_log_action_check;
alter table wallet.admin_role_log add constraint admin_role_log_action_check check
    (action in ('grant', 'revoke', 'party_add', 'party_remove', 'pass_give', 'pass_revoke'));

-- ===========================================================================
-- Helpers
-- ===========================================================================

create function wallet_private.has_party_pass(p_user uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select p_user is not null and exists (select 1 from wallet.party_passes pp
                                           where pp.user_id = p_user and pp.used_at is null and pp.revoked_at is null);
$$;

-- Super admin, or a party admin of the party whose id (= wallet.events.event_ref) is p_id.
create function wallet_private.can_edit_party(p_user uuid, p_id text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select p_user is not null and p_id is not null
           and (wallet_private.is_admin(p_user)
                or exists (select 1 from wallet.party_admins pa
                             join wallet.events e on e.eid = pa.eid
                            where pa.user_id = p_user and e.event_ref = p_id));
$$;

create function public.can_edit_party(p_id text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select coalesce(wallet_private.can_edit_party(auth.uid(), p_id), false);
$$;

-- The caller, when signed in and not anonymous; else null.
create function wallet_private.party_actor()
returns uuid
language sql
stable
security definer
set search_path = ''
as $$
    select u.id from auth.users u where u.id = auth.uid() and not coalesce(u.is_anonymous, false);
$$;

-- ===========================================================================
-- Roles
-- ===========================================================================

create or replace function public.wallet_role()
returns text
language sql
stable
security definer
set search_path = ''
as $$
    select case
        when wallet_private.role_caller_problem(auth.uid()) is not null then 'user'
        when wallet_private.is_admin(auth.uid()) then 'super_admin'
        when exists (select 1 from wallet.party_admins pa where pa.user_id = auth.uid()) then 'admin'
        when wallet_private.has_party_pass(auth.uid()) then 'admin'
        else 'user' end;
$$;

create or replace function public.organizer_overview()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_user    uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_user);
    v_super   boolean;
    v_pass    boolean;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    v_super := wallet_private.is_admin(v_user);
    v_pass := not v_super and wallet_private.has_party_pass(v_user);
    if not v_super and not v_pass
       and not exists (select 1 from wallet.party_admins pa where pa.user_id = v_user) then
        return wallet_private.err('NOT_ADMIN');
    end if;

    return jsonb_build_object(
        'ok', true,
        'role', case when v_super then 'super_admin' else 'admin' end,
        'has_party_pass', v_pass,
        'parties', coalesce((
            select jsonb_agg(jsonb_build_object(
                       'eid', e.eid, 'event_ref', e.event_ref, 'name', e.name, 'starts_at', e.starts_at,
                       'status', e.status,
                       'total', (select coalesce(sum(r.amount), 0)::bigint from wallet.admin_receipts r where r.eid = e.eid),
                       'admins', coalesce((
                           select jsonb_agg(jsonb_build_object(
                                      'user_id', a.user_id, 'email', u.email,
                                      'name', nullif(btrim(pr.display_name), ''),
                                      'total', a.total, 'receipts', a.receipts, 'last_at', a.last_at,
                                      'is_party_admin', exists (select 1 from wallet.party_admins pa
                                                                 where pa.eid = e.eid and pa.user_id = a.user_id))
                                  order by a.total desc, u.email, a.user_id)
                             from (select m.user_id,
                                          coalesce(sum(r.amount), 0)::bigint as total,
                                          count(r.id)::int as receipts,
                                          max(r.accepted_at) as last_at
                                     from (select pa.user_id from wallet.party_admins pa where pa.eid = e.eid
                                           union
                                           select r2.admin_user from wallet.admin_receipts r2 where r2.eid = e.eid) m
                                     left join wallet.admin_receipts r on r.eid = e.eid and r.admin_user = m.user_id
                                    group by m.user_id) a
                             left join auth.users u on u.id = a.user_id
                             left join public.profiles pr on pr.id = a.user_id), '[]'::jsonb))
                   order by e.starts_at, e.eid)
              from wallet.events e
             where v_super
                or exists (select 1 from wallet.party_admins pa where pa.eid = e.eid and pa.user_id = v_user)),
            '[]'::jsonb));
end;
$$;

-- ===========================================================================
-- Passes
-- ===========================================================================

create function public.party_pass_set(p_email text, p_enabled boolean)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
    v_target  uuid;
    v_changed boolean;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if not wallet_private.is_admin(v_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if p_enabled is null or nullif(btrim(p_email), '') is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select u.id into v_target
      from auth.users u
     where lower(u.email) = lower(btrim(p_email)) and not coalesce(u.is_anonymous, false)
     order by u.email_confirmed_at nulls last, u.id
     limit 1;
    if v_target is null then
        return wallet_private.err('NO_SUCH_USER');
    end if;
    if wallet_private.is_admin(v_target) then
        return wallet_private.err('BAD_REQUEST');  -- super admins create parties already
    end if;

    if p_enabled then
        insert into wallet.party_passes (user_id, granted_by) values (v_target, v_actor)
        on conflict (user_id) where used_at is null and revoked_at is null do nothing;
        v_changed := found;
    else
        update wallet.party_passes pp set revoked_at = now()
         where pp.user_id = v_target and pp.used_at is null and pp.revoked_at is null;
        v_changed := found;
    end if;
    if v_changed then
        insert into wallet.admin_role_log (actor, target, action)
        values (v_actor, v_target, case when p_enabled then 'pass_give' else 'pass_revoke' end);
    end if;
    return jsonb_build_object('ok', true, 'changed', v_changed);
end;
$$;

create function public.party_passes_list()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if not wallet_private.is_admin(v_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    return jsonb_build_object('ok', true, 'passes', coalesce((
        select jsonb_agg(jsonb_build_object(
                   'id', pp.id, 'user_id', pp.user_id, 'email', u.email,
                   'name', nullif(btrim(pr.display_name), ''),
                   'granted_at', pp.granted_at, 'revoked_at', pp.revoked_at, 'used_at', pp.used_at,
                   'used_party', pp.used_party, 'used_party_name', pt.name)
               order by pp.granted_at desc, pp.id)
          from wallet.party_passes pp
          left join auth.users u on u.id = pp.user_id
          left join public.profiles pr on pr.id = pp.user_id
          left join public.parties pt on pt.id = pp.used_party), '[]'::jsonb));
end;
$$;

-- ===========================================================================
-- Party writes
-- ===========================================================================

create or replace function public.party_save(p jsonb)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := wallet_private.party_actor();
    v_super   boolean;
    v_problem jsonb;
    v_id      text;
    v_pass    uuid;
    v_granter uuid;
    v_eid     int;
    r         public.parties%rowtype;
begin
    if v_actor is null then
        return wallet_private.err('NOT_ADMIN');
    end if;
    v_super := wallet_private.is_admin(v_actor);
    -- Callers who could never save anything are refused before validation says anything about the input.
    if not v_super and not wallet_private.has_party_pass(v_actor)
       and not exists (select 1 from wallet.party_admins pa where pa.user_id = v_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    v_problem := wallet_private.party_problem(p);
    if v_problem is not null then
        return v_problem;
    end if;
    v_id := p->>'id';

    select * into r from public.parties pt where pt.id = v_id for update;
    if coalesce(p->'is_new', 'false'::jsonb) = 'true'::jsonb then
        if found then
            -- A retry of a create that already went through (double tap, lost reply): answer it as saved.
            if r.created_by = v_actor and wallet_private.can_edit_party(v_actor, v_id) and r.status <> 'cancelled' then
                return jsonb_build_object('ok', true, 'id', v_id, 'status', r.status);
            end if;
            return wallet_private.party_bad('id');
        end if;
        if exists (select 1 from wallet.events e where e.event_ref = v_id) then
            return wallet_private.party_bad('id');
        end if;
        if not v_super then
            select pp.id, pp.granted_by into v_pass, v_granter
              from wallet.party_passes pp
             where pp.user_id = v_actor and pp.used_at is null and pp.revoked_at is null
               for update;
            if v_pass is null then
                return wallet_private.err('NO_PASS');
            end if;
        end if;
    else
        if not found then
            return wallet_private.party_bad('id');
        end if;
        if not wallet_private.can_edit_party(v_actor, v_id) then
            return wallet_private.err('NOT_ADMIN');
        end if;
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
        if v_pass is not null then
            -- Use the pass: the party gets its (open) events row now so the holder can be its party admin.
            update wallet.party_passes pp set used_at = now(), used_party = v_id where pp.id = v_pass;
            perform wallet_private.party_sync(v_id);
            select e.eid into strict v_eid from wallet.events e where e.event_ref = v_id;
            insert into wallet.party_admins (eid, user_id, added_by) values (v_eid, v_actor, v_granter)
            on conflict (eid, user_id) do nothing;
        end if;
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
        if r.status = 'published' or exists (select 1 from wallet.events e where e.event_ref = v_id) then
            perform wallet_private.party_sync(v_id);
        end if;
    end if;

    return jsonb_build_object('ok', true, 'id', v_id, 'status', coalesce(r.status, 'draft'));
end;
$$;

create or replace function public.party_set_status(p_id text, p_status text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := wallet_private.party_actor();
    r         public.parties%rowtype;
    v_problem jsonb;
    v_eid     int;
    r_ticket  record;
begin
    if v_actor is null then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if p_id is null or p_status is null or p_status not in ('draft', 'published', 'cancelled') then
        return wallet_private.party_bad('status');
    end if;
    -- Cancelling (final, refunds everyone) is for super admins; publishing / unpublishing for anyone who can
    -- edit the party.
    if p_status = 'cancelled' and not wallet_private.is_admin(v_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if not wallet_private.can_edit_party(v_actor, p_id) then
        return wallet_private.err('NOT_ADMIN');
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
        for r_ticket in
            select t.id, t.payment_status
              from public.tickets t
              left join wallet.wallets w on w.user_id = t.user_id
             where t.event_id = p_id and t.status <> 'Cancelled' and t.payment_status in ('paid', 'pending')
             order by w.id nulls last, t.user_id, t.id
               for update of t
        loop
            if r_ticket.payment_status <> 'paid' or not wallet_private.refund_ticket(r_ticket.id) then
                update public.tickets t set status = 'Cancelled' where t.id = r_ticket.id;
            end if;
        end loop;
    end if;
    return jsonb_build_object('ok', true, 'id', p_id, 'status', p_status, 'changed', true);
end;
$$;

-- ===========================================================================
-- Policies
-- ===========================================================================

drop policy parties_select_authenticated on public.parties;
create policy parties_select_authenticated on public.parties for select to authenticated
    using (status in ('published', 'cancelled') or public.can_edit_party(id));

do $do$
begin
    if exists (select 1 from pg_namespace where nspname = 'storage') then
        drop policy if exists party_posters_select on storage.objects;
        drop policy if exists party_posters_insert on storage.objects;
        drop policy if exists party_posters_update on storage.objects;
        drop policy if exists party_posters_delete on storage.objects;
        create policy party_posters_select on storage.objects for select to authenticated
            using (bucket_id = 'party-posters' and public.can_edit_party((storage.foldername(name))[1]));
        create policy party_posters_insert on storage.objects for insert to authenticated
            with check (bucket_id = 'party-posters' and public.can_edit_party((storage.foldername(name))[1]));
        create policy party_posters_update on storage.objects for update to authenticated
            using (bucket_id = 'party-posters' and public.can_edit_party((storage.foldername(name))[1]))
            with check (bucket_id = 'party-posters' and public.can_edit_party((storage.foldername(name))[1]));
        create policy party_posters_delete on storage.objects for delete to authenticated
            using (bucket_id = 'party-posters' and public.can_edit_party((storage.foldername(name))[1]));
    end if;
end
$do$;

-- ===========================================================================
-- Grants
-- ===========================================================================

revoke all on function wallet_private.has_party_pass(uuid)        from public, anon, authenticated, service_role;
revoke all on function wallet_private.can_edit_party(uuid, text)  from public, anon, authenticated, service_role;
revoke all on function wallet_private.party_actor()               from public, anon, authenticated, service_role;
revoke all on function public.can_edit_party(text)                from public, anon, authenticated, service_role;
revoke all on function public.party_pass_set(text, boolean)       from public, anon, authenticated, service_role;
revoke all on function public.party_passes_list()                 from public, anon, authenticated, service_role;
grant execute on function public.can_edit_party(text)             to authenticated;
grant execute on function public.party_pass_set(text, boolean)    to authenticated;
grant execute on function public.party_passes_list()              to authenticated;
