# Cashfree Payments Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rave Token loads, party passes and store merch are paid through Cashfree. The server creates every order at its own price, and only a verified webhook or a server-side status check marks a payment paid.

**Architecture:**
- A `CashfreeGateway` implements the existing `GatewayAdapter` with plain `fetch`.
- One `wallet.gateway_orders` table tracks every Cashfree order, whether a top-up, a store order or a ticket.
- `gateway-webhook` and a `/confirm` route share one idempotent SQL credit.
- The app opens Cashfree's Android SDK checkout with the server's `payment_session_id` and always asks the server for the outcome.

**Tech Stack:** Deno edge functions, Postgres (Supabase), Kotlin + Compose, Cashfree Android PG SDK (`com.cashfree.pg:api`, approved by the owner).

**Spec:** `docs/superpowers/specs/2026-11-21-cashfree-payments-design.md`

## Global Constraints
- **Secrets only in Supabase Edge secrets:** `GATEWAY_MODE` = `dummy | cashfree_sandbox | cashfree_production`, `CASHFREE_APP_ID`, `CASHFREE_SECRET_KEY`. Never put them in code, tests, git or chat. Tests use fake values.
- **Hosts:** sandbox `https://sandbox.cashfree.com/pg`, production `https://api.cashfree.com/pg`. Pin `x-api-version` to Cashfree's current documented version, checked at build time and recorded in the report.
- **Webhook:** valid when `x-webhook-signature` = base64(HMAC-SHA256(`x-webhook-timestamp` + raw body, `CASHFREE_SECRET_KEY`)), compared timing-safe. Timestamps more than 5 minutes old are rejected. Only `PAYMENT_SUCCESS_WEBHOOK` credits.
- **Orders:** amounts are always computed on the server (top-up amount, or Σ `catalog_prices` × qty). Orders are created with a 30-minute `order_expiry_time`, and one open (`created`) order is allowed per (kind, ref_id), which is reused while unexpired.
- **Crediting:** the credit is idempotent on `paid_payment_id`, the amount must equal ours, and the ledger stays balanced. Direct pay posts `gateway_clearing` → `store_revenue` / `ticket_revenue`.
- **Payment method:** `upi | card | netbanking | wallet` from Cashfree's payment group. The orders check is widened, and `tickets.payment_method` is added with the same check.
- **Customer phone:** 10 digits, with any `+91` or leading `0` stripped. It is asked once in checkout if missing and saved to the profile.
- **Token loads:** gated by `app_config.token_loads_enabled` (default true). In `cashfree_production` mode a missing key means off.
- **Dummy mode:** `GATEWAY_MODE=dummy` keeps today's behaviour for tests.
- Every migration has a `.down.sql`. Unit, integration and SQL suites stay green.

## Review Focus
1. **Webhook arrives twice, or after `/confirm` already credited:** one credit, a 200 reply, no double tokens. → Task 1 SQL and Task 3 Deno tests.
2. **The app is killed after paying, before `/confirm`:** pending recovery confirms on the next open. → Task 5 test.
3. **The user retries a failed payment:** a new Cashfree order. Retrying an unexpired open one reuses it, with no second charge for one ticket. → Task 3 test.
4. **The webhook amount differs from ours:** refused and logged, nothing credited. → Task 1 test.
5. **Production mode without `token_loads_enabled`:** top-ups refused with a clear message, while passes and merch still work. → Task 3 test.

---

### Task 1: Gateway orders and idempotent credit (SQL)

**Files:**
- Create: `supabase/migrations/202611210012_gateway_orders.sql` and its `.down.sql`
- Test: `supabase/tests/sql/tests/22_gateway_orders.sql`
- Modify: `run.sh` (UPS lists)

**Interfaces:**
- Produces:
  - Table `wallet.gateway_orders(id uuid, kind text check in ('topup','order','ticket'), ref_id uuid, user_id uuid, amount bigint, gateway text, gateway_order_id text unique, status text check in ('created','paid','failed','expired'), paid_payment_id text unique, payment_method text, created_at, paid_at, expires_at)`, with a partial unique index on (kind, ref_id) where status = 'created'.
  - `wallet_private.open_gateway_order(p_user uuid, p_kind text, p_ref uuid, p_amount bigint, p_gateway text, p_gateway_order_id text, p_expires_at timestamptz) returns jsonb`, which returns `{ok, id, reused, gateway_order_id}` and reuses an unexpired `created` row.
  - `wallet_private.credit_gateway_order(p_gateway_order_id text, p_payment_id text, p_amount bigint, p_method text) returns jsonb`. A top-up calls the existing `credit_topup`; an order or ticket becomes paid with its `payment_method`, the ticket becomes `Confirmed`, and the ledger is posted. Codes: `NOT_FOUND | AMOUNT_MISMATCH`, or `{ok, replay}`.
  - `wallet_private.expire_gateway_orders()` and a pg_cron job `wallet_expire_gateway_orders` every 10 minutes (skipped where pg_cron is missing).
  - The widened `orders_payment_method_check`, `tickets.payment_method`, and the config `token_loads_enabled`.
  - Wrappers `public.wallet_svc_open_gateway_order`, `wallet_svc_credit_gateway_order` and `wallet_svc_gateway_order_status` (service_role only).

