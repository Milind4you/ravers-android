# Wallet Edge Functions

Three Supabase Edge Functions (Deno 2) implement `docs/wallet/CONTRACT.md` section 3 (and section 5 amendments):

| function | auth | routes |
|---|---|---|
| `wallet` | user JWT + wallet flag | `POST /wallet/keys`, `GET /wallet`, `GET /wallet/events`, `POST /wallet/topups`, `POST /wallet/topups/{id}/complete`; admin only (403 `NOT_ADMIN` otherwise): `POST /wallet/admin/receive`, `GET /wallet/admin/receipts`. User JWT only (no wallet flag): `GET /wallet/config`, `POST /checkout/orders/{id}/pay`, `POST /checkout/tickets/{id}/pay`, `POST /checkout/{gateway_order_id}/confirm` |
| `till` | user JWT + wallet flag + till signature (not on register) | `POST /tills/register`, `GET /tills/sync`, `POST /payments/redeem`, `GET /tills/payments?limit=`, `POST /payments/{id}/refund`, `POST /wallets/{id}/freeze`, `POST /wallets/{id}/unfreeze`, `GET /events/{eid}/settlement`, `POST /events/{eid}/close` |
| `gateway-webhook` | Cashfree `x-webhook-signature` (secret key) or dummy HMAC (`x-gateway-signature`), **no JWT**; the Vault key `gateway_check_key` in `x-check-key` on `/check` | `POST /`, `POST /check` |

Each `index.ts` only wires `Deno.serve` to `handle(req, deps)` in `handler.ts`, where
`deps = { db: { rpc(name, args) }, auth: { userFromJwt(token) }, env, now() }` and `now()` is in milliseconds.
In production, `db.rpc(name, args)` calls `public.wallet_svc_<name>` through the service-role supabase-js client
(`npm:@supabase/supabase-js@2.45.4`). The named arguments are exactly the SQL parameter names (`_shared/db.ts`
`RPC_SIGNATURES`, checked against the migration by `db_test.ts`). bytea arguments travel as `\x<hex>` text.

## Shared modules (`_shared/`)

- `qr.ts`: the QR v1 codec. It is finished and tested, so don't change it.
- `http.ts`: deps types, JSON responses, the 8 KB body limit, routing for both `/functions/v1/<fn>/...` and `/<fn>/...`, and logging.
- `errors.ts`: the shared codes, the HTTP status for each, and the human messages (till wording from CONTRACT section 4).
- `auth.ts`: bearer JWT, the `flags_for` gate, strict base64, and proof-of-possession checks.
- `till_sig.ts`: till request signatures.
- `gateway.ts`: the `GatewayAdapter` interface, `DummyGateway`, and HMAC with constant-time compare.
- `db.ts`: RPC signatures and the production deps.
- `testing/`: test-only fakes and helpers, plus the psql driver and the integration tests. They are never imported by `index.ts`.

## Behaviour notes

- **Order of checks:**
  1. route (404) and method (405);
  2. body size (more than 8 KB → 400);
  3. JWT (401);
  4. `wallet_svc_flags_for` → 403 `WALLET_DISABLED`;
  5. till signature (401) via `till_context`;
  6. JSON body (400);
  7. the RPC.
- **Errors** are `{ok:false, code, message}`:
  - 400 BAD_REQUEST / BAD_QR / BAD_SIGNATURE;
  - 401 UNAUTHENTICATED;
  - 403 FORBIDDEN / WALLET_DISABLED / TILL_NOT_AUTHORISED;
  - 404 NOT_FOUND;
  - 405 (code BAD_REQUEST) for a wrong method;
  - 409 for other business codes;
  - 429 RATE_LIMITED;
  - 500 INTERNAL;
  - 503 (code INTERNAL) when the gateway isn't configured.

  SQL and stack text is logged server-side only.
