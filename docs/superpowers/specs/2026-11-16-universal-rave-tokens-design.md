# Universal Rave Tokens: design

## Context
Rave Tokens today are one balance **per event** (`wallet.purses`, keyed `(wallet_id, eid)`), bought for a single party, spendable only at that party's tills, and forfeited when the set ends (`close_event`). The owner wants **one wallet across the whole app**: tokens loaded once can be spent at any party's bars and stalls, on party passes, and on store merch, with each load expiring 3 months after it was loaded. Goal: people load without fear of losing leftovers the same night, and tokens become a reason to come back to RAVERS.IN parties and the store.

## Decisions (owner)
- One wallet per user, usable everywhere in the app.
- **Expiry per load:** every top-up is its own batch ("lot") that expires 3 months after it was credited; spending uses the soonest-expiring lots first.
- **Spendable on:** bars & stalls at any party (offline QR at the till), party passes, store merch.
- **Checkout:** tokens pay only when the balance covers the full price; otherwise the user pays entirely by card/UPI (no split).
- **Approach:** evolve the existing wallet (ledger, device keys, offline QR, tills, organizer settlement stay); not a second wallet.
- Payments stay sandbox / test-mode.

## Goals / non-goals / anti-goals
- Goals: one balance; per-lot 3-month expiry, FIFO by expiry; spend at any open event's till; pay passes and merch in full from tokens; ledger stays double-entry and balanced; existing balances carried over.
- Non-goals: split payments; refunds of token-paid orders/passes to card; transfers between users; cash-out; iOS port (spec only).
- Anti-goals: tokens disappearing without the user being told when; a token spend that trusts a client-supplied price; double-spends across tills or between a till and the store.

## Approaches considered
1. **Evolve the wallet with lots (chosen).** One purse per user in the ledger, `wallet.lots` holding per-load remaining + expiry; spends consume lots FIFO inside the existing locked server functions. Reuses keys, QR, tills, settlement.
2. Keep per-event purses and add a universal purse beside them: two balances, double logic, confusing UI. Rejected.
3. Make it look universal in the app only: the server cannot safely debit one event's purse at another event's till. Rejected.

## Design

### Database (new migration `2026111700xx_universal_tokens.sql` + `.down.sql`)
- **`wallet.lots`**: `id`, `wallet_id`, `topup_id` (unique, null for migrated balances), `amount`, `remaining >= 0`, `expires_at`, `status open|expired`, `created_at`. Index `(wallet_id, status, expires_at)`.
- **`wallet.lot_spends`**: `id`, `lot_id`, `kind payment|order|ticket|reversal`, `ref_id`, `amount` (+/-). Records which lots each spend drew from so a reversal restores the same lots.
- **Ledger:** the purse account becomes per wallet: `account_id = '<wallet_id>'` (new `wallet_private.universal_purse_account(wallet)`), instead of `'<wallet_id>:<eid>'`. New account types `store_revenue` (merch) and `ticket_revenue` (passes). *(Builder's call, confirmed in review: token-paid passes go to RAVERS.IN like card-paid passes do today; they do not enter organizer settlement, so a party needs no `wallet.events` row to sell passes for tokens.)* `balance_drift` view rewritten: per wallet, `sum(lots.remaining where open)` vs the ledger purse balance.
- **`app_config`:** `token_lot_days` = 90 (3 months; calendar-month arithmetic via `interval '3 months'` with the value read from config).
- **`topups.eid` becomes nullable**; new top-ups carry no event.
- **Migration of existing balances:** for every open purse with balance > 0, post an `adjustment` txn moving `'<wid>:<eid>'` → `'<wid>'` and create a lot (`topup_id` null) expiring 3 months after the migration time; mark the old purse `closed` (forfeited untouched). `purses` stays as read-only history (not dropped, so `.down.sql` can restore).

### Server functions (rewrite in a new functions migration)
- `create_topup(user, amount, …)`: no event check; `eid` param removed (keep a deprecated overload that ignores eid so v1.0 clients still load).
- `credit_topup`: gateway_clearing → `'<wid>'`, insert lot `expires_at = credited_at + 3 months`. No more "topup after close" forfeit.
- **`expire_lots(wallet uuid default null)`**: lots with `expires_at <= now()` and `remaining > 0` → post purse → `forfeited_revenue` (`kind forfeit`), `remaining = 0`, `status expired`. Called **lazily** at the start of `get_wallet`, `redeem`, `spend_tokens_*` for that wallet (so expiry is exact without a scheduler), and nightly for everyone (see Open question 1).
- **`redeem`**: event comes from the **till** (`till.eid`), still requires that event open and inside its window. Payer QR may carry `eid = 0` ("universal"); a non-zero eid must still equal the till's event (old clients). Debit: lock the wallet's open, unexpired lots `ORDER BY expires_at FOR UPDATE`, check `sum(remaining) >= amount` (else `INSUFFICIENT_FUNDS`), consume FIFO, write `lot_spends`. Ledger `'<wid>'` → `organizer_payable` (eid = till's event). Existing replay/rate-limit/freeze locks unchanged. `payments.balance_after` = new total.
- `reverse_payment`: credits back to the exact lots from `lot_spends` (even if a lot has since expired; the next `expire_lots` forfeits it). Event open/grace rule unchanged.
- **`spend_tokens_for_order(order_id)` / `spend_tokens_for_ticket(ticket_id)`** (SECURITY DEFINER, callable by the owning user): price comes **only from a server price table** (below), never from the client row; require the order/ticket to belong to `auth.uid()` and be `pending`; expire, lock lots, require full coverage, consume FIFO, post `'<wid>'` → `store_revenue` (order) or `organizer_payable` for the event (ticket), set `payment_status='paid'`, `payment_method='tokens'`, idempotent on the order/ticket id.
- **`wallet.catalog_prices`** (`kind product|pass`, `ref` (product id, or `event_ref:pass_id`), `price`): seeded from the app catalog (`HomeStore`, `PartyStore`). One price per product (all sizes the same). The spend RPC recomputes the total as Σ price × quantity from this table and refuses with `PRICE_MISMATCH` if it differs from the row's `total` (there is no shipping fee in the app today). The server table is the source of truth: an app release that changes a price needs a matching seed migration. *(Builder's call.)*
- **Existing tables (live schema, checked 16 Nov):** `orders.payment_method` has a check allowing only `upi`/`card` → the migration widens it to include `tokens` (`.down.sql` restores it). `tickets` has no `payment_method` column; token-paid passes are recorded in `lot_spends` + ledger and set `payment_status='paid'`, `status='Confirmed'`. Users only have SELECT/INSERT on both tables (insert forced to `pending`), so only the SECURITY DEFINER spend RPCs can mark them paid.
- **Pending test bookings:** a user's own `pending` ticket or order (including test-mode ones) can be paid with tokens, flipping it to `paid`; calling the spend again on a token-paid row returns success without debiting (idempotent on the row id). *(Builder's call.)*
- `close_event`: stops forfeiting (balances are no longer per event); it only closes the event for till payments. `settlement` drops `forfeited_total` per event; a separate admin total of lot expiries replaces it.
- `get_wallet`: returns `{ balance, lots: [{amount, remaining, expires_at}], next_expiry, history[] }`; history rows keep `eid`/event name for till payments and add `order`/`ticket` spends and `expired` rows. `open_events` unchanged.
- QR format stays v1 (`eid` remains a signed field); payer apps sign `eid = 0`. `docs/wallet/qr-vectors.json` gains an `eid: 0` vector; iOS spec note.

