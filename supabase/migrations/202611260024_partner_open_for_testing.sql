-- Partner open for testing: everyone signed in (confirmed email, 18+) can see and match real profiles, and
-- chat opens right after a mutual match. Both are settings in wallet.app_config, so they can go back:
--   partner_requires_purchase  false (true = Partner needs a paid order or pass, as before)
--   partner_chat_delay_minutes 0     (180 = the old 3-hour wait)
-- public.partner_open() tells the apps whether Partner is open without a purchase.
-- Reverse with 202611260024_partner_open_for_testing.down.sql.

insert into wallet.app_config (key, value) values ('partner_requires_purchase', 'false'::jsonb), ('partner_chat_delay_minutes', '0'::jsonb)
on conflict (key) do update set value = excluded.value;

create or replace function social_private.partner_eligible(p_user uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (select 1 from auth.users u where u.id = p_user
        and u.email_confirmed_at is not null and coalesce(u.email, '') <> ''
        and not coalesce(u.is_anonymous, false))
    and social_private.is_adult(p_user)
    and (
        coalesce(wallet_private.cfg('partner_requires_purchase') = 'true'::jsonb, true) is false
        or exists (select 1 from public.orders o where o.user_id = p_user
            and o.payment_status = 'paid' and o.status <> 'Cancelled'
            and jsonb_array_length(o.items) > 0)
        or exists (select 1 from public.tickets t where t.user_id = p_user
            and t.payment_status = 'paid' and t.status in ('Confirmed', 'Used')));
$$;

alter table public.partner_matches drop constraint if exists partner_matches_check1;  -- the fixed 3-hour rule
alter table public.partner_matches alter column chat_unlocks_at
    set default (now() + make_interval(mins => coalesce(wallet_private.cfg_int('partner_chat_delay_minutes'), 180)::int));
update public.partner_matches set chat_unlocks_at = least(chat_unlocks_at, now());

create function public.partner_open()
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select coalesce(wallet_private.cfg('partner_requires_purchase') = 'true'::jsonb, true) is false;
$$;
revoke all on function public.partner_open() from public, anon, authenticated, service_role;
grant execute on function public.partner_open() to authenticated;

-- New profiles are visible in Partner by default while testing (ghost mode in settings hides them).
alter table public.profiles alter column is_discoverable set default true;
update public.profiles set is_discoverable = true;