- **`POST /wallet/admin/receive`** `{qr, amount, order_id}` (admin Receive Tokens, no party) answers 200 `{ok:true,status:'APPROVED'|'DECLINED',...,message}` like redeem: decode (BAD_QR), `key_for_verify` (WALLET_FROZEN), signature (BAD_SIGNATURE), `eid` must be 0 (WRONG_EVENT), key/wallet state (WALLET_FROZEN), QR window (EXPIRED), `amt = amount` (AMOUNT_MISMATCH), then `wallet_svc_admin_receive` (CODE_USED, ORDER_ALREADY_PAID, INSUFFICIENT_FUNDS, ...). Non-admins get 403 `NOT_ADMIN` before any QR work. Till redeems and admin receives share one (kid, ctr) space. The payer's balance is not returned.
- **`POST /payments/redeem`** answers 200 `{ok:true,status:'APPROVED'|'DECLINED',...,message}` for every business outcome, including BAD_QR. Non-200 means auth failed or the request was malformed: missing `qr`, a bad `order_total` or a bad `order_id`.
  - **Pipeline:**
    1. `decodeQr` (BAD_QR);
    2. `key_for_verify(kid)`: missing key → WALLET_FROZEN;
    3. `verifyQrSignature` (BAD_SIGNATURE);
    4. eid above 2^31−1 (cannot be an event id) → WRONG_EVENT;
    5. key not active, wallet not active or `wallet_id` ≠ the QR's wid (→ WALLET_FROZEN), or `now − ts > qr_max_age_s` / `ts − now > qr_max_future_s` (→ EXPIRED): **first** `find_replay(till, user, kid, ctr, order_id, amt)`. A committed redeem of this exact signed QR (kid, ctr **and amount**) at this till for this order returns its original approval (`replay:true`), or ALREADY_REVERSED if it was refunded. So a retry after the window or after a freeze still gets "Already paid ✓". A found payment is only replayed when `amt = order_total` (else AMOUNT_MISMATCH, as inside the window: a grown order must never read as paid); the same (kid, ctr) stored with another amount is CODE_USED;
    6. `amt ≠ order_total` → AMOUNT_MISMATCH;
    7. `order_id` must match `^[A-Za-z0-9_-]{1,64}$` (400);
    8. `wallet_svc_redeem`. SQL replays only a stored payment with the same till, order **and amount** (another amount → CODE_USED). If SQL answers WALLET_FROZEN (the wallet was frozen after step 2), the edge runs the step-5 replay lookup before declining, so that race cannot turn a committed payment's retry into "Wallet blocked".
  - **QR window:** `qr_max_age_s` / `qr_max_future_s` come from `wallet.app_config` through `key_for_verify`. `QR_MAX_AGE_S` / `QR_MAX_FUTURE_S` (env) and then 180 / 60 apply only when the DB returns no usable value. Usable means an integer 0..999999 (`MAX_QR_WINDOW_S`) in every layer: SQL `cfg_int_or_null` returns null beyond 6 digits, env values are 1–6 digits. Each fallback from a DB value logs a `qr_window_config_fallback` warning.
  - **Decline log:** declines decided at the edge (steps 1–6) are recorded with `wallet_svc_log_decline(till, code)`, so the more-than-10-a-minute `till_decline_burst` alert sees forged / expired codes too. Best effort: a failure there never changes the response. SQL-stage declines are logged by SQL.
  - `checkRpcArgs` rejects `int` arguments outside int4, so no route can turn a large number into a Postgres error / 500.
  - Logs carry only till_id / kid / ctr / payment_id / code. **Never the QR string.**
- **`POST /tills/register`:** re-registering an existing `device_id` is allowed only for the user who registered it, an admin, or an organizer of the till's current organizer; anyone else gets 403 TILL_NOT_AUTHORISED (`device_id` is not a secret).
- **Till signature:** `x-till-sig` = base64 raw r‖s over `` `${METHOD}\n${path}\n${x-till-ts}\n${hex(sha256(body))}` ``.
  - `path` is the route path without `/functions/v1/till` and **without the query string**.
  - `x-till-ts` is unix seconds, used exactly as sent, and must be within ±300 s.
