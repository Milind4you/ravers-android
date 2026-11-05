# Wallet Phase 1 — implementation contract

This is the single source of truth shared by every build agent. The plan is `docs/wallet-plan.md`, where §0, §0a and §10 hold the decisions. If this contract and the plan disagree, **this contract wins**. Don't change a cross-boundary name or shape without updating this file.

## Ground rules (from the owner)
- **Feature flag:** `wallet_enabled` is OFF by default. With it off, existing behaviour must not change.
- **Reuse:** use the existing `auth.users` / `profiles`. **Don't ALTER any existing table.**
- **Money:** integer tokens only (1 token = ₹1). SQL `bigint`, Kotlin `Long`, TS `number` checked with `Number.isSafeInteger`. **Never floats.** Every balance change is a balanced ledger txn (entries sum to 0).
- **Gateway:** dummy only. No real keys in code; env vars are documented in `.env.example`.
- **Migrations:** reversible, with `.down.sql` files.
- **Tests:** write them alongside the code.
- **Logs:** never log full QR strings; log payment_id / kid / ctr / till_id / code.
- **Dependencies:** approved Android additions are `androidx.biometric` and CameraX (`camera-camera2`, `camera-lifecycle`, `camera-view`). ZXing core is already present. OkHttp is already on the classpath via ktor-client-okhttp; use it directly. Deno: `npm:@supabase/supabase-js@2.45.4` (the Supabase platform client) and the Deno std library only. **Nothing else.**

## Model
- One **wallet** per user (`wid`), holding one **purse** per event (`eid`).
- Tokens are bought *for an event* and spent only at that event. They are **forfeited** when the event closes (`ends_at` + `close_grace_minutes`). They are never refunded or resold.
- The payer's phone may be offline. The receiver (till) is **always online**, and every payment is checked live against the purse, which is enforced with `CHECK (balance >= 0)`.
- Payees are **organizers**. A vendor (bar or stall) belongs to an organizer. Payments credit `organizer_payable(organizer_id)`.

