-- Undo 0022 (deleted parties stay deleted; their events rows lose the deleted mark).
drop function public.party_delete(text);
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
    if not wallet_private.is_admin(v_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if p_eid is null or p_add is null or nullif(btrim(p_email), '') is null then
        return wallet_private.err('BAD_REQUEST');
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

alter table wallet.events drop column deleted_at;
