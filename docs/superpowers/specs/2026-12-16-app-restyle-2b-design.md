# RAVERS app restyle, direction 2b

Status: draft for owner approval, 2026-12-16.
Replaces: `docs/design-system-2a.md` (2a stays in the repo as history; 2b is written to `docs/design-system-2b.md` in Task 1).

## Intent

The owner shared three screenshots of another live-music app's Community tab as a reference and chose a
**full restyle of the whole app, matched to the RAVERS theme**. "Matched to my theme" is read as: take the
reference's structure and feel, keep RAVERS's own colours (black, bone, red), fonts (Bricolage Grotesque +
Geist, chosen Dec 2026) and words. Nothing is copied from the other app: no purple, no gradient wordmark,
no copy, no logo.

What the reference does that RAVERS should do:
- Calm black page with **outlined cards** (thin ring, no fill) and roomy padding.
- **Title case** screen titles with a small **context line** under them (city or party picker).
- **Round icon buttons** in the header (profile, settings, saved, cart) with a red dot when something is new.
- Small **red-dot labels** in spaced capitals above a card's headline ("• LIVE NOW").
- **Pill buttons**: red for the one main action, bone (white) for the secondary one.
- A **floating capsule bottom bar**.
- A **closing sign-off** at the end of long tab pages: a big three or four line headline, a one-line tagline
  and the wordmark.

## Goals

1. Every screen reads as one system with the 2b look, including staff screens (organizer, check-in, door).
2. The change lives mostly in shared tokens and components, so screens pick it up without one-off styling.
3. Each tab root (Party, Partner, Shop, Vault, Profile) gets a layout pass using the mobile UI rules:
   one thing to notice first, main action in thumb reach, real empty, loading and error states.
4. Nothing breaks: same behaviour, same navigation, all unit tests green, accessibility at least as good as 2a.

## Non-goals

- No new features, no data or backend changes, no copy rewrites beyond labels the new components need.
- No change to the door pass ticket shape (bone, cut corners) or the QR block; it must stay scannable.
- No light theme.

## Anti-goals (a failure even if it builds)

- Looking like a copy of the reference app.
- Red used as decoration. Red stays rare: one main action, LIVE dots, alert dots, the eyebrow dot.
- Text that is harder to read than today (contrast, size or truncation).
- A busier screen. 2b removes filled boxes; it must not add new ones.

## Constraints

- Jetpack Compose, minSdk 26. Tokens in `core/theme/Theme.kt` (`Rv`, `RvType`, `RvSpace`, `RvRadius`), components in
  `core/components/`. Screens must use tokens, never raw colours.
- Branch `organizer-roles` has the owner's uncommitted work: **no git commits**; work in place.
- User-facing copy: plain words, no em or en dashes, no "not X but Y" (humanizer rules).
- Touch targets ≥ 48dp, text contrast ≥ 4.5:1, every icon-only button has a TalkBack label.
- Reduced motion respected (`LocalReducedMotion`).

## Approaches considered

- A. Update shared components only. Fast, but tab pages keep their old layouts.
- B. A plus a layout pass on each tab root.
- **C. Full restyle (chosen by the owner):** new direction 2b tokens and components, every screen moved onto
  them, each tab root re-laid out, title case titles, closing sign-offs, staff screens included.

## The 2b system (decided)

### Colour
Same palette as 2a (`Rv`): Base #000, Surface 1/2/3, Bone #F5F2EA, Muted #C4BDAC, Dim #8E897D, ButtonRed
#F20002, Signal #F2051F, Signal text #FF4757, Success, Warning, hairlines. Changes:
- **Cards are outlined, not filled**: Base fill + 1dp ring `Hairline12`. Filled Surface steps stay for sheets,
  inputs, toasts, dialogs, chips and the bottom bar.
- **New tag style** (BETA, NEW, SOON): 1dp `Hairline14` ring, Caption 600 spaced capitals in Muted. Never purple.
- 60/30/10: black page, bone text, red at most ~10% of any screen.

