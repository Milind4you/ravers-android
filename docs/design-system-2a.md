Superseded by design-system-2b.md (Dec 2026).

# RAVERS.IN app design system, direction 2a

Source: Claude Design project "RAVERS App System" + "RAVERS App Directions" (direction 2a), exported
13 Dec 2026 to `../design-import/`. Rendered references: `feed.png`, `detail.png`, `doorqr.png`,
`sys0.png`–`sys5.png` in the scratch design folder given in each task.

Rounded everywhere except the door pass. Always dark. One red thing per screen. No drop shadows.

## Colour (`Rv` in core/theme/Theme.kt)

| Role | Value | Use |
|---|---|---|
| Base | #000000 | Page background |
| Surface 1 | #0C0D10 (`Surface0`) | Bars, sheets, selected rows, inputs, nav |
| Surface 2 | #121317 (`Surface`) | Chips, tiles, image mattes, dialogs |
| Surface 3 | #1A1B21 (`Surface2`) | Active indicator, secondary buttons, toasts |
| Pressed secondary | #2C2D32 | Secondary button pressed |
| Bone | #F5F2EA (`Text`) | Primary text, selected chips, QR ground, ticket |
| Muted | #C4BDAC | Secondary text, venue lines, inactive chip labels |
| Dim | #8E897D | Tertiary text, captions, inactive nav |
| Button red | #F20002 (`ButtonRed`) | Fill of every red button; text and outline of destructive buttons. Label on it is INK #000 (4.8:1), never bone |
| Signal | #F2051F (`Red`) | LIVE dots, venue zones and saved zone colours (data), not buttons |
| Signal deep | #A6050D | Primary pressed (label flips to bone, 7.1:1), red bloom core |
| Signal text | #FF4757 | Red text on dark: errors, destructive |
| Success | #3DDC97 | Door ADMIT, tokens loaded |
| Warning | #FFB020 | Low stock, input warnings, offline |
| Ink | #000000 | Text on bone (ticket, QR, selected chip) |
| Ink 2 | #3D3A33 | Secondary text on bone |
| Hairline | white 7% · 8% · 9% · 10% · 12% · 14% | Separators 7–8%, card rings 8–10%, inputs 12%, chip outline 14% |
| State layer | bone 12% | Pressed overlay for ghost/chips/rows |
| Scrim | black 72% | Behind sheets and dialogs |

Red never marks selection (chips, tabs, nav, segmented use bone/surface). Red bloom: radial
RedDeep at 55% → 0, ~540×430dp, top-left of the Party feed only, and top-right inside the
membership card.

## Type: seven sizes only

| Style | Face | Size / line height | Use |
|---|---|---|---|
| Display XL | Bricolage width 75, 800, uppercase, −2.5% | 54 / 1.02 | Party title on detail, big moments |
| Display L | same | 40 / 1.05 | Screen titles, door ticket title, moments ("It's a match") |
| Display M | same, −2% | 30 / 1.05 | Card titles, empty-state titles, "Admits 3" |
| Title | Geist 600 | 18 / 1.3 | Section heads, sheet and dialog titles, pushed top bar title |
| Body | Geist 400–600 | 16 / 1.5 | Rows, buttons (600), body |
| Label | Geist 400–600 | 14 / 1.4 | Chips, metadata, secondary lines |
| Caption | Geist 400–600 | 12 / 1.35 | Nav labels, helper text, "from", "40 left" |
| Mono | Geist Mono (`RvType.code` / `codeS`); numbers elsewhere use Geist with tabular figures (`RvType.mono` / `monoS`) | Label or Caption size | Codes, IDs, countdowns only |

Tabular figures for every number. No zero padding ("3 saved", not "03 SAVED"). Sentence case for
everything except Display styles: no wide-tracked uppercase labels, no kicker/eyebrow lines above
titles, no "// SECTION" labels.

## Space: 4-pt

4 icon→label · 8 chip gaps · 12 card inner · **16 screen margin** · 24 section gap · 32 block gap ·
48 touch target. Body copy max ~34ch where it is a paragraph.

## Radii

8 skeleton lines · 12 thumbs, segments, icon tiles · 16 buttons, inputs, rows, small cards ·
20 poster cards, membership card · 24 sheets (top), dialogs, date picker · full chips, avatars, pills ·
**Chamfer (cut corner) 12–16 for the pass ticket only.**

