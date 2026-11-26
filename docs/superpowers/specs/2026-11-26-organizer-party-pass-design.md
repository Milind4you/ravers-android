# Organizer party pass — design

Date: 2026-11-26 · Apps: Android (`Ravers-android`) and iOS (`Ravers-ios`), one Supabase backend (`kxbvrkociwrhfiifkvru`).

## Why

Some party organizers want to enter their own party details (name, venue, lineup, passes, poster) instead of
sending them to the ravers.in team. Today only a super admin can create or edit a party: `public.party_save`
and `public.party_set_status` return `NOT_ADMIN` for everyone else, and party admins
(`wallet.party_admins`, added by email in the Organizer screen) can only take token payments.

## What the owner decided

- From the super admin login, a super admin gives an organizer (by email) a **one-time pass to create one
  party**.
- An organizer can **edit and publish** (go live without review) any party they are a **party admin** of:
  parties the super admin added them to, and the party they created with their pass.
- **Cancelling stays super admin only** (it is final and refunds every ticket holder).
- Approach: a pass the super admin hands out, stored in its own table (chosen over "super admin creates a
  draft shell and the organizer finishes it", which needs placeholder data and leaves half-made drafts).

## Goals

- Super admin: give a pass by email, see unused and used passes (who, when, which party), take back an
  unused pass.
- Organizer with an unused pass: sees "Create party" and uses the same party editor super admins use.
- First successful save of a new party by a pass holder: uses up the pass, makes them party admin of the new
  party, records the party on the pass — all in one transaction.
- Party admin: edit, publish, and unpublish (back to draft) their parties; upload posters for them.

## Non-goals

- No review queue or approval step.
- No organizer cancel. No organizer control over other admins (`party_admin_set` stays super admin only).
- No limits on what an organizer may set beyond the existing validation (prices, capacities, dates).
- No notifications (email/push) when a pass is given or used.

## Anti-goals

- An organizer must never be able to save, publish or see drafts of a party they are not party admin of.
- One pass must never create two parties (double-tap, retry, two devices).
- The protections for ticket buyers must keep holding for organizers: a pass with paid tickets can't change
  price, be removed, or have capacity below sold (`PASS_SOLD`); a cancelled party is final.

## Constraints (from the existing system)

- Server is the authority; apps only hide UI. All changes go through SECURITY DEFINER RPCs with
  `set search_path = ''`, signed-in non-anonymous callers only (as `wallet_private.party_editor()` does).
- `wallet.party_admins` is keyed by `wallet.events.eid`. A brand-new draft has no `wallet.events` row today
  (it is created on publish by `wallet_private.party_sync`). So when a pass holder creates a party, the server
  runs `party_sync` at once to create the open events row, then adds the `party_admins` row. (Drafts with an
  open events row already exist — published → draft — so this is a known state.)
- Organizer menu visibility comes from the server role (`public.wallet_role()` / `WalletRole.isOrganizer`)
  and needs the wallet visible. A user with only a pass is a plain `user` today, so the role answer (or the
  flags) must tell the app about an unused pass so the Organizer screen and "Create party" appear.
- Draft parties are readable only by `public.is_party_editor()` (super admin) via RLS on `public.parties`;
  the poster bucket `party-posters` policies use the same function. Both must also allow a party admin for
  their own parties. Poster paths are `<party id>/<file>`, and in the create flow the poster is uploaded
  before the party exists — a pass holder may upload under a party id that does not exist yet.
- Migrations live in `Ravers-android/supabase/migrations/` with a `.down.sql`; next number is `0018`.
  Applied live through the Supabase MCP after review.
- Both apps must ship the same behaviour (Android Compose `features/organizer/*`, iOS SwiftUI
  `Features/Organizer/*`). iOS build check: the xcodebuild command in the project notes.

## Database (0018)

- New table `wallet.party_passes`: `id uuid`, `user_id` (organizer), `granted_by`, `granted_at`,
  `revoked_at null`, `used_at null`, `used_party text null` (parties.id). At most one **unused, unrevoked**
  pass per user (partial unique index). RLS on, no direct grants.
- `public.party_pass_set(p_email text, p_enabled boolean)`: super admin only; gives or takes back the
  unused pass; logs to `wallet.admin_role_log` (new actions `pass_give` / `pass_revoke`).
- `public.party_passes_list()`: super admin only; all passes with emails, status and used party name.
- `public.party_save(p)`: allowed when the caller is super admin, **or** `is_new` and the caller holds an
  unused pass (the pass row locked `for update`, then marked used, events row created, party admin added),
  **or** the party exists and the caller is its party admin. `created_by` / `updated_by` record the actor.
- `public.party_set_status`: party admins may do draft → published and published → draft for their
  parties; `cancelled` stays super admin only (`NOT_ADMIN`).
- RLS / storage: a helper `public.can_edit_party(p_id text)` (super admin or party admin of it) used by the
  drafts select policy and the poster policies; insert for a not-yet-existing party id allowed for an
  unused-pass holder.
- Role/flags: the organizer role answer includes `has_party_pass` so the apps can show the menu and button.

## Apps

- Organizer screen (super admin): a "Party passes" section — email field + "Allow one party", list of
  passes (unused with "Take back", used with party name).
- Organizer screen (party admin / pass holder): "Create party" button while the pass is unused; each of
  their parties gets "Edit". After a successful create the button disappears.
- Party editor: same screens for both roles; the "Cancel party" action is hidden for non-super-admins.
- Error messages for the new `NOT_ADMIN` / `NO_PASS` cases in plain words.

## Settled details (designer's calls, owner to check)

1. **A failed save never burns the pass.** `party_save` validates first; only a save that would succeed
   locks the pass (`for update`), marks it used and creates the party, events row and party admin row in
   the same transaction. A retry after success finds the id taken (`BAD_REQUEST`, field id) and the app
   treats "id taken by a party I now admin" as success.
2. **Roles.** `wallet_role()` returns `admin` for a party admin **or** an unused-pass holder; the answer
   (and `organizer_overview`) carries `has_party_pass`. Being both a party admin and a pass holder is
   allowed. A super admin is never given a pass (`party_pass_set` refuses with `BAD_REQUEST`).
   `PartyEditorView`'s super-admin-only "Locked" gate becomes "super admin or party admin of this party,
   or a pass holder for a new party".
3. **Organizer's party list** comes from `organizer_overview`, extended with each party's `parties.id` and
   `parties.status` so drafts and published parties show with Edit. A pass-created draft has an open
   events row, so its own party admins and super admins could already take token payments there; that is
   accepted (it is their party).
4. **Posters for a new party:** no uploads to a not-yet-existing party folder. In the create flow the app
   saves the party first (using the pass), then uploads the poster and saves its path. Storage policies are
   simply "super admin, or party admin of the folder's party" for select/insert/update/delete.
5. **Unpublish:** party admins may move their party published → draft, with the same rules super admins
   have today (ticket holders keep their tickets). Cancel stays super admin only.
6. **Cancel refusal:** a non-super-admin asking for `cancelled` gets `NOT_ADMIN`; the app hides Cancel for
   anyone who is not a super admin.
7. **Pass taken back mid-edit:** first save returns `NO_PASS`; the app keeps the typed form and says
   "Your party pass was taken back. Ask the ravers.in team for a new one." Foreign keys on
   `wallet.party_passes` use `on delete set null` for `granted_by` and `on delete cascade` for `user_id`
   (an unused pass of a deleted account means nothing; used passes are also on the party via `created_by`).
8. **Email with no account** (or only an anonymous one): `party_pass_set` returns `NO_SUCH_USER`, as
   `party_admin_set` does. Passes are keyed by user id.
9. **More than one party:** after a pass is used, the super admin may give that organizer a new pass; only
   one unused pass at a time.
10. **Losing access:** removing someone as party admin (`party_admin_set`) removes their edit, publish,
    draft-read and poster rights at once, since all of them check `party_admins`.
11. **Down migration** restores the 0010/0011 function and policy bodies, drops `wallet.party_passes`, and
    restores the old `admin_role_log` action check after deleting the `pass_give` / `pass_revoke` log rows.

## As built (2026-11-26)

- Migrations 0018 + 0019 (live). `organizer_overview` adds only `has_party_pass`; the apps list an organizer's
  pages from `public.parties` (RLS shows drafts to those who can edit them) filtered to their parties.
- A create of a taken id is `BAD_REQUEST` (field id) for everyone, except an organizer's retry of the party
  their own pass made in the last 10 minutes, which is saved as an update.
- Accepted: a pass-created draft has an events row from the start, so a super admin sees Cancel on it before
  it was ever published (no tickets can exist yet, so nothing is refunded).
- Accepted: `party_save` / `party_set_status` don't apply the wallet-off check (`role_caller_problem`), as
  before 0018 for super admins.

## Left to the builder

Exact column names and error codes beyond those above, UI copy and layout within the existing Organizer
design, test layout (follow `OrganizerTest`, `OrganizerScreensTest`, and the iOS equivalents).
