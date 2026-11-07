# RAVERS.IN design system: "Chrome Noir Signal"

The Android app's visual language. Everything below lives in `app/src/main/java/com/ravers/app/core/`.

## Direction

Three directions were considered:

1. **Chrome Noir Signal**: evolve the current identity. **Picked.**
2. **Warehouse Brutalist**: square, condensed type, hazard-coloured blocks. It's strong, but too harsh for shopping and dating flows.
3. **Strobe/Acid**: neon glow and heavy motion. It fights the brand and costs frame rate.

The picked direction keeps a few brutalist accents: mono readouts, red tick marks, a ticket perforation and small radii.

**Principles**
- **One accent.** Signal red (`Rv.Red`) is the only saturated colour. It marks action, selection and live state, and nothing decorative.
- **Readouts.** Dates, prices, codes, counts and eyebrows are set in Space Mono, uppercase and tracked. This is the brand's voice.
- **Display.** Headlines are Syne ExtraBold, uppercase and tightly tracked.
- **Calm motion.** It confirms what happened and never performs for its own sake. It always respects reduced motion.
- **Darkness is the canvas.** Surfaces step up in small increments, separated by hairlines instead of shadows.

## Tokens: `core/theme/Theme.kt`

### Colour (`Rv`)

| Token | Value | Use |
|---|---|---|
| `Background` | #060607 | app canvas |
| `Surface0` | #0C0D10 | sunken wells, segmented tracks |
| `Surface` | #121317 | cards, sheets |
| `Surface2` | #1A1B21 | raised rows, secondary buttons, toasts |
| `Overlay` | white 6% | ghost controls over imagery |
| `Glass` | #0B0B0E @78% | frosted bars (and their no-blur fallback) |
| `Hairline` / `Border` / `BorderStrong` | white 7% / 12% / 22% | dividers, outlines |
| `Red` / `RedDeep` / `RedTint` | #F2051F / #A6050D / red 14% | **fills only**: action, gradient end, selected fills, strokes, dots, icons |
| `RedText` | #FF4757 | **red text** (≈6:1 on Background): red eyebrows, `TextAction`, error and status copy, selected tab label |
| `OnRed` | white | text on red |
| `Text` / `TextMuted` / `TextDim` | #F5F2EA / #C4BDAC / #8E897D | primary, secondary, tertiary text (all ≥4.5:1 on Background) |
| `Success` / `Warning` | #3DDC97 / #FFB020 | status only |
| `Scrim` | black 62% | modal scrim |

**Red rule:** `Rv.Red` is for fills, strokes and glyphs; it is about 4.1:1 on Background and fails at 11sp. Any red *text* uses `Rv.RedText`. Text *on* a red fill stays `OnRed`.

**Gradients** (`RvGradient`):
- `redCTA` for primary buttons.
- `imageScrim` for text over photos.
- `fallback` when an image is missing.
- `background` for the wash.

### Type (`RvType`)

| Style | Font | Size/line | Use |
|---|---|---|---|
| `displayXL` / `displayL` / `displayM` / `displayS` | Syne 800 (S: 700) | 44 / 34 / 26 / 20 | UPPERCASE heroes, tab titles, card titles, dialog titles |
| `titleL` / `titleM` / `titleS` | Hanken Grotesk 700/700/600 | 20 / 17 / 15 | screen and section titles, list primary text |
| `body` / `bodyS` | Hanken 400 | 15 / 13 | reading text |
| `label` | Hanken 600 | 13 | chips, small controls |
| `button` | Hanken 700 | 16 | buttons |
| `eyebrow` | Space Mono Bold, tracked 0.16em | 11 | UPPERCASE section labels |
| `mono` / `monoS` | Space Mono 400 / 700 | 13 / 11 | codes, timestamps, tags |
| `price` | Space Mono Bold | 15 | prices (always via `Price`) |
| `readoutL` / `readoutM` | Space Mono Bold | 28 / 20 | numeric readouts: profile stats, day numbers. Plain numbers, never zero-padded. |

- The minimum text size is 11sp.
- `RvFont.system(size, weight, mono)` still exists and maps onto the brand fonts: mono goes to Space Mono, ExtraBold/Black at 20sp or larger goes to Syne, and everything else goes to Hanken. New code uses `RvType`.

