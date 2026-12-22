-- Reverses 202612220037_offline_chat_v2.sql. The two replaced functions go back to how
-- 202612210036_offline_group_keys.sql made them, so offline chat works again with one phone per account. The list of
-- phones and all voice notes sent online are deleted. The private bucket group-voice stays, closed to everyone,
-- because Supabase does not allow deleting buckets with SQL: remove it in the dashboard if it should go too.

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

drop function if exists public.community_group_voice(uuid, timestamptz);
drop function if exists public.community_send_voice(uuid, uuid, integer, timestamptz);
drop table if exists public.community_group_voice_notes;
drop policy if exists group_voice_insert on storage.objects;
drop policy if exists group_voice_select on storage.objects;
drop function if exists community_private.member_of_voice(text);
drop function if exists public.community_remove_device(text, boolean);
drop function if exists public.community_my_devices();
drop function if exists public.community_set_device_key(text, text);
drop function if exists community_private.put_device_key(uuid, text, text);
drop function if exists community_private.device_removed(uuid);
drop table if exists public.community_device_keys;