## Elevation

By surface step only: base #000 → 1 #0C0D10 → 2 #121317 → 3 #1A1B21. Rings are inset hairlines.

## Icons

Outline, 1.75 stroke, round caps and joins, 24 grid. 16 beside 12–14 text, 20 beside 16 text, 22–24
in bars and nav. SVG paths (24 viewBox):
- Party (ticket) `M4 7h16v3a2 2 0 0 0 0 4v3H4v-3a2 2 0 0 0 0-4z`
- Partner `M4 12a5 5 0 1 0 10 0a5 5 0 1 0 -10 0M10 12a5 5 0 1 0 10 0a5 5 0 1 0 -10 0`
- Shop `M5 8h14l-1 12H6zM9 8V6a3 3 0 0 1 6 0v2`
- Vault `M3 8a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2zM15 12.5h3`
- Profile `M8 9a4 4 0 1 0 8 0a4 4 0 1 0 -8 0M4.5 20c1.5-3.6 4.3-5 7.5-5s6 1.4 7.5 5`
- Search `M5 11a6 6 0 1 0 12 0a6 6 0 1 0 -12 0M20 20l-4.5-4.5` · Back `M15 5l-7 7 7 7` · Close `M6 6l12 12M18 6L6 18`
- Expand `M6 9l6 6 6-6` · Chevron right `M9 5l7 7-7 7` · Share `M12 15V4M7.5 8.5L12 4l4.5 4.5M5 13v7h14v-7`
- Save `M12 20s-7-4.5-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.5-7 10-7 10z`
- QR `M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2v2h-2zM18 18h2v2h-2zM18 14h2M14 20h2`
- Brightness `M8 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0M12 2v2M12 20v2M2 12h2M20 12h2M5 5l1.5 1.5M17.5 17.5L19 19M5 19l1.5-1.5M17.5 6.5L19 5`
- Done `M5 12l5 5 9-10` · Add `M12 5v14M5 12h14` · Remove `M5 12h14`
- Venue `M12 21s-6-5.5-6-11a6 6 0 0 1 12 0c0 5.5-6 11-6 11zM10 10a2 2 0 1 0 4 0a2 2 0 1 0 -4 0`
- Info `M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0M12 11v5M12 8h.01` · Warning `M12 4l9 16H3zM12 10v4M12 17h.01`
- Offline `M3 3l18 18M8.5 16.5a5 5 0 0 1 7 0M5 13a10 10 0 0 1 5-2.7M12 20h.01`
- Date `M4 6h16v14H4zM4 10h16M8 3v4M16 3v4` · Time `M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0M12 7v5l3 2`
- Filter `M4 6h16M7 12h10M10 18h4` · Send nearby `M4 12l16-8-6 16-2-6z`

Every icon-only button has a TalkBack label naming the object ("Close pass", "Save Void Frequency").

## Components

**Buttons**: 52 tall, radius 16, label Body 600, 16 horizontal padding, 48+ touch.
- Primary: Signal fill, Ink label. Pressed: Signal deep fill, Bone label.
- Secondary: Surface 3 fill, 10% hairline ring, Bone label. Pressed: #2C2D32, 14% ring.
- Ghost: transparent, Bone label. Pressed: bone 12% fill.
- Destructive: transparent, Signal text label, 1dp ring Signal text at 45%. Pressed: Signal text 14% fill, 60% ring.
- Focused (keyboard/D-pad): 2dp black gap + 2dp bone ring outside.
- Disabled: transparent, 1.5dp dashed bone 22% outline, Dim label, and a reason line under it
  (Info icon 14 + Caption Muted, e.g. "Pick a pass tier first"). Never a grey fill.
- Loading: 16dp spinner (2dp stroke) + "Paying…" label; keeps its fill.
- Small (empty/error/dialog): 44 tall, radius 14, Label 600.

**Chips**: 36 visible, 48 touch, full radius, Label 14. Selected: Bone fill, Ink 600 text (optional
16 check icon). Default: 14% hairline ring, Muted text. Pressed: bone 12% fill. Dropdown chip ends
with a 16 expand icon. Never red. Horizontally scrolling rows fade to black at the trailing edge (64dp).

