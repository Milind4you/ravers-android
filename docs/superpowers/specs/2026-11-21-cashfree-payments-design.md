# Cashfree payments: design

## Why
Every payment is simulated today: Rave Token top-ups use the `DummyGateway` (`GATEWAY_MODE=dummy`), and
passes and merch are saved as "test mode, no money is charged". The owner has a Cashfree account and wants
real payments. Cashfree asked to be told once a production transaction succeeds.

## Decisions (owner, 21 Nov)
- Cashfree handles **all three**: loading Rave Tokens, party passes and store merch.
- The app uses **Cashfree's Android SDK** (new dependency, approved) for an in-app payment sheet with UPI apps,
  cards and netbanking.
- Rave Tokens stay valid 1 year after the last load (already live).

## Goals / non-goals / anti-goals
- Goals:
  - The server creates every Cashfree order with an amount it computes itself.
  - Payment is confirmed only by a signature-verified webhook, or by a server-side order-status check.
  - Test with Cashfree's sandbox first, then switch to production by changing only secrets.
  - Each Cashfree order credits exactly once.
- Non-goals: refunds through the app (done in the Cashfree dashboard for now); saved cards; subscriptions;
  payouts to organizers; iOS.
- Anti-goals:
  - A secret key in the app, in git or in chat.
  - Crediting tokens or marking an order paid because the app says so.
  - Double credit on a webhook retry.
  - An amount the client chose.

## Approaches considered
1. **Server-created orders, Android SDK checkout, webhook plus status-check confirmation (chosen).** This is
   Cashfree's standard flow and fits the existing `GatewayAdapter` and `gateway-webhook`.
2. Payment links or hosted page only: no SDK, but a worse UX, and rejected by the owner.
3. Client-side order creation: needs the secret in the app. Rejected.

## Design

### Secrets and modes (Supabase Edge Function secrets, set by the owner, never in code)
- **Secrets**: `GATEWAY_MODE` = `dummy | cashfree_sandbox | cashfree_production`, `CASHFREE_APP_ID`,
  `CASHFREE_SECRET_KEY`.
- **Webhook signing**: Cashfree signs webhooks with the secret key. `GATEWAY_WEBHOOK_SECRET` stays for the
  dummy mode.
- **Hosts**: sandbox uses `https://sandbox.cashfree.com/pg` and production uses `https://api.cashfree.com/pg`,
  with a pinned `x-api-version` (the builder checks the current version in Cashfree's docs).

### Server
- **`CashfreeGateway implements GatewayAdapter`** (`_shared/gateway.ts`), using plain `fetch` (no Deno SDK):
  - `createOrder(ref, amount, customer)` sends `POST /orders` with `order_id` (our id), `order_amount`,
    `order_currency: INR`, `customer_details {customer_id, customer_phone, customer_email}` and
    `order_meta.notify_url` (the `gateway-webhook` URL). It returns `{orderId, checkout: {type: 'cashfree',
    payment_session_id, order_id, environment}}`.
  - `verifyWebhook` checks `x-webhook-signature` = base64(HMAC-SHA256(`x-webhook-timestamp` + raw body,
    secret key)). It rejects stale timestamps (more than 5 minutes) and uses a timing-safe compare.
  - `parseWebhook` maps `PAYMENT_SUCCESS_WEBHOOK` to `{orderId, paymentId, amount}`. Other events are ignored.
  - `fetchOrder(orderId)` calls `GET /orders/{id}` for the status check.
- **One order table for all three kinds**: `wallet.gateway_orders`:
  - Columns: `id`, `kind topup|order|ticket`, `ref_id`, `user_id`, `amount`, `gateway`, `gateway_order_id
    unique`, `status created|paid|failed|expired`, `paid_payment_id unique`, `created_at`, `paid_at`.
  - Top-ups keep using `wallet.topups` and link to it.
- **Edge routes** (`wallet` function, signed-in user):
  - `POST /wallet/topups {amount}` returns Cashfree checkout data, unchanged in shape.
  - `POST /checkout/orders/{order_id}/pay` and `POST /checkout/tickets/{ticket_id}/pay`:
    - The row must be the caller's and `pending`.
    - The amount is recomputed from `wallet.catalog_prices` (`PRICE_MISMATCH` otherwise).
    - These create the Cashfree order and return the checkout data.
    - The customer phone is required: the app asks for it if the profile has none.
  - `POST /checkout/{gateway_order_id}/confirm` is called by the app after the SDK returns. It does a
    server-side `fetchOrder` and, if paid, runs the same idempotent credit as the webhook, then returns the
    final status. This covers a delayed webhook.
- **`gateway-webhook`**:
  - Verifies the signature, looks up `gateway_orders` and checks the amount equals ours.
  - Then, in one transaction and idempotently on `paid_payment_id`:
    - for a top-up, the existing `credit_topup` (lot, ledger);
    - for an order or ticket, it marks it paid with `payment_method` = `upi | card | netbanking` from
      Cashfree's payment group, sets the ticket `Confirmed` and posts revenue (the ledger's
      `gateway_clearing` → `store_revenue` / `ticket_revenue`).
  - It returns 200 for duplicates.
