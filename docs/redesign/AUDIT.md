# RAVERS.IN Android: audit and status

This audit covers the Kotlin/Compose port. Its baseline is commit `edf8736`, a 1:1 port of the SwiftUI app. The redesign is merged on `main`.

**Status key:** ✅ fixed · ➖ intentionally out of scope · 🔜 follow-up

## P0: bugs

| # | Finding | Status |
|---|---|---|
| 1 | Rotation or any config change reset the app: the sign-in step, the open screen and checkout were all lost. | ✅ `AppViewModel` now owns auth, the session stores, tabs and nav stacks. The Vault checkout keeps its item ids in saved state. Verified on the emulator mid-checkout. |
| 2 | Saved screen state leaked between pages (state was keyed by stack depth). | ✅ It is now keyed per navigation entry, dropped on pop, and ids are unique across process death. Covered by a unit test. |
| 3 | Edit Profile could save a blank profile while a refresh ran. | ✅ The editor waits for a loaded profile, and refreshes no longer null the profile. |
| 4 | Chat sends were dropped while the poll was busy. | ✅ Sends are optimistic and outbox-based, with retry. Ids are lowercase so they dedupe against server UUIDs. |
| 5 | A hosted rave could be "booked" for ₹0 against a non-existent event. | ✅ It is shown as "Hosted by you · ticketing coming soon" and is not bookable. |
| 6 | Double taps caused errors in checkout, publishing and add-to-Vault. | ✅ `RvButton` blocks taps while loading, busy flags are set before launch, and Vault writes are serialised. |
| 7 | Writes (order, booking, profile, delete account, event chat) ran in screen scopes, so rotating mid-request cancelled them. | ✅ They now run in the session scope. |
| 8 | Rupee grouping depended on locale data (`₹123,456`). | ✅ Grouping is deterministic (`₹1,23,456`), with a unit test. |

## P1: dead or fake UI

| Finding | Status |
|---|---|
| No pass QR was reachable anywhere. | ✅ QR codes are on Vault → Passes (`TicketStub` + QR sheet), on event detail ("YOUR PASS"), and in Profile → Upcoming. Pending payments are dimmed and marked not valid. |
| "Your Passes" and "Rewards" did nothing; the "2 New" badge was fake. | ✅ Your Passes opens Vault → Passes. Rewards was removed because it has no backend. |
| Delete account, Download my data and Personal details did nothing. | ✅ Delete account now calls the `delete_my_account` RPC, which is deployed. Storage cleanup and the on-device wipe follow. Download my data opens an email request. Personal details opens Edit Profile. |
| Help: Live chat, Email us and Call did nothing. | ✅ Email us opens `support@theravers.app`. Live chat and Call were removed because no channel or number exists. |
| Bag icon, avatar camera badge and "SHOW QR" looked tappable but weren't. | ✅ All of them work. |
| Fake data: the held pass, "412 going", the chat preview, and a Delhi event with a Mumbai venue. | ✅ Removed or corrected. |
| Wishlist and bookmarks were lost on restart. | ✅ Both persist on-device, scoped per user. |
| The size wasn't required before add or order. | ✅ It is required, with an inline hint and haptic. |
| Add-to-Vault forced you into the Vault. | ✅ It shows a toast with a VIEW action instead. |
| The Partner tab showed the paywall while the Vault loaded. | ✅ It shows a loader. The paywall copy now matches the real unlock rule (any order). |
| No confirmation for sign out, unmatch, delete or unpublish. | ✅ `RvConfirmDialog`. |
| Terms & Privacy links. | 🔜 Needs real URLs. It is plain text for now. |

## P2: design system, accessibility and performance

| Area | Before | After |
|---|---|---|
| Fonts | System fonts only. The planned brand fonts never shipped. | Syne, Hanken Grotesk and Space Mono are bundled (OFL). |
| Type | 271 ad-hoc `RvFont.system(n)` calls. | `RvType` scale. Legacy calls map onto the brand fonts. |
| Tokens | 721 literal dp values, 12 radii, 5 gutters, 140 raw white/black colours. | `Rv`, `RvSpace`, `RvRadius` and `RvMotion` tokens; an 18dp gutter everywhere. |
| Components | 4 back-button styles; no press feedback. | One `BackButton`/`RvTopBar`, `pressable` with roles, haptics. |
| Shell | No splash, no adaptive icon, no predictive back. | Splash screen with the AV mark, an adaptive and themed icon, and predictive back. |
| Motion | Instant tab switches, sheets and checkout steps; the swipe card snapped back. | Parallax page pushes, tab crossfade, animated checkout steps, card fly-off, a match moment, shared-element card-to-detail morphs, the AGSL signal background. All honour Remove animations, live. |
| Accessibility | Unlabelled icon buttons, no roles or selected state, targets under 48dp, 9–10sp text. | Labels default from the symbol, tabs and chips announce role and selected state, 48dp minimum, 11sp minimum, loading buttons keep their label. |
| Performance | Non-lazy growing lists, full-resolution image decode, per-frame hero brush, 1 Hz chat recomposition. | Lazy lists with keys, Coil decoding at draw size, draw-phase animation, an isolated countdown composable. |

## Out of scope (stated non-goals)

- ➖ A real events and products catalog. Supabase has no tables for them and iOS is hardcoded too.
- ➖ Real payment collection.
- ➖ Push notifications.
- ➖ Any change to the iOS repo.
- 🔜 Baseline profiles, R8 minification and an `RvTextField`/`RvSwitch` in core.
- 🔜 Report & block is stored on-device only (no backend).
