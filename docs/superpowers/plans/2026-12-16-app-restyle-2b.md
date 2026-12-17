# App restyle 2b Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move every RAVERS Android screen onto design direction 2b (outlined cards, Title case display type, pill buttons, eyebrows, floating icon-only bar, sign-offs) without changing behaviour.

**Architecture:** Tokens and shared components change first (Tasks 1–3) so most screens restyle by inheritance; then one task per feature area moves call sites and re-lays out tab roots (Tasks 4–9); a final sweep and audit closes gaps (Task 10).

**Tech Stack:** Kotlin, Jetpack Compose (Material3 only for primitives), JUnit4 unit tests, `@Preview` with ui-tooling (already a dependency).

**Spec:** `docs/superpowers/specs/2026-12-16-app-restyle-2b-design.md` (approved 2026-12-16). Read it before each task; its "2b system", "Tab root layouts" and "Calls made after the builder check" sections are binding.

## Global Constraints

- No git commits (owner's uncommitted work on branch `organizer-roles`); work in place.
- Colours only from `Rv`; type only from `RvType`; spacing from `RvSpace`; radii from `RvRadius`. No raw `Color(...)` in feature code.
- No behaviour, navigation or data changes. Wiring a missing tab-switch callback is allowed.
- Door pass ticket and QR block unchanged (shape, colours, 40sp uppercase ticket title).
- Red only for: the one primary action, LIVE dots, notification dots, the eyebrow dot, destructive text, errors. Never for selection.
- No purple, no gradients added, no copy taken from the reference app.
- Copy: plain words, no em or en dashes, no "not X but Y".
- Touch ≥ 48dp, text contrast ≥ 4.5:1, every icon-only control has a TalkBack label, `LocalReducedMotion` respected.
- Each UI task loads skills: `mobile-app-ui-design`, `android-design-guidelines`, `emil-design-eng`, `compose-animations`, `jetpack-compose-performance`, `better-typography`; copy edits also `design:ux-copy` and `humanizer:humanizer`; after building, self-critique with `impeccable`.
- Gate per task: `./gradlew :app:testDebugUnitTest :app:assembleDebug -q` prints no `FAILED` and no `e:` lines.

## Review Focus

1. 200% font scale on tab roots: Title case title, context line and two header buttons must not overlap or clip (title shrinks via AutoFitText, buttons keep 48 touch). Task 3 adds `RootTopBarLayoutTest`.
2. Long party names and city names in cards, titles and the context line: ellipsis, never overflow under trailing buttons. Task 3 test covers the context line max lines.
3. Floating bar covering the last item or the sign-off on 360dp screens: every scrolling tab root pads its end by `LocalTabBarInset`. Tasks 4–8 check this in their previews (a preview at 360×640).
4. TalkBack on the icon-only bar: each tab reads "Party" (Vault adds its cart count, "Vault, 3 items"); position, role and selected state come from the selectable group plus badge count. Task 3 adds `tabContentDescription` with a unit test.
5. Reduced motion: card press scale and the bar's waterline go static. Task 2 test `pressScale(reduced = true) == 1f`.

---

### Task 1: 2b tokens and design doc

**Files:**
- Modify: `app/src/main/java/com/ravers/app/core/theme/Theme.kt` (`RvType` ~309-380, `RvRadius` ~200-230, `RvSpace`)
- Create: `docs/design-system-2b.md` (2b rules from the spec, in the shape of `docs/design-system-2a.md`)
- Test: `app/src/test/java/com/ravers/app/core/theme/RvTokensTest.kt`

**Interfaces:**
- Produces: `RvType.displayXL` 48/48, `displayL` 34/35.7, `displayM` 26/28.6, `displaySignOff` 40/40.8, `ticketTitle` (= old displayL: 40/42, uppercase applied by caller as today), `eyebrow` (Geist 600, 12sp, letterSpacing 0.18em); `RvRadius.card` 24, `RvRadius.sheet` 28, `RvRadius.pill` (50%) with `shapeCard`, `shapeSheet`, `shapePill`; `RvSpace.cardInner` 20, `cardHero` 24, `section` 32, `block` 48, `signOffTop` 64. `RvType.screenTitle` stays an alias of `displayL`. Update the private AutoFit `displaySizes` list to `listOf(26f, 34f, 40f, 48f)`.

- [ ] **Step 1: Write failing tests** in `RvTokensTest`: `assertEquals(48.sp, RvType.displayXL.fontSize)`, `34.sp` displayL, `26.sp` displayM, `40.sp` displaySignOff, `40.sp` ticketTitle, `12.sp` eyebrow and `0.18.em` its letterSpacing, `24.dp` RvRadius.card, `28.dp` RvRadius.sheet, `20.dp` RvSpace.cardInner, `64.dp` RvSpace.signOffTop.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*RvTokensTest*' -q` → compile failure / FAIL.
- [ ] **Step 3: Change the tokens.** Move the door ticket (`RvDoorTicket`, `Ticket.kt`, any `screenTitle` use on the ticket) to `RvType.ticketTitle` so it keeps 40sp.
- [ ] **Step 4: Run** the test → PASS; full gate.
- [ ] **Step 5: Write `docs/design-system-2b.md`** (colour, type table, space, radii, components list, tab-root layout, the eight builder-check calls). Add one line at the top of `design-system-2a.md`: "Superseded by design-system-2b.md (Dec 2026)."

### Task 2: 2b shared components and icons

**Files:**
- Modify: `core/components/Components.kt` (`RvCard`), `core/components/Buttons.kt` (`RvButton`, variants), `core/components/Interaction.kt` (press scale), `core/components/RvIcons.kt`
- Create: `core/components/Brand2b.kt` (`RvEyebrow`, `RvSectionHeader`, `RvHeaderIconButton`, `RvOutlinedPill`, `RvTag`, `RvFeatureRow`, `RvShareCard`, `RvSignOff`), `core/components/Previews2b.kt` (`@Preview` for each, dark, 360dp wide)
- Test: `app/src/test/java/com/ravers/app/core/components/Components2bTest.kt`

**Interfaces:**
- Consumes: Task 1 tokens.
- Produces:
  - `RvCard(modifier, filled: Boolean = false, onClick: (() -> Unit)? = null, padding: Dp = RvSpace.cardInner, content)`: outlined = `Rv.Background` + 1dp `Rv.Hairline12`, filled = `Rv.Surface` (Surface 2); radius `RvRadius.card`. Keep existing parameters working (add, don't remove).
  - `enum class RvButtonVariant { Primary, Secondary, Outline, Ghost, Destructive }`: Primary = ButtonRed pill, Ink label; Secondary = Bone pill, Ink label, pressed Muted; Outline = transparent pill, 1dp Hairline14, Bone label; Ghost/Destructive as 2a but pill. All shapes `RvRadius.shapePill`. Small = 40 tall.
  - `internal fun buttonColors(variant: RvButtonVariant, pressed: Boolean): ButtonColors2b` (data class: fill, label, ring) so colours are unit-testable.
  - `internal fun pressScale(pressed: Boolean, reduced: Boolean): Float` = 0.98 pressed, 1 otherwise or when reduced.
  - `RvEyebrow(text: String, modifier, dot: Boolean = true)`; `RvSectionHeader(title: String, modifier, actionLabel: String? = null, onAction: (() -> Unit)? = null)`; `RvHeaderIconButton(icon: ImageVector, contentDescription: String, onClick, modifier, dot: Boolean = false)`; `RvOutlinedPill(text: String, onClick: (() -> Unit)?, modifier, leading: ImageVector? = null, contentDescription: String? = null)`; `RvTag(text: String, modifier)`; `RvFeatureRow(icon: ImageVector, title: String, body: String, onClick, modifier, tag: String? = null)`; `RvShareCard(eyebrow: String, headline: String, body: String, prompt: String, onShare: () -> Unit, modifier)`; `RvSignOff(lines: List<String>, tagline: String, modifier, showWordmark: Boolean = true)`.
  - `object SignOffCopy { val lines = listOf("Find your night.", "Find your people.", "Dance till sunrise."); const val tagline = "Made in India for the love of techno." }` and `object ShareCopy { eyebrow = "RAVERS.IN", headline = "Bring your crew", body = "Parties are better with your people.", prompt = "Know someone who should be here?" }` in `Brand2b.kt`.
  - `RvIcons`: `Settings`, `Cart`, `Heart` (filled Save path), and filled tab icons `PartyFilled`, `PartnerFilled`, `ShopFilled`, `VaultFilled`, `ProfileFilled`, in the existing path style (24 viewBox).
  - `RvRootTopBar` is NOT changed here (Task 3).

- [ ] **Step 1: Write failing tests** in `Components2bTest`: `buttonColors(Primary,false).fill == Rv.ButtonRed && .label == Rv.Ink`; `buttonColors(Secondary,false).fill == Rv.Bone && .label == Rv.Ink`; `buttonColors(Outline,false).fill == Color.Transparent && .ring == Rv.Hairline14`; `pressScale(true,false) == 0.98f`; `pressScale(true,true) == 1f`; `SignOffCopy.lines.size == 3`; no string in `SignOffCopy`/`ShareCopy` contains '—' or '–'.
- [ ] **Step 2: Run** `--tests '*Components2bTest*'` → FAIL.
- [ ] **Step 3: Implement** the components above per the spec's Components section; previews for each including a 360×640 sign-off preview and a 200% font-scale preview of `RvFeatureRow`.
- [ ] **Step 4: Run** the test → PASS; full gate. Fix any call site that broke from the variant enum change (old Secondary call sites now render bone pills: leave them, Tasks 4–9 decide per screen).

### Task 3: Root top bar and floating icon-only bar

**Files:**
- Modify: `core/components/Components.kt` (`RvRootTopBar`, `RvScreenTopBar`), `app/FluidTabBar.kt`, `app/RootView.kt` (bar wiring only), callers `features/party/PartyView.kt`, `features/home/HomeView.kt`, `features/partner/PartnerViews.kt`, `features/profile/ProfileView.kt`, `features/community/CommunityView.kt` (party picker → context line)
- Test: `app/src/test/java/com/ravers/app/app/TabBarTest.kt`, `app/src/test/java/com/ravers/app/core/components/RootTopBarLayoutTest.kt`

**Interfaces:**
- Consumes: Task 2 `RvHeaderIconButton`, `RvOutlinedPill`, filled tab icons.
- Produces:
  - `RvRootTopBar(title: String, modifier, contextLine: ContextLine? = null, trailing: @Composable RowScope.() -> Unit = {})`; `data class ContextLine(val text: String, val onClick: (() -> Unit)?, val clickLabel: String?)`. `onTitleClick` and `tokenBalance` are removed; the token balance becomes a trailing `RvOutlinedPill` with the "RT" mark (keep `RvTokenPill` as a thin wrapper around `RvOutlinedPill`).
  - Context line: 16 `RvIcons.Venue` in `Rv.Red`, Label Muted, `maxLines = 1`, ellipsis, 16 Expand icon, 48 touch.
  - `internal fun tabContentDescription(tab: AppTab, selected: Boolean, index: Int, count: Int, badge: Int): String` → e.g. "Vault, 1 item".
  - `internal fun contextLineMaxLines(): Int = 1`.
  - `FluidTabBar`: icons only (24), selected = filled icon in Bone, unselected = stroke in Dim; capsule Base 92% + 1dp Hairline12, 72 tall, 16 side margin; waterline kept (red flash on switch only, static under reduced motion); labels removed visually and given via `tabContentDescription`; badge and tonight-dot kept. `LocalTabBarInset` stays the single source of bottom clearance.

- [ ] **Step 1: Write failing tests**: `tabContentDescription(AppTab.Vault, 1) == "Vault, 1 item"`; `tabContentDescription(AppTab.Party, 0) == "Party"`; `contextLineMaxLines() == 1`.
- [ ] **Step 2: Run** `--tests '*TabBarTest*' --tests '*RootTopBarLayoutTest*'` → FAIL.
- [ ] **Step 3: Implement** the bar and top bar; migrate the five callers (Party: title "Parties", context line = city picker, trailing token pill; Shop: title "Shop", trailing saved + cart `RvHeaderIconButton`s with cart badge dot; Partner: title "Partner", trailing profile button going to the Profile tab; Profile: title "Profile", trailing settings button; Community: party picker as the context line of its section header area, not a second top bar). Add previews: tab bar selected states, top bar at 200% font scale with a 40-char city.
- [ ] **Step 4: Run** tests → PASS; full gate.

### Task 4: Party feed and party detail

**Files:** `features/party/PartyView.kt`, `PartyGrid.kt`, `EventDetailView.kt`, `PassChooser.kt`, `VenuePreview.kt`, `core/components/Cards.kt` (`RvPartyCard`, `RvNextPassStrip`, `RvTierTile`)
**Interfaces:** Consumes Tasks 1–3. Produces nothing new.
- [ ] **Step 1:** Party feed per spec: next-pass strip (filled), segmented, chips, `RvPartyCard` with 24 radius + Hairline12 ring on the image frame, Title case titles, `RvSectionHeader` for list heads, `RvSignOff(SignOffCopy.lines, SignOffCopy.tagline)` as the last list item, end padding `LocalTabBarInset`. Remove `.uppercase()` on Display text here.
- [ ] **Step 2:** Party detail: Display XL Title case title, outlined content cards, pill buttons (Buy = Primary), tabs unchanged in behaviour, sheet cards filled.
- [ ] **Step 3:** Previews at 360×640 (feed end with sign-off above the bar) and 200% font scale (card title).
- [ ] **Step 4:** Gate; existing tests (`PassChooserTest`, `VenuePreviewTest`) still pass.

### Task 5: Partner, Community, match and chat

**Files:** `features/partner/PartnerViews.kt`, `PartnerStyle.kt`, `features/community/*View.kt` and `*Sheet.kt`, `HiddenPostsSection.kt`, `features/match/SocialViews.kt`, `Portraits.kt`, `ReportDialog.kt`
**Interfaces:** Consumes Tasks 1–3, `ShareCopy`, `SignOffCopy`.
- [ ] **Step 1:** Partner: switch under the bar; Nearby becomes `RvFeatureRow(icon = RvIcons.Offline, title = "Nearby", tag = "SOON", body = <existing Nearby body copy>)`. Swipe deck behaviour untouched.
- [ ] **Step 2:** Community: outlined friends card and tiles, `RvSectionHeader("Community discussion", actionLabel = "Comment")`, post cards outlined, `RvShareCard(ShareCopy...)` sharing the existing app share text via the system share sheet, then `RvSignOff`. Rides, group and join screens: outlined cards, pill buttons.
- [ ] **Step 3:** Match/chat: bubbles unchanged in colour; cards and buttons to 2b.
- [ ] **Step 4:** Previews (Community end at 360×640); gate; community tests still pass.

### Task 6: Shop, product and checkout

**Files:** `features/home/HomeView.kt`, `ProductDetailView.kt`, `core/components/Cards.kt` (`RvProductCard`, `RvOrderCard`), `features/checkout/*View.kt`, `CheckoutShared.kt`, `PhonePrompt.kt`, `TokenOption.kt`, `features/wishlist/*`
- [ ] **Step 1:** Shop root per spec (flagship card outlined 24 radius, section headers, sign-off); product and order cards 24 ring; product detail pill buttons (Add to bag = Primary).
- [ ] **Step 2:** Checkout screens: outlined summary cards, filled cards inside sheets, Pay = Primary pill. No payment logic touched.
- [ ] **Step 3:** Previews; gate; checkout tests still pass.

### Task 7: Vault, wallet and tokens

**Files:** `features/vault/*`, `features/wallet/*` (`WalletEntry.kt`, `TokenSurfaces.kt`, `AdminReceiveView.kt`, others), `core/components/RaveTokens.kt`, `Ticket.kt` (only to confirm `ticketTitle`)
- [ ] **Step 1:** Vault root: title "Vault", passes list (pass ticket unchanged), orders outlined, empty state "Find a party" switching to the Party tab via the existing callback (`LocalShowVaultPasses` pattern; add a `LocalGoToParties` only if none exists).
- [ ] **Step 2:** Wallet and token screens: outlined cards, pill buttons, eyebrows where a card has a status ("• LOADED").
- [ ] **Step 3:** Previews (empty Vault at 360×640); gate; wallet/vault tests still pass.

### Task 8: Profile, settings and auth

**Files:** `features/profile/*`, `features/auth/*`
- [ ] **Step 1:** Profile root: membership card (filled), stats, `RvFeatureRow`s for Your passes, Host a rave, DJ apply; settings groups as outlined card lists; phone prompt as an outlined card with an eyebrow instead of a red-filled card.
- [ ] **Step 2:** Edit profile, settings, help, DJ apply, host rave: 2b cards and pill buttons.
- [ ] **Step 3:** Auth and age gate: Title case display, pill buttons, outlined inputs unchanged in behaviour.
- [ ] **Step 4:** Previews; gate; `AgeGateTest`, `DjApplyTest` pass.

### Task 9: Staff screens

**Files:** `features/organizer/*`, `features/till/*`, `features/door/*`, `core/components/door/*`
- [ ] **Step 1:** Organizer list, party detail, editor, sales, venue editor, check-in: outlined cards, section headers, pill buttons; dense lists keep their row heights.
- [ ] **Step 2:** Till and door: 2b chrome only; door scan result colours (Success/Signal) and the QR block unchanged.
- [ ] **Step 3:** Previews; gate.

### Task 10: Sweep, copy and audit

**Files:** any remaining under `features/` and `core/components/`
- [ ] **Step 1:** Grep sweep: remaining `.uppercase()` on Display styles (except `ticketTitle`), `RvCard(` inside `RvBottomSheet`/`RvDialog`/`RvSheetSurface` without `filled = true`, raw `Color(` in features, `RvButtonVariant.Secondary` uses that should be Outline. Report counts before and after.
- [ ] **Step 2:** Copy pass with `design:ux-copy` and `humanizer:humanizer` on strings added or changed in Tasks 2–9.
- [ ] **Step 3:** Run `design-audit` against `docs/design-system-2b.md` over the code; fix Critical items, list the rest in the report.
- [ ] **Step 4:** Gate. Controller then copies the APK to `/Users/milindsharma/Desktop/ravers.in REA/RAVERS-restyle-2b.apk`.