- Every top-up is capped by the existing `max_topup` config. The dummy mode keeps working for tests.

### App
- **Dependency**: Cashfree Android PG SDK (`com.cashfree.pg:api`, latest stable checked at build time).
- **Payment helper**: `CashfreeCheckout.pay(activity, checkout): PaymentOutcome`, built on `CFDropCheckoutPayment`
  (or the SDK's current recommended checkout) with `CFSession(payment_session_id, order_id, environment)`. The
  callbacks map to `Verifying | Failed(message) | Cancelled`. The app then calls `/confirm` and shows the
  server's answer. It never trusts the SDK callback alone.
- **Where it's used**:
  - **Load Rave Tokens**: replaces the dummy completion.
  - **Merch and pass checkout**: the UPI and card choices call the new pay route instead of "test mode". The
    Rave Tokens option is unchanged.
- **Copy**: remove the "Test mode: payments are simulated" line when not in dummy mode. The server tells the app
  the mode, through `flags_for`.
- **Pending recovery**: an order left `created` after an app kill is re-confirmed the next time the wallet,
  Vault or orders screen opens.

### Go-live steps (owner)
1. Set the sandbox keys in Supabase secrets with `GATEWAY_MODE=cashfree_sandbox`. Add the webhook URL in the
   Cashfree dashboard. Test with Cashfree's sandbox UPI and card values.
2. Get production approval from Cashfree, including any review of the Rave Tokens wallet model (see the
   regulatory note).
3. Swap in the production keys and set `GATEWAY_MODE=cashfree_production`. Make one small real purchase and
   confirm it to Cashfree as they asked.

### Regulatory note (flag, not code)
Tokens spent at third-party organizers' bars may make this a semi-closed prepaid payment instrument (RBI
authorization). Passes and merch sold by RAVERS.IN are ordinary sales. Confirm with Cashfree or an advisor
before turning on production token loads; the switch is the separate config key `token_loads_enabled`, so
passes and merch can go live first.

### Tests
- **Deno unit**: the Cashfree adapter request shape, signature verification (valid, tampered, stale), webhook
  parsing, and the routes' ownership and amount checks with a mocked `fetch`.
- **SQL**: idempotent credit per payment id, an amount mismatch is refused, the order/ticket paid transitions,
  ledger balance.
- **Integration**: against the Cashfree sandbox, run only when sandbox keys are present in the environment.
- **App unit**: checkout-data parsing, outcome mapping, pending recovery.
- **Emulator**: a sandbox UPI payment for a token load, a pass and SIN-1, each confirmed by the server.

## Left to the builder
The exact SDK class names and current API version (checked against Cashfree's docs at build time), the
payment-group to `payment_method` mapping, retry and back-off details, and copy.

## Builder's calls (after review, 21 Nov)
- **Payment methods:** a migration widens `orders_payment_method_check` to add `netbanking` and `wallet`
  (Cashfree payment groups map 1:1). Tickets get a nullable `payment_method` column with the same check.
- **Direct-pay revenue** is new ledger SQL: `gateway_clearing` → `store_revenue` / `ticket_revenue`, never
  through a purse.
- **Token loads switch:** new `app_config` key `token_loads_enabled` defaults to **true**. In
  `cashfree_production` it must be set explicitly; the owner keeps it off until the RBI question is cleared.
  Dummy and sandbox ignore it.
- **Top-up request:** `{amount}` only; `eid` is dropped from the request (the column stays nullable).
- **Abandoned orders:** Cashfree orders are created with a 30-minute `order_expiry_time`; a pg_cron job
  marks `created` orders older than 35 minutes `expired`, after one last status check by the app's
  pending recovery. Pending tickets and orders stay pending, so they can be paid again.
- **Phone:** if the profile has no phone, checkout asks once. It is normalized to 10 digits (an optional
  +91 or 0 prefix is stripped) and saved to the profile.
- **Retry:** a ticket or order with an open, unexpired Cashfree order reuses it. A failed or expired one gets a
  new Cashfree order. `gateway_orders` allows at most one `created` row per (kind, ref_id) through a partial
  unique index.
- **Gateway contract changes:** the `GatewayAdapter` changes (`createOrder(ref, amount, customer)`, a provider
  signature header, Cashfree event names) are part of this work; the dummy adapter is updated to match.