### Edge functions
- `wallet/handler.ts`: `POST /wallet/topups {amount}` (eid optional/ignored).
- `till/handler.ts`: accept `q.eid == 0`; pass the till's eid to `redeem`.
- No change to keys, sync, freeze, settlement routes beyond the forfeited field.

### App
- **Models/store** (`core/wallet/WalletModels.kt`, `WalletLocalState.kt`, `features/wallet/WalletStore.kt`): `WalletSnapshot(balance, lots, nextExpiry, history)`; readiness becomes wallet-level (`readiness()`), available = cached balance − pending − lots expired by server-anchored clock; `preparePayment(amount)` signs `eid = 0`; pending spends no longer keyed by eid; `topUp(amount)`; new `spendForOrder(id)` / `spendForTicket(id)`.
- **Vault › Tokens** (`WalletEntry.kt`): one balance card (amount, "1 Rave Token = ₹1", next expiry "500 tokens expire 14 Feb"), Pay / Load; an "Expiring" list of lots with dates; history including store and pass spends and expiries. `EventTokensCard` replaced by `TokensCard`.
- **Load** (`LoadTokensSheet`/`TopUpScreen`): no event picker; notice: "Rave Tokens can be used at any RAVERS.IN party and in the store. Each load expires 3 months after you load it and is not refundable." (tick to agree).
- **Pay at the bar** (`WalletPayEntry`): no event; `Route.WalletPay` loses `eid`; launcher shortcut `EXTRA_PAY_EID` removed.
- **LIVE pay bar** (`LivePayBar.kt`): shows when balance > 0 and an event the user holds a pass for is inside its live window.
- **Event detail / pass row / prompt** (`TokenSurfaces.kt`, `EventDetailView.kt`, `VaultView` pill): show the universal balance; "Load tokens" invites stay.
- **Checkout** (`CheckoutShared.kt` `CheckoutPaymentChoice`, `CheckoutFlowView.pay()`, `TicketCheckoutFlowView`): a "Rave Tokens" option when the wallet is visible; enabled only when balance ≥ total, else shown disabled with "You have 600 tokens; this costs 4,999". Choosing it creates the order/ticket as today, then calls the spend RPC; confirm with the device screen lock first. Needs network.
- **Copy** (`core/components/RaveTokens.kt`): replace `EXPIRY_NOTE` ("…when the set ends") with lot-based wording; intro page 3 copy updated.