**Segmented control** (2–3 filters on one set of content): Surface 1, 4dp padding, radius 16, 7% ring.
Segments 40 tall, Label 14 Muted; selected Surface 3, radius 12, 10% ring, Bone 600.

**Tabs** (sections of one page): 48 tall, equal width, Label 14; selected Bone 600 with a 2dp bone
bottom indicator; others Dim; 8% hairline under the row.

**List row**: min 64, 40dp icon tile (radius 12, Surface 2, 20 icon), gap 14, title Body 16,
subtitle Caption Dim, trailing 20 chevron Dim or a switch; 7% hairline between rows. Destructive
row: Signal text title and icon.

**Switch**: 52×32. On: Bone track, 24 black thumb. Off: 2dp Dim outline track, 16 Dim thumb.

**Inputs**: label above (Label 500 Muted), field 52 tall radius 16 Surface 1, 12% ring, Body text;
focused 2dp Bone ring; error 2dp Signal text ring + helper in Signal text; warning 2dp Warning ring +
helper in Warning; disabled transparent with 7% ring and Dim text; helper Caption Dim below. Right
keyboard type per field.

**Top bar, tab root**: left: screen title in Display L (on Party it is the city picker, with a 24
Expand icon in Muted); right: token pill (40 tall, full radius, Surface 2, 9% ring, 24 circle Surface 3
with "RT" Caption-bold Muted, balance Label 600 tabular). Min height 48, 16 margins.
**Top bar, pushed**: 48 back, Title centred, at most one 48 action.

**Bottom navigation**: Surface 1, 8% top hairline, 64dp + gesture inset, 5 equal items, icon 22,
label Caption always visible. Active: 56×32 radius-16 Surface 3 indicator behind the icon, Bone
label 600. Inactive: Dim. Vault shows a small dot when a pass is tonight. Order:
**Party · Partner · Shop · Vault · Profile** ("Home" is renamed "Shop").

**Cards** (no coloured stripes, no stat blocks: image, title, the one fact you need)
- Party: image 168–196 tall, radius 20, Surface 2 fallback; date pill top-left (28 tall, black 65%,
  Caption 600); save button top-right (48 touch, 36 circle black 60%, 18 Save icon). Below, 12 top /
  4 side padding: title Display M, venue Label Muted, "Techno · NULLPOINT, Kaal" Label Dim; right
  column "from" Caption Dim over price Body 600 tabular.
- Pass (Vault list): Bone fill, cut corners 12, Ink text; left: Caption 600 Ink 2 date, Display M title,
  Label Ink 2 "Front Pit · admits 3"; right 96 wide QR column with a 1.5dp dashed Ink 25% divider.
- Product: 4:5 image radius 16; name Label 600; price Label Muted; stock pill bottom-left (24 tall,
  black 70%, Caption) e.g. "Only M left".
- Order: Surface 1, radius 16, 8% ring, 14 padding; 56×70 thumb radius 12; title Body 600
  ("Bassline Tech Hoodie · L"), status Label Muted ("On the way · arrives Tue 1 Dec"), order id Mono
  Caption Dim; under it a 3-segment progress (3dp, Bone done / bone 20% to do) with Caption Dim
  labels Packed · Shipped · Delivered.
- Membership (Profile): Surface 1, radius 20, 10% ring, 18 padding, red bloom top-right; wordmark
  14 tall + "No. 004471" Mono Caption Muted; 56 avatar (Surface 3, initials Display Narrow 22 Muted);
  name Display M; "Bengaluru · member since Mar 2025" Label Muted; genre chips 28 tall Surface 3
  Caption; stats line Label Muted "14 nights · 3 cities · 2 drops".
- Next pass strip (Party feed): Surface 1, radius 18, 8% ring, 10 padding; 44 thumb radius 12;
  Caption Dim "Your next pass · Sat, 9 PM" over Body 600 "VOID FREQUENCY · Admits 3" (ellipsis);
  trailing "Show QR" pill (40 tall, Surface 3, 18 QR icon, Label 600).

**Bottom sheet**: Surface 1, top radius 24, 1dp top highlight 9%, 36×4 handle bone 30%, Title, rows
48 tall (selected Bone 600 + Done icon, others Muted). Scrim black 72%.

**Dialog**: Surface 2, radius 24, 9% ring, 24 padding, Title, body Label Muted 1.5; actions right
aligned: safe text button first (left), consequence button (destructive outline) right. State the
consequence in money and time.

