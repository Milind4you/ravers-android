-- Who may edit a party (docs/superpowers/specs/2026-12-23-party-edit-rights-design.md).
--
-- A party's team is wallet.party_admins. Until now everyone on it could edit the party, see its sales and change
-- the team. Now:
--   super admin            everything, at every party
--   organizer              edit, publish, sales, and the team with its switches (never themself off the team)
--   member, can_edit on    edit, publish, sales
--   member, can_edit off   check in guests and take payments (wallet_private.is_party_admin, unchanged)
-- The organizer is the team member who asked to host the party or created it (a party pass), the same people
-- wallet_private.party_admins_cap leaves out of the limit of 4.
--
-- New:     wallet.party_admins.can_edit, wallet_private.is_party_organizer(), wallet_private.can_manage_team(),
--          public.party_member_edit_set(p_eid, p_user, p_can_edit) -> {ok, can_edit} | {ok:false, code}
-- Replaced (same arguments and grants): wallet_private.can_edit_party, public.party_admin_set, public.party_sales,
--          public.organizer_overview (adds can_edit / can_manage per party, can_edit / is_organizer per member)
-- No rows change. Safe to run twice.

alter table wallet.party_admins add column if not exists can_edit boolean not null default false;
comment on column wallet.party_admins.can_edit is
    'true = this team member may also edit and publish the party and see its sales. The organizer always can.';

alter table wallet.admin_role_log drop constraint if exists admin_role_log_action_check;
alter table wallet.admin_role_log add constraint admin_role_log_action_check
    check (action in ('grant', 'revoke', 'party_add', 'party_remove', 'pass_give', 'pass_revoke',
                      'edit_give', 'edit_revoke'));

-- On the party's team, and asked to host it or created it.
create or replace function wallet_private.is_party_organizer(p_user uuid, p_eid int)
returns boolean language sql stable security definer set search_path = '' as $$
    select p_user is not null and p_eid is not null
           and exists (select 1 from wallet.party_admins pa
                         join wallet.events e on e.eid = pa.eid
                        where pa.eid = p_eid and pa.user_id = p_user
                          and (exists (select 1 from public.parties p
                                        where p.id = e.event_ref and p.created_by = p_user)
                               or exists (select 1 from public.host_party_requests q
                                           where q.party_id = e.event_ref and q.user_id = p_user)));
$$;

-- Who may change a party's team and its switches.
create or replace function wallet_private.can_manage_team(p_user uuid, p_eid int)
returns boolean language sql stable security definer set search_path = '' as $$
    select wallet_private.is_admin(p_user) or wallet_private.is_party_organizer(p_user, p_eid);
$$;

-- The switch.
create or replace function public.party_member_edit_set(p_eid int, p_user uuid, p_can_edit boolean)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
    v_now     boolean;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if p_eid is null or p_user is null or p_can_edit is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    if not wallet_private.can_manage_team(v_actor, p_eid) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    -- The organizer can always edit.
    if wallet_private.is_party_organizer(p_user, p_eid) then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select pa.can_edit into v_now from wallet.party_admins pa
     where pa.eid = p_eid and pa.user_id = p_user for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if v_now is distinct from p_can_edit then
        update wallet.party_admins pa set can_edit = p_can_edit where pa.eid = p_eid and pa.user_id = p_user;
        insert into wallet.admin_role_log (actor, target, action)
        values (v_actor, p_user, case when p_can_edit then 'edit_give' else 'edit_revoke' end);
    end if;
    return jsonb_build_object('ok', true, 'can_edit', p_can_edit);
end;
$$;

revoke all on function wallet_private.is_party_organizer(uuid, int) from public, anon, authenticated, service_role;
revoke all on function wallet_private.can_manage_team(uuid, int) from public, anon, authenticated, service_role;
revoke all on function public.party_member_edit_set(int, uuid, boolean) from public, anon, service_role;
grant execute on function public.party_member_edit_set(int, uuid, boolean) to authenticated;

-- ---------------------------------------------------------------- replaced

create or replace function wallet_private.can_edit_party(p_user uuid, p_id text)
returns boolean language sql stable security definer set search_path = '' as $$
    select p_user is not null and p_id is not null
           and (wallet_private.is_admin(p_user)
                or exists (select 1 from wallet.party_admins pa
                             join wallet.events e on e.eid = pa.eid
                            where pa.user_id = p_user and e.event_ref = p_id
                              and (pa.can_edit or wallet_private.is_party_organizer(p_user, pa.eid))));
$$;

