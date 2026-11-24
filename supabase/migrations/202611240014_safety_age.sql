-- Launch safety: an 18+ age gate, server-side report & block for Partner, and paid-only Partner access.
--
-- public.profile_age            one row per user: birth_date, set once through confirm_adult(). Users can
--                               read their own row; nobody can write it directly (no grants), so the date
--                               can't be edited afterwards to get past the gate.
-- public.confirm_adult(date)    records the caller's birth date (once) and answers {ok, adult}. A date in
--                               the future or before 1900 is refused. An under-18 date is stored too, so a
--                               second try with an older date is refused (ALREADY_SET).
-- public.my_age_status()        {set, adult} for the caller.
-- public.partner_reports        reports, reviewed by the team (Supabase dashboard / service role).
-- public.partner_blocks         blocker -> blocked. Either direction hides both people from each other.
-- public.report_partner(...)    records a report, blocks, and ends any open match between the two.
-- social_private.is_adult(uuid) the gate the Partner functions use.
--
-- Partner changes: candidates and swipes need both people to be adults and not blocked either way;
-- partner_eligible now needs a PAID order (a pending, unpaid order no longer unlocks Partner);
-- profile_card shows the real age instead of 0.
--
-- Reverse with 202611240014_safety_age.down.sql.

begin;

create table public.profile_age (
    user_id      uuid primary key references auth.users(id) on delete cascade,
    birth_date   date not null,
    confirmed_at timestamptz not null default now(),
    check (birth_date >= date '1900-01-01')
);
alter table public.profile_age enable row level security;
revoke all on public.profile_age from anon, authenticated;
grant select on public.profile_age to authenticated;
create policy profile_age_read_own on public.profile_age for select to authenticated
    using (user_id = (select auth.uid()));

create function social_private.is_adult(p_user uuid) returns boolean
language sql stable security definer set search_path = '' as $$
    select exists (select 1 from public.profile_age a
        where a.user_id = p_user and a.birth_date <= (current_date - interval '18 years')::date);
$$;

create function public.confirm_adult(p_birth_date date) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    actor uuid := auth.uid();
    existing date;
begin
    if actor is null then
        raise exception 'Sign in again.' using errcode = '42501';
    end if;
    if p_birth_date is null or p_birth_date > current_date or p_birth_date < date '1900-01-01' then
        return jsonb_build_object('ok', false, 'code', 'INVALID_DATE');
    end if;
    select a.birth_date into existing from public.profile_age a where a.user_id = actor;
    if existing is not null then
        if existing <> p_birth_date then
            return jsonb_build_object('ok', false, 'code', 'ALREADY_SET',
                'adult', social_private.is_adult(actor));
        end if;
    else
        insert into public.profile_age(user_id, birth_date) values (actor, p_birth_date);
    end if;
    return jsonb_build_object('ok', true, 'adult', social_private.is_adult(actor));
end;
$$;

create function public.my_age_status() returns jsonb
language sql stable security definer set search_path = '' as $$
    select jsonb_build_object(
        'set', exists (select 1 from public.profile_age a where a.user_id = auth.uid()),
        'adult', social_private.is_adult(auth.uid()));
$$;