- **Proof of possession:**
  - `POST /wallet/keys`: `RVRKEY1|<user_id>|<ts>`.
  - `POST /tills/register`: `RVRTILL1|<user_id>|<device_id>|<ts>`.
  - user_id is the lowercase UUID. ts must be within ±300 s; failures are 400.
  - `device_id` must match `^[A-Za-z0-9._:-]{1,128}$`.
  - Public keys must pass `isValidP256PublicKey`.
- **Payments** (Cashfree, `docs/superpowers/specs/2026-11-21-cashfree-payments-design.md`):
  - Every gateway order is opened in SQL first (`open_gateway_order`: owner, pending, catalog price, party gate), then
    created at the gateway for the server's amount. A creation failure marks the row `failed` (502). A retry while
    an order is open reuses it: `GET /orders/{id}` for a fresh `payment_session_id`, or `POST /orders` with the same
    `order_id` when Cashfree does not know it.
  - `POST /wallet/topups {amount, phone?}` → `create_topup` (min / max_topup) with `orderIdFor(ref)`, then the
    gateway order. In `cashfree_production` it needs app_config `token_loads_enabled` (else 409 `TOKEN_LOADS_OFF`).
  - `POST /checkout/{orders|tickets}/{id}/pay {phone?}` → `{gateway_order_id, gateway, amount, checkout}`. 404 for
    someone else's row, 409 `PRICE_MISMATCH` / `SOLD_OUT` / `PARTY_UNAVAILABLE`, 409 `PHONE_REQUIRED` when neither
    the body nor the profile has a phone. A given phone is normalised (+91 / 0 stripped, 10 digits) and saved.
  - `POST /checkout/{gateway_order_id}/confirm` → `{status: paid | pending | failed, outcome?, balance?, code?}` from
    Cashfree's order status; PAID with a payment id is credited through `credit_gateway_order` (a replay is paid).
  - `GET /wallet/config` → `{gateway_mode, token_loads_enabled}` (the app hides the test-mode copy outside dummy).
  - `complete` (dummy only) credits with `dummy_pay_<topup_id>` through `credit_gateway_order`. Someone else's
    top-up reads as 404.
- **Payment check (`POST /check`):** for a payment that both the phone and the webhook missed. The database job
  `wallet_check_gateway_orders` (`202612200033_payment_recheck.sql`, every 5 minutes) calls it only while an unpaid
  Cashfree order is due: on every run in the order's first hour, then 3 hours and 1 day after it was opened. It asks
  Cashfree and credits a paid order through `credit_gateway_order`. An order it could not check stays due.
- **Extra payments go back to the bank (`202612200034_bank_refunds.sql`):** when a buyer pays twice, or an order was
  cancelled before its payment arrived, `credit_gateway_order` marks that payment `needs_refund`. If our records show
  that it bought nothing, `/check` has Cashfree return all of it to the card, bank account or UPI ID it came from.
  - Each payment has one refund id (`refund` + the order id without dashes). Cashfree refuses the same id again and more
    than was paid, so asking again is safe. No answer: it is asked again every 5 minutes in the first hour after the
    payment, every hour in the first day, then every day for 6 months.
  - `wallet.gateway_orders.refund_status` is `pending`, `done` or `cancelled`. Only `done` takes the money out of the
    books (ledger kind `refund`).
  - Super admins see what needs a person in the app: Organizer, Payment alerts (`202612200035_payment_alerts.sql`). It
    lists `wallet.alerts`. Two kinds come from refunds: `gateway_refund_failed` (Cashfree said no or stopped the
    refund), and `gateway_payment_unapplied` for a payment whose `refund_status` and `refund_check_at` are both empty.
    The second one is an order or pass that was marked paid, confirmed or shipped by hand: the payment can be the real
    one, so it is never sent back by itself.
  - "Mark as sorted" never sends money. For a refund that Cashfree refused it empties `refund_check_at`, so the server
    stops asking and a buyer who was paid back another way isn't paid twice. Undo has it ask again.
  - A payment that arrives after a party sold out or was cancelled still becomes Rave Tokens.
