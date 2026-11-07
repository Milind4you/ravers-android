# Design audit 2: wallet placement, token name, app-wide fixes (7 Nov 2026)

This audit came from three parallel reviews: an app-wide UI critique, a wallet placement study, and token naming. All three worked from live emulator screenshots and the Compose code. **Nothing is implemented yet; this is waiting for approval.**

## A. Where the wallet should live

**Today:** the wallet is the 4th segment inside the Vault tab. Getting to the QR from a cold start takes about 6 taps plus authentication, the system keyboard covers the PAY button, and nothing tells you the wallet exists until you dig for it.

**Recommended:** no new tab. Pay shows up where you are during the event, the tokens sit on the pass, and Vault keeps the full record.

| # | Surface | When it shows | What it does |
|---|---|---|---|
| A1 | **LIVE pay bar**, a 56dp bar above the tab bar on every tab | Only while you hold tokens for an event that's live (from 2 h before the start to the end), and it works offline | `● LIVE · VOID FREQUENCY · 1,400 [unit] · PAY ›`, and one tap opens Pay |
| A2 | **Keypad on the Pay screen** | Always | An in-screen keypad plus quick chips 100/500/1000/2000 replaces the text field, so the keyboard no longer covers PAY |
| A3 | **Tokens on the pass** (Vault › Passes) | You hold a pass for a wallet event | A tokens row with balance, PAY and LOAD; after the event, "300 expired" |
| A4 | **Event detail** | Wallet event | A tokens card under the pass; during the live window the bottom bar splits into VIEW PASS \| PAY |
| A5 | **After buying a pass** | Ticket checkout success | "Load [unit] now, skip the bar queue", which opens top-up with the event already picked |
| A6 | **App shortcut** (long-press the icon) | Live window only | "Pay · VOID FREQUENCY", 0 in-app taps |
| A7 | **Vault › Wallet stays** | Always | All events, history and expiry, as a ledger rather than the main way in |

**Taps from cold start to QR:** about 6 plus auth today, 3 plus auth with the LIVE bar, and 2 plus auth with the shortcut.

**With the flag off:** none of these surfaces render and no shortcut is published, so the app looks exactly as it does today.

**Rejected:**
- A 6th tab, or replacing Partner: a permanent slot for something used a few hours a year.
- A floating button that's always there: it covers content.
- Making the wallet the first segment in Vault: it changes Vault for everyone.

## B. Token name

| Name | On screen | Wallet | Why | Risk | Score |
|---|---|---|---|---|---|
| **KICKS** | 1,400 KICKS | THE CRATE | The 4/4 kick drum, plus sneaker slang that ties to the clothing store | A minor GameFi $KICKS token; "kicks" could be confused with shoes in the store; needs a trademark check | 9 |
| **AMPS** | 1,400 AMPS | THE RIG | Power that drives the system | None found | 8.5 |
| **HZ** | 1,400 HZ | TUNER | Frequency and signal, fits the "VOID FREQUENCY" voice | Abstract for casual users; don't spell it "HERTZ" (the car rental trademark) | 8 |
| VOLTS | 1,400 VOLTS | CELL | Charge and energy | Volt Inu crypto; the Volt brand | 7 |
| PULSE | 1,400 PULSE | SIGNAL | Matches "YOUR SIGNAL" | PulseChain crypto; "pulses" also means lentils | 6.5 |
| BARS | 1,400 BARS | DECK | Bars of music, and you spend them at the bar | Gold bars suggest investment | 6 |

**Rejected:**
- DROPS: XRP's smallest unit.
- BITS: a Bitcoin unit.
- WATTS: Hindi slang ("vaat lag gayi").
- TABS: LSD slang.
- FUEL: a crypto network.
- Wallet names STASH and BAG: drug slang.

**Copy rules with any name:**
- Use "LOAD" instead of "TOP UP".
- Say "left tonight" instead of "balance".
- Never use "deposit" or "earn". Keeping it away from banking language helps with the RBI closed-loop framing.
- Show the unit without ₹ and add "1 [unit] = ₹1" once.

