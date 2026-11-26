# Organizer Party Pass Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Super admins hand an organizer a one-time pass to create one party; party admins edit, publish and unpublish their own parties; cancelling stays super admin only — on Android and iOS.

**Architecture:** One migration (0018) moves the permission checks in `party_save`, `party_set_status`, the drafts RLS policy and the poster storage policies from "super admin" to "super admin or party admin of this party (or pass holder, for a new party)", and adds `wallet.party_passes` with two RPCs. Both apps reuse the existing Organizer screen and party editor, widening the role gates and adding a "Party passes" section for super admins.

**Tech Stack:** Supabase Postgres (plpgsql SECURITY DEFINER RPCs, RLS, Storage), Android Kotlin/Compose (supabase-kt), iOS SwiftUI (supabase-swift).

**Spec:** `Ravers-android/docs/superpowers/specs/2026-11-26-organizer-party-pass-design.md`

## Global Constraints

- Server is the authority; apps only hide UI. Every RPC: `security definer`, `set search_path = ''`, signed-in non-anonymous callers (`wallet_private.role_caller_problem`), `revoke all … from public, anon, authenticated, service_role` then `grant execute … to authenticated`.
- Error codes: `NOT_ADMIN`, `NO_PASS`, `NO_SUCH_USER` (the existing code; the spec's "USER_NOT_FOUND" means this), `BAD_REQUEST`, `NOT_FOUND`, plus the existing party validation / `PASS_SOLD` replies unchanged.
- Cancel (`p_status = 'cancelled'`) stays super admin only → `NOT_ADMIN` for anyone else.
- A failed save never uses the pass; at most one unused, unrevoked pass per user; a super admin can't be given a pass (`BAD_REQUEST`).
- Copy: pass taken back → "Your party pass was taken back. Ask the RAVERS.IN team for a new one."
- Migration file `Ravers-android/supabase/migrations/202611260018_organizer_party_pass.sql` + `.down.sql`; applied live via Supabase MCP `apply_migration` only after the SQL checks in Task 1 pass on a branch-less dry run (`begin; … rollback;` via `execute_sql`).
- Android and iOS behave the same. Android: `./gradlew :app:testDebugUnitTest` passes. iOS: `xcodebuild -project Ravers-ios.xcodeproj -scheme Ravers-ios -destination 'generic/platform=iOS Simulator' -derivedDataPath /tmp/ravers-ios-dd build` → `** BUILD SUCCEEDED **` (write log to a file, grep `** BUILD`).

## Review Focus

1. Double-tap / retry on the organizer's first save → exactly one party, pass used once; the retry is reported as saved, not "id taken".
2. Organizer opens the editor for a party they are not admin of (deep link / stale list) → server refuses every write; app shows the Locked screen.
3. Organizer picks a poster before the first save → the app asks them to save first; no orphan upload.
4. Party admin removed while editing → next save `NOT_ADMIN`, typed form kept.
5. Pass holder with no parties yet → Organizer menu shows, overview `ok` with empty parties and `has_party_pass: true`, "Create party" visible.

---

### Task 1: Migration 0018

**Files:** Create `supabase/migrations/202611260018_organizer_party_pass.sql`, `…down.sql` (Android repo).

**Interfaces — Produces:**
- `wallet.party_passes (id uuid pk default gen_random_uuid(), user_id uuid not null references auth.users on delete cascade, granted_by uuid references auth.users on delete set null, granted_at timestamptz default now(), revoked_at timestamptz, used_at timestamptz, used_party text)`; partial unique index on `user_id where used_at is null and revoked_at is null`. RLS on, no grants.
- `wallet_private.has_party_pass(p_user uuid) -> boolean`
- `wallet_private.can_edit_party(p_user uuid, p_id text) -> boolean` — super admin, or a `party_admins` row whose `wallet.events.event_ref = p_id`.
- `public.can_edit_party(p_id text) -> boolean` (auth.uid(); executable by authenticated; used by policies).
- `public.party_pass_set(p_email text, p_enabled boolean) -> jsonb` `{ok:true, changed}` | `{ok:false, code}`; logs `pass_give` / `pass_revoke` in `wallet.admin_role_log` (extend the action check).
- `public.party_passes_list() -> jsonb` `{ok:true, passes:[{id, user_id, email, name, granted_at, revoked_at, used_at, used_party, used_party_name}]}` newest first, super admin only.
- `public.wallet_role()`: `'admin'` also for `has_party_pass`.
- `public.organizer_overview()`: accepts pass holders (no `NOT_ADMIN`), adds top-level `has_party_pass` boolean. Rest unchanged (copy 0008 body).
- `public.party_save(p)`: actor = signed-in non-anonymous caller. Order: caller check → validation → existence/id checks → authorize (`is_new`: super admin, else lock the caller's unused pass `for update` or `NO_PASS`; existing: `can_edit_party` or `NOT_ADMIN`) → sold check → write. For a pass create: insert party, mark pass `used_at = now(), used_party = id`, `party_sync(id)`, insert `party_admins (eid, user_id, added_by = granted_by)`, log nothing extra. Retry case: `is_new` with id already a party the caller can edit and whose `created_by = caller` → return `{ok:true, id, status}` (idempotent).
- `public.party_set_status`: `cancelled` requires super admin (`NOT_ADMIN`); draft/published require `can_edit_party`. Body otherwise from 0011.
- Policies: `parties_select_authenticated` uses `status in ('published','cancelled') or public.can_edit_party(id)`; the four `party_posters_*` policies use `public.can_edit_party((storage.foldername(name))[1])`.

- [ ] **Step 1:** Write the migration (header comment in the house style), and the down script restoring the 0008/0010/0011 bodies, dropping the table/functions, deleting `pass_give`/`pass_revoke` log rows and restoring the action check.
- [ ] **Step 2: Dry-run checks** via `execute_sql` inside `begin; … rollback;` using `set local role authenticated; set local request.jwt.claims = '{"sub":"<uuid>","role":"authenticated"}'`: (a) organizer without pass → `party_save` new = `NO_PASS`; (b) super admin gives pass, organizer saves invalid party → validation reply, pass still unused; (c) valid save → ok, pass used, `party_admins` row exists; (d) same save again → ok (retry); (e) second new party → `NO_PASS`; (f) organizer `party_set_status(id,'published')` ok, `'cancelled'` = `NOT_ADMIN`; (g) organizer edits a party they don't admin → `NOT_ADMIN`; (h) giving a super admin a pass → `BAD_REQUEST`.
- [ ] **Step 3:** `apply_migration`, then `get_advisors` (security) — no new ERRORs.
- [ ] **Step 4:** Commit `feat(db): organizer party pass (0018)`.

### Task 2: Android data layer

**Files:** Modify `core/wallet/OrganizerModels.kt`, `services/OrganizerService.kt` (+ its `OrganizerServicing`), `features/organizer/OrganizerStore.kt`. Test `app/src/test/.../walletcore/OrganizerTest.kt`, `ModelParsingTest.kt`.

**Produces:** `OrganizerOverview.hasPartyPass: Boolean` (`@SerialName("has_party_pass")`, default false); `@Serializable PartyPassRow(id, userId, email?, name?, grantedAt, revokedAt?, usedAt?, usedParty?, usedPartyName?)` with `val state: PassState` (`Unused | Used | Revoked`); `OrganizerServicing.passes(): WalletResult<PartyPassList>` and `setPass(email: String, enabled: Boolean): WalletResult<OkReply>`; `OrganizerStore.passes: List<PartyPassRow>`, `suspend fun refreshPasses()`, `suspend fun setPass(email: String, enabled: Boolean): String?` (null = done; messages via `OrganizerMessages.forPassCode`: `NO_SUCH_USER` → existing text, `BAD_REQUEST` → "Check the email. Super admins don't need a pass.").

- [ ] Tests: parse overview with/without `has_party_pass`; parse a passes list and `state` for each of the three; `setPass("")` → `ENTER_EMAIL` without calling the service; fake service `NO_SUCH_USER` → message. Run, see fail, implement, pass, commit.

### Task 3: Android UI

**Files:** Modify `features/organizer/OrganizerView.kt`, `PartyEditorView.kt`, `PartyEditorStore.kt`. Test `OrganizerScreensTest.kt` (pure functions).

**Produces (pure, tested):**
- `fun editablePartyRows(role: WalletRole, rows: List<PartyRow>, overview: OrganizerOverview): List<PartyRow>` — all rows for SuperAdmin; else rows whose id is in `overview.parties.map { eventRef }`.
- `fun canCreateParty(role: WalletRole, overview: OrganizerOverview): Boolean` — SuperAdmin or `hasPartyPass`.
- `fun canOpenEditor(role: WalletRole, overview: OrganizerOverview, id: String?): Boolean` — SuperAdmin; or `id == null && hasPartyPass`; or id in overview event refs.
- `PartyEditorStore(…, isSuperAdmin: Boolean)`: `canCancel` also needs `isSuperAdmin`; `beginPoster()` for a new party when `!isSuperAdmin` sets `message = SAVE_FIRST_POSTER` ("Save the party first, then add the poster.") and returns false; `forCode("NO_PASS")` → pass-taken-back copy; after a successful pass create the store calls `afterChange` which refreshes the overview too.

- [ ] Tests for the three functions and the two store rules. Then wire: Organizer screen loads `partyList` for Admin too, shows `partyPages(editablePartyRows…, showCreate = canCreateParty…)` above the takings list for admins; super admins get a "Party passes" section (email field + "ALLOW ONE PARTY", rows: unused → "Take back", used → party name, revoked → "Taken back"). Editor gate uses `canOpenEditor`. Remove the "No parties yet" copy's "once RAVERS.IN makes you an admin" when `hasPartyPass` (say "Use Create party to add yours."). Run all unit tests, commit.

### Task 4: iOS

**Files:** `Features/Organizer/OrganizerStore.swift`, `OrganizerView.swift`, `PartyEditorStore.swift`, `PartyEditorView.swift` (+ the service the store uses); tests in `Raverse-iosTests` if an organizer test file exists, else none.

**Produces:** the same names in Swift: `hasPartyPass`, `PartyPassRow` with `state`, `passes`, `refreshPasses()`, `setPass(email:enabled:) -> String?`, `editablePartyRows`, `canCreateParty`, `canOpenEditor`, editor `isSuperAdmin` gating cancel and pre-save poster, `NO_PASS` copy.

- [ ] Implement mirroring Task 2–3; build with the Global Constraints command → `** BUILD SUCCEEDED **`; commit on `android-parity`.

### Task 5: Verify

- [ ] Android unit tests green; iOS build green; re-run the Task 1 dry-run checks against live (read-only parts) and `get_advisors`. Whole-change review by one fresh reviewer. Update the spec's code name `USER_NOT_FOUND` → `NO_SUCH_USER`.
