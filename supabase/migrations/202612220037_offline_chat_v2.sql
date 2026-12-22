-- Offline chat version 2 (2026-12-22): one signing key per phone, and voice notes in friends groups.
--
-- Additive: two new tables, one private bucket with its two policies, new functions. Two functions made in
-- 202612210036_offline_group_keys.sql are replaced; they keep every field and answer they had, so app builds
-- already out keep working. The website uses none of this.
--
-- public.community_device_keys    the Ed25519 public key of each phone an account is signed in on, at most 5. The
--                                 private half never leaves the phone. A phone marked as lost keeps its row with
--                                 removed_at set, so the sign-in it had cannot fetch group keys or add itself again.
--                                 Signing in on it again (a new session) lifts that.
-- public.community_member_keys    stays as the account's latest phone, for older app builds that know one key each.
--
-- public.community_set_device_key(p_key text, p_name text): {ok}, else {ok:false, code: BAD_KEY | DEVICE_REMOVED}.
-- public.community_my_devices(): {ok, devices:[{public_key, name, last_seen_at}]}, latest first.
-- public.community_remove_device(p_key text, p_lost boolean): p_lost makes a new key for every group of the account,
--   as when someone leaves. Signing out passes false: the phone clears itself. {ok}, else NOT_FOUND, TOO_MANY.
-- public.community_group_key(p_group uuid): as before, and each member also has public_keys, a list with every phone.
--
-- public.community_group_voice_notes   voice notes, apart from community_group_messages so the website and older
--                                      builds never meet a message kind they do not know.
-- public.community_send_voice(...) and public.community_group_voice(p_group, p_before): like community_send_item and
--   community_group_messages. The sound is an .m4a file of up to 60 seconds in the private bucket group-voice.
--
-- Both tables have RLS on and no policies: only these security definer functions read or write them.

create table if not exists public.community_device_keys (
    user_id uuid not null references auth.users (id) on delete cascade,
    public_key bytea not null check (octet_length(public_key) = 32),
    name text check (char_length(name) <= 40),
    session_id text,
    added_at timestamptz not null default now(),
    last_seen_at timestamptz not null default now(),
    removed_at timestamptz,
    primary key (user_id, public_key)
);
alter table public.community_device_keys enable row level security;
revoke all on public.community_device_keys from anon, authenticated;

insert into public.community_device_keys (user_id, public_key, added_at, last_seen_at)
select k.user_id, k.public_key, k.updated_at, k.updated_at from public.community_member_keys k
on conflict do nothing;

