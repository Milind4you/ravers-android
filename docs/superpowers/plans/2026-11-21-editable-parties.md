# Editable Parties Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Super admins create, edit, publish and cancel parties (poster, details, lineup, passes, 3D venue zones) in the app; the app reads parties from the server instead of `PartyStore`'s hard-coded catalog.

**Architecture:**
- `public.parties` is readable when published or cancelled, and written only through super-admin SECURITY DEFINER RPCs. These keep `wallet.events` and `wallet.catalog_prices` in step in the same transaction.
- Posters go in a public Storage bucket.
- The app maps party rows to the existing `Event` / `Pass` / `VenuePlan` models, so the feed, detail page, 3D view and checkout keep working.

**Tech Stack:** Postgres (Supabase), Supabase Storage, Kotlin + Jetpack Compose, kotlinx.serialization, supabase-kt, Coil (already a dependency).

**Spec:** `docs/superpowers/specs/2026-11-21-editable-parties-design.md`

## Global Constraints
- Party id: `^[a-z0-9-]{3,64}$`, equal to `wallet.events.event_ref`. Existing eids 1–3 (`evt-void-frequency`, `evt-bassment-004`, `evt-bassment-005`; check the exact refs in the live `wallet.events`) are reused, never re-created.
- `status in ('draft','published','cancelled')`. Published → `wallet.events.status='open'`. Cancelled → `'closed'`.
- Pass prices are whole rupees ≥ 1. `catalog_prices` ref = `'<party_id>:<pass_id>'`, kind `pass`.
- Sold = paid tickets summed by quantity, plus pending tickets newer than 30 minutes, for capacity. The price and removal lock uses paid only. Violations: `PASS_SOLD` or `SOLD_OUT`.
- Cancel: paid tickets become `Cancelled` and are refunded as Rave Tokens. The paid total becomes a new lot (12 months, extends the balance), with ledger kind `refund`, `ticket_revenue` → purse. A token-paid ticket gets its exact lots back via `restore_lots` instead. Exactly once per ticket. History label: "Party cancelled · N tokens refunded".
- Only `wallet_private.is_admin` (super admin) can write. Everyone else gets `NOT_ADMIN`.
- Times shown in Asia/Kolkata. Poster: JPEG/PNG/WebP, ≤ 5 MB, downscaled to 1600 px, 4:5 crop.
- Every migration has a `.down.sql`, and `supabase/tests/sql/run.sh` passes, including down/up.
- No new app dependencies. The app keeps the existing dark design system (`Rv*`).

## Review Focus
1. **Unpublishing a party someone holds a pass for:** the pass, Vault and party detail still show it from the ticket snapshot. → Task 5 test.
2. **Editing a pass that has sales:** price or removal gets `PASS_SOLD`, and a capacity raise succeeds. → Task 1 SQL test.
3. **Two buyers racing for the last pass:** exactly one booking succeeds. → Task 2 concurrency test.
4. **Cancelling twice, or cancelling a party with token-paid and card-paid tickets:** each ticket is refunded once and the ledger stays balanced. → Task 2 SQL test.
5. **No network on first launch:** the bundled catalog shows, and server parties replace it when online. → Task 4 test.

---

### Task 1: Parties table, save and publish (server)

**Files:**
- Create: `supabase/migrations/202611210010_parties.sql`
- Create: `supabase/migrations/202611210010_parties.down.sql`
- Test: `supabase/tests/sql/tests/20_parties.sql`
- Modify: `supabase/tests/sql/run.sh` (both UPS lists)
- Modify: `supabase/tests/sql/bootstrap.sql` (storage stubs if needed)

