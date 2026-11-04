# RAVERS.IN Wallet & Tokens: architecture and regulatory proposal

Status: **proposal, not built**. Date: 4 Nov 2026. This applies to both apps, Android (Kotlin/Compose) and iOS (SwiftUI), because they share one Supabase backend.

> This is engineering analysis, not legal advice. The regulatory section says where a qualified Indian fintech lawyer has to sign off before real money moves.

---

## 1. Recommendation in one page

1. **Tokens are closed-loop store credit.** They can buy only what RAVERS.IN itself sells: merch, and tickets where RAVERS.IN is the merchant of record. They can't be cashed out, sent to a bank, or used at third parties, and they never go on a blockchain.
2. **The ledger is server-authoritative, in Postgres (Supabase).**
   - Accounting is double-entry.
   - The ledger is append-only and hash-chained.
   - Every write goes through a `SECURITY DEFINER` function that takes a row lock on the balance and enforces `CHECK (balance >= 0)`.
   - Every request carries an idempotency key.
   - This makes online double-spending impossible by construction: two concurrent spends of the same tokens serialize, and the second one fails.
3. **Top-ups go through an RBI-authorised payment aggregator** (Razorpay or Cashfree). The ledger is credited only by a server-side webhook after its signature is verified, never by the app.
4. **P2P transfers work online only**, with per-transfer, daily and monthly caps. They switch on only after a legal opinion (§4.3).
5. **Fully secure offline transfers are not feasible** on ordinary phones (§3.2). Instead:
   - Users pre-authorise a small **offline pocket**, at most ₹1,000-equivalent and event-scoped. The tokens are moved into server escrow before going offline.
   - Each offline payment is a signed note, made with a hardware-backed key (Android Keystore, StrongBox on Pixel).
   - Notes travel by QR, or by Nearby Connections on Android.
   - Notes settle when either side comes back online. Losses are capped by the pocket and every note is attributable to a known user, so fraud is bounded and detectable.
6. **Ship in phases:**
   - Build the ledger, spending, and test-mode tokens now. They work like today's test payments: no money moves.
   - Turn on real money only after (a) the legal opinion, (b) payment-aggregator onboarding, and (c) settling the marketplace question in §4.2.

---

## 2. What exists today (the starting point)

| Area | Current state | Impact on the wallet |
|---|---|---|
| Backend | Supabase Postgres. The app writes through RLS plus `SECURITY DEFINER` RPCs (`place_product_order`, `book_event_ticket`, `delete_my_account`). | The ledger follows the same pattern: no direct table writes, everything goes through RPCs. |
| Payments | No gateway. Orders and tickets are always stored as `payment_status = 'pending'`; Android shows a simulated test payment (`PaymentMode.TEST`). | Tokens become the first real "paid" path: spending tokens can mark an order or ticket **paid** server-side. |
| Payment preferences | The `payment_methods` table and the `*_with_payment` RPCs are **missing in production**: the migration from the iOS repo was never applied. Android currently falls back to the base RPCs. | Apply that migration first, so tokens join UPI and card as a payment kind. |
| Catalog | Events and products are curated in the app; there are no events or products tables. | Prices for token spends **must be computed server-side**, so the catalog needs `products`/`events` tables (or a price list) first. Otherwise a modified app could pay 1 token for a ₹5,000 jacket. |
| Hosted raves | Users can "host a rave" (`hostedRave(profile)`). | If users or third-party organisers receive tokens, RAVERS.IN becomes a **marketplace**. That changes the regulation (§4.2). |
| Identity | Email OTP; profile has a phone number; no KYC. | Enough for test tokens. Real money needs at least verified mobile + PAN for higher limits (§4). |
| Android architecture | Session stores in `AppSession`; services in `services/`; design system in `core/`. | Add a `WalletStore` and `WalletService` alongside them. The Vault gets a **Wallet** segment, and checkout gets **Pay with tokens**. |
| iOS | Same backend, SwiftUI. | Every feature is designed to be cross-platform. That's why offline transfer uses **QR first**: Android Nearby and iOS Multipeer can't talk to each other. |

