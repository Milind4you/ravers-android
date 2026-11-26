-- Easy to read: plain-English notes on the main tables and columns, and a read-only "easy" schema with
-- simple views (people, parties, bookings, team) for looking at the data in the Supabase dashboard.
-- Nothing is renamed, so both apps keep working. The easy schema isn't exposed to the apps (no grants).
-- Reverse with 202611260023_easy_to_read.down.sql.

comment on table public.profiles is 'PEOPLE · One row per person who signed up: their name, handle, city and photo.';
comment on column public.profiles.display_name is 'The name shown in the app.';
comment on column public.profiles.handle is 'Their @username.';
comment on column public.profiles.is_discoverable is 'true = others can find them in Partner.';
comment on column public.profiles.is_profile_complete is 'true = they finished setting up their profile.';
comment on column public.profiles.avatar_path is 'Where their profile photo is stored.';

comment on table public.parties is 'PARTIES · Every party the app lists. status: draft (hidden), published (live) or cancelled.';
comment on column public.parties.id is 'Short web-style name of the party, e.g. void-frequency-2.';
comment on column public.parties.passes is 'The ticket types for sale: name, price in rupees, how many exist (capacity).';
comment on column public.parties.lineup is 'Who plays and when.';
comment on column public.parties.venue_plan is 'The floor map with zones. Empty = the app''s built-in room.';
comment on column public.parties.created_by is 'Who made the party (a super admin or an organizer with a party pass).';

comment on table public.tickets is 'BOOKINGS · Each time someone buys passes for a party. One QR per booking lets in "quantity" people.';
comment on column public.tickets.event_id is 'Which party (parties.id).';
comment on column public.tickets.tier is 'Which pass type they bought, with its price.';
comment on column public.tickets.quantity is 'How many people this booking lets in (1-20).';
comment on column public.tickets.total is 'Price paid in rupees (pass price x quantity).';
comment on column public.tickets.payment_status is 'pending = not paid yet, paid = paid.';
comment on column public.tickets.status is 'Pending -> Confirmed (paid) -> Used (scanned in at the door), or Cancelled.';
comment on column public.tickets.used_at is 'When the door scanned it in.';
comment on column public.tickets.used_by is 'Which organizer scanned it in.';

comment on table public.orders is 'SHOP ORDERS · Merch bought in the app, with the delivery address.';
comment on table public.vault_items is 'CART · Things people saved to buy later.';

comment on table wallet.wallets is 'TOKENS · One Rave Tokens wallet per person.';
comment on table wallet.lots is 'TOKENS · Each batch of tokens a person got (bought or test gift). "remaining" is what is left; it expires after 12 months.';
comment on column wallet.lots.is_test is 'true = free test tokens (10,000 for every new account while testing).';
comment on table wallet.topups is 'TOKENS · Rupee payments that bought tokens.';
comment on table wallet.ledger_entries is 'MONEY RECORD · Every token movement, never edited or deleted (the official record).';
comment on table wallet.ledger_txns is 'MONEY RECORD · Groups the ledger_entries rows of one movement.';
comment on table wallet.gateway_orders is 'PAYMENTS · Card/UPI payments sent through Cashfree and what happened to them.';
comment on table wallet.admin_receipts is 'PAYMENTS · Tokens an organizer received from a guest by scanning their Pay QR.';

comment on table wallet.admins is 'ROLES · Super admins: can do everything.';
comment on table wallet.party_admins is 'ROLES · Party admins (organizers): run one party - edit it, check guests in, take payments, manage the team.';
comment on table wallet.party_passes is 'ROLES · One-time permission a super admin gives an organizer to create one party.';
comment on table wallet.events is 'PARTIES (money side) · The wallet copy of each party. eid is its number; deleted_at = party was deleted.';

create schema easy;
comment on schema easy is 'Simple read-only views of the data, for people. The apps don''t use this.';
revoke all on schema easy from public, anon, authenticated;

create view easy.people as
select u.email, pr.display_name as name, pr.handle, pr.city, u.created_at as joined,
       case when exists (select 1 from wallet.admins a where a.user_id = u.id) then 'super admin'
            when exists (select 1 from wallet.party_admins pa where pa.user_id = u.id) then 'party admin'
            else 'raver' end as role,
       coalesce((select wallet_private.lot_balance(w.id) from wallet.wallets w where w.user_id = u.id), 0) as tokens_left
  from auth.users u left join public.profiles pr on pr.id = u.id;
comment on view easy.people is 'Everyone who signed up, their role and how many Rave Tokens they have left.';

create view easy.parties as
select pt.name, pt.status, pt.starts_at as starts, pt.venue, pt.city,
       coalesce((select sum(t.quantity) from public.tickets t where t.event_id = pt.id and t.payment_status = 'paid'), 0) as people_paid,
       coalesce((select sum(t.quantity) from public.tickets t where t.event_id = pt.id and t.status = 'Used'), 0) as people_inside,
       coalesce((select sum(t.total) from public.tickets t where t.event_id = pt.id and t.payment_status = 'paid'), 0) as rupees_from_passes
  from public.parties pt;
comment on view easy.parties is 'Each party with how many people paid, how many are inside and money from passes.';

create view easy.bookings as
select pt.name as party, u.email as buyer, t.tier->>'name' as pass, t.quantity as people, t.total as rupees,
       t.payment_status as paid, t.status, t.booked_at, t.used_at as entered_at, s.email as scanned_by
  from public.tickets t
  left join public.parties pt on pt.id = t.event_id
  left join auth.users u on u.id = t.user_id
  left join auth.users s on s.id = t.used_by;
comment on view easy.bookings is 'Every booking: who bought what, for how many people, and if they entered.';

create view easy.team as
select e.name as party, u.email as member,
       coalesce((select sum(t.quantity) from public.tickets t where t.event_id = e.event_ref and t.used_by = pa.user_id and t.status = 'Used'), 0) as people_let_in,
       coalesce((select sum(r.amount) from wallet.admin_receipts r where r.eid = e.eid and r.admin_user = pa.user_id), 0) as tokens_received
  from wallet.party_admins pa join wallet.events e on e.eid = pa.eid left join auth.users u on u.id = pa.user_id;
comment on view easy.team is 'Each party''s organizer team: people they let in and tokens they received.';