## Error / decline codes (shared)
`BAD_QR`, `BAD_SIGNATURE`, `EXPIRED`, `AMOUNT_MISMATCH`, `TILL_NOT_AUTHORISED`, `WRONG_EVENT`, `WALLET_FROZEN` (also used for an unknown or revoked key, or a key that doesn't belong to the wid), `EVENT_CLOSED`, `INSUFFICIENT_BALANCE`, `CODE_USED`, `ORDER_ALREADY_PAID`, `RATE_LIMITED`, `PIN_INVALID`, `PIN_LOCKED`, `REVERSAL_NOT_ALLOWED`, `ALREADY_REVERSED`, `WALLET_DISABLED`, `UNAUTHENTICATED`, `FORBIDDEN`, `BAD_REQUEST`, `NOT_FOUND`, `TOPUP_INVALID`, `INTERNAL`.

---

## 1. QR payload v1

```
qr        = "RVR1:" + Base45(CBOR(full))           Base45 per RFC 9285; QR error correction level M
full      = [v, eid, wid, kid, ctr, amt, ts, sig]  CBOR definite-length array(8)
signed    = CBOR([v, eid, wid, kid, ctr, amt, ts]) array(7); these exact bytes are what's signed
v   uint = 1        eid uint   wid bstr(16) (UUID bytes, big-endian, RFC 4122 order)
kid uint            ctr uint   amt uint (>=1)   ts uint (unix seconds, server-corrected)
sig bstr(64) = raw r||s, ECDSA P-256 / SHA-256 over `signed`
```

**CBOR rules:**
- Major type 0 (uint), 2 (bstr) and 4 (array) only.
- **Shortest-form** length/argument encoding.
- Decoders MUST reject:
  - non-shortest forms;
  - indefinite lengths;
  - other major types;
  - trailing bytes;
  - wrong array lengths and wrong bstr lengths (wid ≠ 16, sig ≠ 64);
  - `v != 1`;
  - any uint > 2^53−1, the JS safe-integer limit (all fields fit);
  - `amt == 0`.

**Public keys:** 65-byte uncompressed SEC1 (`0x04 || X || Y`), base64 (standard, padded) in JSON.

**Test vectors:** `docs/wallet/qr-vectors.json` holds **test-only** keys:

```json
{ "valid": [ { "name", "private_key_pkcs8_b64", "public_key_b64",
               "fields": {"v":1,"eid":..,"wid":"uuid","kid":..,"ctr":..,"amt":..,"ts":..},
               "signed_hex", "sig_hex", "qr" } ],
  "invalid": [ { "name", "qr", "error": "BAD_QR" | "BAD_SIGNATURE" } ] }
```

Include valid cases for these boundaries:
- uint boundaries at 23/24, 255/256, 65535/65536 and 2^32;
- max safe int;
- a wid with leading zero bytes;
- a signature whose r or s has a leading zero byte.

Include invalid cases:
- non-canonical encoding, an indefinite-length array, trailing bytes, the wrong prefix;
- a bad Base45 character, a Base45 triple overflow;
- a 15-byte wid, a 63-byte sig;
- v = 2, amt = 0;
- a tampered amount (`BAD_SIGNATURE`).

### Kotlin API — `com.ravers.app.core.wallet` (pure JVM; unit-testable)
```kotlin
object Base45 { fun encode(bytes: ByteArray): String; fun decode(text: String): ByteArray /* throws QrFormatException */ }
sealed interface CborItem { data class UInt(val value: Long); class Bytes(val value: ByteArray); data class Array(val items: List<CborItem>) }
object Cbor { fun encode(item: CborItem): ByteArray; fun decode(bytes: ByteArray): CborItem /* strict, throws QrFormatException */ }
class QrFormatException(message: String) : Exception(message)
data class QrPayload(val eid: Long, val wid: java.util.UUID, val kid: Long, val ctr: Long, val amt: Long, val ts: Long, val v: Long = 1) {
    fun signedBytes(): ByteArray
    fun toQr(sigRaw: ByteArray): String                 // requires 64-byte sig
    companion object { fun parse(qr: String): SignedQr } // throws QrFormatException
}
class SignedQr(val payload: QrPayload, val sig: ByteArray, val signedBytes: ByteArray)
object EcdsaP256 {
    fun derToRaw(der: ByteArray): ByteArray            // 64 bytes; handles 31/32/33-byte INTEGERs
    fun rawToDer(raw: ByteArray): ByteArray
    fun publicKeyRaw(key: java.security.PublicKey): ByteArray            // 65-byte uncompressed from an EC public key
    fun publicKeyFromRaw(raw: ByteArray): java.security.PublicKey
    fun verify(publicKeyRaw: ByteArray, signed: ByteArray, sigRaw: ByteArray): Boolean   // SHA256withECDSA
}
```

### Deno API — `supabase/functions/_shared/qr.ts`
```ts
export class QrFormatError extends Error {}
export function base45Encode(b: Uint8Array): string; export function base45Decode(s: string): Uint8Array
export function cborEncode(item: CborItem): Uint8Array; export function cborDecode(b: Uint8Array): CborItem
export type CborItem = number | Uint8Array | CborItem[]
export interface QrFields { v: number; eid: number; wid: string /*lowercase uuid*/; kid: number; ctr: number; amt: number; ts: number }
export interface DecodedQr extends QrFields { sig: Uint8Array; signed: Uint8Array }
export function signedBytes(f: QrFields): Uint8Array
export function encodeQr(f: QrFields, sig: Uint8Array): string
export function decodeQr(qr: string): DecodedQr               // throws QrFormatError
export async function verifyQrSignature(publicKeyRaw: Uint8Array, signed: Uint8Array, sig: Uint8Array): Promise<boolean>  // WebCrypto ECDSA P-256 SHA-256 (raw r||s)
```

---

## 2. Database — migrations `supabase/migrations/`

| File | Contents |
|---|---|
| `202611050001_wallet_core.sql` + `.down.sql` | schemas `wallet` and `wallet_private`, tables, RLS, grants, triggers |
| `202611050002_wallet_functions.sql` + `.down.sql` | `wallet_private.*` functions, `public.wallet_svc_*` wrappers, `public.get_wallet_flags()` |
| `supabase/seed/wallet_sandbox.sql` | `\set`-parameterised by `owner_email`: maps the 3 curated events (`evt-void-frequency`, `evt-bassment-004`, `evt-bassment-005`), 1 organizer, 2 vendors with menus, and makes owner_email admin + organizer/supervisor (PIN `1234`) for all 3. It also adds the owner to `wallet_beta_users`. |

The target is Postgres 17 (Supabase); local tests run on 18. Avoid version-specific features. Use `gen_random_uuid()` and pgcrypto `extensions.crypt/gen_salt` (on Supabase pgcrypto lives in schema `extensions`; the local test bootstrap creates it there too).

### Tables (schema `wallet`)
```
app_config(key text pk, value jsonb not null)
  seed rows: wallet_enabled=false, wallet_beta_users=[] (uuid strings), min_topup=100, max_topup=10000,
             max_payment=5000, close_grace_minutes=120, redeem_rate_per_min=60, platform_fee_bps=0, qr_max_age_s=180, qr_max_future_s=60
admins(user_id uuid pk -> auth.users on delete cascade)
events(eid int generated always as identity pk, event_ref text unique not null, name text not null,
       starts_at timestamptz not null, ends_at timestamptz not null check (ends_at > starts_at),
       status text not null default 'open' check (status in ('open','closed')), platform_fee_bps int null, closed_at timestamptz)
organizers(id uuid pk default gen_random_uuid(), name text not null, payout_ref text)
vendors(id uuid pk, eid int fk events, organizer_id uuid fk organizers, name text not null, status text default 'active' check in ('active','disabled'))
menu_items(id uuid pk, vendor_id uuid fk, name text, price bigint check (price > 0), sort int default 0, active bool default true)
staff(user_id uuid fk auth.users on delete cascade, eid int fk, role text check in ('staff','supervisor','organizer'),
      organizer_id uuid fk null, vendor_id uuid fk null, pin_hash text null, primary key (user_id, eid))
tills(id uuid pk, device_id text unique not null, public_key bytea not null check (octet_length(public_key)=65),
      eid int fk, vendor_id uuid fk, status text default 'active' check in ('active','disabled'), registered_by uuid fk auth.users, created_at)
wallets(id uuid pk, user_id uuid unique not null fk auth.users on delete restrict, status text default 'active' check in ('active','frozen'),
        frozen_reason text, created_at)
purses(wallet_id uuid fk, eid int fk, balance bigint not null default 0 check (balance >= 0),
       status text default 'open' check in ('open','closed'), forfeited bigint not null default 0, primary key (wallet_id, eid))
device_keys(kid bigint generated always as identity pk, wallet_id uuid fk, public_key bytea unique check (octet_length=65),
            platform text check in ('android','ios'), attested bool default false, offline_ok bool default false,
            status text default 'active' check in ('active','revoked'), created_at)
topups(id uuid pk, wallet_id uuid fk, eid int fk, amount bigint check (amount > 0), gateway text not null,
       gateway_order_id text unique not null, gateway_payment_id text unique null,
       status text default 'created' check in ('created','credited','failed'), created_at, credited_at)
payments(id uuid pk, kid bigint fk, ctr bigint not null, wallet_id uuid fk, eid int fk, vendor_id uuid fk, organizer_id uuid fk,
         till_id uuid fk, staff_user uuid, order_id text not null, amount bigint check (amount > 0), mode text default 'online' check in ('online','offline'),
         signed_ts bigint not null, accepted_at timestamptz not null default now(), balance_after bigint not null,
         status text default 'posted' check in ('posted','reversed'), unique (kid, ctr))
  + unique index payments_till_order on (till_id, order_id)
reversals(id uuid pk, payment_id uuid unique fk, supervisor_user uuid, reason text, created_at)
ledger_txns(id uuid pk, kind text check in ('topup','payment','reversal','forfeit','payout','adjustment'), ref_id uuid, eid int, created_at)
ledger_entries(id bigint identity pk, txn_id uuid fk, account_type text check in
               ('purse','organizer_payable','gateway_clearing','forfeited_revenue','platform_fee','payout_clearing'),
               account_id text not null /* purse: '<wallet_id>:<eid>'; organizer_payable: organizer_id; others: 'ravers' */,
               amount bigint not null check (amount <> 0) /* credit to account > 0, debit < 0 */, created_at)
alerts(id bigint identity pk, kind text, subject text, detail jsonb, created_at)
```

`wallet_private` also holds `till_rate(till_id, window_start, count)`, `pin_attempts(till_id pk, failures int, locked_until)` and `decline_log(till_id, code, at)`.

**Invariants:**
- **Append-only ledger:** a trigger raises on UPDATE or DELETE of `ledger_entries` / `ledger_txns`.
- **Balanced txns:** a DEFERRABLE INITIALLY DEFERRED constraint trigger on `ledger_entries` checks that each txn's entries sum to 0.
- **No drift:** the view `wallet_private.balance_drift` returns purses where `balance ≠ sum(entries for 'purse', '<wid>:<eid>')`. It must stay empty.
- **Positive amounts:** every payment, top-up and forfeit amount is > 0.

**Grants and RLS:**
- RLS is on for every `wallet.*` table.
- `authenticated` gets SELECT through policies on its own `wallets`, `purses`, `device_keys`, `topups` and `payments` (`user_id = auth.uid()` via the wallet).
- No INSERT/UPDATE/DELETE grants for `anon` or `authenticated` on any `wallet.*` table.
- `wallet_private` gets no grants at all except to `service_role`.

### Functions
- Implementation lives in `wallet_private.*`: SECURITY DEFINER, `set search_path = ''`, fully qualified names.
- `public.wallet_svc_<name>(...)` wrappers are thin, SECURITY DEFINER and have the same signature. `revoke execute … from public, anon, authenticated; grant execute … to service_role`.
- All return `jsonb`.
- Business declines **return** `{"ok":false,"code":...}` and roll back their own work (raise inside and catch in an outer block, or validate before writing). Unexpected errors raise.

| function | args | returns (ok shape) |
|---|---|---|
| `register_key` | p_user uuid, p_public_key bytea, p_platform text | `{ok, kid, wallet_id}`. Creates the wallet if missing. The same public key for the same user is idempotent (returns its kid); a key owned by another user → FORBIDDEN; a frozen wallet → WALLET_FROZEN; more than 5 active keys → revoke the oldest |
| `get_wallet` | p_user uuid | `{ok, wallet_id|null, status, purses:[{eid,event_ref,name,ends_at,balance,status,forfeited}], history:[{type:'topup'|'payment'|'reversal'|'forfeit', id, eid, amount, at, vendor_name?}] (latest 50), server_time_ms}` |
| `open_events` | — | `{ok, events:[{eid,event_ref,name,starts_at,ends_at}]}`: status open and now < ends_at |
| `create_topup` | p_user uuid, p_eid int, p_amount bigint, p_gateway text, p_gateway_order_id text | `{ok, topup_id}`. Checks: amount within min/max_topup, event open and not ended, wallet not frozen (creates the wallet if missing) |
| `credit_topup` | p_gateway_order_id text, p_gateway_payment_id text, p_amount bigint | `{ok, topup_id, status:'credited'|'already_credited', balance}`. Idempotent on gateway_payment_id and on an already-credited topup; amount ≠ topup amount → TOPUP_INVALID; event closed → credit still posts (money received; it will be forfeited at close) |
| `topup_owner` | p_topup uuid | `{ok, user_id, gateway_order_id, amount, status}` |
| `register_till` | p_user uuid, p_eid int, p_vendor uuid, p_device_id text, p_public_key bytea | `{ok, till_id}`. The user must be staff for eid; role `staff` must match vendor_id when the staff row has one; the vendor must belong to eid. Re-registering the same device_id updates eid/vendor/key |
| `till_context` | p_till uuid, p_user uuid | `{ok, till_id, eid, vendor_id, organizer_id, role, public_key_b64}`. Till active, user staff for till.eid; else TILL_NOT_AUTHORISED / WRONG_EVENT |
| `till_sync` | p_till uuid, p_user uuid | `{ok, till:{id,eid,vendor_id,vendor_name,organizer_id}, event:{eid,name,ends_at,status}, menu:[{id,name,price}], role, server_time_ms}` |
| `redeem` | p_till uuid, p_user uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid int, p_amount bigint, p_order_id text, p_signed_ts bigint | approved: `{ok:true, status:'APPROVED', payment_id, amount, balance, replay:bool}`; declined: `{ok:false, status:'DECLINED', code}` (see below) |
| `till_payments` | p_till uuid, p_user uuid, p_limit int | `{ok, payments:[{payment_id, order_id, amount, accepted_at, status, wallet_id?}]}`. wallet_id only for supervisor/organizer roles |
| `reverse_payment` | p_till uuid, p_user uuid, p_payment uuid, p_pin text, p_reason text | `{ok, payment_id, status:'reversed', balance}`. PIN checked against the `pin_hash` of supervisors/organizers of the till's eid; 5 failures per till → PIN_LOCKED for 15 min; payment must be posted, same eid as the till, purse open → else REVERSAL_NOT_ALLOWED / ALREADY_REVERSED. Ledger: organizer_payable −a / purse +a. Writes an alert |
| `freeze_wallet` / `unfreeze_wallet` | p_user uuid (actor), p_wallet uuid, p_reason text | `{ok, status}`. The actor must be admin or an organizer of any event. Freeze sets status=frozen and revokes **all** keys; unfreeze sets status active (keys stay revoked). Writes an alert |
| `close_event` | p_user uuid, p_eid int | `{ok, purses_closed, forfeited_total}`. Admin, or an organizer of eid, and only when now ≥ ends_at + grace (admin may force with p_force bool default false). Each open purse with balance r>0 posts purse −r / forfeited_revenue +r, then balance=0, forfeited+=r, status closed. Event status closed. Idempotent |
| `settlement` | p_user uuid, p_eid int | `{ok, eid, fee_bps, organizers:[{organizer_id,name,gross,reversed,net_collected,fee,payable,payments}], totals:{...}, forfeited_total}`. fee = floor(net_collected × bps / 10000) |
| `key_for_verify` | p_kid bigint | `{ok, public_key_b64, wallet_id, status}` (key status), or `{ok:false, code:'WALLET_FROZEN'}` if missing |
| `flags_for` | p_user uuid | same shape as `get_wallet_flags` for that user (used by Edge Functions) |
| `public.get_wallet_flags()` | (authenticated; reads auth.uid()) | `{wallet_enabled: bool /* global OR uid in beta list */, staff:[{eid,event_ref,role,vendor_id}], is_admin}` |

**`redeem` order:** the edge layer has already checked format, signature, time window and order_total == amt. Then:
1. Rate limit: more than `redeem_rate_per_min` in the current minute for this till → RATE_LIMITED.
2. Till active, and the user is staff for the till's eid → else TILL_NOT_AUTHORISED. `p_eid` ≠ till.eid → WRONG_EVENT.
3. Event status open and now < ends_at + grace → else EVENT_CLOSED.
4. The key exists, is active and has wallet_id = p_wid, and the wallet is active → else WALLET_FROZEN.
5. amount ≤ max_payment → else AMOUNT_MISMATCH.
6. `SELECT … FROM payments WHERE kid,ctr FOR UPDATE`. If a row exists: same till_id **and** same order_id → APPROVED with replay=true and its stored `balance_after`; otherwise CODE_USED.
7. If an existing posted payment has the same (till_id, order_id) → ORDER_ALREADY_PAID.
8. `UPDATE purses SET balance = balance - amt WHERE wallet_id=wid AND eid=eid AND status='open' AND balance >= amt RETURNING balance`. No row → INSUFFICIENT_BALANCE.
9. INSERT the payment, with ON CONFLICT handling the race on (kid,ctr) or (till_id,order_id) by re-running steps 6/7.
10. Ledger txn: purse −amt / organizer_payable(vendor.organizer_id) +amt.
11. Return.

Declines insert into `decline_log`. More than 10 declines per minute per till inserts an alert (deduplicated per minute).

---

## 3. Edge Functions — `supabase/functions/`

- **Runtime:** Deno 2. Shared modules live in `_shared/`: `qr.ts`, `http.ts` (JSON responses, CORS not needed), `auth.ts`, `db.ts`, `gateway.ts`, `errors.ts`.
- **Testable core:** each function's `index.ts` only wires `Deno.serve` to a `handle(req, deps)` exported from `handler.ts`. `deps = { db: { rpc(name, args) }, auth: { userFromJwt(token) }, env, now(): number }`, so the logic is unit-testable with fakes (`handler_test.ts`).
- **Production deps:** `db.rpc` calls `supabase.rpc('wallet_svc_<name>', args)` with the service-role client. `auth.userFromJwt` uses `supabase.auth.getUser(jwt)`, which requires `email_confirmed_at` and not `is_anonymous`.
- **Env:**
  - injected: `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`;
  - `GATEWAY_MODE` (`dummy` only accepted; anything else → 503 on top-up routes), `GATEWAY_WEBHOOK_SECRET`.
- **Responses:** JSON. Success `200 {"ok":true,...}`. Errors `{"ok":false,"code","message"}` with HTTP 400 BAD_REQUEST/BAD_QR, 401 UNAUTHENTICATED, 403 FORBIDDEN/WALLET_DISABLED/TILL_NOT_AUTHORISED, 404 NOT_FOUND, 409 business conflicts, 429 RATE_LIMITED, 500 INTERNAL. **Exception: `/payments/redeem`** returns **200** for both APPROVED and DECLINED business outcomes (`{"ok":true,"status":"APPROVED",...}` / `{"ok":true,"status":"DECLINED","code":...,"message":...}`); non-200 only for auth or malformed requests.
- **Flag gating:** every route except the webhook calls `get_wallet_flags` semantics server-side. A `wallet_svc_flags_for(p_user)` wrapper returns the same shape as `get_wallet_flags` for a given user, and the route returns 403 WALLET_DISABLED when off.
- **Body limits:** bodies over 8 KB → 400.

### `wallet` (user JWT required)
| route | body → response |
|---|---|
| `POST /wallet/keys` | `{public_key, platform, ts, pop_sig}` → `{ok, kid, wallet_id, server_time_ms}`. `pop_sig` = raw r‖s b64 over UTF-8 `RVRKEY1|<user_id>|<ts>`; ts must be within ±300 s; the public key must be a valid P-256 point |
| `GET /wallet` | → get_wallet |
| `GET /wallet/events` | → open_events |
| `POST /wallet/topups` | `{eid, amount}` → `{ok, topup_id, gateway:'dummy', checkout:{type:'dummy', order_id}}`. order_id = `dummy_order_<uuid>` |
| `POST /wallet/topups/{id}/complete` | dummy only: checks the caller owns the topup, then calls credit_topup(order_id, `dummy_pay_<topup_id>`, amount) → `{ok, status, balance}` |

### `till` (user JWT + till signature, except `/tills/register`)
- **Till signature headers:** `x-till-id`, `x-till-ts` (unix s, ±300 s), `x-till-sig` = b64 raw r‖s over UTF-8 `` `${METHOD}\n${path}\n${ts}\n${hex(sha256(body bytes))}` ``. `path` is the route path, e.g. `/payments/redeem`, excluding `/functions/v1/till`.
- **Verification:** load the till's public key via `till_context`, which also authorises the staff user.

| route | body → response |
|---|---|
| `POST /tills/register` | `{eid, vendor_id, device_id, public_key, ts, pop_sig}`. pop over `RVRTILL1|<user_id>|<device_id>|<ts>` → `{ok, till_id, server_time_ms}` |
| `GET /tills/sync` | → till_sync |
| `POST /payments/redeem` | `{qr, order_total, order_id}`. order_id 1..64 chars `[A-Za-z0-9_-]`. **Steps:** decode (BAD_QR) → **look up the key by kid** via `wallet_svc_key_for_verify(p_kid)` → `{ok, public_key_b64, wallet_id, status}` (missing → WALLET_FROZEN) → verify the signature (BAD_SIGNATURE) → `now−ts > qr_max_age_s` or `ts−now > qr_max_future_s` → EXPIRED → amt ≠ order_total → AMOUNT_MISMATCH → `redeem` RPC. Log only payment_id/kid/ctr/code |
| `GET /tills/payments?limit=20` | → till_payments |
| `POST /payments/{id}/refund` | `{supervisor_pin, reason}` → reverse_payment |
| `POST /wallets/{id}/freeze` / `/unfreeze` | `{reason}` → freeze/unfreeze. (Till signature required too: the organizer acts from a registered device) |
| `GET /events/{eid}/settlement` | → settlement |
| `POST /events/{eid}/close` | `{force?}` → close_event |

### `gateway-webhook` (no JWT; `verify_jwt = false`)
`POST /` with header `x-gateway-signature: hex(HMAC-SHA256(GATEWAY_WEBHOOK_SECRET, raw body))`. Body: `{event:"payment.captured", order_id, payment_id, amount}`. Constant-time compare; a bad signature → 401. Calls credit_topup and replies `{ok, status}`.

---

## 4. Android — package `com.ravers.app`

- **Build flags:** `BuildConfig.WALLET_ENABLED` comes from `local.properties` `WALLET_ENABLED` (default `false`). `BuildConfig.FUNCTIONS_URL` = `"$SUPABASE_URL/functions/v1"`.
- **Wallet visibility** = `BuildConfig.WALLET_ENABLED && server get_wallet_flags().wallet_enabled`.
- **Pinning:** `core/net/PinnedHttp.kt` is an OkHttp client with a `CertificatePinner` for the Supabase host. It is used for **all** wallet and till calls. Pins:
  - GTS WE1 `sha256/kIdp6NNEd8wsugYyyIYFsi1ylMCED3hZbSR8ZFsa/A4=`
  - GTS Root R4 `sha256/mEflZT5enoR1FuXLgYYGqnVEoZvmf9c2bVBpiOjYQ0c=`
  - backups GTS Root R1 `sha256/hxqRlPTu1bMS/0DITB1SSu0vd4u/8l8TjPgfaAp63Gc=`, R2 `sha256/Vfd95BwDeSQo+NUYxVEEIlvkOlWY2SalKK1lPhzOx78=`, R3 `sha256/QXnt2YHvdHR3tJYmQIr0Paosp6t/nggsEGD4QJZ3Q0g=`
- **Auth headers:** `Authorization: Bearer <supabase access token>` + `apikey: <anon key>`.

| file | responsibility |
|---|---|
| `core/wallet/{Base45,Cbor,QrPayload,EcdsaP256}.kt` | §1 |
| `core/wallet/DeviceKeyManager.kt` | **Payer key:** alias `ravers_wallet_v1`, EC P-256 / SHA-256, StrongBox when `PackageManager.FEATURE_STRONGBOX_KEYSTORE`, else TEE. API 30+: `setUserAuthenticationParameters(0, BIOMETRIC_STRONG or DEVICE_CREDENTIAL)`. API 26–29: `setUserAuthenticationRequired(true)` with per-use auth via a biometric `CryptoObject`; if the device has no biometrics, `setUserAuthenticationValidityDurationSeconds(10)` and a device-credential prompt. **Till key:** alias `ravers_till_v1`, no user auth. `publicKeyRaw()`, `newSignature()`, `signRaw(sig, bytes)`, `delete()` |
| `core/wallet/ServerClock.kt` | Stores `(serverMs, elapsedRealtimeMs, bootCount)` per user. `nowSeconds(): Long?` returns null when never synced or the boot count changed. Pure logic is testable with injected clocks |
| `core/wallet/WalletLocalState.kt` | Per-user prefs: wid, kid, **counter** (increment + `commit()` synchronously BEFORE signing; never reuse), cached wallet JSON, pending local payments (−amt, pending until the next GET /wallet shows it) |
| `services/WalletService.kt` | `keys`, `wallet`, `events`, `createTopup`, `completeTopup` |
| `services/TillService.kt` | `register`, `sync`, `redeem` (5 s call timeout), `payments`, `refund`, `freeze`, `unfreeze`, `settlement`, `closeEvent`; signs each request with the till key |
| `core/config/FeatureFlags.kt` | Loads `get_wallet_flags` via the existing supabase client RPC; exposes `walletEnabled`, `staff`, `isAdmin` as Compose state |
| `features/wallet/WalletStore.kt` | wallet UI state: balances per event, history, ready-to-pay-offline status, pay flow (ctr, sign, QR) |
| `features/wallet/*View.kt` | Wallet section in Vault, top-up sheet (event picker + ₹200/500/1,000/2,000 + forfeiture notice checkbox + dummy gateway sheet reusing `TestPaymentGateway` style), pay flow (event → amount with quick buttons ₹100/200/500 → biometric → full-screen QR, 120 s countdown, max brightness, Done) |
| `features/till/TillStore.kt` + `features/till/*View.kt` | register till (pick event/vendor from `staff`), menu grid → total → scan (CameraX + ZXing) → result (✓ amount + new balance / decline message / "Already paid" for replay), recent payments → refund with supervisor PIN, organizer tools (freeze from scanned QR's wid or payment row, settlement view, close event) |
| `core/wallet/TillDevice.kt` | Persistent random device_id (UUID in prefs) |

**Entry points** (only when visible; no change otherwise):
- `VaultTab` gains `Wallet("WALLET")`, filtered out of the segment control unless the flag is on.
- Profile gets a `MenuRow("person.badge.key", "Staff till", ...)` when `staff` is non-empty → `Route.Till`.
- `Route.Till` and `Route.WalletPay` are added to `app/Routes.kt`.
- `AppSession` gets `val flags`, `val wallet` and `val till` (lazy).

**Decline messages for the till UI:**

| Code | Message |
|---|---|
| INSUFFICIENT_BALANCE | "Not enough tokens for this event" |
| CODE_USED | "This code was already used" |
| replay | "Already paid ✓" |
| EXPIRED | "Code expired — ask for a new one" |
| AMOUNT_MISMATCH | "Amount doesn't match the order" |
| WALLET_FROZEN | "Wallet blocked" |
| BAD_SIGNATURE / BAD_QR | "Not a valid RAVERS code" |
| EVENT_CLOSED | "Event closed" |
| WRONG_EVENT | "Code is for another event" |
| ORDER_ALREADY_PAID | "Order already paid" |
| RATE_LIMITED | "Too many scans, wait a moment" |
| network | "No connection — payment not taken" |

---

## 5. Amendments from the foundation build (binding; these override the sections above)

**QR / crypto**
- `qr.ts` exports `isValidP256PublicKey(raw)`. It checks len 65, prefix 0x04, x,y < p, and that the point is on the curve. `/wallet/keys` and `/tills/register` MUST reject keys that fail it (400 BAD_REQUEST). Kotlin `EcdsaP256.publicKeyFromRaw` does the same.
- **Signatures are malleable** (r, n−s). Never use the QR string, signature bytes or their hash as a dedupe, cache or idempotency key anywhere, client or server. **Always key on (kid, ctr).** `DeviceKeyManager` normalises signatures to low-S before building the QR.
- `qr-vectors.json` also has `public_key_checks`.

**DB behaviour, as built and tested (61 SQL checks)**
- **`wallets.user_id`:** nullable, `on delete set null`. Account deletion anonymises the wallet; ledger and purses stay, and the purse forfeits at close.
- **`get_wallet` with no wallet:** `{wallet_id:null, status:'active', purses:[], history:[]}`.
- **`key_for_verify`:** also returns `wallet_status`.
- **`flags_for` / `get_wallet_flags`:** no `ok` key. `staff` includes closed events.
- **`redeem` step 6:** a matching (kid,ctr) + same till + same order whose payment was **reversed** → decline `ALREADY_REVERSED` (till message "This payment was refunded"). ORDER_ALREADY_PAID applies even when the earlier payment was reversed: a reversed order needs a new order id.
- **`reverse_payment`:**
  - The payment's organizer must equal the till's organizer.
  - The approving PIN must belong to a supervisor/organizer of that organizer, or to an admin.
  - Lockout counts 5 failures **per till and per (eid, user)**.
  - The PIN is checked before payment state.
- **`register_till`:** `RATE_LIMITED` beyond 5 new devices per user, per event, per hour for role `staff` (50 for other roles).
- **`staff`:** CHECK that role `organizer` has an `organizer_id`.
- **`close_event`:**
  - before ends_at + grace without an admin force → `BAD_REQUEST`;
  - a repeat call returns cumulative totals + `already_closed:true`.
- **`credit_topup` after close:** posts and forfeits in the same txn.
- **`create_topup`:** unknown event → NOT_FOUND; closed/ended → EVENT_CLOSED; same order id + same request is idempotent.
- **New alert kinds:** `topup_payment_reused`, `till_registration_limit`, user-scoped `pin_locked`.
- **Local test suite:** `supabase/tests/sql/run.sh` (local Postgres on 127.0.0.1:54329).

## 6. Amendments from the services/android-core build (binding)
- **`get_wallet` history:** payment rows also carry `kid` and `ctr` (nullable for other row types). Clients match pending local payments by (kid, ctr) when present.
- **Till request signing:** `path` excludes the query string (`/tills/payments`, not `/tills/payments?limit=20`). Bodyless requests sign `sha256("")`.
- **Time window:** the QR window (`qr_max_age_s`, `qr_max_future_s`) comes from `wallet.app_config` and is returned by `key_for_verify`. The env defaults are only a fallback.
- **Retries after commit:** before the edge returns EXPIRED or WALLET_FROZEN for a signature-valid QR, it checks for an existing payment with the same (kid, ctr) + same till + same order. If there is one, it returns the original approval (replay). A retry after the window therefore still gets its original approval.
- **eid range:** an eid outside the int4 range → DECLINED `WRONG_EVENT`, never 500.
- **Edge decline logging:** declines at the edge (BAD_QR, BAD_SIGNATURE, EXPIRED, AMOUNT_MISMATCH, edge WALLET_FROZEN) are recorded via `wallet_svc_log_decline(p_till, p_code)` when the till is known, so the burst alert sees them.
- **`register_till` takeover guard:** an existing device_id may be re-registered only by:
  - its original `registered_by` user;
  - an organizer or admin of the till's *current* organizer.

  Otherwise → TILL_NOT_AUTHORISED.
- **`MainActivity`** becomes a `FragmentActivity`, because `BiometricPrompt` requires one.