### Space and shape

- **`RvSpace`** (dp): xxs 2 · xs 4 · s 8 · m 12 · l 16 · xl 24 · xxl 32 · xxxl 48.
  - `gutter` = 18 is the screen edge inset everywhere.
  - `touch` = 48 is the minimum hit target.
- **`RvRadius`**:
  - xs 4: tags inside cards.
  - s 10: inputs, banners, small tiles.
  - m 16: buttons, cards, product images.
  - l 24: event posters, dialogs, sheets.
  - `pill`: chips and badges only.

### Motion (`RvMotion`, `LocalReducedMotion`)

- **Durations:** `FAST` 120, `BASE` 220, `SLOW` 360 ms.
- **Easings:** `Emphasized` (default), `EmphasizedDecelerate` (entering) and `EmphasizedAccelerate` (leaving).
- **Specs:** always build them with `RvMotion.tween(...)` and `RvMotion.spring(...)` in composables, or `tweenSpec(reduced, …)` and `springSpec(reduced, …)` inside coroutines. These return `snap()` when the system animator scale is 0.
- **Infinite animations:** loaders, shimmer and the signal background must check `LocalReducedMotion.current` and hold still.
- **Performance:** animate on the graphics layer (`graphicsLayer {}`) or in the draw phase. Never animate layout sizes in lists.

## Components: `core/components/`

### Interaction

| API | Notes |
|---|---|
| `Modifier.pressable(enabled, role = Button, onClickLabel, pressedScale = 0.97f, onClick)` | The only tap behaviour: no ripple, press scale and dim, and an accessibility role. |
| `Modifier.plainClick` | The legacy alias. |
| `rememberHaptics()` → `.tick()` / `.confirm()` / `.reject()` | tick: selections and thresholds. confirm: success (add to Vault, booking, match). reject: failure. |

### Buttons

| API | Notes |
|---|---|
| `RvButton(title, onClick, modifier, variant, enabled, loading, leadingSymbol, height = 56.dp)` | Variants: `Primary` (red gradient), `Secondary` (Surface2), `Ghost` (outline), `Destructive` (red outline). While `loading` is true it shows the waveform and **blocks taps**; set it the moment work starts, before launching the coroutine. |
| `PrimaryButton(...)` | Legacy wrapper for `RvButton(Primary)`. |
| `CircleIconButton(symbol, modifier, size, iconSize, tint, background, contentDescription?, enabled, onClick)` | 48dp hit area. The label defaults from `RvIcons.label(symbol)`; pass one for specific actions. |
| `BackButton(onClick, overImage = false)` | The only back button style. |
| `TextAction(text, onClick, color = RedText)` | 48dp-tall inline text action. |

### Structure

| API | Notes |
|---|---|
| `TabHeader(title, eyebrow?, trailing)` | Every tab root uses this: red mono eyebrow over a Syne title, with status bar padding included. |
| `RvTopBar(onBack, title?, overImage, actions)` | Every pushed screen uses this, with status bar padding included. |
| `SectionHeader(title, action?, onAction?)` | Red tick plus mono eyebrow, marked as a heading. |
| `Eyebrow(text, color)` | |
| `RvDivider()` | |
| `RvCard(modifier, shape, color, contentPadding, onClick?) { }` | |

### Content

| API | Notes |
|---|---|
| `Price(amount, compareAt?, style, color, prefix?)` | Always `₹2,499` with Indian grouping, via `Fmt.rupees`. **Never build "₹$x" by hand.** |
| `Chip(text)` | Mono uppercase capsule. |
| `SelectChip(text, selected, onClick)` | Announces its selected state and ticks a haptic. |
| `PartnerKeyTag()` | |
| `DateReadout(event)` | |
| `ProductCard(product, onClick?, isWishlisted?, onToggleWishlist?)` | 4:5 tile with the shared element `product-image-<id>`. |
| `EventCard(event, isSaved, onSave, height = 300.dp)` | Poster with the shared element `event-image-<id>`. |
| `RvImage(name, modifier, contentScale, bytes, contentDescription, fallback)` | Coil-backed, so bundled, remote and byte images all decode off the main thread at draw size. |

