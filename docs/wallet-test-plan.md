# Wallet Phase 1: test plan

The model is in `docs/wallet-plan.md` §0/§0a: the payer is offline, the receiver (till) is always online, tokens are bought per event and forfeited at event close.

## Automated (run before every release)

| Suite | Command | Count (5 Nov 2026) |
|---|---|---|
| SQL (local Postgres 18) | `supabase/tests/sql/run.sh` | 69 checks + concurrency (a)–(e) + down/up reversibility |
| Edge unit | `cd supabase/functions && deno task test:unit` | 103 |
| Edge integration (real handlers + real SQL) | `cd supabase/functions && deno task test:integration` | 25 steps |
| QR codec parity | `deno test --allow-read supabase/functions/_shared/qr_test.ts` | 18 |
| Android JVM | `./gradlew :app:testDebugUnitTest` (and again with `-PWALLET_ENABLED=true`) | 132 |

### Acceptance list → where it is proven

| Acceptance test (owner's spec, online-receiver model) | Automated proof | Manual check below |
|---|---|---|
| Offline phone pays ₹450 end to end; till shows ✓ + new balance | integration "pay 450"; live run 5 Nov (see below) | M1 |
| Same QR twice at one till → one debit, "Already paid" | SQL 03, concurrency (c), integration replay | M2 |
| Same QR at a second till → CODE_USED | SQL 03, concurrency (b), integration | M3 |
| Till ₹450 vs QR ₹45 → AMOUNT_MISMATCH, nothing debited | integration + till_store tests | M4 |
| QR older than 3 min → EXPIRED | integration (180/181 s boundaries) | M5 |
| 50 parallel redeems vs ₹1,000 never below zero | concurrency (a), integration (50 parallel handler calls) | — |
| Network drops after commit → retry gets original approval | integration "retry after commit", SQL 12 (find_replay) | M6 |
| Frozen wallet declined at once | SQL 04, integration | M7 |
| Phone clock 10 min off still pays | ServerClock tests, integration "clock skew" | M8 |
| ~~Offline till caps / late uploads~~ | Not applicable: receivers are always online (decision 5 Nov 2026) | — |

### v1.1 acceptance: universal Rave Tokens + admin / test tokens

| Acceptance test | Check |
|---|---|
| One balance per user (no event picker); old per-event purses moved into one lot, 3-month expiry | SQL: `wallet.lots` (owner 1,400 lot, expires +3 months); Tokens tab shows balance + next expiry |
| Load 500 → balance +500 with a 3-month date | Emulator (release build) |
| Pay QR has no event; any open till accepts it (eid 0) | Emulator / till |
| Buy SIN-1 with tokens when balance ≥ 4,999 (order paid, balance drops); disabled with hint when short | Emulator; price from `wallet.catalog_prices` only |
| Book a Bassment pass with tokens → ticket Confirmed | Emulator |
| Lot past `expires_at` disappears after refresh; history shows "Expired"; nightly `wallet_expire_lots` cron | SQL + emulator |
| Admin (wallet.admins) sees Receive Tokens; receiving a Pay QR debits the payer once, never the admin; replay = same receipt, other code = CODE_USED | Emulator as ADMIN + USER |
| Only an admin can grant / revoke admin; the last admin cannot remove themself | `wallet_assign_admin` RPC |
| Sandbox only: every non-anonymous user has exactly one 10,000 test-token grant; new sign-ups get it at once; test tokens never count as revenue / payable | SQL: `wallet.test_grants`, `test_reclass` |
| `wallet_private.balance_drift` empty; unbalanced txns 0 | SQL after every step |

### v1.7 acceptance: editable parties (migrations 202611210010, 202611210011)

| Acceptance test | Check |
|---|---|
| The three curated parties are published from `public.parties` with their eids unchanged (1, 2, 3); `catalog_prices` unchanged | SQL (done on the sandbox 21 Nov: eids 1–3 kept, 20 catalog rows unchanged, drift 0) |
| Super admin creates a party with a poster (bucket `party-posters`), a lineup and 2 passes on 2 zones, then publishes it | Emulator as super admin |
| A user sees it in the feed with its poster, views the 3D zones and buys a pass with tokens | Emulator as USER |
| Price edit before any sale is accepted; after one it is refused (PASS_SOLD) | Emulator as super admin (`party_save`) |
| A pass at capacity shows sold out; booking it is refused (SOLD_OUT); a draft / closed party refuses bookings (PARTY_UNAVAILABLE) | Emulator; `party_pass_remaining()` |
| Cancelling the party closes its event, refunds every paid ticket once as Rave Tokens and the buyer's history shows "Party cancelled · N tokens refunded" | Emulator + SQL: `wallet.ticket_refunds`, drift 0 |
| A non-admin gets NOT_ADMIN from `party_save` / `party_set_status` and cannot write posters | RPC / Storage |

### Live verification already done (5 Nov 2026, emulator, account milind1342003)
- Wallet flag reached the app; the Vault shows the WALLET segment.
- Payer key created in Keystore, screen-lock prompt shown, proof of possession accepted (`device_keys.kid = 1`).
- Till registered for VOID FREQUENCY / Main Bar. Signed `GET /tills/sync` accepted; menu and organizer settlement loaded.
- ₹1,000 credited through `create_topup` + `credit_topup`, the same calls the dummy gateway makes.
- Pay ₹450:
  - the QR signed on the phone decoded from a screenshot;
  - its signature verified with the server's stored key;
  - its ts was 23 s old.
- Redeemed through `wallet_svc_redeem`: APPROVED, balance 550. A repeat returned the same payment_id (replay) with one debit.
- Ledger after the run:
  - purse +550, organizer_payable +450, gateway_clearing −1,000;
  - drift 0, unbalanced txns 0.
- The phone history shows "Main Bar −₹450". The pending entry cleared by (kid, ctr).

**Not yet verified live:** the camera scan on a physical till, and the in-app top-up. The top-up needs the `GATEWAY_MODE=dummy` function secret.

## Manual checklist (two real Android phones)

**Setup:**
- Install `RAVERS-wallet-phase1.apk` on both phones.
- **Payer** = milindhero1342003@gmail.com (Pixel). **Till** = milind1342003@gmail.com (second phone or emulator; organizer, supervisor PIN `1234`).
- Both phones need a screen lock.
- Supabase → Edge Functions → Secrets: `GATEWAY_MODE=dummy`.

| # | Steps | Expected |
|---|---|---|
| M0 | Payer: Vault → WALLET → SET UP → fingerprint/PIN | Setup card disappears |
| M0b | Payer: TOP UP TOKENS → VOID FREQUENCY → ₹1,000 → tick the notice → CONTINUE → PAY | "Payment approved"; card shows ₹1,000 and READY OFFLINE |
| M1 | Payer: **airplane mode on**. Till: Profile → Staff till → VOID FREQUENCY / Main Bar → Cocktail (₹450) → SCAN TO CHARGE. Payer: PAY → 450 → fingerprint → show QR | Till shows ✓ ₹450 and "Customer's balance: ₹550". Payer: Done; after airplane mode off, history shows Main Bar −₹450 |
| M2 | Till: same order, retry / scan the same QR again | "Already paid ✓", balance unchanged |
| M3 | Second till (register the second device for Food Stall) scans the same QR within 3 min | "This code was already used" |
| M4 | Till order ₹450, payer makes a QR for ₹45 | "Amount doesn't match the order" (blocked on the till before sending) |
| M5 | Payer makes a QR, wait 3+ min, till scans | "Code expired — ask for a new one" |
| M6 | Till: turn Wi-Fi off just as the scan is sent | "No connection — payment not taken" + RETRY; with Wi-Fi back, RETRY → ✓ with **one** debit |
| M7 | Till (organizer): Organizer → BLOCK A WALLET → scan the payer's QR → Block. Then scan a new payer QR | "Wallet blocked"; the payer app shows the blocked banner |
| M8 | Payer: set the phone clock 10 min fast (auto time off), open the app once online, airplane mode, pay | ✓ approved (server-corrected timestamp) |
| M9 | Till: Recent payments → REFUND → PIN 1234 | Payment shows Refunded; the payer's balance goes back up |
| M10 | Till: wrong PIN 5× | "Too many wrong PINs" (15 min lock) |
| M11 | Flag off: build without `WALLET_ENABLED`, or remove the user from `wallet_beta_users` | No WALLET segment, no Staff till row, no wallet network calls |
| M12 | Reboot the payer phone, stay offline, try to pay | "Connect once to get ready to pay offline" |

**iPhone:** not in Phase 1 (Android only, decision 5 Nov 2026). The iOS port must pass `docs/wallet/qr-vectors.json` and then this checklist.

## Cashfree go-live checklist (v1.8)

Sandbox (test money):
1. Supabase → Project kxbvrkociwrhfiifkvru → Edge Functions → Secrets: `GATEWAY_MODE=cashfree_sandbox`, `CASHFREE_APP_ID`, `CASHFREE_SECRET_KEY` (sandbox keys from Cashfree → Developers → API Keys, test mode). Never put keys in code, git or chat.
2. Cashfree dashboard (test mode) → Developers → Webhooks: add `https://kxbvrkociwrhfiifkvru.supabase.co/functions/v1/gateway-webhook`, payment success event.
3. On the v1.8 APK: load 500 Rave Tokens, buy SIN-1, book a pass with Cashfree's sandbox UPI/card test values. Each must end "paid" in `wallet.gateway_orders`, with `wallet_private.balance_drift` empty and no rows in `wallet.alerts` of kind `gateway_*`.
4. Kill the app mid-payment once; reopening the app must settle it (pending recovery).

Production (real money):
1. Before switching: `update wallet.app_config set value='false'::jsonb where key='token_loads_enabled';` until Cashfree / an advisor clears the RBI semi-closed PPI question. Passes and merch can go live first.
2. Swap in the production keys and set `GATEWAY_MODE=cashfree_production`; register the same webhook URL in Cashfree's live dashboard.
3. Make one small real purchase, check it settles, then email Cashfree to confirm the production integration (they asked for this).
4. Watch Payment alerts in the app (Organizer, super admins only). Everything under "Needs you" says what to do in the Cashfree dashboard; mark it as sorted once the buyer has the money. Refunds the server sends by itself are listed under "Sorted" and need nobody.
