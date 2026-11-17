# Organizer roles (user / admin / super admin) and the startup video: design

## Why
RAVERS.IN runs parties where the organizer's people (bartenders, entry staff) take Rave Tokens while spread
across the venue. Each of them needs to take payments fast, and see live what the rest of the party's team has
collected. The owner (super admin) needs one place to see every party, its admins and their totals, and to
take payments too. This is a demo / prototype on the sandbox project; payments stay test-mode.

## Profiles (owner)
| Profile | Test account | Can |
|---|---|---|
| User | milind1342003@gmail.com | Load tokens and pay (everything that exists today). No Organizer row. |
| Admin | milindhero1342003@gmail.com | Everything a user can, plus **Organizer**: take payments for the parties they are on; see every admin of those parties and what each collected, live. |
| Super admin | tradevision.org@gmail.com | Everything an admin can, at **any** party, plus **Parties**: every party, its admins and their totals; add or remove a party's admins by email. |

- Admins are chosen by RAVERS.IN only: organizers send party info and their people's emails beforehand, and the
  super admin adds them (in the app, or by the builder for this demo). An email must have signed up first.
- The rest of the app is identical for all three profiles. Only the profile's staff entry changes.
- tradevision.org@gmail.com has not signed up yet; it signs up on the emulator and gets the 10,000 test tokens
  automatically. The super-admin grant is applied after that.

## Goals / non-goals / anti-goals
- Goals: three roles, decided only on the server; per-party admin lists; admins take payments by scanning the
  payer's Pay code; live per-admin and per-party totals; super admin manages party admins in the app; the logo
  video on every launch.
- Non-goals: creating parties in the app (parties are the existing `wallet.events`, today VOID FREQUENCY,
  BASSMENT 004, BASSMENT 005); organizer settlement / payouts; counters, PINs, till devices; refunds of
  received tokens; iOS.
- Anti-goals: a user seeing or calling any organizer data or action; an admin seeing other parties; a payment
  that is not attributed to one party and one admin; double charges on retry; the old system launch icon
  flashing before the video.

## Approaches
1. **Build on Receive Tokens (chosen by the owner).** Reuse `admin_receive` (signed Pay QR, replay and
   double-charge protection, FIFO lots, ledger) and add the party and the receiving admin to every receipt.
   Admins need no PIN, counter or device setup. Tokens go to RAVERS.IN (one pool per party).
2. Build on the Staff till: keeps counters and organizer settlement, but every bartender needs a PIN, a counter
   and a phone registration before the first sale, and admin management would also have to create PINs.
   Rejected as too heavy for staff set up the day before.
3. A new payment system: duplicates checks that already work. Rejected.

## Design

### Database (new migration `202611170007_organizer_roles.sql` + `.down.sql`)
- **Super admins** reuse `wallet.admins` (it already means "global admin"). `is_admin()` keeps meaning
  super admin. Remove milindsharmahero@gmail.com from it for the demo (data change, not schema); add
  tradevision.org@gmail.com once it exists.
- **`wallet.party_admins`** `(eid int → wallet.events, user_id uuid → auth.users, added_by uuid, added_at,
  primary key (eid, user_id))`. RLS on, no grants to anon/authenticated; read only through the functions below.
- **`wallet.admin_receipts`** gains `eid int null references wallet.events` (null = older receipts). New
  receipts always carry it. Index `(eid, admin_user)`.
- **`admin_receive`** gains `p_party int`: allowed when the caller is a super admin, or is in `party_admins`
  for that party; the party must exist and be `open`. Else `NOT_ADMIN` / `PARTY_CLOSED`. Everything else
  (QR checks, replay, lots, ledger to `platform_revenue`) is unchanged; the receipt stores `eid = p_party`.
  Ledger posts carry `eid` so revenue is per party.
- **`public.wallet_role()`** returns `'super_admin' | 'admin' | 'user'`; admin = in any `party_admins` row.
- **`public.organizer_overview()`** (authenticated, SECURITY DEFINER): the caller's parties (all for a super
  admin), each `{eid, event_ref, name, starts_at, status, total, admins: [{user_id, email, name, total,
  receipts, last_at}]}`, sorted by total. Users get `NOT_ADMIN`. Emails are shown only to admins of that
  party and super admins (they are team members, chosen by RAVERS.IN).
- **`public.party_admin_set(p_eid int, p_email text, p_add boolean)`** (super admin only): add / remove by
  email; `NO_SUCH_USER` when the email has not signed up; logged in `wallet.admin_role_log`.
- Old roles cleaned for the demo: milind1342003's three `wallet.staff` organizer rows removed; milindhero1342003
  added to all three parties.

### Edge function (`wallet/handler.ts`)
- `POST /wallet/admin/receive {qr, amount, order_id, eid}`: `eid` required; the route allows super admins and
  party admins (the SQL re-checks). `admin_find_replay` unchanged.
- `GET /wallet/admin/receipts` returns the caller's own receipts with party name.

### App
- **Profile row** "Organizer" (subtitle "Take payments and see your team's totals"), shown when
  `wallet_role()` is admin or super admin. Staff till and Receive Tokens rows are removed from the menu (code
  stays).
- **Organizer screen**: a party list (an admin usually sees one party, so it opens straight into it).
  - Party view: party name and date; **TAKE PAYMENT** button; party total; admins ranked by collected tokens
    (name/email, total, last payment time), the signed-in admin marked "You". Refreshes every 5 s while open
    and on return to the screen; pull to refresh. *(Builder's call: polling, not Supabase Realtime, so no
    table is exposed to clients.)*
  - Take payment: the existing Receive Tokens scan + amount flow, with the party fixed; success returns to the
    party view, which refreshes.
- **Super admin**: the same screen lists all parties with their totals and a grand total; inside a party,
  "Add admin" (email field) and remove on each admin row.
- **Startup video**: `res/raw/ravers_intro.mp4` (from `ravers-logo-anim-04-split.mp4`, 4.5 s, 1920×1080).
  The system launch screen is plain black (`rv_background` black, no icon: transparent animated icon).
  `MainActivity` shows a full-screen black `IntroVideo` that plays once per cold start, muted, scaled to fit
  the width, then fades into the app; tapping skips. Any other launch animation (brand-mark splash, intro
  overlays) is removed. *(Builder's calls: muted, fit-width, tap to skip.)*

### Tests
- SQL suite: party admin can receive only for their parties; super admin for any; user refused; closed party
  refused; receipts carry eid; overview scoping (admin sees only their parties, user refused); party_admin_set
  only by super admin, `NO_SUCH_USER`; down migration restores the previous functions.
- Edge handler tests for the new `eid` field and role gate.
- App unit tests for role parsing and the overview model; emulator run with all three accounts.

## Left to the builder
Exact screen layout within the existing design system; empty states; error copy; migration file split.
