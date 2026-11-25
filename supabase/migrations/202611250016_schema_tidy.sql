-- 0016 schema tidy: no data or behaviour changes.
-- 1) Indexes on foreign keys the Supabase advisor flagged (faster joins and deletes).
-- 2) A plain-English description on every table, shown in the Supabase Table Editor.
-- 3) rls_auto_enable is an event-trigger helper: nobody should call it over the API.

create index if not exists event_chat_messages_sender_id_idx on public.event_chat_messages (sender_id);
create index if not exists partner_messages_sender_id_idx    on public.partner_messages (sender_id);
create index if not exists partner_reports_reporter_id_idx   on public.partner_reports (reporter_id);
create index if not exists partner_swipes_target_id_idx      on public.partner_swipes (target_id);
create index if not exists ledger_txns_eid_idx               on wallet.ledger_txns (eid);
create index if not exists payments_vendor_id_idx            on wallet.payments (vendor_id);
create index if not exists payments_organizer_id_idx         on wallet.payments (organizer_id);
create index if not exists staff_vendor_id_idx               on wallet.staff (vendor_id);
create index if not exists staff_organizer_id_idx            on wallet.staff (organizer_id);
create index if not exists ticket_refunds_lot_id_idx         on wallet.ticket_refunds (lot_id);
create index if not exists tills_registered_by_idx           on wallet.tills (registered_by);
create index if not exists tills_vendor_id_idx               on wallet.tills (vendor_id);
create index if not exists topups_eid_idx                    on wallet.topups (eid);

revoke execute on function public.rls_auto_enable() from public, anon, authenticated;

-- People
comment on table public.profiles              is 'PEOPLE · One row per RAVERS user: name, city, bio, genres, role flags. Linked to auth.users.';
comment on table public.profile_photos        is 'PEOPLE · Up to 6 profile photos per user (paths in the profile-images storage bucket).';
comment on table public.profile_preferences   is 'PEOPLE · Partner-finder settings per user: who they want to meet, distance, age range.';
comment on table public.profile_age           is 'PEOPLE · Private 18+ check. Birth date confirmed at sign-up; only the owner can read it.';
comment on table public.dj_applications       is 'PEOPLE · DJ applications sent from Profile, reviewed by RAVERS admins.';

-- Parties and sales
comment on table public.parties               is 'PARTIES · Party pages shown in the app: name, venue, date, lineup, passes, venue map. Edited by super admins.';
comment on table public.tickets               is 'SALES · Party passes bought by users, with the QR code shown at the door.';
comment on table public.orders                is 'SALES · Merch / store orders: items, delivery address, payment status.';
comment on table public.vault_items           is 'SALES · Items saved in a user''s Vault.';

-- Partner finder and chat
comment on table public.partner_swipes        is 'PARTNER · Likes and passes in the partner finder.';
comment on table public.partner_matches       is 'PARTNER · Two users who liked each other; ended_at set when either unmatches.';
comment on table public.partner_messages      is 'PARTNER · Chat messages inside a match.';
comment on table public.partner_blocks        is 'SAFETY · Users who blocked each other. Hidden from each other everywhere.';
comment on table public.partner_reports       is 'SAFETY · Reports of users, reviewed by RAVERS admins.';
comment on table public.partner_sample_history is 'PARTNER · Debug-build sample ravers history (not used by release apps).';
comment on table public.event_chat_rooms      is 'CHAT · One group chat per party, open to ticket holders.';
comment on table public.event_chat_messages   is 'CHAT · Messages in party group chats.';

-- Rave Tokens wallet (schema wallet). Money moves only through the wallet / till Edge Functions.
comment on table wallet.wallets          is 'TOKENS · One token wallet per user.';
comment on table wallet.purses           is 'TOKENS · A wallet''s balance at one party (event).';
comment on table wallet.lots             is 'TOKENS · Batches of tokens a user bought, each with its own expiry.';
comment on table wallet.lot_spends       is 'TOKENS · Which token batch paid for which spend (oldest expiry first).';
comment on table wallet.topups           is 'TOKENS · Token purchases (top-ups) by users.';
comment on table wallet.gateway_orders   is 'TOKENS · Cashfree payment orders for top-ups, tickets and store orders.';
comment on table wallet.payments         is 'TOKENS · Token payments at bars and stalls (QR scanned at a till).';
comment on table wallet.reversals        is 'TOKENS · Refunds of till payments.';
comment on table wallet.ticket_refunds   is 'TOKENS · Tokens returned when a party is cancelled.';
comment on table wallet.ledger_txns      is 'LEDGER · Every token movement, one row per transaction. Never edited or deleted.';
comment on table wallet.ledger_entries   is 'LEDGER · Debit / credit lines of each transaction; they always sum to zero.';
comment on table wallet.device_keys      is 'TOKENS · Phone signing keys used to make offline payment QR codes.';
comment on table wallet.events           is 'PARTY OPS · Parties that accept tokens (linked to a party page).';
comment on table wallet.organizers       is 'PARTY OPS · Companies or people who run parties.';
comment on table wallet.party_admins     is 'PARTY OPS · Who can manage each party (by email).';
comment on table wallet.vendors          is 'PARTY OPS · Bars and stalls at a party.';
comment on table wallet.menu_items       is 'PARTY OPS · What each vendor sells, priced in tokens.';
comment on table wallet.tills            is 'PARTY OPS · Registered scanner phones at vendors.';
comment on table wallet.staff            is 'PARTY OPS · Staff allowed to run a till.';
comment on table wallet.catalog_prices   is 'CONFIG · Store product prices in tokens.';
comment on table wallet.app_config       is 'CONFIG · Wallet switches (gateway mode, limits, test mode).';
comment on table wallet.admins           is 'ADMIN · RAVERS super admins.';
comment on table wallet.admin_role_log   is 'ADMIN · History of super-admin grants and removals.';
comment on table wallet.admin_receipts   is 'ADMIN · Test tokens received by admins.';
comment on table wallet.test_grants      is 'ADMIN · Test-token grants (testing only; switch off before real money).';
comment on table wallet.alerts           is 'ADMIN · Problems the wallet flagged for an admin to check.';
