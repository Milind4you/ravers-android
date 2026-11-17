# Organizer Roles Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** User / admin / super admin profiles: party admins take token payments and see their team's live totals; the super admin sees and manages every party; the logo video plays on launch.

**Architecture:** Extend Admin Receive Tokens with a party (`eid`) on every receipt and a per-party admin list (`wallet.party_admins`); super admin = existing `wallet.admins`. The app reads one `organizer_overview()` RPC (polled every 5 s) and takes payments through the existing `/wallet/admin/receive` route with an `eid`. A muted `VideoView` intro overlays `RootView` on cold start.

**Tech Stack:** Postgres (Supabase, PG 17 live / 18 local suite), Deno edge function, Kotlin + Jetpack Compose, supabase-kt 3.0.3.

**Spec:** `docs/superpowers/specs/2026-11-17-organizer-roles-design.md`

## Global Constraints
- Roles are decided only on the server; the app hides UI but every RPC re-checks.
- `wallet_role()` returns exactly `'super_admin' | 'admin' | 'user'`.
- Every new receipt carries `eid`; a party must exist and have `status = 'open'`.
- Profile row copy: title `Organizer`, subtitle `Take payments and see your team's totals`.
- Overview refresh: every 5 s while the Organizer screen is visible.
- Intro: `res/raw/ravers_intro.mp4`, muted, fit to width on black, once per cold start, tap skips.
- Release builds need `-PWALLET_ENABLED=true`. Demo / test-mode only.
- New SQL functions: `security definer`, `set search_path = ''`, EXECUTE revoked from public/anon and granted only to the role that needs it.

## Review Focus
- An admin of party 1 sends `eid = 2` → must decline `NOT_ADMIN`, nothing charged (Task 1 test `party_admin_other_party`).
- A plain user calls `organizer_overview()` directly → `NOT_ADMIN`, no emails leak (Task 1 test `overview_user_refused`).
- Retry of the same QR after a lost reply → original approval, single debit (Task 1 test `receive_replay_same_party`).
- Super admin adds an email that never signed up → `NO_SUCH_USER`, no row (Task 1 test `set_unknown_email`).
- App resumed mid-intro / rotated → intro does not replay or loop (Task 6 test `intro_shows_once_per_process`).

---

### Task 1: Database roles, party admins, party-tagged receipts

**Files:**
- Create: `supabase/migrations/202611170007_organizer_roles.sql`, `supabase/migrations/202611170007_organizer_roles.down.sql`
- Create: `supabase/tests/sql/tests/17_organizer_roles.sql`
- Modify: `supabase/tests/sql/run.sh` (add `202611170007_organizer_roles` to `UPS` and the rev loop list, after 0006), `supabase/tests/sql/tests/15_admin_test_tokens.sql` (its `admin_receive` calls gain the party argument; give the test admin super admin so behaviour is unchanged)

