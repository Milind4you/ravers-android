# Universal Rave Tokens Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace per-event Rave Token purses with one wallet per user whose top-ups are lots that expire 3 months after loading, spendable at any party's tills, on party passes and on store merch.

**Architecture:** New migrations add `wallet.lots` / `wallet.lot_spends` / `wallet.catalog_prices`, move the ledger purse account from `'<wid>:<eid>'` to `'<wid>'`, and rewrite the wallet functions to consume lots FIFO by `expires_at` under the existing locks. Two user-callable SECURITY DEFINER RPCs pay orders and tickets from tokens at server prices. Edge functions and the app drop the payer-side event; the till's event decides settlement.

**Tech Stack:** Postgres (Supabase, pg_cron), Deno edge functions, Kotlin + Jetpack Compose, kotlinx.serialization, supabase-kt.

**Spec:** `docs/superpowers/specs/2026-11-16-universal-rave-tokens-design.md`

## Global Constraints
- Lot lifetime: `interval '3 months'` from `credited_at`, read from `wallet.app_config` key `token_lot_months` = `3`.
- Spend order: open lots `ORDER BY expires_at, created_at`; a spend fails with `INSUFFICIENT_FUNDS` unless unexpired `sum(remaining) >= amount`.
- Checkout uses tokens only when the balance covers the full total; no split payments.
- Purse ledger account id is exactly `'<wallet_id>'`; new account types `store_revenue`, `ticket_revenue`.
- Token-paid passes post to `ticket_revenue` (not `organizer_payable`); bar/stall payments still post to `organizer_payable` with the till's `eid`.
- Payer QR signs `eid = 0`; the server accepts `eid = 0` or `eid = till.eid`; QR format stays v1.
- Prices for token checkout come only from `wallet.catalog_prices`; mismatch → `PRICE_MISMATCH`, nothing debited.
- Every migration has a `.down.sql`; ledger txns stay balanced and `wallet_private.balance_drift` stays empty.
- Copy: "1 Rave Token = ₹1"; load notice: "Rave Tokens can be used at any RAVERS.IN party and in the store. Each load expires 3 months after you load it and is not refundable."
- Everything stays behind `BuildConfig.WALLET_ENABLED` && server `wallet_enabled`; sandbox gateway only.
- Roles are enforced on the server; admin Receive posts to `platform_revenue` and never changes the admin's balance; test tokens (10,000 per account, `is_test` lots) never reach organizer settlement or revenue and exist only where `test_tokens_enabled` is true.
- pg_cron job name `wallet_expire_lots`, schedule `30 21 * * *` (03:00 IST); migration skips creating it where pg_cron is unavailable (local test DB).

## Review Focus
1. A till redeem and a store/ticket token spend racing on the same wallet must never overspend → concurrency case (f) in Task 3.
2. A lot that expires between the app showing a balance and the spend → server declines `INSUFFICIENT_FUNDS`, app shows "Not enough Rave Tokens" → SQL test in Task 2, message test in Task 5.
3. Reversing a till payment whose lot has since expired → tokens go back to that lot, the next `expire_lots` forfeits them, ledger balanced → SQL test in Task 2.
4. Offline phone: a lot past `expires_at` by server-anchored clock must not count as available → `WalletStoreTest` case in Task 5.
5. Order/ticket whose client total disagrees with server prices, or that belongs to another user, or is already paid → `PRICE_MISMATCH` / `NOT_FOUND` / idempotent success, no debit → SQL tests in Task 3.

---

### Task 1: Lots schema and balance migration

**Files:**
- Create: `supabase/migrations/202611170001_universal_tokens.sql`, `supabase/migrations/202611170001_universal_tokens.down.sql`
- Modify: `supabase/tests/sql/run.sh` (apply/down/re-apply the new migrations in order after 202611050002), `supabase/tests/sql/helpers.sql` (add `tst.lots_of(wallet uuid) returns table(remaining bigint, expires_at timestamptz, status text)`)
- Test: `supabase/tests/sql/tests/13_lots.sql`