create or replace function public.party_admin_set(p_eid int, p_email text, p_add boolean)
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
    if p_eid is null or p_add is null or nullif(btrim(p_email), '') is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    -- Super admins and the party's organizer (202612230038). Other team members can't change the team.
    if not wallet_private.can_manage_team(v_actor, p_eid) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if not exists (select 1 from wallet.events e where e.eid = p_eid) then
        return wallet_private.err('NOT_FOUND');
    end if;
    select u.id into v_target
      from auth.users u
     where lower(u.email) = lower(btrim(p_email)) and not coalesce(u.is_anonymous, false)
     order by u.email_confirmed_at nulls last, u.id
     limit 1;
    if v_target is null then
        return wallet_private.err('NO_SUCH_USER');
    end if;

    if p_add then
        begin
            insert into wallet.party_admins (eid, user_id, added_by) values (p_eid, v_target, v_actor)
            on conflict (eid, user_id) do nothing;
            v_changed := found;
        exception when sqlstate 'RVR05' then
            return wallet_private.err('TOO_MANY_RECEIVERS');
        end;
    else
        -- Only a super admin can remove the organizer.
        if not wallet_private.is_admin(v_actor) and wallet_private.is_party_organizer(v_target, p_eid) then
            return wallet_private.err('NOT_ADMIN');
        end if;
        delete from wallet.party_admins pa where pa.eid = p_eid and pa.user_id = v_target;
        v_changed := found;
    end if;
    if v_changed then
        insert into wallet.admin_role_log (actor, target, action)
        values (v_actor, v_target, case when p_add then 'party_add' else 'party_remove' end);
    end if;
    return jsonb_build_object('ok', true);
end;
$$;

create or replace function public.party_sales(p_eid int)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
    v_ref     text;
    v_passes  jsonb;
    v_result  jsonb;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if p_eid is null or not wallet_private.is_party_admin(v_actor, p_eid) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    select e.event_ref into v_ref from wallet.events e where e.eid = p_eid and e.deleted_at is null;
    if v_ref is null then
        return wallet_private.err('NOT_FOUND');
    end if;
    -- Sales are for people who can edit the party (202612230038).
    if not wallet_private.can_edit_party(v_actor, v_ref) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    select coalesce(p.passes, '[]'::jsonb) into v_passes from public.parties p where p.id = v_ref;
    v_passes := coalesce(v_passes, '[]'::jsonb);

    with t as (
        select tk.tier->>'id' as tier_id, tk.tier->>'name' as tier_name, tk.quantity, tk.total, tk.status,
               tk.payment_status, tk.booked_at
          from public.tickets tk
         where tk.event_id = v_ref
    ), sold as (
        select * from t where payment_status = 'paid' and status in ('Confirmed', 'Used')
    ), pass as (
        select pp->>'id' as id, pp->>'name' as name, (pp->>'price')::numeric::int as price,
               (pp->>'capacity')::numeric::int as capacity, ord
          from jsonb_array_elements(v_passes) with ordinality as x(pp, ord)
    ), per_tier as (
        select coalesce(p.id, s.tier_id) as id,
               coalesce(p.name, max(s.tier_name)) as name,
               p.price, p.capacity, coalesce(p.ord, 1000) as ord,
               coalesce(sum(s.quantity), 0)::int as sold,
               coalesce(sum(s.total), 0)::bigint as revenue,
               coalesce(sum(s.quantity) filter (where s.status = 'Used'), 0)::int as checked_in
          from pass p
          full join sold s on s.tier_id = p.id
         group by coalesce(p.id, s.tier_id), p.name, p.price, p.capacity, p.ord
    ), pending as (
        select tier_id, sum(quantity)::int as held
          from t
         where payment_status = 'pending' and status = 'Pending' and booked_at > now() - interval '30 minutes'
         group by 1
    ), days as (
        select (booked_at at time zone 'Asia/Kolkata')::date as day,
               sum(quantity)::int as tickets, sum(total)::bigint as revenue, count(*)::int as orders
          from sold
         group by 1
    ), recent as (
        select tier_name, quantity, total, booked_at, status
          from sold
         order by booked_at desc
         limit 10
    )
    select jsonb_build_object(
        'ok', true,
        'party', v_ref,
        'orders', (select count(*) from sold),
        'tickets', (select coalesce(sum(quantity), 0) from sold),
        'revenue', (select coalesce(sum(total), 0) from sold),
        'checked_in', (select coalesce(sum(quantity), 0) from sold where status = 'Used'),
        'pending_tickets', (select coalesce(sum(held), 0) from pending),
        'refunded_tickets', (select coalesce(sum(quantity), 0) from t where status = 'Cancelled'),
        'refunded_amount', (select coalesce(sum(total), 0) from t where status = 'Cancelled'),
        'tiers', coalesce((
            select jsonb_agg(jsonb_build_object(
                       'id', pt.id, 'name', pt.name, 'price', pt.price, 'capacity', pt.capacity,
                       'sold', pt.sold, 'revenue', pt.revenue, 'checked_in', pt.checked_in,
                       'held', coalesce(pe.held, 0))
                   order by pt.ord, pt.name)
              from per_tier pt left join pending pe on pe.tier_id = pt.id
             where pt.id is not null), '[]'::jsonb),
        'days', coalesce((
            select jsonb_agg(jsonb_build_object('day', d.day, 'tickets', d.tickets, 'revenue', d.revenue,
                                                'orders', d.orders) order by d.day)
              from days d), '[]'::jsonb),
        'recent', coalesce((
            select jsonb_agg(jsonb_build_object('tier', r.tier_name, 'quantity', r.quantity, 'total', r.total,
                                                'at', r.booked_at, 'used', r.status = 'Used') order by r.booked_at desc)
              from recent r), '[]'::jsonb))
      into v_result;
    return v_result;