### Constraints
- Everything ships behind the existing wallet flags; sandbox gateway only.
- Migrations reversible (`.down.sql`), ledger stays balanced (deferred check) and drift-free.
- Ask-before rules: changing existing tables (purses/topups/payments/close_event behaviour) is covered by this approved design; enabling **pg_cron** is approved (16 Nov).
- **Regulatory (flag for legal):** tokens spent with organisers/vendors make this a semi-closed PPI; RBI requires ≥1 year validity from last load for those. A 3-month expiry is fine for sandbox but must be cleared before real money.
- Testers on the shared v1.0 APK must update; the server keeps a compatibility overload for `create_topup(eid, …)` and accepts QR `eid` equal to the till's event, but v1.0's per-event Tokens screen will show the universal balance poorly. Ship a new APK together with the server change.

## Expiry sweep (owner, 16 Nov)
Enable the `pg_cron` extension and schedule `expire_lots()` nightly (03:00 IST), in addition to the lazy per-wallet expiry on open/spend. The migration enables the extension and creates the job; `.down.sql` unschedules it.

## Implementation order (after approval → superpowers:writing-plans)
1. DB migration + functions + down migrations; SQL tests rewritten (`supabase/tests/sql/tests/02_topup, 03_redeem, 05_reversal, 06_close_settlement, 07_ledger, 08_rls, 10_till, 11_account_delete, 12_section6`) plus new tests for lots FIFO, expiry, store/ticket spends, price table, migration of balances.
2. Edge functions + Deno tests (`wallet/handler_test.ts`, `till/handler_test.ts`, `_shared/qr_test.ts`, `db_test.ts`), QR vector `eid: 0`.
3. App models/store + unit tests (`walletcore/*`, `wallet/*`).
4. App UI: Tokens tab, Load, Pay, LIVE bar, surfaces, checkout option, copy.
5. Apply to Supabase (seed `catalog_prices`), build release APK, verify.

## Verification
- `supabase/tests/sql/run.sh` (incl. concurrency: 50 parallel redeems never negative; a till redeem racing a store spend never overspends), down/up reversibility.
- `deno task test:unit` and `test:integration`; QR parity tests.
- `./gradlew :app:testDebugUnitTest` with the wallet flag on and off.
- On the emulator (release build): load 500 → balance shows with expiry date; pay at a till for event A and later event B from the same balance; buy SIN-1 with enough tokens (order shows paid, balance drops) and see the option disabled when short; book a pass with tokens; set a lot's `expires_at` to the past via SQL and confirm it disappears from balance and history shows "Expired"; ledger drift 0 and unbalanced txns 0.

## Addendum: User & Admin access, test tokens (owner, 16 Nov — Task 9)
Everything above stays as written; this adds to it.

**Roles (server-enforced).** Every account is a USER with all existing features (load, spend). An ADMIN is a user with a row in the existing `wallet.admins` table (`wallet_private.is_admin`). Only an existing admin can grant or revoke admin (`assign_admin`); every change is logged (`wallet.admin_role_log`); the last admin cannot remove themself. The app learns its role from the server (`public.wallet_role()` → `'admin' | 'user'`) and only shows admin UI for `'admin'`, but the server re-checks on every admin call.

**Receive Tokens (admin only, no party).** Profile shows "Receive Tokens" to admins. The admin enters an amount, then scans the payer's normal Pay QR (v1, `eid = 0`). The edge route `POST /wallet/admin/receive {qr, amount, order_id}` (admin's JWT) decodes the QR, verifies its signature with the payer's device key, checks the QR time window and `amt == amount`, then calls `wallet_private.admin_receive`. The server: requires `is_admin(caller)`; QR `eid` must be 0; wallet and key active, key belongs to `wid`; `1 <= amount <= max_payment`; a `(kid, ctr)` already used at a till or an admin receive → `CODE_USED` (same admin + order + amount → idempotent replay); draws lots FIFO (`consume_lots`, kind `admin_receipt`); writes `wallet.admin_receipts`; ledger purse `'<wid>'` → new account type `platform_revenue` (RAVERS.IN). **The admin's own balance never changes.** Till redeems and admin receives share one `(kid, ctr)` space under a per-key lock, so one QR can be charged only once anywhere. Payer history shows "Paid to RAVERS.IN"; the admin can list their own receipts (`GET /wallet/admin/receipts`, newest 50).

**Test tokens (non-production only).** With `wallet.app_config.test_tokens_enabled = true`, every account gets **10,000** test tokens once (`test_token_grant` = 10000): every existing user (wallets created where missing) via a backfill, and every new wallet on creation. Existing balances are untouched. A grant is a lot with `is_test = true` (3-month expiry like any lot), funded from a separate ledger account type `test_funding` (never `gateway_clearing`), recorded once per wallet in `wallet.test_grants`. The user sees one balance; history shows "Test tokens". Spends draw test and real lots in the same FIFO order, but the part of any spend paid from test lots never becomes real money: it is moved from `organizer_payable` / `store_revenue` / `ticket_revenue` / `platform_revenue` to `test_funding` in the same transaction, so settlement and revenue count only real tokens; a reversal undoes that move. With the switch off, no grants happen and nothing else changes. The switch is on only for the sandbox-gateway project used for testing (ledger ruling).

**UI.** Same dark theme, logo and components; the admin entry is one Profile row; the receive screen reuses the till's `QrScanner`.
