# RAVERS.IN app design system, direction 2b

Replaces `design-system-2a.md` (Dec 2026). Spec: `docs/superpowers/specs/2026-12-16-app-restyle-2b-design.md`.
Always dark. Cards are outlined, not filled. Display text is Title case. Rounded everywhere except the door pass.
Tokens live in `core/theme/Theme.kt` (`Rv`, `RvType`, `RvSpace`, `RvRadius`).

## Colour

Same palette as 2a (`Rv`): Base #000, Surface 1 #0C0D10, Surface 2 #121317, Surface 3 #1A1B21, Bone #F5F2EA,
Muted #C4BDAC, Dim #8E897D, Button red #F20002, Signal #F2051F, Signal text #FF4757, Success, Warning, hairlines.
Changes:
- Cards on the page are outlined: Base fill plus a 1dp `Hairline12` ring. Filled Surface steps stay for sheets,
  inputs, toasts, dialogs, chips and the bottom bar. Cards inside sheets, dialogs or other filled surfaces stay filled.
- Tag style (BETA, NEW, SOON): 1dp `Hairline14` ring, Caption 600 spaced capitals in Muted. Never purple.
- 60/30/10: black page, bone text, red at most about 10% of a screen.
- Red is only for: the one primary action, LIVE dots, notification dots, the eyebrow dot, destructive text, errors.
  Never for selection.

## Type: 7 sizes, 2 weights per face

| Style (`RvType`) | Face | Size / line | Use |
|---|---|---|---|
| `displayXL` | Bricolage 800, width 75, Title case | 48 / 48 | Party title on detail, big moments |
| `displayL` (alias `screenTitle`) | same | 34 / 35.7 | Tab root titles, card hero titles |
| `displaySignOff` | same | 40 / 40.8 | Sign-off headline only |
| `displayM` | same | 26 / 28.6 | Card headlines, empty-state titles |
| `title` | Geist 600 | 18 / 1.3 | Section heads, sheet titles |
| `body` | Geist 400/600 | 16 / 1.5 | Rows, buttons |
| `label` | Geist 400/600 | 14 / 1.4 | Metadata, chips |
| `caption` | Geist 400/600 | 12 / 1.35 | Helper text, tags |
| `eyebrow` | Geist 600, +18% tracking | 12 / 16.2 | Eyebrow line; caller writes uppercase |
| `ticketTitle` | Bricolage 800, width 75 | 40 / 42 | Door ticket title and display cells, uppercase by caller |
| `ticketAdmits` | same | 30 / 31.5 | Door ticket "Admits 3", uppercase by caller |

Display styles are Title case everywhere except the door ticket (`ticketTitle`, `ticketAdmits`), which keep
their 2a size and uppercase so the pass does not change. `RvFont.display` snaps to 26 / 34 / 40 / 48.
2a's "no eyebrow" rule is replaced by the one eyebrow style. Tabular figures for every number.

## Space (4-pt grid, 16 screen margin)

`cardInner` 20 (hero cards `cardHero` 24), `section` 32, `block` 48, `signOffTop` 64, touch 48.
Existing steps (`xs` 4 ... `xxxl` 48, `gutter` 16) are unchanged.

## Radii (`RvRadius`)

Cards 24 (`card`, `shapeCard`), sheets 28 top (`sheet`, `shapeSheet`, `shapeSheetTop`), dialogs 24, inputs 16
(`control`), thumbs 12, skeleton 8, buttons, chips and pills full (`pill`, `shapePill`). Door ticket keeps cut corners
(`ticketS`, `ticketL`).

## Components

- `RvCard`: outlined default (Base + Hairline12 ring, radius 24, padding 20). `filled = true` keeps Surface 1 for the
  membership card and next-pass strip. Pressable cards scale to 0.98 on press (static under reduced motion).
- `RvEyebrow(text, dot = true)`: 6dp Signal dot, 8 gap, eyebrow text in Signal text colour.
- `RvSectionHeader(title, action?)`: Title style, optional trailing text action in Muted; 32 above, 16 below.
- `RvRootTopBar`: Display L Title case title; optional context line under it (16 pin icon in Signal, Label Muted
  text, 16 Expand icon); trailing slot for up to two `RvHeaderIconButton`s and one `RvOutlinedPill`.
- Planner button (`PlannerHost`): the logo in 3D red lacquer (`LogoMark3d`) in a 44 circle, always far right on Party, Shop and
  Vault (`RvRootTopBar(plannerSlot = true)`). It is the logo, so it stays red beside a screen's one red action. No glow in the button; the open panel has a soft red light behind the logo.
