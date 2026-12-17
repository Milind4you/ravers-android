# RAVERS app design, direction 3: show the features

Builds on `design-system-2b.md` (Dec 2026). Same colours, fonts, radii and components. What changes is
where things sit and how loud they are, so the features only RAVERS has are seen in the first seconds:
the group pass (one QR admits your crew), Rave Tokens (pay at any RAVERS bar), the Community and Rides
for each party, the party partner swipe, and the 3D venue.

Chosen from three mockup directions (A promise cards, B feature rail, C context first) as a mix.

## Rules

1. Each tab root goes: top bar, the tab's signature feature, content, sign-off where 2b had one.
   - Party: the next pass with "Pay at the bar" (C) when you hold one; otherwise the group pass promise card (A).
   - Partner: Swipe and Community. Opens on Community when you hold an upcoming pass, else Swipe. Promise card for your party's Community, then a visible Rides entry (A),
     ride offers tagged inside the feed (C).
   - Vault: Passes first, then Rave Tokens, Cart, Orders. A Rave Tokens hero card with the amount left and
     "Pay at the bar" (A).
   - Profile: "Make the night" (Host a rave, DJ apply) above Upcoming.
   - Shop: unchanged in structure.
2. A feature promise is said once per screen, where it applies. A tag that would be on every card is noise:
   every party has a 3D venue, Community and Rides, so those are said on the party page, not on feed cards.
3. Red stays for the one primary action per screen, the eyebrow dot, LIVE and errors. Feature icons in
   promise cards and feature rows may use Signal, as 2b feature rows do.
4. Copy: plain words, no dashes, Rave Tokens rules from `RaveTokens.kt` ("left", "load", never ₹ beside tokens).

## New components (`core/components/Features.kt`)

- `RvPromiseCard(eyebrow, headline, body?, entranceIndex, onClick?, content?)`: outlined card, hero padding 24,
  red-dot eyebrow, Display M headline (heading for TalkBack), Label Muted body, optional slot. Rises in.
- `RvFeatureTag(icon, text)`: outlined pill, 14 icon and Caption 600 text in Muted, sentence case. Not a button.
- `Modifier.rvEntrance(index, play, rise)`: rise and fade on first show, 60 ms stagger, max 6 steps.
- `rememberCountUp(target)`: a number counts up from 0 over 600 ms on first show (token amounts).

## Bottom bar

Icons with an 11sp label under each (Bone and SemiBold when selected, Dim otherwise, colour animates 300 ms).
Capsule 80 tall (was 72). Labels are visual only; TalkBack still hears one sentence per tab.

## Motion

All motion goes through `RvMotion` or checks `LocalReducedMotion`; with reduced motion everything is shown
in its final state at once.
- Entrance: promise and hero cards rise 20dp and fade in, staggered.
- Count-up: token amounts.
- Venue thumbnail on the party page: plan outlines draw in once.
- Press: existing `pressable` scale.
- Bar: existing waterline, plus the label colour change.

## Lime accent (added 18 Dec 2026)

- `Rv.Lime` #D1F621, taken from ravers.in. One meaning only: now and soon. "Tonight" and "Tomorrow"
  labels (next-pass card, party page date row), and the breathing `RvLiveDot` beside "Tonight".
- Never a button fill, never a selection fill. Red stays the brand accent; bone marks selection.

## Details borrowed from ravers.in

- Party page facts: date, time and place as ruled rows with a leading icon (`FactRow`).
- Lineup: ruled rows, time in mono, artist in Display M; the headline set in Bone with
  "Headline set", the others Muted.
- Held pass: tier name in Display M and a round tilted stamp ("3 entries / 13 Nov").

## Motion (added 18 Dec 2026)

- `rvStampIn`: the pass stamp lands once like an ink stamp (scale 1.35 to 1, spring).
- `RvLiveDot`: Lime dot breathing at 1.4 s, still under reduced motion.
- `RvSegmented`: the selected pill slides to the chosen segment (spring, no bounce).
- Tab bar: one shared pop for every tab, no per-tab scenes.
- All of these respect `LocalReducedMotion`.

## Large fonts

- Paired buttons stack once the font scale passes 1.15.
- Eyebrows can wrap to two lines.