**Interfaces:**
- Produces: tables `wallet.lots(id uuid pk, wallet_id uuid fk, topup_id uuid unique null, amount bigint >0, remaining bigint >=0 <=amount, expires_at timestamptz, status text check in ('open','expired'), created_at)`, `wallet.lot_spends(id bigserial, lot_id uuid fk, kind text check in ('payment','order','ticket','reversal'), ref_id uuid, amount bigint <> 0, created_at)`, `wallet.catalog_prices(kind text check in ('product','pass'), ref text, price bigint >0, primary key(kind, ref))`; `app_config` row `token_lot_months = 3`; `topups.eid` nullable; ledger `account_type` check widened with `store_revenue`, `ticket_revenue`; `wallet_private.balance_drift` rewritten per wallet (lots vs ledger `'<wid>'`).

- [ ] **Step 1: Write `13_lots.sql`** (style of `02_topup.sql`). Cases: a seeded wallet with an open purse balance 700 on event A and 300 on event B → after the migration's data step, `tst.lots_of(w)` has one open lot `remaining = 1000`, `expires_at = migration_time + 3 months` (±1 min); both purses `status = 'closed'`, `forfeited` unchanged; ledger balance of `'<wid>'` = 1000 and of `'<wid>:<eid>'` = 0; `balance_drift` empty; `lots.remaining > amount` insert rejected.
- [ ] **Step 2: Run `supabase/tests/sql/run.sh`** → expected FAIL (`relation wallet.lots does not exist`).
- [ ] **Step 3: Write the migration.** Data step: for each open purse with `balance > 0`, `ledger_post` kind `adjustment` from `purse_account(wid,eid)` to `'<wid>'`, upsert one lot per wallet summing those balances (`topup_id null`), close the purses. Down: move lot remaining back to the latest-ending purse per wallet with an adjustment, reopen purses, drop the new objects, restore the old checks/view.
- [ ] **Step 4: Run `run.sh`** → all steps PASS including down/up reversibility.
- [ ] **Step 5: Commit** `feat(wallet): lots schema and universal purse migration`.

### Task 2: Universal wallet functions + nightly expiry

**Files:**
- Create: `supabase/migrations/202611170002_universal_tokens_functions.sql` (+ `.down.sql` restoring the 202611050002 definitions of every replaced function), `supabase/migrations/202611170004_lot_expiry_cron.sql` (+ `.down.sql`)
- Modify tests: `supabase/tests/sql/tests/02_topup.sql, 03_redeem.sql, 05_reversal.sql, 06_close_settlement.sql, 07_ledger.sql, 08_rls.sql, 10_till.sql, 11_account_delete.sql, 12_section6.sql`, `supabase/tests/sql/concurrency.sh`, `run.sh`
- Test: extend `13_lots.sql`

**Interfaces:**
- Consumes: Task 1 tables.
- Produces (all `wallet_private`, wrapped by `public.wallet_svc_*` with the same args):
  - `universal_purse_account(p_wallet uuid) returns text` → `p_wallet::text`
  - `expire_lots(p_wallet uuid default null) returns int` (lots expired); posts `'<wid>'` → `forfeited_revenue` kind `forfeit` per lot, `remaining = 0`, `status = 'expired'`
  - `consume_lots(p_wallet uuid, p_amount bigint, p_kind text, p_ref uuid) returns bigint` (new balance) — locks open unexpired lots `FOR UPDATE` in spend order, raises `INSUFFICIENT_FUNDS` (via `wallet_private.err`) if short, writes `lot_spends` rows (negative amounts)
  - `restore_lots(p_kind text, p_ref uuid, p_reversal_ref uuid) returns bigint` — adds back exactly the `lot_spends` of `p_ref`, writes `reversal` rows
  - `create_topup(p_user uuid, p_amount bigint, p_gateway text, p_gateway_order_id text)`; legacy 5-arg `create_topup(p_user, p_eid, …)` kept, ignores `p_eid`
  - `credit_topup(…)` same signature; creates the lot `expires_at = credited_at + make_interval(months => cfg_int('token_lot_months'))`
  - `redeem(…)` same signature; `p_eid` must be `0` or `till.eid` else `WRONG_EVENT`; ledger `'<wid>'` → `organizer_payable` (till eid)
  - `reverse_payment(…)` same signature; uses `restore_lots`
  - `close_event(…)` no longer touches balances; `settlement(…)` drops per-event `forfeited_total`
  - `get_wallet(p_user uuid)` now VOLATILE, calls `expire_lots(wallet)` first; returns `{ok, wallet_id, status, balance, next_expiry: {amount, expires_at} | null, lots: [{id, amount, remaining, expires_at}], history: [...], server_time_ms}`; history `type` ∈ `topup|payment|reversal|expired|order|ticket`, `eid` null except payment/reversal, plus `label` (vendor name / product summary / event name)