- `RvHeaderIconButton(icon, label, dot)`: 44 circle, 1dp Hairline12 ring, 22 icon Bone, optional 8dp Signal dot
  with a 2dp black ring. 48 touch.
- `RvOutlinedPill`: 44 tall, full radius, 1dp Hairline14 ring, Label 600 Bone (token balance).
- `RvButton`: Primary red pill (52 tall, Ink label); Secondary bone pill; Outline pill (Hairline14 ring);
  Ghost and Destructive as 2a but pill shaped. Small is 40 tall. Disabled keeps 2a's dashed outline plus reason line.
- `RvTag(text)`: the BETA / NEW / SOON style.
- `RvShareCard(eyebrow, headline, body, prompt, onShare)`: outlined card, eyebrow, Title headline, Label Muted
  body, hairline divider, prompt text and a Secondary "Share" pill.
- `RvFeatureRow(icon, title, tag?, body, onClick)`: outlined card row, 40 icon in Signal, Title plus tag, Label
  Muted body, trailing chevron.
- `RvSignOff(lines, tagline, showWordmark)`: `displaySignOff`, 3 to 4 short Bone lines, Label Muted tagline with a
  red heart, RAVERS.IN wordmark. Bottom padding clears the floating bar.
- Party deck (`PartyDeck`, 19 Dec 2026): opens the Party tab. One card per upcoming party you hold a pass for, soonest
  first, then feature cards (planner, carpools, Partner, group pass). Slides on every 3.5 s and loops; a swipe goes either
  way. Waits while held, with TalkBack on or animations off. 6dp dots under it, the current one a 16dp Bone pill.
- Bottom bar (`FluidTabBar`): floating capsule, Base at 92% plus 1dp Hairline12 ring, 16 side margin, 72 tall,
  icons only (24), selected filled Red on the water drop, unselected Dim. Labels become TalkBack
  descriptions ("Party" (Vault adds its cart count, "Vault, 3 items"); position, role and selected state come from the selectable group). Badge and tonight dot kept.
- Chips, segmented control, tabs, rows, inputs, switch, sheets, dialog, toast, pickers, skeletons keep 2a
  behaviour, with 2b radii and the outlined look where they sit on the page.

## Tab root layout

Top bar, the one thing to notice first, content sections with `RvSectionHeader`, feature rows or share card where
they fit, then a sign-off (Party, Partner, Shop only). Scrolling roots pad their end by the floating bar's inset
(`LocalTabBarInset`), set once in RootView.
- Party: "Parties", context line = city picker, trailing = token pill. Next-pass strip, date segments, genre chips,
  outlined party cards, sign-off.
- Partner: "Partner", trailing = profile button. Swipe / Nearby / Community switch. Nearby is a feature row with a
  SOON tag. Share card above the sign-off.
- Shop: "Shop", trailing = saved and cart buttons. Flagship card, sections, sign-off.
- Vault: "Vault", outlined cards, empty state with a "Find a party" button.
- Profile: "Profile", trailing = settings button. Membership card, stats, feature rows, settings as outlined lists.
- Pushed screens keep the 2a pushed top bar.

## The eight builder-check calls

1. Door ticket title keeps 40sp uppercase via `ticketTitle`; sign-off uses `displaySignOff`.
2. Bottom bar uses five new filled icons for the selected state, drawn in the `RvIcons` path style; unselected is
   Dim stroke. The selected icon is Red from the tap and stays Red (19 Dec 2026), and
   each icon plays its own short movement when tapped. The movement starts once the new section is built, so it
   runs in one go.
   The bar slides away on any opened screen (party, product, Pay, settings) and returns on the tab's first screen.
3. New stroke icons as needed: Settings, Cart (bag), Heart (the Save path). No Bell. Partner's profile button
   reuses the Profile tab icon.
4. `RvRootTopBar` loses `onTitleClick` and `tokenBalance`; callers use `contextLine` and a trailing `RvOutlinedPill`.
   Shop, Vault and Profile have no context line.
5. Cards on the page are outlined; cards inside sheets, dialogs or filled surfaces stay filled (Surface 2).
   Membership card and next-pass strip stay filled.
6. Party, product and order cards get radius 24 and a Hairline12 ring. Pass tickets and the QR block are unchanged.
7. "Find a party" and similar use existing tab-switch callbacks; adding one where a screen lacks it is allowed.
8. Bottom clearance for the floating bar is set once in RootView (a shared content inset), not per screen.

## Unchanged from 2a

Colour roles, motion (micro 150 ms, state 300 ms, ease-out cubic(0.16, 1, 0.3, 1)), icons (outline, 1.75 stroke),
chips, segmented control, tabs, list rows, switch, inputs, sheets, dialog, toast, pickers, QR block, door pass.