-- True when the sign-in making this call belongs to a phone its owner marked as lost.
create or replace function community_private.device_removed(p_user uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (select 1 from public.community_device_keys d
                    where d.user_id = p_user and d.removed_at is not null
                      and d.session_id = auth.jwt() ->> 'session_id');
$$;
revoke all on function community_private.device_removed(uuid) from public, anon, authenticated;

create or replace function community_private.put_device_key(p_user uuid, p_key text, p_name text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_key bytea;
begin
    begin
        v_key := decode(p_key, 'base64');
    exception when others then
        return jsonb_build_object('ok', false, 'code', 'BAD_KEY');
    end;
    if v_key is null or octet_length(v_key) <> 32 then
        return jsonb_build_object('ok', false, 'code', 'BAD_KEY');
    end if;
    perform pg_advisory_xact_lock(hashtextextended('community_device_keys:' || p_user::text, 0));
    if community_private.device_removed(p_user) then
        return jsonb_build_object('ok', false, 'code', 'DEVICE_REMOVED');
    end if;
    insert into public.community_device_keys as d (user_id, public_key, name, session_id)
    values (p_user, v_key, left(nullif(btrim(p_name), ''), 40), auth.jwt() ->> 'session_id')
    on conflict (user_id, public_key) do update
       set name = coalesce(excluded.name, d.name), session_id = excluded.session_id,
           last_seen_at = now(), removed_at = null;
    -- At most 5 phones: the ones not seen for longest make room.
    delete from public.community_device_keys d
     where d.user_id = p_user and d.removed_at is null and d.public_key <> v_key
       and d.public_key not in (
           select o.public_key from public.community_device_keys o
            where o.user_id = p_user and o.removed_at is null and o.public_key <> v_key
            order by o.last_seen_at desc, o.public_key limit 4);
    insert into public.community_member_keys (user_id, public_key, updated_at)
    values (p_user, v_key, now())
    on conflict (user_id) do update set public_key = excluded.public_key, updated_at = now()
     where public.community_member_keys.public_key is distinct from excluded.public_key;
    return jsonb_build_object('ok', true);
end;
$$;
revoke all on function community_private.put_device_key(uuid, text, text) from public, anon, authenticated;

create or replace function public.community_set_device_key(p_key text, p_name text default null)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
begin
    return community_private.put_device_key(community_private.actor(), p_key, p_name);
end;
$$;
revoke all on function public.community_set_device_key(text, text) from public, anon;
grant execute on function public.community_set_device_key(text, text) to authenticated;

-- Older app builds call this one. Same answers as before; the phone now also gets its place in the list.
create or replace function public.community_set_member_key(p_key text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
begin
    return community_private.put_device_key(community_private.actor(), p_key, null);
end;
$$;
revoke all on function public.community_set_member_key(text) from public, anon;
grant execute on function public.community_set_member_key(text) to authenticated;

create or replace function public.community_my_devices()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_me uuid := community_private.actor();
begin
    return jsonb_build_object('ok', true, 'devices', coalesce((
        select jsonb_agg(jsonb_build_object('public_key', encode(d.public_key, 'base64'), 'name', d.name,
                                            'last_seen_at', d.last_seen_at) order by d.last_seen_at desc)
          from public.community_device_keys d
         where d.user_id = v_me and d.removed_at is null), '[]'::jsonb));
end;
$$;
revoke all on function public.community_my_devices() from public, anon;
grant execute on function public.community_my_devices() to authenticated;

create or replace function public.community_remove_device(p_key text, p_lost boolean default true)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_me uuid := community_private.actor();
    v_key bytea;
    v_next bytea;
begin
    begin
        v_key := decode(p_key, 'base64');
    exception when others then
        return jsonb_build_object('ok', false, 'code', 'NOT_FOUND');
    end;
    perform pg_advisory_xact_lock(hashtextextended('community_device_keys:' || v_me::text, 0));
    if community_private.device_removed(v_me)
       or not exists (select 1 from public.community_device_keys d
                       where d.user_id = v_me and d.public_key = v_key and d.removed_at is null) then
        return jsonb_build_object('ok', false, 'code', 'NOT_FOUND');
    end if;
    if coalesce(p_lost, true) then
        if (select count(*) from public.community_device_keys d
             where d.user_id = v_me and d.removed_at > now() - interval '1 day') >= 10 then
            return jsonb_build_object('ok', false, 'code', 'TOO_MANY');
        end if;
        update public.community_device_keys set removed_at = now() where user_id = v_me and public_key = v_key;
        perform community_private.rotate_group_key(m.group_id)
           from public.community_group_members m where m.user_id = v_me;
    else
        delete from public.community_device_keys where user_id = v_me and public_key = v_key;
    end if;
    -- Older builds know one key per account: point them at the latest phone that is left.
    select d.public_key into v_next from public.community_device_keys d
     where d.user_id = v_me and d.removed_at is null order by d.last_seen_at desc limit 1;
    if v_next is null then
        delete from public.community_member_keys where user_id = v_me and public_key = v_key;
    else
        update public.community_member_keys set public_key = v_next, updated_at = now()
         where user_id = v_me and public_key = v_key;
    end if;
    return jsonb_build_object('ok', true);
end;
$$;
revoke all on function public.community_remove_device(text, boolean) from public, anon;
grant execute on function public.community_remove_device(text, boolean) to authenticated;

create or replace function public.community_group_key(p_group uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_me uuid := community_private.actor();
    v_cur record;
begin
    if not exists (select 1 from public.community_group_members m
                    where m.group_id = p_group and m.user_id = v_me) then
        raise exception 'Join this group to read it.' using errcode = '42501', hint = 'NOT_MEMBER';
    end if;
    if community_private.device_removed(v_me) then
        raise exception 'This phone was removed from offline chat.' using errcode = '42501', hint = 'DEVICE_REMOVED';
    end if;
    -- Serialise first use so two members asking at once get the same epoch 1.
    perform pg_advisory_xact_lock(hashtextextended('community_group_key:' || p_group::text, 0));
    insert into public.community_group_keys (group_id, epoch, key)
    select p_group, 1, extensions.gen_random_bytes(32)
     where not exists (select 1 from public.community_group_keys k where k.group_id = p_group);
    select k.epoch, k.key into v_cur from public.community_group_keys k
     where k.group_id = p_group order by k.epoch desc limit 1;
    return jsonb_build_object(
        'ok', true,
        'group_id', p_group,
        'epoch', v_cur.epoch,
        'key', encode(v_cur.key, 'base64'),
        'previous', coalesce((
            select jsonb_agg(jsonb_build_object('epoch', k.epoch, 'key', encode(k.key, 'base64'), 'retired_at', k.retired_at)
                             order by k.epoch desc)
              from public.community_group_keys k
             where k.group_id = p_group and k.epoch < v_cur.epoch
               and k.retired_at > now() - interval '12 hours'), '[]'::jsonb),
        'members', coalesce((
            select jsonb_agg(jsonb_build_object(
                       'user_id', m.user_id,
                       'name', community_private.person(m.user_id) ->> 'name',
                       'public_key', encode(mk.public_key, 'base64'),
                       'public_keys', coalesce((
                           select jsonb_agg(encode(d.public_key, 'base64') order by d.last_seen_at desc)
                             from public.community_device_keys d
                            where d.user_id = m.user_id and d.removed_at is null), '[]'::jsonb))
                   order by m.joined_at)
              from public.community_group_members m
              left join public.community_member_keys mk on mk.user_id = m.user_id
             where m.group_id = p_group
               and not social_private.blocked_between(v_me, m.user_id)), '[]'::jsonb));
end;
$$;
revoke all on function public.community_group_key(uuid) from public, anon;
grant execute on function public.community_group_key(uuid) to authenticated;

-- Voice notes ------------------------------------------------------------------------------------------------------

create or replace function community_private.member_of_voice(p_name text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select case
        when p_name ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}[.]m4a$'
        then community_private.is_member(split_part(p_name, '/', 1)::uuid)
        else false
    end;
$$;
revoke all on function community_private.member_of_voice(text) from public, anon;
grant execute on function community_private.member_of_voice(text) to authenticated;

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('group-voice', 'group-voice', false, 262144, array['audio/mp4', 'audio/m4a', 'audio/x-m4a'])
on conflict (id) do nothing;

drop policy if exists group_voice_select on storage.objects;
create policy group_voice_select on storage.objects for select to authenticated
    using (bucket_id = 'group-voice' and community_private.member_of_voice(name));
drop policy if exists group_voice_insert on storage.objects;
create policy group_voice_insert on storage.objects for insert to authenticated
    with check (bucket_id = 'group-voice' and community_private.member_of_voice(name));

create table if not exists public.community_group_voice_notes (
    id uuid primary key,
    group_id uuid not null references public.community_groups (id) on delete cascade,
    sender_id uuid not null references auth.users (id) on delete cascade,
    media_path text not null check (media_path = group_id::text || '/' || id::text || '.m4a'),
    duration_ms integer not null check (duration_ms between 1 and 61000),
    sent_at timestamptz not null,
    created_at timestamptz not null default now()
);
create index if not exists community_group_voice_notes_group on public.community_group_voice_notes (group_id, created_at desc);
create index if not exists community_group_voice_notes_sender on public.community_group_voice_notes (sender_id, created_at);
alter table public.community_group_voice_notes enable row level security;
revoke all on public.community_group_voice_notes from anon, authenticated;

drop trigger if exists rate_limit on public.community_group_voice_notes;
create trigger rate_limit before insert on public.community_group_voice_notes
    for each row execute function wallet_private.rate_limit('sender_id', 'created_at', '30', '60');

create or replace function public.community_send_voice(p_group uuid, p_id uuid, p_duration_ms integer,
                                                       p_sent_at timestamptz default null)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_me uuid := community_private.actor();
    v_path text := p_group::text || '/' || p_id::text || '.m4a';
    v_sent timestamptz := p_sent_at;
begin
    if p_id is null or p_group is null or p_duration_ms is null or p_duration_ms not between 1 and 61000 then
        return jsonb_build_object('ok', false, 'code', 'BAD_REQUEST', 'field', 'duration');
    end if;
    if not exists (select 1 from public.community_group_members m where m.group_id = p_group and m.user_id = v_me) then
        return jsonb_build_object('ok', false, 'code', 'NOT_MEMBER');
    end if;
    -- Sent already: a retry after a lost answer.
    if exists (select 1 from public.community_group_voice_notes n where n.id = p_id) then
        return jsonb_build_object('ok', true, 'id', p_id);
    end if;
    if not exists (select 1 from storage.objects o where o.bucket_id = 'group-voice' and o.name = v_path) then
        return jsonb_build_object('ok', false, 'code', 'BAD_REQUEST', 'field', 'media_path');
    end if;
    -- Offline messages keep their own time, within reason.
    if v_sent is null or v_sent > now() + interval '5 minutes' or v_sent < now() - interval '7 days' then
        v_sent := now();
    end if;
    insert into public.community_group_voice_notes (id, group_id, sender_id, media_path, duration_ms, sent_at)
    values (p_id, p_group, v_me, v_path, p_duration_ms, v_sent)
    on conflict (id) do nothing;
    update public.community_groups set last_message_at = now() where id = p_group;
    return jsonb_build_object('ok', true, 'id', p_id);
end;
$$;
revoke all on function public.community_send_voice(uuid, uuid, integer, timestamptz) from public, anon;
grant execute on function public.community_send_voice(uuid, uuid, integer, timestamptz) to authenticated;

create or replace function public.community_group_voice(p_group uuid, p_before timestamptz default null)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_me uuid := auth.uid();
begin
    if v_me is null or not exists (select 1 from public.community_group_members m
                                    where m.group_id = p_group and m.user_id = v_me) then
        raise exception 'Join this group to read it.' using errcode = '42501', hint = 'NOT_MEMBER';
    end if;
    return coalesce((
        select jsonb_agg(row_to_json(x) order by x.created_at) from (
            select n.id, n.created_at, n.sender_id = v_me as is_mine,
                   community_private.person(n.sender_id) as sender,
                   'voice'::text as kind, ''::text as body, n.media_path, n.duration_ms, n.sent_at
              from public.community_group_voice_notes n
             where n.group_id = p_group
               and (p_before is null or n.created_at < p_before)
               and not social_private.blocked_between(v_me, n.sender_id)
             order by n.created_at desc limit 100) x), '[]'::jsonb);
end;
$$;
revoke all on function public.community_group_voice(uuid, timestamptz) from public, anon;
grant execute on function public.community_group_voice(uuid, timestamptz) to authenticated;
