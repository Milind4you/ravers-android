-- Reverses 202612210036_offline_group_keys.sql. Group keys and account public keys are deleted; offline messages
-- already on phones stay there, but phones can no longer fetch new keys, so offline group chat stops.

drop function if exists public.community_group_key(uuid);
drop function if exists public.community_set_member_key(text);
drop trigger if exists community_group_key_rotate on public.community_group_members;
drop function if exists community_private.on_group_member_left();
drop function if exists community_private.rotate_group_key(uuid);
drop table if exists public.community_member_keys;
drop table if exists public.community_group_keys;