---

## 3. Architecture

### 3.1 Server-side ledger (Supabase)

**Units.**
- Tokens are integers.
- `token_rates(effective_from, paise_per_token, bonus_bps)` holds the configurable conversion. The recommended default is 1 token = ₹1, so prices stay legible.
- Each top-up stores the rate it used.

**Tables**
- `wallet_accounts(id, owner_user_id null, kind)`. Kinds:
  - `user`: spendable balance;
  - `user_offline_escrow`: tokens moved into an offline pocket;
  - `topup_clearing`, `revenue`, `refunds`, `promo`, `fraud_loss`: system accounts.
- `wallet_balances(account_id pk, balance bigint, version)` with `CHECK (balance >= 0)` on user accounts.
- `ledger_transactions(id uuid pk, idempotency_key unique, kind, actor_user_id, ref_type, ref_id, created_at, prev_hash, hash)`. The kinds are `topup`, `spend_order`, `spend_ticket`, `p2p`, `offline_load`, `offline_settle`, `offline_unload`, `refund` and `reversal`.
- `ledger_entries(tx_id, account_id, amount)`. Entries in a transaction always sum to 0 (enforced by a deferred constraint trigger).
- `wallet_limits(tier, max_balance, max_topup_day, max_p2p_txn, max_p2p_day, max_p2p_month, offline_pocket_max)`.
- `offline_allowances` and `offline_notes` (§3.3).

**Guarantees**
- **No double-spend online.** Each money-moving RPC does the following in one Postgres transaction:
  1. `SELECT … FROM wallet_balances WHERE account_id = $payer FOR UPDATE`;
  2. checks limits;
  3. inserts the transaction and its entries;
  4. updates the balances.
  
  Concurrent requests serialise on the row lock, and the balance `CHECK` is the final backstop.
- **No duplicates.** Every request carries a client-generated `idempotency_key` with a `UNIQUE` constraint. A retry returns the original result instead of charging twice. The app already does this for orders and tickets.
- **Immutable history.**
  - `UPDATE`/`DELETE` are revoked on ledger tables and blocked by a trigger.
  - Corrections are new `reversal` transactions.
  - `hash = sha256(prev_hash || canonical(tx, entries))`, and a nightly job verifies the chain, so tampering is evident.
- **Server-side prices.** `spend_tokens_for_order(order_id)` and `spend_tokens_for_ticket(ticket_id)` price the order from server tables, then mark the existing order or ticket `payment_status = 'paid', payment_method = 'tokens'` in the same transaction.
- **No client crediting.** Only the webhook Edge Function, running as `service_role`, can call `credit_topup`.

**Edge Functions (Deno, secrets in Supabase Vault)**
- `topup_create`: creates the payment-aggregator order for an amount within the limits.
- `topup_webhook`:
  - verifies the gateway's HMAC signature;
  - is idempotent on the gateway payment id;
  - credits the user from `topup_clearing`.
- `offline_issue` and `offline_settle`: these need ECDSA, which Postgres can't verify natively.

### 3.2 Why fully secure offline transfer isn't feasible

Without connectivity, the receiver can't know whether the sender already spent the same tokens with someone else. Preventing that offline needs a tamper-proof counter the user can't reset, like a certified secure-element applet (what offline CBDC and card pilots use).

Android gives us hardware-protected **keys** (Keystore/StrongBox), but not a general-purpose, attestable **monotonic spend counter** that our app logic runs inside. A rooted or modified client can still sign two notes for the same tokens.

So the guarantee we can honestly give is **bounded and attributable**, not "impossible".

### 3.3 Offline pocket (pre-authorised offline balance)

