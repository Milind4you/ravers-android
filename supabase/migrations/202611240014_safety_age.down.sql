-- Reverses 202611240014_safety_age.sql: restores the previous Partner functions and drops the
-- age, block and report objects (their data is lost).

begin;

create or replace function social_private.partner_eligible(p_user uuid) returns boolean
language sql stable security definer set search_path = '' as $$
    select exists (select 1 from auth.users u where u.id = p_user
        and u.email_confirmed_at is not null and coalesce(u.email, '') <> ''
        and not coalesce(u.is_anonymous, false)) and (
        exists (select 1 from public.orders o where o.user_id = p_user
            and o.payment_status in ('pending', 'paid') and o.status <> 'Cancelled'
            and jsonb_array_length(o.items) > 0)
        or exists (select 1 from public.tickets t where t.user_id = p_user
            and t.payment_status = 'paid' and t.status = 'Confirmed'));
$$;

create or replace function public.get_partner_candidates() returns setof jsonb
language plpgsql stable security definer set search_path = '' as $$
begin
    if not social_private.partner_eligible(auth.uid()) then
        raise exception 'Partner access requires an eligible purchase.' using errcode = '42501';
    end if;
    return query select social_private.profile_card(p.id) from public.profiles p
        where p.id <> auth.uid() and p.is_discoverable and p.is_profile_complete
        and btrim(p.display_name) <> '' and social_private.partner_eligible(p.id)
        and not exists (select 1 from public.partner_swipes s
            where s.swiper_id = auth.uid() and s.target_id = p.id)
        order by p.created_at, p.id limit 40;
end;
$$;

create or replace function public.record_partner_swipe(p_target uuid, p_action text) returns void
language plpgsql security definer set search_path = '' as $$
declare actor uuid := auth.uid(); first_user uuid; second_user uuid;
begin
    if actor is null or actor = p_target or p_action is null or p_action not in ('like', 'pass')
        or not social_private.partner_eligible(actor) then
        raise exception 'Invalid swipe.' using errcode = '42501';
    end if;
    if not exists (select 1 from public.profiles p where p.id = p_target
        and p.is_discoverable and p.is_profile_complete and btrim(p.display_name) <> '')
        or not social_private.partner_eligible(p_target) then
        raise exception 'This profile is no longer available.' using errcode = '42501';
    end if;
    first_user := least(actor, p_target); second_user := greatest(actor, p_target);
    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(first_user::text || second_user::text, 0));
    insert into public.partner_swipes(swiper_id, target_id, action) values(actor, p_target, p_action)
        on conflict(swiper_id, target_id) do update set action = excluded.action;
    if p_action = 'like' and exists (select 1 from public.partner_swipes s
        where s.swiper_id = p_target and s.target_id = actor and s.action = 'like') then
        insert into public.partner_matches(user_a, user_b) values(first_user, second_user)
            on conflict(user_a, user_b) do nothing;
    end if;
end;
$$;

create or replace function social_private.can_read_match(p_match uuid) returns boolean
language sql stable security definer set search_path = '' as $$
    select exists (select 1 from public.partner_matches m where m.id = p_match
        and (select auth.uid()) in (m.user_a, m.user_b) and m.ended_at is null
        and social_private.partner_eligible(m.user_a) and social_private.partner_eligible(m.user_b));
$$;

create or replace function social_private.profile_card(p_user uuid) returns jsonb
language sql stable security definer set search_path = '' as $$
    select jsonb_build_object('id', p.id, 'name', p.display_name, 'age', 0,
        'distanceKm', 0, 'imageName', coalesce(p.avatar_path, ''),
        'genres', coalesce(pr.genres, '{}'), 'artists', coalesce(pr.favorite_artists, '{}'),
        'anthem', p.personality, 'bio', p.personality,
        'city', case when coalesce(pr.show_my_area, true) then p.city else null end)
    from public.profiles p left join public.profile_preferences pr on pr.user_id = p.id
    where p.id = p_user;
$$;

drop function public.report_partner(uuid, text, text);
drop function public.my_age_status();
drop function public.confirm_adult(date);
drop function social_private.blocked_between(uuid, uuid);
drop function social_private.is_adult(uuid);
drop table public.partner_reports;
drop table public.partner_blocks;
drop table public.profile_age;

commit;