- [ ] **Step 1: Write `22_gateway_orders.sql` (RED).**
  - Open, then open again, reuses. Open after expiry makes a new one.
  - Credit order and credit ticket: paid, method set, ledger balanced.
  - Credit twice gives `replay`, with one ledger txn.
  - A wrong amount gives `AMOUNT_MISMATCH` and nothing changes.
  - A top-up credit makes a lot valid for 12 months.
  - Expiry marks old `created` rows `expired`.
- [ ] **Step 2: Run the suite.** Expected: FAIL.
- [ ] **Step 3: Implement the migration and its down.**
- [ ] **Step 4: Run the suite.** Expected: `RESULT: PASS`.
- [ ] **Step 5: Commit** `feat(payments): gateway orders and idempotent credit`.

### Task 2: Cashfree adapter (edge)

**Files:**
- Modify: `supabase/functions/_shared/gateway.ts`, `_shared/gateway_test.ts`
- Create: `_shared/cashfree.ts`, `_shared/cashfree_test.ts`

**Interfaces:**
- Produces:
  - `GatewayAdapter` becomes `{ name; createOrder(ref: string, amount: number, customer: {id: string, phone: string, email?: string}): Promise<GatewayOrder>; verifyWebhook(raw, headers): Promise<boolean>; parseWebhook(body): ParsedWebhook; fetchOrder(orderId: string): Promise<{status: 'PAID'|'ACTIVE'|'EXPIRED'|'TERMINATED', paymentId?: string, amount: number, method?: string}> }`.
  - `GatewayOrder.checkout` = `{type:'cashfree', payment_session_id, order_id, environment:'SANDBOX'|'PRODUCTION'}`. The dummy adapter keeps `{type:'dummy', order_id}`.
  - `gatewayFromEnv(env)` returns Dummy, Cashfree sandbox or Cashfree production.
  - `WebhookPayment` gains `method`.

- [ ] **Step 1: Write the tests (RED)**, with a mocked `fetch` and fake keys:
  - The create request goes to the right host with the right headers and body (amount, INR, customer, `notify_url`, `order_expiry_time` 30 minutes).
  - Signature: valid passes, a tampered body fails, a stale timestamp fails.
  - `parseWebhook` handles `PAYMENT_SUCCESS_WEBHOOK` and ignores other events.
  - `fetchOrder` maps the status.
  - The payment group maps to the method.
- [ ] **Step 2: Implement.**
- [ ] **Step 3: Run** `deno task test:unit`, `deno task check` and `deno task lint` from `supabase/functions`. Expected: PASS.
- [ ] **Step 4: Commit** `feat(payments): Cashfree gateway adapter`.

### Task 3: Pay, confirm and webhook routes (edge)

**Files:**
- Modify: `supabase/functions/wallet/handler.ts`, its test, `gateway-webhook/handler.ts` and its test, `_shared/db.ts` (RPC signatures), `_shared/errors.ts` (`PRICE_MISMATCH`, `TOKEN_LOADS_OFF`, `PHONE_REQUIRED`), and the integration test (applies 0012)

**Interfaces:**
- Consumes: the Task 1 RPCs and the Task 2 adapter.
- Produces:
  - `POST /wallet/topups {amount}`. `POST /checkout/orders/:id/pay` and `POST /checkout/tickets/:id/pay`, both taking `{phone?}` and returning `{gateway_order_id, checkout}`.
  - `POST /checkout/:gateway_order_id/confirm`, returning `{status:'paid'|'pending'|'failed', balance?}`.
  - The webhook calls `credit_gateway_order`.
  - `flags_for` adds `gateway_mode`, so the app can hide the test-mode copy.

- [ ] **Step 1: Write the tests (RED).**
  - Pay for another user's order gives 404.
  - A client total different from `catalog_prices` gives `PRICE_MISMATCH`.
  - No phone and none in the profile gives `PHONE_REQUIRED`.
  - Retrying an open order returns the same `gateway_order_id`.
  - `/confirm` with fetchOrder PAID credits once, and a second confirm is a replay.
  - Webhook: an invalid signature gives 401; a duplicate gives 200 with no second credit.
  - Production mode with token loads off gives top-up `TOKEN_LOADS_OFF`.
