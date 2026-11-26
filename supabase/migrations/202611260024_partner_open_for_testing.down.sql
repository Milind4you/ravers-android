-- Undo 0024: Partner needs a purchase again and chat opens 3 hours after a match.
drop function public.partner_open();
alter table public.profiles alter column is_discoverable set default false;
update wallet.app_config set value = 'true'::jsonb where key = 'partner_requires_purchase';
update wallet.app_config set value = '180'::jsonb where key = 'partner_chat_delay_minutes';
alter table public.partner_matches alter column chat_unlocks_at set default (now() + interval '3 hours');
update public.partner_matches set chat_unlocks_at = matched_at + interval '3 hours';
alter table public.partner_matches add constraint partner_matches_check1 check (chat_unlocks_at = matched_at + interval '3 hours');
