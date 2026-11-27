-- Undo 0027 (partly): removes the rate limits and the saved-payment checkout function.
-- book_ticket / place_product_order: restore their bodies from 202611260021 and the live 2026-11-26 version
-- (they trusted prices sent by the phone, so only do this if you must).
drop trigger if exists rate_limit on public.partner_messages;
drop trigger if exists rate_limit on public.event_chat_messages;
drop trigger if exists rate_limit on public.partner_swipes;
drop trigger if exists rate_limit on public.partner_reports;
drop trigger if exists rate_limit on public.tickets;
drop trigger if exists rate_limit on public.orders;
drop trigger if exists rate_limit on public.payment_methods;
drop function if exists wallet_private.rate_limit();
drop function if exists public.place_product_order_with_payment(uuid, jsonb, jsonb, boolean, uuid);
update storage.buckets set file_size_limit = null, allowed_mime_types = null where id = 'profile-images';