### Type (7 sizes, 2 weights per face)
| Style | 2b | Use |
|---|---|---|
| Display XL | Bricolage 800, width 75, **Title case**, 48/1.0 | Party title on detail, big moments |
| Display L | same, 34/1.05 | Tab root titles, card hero titles |
| Display Sign-off | same, 40/1.02 | Sign-off headline only |
| Display M | same, 26/1.1 | Card headlines, empty-state titles |
| Title | Geist 600, 18/1.3 | Section heads ("Our crew"), sheet titles |
| Body | Geist 400/600, 16/1.5 | Rows, buttons |
| Label | Geist 400/600, 14/1.4 | Metadata, chips |
| Caption | Geist 600, 12/1.35; **Eyebrow** variant: 12, 600, +18% letter spacing, uppercase | Helper, tags, eyebrows |
Display styles go from uppercase to Title case everywhere except the door ticket title, which gets its own
`ticketTitle` style pinned to today's 40sp uppercase so the ticket does not change.
2a's "no eyebrow" rule is replaced by the one eyebrow style above.

### Space and radii
4-pt grid, 16 screen margin. Cards: **24 radius, 20 inner padding** (24 on hero cards). Buttons, chips,
pills: full radius. Inputs: 16. Sheets: 28 top. Dialogs: 24. Thumbs: 12. Door ticket: unchanged cut corners.
Section gap 32, block gap 48. Sign-off block: 64 above.

### Components (new or changed)
- `RvCard`: outlined default (Base + Hairline12 ring, radius 24, padding 20). `filled = true` keeps Surface 1 for
  the few places that need a fill (membership card, next-pass strip). Pressable cards scale to 0.98 on press.
- `RvEyebrow(text, dot = true)`: 6dp Signal dot + 8 gap + Eyebrow text in Signal text colour.
- `RvSectionHeader(title, action?)`: Title style, optional trailing text action in Muted; 32 above, 16 below.
- `RvRootTopBar`: title Display L Title case; optional **context line** under it (16 Venue/pin icon in Signal,
  Label Muted text, 16 Expand icon) used as the city picker on Party and the party picker on Community; trailing
  slot for up to two `RvHeaderIconButton`s and one `RvOutlinedPill`.
- `RvHeaderIconButton(icon, label, dot)`: 44 circle, 1dp Hairline12 ring, 22 icon Bone, optional 8dp Signal dot
  top-right with a 2dp black ring. 48 touch.
- `RvOutlinedPill`: 44 tall, full radius, 1dp Hairline14 ring, Label 600 Bone (the token balance uses this).
- `RvButton` variants: **Primary** red pill (ButtonRed, Ink label, 52 tall); **Secondary** bone pill (Bone fill,
  Ink label); **Outline** pill (Hairline14 ring, Bone label); Ghost and Destructive as 2a but pill shaped.
  Small = 40 tall. Disabled keeps 2a's dashed outline plus reason line.
- `RvTag(text)`: the BETA/NEW/SOON style above.
- `RvShareCard(eyebrow, headline, body, prompt, onShare)`: outlined card, eyebrow, headline in Title style
  (Geist 600, sentence case), body Label Muted, hairline divider, then prompt text + Secondary "Share" pill with Share icon.
- `RvFeatureRow(icon, title, tag?, body, onClick)`: outlined card row, 40 icon in Signal, Title + tag, Label Muted
  body, trailing chevron. (Used for entries like "Nearby", "Host a rave", "Your passes".)
- `RvSignOff(lines, tagline, showWordmark)`: Display L at 40, 3 to 4 short lines in Bone, Label Muted tagline with
  an inline red heart, RAVERS.IN wordmark. Bottom padding clears the floating bar.
- Bottom bar (`FluidTabBar`): floating capsule, Base fill at 92% + 1dp Hairline12 ring, 16 side margin, 72 tall,
  **icons only** (24), selected icon filled Bone with the waterline glow kept, unselected Dim. Labels move to
  TalkBack content descriptions. Badge and tonight-dot kept.
