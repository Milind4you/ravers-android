# Wallet + offline QR payments — implementation plan

Status: **draft, awaiting approval.** No code has been written.
Supersedes the earlier `docs/wallet/WALLET_PROPOSAL.md` (offline pocket and P2P design). That design moved tokens between phones. This spec has attendee phones offline but tills online, so most of it no longer applies.

---

## 0. Payment model (decided 5 Nov 2026)

> Users buy tokens with real money while online. At the event the **payer's phone is offline**, but the **receiver (the organizer's device) is always online**. The server knows exactly how many tokens each user has bought, so a user can never pay more than they paid for. After the event, RAVERS.IN totals each organizer's tokens and pays them out.

How a payment works:
1. **Top-up (payer online):** real money → RAVERS.IN, and the wallet is credited. Ledger: `gateway_clearing −N / wallet +N`.
2. **Pay (payer offline):** the app signs a QR with its hardware key. No network is needed on the payer's side.
3. **Collect (receiver online):** the organizer's device scans the QR and the server checks it live:
   - the signature;
   - that the QR is no more than 3 minutes old;
   - that the amount equals the order total;
   - that the code hasn't been used;
   - then debits the wallet **only if the balance covers it**.

   The receiver sees ✓ and the payer's new balance. Ledger: `wallet −450 / organizer_payable(org, eid) +450`.
4. **After the event:** RAVERS.IN produces a statement per organizer from the ledger and pays out. Ledger: `organizer_payable −N / payout_clearing +N`, with the platform fee split out here if one applies.

Money moves only at top-up and at payout. A transfer moves tokens, recorded on the server the moment the receiver scans.

### 0a. Event balances and forfeiture (decided 5 Nov 2026)

Because unused tokens are **forfeited when each event ends**, tokens are bought **for a specific event**:
- **Event balances:** each user has one wallet (`wid`, used for freeze and keys) holding one **event balance** per event: `wallet.purses(wallet_id, eid, balance CHECK >= 0, status open|closed)`.
- **Top-up:** the user picks an upcoming curated event, and the event's balance is credited.
- **Spending:** a payment QR for event `eid` can only spend that event's balance. `eid` is already in the QR.
- **Event close:** `ends_at` + a grace window (default 2 h, in `app_config`). A job closes every open balance for the event, posting `purse −r / forfeited_revenue +r`. No money moves; RAVERS.IN already holds it.
- **Disclosure:** the top-up screen states it before the user pays: **"Tokens can only be used at <EVENT>. Unused tokens expire when the event ends and are not refundable."** The user must tick to agree.
- **History:** the wallet shows past events with "₹N expired".
- **Note:** forfeiting prepaid balances is the part most likely to draw consumer complaints or regulatory questions. You've said you'll handle legal; the clear upfront notice is the minimum I'll build in.

The ledger now has accounts `purse`, `organizer_payable`, `gateway_clearing`, `forfeited_revenue`, `platform_fee` and `payout_clearing`.

