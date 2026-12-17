-- Community moderation (2026-12-16): report a post, auto-hide at 3 distinct reporters, admin hide/unhide,
-- a hidden-posts list for moderators, and a "may I moderate this party" check for the app.
--
-- ADDITIVE ONLY. The community backend (community_posts, community_feed, community_post, ...) is shared with the
-- ravers.in website and the iOS build and is not defined in this repo. This file creates five new objects and
-- touches nothing else. Function bodies are plpgsql so the local suite (which has no community tables) still
-- applies it; the foreign key to community_posts is added in a guarded block.

create table if not exists public.community_reports (
    post_id     uuid not null,
    reporter_id uuid not null references auth.users (id) on delete cascade,
    reason      text not null default '' check (char_length(reason) <= 200),
    created_at  timestamptz not null default now(),
    primary key (post_id, reporter_id)
);
create index if not exists community_reports_reporter_idx on public.community_reports (reporter_id, created_at);

do $$
begin
    if to_regclass('public.community_posts') is not null
       and not exists (select 1 from pg_constraint where conname = 'community_reports_post_id_fkey'
                          and conrelid = 'public.community_reports'::regclass) then
        alter table public.community_reports
            add constraint community_reports_post_id_fkey
            foreign key (post_id) references public.community_posts (id) on delete cascade;
    end if;
end
$$;

alter table public.community_reports enable row level security;
revoke all on public.community_reports from anon, authenticated;

drop trigger if exists rate_limit on public.community_reports;
create trigger rate_limit before insert on public.community_reports
    for each row execute function wallet_private.rate_limit('reporter_id', 'created_at', '20', '600');

-- ── Report ────────────────────────────────────────────────────────────────────────────────
create or replace function public.community_report(p_post uuid, p_reason text default null)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_me     uuid := community_private.actor();
    v_post   public.community_posts%rowtype;
    v_count  int;
    v_hidden boolean;
begin
    if p_post is null then
        return wallet_private.err('NOT_FOUND');
    end if;
    select * into v_post from public.community_posts where id = p_post for update;
    if not found or v_post.hidden or social_private.blocked_between(v_me, v_post.author_id) then
        return wallet_private.err('NOT_FOUND');
    end if;
    if v_post.author_id = v_me then
        return wallet_private.err('OWN_POST');
    end if;
    insert into public.community_reports (post_id, reporter_id, reason)
    values (p_post, v_me, coalesce(community_private.clean(p_reason, 200), ''))
    on conflict do nothing;
    select count(*) into v_count from public.community_reports where post_id = p_post;
    v_hidden := v_count >= 3;
    if v_hidden then
        update public.community_posts set hidden = true where id = p_post;
    end if;
    return jsonb_build_object('ok', true, 'hidden', v_hidden);
end;
$$;

-- ── Admin hide / unhide ───────────────────────────────────────────────────────────────────
create or replace function public.community_hide(p_post uuid, p_hidden boolean)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_me    uuid := community_private.actor();
    v_post  public.community_posts%rowtype;
    v_eid   int;
    v_super boolean := wallet_private.is_admin(v_me);
begin
    if p_post is null or p_hidden is null then
        return wallet_private.err('NOT_FOUND');
    end if;
    select * into v_post from public.community_posts where id = p_post for update;
    if not found then
        -- Do not reveal whether an id exists to people who cannot moderate.
        return wallet_private.err(case when v_super then 'NOT_FOUND' else 'NOT_ADMIN' end);
    end if;
    if not v_super then
        select e.eid into v_eid from wallet.events e
         where e.event_ref = v_post.party_id and e.deleted_at is null
         order by e.eid limit 1;
        if v_eid is null or not wallet_private.is_party_admin(v_me, v_eid) then
            return wallet_private.err('NOT_ADMIN');
        end if;
    end if;
    update public.community_posts set hidden = p_hidden where id = p_post;
    if not p_hidden then
        delete from public.community_reports where post_id = p_post;
    end if;
    return jsonb_build_object('ok', true, 'hidden', p_hidden);
end;
$$;

-- ── Hidden posts list ─────────────────────────────────────────────────────────────────────
create or replace function public.community_hidden(p_party text default null)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_me    uuid := community_private.actor();
    v_super boolean := wallet_private.is_admin(v_me);
    v_items jsonb;
begin
    if not v_super then
        if p_party is not null and not exists (
            select 1 from wallet.events e join wallet.party_admins pa on pa.eid = e.eid
             where e.event_ref = p_party and e.deleted_at is null and pa.user_id = v_me) then
            return wallet_private.err('NOT_ADMIN');
        end if;
        if p_party is null and not exists (select 1 from wallet.party_admins pa where pa.user_id = v_me) then
            return wallet_private.err('NOT_ADMIN');
        end if;
    end if;

    select coalesce(jsonb_agg(x.item order by x.created_at desc), '[]'::jsonb) into v_items
      from (
        select p.created_at,
               jsonb_build_object(
                   'id', p.id, 'party_id', p.party_id, 'party_name', pt.name, 'kind', p.kind,
                   'category', p.category, 'body', p.body, 'created_at', p.created_at,
                   'author', community_private.person(p.author_id),
                   'report_count', (select count(*) from public.community_reports r where r.post_id = p.id)::int,
                   'reasons', coalesce((select jsonb_agg(r.reason order by r.created_at)
                                          from public.community_reports r
                                         where r.post_id = p.id and r.reason <> ''), '[]'::jsonb)) as item
          from public.community_posts p
          left join public.parties pt on pt.id = p.party_id
         where p.hidden
           and (p_party is null or p.party_id = p_party)
           and (v_super or exists (
                   select 1 from wallet.events e join wallet.party_admins pa on pa.eid = e.eid
                    where e.event_ref = p.party_id and e.deleted_at is null and pa.user_id = v_me))
         order by p.created_at desc
         limit 100
      ) x;
    return jsonb_build_object('ok', true, 'items', v_items);
end;
$$;

-- ── Moderator check ───────────────────────────────────────────────────────────────────────
create or replace function public.community_moderator(p_party text)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_me uuid := auth.uid();
begin
    if v_me is null then
        raise exception 'Sign in again.' using errcode = '42501';
    end if;
    return jsonb_build_object('ok', true, 'moderator',
        wallet_private.is_admin(v_me)
        or (p_party is not null and exists (
                select 1 from wallet.events e join wallet.party_admins pa on pa.eid = e.eid
                 where e.event_ref = p_party and e.deleted_at is null and pa.user_id = v_me)));
end;
$$;

revoke all on function public.community_report(uuid, text) from public, anon;
revoke all on function public.community_hide(uuid, boolean) from public, anon;
revoke all on function public.community_hidden(text) from public, anon;
revoke all on function public.community_moderator(text) from public, anon;
grant execute on function public.community_report(uuid, text) to authenticated;
grant execute on function public.community_hide(uuid, boolean) to authenticated;
grant execute on function public.community_hidden(text) to authenticated;
grant execute on function public.community_moderator(text) to authenticated;