**1. Load (online)**
- The user chooses an amount up to `offline_pocket_max` (proposed 1,000 tokens, in line with RBI's offline small-value limits of ₹1,000 per transaction and ₹5,000 in total).
- The app generates an ECDSA P-256 key in the Android Keystore: StrongBox where available (Pixel has Titan M2), non-exportable, with key attestation.
- `offline_issue`:
  - checks the attestation chain and a Play Integrity verdict;
  - moves the tokens `user → user_offline_escrow` in the ledger;
  - returns an **allowance certificate** signed by the server:

    `{allowance_id, user_id, device_pubkey, amount, scope: event_id|any, payee_scope: organiser|p2p, expires_at (≤ 48 h), seq_start = 1}`

**2. Pay (offline)**
- The payer signs a note: `{allowance_id, seq, amount, payee_id, payee_nonce, timestamp, prev_note_hash}`.
- The payee's app verifies offline:
  - the server signature on the certificate (the app ships the server's public key);
  - the payer's signature;
  - that the certificate hasn't expired and the event or payee scope matches;
  - that the running total of this allowance's notes it has seen is within the amount;
  - that `seq` is new for this allowance.
- The payee shows a receipt QR; the payer stores it.
- **Received offline tokens are "unsettled"**: they can't be re-spent offline before settlement. That stops chains of double-spent value.

**3. Settle (when either side is online)**
- `offline_settle` verifies each note and pays it from escrow to the payee, in seq order, up to the allowance amount.
- The note hash is `UNIQUE`, so replays are no-ops.
- Unused escrow returns to the user at expiry.

**4. Fraud**
- Two different notes with the same `(allowance_id, seq)`, or a total above the allowance, are cryptographic proof of fraud.
- The server then:
  - freezes the wallet and the device key;
  - pays honest payees in arrival order;
  - covers any shortfall from the `fraud_loss` system account, capped by the pocket size;
  - records a debt against the user.

  The maximum exposure per fraudster per allowance is the pocket amount.

**5. Organiser mode**
- Organisers' scanner devices on the same event can share "seen allowance/seq" lists over Nearby Connections, which catches most same-venue double spends before settlement.
- The organiser device syncs in the background (Android WorkManager) whenever it gets a connection.

**Transport**
- **QR** both ways is the baseline. It works between Android and iOS and needs no pairing.
- **Android Nearby Connections** (BLE / Wi-Fi Direct) is an Android-to-Android convenience. It requires Google Play services, which adds a dependency.

### 3.4 App changes (Android; iOS mirrors them)

- **New code**
  - `services/WalletService.kt` (RPC calls) and `features/wallet/WalletStore.kt` (session-scoped, like `VaultStore`).
  - `features/wallet/offline/` (`OfflineKeyManager`, `AllowanceStore`, `NoteCodec`, `SettlementWorker`).
- **Vault**
  - A new **Wallet** segment beside Holding, Passes and Orders.
  - It shows the balance in Space Mono, the history, and actions: **Add money**, **Send**, **Receive** (profile QR), **Offline pocket**.
- **Checkout**
  - `CheckoutPaymentChoice` gains **Tokens**, next to UPI and card, showing the live balance.
  - Paying with tokens calls `spend_tokens_for_*` and marks the order paid (no test gateway).
  - With insufficient balance it offers **Add money**.
- **Organiser scanner** (event detail, for organisers): camera QR scan. CameraX plus a barcode decoder is the second new dependency.
- **Security in the app**
  - Biometric or device-credential confirmation (`BiometricPrompt`) for sends, offline loads and pocket payments above a small amount.
  - `FLAG_SECURE` on wallet screens.
  - Wallet data is never logged.
- **Design:** everything uses the existing design system (`RvButton`, `TicketStub`-style receipts, `Price` in mono, `RvConfirmDialog` for sends). Nothing about the current look changes.

---

## 4. Indian regulatory evaluation

### 4.1 Which regime applies

- **RBI Prepaid Payment Instruments (PPI) Master Directions 2021.**
  - Closed-system PPIs are issued by an entity for its own goods and services only, and don't allow cash withdrawal. They aren't a "payment system" and need **no RBI authorisation**.
  - Semi-closed PPIs (usable at third-party merchants) need RBI authorisation: a non-bank PPI issuer needs at least ₹5 crore net worth, rising to ₹15 crore. They also need KYC, escrow and caps.
- **Draft PPI Master Direction 2026** (issued 22 Apr 2026; comments closed 22 May 2026; final version not confirmed as of this writing).
  - It keeps the closed-system exemption but **excludes marketplaces** from it.
  - It proposes a ₹25,000 monthly P2P cap on full-KYC PPIs, and dormancy and expiry rules for small PPIs.
- **Benchmark for offline limits.** RBI's small-value offline payments framework (amended 4 Dec 2024) allows ₹1,000 per transaction and ₹5,000 in total for regulated instruments such as UPI Lite. Our pocket limits stay inside these as good practice, even though a closed-system wallet isn't bound by them.

### 4.2 The marketplace question decides everything

| Who receives the tokens | Classification | What's needed |
|---|---|---|
| Only RAVERS.IN: its merch, and tickets it sells as merchant of record | Closed-system PPI | No RBI licence. Strong terms, accounting, and consumer-protection compliance. |
| Third-party organisers, or user-hosted raves, paid in tokens | Semi-closed or marketplace PPI | Needs RBI authorisation, or (more realistic) partnering with a **licensed PPI issuer** that issues the wallet while RAVERS.IN provides the UX. |

**Recommendation:** at launch, RAVERS.IN is the merchant of record for every ticket that can be bought with tokens. Organisers are paid out separately through the payment aggregator, in rupees. **Hosted raves can't accept tokens** until a licensed partner is in place.

### 4.3 P2P transfers

- Sending stored value between users is a payment-system-like function. Whether a closed-system issuer may offer it is **legally unsettled**.
- Options, safest first:
  1. **Gift a specific item**, such as a ticket or a merch voucher, instead of free-form tokens.
  2. **Small free-form transfers** under conservative caps (proposed: 2,000 tokens per transfer, 5,000/day, 10,000/month). This needs a written legal opinion first.
  3. Unrestricted P2P only through a licensed PPI partner.
- **Build P2P behind a server-side feature flag, off in production until counsel signs off.**

### 4.4 Other laws that apply

- **No cash-out, no interest, no expiry surprises.** Disclose any validity period up front. The draft MD also points towards dormancy closures with the balance returned, so plan a refund-to-source path for regulated scenarios.
- **Payment aggregator.** Collect only through an RBI-authorised PA (Razorpay, Cashfree, PayU). The PA's merchant KYC covers RAVERS.IN. Card and UPI data never touch our servers.
- **GST** (CBIC Circular 243/37/2024-GST):
  - Vouchers that aren't RBI-recognised PPIs are actionable claims. Selling the tokens isn't a supply.
  - GST applies when tokens are redeemed for goods or tickets.
  - Unredeemed breakage is outside GST unless there's a non-redemption charge.
  - Accounting: book top-ups as a liability (customer deposits) and recognise revenue on redemption.
- **Online Gaming Act 2025 and its Rules (in force 1 May 2026).** Tokens bought with money are "stakes". **Never use tokens for contests, raffles, lucky draws, betting or any game of chance or skill with prizes.** That could make RAVERS.IN an online money game, which is banned. Promo tokens given free are fine.
- **Crypto / VDA tax.** Keep tokens off-chain and non-exportable, so they aren't a "virtual digital asset" (30% tax plus 1% TDS).
- **PMLA / KYC.**
  - Verified mobile and email for everyone.
  - PAN (or a full-KYC partner) before balances or top-ups above a threshold, proposed ₹10,000 a month.
  - Velocity monitoring.
- **DPDP Act 2023.** Consent and notice for wallet data. Retain the ledger as financial records (typically 8 years) while minimising other personal data.
- **Consumer Protection (E-Commerce) Rules 2020.** Clear terms, refund and cancellation policy, a grievance officer, and no dark patterns in top-up prompts.

### 4.5 Pre-launch gates for real money

1. A written opinion from Indian fintech counsel on the closed-system classification, P2P and offline pockets.
2. Payment-aggregator onboarding, plus webhook and signature tests in the PA sandbox.
3. A decision on the merchant-of-record model (§4.2), reflected in the terms.
4. A security review of the ledger RPCs and Edge Functions, and a penetration test of the offline protocol.
5. Accounting set-up for the liability and redemption treatment.

---

## 5. Delivery plan

| Phase | Scope | Real money? | Rough size |
|---|---|---|---|
| **0 · Prerequisites** | Apply the missing payment-preference migration. Add server-side `products`/`events` price tables (or a price list) seeded from the curated catalog. | No | 2–3 days |
| **1 · Ledger + test tokens** | Ledger schema, RPCs, hash chain, limits. Wallet segment, **Add money** through the existing test gateway (mints *test* tokens), **Pay with tokens** in checkout and ticket booking (orders become **paid**). Unit and SQL tests for double-spend and idempotency. | No | ~1.5 weeks |
| **2 · P2P (flagged)** | Send / receive by handle or QR, caps, biometric confirm, history. Server flag off in production. | No | ~1 week |
| **3 · Offline pocket** | Keystore keys and attestation, `offline_issue` and `offline_settle` Edge Functions, QR note exchange, organiser scanner, settlement worker, fraud handling. Android first, then iOS parity. | No | ~2–3 weeks |
| **4 · Real money** | Razorpay/Cashfree top-ups with webhook crediting, KYC tiers, refunds, reconciliation reports. Switch `PaymentMode.TEST` off. | **Yes**, after the §4.5 gates | ~1.5 weeks + onboarding |

Phases 1–3 can be built and demoed safely now, because test tokens have no monetary value. Phase 4 stays off until the gates pass.

## 6. Decisions needed from you

1. **Merchant of record.** Should only RAVERS.IN accept tokens at launch (recommended), or must organisers and hosted raves accept them too? The second needs a licensed PPI partner.
2. **Conversion rate.** Is 1 token = ₹1 (recommended), and are there any top-up bonuses? Note that bonuses are promotions: never tie them to games or chance.
3. **P2P at launch.** Gift-only, small capped transfers after a legal opinion, or postpone?
4. **Payment aggregator.** Razorpay (most common) or Cashfree?

## Sources

- [RBI Draft Master Direction on PPIs, 22 Apr 2026 (via CA Alley)](https://www.caalley.com/exp_drafts/rbi_draft_0422.pdf)
- [Vinod Kothari: RBI's draft PPI norms (Apr 2026)](https://vinodkothari.com/2026/04/rbis-draft-ppi-norms-stricter-cash-rules-simplified-categories-no-cross-border-payments-and-more/)
- [Cyril Amarchand Mangaldas: PPI 2021 vs draft 2026 comparison](https://corporate.cyrilamarchandblogs.com/2026/06/fig-paper-no-60-comparative-analysis-comparative-analysis-master-direction-on-prepaid-payment-instrument-2021-and-draft-directions-on-prepaid-payment-instrument-2026/)
- [AZB & Partners: simplified PPI Master Direction](https://www.azbpartners.com/bank/decoding-the-key-changes-proposed-under-the-simplified-master-direction-on-prepaid-payment-instruments-issued-by-the-rbi/)
- [Business Standard: RBI enhances UPI Lite limits, updates offline framework (Dec 2024)](https://www.business-standard.com/amp/finance/news/rbi-enhances-upi-lite-wallet-limits-updates-offline-payments-framework-124120401144_1.html)
- [CBIC Circular 243/37/2024-GST on vouchers](https://gstcouncil.gov.in/sites/default/files/2025-01/circular-no-243-2024.pdf)
- [Promotion and Regulation of Online Gaming Act, 2025](https://en.wikipedia.org/wiki/Promotion_and_Regulation_of_Online_Gaming_Act,_2025)
- [Mondaq: 2025 Gaming Act and 2026 Rules](https://www.mondaq.com/india/gaming/1784444/indias-new-online-gaming-framework-analysis-of-the-2025-act-and-2026-rules)