create table public.partner_blocks (
    blocker_id uuid not null references auth.users(id) on delete cascade,
    blocked_id uuid not null references auth.users(id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (blocker_id, blocked_id),
    check (blocker_id <> blocked_id)
);
create index partner_blocks_blocked on public.partner_blocks(blocked_id);

create table public.partner_reports (
    id          uuid primary key default gen_random_uuid(),
    reporter_id uuid not null references auth.users(id) on delete cascade,
    reported_id uuid not null references auth.users(id) on delete cascade,
    reason      text not null check (reason in ('fake', 'harassment', 'inappropriate', 'underage', 'spam', 'other')),
    details     text check (details is null or char_length(details) <= 1000),
    status      text not null default 'open' check (status in ('open', 'actioned', 'dismissed')),
    created_at  timestamptz not null default now(),
    reviewed_at timestamptz,
    review_note text,
    check (reporter_id <> reported_id)
);
create index partner_reports_open on public.partner_reports(created_at) where status = 'open';
create index partner_reports_reported on public.partner_reports(reported_id);

alter table public.partner_blocks enable row level security;
alter table public.partner_reports enable row level security;
revoke all on public.partner_blocks, public.partner_reports from anon, authenticated;
-- Writes go through report_partner only. The team reviews reports with the service role.

create function social_private.blocked_between(p_a uuid, p_b uuid) returns boolean
language sql stable security definer set search_path = '' as $$
    select exists (select 1 from public.partner_blocks b
        where (b.blocker_id = p_a and b.blocked_id = p_b) or (b.blocker_id = p_b and b.blocked_id = p_a));
$$;

create function public.report_partner(p_target uuid, p_reason text, p_details text default null)
returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    actor uuid := auth.uid();
    clean text := nullif(btrim(coalesce(p_details, '')), '');
    recent int;
begin
    if actor is null or p_target is null or actor = p_target then
        raise exception 'Invalid report.' using errcode = '42501';
    end if;
    if p_reason is null or p_reason not in ('fake', 'harassment', 'inappropriate', 'underage', 'spam', 'other') then
        return jsonb_build_object('ok', false, 'code', 'INVALID_REASON');
    end if;
    if not exists (select 1 from auth.users u where u.id = p_target) then
        return jsonb_build_object('ok', false, 'code', 'NOT_FOUND');
    end if;
    -- Flood guard: at most 20 reports a day per reporter. The block still happens.
    select count(*) into recent from public.partner_reports r
        where r.reporter_id = actor and r.created_at > now() - interval '1 day';
    if recent < 20 and not exists (select 1 from public.partner_reports r
            where r.reporter_id = actor and r.reported_id = p_target and r.status = 'open') then
        insert into public.partner_reports(reporter_id, reported_id, reason, details)
            values (actor, p_target, p_reason, left(clean, 1000));
    end if;
    insert into public.partner_blocks(blocker_id, blocked_id) values (actor, p_target)
        on conflict do nothing;
    update public.partner_matches set ended_at = now()
        where ended_at is null and user_a = least(actor, p_target) and user_b = greatest(actor, p_target);
    return jsonb_build_object('ok', true);
end;
$$;

revoke all on function social_private.is_adult(uuid), social_private.blocked_between(uuid, uuid) from public, anon;
grant execute on function social_private.is_adult(uuid), social_private.blocked_between(uuid, uuid) to authenticated;
revoke all on function public.confirm_adult(date), public.my_age_status(),
    public.report_partner(uuid, text, text) from public, anon;
grant execute on function public.confirm_adult(date), public.my_age_status(),
    public.report_partner(uuid, text, text) to authenticated;

-- Paid orders only (a pending, unpaid order used to unlock Partner), and adults only.
create or replace function social_private.partner_eligible(p_user uuid) returns boolean
language sql stable security definer set search_path = '' as $$
    select exists (select 1 from auth.users u where u.id = p_user
        and u.email_confirmed_at is not null and coalesce(u.email, '') <> ''
        and not coalesce(u.is_anonymous, false))
    and social_private.is_adult(p_user)
    and (
        exists (select 1 from public.orders o where o.user_id = p_user
            and o.payment_status = 'paid' and o.status <> 'Cancelled'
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
        and not social_private.blocked_between(auth.uid(), p.id)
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
        or not social_private.partner_eligible(p_target)
        or social_private.blocked_between(actor, p_target) then
        raise exception 'This profile is no longer available.' using errcode = '42501';
    end if;
    first_user := least(actor, p_target); second_user := greatest(actor, p_target);
    -- Serialize both directions of the same pair so simultaneous likes cannot miss a match.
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

-- A block also closes the chat, even if an old match row is somehow still open.
create or replace function social_private.can_read_match(p_match uuid) returns boolean
language sql stable security definer set search_path = '' as $$
    select exists (select 1 from public.partner_matches m where m.id = p_match
        and (select auth.uid()) in (m.user_a, m.user_b) and m.ended_at is null
        and not social_private.blocked_between(m.user_a, m.user_b)
        and social_private.partner_eligible(m.user_a) and social_private.partner_eligible(m.user_b));
$$;

create or replace function social_private.profile_card(p_user uuid) returns jsonb
language sql stable security definer set search_path = '' as $$
    select jsonb_build_object('id', p.id, 'name', p.display_name,
        'age', coalesce(extract(year from age(current_date, a.birth_date))::int, 0),
        'distanceKm', 0, 'imageName', coalesce(p.avatar_path, ''),
        'genres', coalesce(pr.genres, '{}'), 'artists', coalesce(pr.favorite_artists, '{}'),
        'anthem', p.personality, 'bio', p.personality,
        'city', case when coalesce(pr.show_my_area, true) then p.city else null end)
    from public.profiles p
    left join public.profile_preferences pr on pr.user_id = p.id
    left join public.profile_age a on a.user_id = p.id
    where p.id = p_user;
$$;

commit;