**Double-spending is impossible.** Every payment is checked against the server balance by an online receiver, with row locks and `UNIQUE(kid, ctr)`. So the wallet balance can be enforced with `CHECK (balance >= 0)` in the database. That removes, compared with the previous draft:
- per-event token locks;
- offline caps;
- the RAVERS.IN guarantee/loss account and negative balances;
- offline receiver mode: encrypted local log, batch upload, `offline-batch` endpoint (the spec's Phase 2);
- key attestation and Play Integrity. A modified or rooted phone still can't overspend, so `offline_ok` and the attestation dependencies aren't needed in v1.

**If the receiver loses internet:** it can't accept a payment. It shows "No connection, payment not taken", and nothing is debited. When the connection returns, the attendee shows a fresh QR, or the same one if it's under 3 minutes old.

**Remaining risk (small):** someone who photographs a QR could try to use it at another receiver with the same order total within 3 minutes. The first scan wins and the other gets `CODE_USED`. *My call: accept this for v1. A later QR v2 could bind the payment to the receiver, with the payer scanning the till's QR first, which works offline.*

**Regulatory note (unchanged):** the payer pays RAVERS.IN, spends tokens with a different business (the organizer), and RAVERS.IN pays that business afterwards. RBI treats that as a **semi-closed prepaid payment instrument**. Before real money you need one of:
- a licensed PPI partner;
- RBI authorisation;
- RAVERS.IN as the seller, with organizers invoicing RAVERS.IN.

Until then the build stays in sandbox.

---

## 1. What exists today

| Area | Finding |
|---|---|
| **Mobile app** | Android only in this repo: Kotlin 2.1, Jetpack Compose (BOM 2024.12), minSdk 26, targetSdk 35. The iOS app (SwiftUI) lives in a separate repo, `Gourav-kumar12/Ravers-Ios`, which is **not checked out here**. |
| **Backend** | Supabase only (project `kxbvrkociwrhfiifkvru`). There's no custom API server. The app uses PostgREST tables, RLS, and SECURITY DEFINER RPCs (`place_product_order`, `join_event_chat`, `delete_my_account` and others). **There are no Edge Functions** yet. |
| **Auth / users** | Supabase email OTP. `AuthViewModel` → `AuthService`, and `SupabaseProvider.isVerifiedEmailUser` gates every write. `auth.users` → `public.profiles` (1:1, created by trigger) + `profile_preferences` + `profile_photos`. There are **no roles**: nothing marks anyone as staff, organizer or admin. |
| **Events** | **There's no events table.** Events are hardcoded in the app (`features/party/PartyStore.kt`, `curatedEvents()`), and iOS hardcodes the same list. IDs are **text**, for example `evt-void-frequency`. A user's "hosted rave" is a set of `profiles.hosted_rave_*` columns, shown in-app with the id `hosted-rave-<uuid>`. |
| **Tickets / orders** | `public.tickets` stores `event_id` (text), with jsonb snapshots of the event and tier. `public.orders` stores a jsonb items list. Both carry `payment_status` pending/paid/failed/refunded. Only a trusted backend may set `paid`, and none exists yet. |
| **Organizers / vendors** | **No model exists.** The only "organizer" concept is the hosted-rave fields on a profile. There are no vendors, menus or staff. |
| **Payment gateway** | **None.** Checkout runs a simulated test payment (`PaymentMode.TEST`, `TestPaymentGateway` in `features/checkout/CheckoutShared.kt`). The `payment_methods` table and its RPCs were never applied to the live database. |
| **DB / migrations** | Postgres 17 on Supabase. Migrations are plain SQL files: one in `supabase/migrations/`, and the older ones were pasted into the SQL editor (`apply_social_migrations.sql`). **The live project has no migration history** (`supabase_migrations` is empty). There's no Supabase CLI or `config.toml`. Migrations are **not reversible** today: none has a down script. |
| **Extensions** | `pgcrypto`, `uuid-ossp`, `pg_stat_statements` and `supabase_vault` are installed. `pg_cron`, `pg_net` and `pgtap` are available but not installed. |
| **Tests** | JUnit 4 JVM unit tests only, in `app/src/test`: 9 tests (date serializer, rupee formatting, navigator, motion). There are no instrumented tests, no backend tests and no CI. |
| **Local tooling** | `deno`, `node` and `psql` (Postgres.app) are installed; the `supabase` CLI isn't. |
| **QR** | ZXing `core` 3.5.3 already renders pass QRs (`core/components/Ticket.kt`). There's no camera or scanning yet. |

---

## 2. Conflicts between the spec and the codebase

| # | Spec says | Reality | Proposed resolution |
|---|---|---|---|
| C1 | `eid` is a uint event ID | Event IDs are text, and **there's no events table** | Add a new `wallet.events` table: `eid int identity` + `event_ref text unique`, where `event_ref` is `evt-void-frequency` or `hosted-rave-<uuid>`. The QR carries the int; nothing existing changes. |
| C2 | "Reuse the existing organizer model" | None exists | Add new `wallet.staff` (user_id, eid, vendor_id, role `staff`/`supervisor`/`organizer`) and `wallet.vendors`. These reuse `auth.users` and `profiles` for identity, so there's no new login and staff sign in with the same email OTP. |
| C3 | REST paths `/v1/...` | There's no API server; everything is Supabase | Build **3 Edge Functions** with internal routing, which keeps cold starts low (they matter for the 5 s offline switch). See §4. |
| C4 | Verify ECDSA P-256 inside the redeem transaction | Postgres (`pgcrypto`) can't verify ECDSA | The Edge Function verifies the signature, freshness and amount (rules 1–5), then calls **one** SQL function, `wallet_private.redeem(...)`. That function runs rule 6 and the idempotency checks in a single DB transaction, and it re-checks till, event, key and freeze status under row locks. |
| C5 | "Migrations must be reversible" | No down scripts and no migration history | Each migration ships as `NNN_name.sql` + `NNN_name.down.sql`. It's applied through Supabase `apply_migration` so history starts being tracked. Every wallet object lives in new `wallet` / `wallet_private` schemas, so the down script is a clean `drop schema … cascade`. **No existing table is altered.** |
| C6 | Every signature requires biometric **or device PIN** | minSdk is 26. Per-use auth that accepts the device credential needs API 30+ | API 30+: per-use auth with `BIOMETRIC_STRONG | DEVICE_CREDENTIAL`. API 26–29: per-use biometric via a `CryptoObject`. If the device has no biometrics, it uses a 10 s device-PIN window. *(My call: this is mark-able as `offline_ok` either way, since auth only gates who can sign.)* |
| C7 | "Track elapsed time with the monotonic clock" | `SystemClock.elapsedRealtime()` resets on reboot | Store `(serverTime, elapsedRealtime, BOOT_COUNT)`. After a reboot the offset is invalid, so the app shows "Connect once to get ready" instead of signing codes with a wrong `ts`. |
| C8 | `UPDATE … WHERE balance >= amt`; offline uploads may go negative | Receivers are always online (§0) | **Enforce `CHECK (balance >= 0)`** on `wallets`. There are no offline uploads and no negative balances. |
| C9 | Offline caps (₹500 per payment / ₹2,000 per wallet per till) | Not needed: every payment is checked live against the server balance | **Dropped.** A sanity limit per payment stays configurable in `app_config` (default ₹5,000). |
| C10 | Key attestation + Play Integrity decide `offline_ok` | Play Integrity fails on sideloaded APKs, and with an online receiver it no longer protects money | **Deferred.** Keys are still non-exportable and biometric-gated in Keystore/StrongBox. `platform` and an optional attestation blob are stored, but nothing depends on them in v1. |
| C11 | Spec covers iOS (Secure Enclave, App Attest, iPhone acceptance tests) | The iOS repo isn't here | Build Android only now, and freeze a cross-platform **test-vector file** (`docs/wallet/qr-vectors.json`) that the Swift port must pass later. See Q4. |
| C12 | Unused balance refunded to the original payment method "after the event" | Wallets are per user, not per event, and attendees may hold tickets to several events | Refund trigger is Q7. Refunds split LIFO across that wallet's top-ups through the gateway refund API (sandbox). |
| C13 | Tokens usable "at bars, food stalls and gigs" | The earlier proposal limited tokens to RAVERS.IN's own sales | Bars and food stalls are **third-party merchants**. Under RBI's PPI rules that's a semi-closed wallet, which needs RBI authorisation or a licensed partner. That's fine in sandbox, but it's a **hard blocker for real money**. See Q5. |
| C14 | `tills/sync` returns "menu" | No menu model | Add a new `wallet.menu_items` table (vendor_id, name, price int, sort). |
| C15 | Refund needs a "supervisor PIN" | No PIN concept | Store `wallet.staff.pin_hash` (bcrypt via `pgcrypto.crypt`) for supervisors. 5 wrong tries lock it for 15 minutes. |

Existing behaviour stays untouched: checkout, test payments, tickets, orders and the Vault work exactly as now. With `wallet_enabled` off, no new UI shows and no new code paths run.

---

## 3. Data model (new `wallet` schema; nothing existing changes)

All amounts are `bigint` tokens (1 token = ₹1). There are no floats anywhere, in SQL, Kotlin (`Long`) or TypeScript (`number` checked with `Number.isSafeInteger`, or `bigint` for CBOR).

```
wallet.app_config      (key text pk, value jsonb)   -- wallet_enabled=false, offline_till_enabled=false, limits
wallet.events          (eid int identity pk, event_ref text unique, name, starts_at, ends_at, status)
wallet.vendors         (id uuid pk, eid fk, name, status)
wallet.menu_items      (id uuid pk, vendor_id fk, name, price bigint check >0, sort, active)
wallet.staff           (user_id fk auth.users, eid fk, vendor_id fk null, role, pin_hash null, pk(user_id,eid))
wallet.tills           (id uuid pk, device_id text unique, public_key bytea, eid fk, vendor_id fk, status, registered_by)
wallet.wallets         (id uuid pk, user_id uuid unique fk auth.users, status active|frozen)
wallet.purses          (wallet_id fk, eid fk, balance bigint CHECK (balance >= 0), status open|closed, pk(wallet_id, eid))   -- §0a
wallet.device_keys     (kid bigint identity pk, wallet_id fk, public_key bytea /*65-byte uncompressed*/,
                        platform, attested bool, offline_ok bool, status active|revoked, attestation jsonb, created_at)
wallet.topups          (id uuid pk, wallet_id fk, amount bigint, gateway_order_id unique,
                        gateway_payment_id text unique, status created|credited|failed|refunded, created_at)
wallet.payments        (id uuid pk, kid fk, ctr bigint, wallet_id fk, event_id(eid) fk, vendor_id fk, till_id fk,
                        order_id text, amount bigint, mode online|offline, signed_ts, accepted_at, created_at,
                        status posted|refunded, UNIQUE(kid, ctr))
wallet.refunds         (id uuid pk, payment_id fk unique, supervisor_id, reason, created_at)
wallet.ledger_txns     (id uuid pk, kind topup|payment|reversal|forfeit|payout|adjustment, ref_id, created_at)
wallet.ledger_entries  (id bigserial pk, txn_id fk, account_type purse|organizer_payable|gateway_clearing|forfeited_revenue|platform_fee|payout_clearing,
                        account_id uuid, amount bigint /* signed; debit<0 */, created_at)   -- append-only
wallet.alerts          (id, kind, subject, detail jsonb, created_at)
wallet_private.till_rate (till_id, window_start, count)  -- redeem rate limit
```

**Invariants enforced in the DB:**
- `ledger_entries` takes no UPDATE or DELETE. A trigger raises, and grants are revoked.
- A deferred constraint trigger makes every txn's entries **sum to 0**, so every change is a double-entry pair.
- `wallets.balance` changes only inside `wallet_private` functions. The view `wallet_private.balance_drift` lists any wallet whose balance ≠ Σ wallet entries, and tests assert it's empty.
- RLS: an attendee reads only their own wallet, keys, topups and payments. Tills and staff go through Edge Functions using the service role. Nothing in `wallet` is writable by `anon` or `authenticated` directly.

---

## 4. Endpoints (Supabase Edge Functions, Deno + TypeScript)

Base: `https://<project>.supabase.co/functions/v1/`

| Function | Route | Caller | Spec equivalent |
|---|---|---|---|
| `wallet` | `POST /wallet/keys` | app | register device key + attestation → `{kid, server_time, offline_ok}` |
| | `POST /wallet/topups` | app | create a gateway order (sandbox) → checkout URL / order id |
| | `GET /wallet` | app | balance, last 50 payments/topups, `server_time`, ready-for-offline flag |
| `till` | `POST /tills/register` | staff app | *(new, not in spec)* register the till's own Keystore key → `till_id` |
| | `GET /tills/sync` | till | event key list (kid, wid, public key, offline_ok), frozen wallets, menu, server time |
| | `POST /payments/redeem` | till | rules 1–7 |
| | `POST /payments/{id}/refund` | till + supervisor PIN | reverse to the wallet |
| | `POST /wallets/{id}/freeze` | organizer | freeze the wallet and revoke its keys |
| | `POST /payments/offline-batch` | till | **Phase 2** |
| `gateway-webhook` | `POST /` | gateway | verify the HMAC signature, credit the top-up, idempotent on `gateway_payment_id` (JWT verification off) |

**Till authentication on every call:** a staff Supabase JWT, plus an `X-Till-Sig` header. That header is an ECDSA signature by the till's Keystore key over `method|path|sha256(body)|ts`, so a stolen staff token alone can't redeem.

**Redeem SQL** (`wallet_private.redeem`), in one transaction:
1. Lock the till row and check its status and eid.
2. Look up the key, wallet and freeze status.
3. `INSERT payments … ON CONFLICT (kid, ctr) DO NOTHING RETURNING`. If nothing was inserted, load the existing row: same till + same order_id → return the original approval; otherwise `CODE_USED`.
4. Run `UPDATE wallets SET balance = balance - amt WHERE id = wid AND balance >= amt AND status = 'active'`. 0 rows → raise, which rolls back the payment insert → `INSUFFICIENT_BALANCE`.
5. Write the ledger pair (wallet −amt, vendor +amt).
6. Commit.

The till's per-minute rate limit is checked in the same function.

Logs record `payment_id`, `kid`, `ctr`, `till_id` and the decline code, never the QR string.

---

## 5. QR payload v1 (shared codec)

`"RVR1:" + Base45(CBOR([v, eid, wid(bstr16), kid, ctr, amt, ts, sig(bstr64)]))`
The signature covers `CBOR([v, eid, wid, kid, ctr, amt, ts])` (the 7-element array). The QR uses error correction level M.

- **Kotlin:** a hand-written minimal CBOR (uint, bstr, array; canonical shortest-form encoding, and decoding rejects anything non-canonical) plus Base45 (RFC 9285). No library needed.
- **Android signing** returns DER, which we convert to raw 64-byte r‖s (each value left-padded to 32 bytes).
- **Deno:** the same codec in `supabase/functions/_shared/qr.ts`. WebCrypto `ECDSA` verify takes raw r‖s natively. Low-S isn't required, but the signature *is* checked for length 64.
- **Test vectors:** `docs/wallet/qr-vectors.json` holds fixed keys and payloads with their expected strings. Kotlin and Deno tests both consume it, and Swift will later.

---

## 6. Android changes

The feature flag is `FeatureFlags.walletEnabled`: `BuildConfig.WALLET_ENABLED` (default **false**) **AND** the server `wallet.app_config.wallet_enabled` (default **false**). Both must be true. Offline till mode has its own `offline_till_enabled`.

**New files** (all under `app/src/main/java/com/ravers/app/`):

| File | Purpose |
|---|---|
| `core/config/FeatureFlags.kt` | flag loading and caching |
| `core/wallet/Cbor.kt`, `Base45.kt`, `QrPayload.kt`, `EcdsaSignature.kt` | codec, DER↔raw |
| `core/wallet/DeviceKeyManager.kt` | Keystore P-256 key (StrongBox if available, else TEE), per-use auth, attestation certificate chain export |
| `core/wallet/ServerClock.kt` | server offset + `elapsedRealtime` + boot count |
| `core/wallet/IntegrityClient.kt` | Play Integrity standard request (nonce = hash of the public key) |
| `core/net/PinnedHttp.kt` | OkHttp `CertificatePinner` for the functions host (till traffic) |
| `services/WalletService.kt`, `services/TillService.kt` | Edge Function clients |
| `features/wallet/WalletStore.kt` | balance, history, local counter, pending −₹ entries, "Ready to pay offline" state |
| `features/wallet/WalletView.kt` | balance card, Top up, Pay, history; uses the existing `Rv*` design-system components |
| `features/wallet/TopUpSheet.kt` | amount chips (₹200/500/1,000/2,000) → gateway sandbox checkout |
| `features/wallet/PayFlow.kt` | amount entry, quick buttons ₹100/200/500 → biometric → full-screen QR with a 120 s countdown and max brightness → Done |
| `features/till/TillStore.kt`, `TillView.kt` | menu grid → order total → scan → result (✓ + new balance / decline reason / "Already paid") |
| `features/till/ScannerView.kt` | CameraX preview + ZXing decode |
| `features/till/RefundSheet.kt` | recent payments → supervisor PIN → refund |
| `features/till/OrganizerView.kt` | freeze a wallet (scan any payment QR from that attendee, or look one up in the till's recent payments) |

**Existing files changed (minimal, gated by the flag):**
- **`VaultView.kt`:** adds a "Wallet" segment to `VaultTab` only when the flag is on.
- **`ProfileView.kt`:** adds a "Staff till" row only if the flag is on **and** the user has a `wallet.staff` row.
- **`AppViewModel.kt`:** the session gets a lazy `wallet` store.
- **`build.gradle.kts`, `libs.versions.toml`:** new dependencies (Q2) and `WALLET_ENABLED` / functions URL `BuildConfig` fields.
- **`AndroidManifest.xml`:** CAMERA and USE_BIOMETRIC permissions.

---

## 7. Server files

```
supabase/migrations/202611050001_wallet_core.sql      (+ .down.sql)  schemas, tables, RLS, grants, triggers
supabase/migrations/202611050002_wallet_functions.sql (+ .down.sql)  redeem, credit_topup, refund, freeze, get_wallet
supabase/migrations/202611050003_wallet_offline.sql   (+ .down.sql)  Phase 2: offline_post
supabase/seed/wallet_sandbox.sql   test event mapping, 2 vendors, menu, staff rows for your test accounts
supabase/functions/_shared/{qr.ts, auth.ts, db.ts, gateway.ts, errors.ts}
supabase/functions/wallet/index.ts
supabase/functions/till/index.ts
supabase/functions/gateway-webhook/index.ts
supabase/tests/sql/*.sql            run against local Postgres.app with stubbed auth schema
supabase/functions/**/*_test.ts     deno test
.env.example                        all secrets documented; none in code
docs/wallet-test-plan.md            manual device checklist
```

`.env.example` (names only, values in Supabase function secrets):
- `GATEWAY_KEY_ID`, `GATEWAY_KEY_SECRET`, `GATEWAY_WEBHOOK_SECRET`, `GATEWAY_MODE=sandbox`
- `PLAY_INTEGRITY_SA_JSON`, `ANDROID_PACKAGE_NAME`, `ATTEST_ALLOW_UNATTESTED_ONLINE=true`
- `WALLET_REDEEM_RATE_PER_MIN=60`

`SUPABASE_URL` and `SUPABASE_SERVICE_ROLE_KEY` are injected by Supabase. The gateway module refuses to start if `GATEWAY_MODE != sandbox`.

---

## 8. Tests

Automated, written alongside each step:

| Layer | Tests |
|---|---|
| **Kotlin JVM** | CBOR canonical encode/decode; Base45 RFC vectors; QR vectors; DER→raw (including 31/33-byte integers); sign→verify round trip with a software key; `ServerClock` (10-min skew, reboot invalidation); counter monotonicity; offline cap logic (Phase 2: ₹500 ok, ₹501 refused, ₹2,000 per-wallet stop) |
| **Deno** | payload decode and verify on vectors; tampered amount → BAD_SIGNATURE; ts +181 s → EXPIRED, +61 s future → EXPIRED; AMOUNT_MISMATCH; webhook HMAC good/bad/replay |
| **SQL (local Postgres)** | double debit at the same till+order → one debit, original approval; second till → CODE_USED; **50 parallel redeems vs ₹1,000** → balance never < 0 and exactly floor(1000/amt) succeed; commit-then-retry gets the original approval; freeze → WALLET_FROZEN at once; ledger sum = 0 and no drift after every scenario; ledger rows immutable; late offline counter (lower ctr) still posts (Phase 2) |
| **Manual** (`docs/wallet-test-plan.md`) | real Android in airplane mode paying a second phone in till mode; full-screen QR brightness; biometric prompt; clock moved ±10 min; Play internal-track build for `offline_ok`; iPhone items marked "pending iOS port" |

The full acceptance list maps 1:1 to these tests, and the test plan doc has a traceability table.

---

## 9. Phases

> **Revised for §0:**
> - **Phase 1** is the online-receiver flow below, plus organizers as payees and per-event settlement statements.
> - **Phase 2** is no longer offline receivers. It's **payouts**:
>   - organizer payout accounts;
>   - payout batches (CSV for manual bank transfer first, then the gateway payouts API);
>   - platform fee;
>   - unused-balance refunds;
>   - the alerts dashboard.
> - Anything below about offline tills, `offline-batch`, Room/SQLCipher or attestation is out of scope.

**Phase 1** (≈ 2–2.5 weeks):
1. Migrations 001–002 + seed + SQL tests, run locally.
2. Shared QR codec in Kotlin and Deno + vectors.
3. Edge Functions `wallet`, `till`, `gateway-webhook` (sandbox) + Deno tests.
4. Android: flags, device keys, clock, wallet screen, top-up, pay QR.
5. Till mode: register, menu, scan, redeem, refund, freeze.
6. Apply to the live project (flag off), deploy functions, then run an end-to-end pass on two devices.
7. **Stop for your review.**

**Phase 2** (≈ 1–1.5 weeks):
1. `offline_till_enabled` flag, till sync every 5 min, 5 s timeout fallback and banner.
2. Encrypted local log, offline checks and caps.
3. Upload with retry (WorkManager); server `offline_post`, with expiry judged at `accepted_at` and negative balance → `recovery_due` + alert.
4. Tests.

---

## 10. Decisions (answered 5 Nov 2026)

| # | Topic | Decision |
|---|---|---|
| 1 | Gateway | **Dummy for now.** You're still negotiating pricing. Top-ups go through a `GatewayAdapter` interface with one `dummy` implementation. The `gateway-webhook` function and `topups.gateway_payment_id` idempotency are built now, and a real adapter (Razorpay, Cashfree, …) slots in later. |
| 2 | Android libraries | **Approved:** `androidx.biometric` and CameraX. `androidx.browser` (Custom Tabs) is approved too, but I won't add it until a real gateway needs a checkout page. |
| 3 | Events | **Curated RAVERS.IN events only** (`evt-*`). You set up organizers, menus and staff yourself (seed SQL); no self-service. Hosted raves are excluded. |
| 4 | iOS | **Android only now.** iOS comes later, against `docs/wallet/qr-vectors.json`. |
| 5 | Real money / legal | **You handle the legal route.** The build is dummy-money only anyway until a gateway is chosen. |
| 6 | Database | **Local Postgres first, then live** in new `wallet` / `wallet_private` schemas, with the flag off and down scripts. I'll tell you before the live apply. |
| 7 | Unused tokens | **Never refunded or resold. Unused tokens are forfeited when the event ends** (see §0a). The spec's "unused balance refunded to the original payment method" is **removed**. A supervisor can still reverse a single wrong charge back to the attendee's event balance during the event. |
| 8 | Offline caps | No longer applies (receiver always online). |
| 9 | Alerts | **`wallet.alerts` table + dashboard view.** No email or Slack yet. |
| 10 | Double-spend loss | No longer applies. |
| 11 | Receiver internet | **Always online.** |
| 12 | Fee / payout | **Fee is configurable per event, default 0%.** Settlement CSV per organizer is ready **7 days after the event**. You pay by **manual bank transfer** and mark the batch paid, which posts the ledger entries. |
| 13 | Event lock | No longer applies. |

**My calls** (tell me if you disagree):
- 3 routed Edge Functions instead of 9.
- A till registration endpoint added to the spec.
- Tills sign their requests with their own Keystore key.
- Pin the Supabase certificate at the CA-intermediate level with backup pins. Pinning the leaf would break on Supabase's routine certificate rotation.
- Hand-written CBOR and Base45 (no library).
- API 26–29 biometric fallback (C6).
- After a reboot, the attendee must reconnect once before paying offline (C7).
