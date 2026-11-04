-- Self-service account deletion (Play Store requirement).
-- Every user-owned table references auth.users(id) ON DELETE CASCADE, so deleting the
-- auth user removes profiles, preferences, photos rows, vault items, orders, tickets,
-- payment methods, swipes, matches, messages and chat messages in one statement.
-- The client removes the user's files in the profile-images bucket first (owner policy).

create or replace function public.delete_my_account()
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    uid uuid := auth.uid();
begin
    if uid is null then
        raise exception 'Not authenticated' using errcode = '42501';
    end if;
    delete from auth.users where id = uid;
end;
$$;

revoke all on function public.delete_my_account() from public, anon;
grant execute on function public.delete_my_account() to authenticated;