**Toast**: Surface 3, radius 16, 20 icon in meaning colour + Label text + optional text action
("View", "Retry"). Above the nav, 4 s, swipe to dismiss. Icon colour plus words, never colour alone.

**Date picker**: Surface 2, radius 24, 18 padding; month Body 600 + 40 prev/next; weekday Caption Dim;
days 36 tall full radius Label tabular; today ringed 1dp Bone; chosen Bone fill Ink 600; past Dim.
**Time picker**: hour/minute boxes 72×64 radius 14 (active Surface 3 + 2dp Bone ring, other Surface 2),
30sp numbers; AM/PM column 52×32 cells, selected Bone fill Ink. Replaces raw "YYYY-MM-DD HH:MM" text.

**QR block**: Bone fill, radius 16, 16 padding, QR square (black on bone, 4-module quiet zone,
≥280dp wide), then "Admits 3" Display M + pass id Mono Caption Ink 2. Opening a QR sets brightness
to max and keeps the screen on; rendered from the stored pass so it works offline.

**Empty state**: Display M title, Label Muted body (≤34ch), small Secondary button ("Find a party").
**Error state**: 20 icon in Signal text + Body 600 title ("Couldn't load parties") + Label Muted body
("The signal dropped. Your filters are kept.") + small Secondary "Try again".
**Skeleton**: same shapes as the loaded card (Surface 2 blocks, Surface 1 for small lines, radius 8/20),
slow shimmer, static under reduced motion.

## Motion

Micro 150ms, state 300ms, ease-out cubic(0.16, 1, 0.30, 1). Reduced motion: no shimmer, instant state
changes. Press feedback on everything tappable.

## Hero screens (pixel references: feed.png, detail.png, doorqr.png, 412×915)

**Party feed** (tab root): red bloom top-left · top bar (city picker Display L + Expand, token pill) ·
next-pass strip (16 margins, 10 top) · segmented Today / Tomorrow / This weekend (16 top) ·
genre chips row All, Techno, House, Bass, Psytrance, Hard techno (12 top, trailing fade) ·
section head "Playing this weekend" Body 600 + "See all" Label Muted (22 top) · DJ rail of 60dp
monogram circles (Surface 2, 10% ring, initials Narrow 20 Muted; name Caption Muted ellipsized) ·
party cards (24 between) · bottom nav.

**Party detail**: hero image 250 tall with gradient (black 60% → 0 at 35%, 0 at 60% → black) ·
48 back (40 circle black 60%) left and share right · title Display XL pulled up 18dp over the image ·
meta Label Muted "Sat 28 Nov · 9 PM – 5 AM · Warehouse 7, Peenya" · tabs Night / Venue / Passes /
Group · Night tab = lineup: 68dp time column (Label Muted tabular) + set cards (Surface 1, radius 16,
8% ring, 12 padding, 32 initials circle Surface 3, name Body 600, note Label Dim "Peak time · until
2:30 AM", height proportional to set length) and a closing line "5:00 AM · lights up" · sticky
bottom sheet (Surface 1, top radius 24): "Choose a pass" Body 600 + "One QR admits your group"
Caption Dim, horizontal tier tiles 150×86 radius 16 (Surface 2 + 8% ring; selected Surface 3 +
1.5dp Bone ring; name Label 600, price Body 700 tabular, "40 left" Caption Dim), then the Primary
button "Get Front Pit · ₹1,399" with 16 margins.

**Door QR** (full-screen pass): Close (48) left, "Pass 1 of 2" Label Muted + 6dp dots right ·
ticket: Bone, cut corners 16, 24 side margins, 16 top: title Display L Ink, meta Label Ink 2
"Sat 28 Nov · Doors 9 PM · Warehouse 7"; tear line (1.5dp dashed Ink 25%) with two 22dp black
punch-outs at the edges; QR full width with 22 padding; footer of three cells split by Ink 14%
hairlines: Admits (Caption 600 Ink 2 over Display "3" 44), Tier, Entry (Body 600) · chips
"Brightness at max" and "Works offline" (36 tall, Surface 2, 16 icon, Label Muted) · help text
Label Muted "Show this at the door. It scans once and lets all three of you in. Pass ID" + Mono id.
Swipe between passes. Max brightness + keep screen on while open.
