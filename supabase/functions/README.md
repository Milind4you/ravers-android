# Wallet Edge Functions

Three Supabase Edge Functions (Deno 2) implement `docs/wallet/CONTRACT.md` section 3 (and section 5 amendments):

| function | auth | routes |
|---|---|---|
| `wallet` | user JWT + wallet flag | `POST /wallet/keys`, `GET /wallet`, `GET /wallet/events`, `POST /wallet/topups`, `POST /wallet/topups/{id}/complete` |
| `till` | user JWT + wallet flag + till signature (not on register) | `POST /tills/register`, `GET /tills/sync`, `POST /payments/redeem`, `GET /tills/payments?limit=`, `POST /payments/{id}/refund`, `POST /wallets/{id}/freeze`, `POST /wallets/{id}/unfreeze`, `GET /events/{eid}/settlement`, `POST /events/{eid}/close` |
| `gateway-webhook` | HMAC (`x-gateway-signature`), **no JWT** | `POST /` |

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
- **`POST /payments/redeem`** answers 200 `{ok:true,status:'APPROVED'|'DECLINED',...,message}` for every business outcome, including BAD_QR. Non-200 means auth failed or the request was malformed: missing `qr`, a bad `order_total` or a bad `order_id`.
  - **Pipeline:**
    1. `decodeQr` (BAD_QR);
    2. `key_for_verify(kid)`: missing key, key not active, wallet not active, or `wallet_id` ≠ the QR's wid → WALLET_FROZEN;
    3. `verifyQrSignature` (BAD_SIGNATURE);
    4. `now − ts > QR_MAX_AGE_S` or `ts − now > QR_MAX_FUTURE_S` → EXPIRED;
    5. `amt ≠ order_total` → AMOUNT_MISMATCH;
    6. `order_id` must match `^[A-Za-z0-9_-]{1,64}$` (400);
    7. `wallet_svc_redeem`.
  - Logs carry only till_id / kid / ctr / payment_id / code. **Never the QR string.**
- **Till signature:** `x-till-sig` = base64 raw r‖s over `` `${METHOD}\n${path}\n${x-till-ts}\n${hex(sha256(body))}` ``.
  - `path` is the route path without `/functions/v1/till` and **without the query string**.
  - `x-till-ts` is unix seconds, used exactly as sent, and must be within ±300 s.
- **Proof of possession:**
  - `POST /wallet/keys`: `RVRKEY1|<user_id>|<ts>`.
  - `POST /tills/register`: `RVRTILL1|<user_id>|<device_id>|<ts>`.
  - user_id is the lowercase UUID. ts must be within ±300 s; failures are 400.
  - `device_id` must match `^[A-Za-z0-9._:-]{1,128}$`.
  - Public keys must pass `isValidP256PublicKey`.
- **Top-ups:**
  - `POST /wallet/topups` makes a fresh UUID reference, calls `gateway.createOrder(ref, amount)` (order id `dummy_order_<ref>`), then `create_topup`.
  - `complete` (dummy only) credits with `dummy_pay_<topup_id>`. Someone else's top-up reads as 404.
- **Webhook:**
  - The HMAC is checked over the raw bytes before parsing; a mismatch is 401.
  - Events other than `payment.captured` get 200 `{status:'ignored'}`.
  - Crediting is idempotent in SQL.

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
  - ledger invariants.