- [ ] **Step 2: Implement.**
- [ ] **Step 3: Run the unit and integration tests.** Expected: PASS.
- [ ] **Step 4: Commit** `feat(payments): Cashfree pay, confirm and webhook`.

### Task 4: Cashfree checkout in the app

**Files:**
- Modify: `gradle/libs.versions.toml`, `app/build.gradle.kts` (add `com.cashfree.pg:api`, the current stable version), `app/proguard-rules.pro` (Cashfree keep rules from their docs)
- Create: `app/src/main/java/com/ravers/app/features/checkout/CashfreeCheckout.kt`
- Create: `features/checkout/PhonePrompt.kt`
- Test: `app/src/test/java/com/ravers/app/checkout/CashfreeCheckoutTest.kt`

**Interfaces:**
- Produces:
  - `@Serializable data class GatewayCheckout(type, payment_session_id?, order_id, environment?)`.
  - `suspend fun FragmentActivity.payWithCashfree(c: GatewayCheckout): SdkOutcome`, where `SdkOutcome` is `Returned | Cancelled | Failed(message)`. It uses the SDK's current recommended checkout (Drop or Web Checkout) with `CFSession`.
  - `fun normalizePhone(input: String): String?` gives 10 digits or null.

- [ ] **Step 1: Write the tests (RED).**
  - `normalizePhone`: "+91 98765 43210" gives "9876543210", "09876543210" gives "9876543210", "12345" gives null.
  - Checkout JSON parses for both cashfree and dummy.
  - SDK error codes map to outcomes.
- [ ] **Step 2: Implement.**
- [ ] **Step 3: Run the unit tests and `assembleRelease -PWALLET_ENABLED=true`** (R8 must keep the SDK). Expected: PASS.
- [ ] **Step 4: Commit** `feat(app): Cashfree checkout helper`.

### Task 5: Wire token loads, merch and passes

**Files:**
- Modify: `features/wallet/WalletStore.kt` (topUp: cashfree flow, dummy unchanged), `features/wallet/WalletEntry.kt` (`LoadTokensSheet`), `services/WalletService.kt`, `services/CommerceService.kt` (pay and confirm), `features/checkout/CheckoutFlowView.kt`, `TicketCheckoutFlowView.kt`, `CheckoutShared.kt` (test-mode copy only when `gateway_mode == 'dummy'`)
- Create: `features/checkout/PendingPayments.kt`
- Test: `app/src/test/java/com/ravers/app/checkout/PendingPaymentsTest.kt`

**Interfaces:**
- Consumes: the Task 3 routes and the Task 4 helper.
- Produces:
  - `object PendingPayments { fun remember(gatewayOrderId); suspend fun confirmAll(service) }`. It persists to SharedPreferences and runs when Vault or Wallet opens and on app start.
  - Flow: pay route, then SDK, then `/confirm`. On paid, the existing success screen. On pending, "Payment processing. We'll update it shortly." On failed, the message, with the row kept pending.

- [ ] **Step 1: Write the tests (RED).**
  - A remembered order is confirmed on the next `confirmAll` and then forgotten.
  - A failed confirm keeps it.
  - The test-mode copy shows only in dummy.
- [ ] **Step 2: Implement.**
- [ ] **Step 3: Run the unit tests (flag on and off) and assembleDebug.** Expected: PASS.
- [ ] **Step 4: Commit** `feat(app): pay passes, merch and token loads with Cashfree`.

### Task 6: Ship to sandbox and verify

- [ ] **Step 1:** Apply 0012 live. Deploy `wallet` and `gateway-webhook` (as one bundled file per function with `deno bundle --minify`, as done for v1.1). Verify the anon smoke tests give 401.
- [ ] **Step 2 (owner):** In Supabase Edge secrets set `GATEWAY_MODE=cashfree_sandbox`, `CASHFREE_APP_ID` and `CASHFREE_SECRET_KEY` (sandbox keys). In the Cashfree dashboard set the webhook URL `https://<project>.supabase.co/functions/v1/gateway-webhook`.
- [ ] **Step 3:** Bump the version and build the release APK. On the emulator, with the sandbox UPI and card test values from Cashfree's docs, check each of:
  - load 500 tokens;
  - buy SIN-1;
  - book a pass.

  Each must be confirmed by the server, with drift 0. Then kill the app mid-payment and check that recovery confirms it.
- [ ] **Step 4:** Commit the docs (`docs/wallet-test-plan.md`, a go-live checklist with the production key swap and the Cashfree confirmation email).