- Chips, segmented control, tabs, list rows, inputs, switch, sheets, dialog, toast, pickers, skeletons: keep 2a
  behaviour; switch to the 2b radii and outlined look where they sit on the page (not inside sheets).

### Tab root layouts
Each tab root: top bar → the one thing to notice first → content sections with `RvSectionHeader` →
feature rows / share card where they fit → sign-off (Party, Partner, Shop only).
- **Party**: title "Parties", context line = city picker, trailing = token pill (outlined). No alerts button:
  the app has no notifications feature, so an alerts button would open nothing. Next-pass strip,
  date segmented control, genre chips, party cards (outlined). Sign-off at the end of the list.
- **Partner**: title "Partner", trailing = profile button. Swipe / Nearby / Community switch under the bar.
  Nearby becomes an `RvFeatureRow` with a SOON tag. Community: party context line, friends card, tiles,
  discussion. Share card ("Bring your crew") above the sign-off.
- **Shop**: title "Shop", trailing = saved and cart buttons. Flagship card, sections, sign-off.
- **Vault**: title "Vault", passes and orders as today, outlined cards; empty state with a "Find a party" button.
- **Profile**: title "Profile", trailing = settings button. Membership card, stats, feature rows
  (Your passes, Host a rave, DJ apply), settings groups as outlined card lists.
- Pushed screens (party detail, checkout, product, chat, organizer, settings): pushed top bar unchanged in
  structure, content cards outlined, buttons pill shaped, section heads and eyebrows from 2b.

### Copy the owner should review
Sign-off lines and share card text are RAVERS's own, written in Task 2 and listed in the handover message
for the owner to change. Draft: "Find your night. / Find your people. / Dance till sunrise." Tagline:
"Made in India for the love of techno." Share card: eyebrow "RAVERS.IN", headline "Bring your crew",
body "Parties are better with your people.", prompt "Know someone who should be here?".

## Calls made after the builder check (the owner can change any)
1. Door ticket title keeps 40sp uppercase via its own `ticketTitle` style; sign-off uses its own 40sp style.
2. Bottom bar: five new **filled** tab icons drawn in the existing `RvIcons` path style for the selected state;
   selected icon is Bone, unselected Dim stroke. The waterline glow keeps its brief red flash on switch only.
3. New stroke icons in the same style as needed: Settings, Cart (bag), Heart (the Save path), Bell is not needed.
   Partner's profile button reuses the Profile tab icon.
4. `RvRootTopBar` loses `onTitleClick` and `tokenBalance`; every caller moves to `contextLine` and a trailing
   `RvOutlinedPill`. Shop, Vault and Profile have no context line.
5. Card rule: cards that sit on the page are outlined; cards inside sheets, dialogs or any filled surface stay
   filled (Surface 2). Membership card and next-pass strip stay filled.
6. Party, product and order cards get the 24 radius and Hairline12 ring on their frame. Pass tickets and the QR
   block are unchanged.
7. Navigation for "Find a party" and similar uses existing tab-switch callbacks; adding one where a screen lacks
   it is allowed (wiring only, no new behaviour).
8. Bottom clearance for the floating bar is set once in RootView (a shared content inset), not per screen.

## Skills each task must use
- All UI tasks: `mobile-app-ui-design`, `android-design-guidelines`, `emil-design-eng`, `compose-animations`,
  `jetpack-compose-performance`, `better-typography`.
- Copy: `design:ux-copy`, `humanizer:humanizer`.
- Per-screen review after building: `impeccable` (critique) and `design:accessibility-review`.
- Final whole-app check: `design-audit`.

## Verification
- `./gradlew :app:testDebugUnitTest :app:assembleDebug` green after each task.
- Compose `@Preview`s for every new component (dark), so they can be checked without a device.
- Emulator screenshots of each tab root and the main pushed screens, before and after, once the owner signs
  the emulator in. Until then, the APK goes to the owner for a side-by-side check.

## Left to the builder
Exact Compose structure, file splits inside `core/components/`, preview content, migration order of call
sites, and any token additions needed beyond those above (reported in each task report).
