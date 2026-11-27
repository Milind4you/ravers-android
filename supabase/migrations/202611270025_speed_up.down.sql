-- Undo 0025: put back the per-row versions of the four functions, drop the helper views and new indexes.
create or replace function public.get_partner_candidates()
 returns setof jsonb language plpgsql stable security definer set search_path to ''
as $function$
begin
    if not social_private.partner_eligible(auth.uid()) then
        raise exception 'Partner access requires an eligible purchase.' using errcode = '42501';
    end if;
    return query select social_private.profile_card(p.id) from public.profiles p
        where p.id <> auth.uid() and p.is_discoverable and p.is_profile_complete
        and btrim(p.display_name) <> '' and social_private.partner_eligible(p.id)
        and not social_private.blocked_between(auth.uid(), p.id)
        and not exists (select 1 from public.partner_swipes s
            where s.swiper_id = auth.uid() and s.target_id = p.id)
        order by p.created_at, p.id limit 40;
end;
$function$;

create or replace function public.get_partner_matches()
 returns table(id uuid, matched_at timestamp with time zone, chat_unlocks_at timestamp with time zone, raver jsonb)
 language sql stable security definer set search_path to ''
as $function$
    select m.id, m.matched_at, m.chat_unlocks_at,
        social_private.profile_card(case when m.user_a = auth.uid() then m.user_b else m.user_a end)
    from public.partner_matches m where social_private.can_read_match(m.id)
    order by m.matched_at desc;
$function$;

create or replace function public.party_pass_remaining()
 returns jsonb language sql stable security definer set search_path to ''
as $function$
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
$function$;

create or replace function public.organizer_overview()
 returns jsonb language plpgsql stable security definer set search_path to ''
as $function$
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
$function$;

drop view if exists social_private.profile_cards;
drop view if exists social_private.eligible_users;
drop index if exists public.profiles_deck_idx;
drop index if exists public.parties_status_starts_idx;
drop index if exists public.tickets_used_by_event_idx;
drop index if exists public.vault_items_user_created_idx;
drop index if exists public.partner_messages_match_created_id_idx;
create index if not exists partner_messages_thread on public.partner_messages (match_id, created_at desc);