- pg_cron migration: `do $$ begin if exists (select 1 from pg_available_extensions where name = 'pg_cron') then create extension if not exists pg_cron; perform cron.schedule('wallet_expire_lots', '30 21 * * *', 'select wallet_private.expire_lots()'); end if; end $$;` Down: `cron.unschedule('wallet_expire_lots')` when present.

- [ ] **Step 1: Rewrite the per-event assertions** in the listed tests to the universal model (balances read from `j->>'balance'`, no `EVENT_CLOSED` on top-up, `WRONG_EVENT` only for `eid` ≠ 0 and ≠ till's), and add to `13_lots.sql`:
  - `fifo_spend`: lots 500 (expires +10d) and 500 (expires +80d); redeem 700 → first lot 0, second 300.
  - `spend_across_events`: top-up once, redeem 200 at a till of event A and 300 at a till of event B with `p_eid = 0` → both APPROVED, balance after = total − 500.
  - `expired_lot_not_spendable`: set lot `expires_at = now() - interval '1 second'`, redeem → `INSUFFICIENT_FUNDS`, `expire_lots()` returns 1, ledger `forfeited_revenue` +amount.
  - `reverse_into_expired_lot`: pay 300, expire the lot, reverse → lot `remaining` 300 then next `expire_lots()` forfeits 300; drift empty.
  - `get_wallet_shape`: `next_expiry.amount` = soonest lot remaining; history has an `expired` row.
- [ ] **Step 2: Run `run.sh`** → FAIL on the new/rewritten cases.
- [ ] **Step 3: Write `202611170002_universal_tokens_functions.sql`** with the signatures above (each replaced function `create or replace`; keep every existing lock and replay rule; `consume_lots` runs after the wallet `FOR SHARE` lock in `redeem`). Write `202611170004_lot_expiry_cron.sql`.
- [ ] **Step 4: Update `concurrency.sh`** case (a) "50 parallel redeems vs 1000" to spread across two events' tills with `eid 0`; expected never negative, lots sum = ledger.
- [ ] **Step 5: Run `run.sh`** → all PASS (incl. down/up).
- [ ] **Step 6: Commit** `feat(wallet): universal balance with FIFO lots and nightly expiry`.

### Task 3: Pay orders and passes with tokens (server)

**Files:**
- Create: `supabase/migrations/202611170003_token_checkout.sql` (+ `.down.sql`)
- Modify: `supabase/tests/sql/bootstrap.sql` (stub `public.orders` and `public.tickets` with the live columns, checks, RLS insert/select policies and grants listed in the spec), `supabase/tests/sql/concurrency.sh`, `supabase/seed/wallet_sandbox.sql` (seed `catalog_prices`)
- Test: `supabase/tests/sql/tests/14_token_checkout.sql`

**Interfaces:**
- Consumes: `consume_lots`, `expire_lots`, `universal_purse_account` (Task 2).
- Produces:
  - `public.spend_tokens_for_order(p_order uuid) returns jsonb` and `public.spend_tokens_for_ticket(p_ticket uuid) returns jsonb` — `security definer`, `set search_path = ''`, executable by `authenticated` only; return `{ok: true, balance, paid_at}` or `{ok: false, code}` with codes `NOT_FOUND | PRICE_MISMATCH | INSUFFICIENT_FUNDS | FROZEN | BAD_REQUEST`.
  - Order price = Σ over `items[]` of `catalog_prices(product, item->'product'->>'id').price × item->>'quantity'`; ticket price = `catalog_prices(pass, event_id || ':' || tier->>'id').price × quantity`; any missing price → `PRICE_MISMATCH`.
  - Effects: lock row `FOR UPDATE`, owner = `auth.uid()`, `payment_status='pending'` (already `paid` with `payment_method='tokens'`/ a ticket with token `lot_spends` → return ok without debit), `consume_lots(…, 'order'|'ticket', id)`, ledger `'<wid>'` → `store_revenue` | `ticket_revenue`, set order `payment_status='paid', payment_method='tokens'`; ticket `payment_status='paid', status='Confirmed'`.
  - `orders_payment_method_check` widened to `('upi','card','tokens')`.
- Seed values (from the app catalog): products `drop-a 4499, drop-b 5499, drop-c 7199, catalog-a 1999, catalog-b 2499, catalog-c 3499, catalog-d 5499, catalog-e 3599, catalog-f 7199, sin-1 4999, ravers-tee 2499`; passes `evt-void-frequency:p1 799, :p2 999, :pit 1299, :deck 2499`, `evt-bassment-004:p1 899, :pit 1399, :deck 2799`, `evt-bassment-005:p1 899, :pit 1399, :deck 2799`. Verify each against `features/home/HomeStore.kt` and `features/party/PartyStore.kt` before seeding.

- [ ] **Step 1: Write `14_token_checkout.sql`**: `order_paid_in_full` (balance 5000, SIN-1 ×1 → ok, balance 1, order paid/tokens, ledger `store_revenue` 4999); `order_short` (balance 600 → `INSUFFICIENT_FUNDS`, order still pending); `order_price_mismatch` (item price edited to 1 in jsonb, total 1 → `PRICE_MISMATCH`, no debit); `order_not_owner` (other user → `NOT_FOUND`); `order_idempotent` (second call ok, balance unchanged); `ticket_paid` (Front Pit ×1 → `ticket_revenue` 1299, ticket Confirmed); `pending_test_booking_payable`; `frozen_wallet` → `FROZEN`; `client_cannot_update_paid` (as `authenticated`, `update orders set payment_status='paid'` → permission denied).
- [ ] **Step 2: Run `run.sh`** → FAIL.
- [ ] **Step 3: Write the migration and seed rows; update bootstrap stubs.**
- [ ] **Step 4: Add concurrency case (f)** to `concurrency.sh`: balance 1000, in parallel one redeem of 700 and one `spend_tokens_for_order` costing 700 → exactly one succeeds, balance 300, drift empty.
- [ ] **Step 5: Run `run.sh`** → PASS.
- [ ] **Step 6: Commit** `feat(wallet): pay orders and passes with Rave Tokens`.

### Task 4: Edge functions and QR vector

**Files:**
- Modify: `supabase/functions/wallet/handler.ts:71-87` (`POST /wallet/topups` body `{amount}`; `eid` optional and ignored; call `wallet_svc_create_topup(p_user, p_amount, p_gateway, p_gateway_order_id)`), `supabase/functions/till/handler.ts:240-274` (accept `q.eid === 0`; pass `p_eid: q.eid` unchanged — SQL decides), `supabase/functions/_shared/db.ts` (RPC arg shapes), `docs/wallet/qr-vectors.json` (add one vector with `eid: 0`)
- Test: `supabase/functions/wallet/handler_test.ts`, `supabase/functions/till/handler_test.ts`, `supabase/functions/_shared/qr_test.ts`, `supabase/functions/_shared/testing/integration.itest.ts`

**Interfaces:**
- Consumes: Task 2 SQL signatures.
- Produces: `POST /wallet/topups {amount: number}` → `{ok, topup_id, gateway, checkout}`; `GET /wallet` passes through the Task 2 `get_wallet` shape.

- [ ] **Step 1: Tests**: `topup without eid creates universal topup`; `topup with legacy eid still works`; `redeem accepts eid 0`; `redeem with another event's eid → WRONG_EVENT`; QR `eid 0 vector round-trips`; integration "pay at two events from one load".
- [ ] **Step 2: Run** `cd supabase/functions && deno task test:unit` → FAIL.
- [ ] **Step 3: Implement the handler changes.**
- [ ] **Step 4: Run** `deno task test:unit && deno task test:integration && deno task check && deno task lint` → PASS.
- [ ] **Step 5: Commit** `feat(wallet): universal top-ups and eid-0 redeem in edge functions`.

### Task 5: App wallet data layer

**Files:**
- Modify: `app/src/main/java/com/ravers/app/core/wallet/WalletModels.kt`, `core/wallet/WalletLocalState.kt`, `services/WalletService.kt`, `features/wallet/WalletStore.kt`, `services/CommerceService.kt`
- Test: `app/src/test/java/com/ravers/app/walletcore/ModelParsingTest.kt, WalletLocalStateTest.kt, WalletStoreTest.kt, Fakes.kt`, `app/src/test/java/com/ravers/app/wallet/QrVectorsTest.kt`

**Interfaces:**
- Produces:
  - `WalletSnapshot(…, balance: Long = 0, lots: List<TokenLot> = emptyList(), nextExpiry: NextExpiry? = null, history)`; remove `purses`/`purse(eid)`.
  - `@Serializable data class TokenLot(id: String, amount: Long, remaining: Long, @SerialName("expires_at") expiresAt: String)`, `data class NextExpiry(amount: Long, @SerialName("expires_at") expiresAt: String)`.
  - `HistoryItem.eid: Long? = null`, `label: String? = null`; types `topup|payment|reversal|expired|order|ticket`.
  - `PendingPayment` without `eid`; `WalletLocalState.pendingTotal(): Long`.
  - `WalletApi.createTopup(amount: Long)`; `TopupRequest(amount: Long)`.
  - `WalletStore.readiness(): OfflineReadiness` (available = Σ lots with `expiresAt` > server-anchored now − pending), `preparePayment(amount: Long)` signs `eid = 0`, `topUp(amount: Long)`, `suspend fun payOrderWithTokens(orderId: String): WalletResult<SpendResult>`, `suspend fun payTicketWithTokens(ticketId: String): WalletResult<SpendResult>`; `data class SpendResult(ok: Boolean, balance: Long? = null, code: String? = null)`.
  - `WalletMessages.forCode("PRICE_MISMATCH")` = "Prices changed. Refresh and try again."; `"INSUFFICIENT_FUNDS"` keeps "Not enough Rave Tokens left for this event." → change to "Not enough Rave Tokens." (update `WalletCopyTest`).
  - `NotReadyReason.EventClosed` removed.

- [ ] **Step 1: Tests**: `ModelParsingTest.parses universal wallet` (JSON from Task 2 shape → balance, 2 lots, nextExpiry, an `expired` history row with null eid); `WalletStoreTest.available excludes lots expired by server clock` (lot expired 1 s ago by `ServerClock`, other 500 → available 500 − pending); `WalletStoreTest.payment QR signs eid 0`; `WalletLocalStateTest.pendingTotal has no event`; `WalletStoreTest.payOrderWithTokens maps PRICE_MISMATCH`; `QrVectorsTest` includes the eid-0 vector.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest -PWALLET_ENABLED=true` → FAIL (compile errors are the expected failure).
- [ ] **Step 3: Implement** the models/store/service changes; the spend calls are `client.postgrest.rpc("spend_tokens_for_order", {p_order})` / `("spend_tokens_for_ticket", {p_ticket})` in `CommerceService`, surfaced through `WalletStore`.
- [ ] **Step 4: Run** the tests with the flag on and off → PASS.
- [ ] **Step 5: Commit** `feat(app): universal Rave Tokens data layer`.

### Task 6: App wallet screens

**Files:**
- Modify: `features/wallet/WalletEntry.kt` (`EventTokensCard` → `TokensCard(onPay, onLoad)`, `TopUpScreen` without event picker, `WalletPayEntry()` without eid, history labels), `features/wallet/TokenSurfaces.kt` (`EventKicks` → wallet balance + whether the user holds a pass for a live event; `PassTokensRow`, `LoadTokensPromptCard`, `RaveTokenBalancePill` from `snapshot.balance`), `features/wallet/LivePayBar.kt` (`livePurse` → `liveEvent(tickets, now)`; shortcut extra removed), `features/wallet/RaveTokensIntro.kt` (page 3 copy), `core/components/RaveTokens.kt` (`EXPIRY_NOTE` = "Each load expires 3 months after you load it."), `app/Routes.kt` (`Route.WalletPay` → `data object`), `app/RootView.kt`, `app/AppViewModel.kt`, `MainActivity.kt` (drop `EXTRA_PAY_EID`/`pendingPayEid`), `features/vault/VaultView.kt:186`, `features/party/EventDetailView.kt:131-255`, `features/checkout/TicketCheckoutFlowView.kt:277-286`
- Test: `app/src/test/java/com/ravers/app/wallet/LivePurseTest.kt` → `LiveEventTest.kt`, `TokenSurfacesTest.kt`, `WalletCopyTest.kt`

**Interfaces:**
- Consumes: Task 5 `WalletSnapshot`, `readiness()`, `topUp(amount)`, `preparePayment(amount)`.
- Produces: `fun liveEvent(heldEventIds: Set<String>, events: List<OpenEvent>, now: Instant): OpenEvent?` (live window = `startsAt − 2 h` … `endsAt`); `@Composable fun TokensCard(onPay: () -> Unit, onLoad: () -> Unit, modifier: Modifier = Modifier)`.
- UI copy: card shows `RaveTokenAmount(balance)` + "left", `RaveTokens.RATE_NOTE`, next expiry line "{amount} tokens expire {d MMM}" when `nextExpiry != null`; "Expiring" list of lots sorted by date; history labels "Loaded", vendor name, product/pass label, "Expired".

- [ ] **Step 1: Tests**: `LiveEventTest.live only for held pass inside window` (boundaries from old `LivePurseTest`: −2 h inclusive, `endsAt` exclusive); `TokenSurfacesTest.balance pill sums universal balance`; `WalletCopyTest.expiry note is lot based` (asserts the exact `EXPIRY_NOTE` and that no copy contains "set ends").
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** the screens (keep the current visual design and components; only content/structure changes listed above).
- [ ] **Step 4: Run** unit tests (flag on/off) and `./gradlew :app:assembleDebug -PWALLET_ENABLED=true` → PASS.
- [ ] **Step 5: Commit** `feat(app): one Rave Tokens wallet across the app`.

### Task 7: Pay with tokens at checkout (app)

**Files:**
- Modify: `features/checkout/CheckoutShared.kt:560` (`CheckoutPaymentChoice` gains `tokens: TokenOption?` and `onSelectTokens`), `features/checkout/CheckoutFlowView.kt:233-251`, `features/checkout/TicketCheckoutFlowView.kt:107-160`
- Create: `features/checkout/TokenOption.kt`
- Test: `app/src/test/java/com/ravers/app/checkout/TokenOptionTest.kt`

**Interfaces:**
- Consumes: `WalletStore.readiness()`, `payOrderWithTokens`, `payTicketWithTokens` (Task 5), `walletVisible()`.
- Produces: `data class TokenOption(val balance: Long, val total: Long) { val enabled: Boolean; val hint: String }` with `enabled = balance >= total`, `hint` = "You have {balance} tokens; this costs {total}" when disabled, "Pay {total} tokens" when enabled (numbers via `RaveTokens.number`).
- Flow: tokens selected → device screen-lock confirmation (`authenticateWallet` without a signature, or BiometricPrompt DEVICE_CREDENTIAL) → create the order/ticket as today (pending) → spend RPC → on ok show the existing success screen and refresh wallet; on `INSUFFICIENT_FUNDS`/`PRICE_MISMATCH` show `WalletMessages.forCode` and leave the row pending; offline → "Connect to pay with Rave Tokens."

- [ ] **Step 1: Tests**: `TokenOptionTest.enabled only when balance covers total` (600 vs 4999 → disabled, hint "You have 600 tokens; this costs 4,999"; 5000 vs 4999 → enabled; equal → enabled).
- [ ] **Step 2: Run** → FAIL.
- [ ] **Step 3: Implement** `TokenOption` and wire both checkouts; the option renders only when `walletVisible()`.
- [ ] **Step 4: Run** unit tests (flag on/off) → PASS.
- [ ] **Step 5: Commit** `feat(app): pay orders and passes with Rave Tokens`.

### Task 9: User & Admin access, Receive Tokens, test tokens

Runs after Task 7 and before Task 8 (ships in v1.1). Spec: "Addendum: User & Admin access, test tokens".

**Files:**
- Create: `supabase/migrations/202611170005_admin_receive_test_tokens.sql` + `.down.sql`; `supabase/tests/sql/tests/14_admin_test_tokens.sql`
- Modify: `supabase/functions/wallet/handler.ts` (+ `handler_test.ts`, integration test applies 0005); `supabase/seed/wallet_sandbox.sql` (`test_tokens_enabled` true)
- App: `features/wallet/WalletStore.kt` (role + receive calls), new `features/wallet/AdminReceiveView.kt`, `features/profile/ProfileView.kt` (admin row), `Route.AdminReceive`; tests `app/src/test/java/com/ravers/app/wallet/AdminReceiveTest.kt`

**Interfaces:**
- Consumes: `consume_lots`, `restore_lots`, `universal_purse_account`, `ledger_post`, `ensure_wallet`, `is_admin`, `key_for_verify`, QR decode/verify in `_shared` (Tasks 1-4); `QrScanner(active, onCode)`; `WalletStore`, `walletVisible()` (Tasks 5-6).
- Produces (SQL): tables `wallet.admin_receipts (id, admin_user, kid, ctr, wallet_id, order_id, amount, signed_ts, accepted_at, balance_after, unique(kid,ctr), unique(admin_user, order_id))`, `wallet.admin_role_log`, `wallet.test_grants (wallet_id pk, lot_id, granted_at)`; `wallet.lots.is_test boolean not null default false`; account types `platform_revenue`, `test_funding`; ledger kinds `admin_receipt`, `test_grant`, `test_reclass`; config `test_tokens_enabled` (false in migration), `test_token_grant` = 10000; functions `wallet_private.assign_admin(p_actor uuid, p_target uuid, p_grant boolean) returns jsonb`, `wallet_private.admin_receive(p_admin uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid bigint, p_amount bigint, p_order_id text, p_signed_ts bigint) returns jsonb` (`{ok, status APPROVED|DECLINED, code?, receipt_id, amount, balance, replay}`), `wallet_private.grant_test_tokens(p_wallet uuid) returns boolean`, `wallet_private.grant_test_tokens_all() returns int`; `public.wallet_role()` and `public.wallet_assign_admin(p_target uuid, p_grant boolean)` (authenticated, use `auth.uid()`), `public.wallet_svc_admin_receive(...)`, `public.wallet_svc_admin_receipts(p_admin uuid)` (service_role). `ensure_wallet` grants test tokens to a new wallet when enabled; `redeem` takes the same per-key lock and treats a `(kid,ctr)` in `admin_receipts` as `CODE_USED`; `get_wallet` history adds types `admin_receipt` (label "Paid to RAVERS.IN") and `test_grant` (label "Test tokens").
- Produces (edge): `POST /wallet/admin/receive {qr, amount, order_id}` → 403 `NOT_ADMIN` for non-admins; `GET /wallet/admin/receipts`.
- Produces (app): `WalletStore.isAdmin: Boolean` (state, from `wallet_role()` on wallet load, false on error/sign-out), `suspend fun receive(qr: String, amount: Long): ReceiveResult` (`Approved(amount)` / `Declined(message)`), `fun receiveAmountProblem(text: String, maxPayment: Long): String?`.

- [ ] **Step 1: SQL tests first** (`14_admin_test_tokens.sql`, run → FAIL): (a) non-admin `assign_admin` → `NOT_ADMIN`, admin grants then revokes, log rows written, last admin cannot revoke self; (b) admin_receive by non-admin → `NOT_ADMIN`, nothing debited; (c) admin receive 300 from a payer with 1,000 → payer 700, admin balance unchanged, `platform_revenue` +300, drift empty; (d) same `(kid,ctr)` again at a till → `CODE_USED`, and a till-used code at admin receive → `CODE_USED`; same admin+order+amount → replay, no second debit; (e) QR `eid` ≠ 0 → `WRONG_EVENT`; insufficient → `INSUFFICIENT_FUNDS`; (f) `test_tokens_enabled` false → `ensure_wallet` grants nothing; true → new wallet has 10,000 in one `is_test` lot; `grant_test_tokens_all()` gives every existing user exactly one grant (twice → no second grant) and keeps their earlier balance; (g) a 12,000 till payment from 2,000 real + 10,000 test leaves `organizer_payable` +2,000 and `test_funding` net 0 for that wallet's test tokens spent; reversal restores both lots and undoes the reclass; store order paid half-test: `store_revenue` counts only the real part; (h) `wallet_role()` returns `admin`/`user`; down/up reversibility.
- [ ] **Step 2: Implement** the migration (+ down) until the SQL suite passes; update the sandbox seed.
- [ ] **Step 3: Edge tests first** (`handler_test.ts`): receive by non-admin → 403; bad signature → `BAD_SIGNATURE`; `amt` ≠ amount → `AMOUNT_MISMATCH`; expired QR → `EXPIRED`; approved passes decoded fields to `wallet_svc_admin_receive`. Implement; run unit + integration → PASS.
- [ ] **Step 4: App tests first** (`AdminReceiveTest`): `receiveAmountProblem("", 5000)` → "Enter an amount", `"0"` → "Enter an amount", `"6000"` with max 5000 → "Up to 5,000 tokens at a time", `"300"` → null; Profile shows the admin row only when `isAdmin && walletVisible()` (pure helper `showReceiveTokens(isAdmin, walletVisible)`); decline codes map via `WalletMessages.forCode` (`CODE_USED` → existing copy, `NOT_ADMIN` → "Only RAVERS.IN admins can receive tokens."). Implement `AdminReceiveView` (amount → scan → result, existing dark components) and the Profile row "Receive Tokens" / "Take Rave Tokens by QR". Run unit tests flag on/off + `assembleDebug` → PASS.
- [ ] **Step 5: Commit** (one separate commit for the feature, fixes may follow) `feat(wallet): admin Receive Tokens, server roles and test tokens`.
- [ ] **Step 6 (Task 8 does it on the emulator):** sign in as USER → 10,000 test tokens visible, no Receive row; pay SIN-1 with tokens; sign in as ADMIN → Receive row; receive 300 from the USER's Pay QR → USER balance −300, ADMIN balance unchanged, both histories show it.

### Task 8: Ship and verify

**Files:** none new (deploy + release build); update `docs/wallet-test-plan.md` acceptance list for universal tokens.

- [ ] **Step 1: Apply** migrations `202611170001` → `0005`, set `test_tokens_enabled` = true and run `grant_test_tokens_all()`, to project `kxbvrkociwrhfiifkvru` (Supabase MCP `apply_migration`), seed `catalog_prices`, deploy `wallet` and `till` edge functions.
- [ ] **Step 2: Verify server** with SQL: owner wallet shows one open lot with the migrated balance (1,400) expiring 3 months out; `select * from wallet_private.balance_drift` empty; `select * from cron.job where jobname = 'wallet_expire_lots'` returns 1 row.
- [ ] **Step 3: Build** `./gradlew :app:testDebugUnitTest :app:assembleRelease -PWALLET_ENABLED=true`, install on the emulator.
- [ ] **Step 4: Emulator checks** (release build), including Task 9 Step 6 (USER and ADMIN): Tokens tab shows one balance + next expiry; Load 500 (no event picker) → balance +500 with a 3-month date; Pay screen has no event; buy SIN-1 with tokens when balance ≥ 4,999 (order paid, balance drops) and option disabled with the hint when short; book a Bassment pass with tokens (ticket Confirmed); set one lot's `expires_at` to the past via SQL → after refresh it is gone and history shows "Expired".
- [ ] **Step 5: Commit** docs update; copy the APK to `../RAVERS-v1.1.apk` and send it.