**Expiry line:** "UNUSED [unit] EXPIRE WHEN THE SET ENDS."

## C. App-wide UI fixes

### Phase 1: Critical

1. **Vault segments overflow.** WALLET touches the edge and the counts clip at large font sizes.
   - Use concentric radii.
   - Make counts a badge rather than part of the label.
   - Scroll when there are 4 or more segments.
   - Moves `SegmentedPicker` into `core/components`.
2. **Wallet card:** the date eyebrow is truncated ("4:00…") and collides with READY OFFLINE. Fix: put the status chip on its own line and shorten the date to "ENDS 14 NOV · 4AM".
3. **Two top-up buttons:** TOP UP on the card plus TOP UP TOKENS below it. Fix: keep only the one on the card; the global button shows only when you hold no tokens yet.
4. **"₹1,400 TOKENS" mixes two units.** Fix: use one `TokenAmount` everywhere (card, history, pay sheet, QR).
5. **Wallet history:**
   - The amount runs into the timestamp ("PM-₹1,000"). Add a gap.
   - Group rows by date.
   - Drop the repeated event name.
   - Make the rows lazy list items.
   - Copy fix: "paid offline, waiting for the till to confirm" says "Not synced yet" instead, because the till has already charged it.
6. **Profile stats show "00 / 00 / 00",** which reads as a placeholder. Show real numbers, or one "No parties yet · Find one →" line. CREW shows 0 on Profile while Partner shows 2; make them use the same count.
7. **"NAME NOT SET" is set as the headline.** Fall back to the @handle with an "Add your name" link.
8. **⚠ The same event shows three dates:** VOID FREQUENCY is "SUN 15 NOV" on Party, "THU 12 NOV" in Upcoming, and "ENDS SAT 14 NOV" in the wallet. *This is a data bug, outside design scope, and flagged for a fix.*
9. **Red text contrast:** `Rv.Red` on black is about 4.1:1, which fails at 11sp. Add `Rv.RedText` #FF4757 (about 6:1) for text and keep `Rv.Red` for fills.
10. **Tab bar labels** are about 3.3:1. Use `TextMuted` without the extra alpha.

### Phase 2: Refinement

- **Partner empty state:**
  - Hide PASS/LIKE when there's no card.
  - Make VIEW MATCHES the primary action.
  - The ghost banner action becomes "Turn off".
- **Banner actions:** one casing everywhere (RETRY), and shorter offline copy: "Offline · showing saved balances".
- **Eyebrows:** one rule for the "//" prefix across every tab header.
- **Tab name vs title:** the PARTNER tab is titled "FIND YOUR CREW"; align the two.
- **Vault "PARTNER KEY · ACTIVE" pill** looks tappable but isn't. Make it a quiet readout, or tappable with an explainer.
- **Red used decoratively:**
  - The phone-number nag on Profile.
  - The red tag on every Home product.
  - The red dot on every Party date pill; keep it for events that are on tonight.
- **Party:** the genre chips and card tags use two different styles. Venue lines truncate; show "Peenya · Bengaluru".

### Phase 3: Polish

- **Hardcoded sizes:** replace with tokens (`readoutL/M`, `RvSize.icon`, `RvSpace.iconWell`).
- **Wallet skeleton:** shape it like the purse card.
- **Avatar:** a monogram instead of a red ring around a generic glyph.
- **Tab bubble:** the selected-tab bubble is clipped at the screen edges on Partner and Profile.
- **Profile:** the settings gear duplicates the settings row; keep one.
- **Screen readers:** history rows read "Paid 1,000 at Main Bar, 7 Nov 12:26 PM".

## D. Design-system additions

- `Rv.RedText`
- `StatusChip(tone)`
- `RvType.readoutL/M`
- `TokenAmount`
- `SegmentedPicker` v2 (in core)
- `RvBanner` tones
- `StatReadoutRow`
- `RvListRow`
- `RvSize.icon` and `RvSpace.iconWell`

Every new wallet surface sits behind `BuildConfig.WALLET_ENABLED` plus the server flag.
