-- Offline friends group keys (2026-12-21).
--
-- Friends groups can chat over the Bluetooth mesh with no internet (docs/offline-groups-protocol.md). Every
-- offline message is encrypted with the group key and signed with the sender's account key. The server only hands
-- out keys; offline messages never reach it.
--
-- Additive only: two new tables, one trigger on community_group_members, three new functions. Nothing existing
-- changes, so the website and the iOS app keep working as before.
--
-- public.community_group_keys     one 32-byte AES-256 key per (group, epoch). Epoch 1 is made the first time a
--                                 member asks. When anyone leaves (or is removed from) a group, the current key is
--                                 retired and epoch + 1 is made, so the person who left cannot read later messages.
-- public.community_member_keys    each account's Ed25519 public key (32 bytes). The private half never leaves the
--                                 phone. Setting it again (new phone) replaces it.
--
-- public.community_set_member_key(p_key text): base64 of 32 bytes. {ok}, else {ok:false, code:'BAD_KEY'}.
-- public.community_group_key(p_group uuid): {ok, group_id, epoch, key, previous:[{epoch, key, retired_at}],
--   members:[{user_id, name, public_key}]}. key and public_key are base64; public_key is null for a member who has
--   not opened the app since this release. previous holds keys retired in the last 12 hours, so messages sent just
--   before a rotation still open. Raises NOT_MEMBER (42501) like community_group_messages for anyone else.
--
-- Both tables have RLS on and no policies: only these security definer functions read or write them.

create table if not exists public.community_group_keys (
    group_id uuid not null references public.community_groups (id) on delete cascade,
    epoch integer not null check (epoch >= 1),
    key bytea not null check (octet_length(key) = 32),
    created_at timestamptz not null default now(),
    retired_at timestamptz,
    primary key (group_id, epoch)
);
alter table public.community_group_keys enable row level security;
revoke all on public.community_group_keys from anon, authenticated;

create table if not exists public.community_member_keys (
    user_id uuid primary key references auth.users (id) on delete cascade,
    public_key bytea not null check (octet_length(public_key) = 32),
    updated_at timestamptz not null default now()
);
alter table public.community_member_keys enable row level security;
revoke all on public.community_member_keys from anon, authenticated;

-- Retires the current key and makes the next epoch. Does nothing for a group that is gone or has no key yet
-- (its first key is made on first use).
create or replace function community_private.rotate_group_key(p_group uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_epoch integer;
begin
    if not exists (select 1 from public.community_groups g where g.id = p_group) then
        return;
    end if;
    select max(k.epoch) into v_epoch from public.community_group_keys k where k.group_id = p_group;
    if v_epoch is null then
        return;
    end if;
    update public.community_group_keys set retired_at = now()
     where group_id = p_group and retired_at is null;
    insert into public.community_group_keys (group_id, epoch, key)
    values (p_group, v_epoch + 1, extensions.gen_random_bytes(32))
    on conflict do nothing;
end;
$$;
revoke all on function community_private.rotate_group_key(uuid) from public, anon, authenticated;

create or replace function community_private.on_group_member_left()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    perform community_private.rotate_group_key(old.group_id);
    return null;
end;
$$;
revoke all on function community_private.on_group_member_left() from public, anon, authenticated;

drop trigger if exists community_group_key_rotate on public.community_group_members;
create trigger community_group_key_rotate
    after delete on public.community_group_members
    for each row execute function community_private.on_group_member_left();

create or replace function public.community_set_member_key(p_key text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_me uuid := community_private.actor();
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
    insert into public.community_member_keys (user_id, public_key, updated_at)
    values (v_me, v_key, now())
    on conflict (user_id) do update set public_key = excluded.public_key, updated_at = now()
     where public.community_member_keys.public_key is distinct from excluded.public_key;
    return jsonb_build_object('ok', true);
end;
$$;
revoke all on function public.community_set_member_key(text) from public, anon;
grant execute on function public.community_set_member_key(text) to authenticated;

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
                       'public_key', encode(mk.public_key, 'base64'))
                   order by m.joined_at)
              from public.community_group_members m
              left join public.community_member_keys mk on mk.user_id = m.user_id
             where m.group_id = p_group
               and not social_private.blocked_between(v_me, m.user_id)), '[]'::jsonb));
end;
$$;
revoke all on function public.community_group_key(uuid) from public, anon;
grant execute on function public.community_group_key(uuid) to authenticated;