end;
$$;

create or replace function public.organizer_overview()
 returns jsonb
 language plpgsql
 stable security definer
 set search_path to ''
as $$
declare
    v_user    uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_user);
    v_super   boolean;
    v_pass    boolean;
    v_parties jsonb;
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

    with ev as (                                   -- the parties this person may see
        select e.eid, e.event_ref, e.name, e.starts_at, e.status
          from wallet.events e
         where e.deleted_at is null
           and (v_super or exists (select 1 from wallet.party_admins pa
                                    where pa.eid = e.eid and pa.user_id = v_user))
    ), rc as (                                     -- token payments per team member
        select r.eid, r.admin_user, sum(r.amount)::bigint as total, count(*)::int as receipts,
               max(r.accepted_at) as last_at
          from wallet.admin_receipts r
         where r.eid in (select eid from ev)
         group by 1, 2
    ), tk as (                                     -- door scans per team member
        select t.event_id, t.used_by, sum(t.quantity)::int as checked_in, count(*)::int as check_ins
          from public.tickets t
         where t.status = 'Used' and t.used_by is not null
           and t.event_id in (select event_ref from ev)
         group by 1, 2
    ), ct as (                                     -- people inside / expected per party
        select t.event_id,
               coalesce(sum(t.quantity) filter (where t.status = 'Used'), 0)::int as admitted,
               coalesce(sum(t.quantity) filter (where t.payment_status = 'paid'
                                                  and t.status in ('Confirmed', 'Used')), 0)::int as expected
          from public.tickets t
         where t.event_id in (select event_ref from ev)
         group by 1
    ), pa as (
        select pa.eid, pa.user_id, pa.can_edit from wallet.party_admins pa where pa.eid in (select eid from ev)
    ), mem as (                                    -- everyone who belongs on the team list
        select eid, user_id from pa
        union select eid, admin_user from rc
        union select e.eid, tk.used_by from tk join ev e on e.event_ref = tk.event_id
    ), adm as (
        select m.eid,
               jsonb_agg(jsonb_build_object(
                   'user_id', m.user_id, 'email', u.email,
                   'name', nullif(btrim(pr.display_name), ''),
                   'total', coalesce(rc.total, 0), 'receipts', coalesce(rc.receipts, 0),
                   'last_at', rc.last_at,
                   'checked_in', coalesce(tk.checked_in, 0), 'check_ins', coalesce(tk.check_ins, 0),
                   'is_party_admin', p2.user_id is not null,
                   'can_edit', coalesce(p2.can_edit, false) or wallet_private.is_party_organizer(m.user_id, m.eid),
                   'is_organizer', wallet_private.is_party_organizer(m.user_id, m.eid))
                   order by coalesce(rc.total, 0) desc, coalesce(tk.checked_in, 0) desc, u.email, m.user_id) as admins
          from mem m
          join ev e on e.eid = m.eid
          left join rc on rc.eid = m.eid and rc.admin_user is not distinct from m.user_id
          left join tk on tk.event_id = e.event_ref and tk.used_by = m.user_id
          left join pa p2 on p2.eid = m.eid and p2.user_id = m.user_id
          left join auth.users u on u.id = m.user_id
          left join public.profiles pr on pr.id = m.user_id
         group by m.eid
    ), tot as (
        select eid, sum(total)::bigint as total from rc group by eid
    )
    select jsonb_agg(jsonb_build_object(
               'eid', e.eid, 'event_ref', e.event_ref, 'name', e.name, 'starts_at', e.starts_at,
               'status', e.status,
               'total', coalesce(tot.total, 0),
               'admitted', coalesce(ct.admitted, 0),
               'expected', coalesce(ct.expected, 0),
               'can_edit', wallet_private.can_edit_party(v_user, e.event_ref),
               'can_manage', wallet_private.can_manage_team(v_user, e.eid),
               'admins', coalesce(adm.admins, '[]'::jsonb))
               order by e.starts_at, e.eid)
      into v_parties
      from ev e
      left join tot on tot.eid = e.eid
      left join ct on ct.event_id = e.event_ref
      left join adm on adm.eid = e.eid;

    return jsonb_build_object(
        'ok', true,
        'role', case when v_super then 'super_admin' else 'admin' end,
        'has_party_pass', v_pass,
        'parties', coalesce(v_parties, '[]'::jsonb));
end;
$$;