**Interfaces:**
- Produces:
  - Table `public.parties`, with columns as in the spec plus `poster_path text`.
  - `public.party_save(p jsonb) returns jsonb`, which gives `{ok, id}` or `{ok:false, code: NOT_ADMIN|BAD_REQUEST|PASS_SOLD, field?}`.
  - `public.party_set_status(p_id text, p_status text) returns jsonb`.
  - `wallet_private.pass_sold(p_party text, p_pass text) returns int` (paid only).
  - Storage bucket `party-posters` (public read; insert, update and delete only when `wallet_private.is_admin(auth.uid())`).
  - The seed inserts the 3 curated parties with the same names, venues, dates (`starts_at` = today's `wallet.events.starts_at`), lineups, passes and prices as `PartyStore.curatedEvents()` and `catalog_prices`. Posters keep their bundled image names in `poster_path` as `bundled:<imageName>`.

- [ ] **Step 1: Write `20_parties.sql` (RED)**
  - (a) A user or party admin calling `party_save` gets `NOT_ADMIN`.
  - (b) A super admin saves a draft. It is invisible through RLS to `anon` and `authenticated`, and visible after publishing.
  - (c) Publishing creates or updates `wallet.events` by `event_ref` without changing the eid of a seeded party, and upserts `catalog_prices` per pass.
  - (d) Validation: `ends_at <= starts_at`, price 0, a duplicate pass id, a `zone_id` not in the plan, and a zone outside the room each return `BAD_REQUEST` with `field`.
  - (e) With 1 paid ticket on a pass: a price change or removal returns `PASS_SOLD`, and a capacity raise is ok.
  - (f) The seed equals the old catalog: 3 parties and their prices match `catalog_prices`.
  - (g) Unpublish to `draft` is refused for a party with paid tickets (`PASS_SOLD`). Cancel is used instead.
- [ ] **Step 2: Run `bash supabase/tests/sql/run.sh`.** Expected: `20_parties.sql` FAIL.
- [ ] **Step 3: Implement the migration and its down.** The down refuses while any non-seed party exists or any seed party has been edited, following the earlier downs' guard style.
- [ ] **Step 4: Run the suite.** Expected: `RESULT: PASS` (including down/up).
- [ ] **Step 5: Commit** `feat(parties): parties table, super-admin save and publish`.

### Task 2: Capacity, sold-out and cancel refunds (server)

**Files:**
- Create: `supabase/migrations/202611210011_party_capacity_cancel.sql` and its `.down.sql`
- Test: `supabase/tests/sql/tests/21_party_cancel.sql`
- Modify: `supabase/tests/sql/concurrency.sh` (add a case)

**Interfaces:**
- Consumes: Task 1 `parties`, `pass_sold`; `restore_lots`, `ledger_post`, `universal_purse_account` (202611170002); `test_reclass` (0005).
- Produces:
  - A BEFORE INSERT trigger on `public.tickets` that raises `SOLD_OUT` (SQLSTATE `RVR03`) when paid quantity plus pending quantity under 30 minutes plus the new quantity is over capacity. Lock order: the party row FOR UPDATE.
  - `party_set_status(id,'cancelled')` refunds as in the Global Constraints.
  - `get_wallet` history type `refund` with label "Party cancelled · N tokens refunded". Extend through a `create or replace` of 0005's `get_wallet`, and the down restores it exactly (add a snapshot check in run.sh as done for 0005 and 0007).

- [ ] **Step 1: Write `21_party_cancel.sql` (RED)**
  - (a) Capacity 2: two bookings are ok and a third raises `SOLD_OUT`. A pending ticket older than 30 minutes doesn't count.
  - (b) Cancel with one card-paid ticket (499) and one token-paid ticket (799):
    - the card buyer gets a new 499 lot that extends their balance;
    - the token buyer's original lots are restored;
    - both tickets are `Cancelled` and `wallet.events` is closed;
    - drift is 0.
  - (c) Cancelling again changes nothing (one refund per ticket).
  - (d) History shows the refund label.
- [ ] **Step 2: Add a concurrency case:** 20 parallel inserts for the last pass give exactly 1 success.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the suite and `concurrency.sh`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(parties): capacity, sold out and cancel refunds as Rave Tokens`.

### Task 3: App models for server parties

**Files:**
- Create: `app/src/main/java/com/ravers/app/core/model/PartyModels.kt`
- Modify: `features/party/VenueZones.kt` (make `VenuePlan`, `VenueZone`, `Area` and `Landmark` serializable with `#RRGGBB` colours; `passZones` derived)
- Test: `app/src/test/java/com/ravers/app/party/PartyMappingTest.kt`

**Interfaces:**
- Produces:
  - `@Serializable data class PartyRow(...)`, mirroring `public.parties`.
  - `fun PartyRow.toEvent(posterUrl: (String) -> String?, sold: Map<String, Int>): Event`. Here `fromPrice` = min pass price, `Pass.detail` = perks joined with " · ", and `Pass.remaining` = capacity − sold. Times are IST `h:mm a`.
  - `fun PartyRow.venuePlan(): VenuePlan`, which falls back to the built-in warehouse room when the row has no plan.
  - `fun validateParty(p: PartyDraft): List<PartyProblem>`, with the same rules as SQL (Task 1 (d)).
  - `data class PartyDraft` (editable copy).

- [ ] **Step 1: Write the tests (RED).**
  - The VOID FREQUENCY seed row maps to the same `Event` (name, venue, fromPrice, pass ids and prices) as today's curated one.
  - Plan JSON round-trips.
  - `passZones` comes from `zone_id`.
  - Each validation rule returns its problem.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*PartyMappingTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the tests (flag on and off).** Expected: PASS.
- [ ] **Step 5: Commit** `feat(app): party models from the server`.

### Task 4: Feed and detail read server parties

**Files:**
- Create: `app/src/main/java/com/ravers/app/services/PartyService.kt`
- Create: `features/party/PartyRepository.kt`
- Modify: `features/party/PartyStore.kt` (curated list becomes the offline fallback; `CatalogDoors` removed; `scheduledDate` from `starts_at`), `PartyView.kt`, `EventDetailView.kt`, `VenuePreview.kt`, `StageCamera.kt` (use the party's plan), `core/components/RvImage.kt` (`bundled:` names and Storage URLs)
- Test: `app/src/test/java/com/ravers/app/party/PartyRepositoryTest.kt`

**Interfaces:**
- Consumes: Task 3 `PartyRow.toEvent`, `venuePlan()`.
- Produces:
  - `object PartyRepository { val events: StateFlow<List<Event>>; suspend fun refresh(); fun plan(eventId: String): VenuePlan }`, with a disk cache (JSON in `filesDir`) and the curated fallback.
  - `PartyViewModel.events` reads `PartyRepository.events`.

- [ ] **Step 1: Write the tests (RED).**
  - No cache and no network gives the curated 3.
  - A server response replaces them and is cached.
  - The cache is used on the next cold start.
  - A party that fails to parse is skipped, not fatal.
- [ ] **Step 2: Run the tests.** Expected: FAIL.
- [ ] **Step 3: Implement** and wire the refresh on app start and on Party tab pull-to-refresh.
- [ ] **Step 4: Run the unit tests (flag on and off) and `:app:assembleDebug -PWALLET_ENABLED=true`.** Expected: PASS.
- [ ] **Step 5: Commit** `feat(app): parties come from the server`.

### Task 5: Pass holders, sold out, cancelled

**Files:**
- Modify: `features/party/EventDetailView.kt`, `features/vault/VaultView.kt`, `features/checkout/TicketCheckoutFlowView.kt`, `services/CommerceService.kt`
- Test: `app/src/test/java/com/ravers/app/party/PartyStatusTest.kt`

**Interfaces:**
- Consumes: Task 2 `SOLD_OUT` (`RVR03`, surfaced by PostgREST as message `SOLD_OUT`); Task 4 repository.
- Produces:
  - `fun partyChip(event: Event, listed: Boolean, cancelled: Boolean): String?`, returning "Cancelled", "No longer listed" or null.
  - Booking maps `SOLD_OUT` to "This pass just sold out."

- [ ] **Step 1: Write the tests (RED).**
  - The chip rules.
  - A held pass for an unlisted party builds its event from the `tickets.event` snapshot.
  - `SOLD_OUT` maps to its copy.
  - A pass with `remaining = 0` shows "Sold out" and can't be selected.
- [ ] **Step 2: Implement.**
- [ ] **Step 3: Run the tests.** Expected: PASS.
- [ ] **Step 4: Commit** `feat(app): sold out and cancelled party states`.

### Task 6: Party editor: details, lineup, passes, poster

**Files:**
- Create: `features/organizer/PartyEditorView.kt`
- Create: `features/organizer/PartyEditorStore.kt`
- Modify: `features/organizer/OrganizerView.kt` ("Create party" and per-party "Edit" for super admins; drafts listed with a status chip), `services/PartyService.kt` (save, status, poster upload), `app/Routes.kt` (`Route.PartyEditor(id: String?)`)
- Test: `app/src/test/java/com/ravers/app/party/PartyEditorTest.kt`

**Interfaces:**
- Consumes: Task 3 `PartyDraft`, `validateParty`; Task 1 RPCs; Storage bucket `party-posters`.
- Produces: `PartyEditorStore(service) { draft; problems; suspend fun save(publish: Boolean): SaveResult; suspend fun setStatus(s); suspend fun uploadPoster(bytes): String }`.
  - Steps: Details, Lineup, Passes, Venue (Task 7), Review.
  - The poster is picked with the system photo picker, cropped 4:5 and downscaled to 1600 px JPEG before upload, at path `<party_id>/<uuid>.jpg`.

- [ ] **Step 1: Write the tests (RED).**
  - A new draft starts empty with a slug from the name ("Void Frequency 2" gives `void-frequency-2`).
  - Save maps server codes to field errors.
  - A sold pass's price and delete controls are disabled.
  - Cancel asks for confirmation with "Refunds every pass as Rave Tokens. This can't be undone."
- [ ] **Step 2: Implement** using existing `Rv` components only.
- [ ] **Step 3: Run the unit tests (flag on and off) and assembleDebug.** Expected: PASS.
- [ ] **Step 4: Commit** `feat(app): party editor for super admins`.

### Task 7: Venue zones on a map

**Files:**
- Create: `features/organizer/VenueEditor.kt`
- Modify: `PartyEditorView.kt` (Venue step), `features/party/VenuePreview.kt` (take a `VenuePlan` parameter)
- Test: `app/src/test/java/com/ravers/app/party/VenueEditorTest.kt`

**Interfaces:**
- Consumes: Task 3 `VenuePlan`.
- Produces: `fun moveZone(plan, id, dx, dz): VenuePlan` and `fun resizeZone(plan, id, edge, d): VenuePlan`, which clamp inside the room, keep at least 2 m sides and never overlap the stage. Also `fun addZone(plan, name): VenuePlan` and `fun removeZone(plan, id): VenuePlan`, which refuse when a pass uses the zone.
  - The UI is a top-down canvas (1 m grid) with drag and resize handles, a zone sheet (name, colour from 6 presets, capacity, elevation, view, entry, includes) and a live 3D preview below.

- [ ] **Step 1: Write the tests (RED)** for clamp, minimum size, stage overlap and remove-in-use.
- [ ] **Step 2: Implement.**
- [ ] **Step 3: Run the tests and assembleDebug.** Expected: PASS.
- [ ] **Step 4: Commit** `feat(app): draw venue zones for the 3D view`.

### Task 8: Ship and verify

- [ ] **Step 1:** Apply 0010 and 0011 to project `kxbvrkociwrhfiifkvru`, in chunks at statement boundaries if a call is too long. Then verify:
  - 3 parties are published with eids unchanged;
  - `catalog_prices` is unchanged;
  - drift is 0.
- [ ] **Step 2:** Bump `versionCode`/`versionName` (next after 1.6). Build the release APK as `../RAVERS-v<version>.apk`.
- [ ] **Step 3: Emulator, as the super admin:**
  - create a party with a poster, a lineup and 2 passes on 2 zones, then publish it;
  - as a user, see it in the feed with its poster, view the 3D zones and buy a pass with tokens;
  - as the super admin, edit the price before any sale (ok) and after one (locked);
  - cancel the party, and the buyer's history shows the refund.
- [ ] **Step 4: Commit** the docs update (`docs/wallet-test-plan.md` acceptance list).