- **Webhook:**
  - The signature is checked over the raw bytes before parsing; a mismatch (or a Cashfree timestamp more than 5
    minutes off) is 401. `GATEWAY_WEBHOOK_SECRET` is needed in dummy mode only.
  - Events other than a successful payment get 200 `{status:'ignored'}`.
  - Crediting is idempotent in SQL. Replays and final refusals (`AMOUNT_MISMATCH`, `NOT_FOUND`, ...) answer 200 so
    the gateway stops retrying; only transient failures are 500. A signed payment that is not INR, or whose
    amount is missing, not positive or not whole rupees, is never credited: it is logged (ids only), alerted as
    `gateway_amount_mismatch` and refused with 200.
  - A failed create is looked up at Cashfree before the row is marked failed (a lost reply or a double tap's
    409 "already exists" resumes the live order). An order paid at Cashfree but not credited yet answers
    `{status: "pending", gateway_order_id}` (confirm it) instead of 409 `ORDER_ALREADY_PAID`.

## Deploy

```sh
supabase functions deploy wallet
supabase functions deploy till
supabase functions deploy gateway-webhook --no-verify-jwt   # or [functions.gateway-webhook] verify_jwt = false
supabase secrets set GATEWAY_MODE=dummy GATEWAY_WEBHOOK_SECRET=<random>
```

All variables are documented in `/.env.example`. `SUPABASE_URL` and `SUPABASE_SERVICE_ROLE_KEY` are injected by the runtime.

## Tests (run from `supabase/functions`)

```sh
deno task check              # type-check every function, test and helper
deno task lint
deno task test:unit          # handlers with fake deps + shared modules + qr_test.ts
deno task test:integration   # real handlers -> real SQL on LOCAL Postgres (127.0.0.1:54329)
```

The integration tests drop and recreate `wallet_edge_test` (override with `WALLET_EDGE_TEST_DB`; `wallet_test` is refused). They do the following:

- **Setup:** apply `supabase/tests/sql/bootstrap.sql`, the up migrations and `_shared/testing/seed.sql`.
- **Calls:** call the handlers in-process. `db.rpc` is `_shared/testing/psql_db.ts`: one `psql` process per call, `set role service_role`, and every value passed as a psql variable (`:'aN'`), never interpolated.
- **Crypto:** use real WebCrypto P-256 keys, real QRs and real till signatures.
- **Coverage:** the owner's online-flow acceptance list:
  - pay 450;
  - replay;
  - CODE_USED at a second till;
  - AMOUNT_MISMATCH;
  - EXPIRED;
  - 50 parallel redeems against 1000;
  - a network drop after commit;
  - a frozen wallet;
  - clock skew;
  - a tampered QR;
  - ALREADY_REVERSED;
  - dummy and webhook top-ups;
  - ledger invariants;
  - CONTRACT section 6 / review fixes: eid beyond int4 → WRONG_EVENT, QR window from `app_config`, a retry after the window or after a freeze gets the original approval, edge declines in `decline_log` + burst alert, `register_till` takeover guard, history `kid`/`ctr`.

## Live deployment (5 Nov 2026)

- **Database:** migrations applied to project `kxbvrkociwrhfiifkvru`. The history shows `wallet_core` plus `202611050002` split into three parts (`wallet_functions_1_helpers_payer`, `wallet_functions_2_till`, `wallet_functions_3_organizer_wrappers_grants`); their content is identical to the repo files apart from comments. Seeded with `supabase/seed/wallet_sandbox.sql` for milind1342003@gmail.com; milindhero1342003@gmail.com was added to `wallet_beta_users`.
- **Functions:** `wallet`, `till` (verify_jwt on) and `gateway-webhook` (verify_jwt off) were deployed as single-file bundles. Rebuild them from the repo with:
  `deno bundle --external 'npm:*' --minify -o out/<name>.js <name>/index.ts`
- **Secrets still to set:** under Dashboard → Edge Functions → Secrets, set `GATEWAY_MODE=dummy`. Without it, in-app top-ups answer 503. Set `GATEWAY_WEBHOOK_SECRET` only if you want to test the webhook.
- **Rollback:** run the two `.down.sql` files (functions first, then core) and delete the three functions.