**Interfaces:**
- Produces:
  - table `wallet.party_admins(eid int references wallet.events on delete cascade, user_id uuid references auth.users on delete cascade, added_by uuid, added_at timestamptz default now(), primary key (eid, user_id))`, RLS on, no client grants.
  - column `wallet.admin_receipts.eid int null references wallet.events`; index `(eid, admin_user)`.
  - `wallet_private.is_party_admin(p_user uuid, p_eid int) returns boolean` (true for super admins).
  - `wallet_private.admin_receive(p_admin uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid bigint, p_amount bigint, p_order_id text, p_signed_ts bigint, p_party int) returns jsonb` (old 8-arg version dropped; `public.wallet_svc_admin_receive` gets the same 9 args, service_role only).
  - `public.wallet_role() returns text` → `'super_admin'|'admin'|'user'`.
  - `public.organizer_overview() returns jsonb` (authenticated): `{ok:true, role, parties:[{eid, event_ref, name, starts_at, status, total, admins:[{user_id, email, name, total, receipts, last_at}]}]}` parties by `starts_at`, admins by `total desc`; `{ok:false, code:'NOT_ADMIN'}` for users. Totals = sum of `admin_receipts.amount` for that `eid` and `admin_user`; a super admin who took payments at a party appears in that party's list.
  - `public.party_admin_set(p_eid int, p_email text, p_add boolean) returns jsonb` (authenticated, super admin only): `{ok:true}` | `NOT_ADMIN` | `NO_SUCH_USER` | `NOT_FOUND` (party); logs to `wallet.admin_role_log` (action `party_add` / `party_remove`; widen that table's action check).
  - `wallet_private.flags_for(uuid)` adds `party_admin: boolean` (edge gate).

- [ ] **Step 1: Write `17_organizer_roles.sql`** with `tst.mk_user`, `tst.topup`, `tst.mk_key`, events via `tst.mk_event`, asserting:
  - `party_admin_receive`: party admin of e1 receives 300 at e1 → APPROVED, receipt `eid = e1`, payer balance −300.
  - `party_admin_other_party`: same admin, `p_party = e2` → `NOT_ADMIN`, balance unchanged.
  - `super_admin_any_party`: super admin receives at e2 with no `party_admins` row → APPROVED.
  - `user_refused`: plain user → `NOT_ADMIN`.
  - `closed_party_refused`: event `status='closed'` → `PARTY_CLOSED`.
  - `receive_replay_same_party`: same QR/order/amount twice → second `replay:true`, one receipt.
  - `wallet_role_values`: user `'user'`, party admin `'admin'`, super admin `'super_admin'` (call as `authenticated` with `request.jwt.claim.sub`).
  - `overview_scoping`: admin sees only e1 with both e1 admins and their totals; super admin sees all events; `overview_user_refused` → `NOT_ADMIN`.
  - `set_unknown_email` → `NO_SUCH_USER`; `set_by_admin` (non-super) → `NOT_ADMIN`; add then remove round-trip; log rows written.
  - privileges: `party_admins` not selectable by `authenticated`; `organizer_overview`/`party_admin_set` executable by authenticated only.
- [ ] **Step 2: Run** `bash supabase/tests/sql/run.sh` → `17_organizer_roles.sql` FAILS (functions missing).
- [ ] **Step 3: Write the migration** per Interfaces (recreate `admin_receive` from 0005 with the party check inserted after step 1 and `eid` stored on insert; ledger_post receives `p_party` as its eid). Down: drop new functions/table/column, restore 0005's `admin_receive`, `wallet_role`, `flags_for`, wrapper and log check exactly (the run.sh 0005 snapshot diff must still pass).
- [ ] **Step 4: Fix `15_admin_test_tokens.sql`** for the new argument; run the suite → `passed: N failed: 0`.
- [ ] **Step 5: Commit** `feat(wallet): party admins, super admin role, party-tagged receipts`.

### Task 2: Edge function party receive

**Files:** Modify `supabase/functions/wallet/handler.ts`, `supabase/functions/wallet/handler_test.ts`

**Interfaces:**
- Consumes: `flags_for().is_admin`, `flags_for().party_admin`, `admin_receive(... p_party)`.
- Produces: `POST /wallet/admin/receive {qr, amount, order_id, eid}`; `eid` must be a positive integer else `400 BAD_REQUEST`; caller must be `is_admin || party_admin` else `403 NOT_ADMIN`; SQL `NOT_ADMIN` → 403, `PARTY_CLOSED` → 200 DECLINED with message "This party is closed for payments.".

- [ ] **Step 1: Tests** `receive passes eid as p_party`, `receive without eid is BAD_REQUEST`, `party admin (is_admin false) allowed`, `user refused 403`, `PARTY_CLOSED declined`.
- [ ] **Step 2: Run** `deno test supabase/functions/wallet` → new tests FAIL.
- [ ] **Step 3: Implement** in `adminReceive` and the ctx (`partyAdmin: boolean`).
- [ ] **Step 4: Run** → all PASS.
- [ ] **Step 5: Commit** `feat(wallet): admin receive takes a party`.

### Task 3: Apply to live and set up demo roles

**Files:** none (live project `kxbvrkociwrhfiifkvru`)

- [ ] **Step 1:** `apply_migration` `organizer_roles` with the 0007 file (split by function if over the size limit; each piece applied in order).
- [ ] **Step 2:** Deploy the `wallet` edge function (single bundled file as before); `curl` it without a token → `401`.
- [ ] **Step 3:** Demo data: delete milind1342003's `wallet.staff` rows; delete milindsharmahero from `wallet.admins`; insert milindhero1342003 into `party_admins` for eids 1, 2, 3; tradevision.org@gmail.com into `wallet.admins` once it exists (if not yet signed up, do this in Task 7).
- [ ] **Step 4:** Function fingerprint check against the local suite DB (comment-insensitive md5 per function, as on 17 Nov) → all match; `balance_drift` empty.

### Task 4: App role, overview models and service

**Files:**
- Create: `app/src/main/java/com/ravers/app/core/wallet/OrganizerModels.kt`, `app/src/main/java/com/ravers/app/services/OrganizerService.kt`, `app/src/main/java/com/ravers/app/features/organizer/OrganizerStore.kt`
- Modify: `core/wallet/WalletModels.kt` (`AdminReceiveRequest` gains `val eid: Int`), `features/wallet/WalletStore.kt` (`isAdmin` → `role: WalletRole`; `receive(qr, amount, eid)`), `services/CommerceService.kt` (`walletRole()` unchanged signature), `features/wallet/AdminReceiveView.kt` (`showReceiveTokens` removed from the menu path)
- Test: `app/src/test/java/com/ravers/app/walletcore/OrganizerTest.kt`, update `AdminReceiveTest.kt`, `WalletStoreTest.kt`, `Fakes.kt`

**Interfaces:**
- Produces:
  - `enum class WalletRole { User, Admin, SuperAdmin; val isOrganizer: Boolean; companion object { fun parse(raw: String): WalletRole } }` (unknown → User).
  - `@Serializable data class OrganizerOverview(ok: Boolean, role: String? = null, parties: List<PartyTotals> = emptyList(), code: String? = null)`, `PartyTotals(eid: Int, eventRef: String, name: String, startsAt: String?, status: String, total: Long, admins: List<AdminTotal>)`, `AdminTotal(userId: String, email: String, name: String?, total: Long, receipts: Long, lastAt: String?)`.
  - `interface OrganizerServicing { suspend fun overview(): WalletResult<OrganizerOverview>; suspend fun setPartyAdmin(eid: Int, email: String, add: Boolean): WalletResult<SpendResult> }` (RPCs `organizer_overview`, `party_admin_set` as the signed-in user, `rpcResult` error mapping as in `CommerceService`).
  - `class OrganizerStore(service: OrganizerServicing)`: `overview: OrganizerOverview?`, `error: String?`, `suspend fun refresh()`, `suspend fun setAdmin(eid, email, add): String?` (null = ok, else message: `NO_SUCH_USER` → "No RAVERS account uses that email yet. Ask them to sign up first.").
- [ ] **Step 1: Tests** `role parse super_admin/admin/user/unknown`, `overview parses sample JSON (2 parties, ranked admins)`, `store maps NO_SUCH_USER message`, `receive sends eid`.
- [ ] **Step 2:** Run `./gradlew :app:testReleaseUnitTest -PWALLET_ENABLED=true` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** Run → PASS.
- [ ] **Step 5: Commit** `feat(app): organizer role and overview models`.

### Task 5: Organizer screens

**Files:**
- Create: `app/src/main/java/com/ravers/app/features/organizer/OrganizerView.kt`
- Modify: `app/Routes.kt` (`Route.Organizer`, `Route.OrganizerParty(eid: Int)`, `Route.OrganizerTake(eid: Int)`; remove `Route.AdminReceive` menu use), `features/profile/ProfileView.kt` (replace Staff till + Receive Tokens rows with one `Organizer` row when `role.isOrganizer`), `features/wallet/AdminReceiveView.kt` (take a fixed `eid`, show party name, on success pop back), session wiring that provides `OrganizerStore`.

**Interfaces:** Consumes Task 4 `OrganizerStore`, `WalletStore.receive(qr, amount, eid)`, `WalletRole`.

- [ ] **Step 1:** `OrganizerView`: party list (grand total for super admin); one party → push straight into it. Party view: name, date, `TAKE PAYMENT`, party total, admin rows ranked (name or email, total, "last 9:42 PM", "You" badge); `LaunchedEffect` loop `refresh(); delay(5_000)` while `Lifecycle.State.RESUMED`; pull to refresh. Super admin only: `Add admin` field + remove (confirm dialog) per row.
- [ ] **Step 2:** Unit test `organizerMenuVisible(role)` → true only for Admin/SuperAdmin.
- [ ] **Step 3:** Build `assembleRelease -PWALLET_ENABLED=true` → success; tests PASS.
- [ ] **Step 4: Commit** `feat(app): Organizer screens`.

### Task 6: Startup video

**Files:**
- Create: `app/src/main/res/raw/ravers_intro.mp4` (copy of `~/Downloads/ravers-logo-anim-04-split.mp4`, audio stripped with `ffmpeg -an -c:v copy`), `app/src/main/java/com/ravers/app/app/IntroVideo.kt`, `app/src/main/res/drawable/splash_blank.xml` (transparent)
- Modify: `res/values/themes.xml` (`windowSplashScreenAnimatedIcon` → `@drawable/splash_blank`, background black), `MainActivity.kt` (overlay `IntroVideo` above `RootView`; drop the keep-on-screen hold), `RootView.kt` `LoadingScreen` → plain `Rv.Background` box.

**Interfaces:** `@Composable fun IntroVideo(onDone: () -> Unit)` (AndroidView `VideoView`, `setOnPreparedListener { it.setVolume(0f, 0f) }`, completion/error/tap → `onDone`, 300 ms fade out); `object IntroGate { fun shouldShow(): Boolean }` true once per process.

- [ ] **Step 1: Test** `intro_shows_once_per_process`: `IntroGate.shouldShow()` true then false.
- [ ] **Step 2:** Implement; build; install on emulator; cold start shows only black → video → app; tap skips.
- [ ] **Step 3: Commit** `feat(app): logo intro video on launch`.

### Task 7: End-to-end on the emulator

- [ ] Bump nothing (stays 1.1); build release; copy to `RAVERS-v1.1.apk`; install.
- [ ] tradevision.org@gmail.com signs up (owner) → grant super admin; it sees 3 parties, can add/remove an admin by email.
- [ ] milindhero1342003 (admin): Organizer → party → take 300 from milind1342003's Pay code → payer −300, admin row +300, super admin sees it within 5 s.
- [ ] milind1342003 (user): no Organizer row; `organizer_overview` refused.
- [ ] `balance_drift` empty; full SQL suite and unit tests pass; whole-branch review.