### States

| API | Notes |
|---|---|
| `RvLoader(color, barWidth, height)` | Waveform loader; replaces `CircularProgressIndicator`. |
| `Skeleton(modifier, shape)` | Shimmer block for loading layouts. |
| `RvEmptyState(symbol, title, message, actionTitle?, onAction?)` | |
| `RvErrorState(message, onRetry)` | Announced politely to screen readers. |
| `RvBanner(message, symbol, actionTitle?, onAction?)` | Non-blocking warning, e.g. an offline cache. |

### Overlays

| API | Notes |
|---|---|
| `RvAlert(title, message?, onDismiss)` | Hidden while the message is null. |
| `RvConfirmDialog(title, message, confirmTitle, onConfirm, onDismiss, destructive = true, loading)` | Required before sign out, unmatch, delete or unpublish. |
| `TopToast(visible) { RvToast(message, symbol, actionTitle?, onAction?) }` | Toasts carry an action ("VIEW") instead of forcing navigation. |
| `RvBottomSheet(onDismiss) { }` | |
| `FullScreenCover(isPresented, onDismiss) { }` | |
| `rememberRvHaze()`, `Modifier.rvHazeSource(haze)`, `RvFrostedBar(haze) { }` | Frosted bottom bars over scrolling content: real blur on Android 12+, tint below that. |

### Brand

| API | Notes |
|---|---|
| `TicketStub(splitFraction, accent, top = {}, bottom = {})` | Perforated pass card with notches and a red spine. |
| `QrImage(content, size)` | ZXing, error correction M. |
| `qrBitmap(text)` | |
| `SignalBackground(intensity) { }` | The living background: AGSL bloom, grain and scanlines on Android 13+, an animated gradient below that, frozen under reduced motion. Use it only for login, loading and the match moment. |
| `Modifier.rvSharedElement(key, clip)` | Card-to-detail morph. Use the same key on both ends. |

## App plumbing: `app/`

- **`AppViewModel`** (activity-scoped) owns `auth` and the signed-in `AppSession`. The session holds the vault, wishlist, bookmarks, matches, payments, profile, `selectedTab`, `requestedVaultTab` and one `Navigator` per tab, so rotation never resets the app.
- **Composition locals:**
  - stores: `LocalSession`, `LocalVault`, `LocalWishlist`, `LocalBookmarks`, `LocalMatches`, `LocalProfile`, `LocalPayments`, `LocalAuth`;
  - navigation: `LocalNavigator` (push and pop within a tab), `LocalAppNavigator` (`selectTab(AppTab)`, `showVault(VaultTab)`), and the legacy `LocalShowVaultPasses`.
- **`Navigator`:**
  - Every push gets a unique entry id.
  - Saved state (`rememberSaveable`) is per entry and dropped when the entry is popped.
  - Pages animate with a parallax slide, or a crossfade under reduced motion.
- **Back behaviour:** back pops the stack; from a tab root it goes to Home; from Home it exits.
- **On-device persistence:** `LocalPrefs(context, userID)`, scoped per user, used for the wishlist, bookmarks and the last shipping address.

## Rules for screens

1. **Colour:** no raw colours. Use `Rv.*`, with `Color.Black` and `Color.White` alphas only over photography. Red text is `Rv.RedText`; `Rv.Red` is fills only.
2. **Text:** no literal sp text styles. Use `RvType.*`, optionally `.copy(color=…)`.
3. **Spacing:** use `RvSpace.*`. Screen edges use `RvSpace.gutter`.
4. **Radii:** use `RvRadius.*` only.
5. **Icon buttons:** every icon-only control has a spoken label, and every tappable element is at least 48dp.
6. **Lists:** anything that can grow is a `LazyColumn`/`LazyRow` with stable `key`s.
7. **Buttons that write:** loading state, double-tap safe, errors surfaced via `RvAlert` or an inline banner, never swallowed.
8. **Screen states:** each screen has loading (skeleton), empty and error states.
9. **Images:** decorative images get `contentDescription = null`; meaningful ones get a description.
