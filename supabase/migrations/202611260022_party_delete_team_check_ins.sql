-- Party delete, team management by party admins, check-ins per team member.
--
-- * public.party_delete(p_id) (super admin only): removes a party page. Refused with HAS_SALES while it has
--   paid passes that weren't refunded (cancel it first: that refunds everyone). Unpaid bookings are
--   cancelled, its wallet.events row closed and marked deleted (kept for the money
--   records, hidden from the Organizer screens), its party admins removed.
--   -> {ok:true, id} | {ok:false, code: NOT_ADMIN | NOT_FOUND | HAS_SALES}
-- * public.party_admin_set: a party admin may now add / remove admins of their own party (was super admin only).
-- * public.organizer_overview(): each party gains admitted / expected (people checked in / on paid passes);
--   each admin gains checked_in (people they let in) and check_ins (passes they scanned); people who checked
--   guests in are listed too. Deleted parties are left out.
-- Reverse with 202611260022_party_delete_team_check_ins.down.sql.

alter table wallet.events add column deleted_at timestamptz;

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
                       'admitted', (wallet_private.check_in_counts(e.event_ref)->>'admitted')::int,
                       'expected', (wallet_private.check_in_counts(e.event_ref)->>'expected')::int,
                       'admins', coalesce((
                           select jsonb_agg(jsonb_build_object(
                                      'user_id', a.user_id, 'email', u.email,
                                      'name', nullif(btrim(pr.display_name), ''),
                                      'total', a.total, 'receipts', a.receipts, 'last_at', a.last_at,
                                      'checked_in', a.checked_in, 'check_ins', a.check_ins,
                                      'is_party_admin', exists (select 1 from wallet.party_admins pa
                                                                 where pa.eid = e.eid and pa.user_id = a.user_id))
                                  order by a.total desc, a.checked_in desc, u.email, a.user_id)
                             from (select m.user_id,
                                          (select coalesce(sum(r.amount), 0)::bigint from wallet.admin_receipts r
                                            where r.eid = e.eid and r.admin_user = m.user_id) as total,
                                          (select count(*)::int from wallet.admin_receipts r
                                            where r.eid = e.eid and r.admin_user = m.user_id) as receipts,
                                          (select max(r.accepted_at) from wallet.admin_receipts r
                                            where r.eid = e.eid and r.admin_user = m.user_id) as last_at,
                                          (select coalesce(sum(t.quantity), 0)::int from public.tickets t
                                            where t.event_id = e.event_ref and t.status = 'Used' and t.used_by = m.user_id) as checked_in,
                                          (select count(*)::int from public.tickets t
                                            where t.event_id = e.event_ref and t.status = 'Used' and t.used_by = m.user_id) as check_ins
                                     from (select pa.user_id from wallet.party_admins pa where pa.eid = e.eid
                                           union
                                           select r2.admin_user from wallet.admin_receipts r2 where r2.eid = e.eid
                                           union
                                           select t2.used_by from public.tickets t2
                                            where t2.event_id = e.event_ref and t2.status = 'Used' and t2.used_by is not null) m) a
                             left join auth.users u on u.id = a.user_id
                             left join public.profiles pr on pr.id = a.user_id), '[]'::jsonb))
                   order by e.starts_at, e.eid)
              from wallet.events e
             where e.deleted_at is null
               and (v_super
                    or exists (select 1 from wallet.party_admins pa where pa.eid = e.eid and pa.user_id = v_user))),
            '[]'::jsonb));
end;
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
    -- Super admins, and the party's own admins (they manage their team).
    if not wallet_private.is_party_admin(v_actor, p_eid) then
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
        insert into wallet.party_admins (eid, user_id, added_by) values (p_eid, v_target, v_actor)
        on conflict (eid, user_id) do nothing;
        v_changed := found;
    else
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

create function public.party_delete(p_id text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor uuid := wallet_private.party_actor();
    v_eid   int;
    v_res   jsonb;
begin
    if v_actor is null or not wallet_private.is_admin(v_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    perform 1 from public.parties pt where pt.id = p_id for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if exists (select 1 from public.tickets t
                where t.event_id = p_id and t.payment_status = 'paid' and t.status <> 'Cancelled') then
        return wallet_private.err('HAS_SALES');
    end if;

    update public.tickets t set status = 'Cancelled'
     where t.event_id = p_id and t.status <> 'Cancelled' and t.payment_status <> 'paid';
    select e.eid into v_eid from wallet.events e where e.event_ref = p_id for update;
    if v_eid is not null then
        if exists (select 1 from wallet.events e where e.eid = v_eid and e.status = 'open') then
            v_res := wallet_private.close_event(v_actor, v_eid, true);
            if (v_res->>'ok') is distinct from 'true' then
                raise exception 'party_delete: close_event failed for %: %', p_id, v_res;
            end if;
        end if;
        update wallet.events e set deleted_at = now() where e.eid = v_eid;
        delete from wallet.party_admins pa where pa.eid = v_eid;
    end if;
    delete from public.parties pt where pt.id = p_id;
    return jsonb_build_object('ok', true, 'id', p_id);
end;
$$;

revoke all on function public.party_delete(text) from public, anon, authenticated, service_role;
grant execute on function public.party_delete(text) to authenticated;
