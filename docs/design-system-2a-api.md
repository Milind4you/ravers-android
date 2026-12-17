# Shared layer API for direction 2a

All paths are relative to `app/src/main/java/com/ravers/app/`. Package `com.ravers.app.core.theme` holds the tokens and `com.ravers.app.core.components` holds the composables. Every old name still compiles.

# Tokens: `core/theme/Theme.kt`

## `Rv` (colours)
The legacy surface names are off by one from the spec's numbering:
- **Surface 1 #0C0D10** = `Rv.Surface0` = `Rv.Surface1`. Use for bars, sheets, inputs, small cards, nav.
- **Surface 2 #121317** = `Rv.Surface`. Use for chips, tiles, image mattes, dialogs.
- **Surface 3 #1A1B21** = `Rv.Surface2` = `Rv.Surface3`. Use for the active indicator, secondary buttons, toasts.

Other colours:
- `Background` = `Base` (#000). `PressedSecondary` #2C2D32.
- `Text` = `Bone` #F5F2EA. `TextMuted` = `Muted` #C4BDAC. `TextDim` = `Dim` #8E897D.
- `Ink` #000 (text on bone) and `Ink2` #3D3A33.
- `Red` (Signal fill). `RedDeep` (pressed, bloom). `RedText` #FF4757 (red text, errors, destructive).
- `RedTint` (red at 14%): use only for a destructive pressed fill. Never for selection.
- **`OnRed` is now Ink #000.** Labels on red are black.
- `Success`, `Warning`.
- Hairlines (white): `Hairline7`, `Hairline8`, `Hairline9`, `Hairline10`, `Hairline12`, `Hairline14`.
  - `Hairline` = 7% (separators).
  - `Border` = 12% (inputs).
  - `BorderStrong` = bone 22% (disabled dashed outline).
- `StateLayer`: bone 12%, the pressed overlay.
- `Scrim`: black 72%.
- `ControlStroke`: Dim, for unselected checkbox, radio and switch outlines.
- `Overlay`: white 6%, kept.
- `Glass` is now opaque Surface 1.

## `RvGradient`
- `background` is now solid black.
- `redCTA` is now flat red (`SolidColor(Rv.Red)`).
- `imageScrim` is unchanged.
- New `heroScrim`: the detail hero gradient.
- `fallback` is now a Surface 2 matte. `RvFallbackBrush` in `RvImage.kt` is also Surface 2, so the red wash on missing images is gone.

## `RvSpace`
- Scale: `xxs` 2, `xs` 4, `s` 8, `m` 12, `l` 16, `xl` 24, `xxl` 32, `xxxl` 48.
- **`gutter` = 16** (screen margin). `touch` = 48.
- Named aliases: `iconLabel` = 4, `chipGap` = 8, `cardInner` = 12, `section` = 24, `block` = 32.

## `RvRadius`
New radii:

| Name | dp | Use |
|---|---|---|
| `skeleton` | 8 | skeleton lines |
| `thumb` | 12 | thumbs, segments, icon tiles |
| `control` | 16 | buttons, inputs, rows, small cards |
| `card` | 20 | poster cards, membership card |
| `sheet` | 24 | sheets, dialogs, date picker |
| `compact` | 14 | small buttons, time-picker boxes |

- Shapes: `shapeSkeleton`, `shapeThumb`, `shapeControl`, `shapeCompact`, `shapeCard`, `shapeSheet`, `shapeSheetTop` (top corners only), `pill`.
- Cut-corner shapes, for the pass ticket only: `ticketS` = `CutCornerShape(12.dp)` and `ticketL` = `CutCornerShape(16.dp)`.
- Legacy names now point at the nearest new value:
  - `xs` / `shapeXS` = 8 (was 4)
  - `s` / `shapeS` = 12 (was 10)
  - `m` / `shapeM` = 16
  - `l` / `shapeL` = 24

## `RvType` (seven sizes)
| Style | Face | Size / line height |
|---|---|---|
| `displayXL` | Narrow Bricolage 800 | 54 / 55, −2.5% |
| `displayL` | Narrow Bricolage 800 | 40 / 42, −2.5% |
| `displayM` | Narrow Bricolage 800 | 30 / 31.5, −2% |
| `title` | Geist 600 | 18 / 23.4 |
| `body` | Geist 400 | 16 / 24 |
| `label` | Geist 500 | 14 / 19.6 |
| `caption` | Geist 400 | 12 / 16.2 |
| `mono` | Geist 500, tabular figures | 14 |
| `monoS` = `monoCaption` | Geist 500, tabular figures | 12 |

- **Display styles do not uppercase by themselves.** Callers pass `text.uppercase()`.
- Weight variants at the same sizes: `bodyStrong` (16/600), `labelStrong` (14/600), `labelRegular` (14/400), `captionStrong` (12/600).
- Legacy aliases, snapped to the scale:
  - `displayS`, `titleL`, `titleM` → `title`
  - `titleS` → `bodyStrong`
  - `bodyS` → `labelRegular`
  - `button` → 16/600 with a 20 line height
  - `eyebrow` → `label`
  - `price` → `bodyStrong` with tabular figures
  - `screenTitle` → `displayL`
  - `readoutL` → `displayM` with tabular figures
  - `readoutM` → `title` with tabular figures
  - `accent` → Narrow 800 (span style only)

## `RvFont` and `RvFonts`
- `RvFont.display(size)` snaps to 30, 40 or 54.
- `RvFont.body(size)` and `RvFont.mono(size, weight)` snap to 12, 14, 16 or 18.
- `RvFont.system(size, weight, mono)`: ExtraBold at 20sp or more becomes Display; everything else becomes snapped Geist.
- Also exposed: `RvFont.displayStyle(Float)` and `RvFont.textStyle(Float)`.
- `RvFonts.Narrow` is the display face. `RvFonts.Geist` = `RvFonts.Hanken`. The names `Syne` and `SpaceMono` still exist but point at Bricolage and Geist.

## `RvMotion`
- `MICRO` = 150 and `STATE` = 300.
- Legacy: `FAST` = 150, `BASE` = `SLOW` = 300.
- `EaseOut` = cubic(0.16, 1, 0.3, 1). `Emphasized` and `EmphasizedDecelerate` now equal `EaseOut`.
- `tween()`, `spring()`, `tweenSpec(reduced)` and `springSpec(reduced)` all snap under `LocalReducedMotion`. The default spring no longer bounces.

## `Doorlight.kt`
- `Dl` and `DlType` are now aliases of the 2a tokens.
- `Dl.Uv`, `Dl.UvInk` and `Dl.Pearl` are bone. `Dl.OnPearl` = Ink. `Dl.Sodium` = `Rv.Warning`.
- `Dl.Margin` = `RvSpace.gutter` (16). `Dl.SheetShape` = top 24. `Dl.CellShape` = 12.
- `DlType` sizes: `xl` and `l` → 54, `m` → 40, `s` → 30 (tabular). `title`, `strong`, `body`, `label`, `micro` (= caption 600), `button` and `input` map to the matching `RvType` styles.
- `DlMotion` durations snap to 150 and 300.

# Components (`core/components`)

## Interaction
`Modifier.pressable(enabled, role, onClickLabel, pressedScale, focusShape: Shape? = RvRadius.shapeControl, interactionSource: MutableInteractionSource? = null, onClick)`
- Draws the keyboard focus ring: 2dp bone with a 2dp black gap, inside the bounds.
- Pass `focusShape = null` for no ring.
- `Modifier.focusRing(shape)` is also public.

## Buttons (`Buttons.kt`)
- `enum RvButtonVariant { Primary, Secondary, Ghost, Destructive }`
- `enum RvButtonSize { Regular, Small }`: Regular is 52 tall, radius 16. Small is 44 tall, radius 14, Label 600.

`RvButton(title, onClick, modifier, variant = Primary, enabled = true, loading = false, leadingSymbol: String? = null, height: Dp = 52.dp, disabledReason: String? = null, size = RvButtonSize.Regular, loadingTitle: String? = null, fillWidth = true, contentDescription: String? = null)`
- `height` is a minimum. Labels can wrap to two lines.
- Disabled is a dashed outline with a Dim label. When `disabledReason` is set, an Info icon and a Caption Muted reason line appear under the button, and TalkBack reads it.
- Loading shows a 16dp spinner and `loadingTitle`, for example "Paying…".
- `modifier` applies to the outer Column (button plus reason line), so `weight` still works.

Other button helpers:
- `PrimaryButton(title, modifier, enabled, loading, height = 52.dp, disabledReason = null, loadingTitle = null, onClick)`
- `SecondaryButton(title, modifier, enabled, loading, size, disabledReason, onClick)`
- `DisabledReason(text, modifier)`: the reason line on its own, for other controls.
- `Modifier.dashedOutline(shape, color, width = 1.5.dp)`
- `RvSpinner(modifier, color = Rv.Text, size = 16.dp, strokeWidth = 2.dp)`
- `CircleIconButton(symbol, modifier, size = 40.dp, iconSize = 20.dp, tint = Rv.Text, background = Rv.Surface, contentDescription = null, enabled = true, bordered = true, onClick)`: 48 touch target, 9% ring, dimmed and announced as disabled when `enabled = false`.
- `RvIconButton(symbol, contentDescription, onClick, modifier, tint, iconSize = 24.dp, enabled)`: a plain 48dp glyph with no circle.
- `BackButton(onClick, modifier, overImage = false)`: a plain 48dp back glyph. With `overImage`, a 40dp black-60% circle.
- `TextAction(text, onClick, modifier, color = Rv.Text, enabled = true, destructive = false, contentDescription = null, trailingSymbol = null)`
  - **The default colour is now bone, not red.** `destructive = true` gives RedText.

## Top bars and text (`Components.kt`)
`RvRootTopBar(title, modifier, onTitleClick: (() -> Unit)? = null, titleClickLabel: String? = null, tokenBalance: Long? = null, onTokenClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {})`
- Tab-root bar. The title is Display L, uppercased for you.
- With `onTitleClick`, the title becomes a picker with an Expand icon (the Party city picker).
- With `tokenBalance` set, the token pill appears on the right.

Other top-bar and text pieces:
- `TabHeader(title, modifier, eyebrow (ignored), trailing)` routes to `RvRootTopBar`.
- `RvTokenPill(balance: Long, modifier, onClick: (() -> Unit)? = null)`
- `RvTopBar(onBack, modifier, title, overImage, actions)`: pushed bar, title centred in Title style.
- `RvPushedTopBar(title, onBack, modifier, overImage, action)`: alias of `RvTopBar`.
- `AutoFitText(text, style, modifier, color, minScale)`
- `Eyebrow(text, modifier, color = TextMuted)`: Label style and **no longer uppercases**.
- `SectionHeader(title, modifier, action, onAction)`: Body 600 title with a Label Muted action. The red tick is gone.
- `RvDivider(modifier, color = Rv.Hairline7)`
- `RvCard(modifier, shape = shapeM, color = Rv.Surface1, contentPadding = 12, onClick, ring = Rv.Hairline8, content)`
- `Price(amount, modifier, compareAt, style = RvType.price, color, prefix)`

## Chips and pills
`SelectChip(text, selected, modifier, role = Role.Checkbox, showCheck = false, dropdown = false, enabled = true, onClick)`
- 36dp visible, 48dp touch target.
- Selected: bone fill with Ink 600 text. Default: 14% ring with Muted text. Never red.
- Pass `Role.RadioButton` for single choice and `Role.Tab` for tabs.

Other chips and pills:
- `RvDropdownChip(text, onClick, modifier, selected = false)`
- `Chip(text, modifier, background = Rv.Surface3, color = Rv.Text)`: 28 tall, Caption, **no longer uppercases**.
- `ImagePill(text, modifier, height = 24.dp, alpha = 0.7f)`: black pill over images (date pill, stock pill).
- `PartnerKeyTag(text = "Unlocks Partner", modifier)`
- `SaveButton(modifier)`

## Controls (`Controls.kt`, new)
- `RvSegmented(options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit, modifier)`
- `RvPageTabs(tabs: List<String>, selectedIndex, onSelect, modifier)`
- `RvIconTile(icon: ImageVector, modifier, tint)`
- `RvListRow(title, modifier, subtitle, symbol: String?, icon: ImageVector?, destructive = false, showChevron = true, showDivider = false, enabled = true, onClickLabel, onClick: (() -> Unit)?, trailing: (@Composable () -> Unit)?)`
- `RvSwitchRow(title, checked, onCheckedChange, modifier, subtitle, symbol, enabled, showDivider)`
- `RvSwitch(checked, onCheckedChange: ((Boolean) -> Unit)?, modifier, enabled, contentDescription)`
- `RvTextField(value, onValueChange, modifier, label, placeholder, helper, error: String?, warning: String?, enabled, readOnly, singleLine = true, minLines, maxLines, keyboardOptions, keyboardActions, visualTransformation, leadingSymbol, trailing, interactionSource)`
- `RvPickerField(value: String?, onClick, modifier, label, placeholder = "Choose", symbol = "rv.expand", helper, error, enabled)`

## Pickers (`Pickers.kt`, new; uses `java.time`)
- `RvDatePicker(selected: LocalDate?, onSelect: (LocalDate) -> Unit, modifier, minDate: LocalDate? = null, maxDate: LocalDate? = null, container = true)`
- `RvTimePicker(hour: Int /*0-23*/, minute: Int, onChange: (hour, minute) -> Unit, modifier, minuteStep = 5)`
- `RvDatePickerDialog(initial: LocalDate?, onDismiss, onConfirm: (LocalDate) -> Unit, title = "Pick a date", minDate, maxDate)`
- `RvTimePickerDialog(hour, minute, onDismiss, onConfirm: (Int, Int) -> Unit, title = "Pick a time", minuteStep = 5)`

## Overlays (`Containers.kt`)
`RvDialog(title, message: String?, onDismiss, actions: (@Composable RowScope.() -> Unit)? = null, buttons: @Composable ColumnScope.() -> Unit = {})`
- Now public.
- `actions` is a right-aligned row: safe action on the left, consequence on the right.
- `buttons` is a free content column; the trailing lambda binds to it.

Other overlays:
- `RvAlert(title, message, onDismiss)`
- `RvConfirmDialog(title, message, confirmTitle, onConfirm, onDismiss, destructive = true, dismissTitle = "Cancel", loading = false)`: buttons are small and sit in one row.
- `RvBottomSheet(onDismiss, skipPartiallyExpanded = true, title: String? = null, content)`
- `RvSheetSurface(modifier, contentPadding, content)`: inline sticky sheet.
- `RvSheetOption(text, selected, onClick, modifier)`
- `enum RvToastKind { Success, Error, Warning, Info }`
- `RvToast(message, modifier, symbol, actionTitle, onAction, kind = Success)`
- `RvToastState` with `show(message, kind = Success, actionTitle = null, onAction = null)`, `dismiss()` and `current`.
- `LocalToaster`: a `RvToastState?`. RootView provides it for the signed-in app; the host sits above the nav, hides after 4 s (6 s with an action) and can be swiped away. Show a toast with `LocalToaster.current?.show("2,000 tokens loaded", actionTitle = "View") { … }`.
- `RvToastHost(state, modifier)` and `TopToast(visible, modifier, content)`.
- `FullScreenCover`, `OverlayHost`, `rememberRvHaze` and `rvHazeSource` are unchanged.
- `RvFrostedBar(hazeState, modifier, content)` is now opaque Surface 1 with an 8% top hairline.

## States and effects (`States.kt`)
- `RvLoader(...)`: default colour is now `Rv.Text`.
- `Skeleton(modifier, shape = RvRadius.shapeSkeleton, color = Rv.Surface)`
- `SkeletonLine(modifier, height = 14.dp)`
- `RvSkeletonPartyCard(modifier, imageHeight = 196.dp)`
- `RvEmptyState(symbol (not drawn), title, message, modifier, actionTitle, onAction)`: start-aligned, Display M uppercase title, small Secondary button.
- `RvErrorState(message, onRetry, modifier, title = "Couldn't load this")`
- `RvBanner(message, modifier, symbol, actionTitle, onAction)`
- `RvInlineError(message, modifier, warning = false)`
- `Modifier.redBloom(anchor = Alignment.TopStart, width = 540.dp, height = 430.dp, alpha = 0.55f)`
- `RedBloomBackground(modifier, anchor, content)`
- `Modifier.trailingFade(width = 64.dp, color = Rv.Background)`
- `ScanBoost()`: maximum brightness and screen kept on while composed.

## Cards (`Cards.kt`, new)
`RvPartyCard(title, venue, dateLabel: String?, imageName: String?, modifier, details: String? = null, fromPrice: Int? = null, priceLabel: String? = null, isSaved: Boolean? = null, onToggleSave = {}, imageHeight = 196.dp, sharedElementKey: String? = null, onClick: (() -> Unit)? = null)`

`RvPassTicketCard(dateLabel, title, detail, modifier, qrContent: String? = null, statusLabel: String? = null, onClick = null, onClickLabel = "Show pass")`
- Bone card with cut corners (`ticketS`).

`RvDoorTicket(title, meta, qrContent, cells: List<DoorTicketCell>, modifier, qrContentDescription)`
- Uses `class DoorTicketCell(label, value, display = false)`.

`RvProductCard(name, price: Int, imageName, modifier, compareAt, stockLabel, tag, sharedElementKey, isSaved: Boolean?, onToggleSave, onClick)`

`RvOrderCard(title, status, modifier, orderId, imageName, stepsDone: Int?, steps = listOf("Packed","Shipped","Delivered"), onClick, trailing)`
- `RvStepProgress(steps, done, modifier)` draws the 3-step bar on its own.

`RvMonogram(initials, modifier, size = 60.dp, background = Rv.Surface, textStyle)`

`RvMembershipCard(name, initials, modifier, memberNumber, subtitle, genres: List<String>, statsLine, avatar: (@Composable () -> Unit)?, onClick)`

`RvNextPassStrip(caption, title, onShowQr, modifier, imageName, showQrLabel = "Show QR", onClick)`

`RvTierTile(name, price: String, selected, onClick, modifier, availability: String?, enabled = true)`
- 150×86. Selected uses a bone ring, never red.

Model wrappers (in `Components.kt`):
- `EventCard(event, modifier, isSaved, onSave, height = 196.dp /* image height, clamped 168–196 */, onClick = null)` routes to `RvPartyCard`.
- `ProductCard(product, modifier, onClick, isWishlisted, onToggleWishlist, stockLabel = null)` routes to `RvProductCard`.
- `DateReadout(event)` is now an `ImagePill` showing "Sat 28 Nov · 9 PM".
- `EventFallbackBrush` is a Surface 2 matte.

## QR (`Ticket.kt`)
- `QrImage(content, modifier, size = 220.dp, contentDescription)`: bone card, radius 16, 16 padding.
- `QrSquare(content, modifier, contentDescription)`: fills the width at 1:1.
- `RvQrBlock(content, modifier, admitsLabel: String?, passId: String?, contentDescription)`
- `qrBitmap(text, quietZone = 4)`: black on bone.
- `TicketStub(...)` stays dark (Surface 1, 10% ring). Its `accent` parameter is ignored, so the red stripe is gone.

## Icons (`RvIcons.kt`)
2a set: outline, 1.75 stroke, round caps and joins.
- Handles, as `RvIcons.X` or `RvIconSet.X`: `Party`, `Partner`, `Shop`, `Vault`, `Profile`, `Search`, `Back`, `Close`, `Expand`, `Collapse`, `ChevronRight`, `Share`, `Save`, `SaveFilled`, `Qr`, `Brightness`, `Done`, `Add`, `Remove`, `Venue`, `Info`, `Warning`, `Offline`, `Date`, `Time`, `Filter`, `SendNearby`.
- Symbol strings: `"rv.party"`, `"rv.partner"`, `"rv.shop"`, `"rv.vault"`, `"rv.profile"`, `"rv.search"`, `"rv.back"`, `"rv.close"`, `"rv.expand"`, `"rv.collapse"`, `"rv.chevron.right"`, `"rv.share"`, `"rv.save"`, `"rv.save.fill"`, `"rv.qr"`, `"rv.brightness"`, `"rv.done"`, `"rv.add"`, `"rv.remove"`, `"rv.venue"`, `"rv.info"`, `"rv.warning"`, `"rv.offline"`, `"rv.date"`, `"rv.time"`, `"rv.filter"`, `"rv.send"`.
- These SF names now resolve to 2a icons through `RvIcons.of()`: `chevron.left`, `xmark`, `chevron.down`/`up`/`right`, `square.and.arrow.up`, `heart` and `bookmark` (and their `.fill` versions), `qrcode`, `checkmark`, `plus`, `minus`, `mappin`, `info.circle`, `exclamationmark.triangle`, `wifi.slash`, `calendar`, `clock`, `slider.horizontal.3`, `location`, `paperplane.fill`, `magnifyingglass`, `ticket`, `bag`, `person`.
- Other SF names still fall back to Material icons.

## Tokens copy (`RaveTokens.kt`)
- `RaveTokens.UNIT` = "tokens", `WALLET` = "Rave Tokens", and `unit()` returns "token" or "tokens".
- The coin is now a bone mark with a hairline rim.

## `Fmt` (`core/util`)
- `Fmt.dateBadge` is now sentence case: "Sat, 8 Aug".
- New `Fmt.partyDate(instant)` gives "Sat 28 Nov · 9 PM".
- New `Fmt.count(n, one, many = one + "s")`.

## Navigation (`app/`)
- `AppTab` order is `Party, Partner, Home, Vault, Profile`. The enum constant `Home` is kept and its label is now "Shop".
- Symbols are `rv.party`, `rv.partner`, `rv.shop`, `rv.vault`, `rv.profile`.
- `AppSession.selectedTab` now defaults to `AppTab.Party`. Back from a tab root returns to Party.
- `FluidTabBar(tabs, selection, onSelect, modifier, badgeFor: (AppTab) -> Int = {0}, dotFor: (AppTab) -> Boolean = {false})`: the 2a bottom navigation.
  - The Vault count badge is bone with ink digits.
  - The Vault dot shows when any active ticket's event is today.

## Notes from the core pass

The build passes: `./gradlew -PWALLET_ENABLED=true compileDebugKotlin -q` exits 0 with feature code unchanged. I could not check how anything looks on a device, because there is no `adb` on this machine. Everything below is compile-checked only.

**Global changes feature screens will see right away:**
- `Rv.OnRed` is black now, so every label on red is ink.
- The screen margin is 16dp everywhere (`RvSpace.gutter` and `Dl.Margin`).
- All old `RvType` names now resolve to the seven sizes. `displayS`, `titleL` and `titleM` all become Geist 18/600 Title, and `bodyS` becomes 14/400. Any caller that uppercases one of them should switch to Display or drop the caps.
- `Eyebrow` and `Chip` no longer uppercase their text. Strings passed in caps ("// JACKETS", "PASS · PAYMENT") still show in caps until the feature agents rewrite them.
- `SectionHeader` has no red tick. `TextAction` is bone by default.
- `SelectChip` selected is now bone with ink text, not red.
- `RvCard` defaults to Surface 1 with an 8% ring and 12 padding.
- `RvRadius.shapeS` is 12 (was 10) and `shapeXS` is 8 (was 4).
- `RvButton` defaults to 52 tall and treats `height` as a minimum. Disabled buttons have a dashed outline and no alpha fade.
- Dialogs use Title 18 in sentence case, with small buttons in a right-aligned row.
- `RvEmptyState` and `RvErrorState` are start-aligned and draw no icon circle.
- Missing images show a Surface 2 matte, not the red wash.
- `RvFrostedBar` is opaque, with no blur.
- `RaveTokens.UNIT` and `WALLET` are sentence case, and `Fmt.dateBadge` is no longer uppercased.

**Left for the feature agents:**
- `Rv.RedTint` still exists and is used in about 18 feature places, some as a selection fill. They should replace those uses, since red must never mark selection.
- `SignalBackground` (the red shader on login and loading) is unchanged; it is used by auth screens.
- `TicketStub` stays dark so existing callers' bone text stays readable. Vault should move to `RvPassTicketCard` and the door screen to `RvDoorTicket`, with `ScanBoost()` called on QR screens.
- Feature-local fields (CheckoutField, LabeledField) and the typed date fields in HostRaveView and PartyEditorView should move to `RvTextField`, `RvPickerField` and the date/time picker dialogs.
- Feature code that passes off-scale sizes, such as `.copy(fontSize = 22.sp)`, still compiles and must be snapped by hand.

**Navigation and app-level calls I made:**
- The app now opens on Party, and back from a tab root returns to Party instead of Home, to match the new start tab.
- The Vault dot is computed in `RootView` from `vault.tickets.any { it.isActive && event date is today }`. That is a read-only view of existing state.
- I added an app-wide toast host. It is provided through `LocalToaster` and floats over the content just above the LIVE pay bar and the nav. It does nothing until a feature calls `show()`.
- Haze is still a dependency, but `RvFrostedBar` ignores its state now.

I left in place: Display styles have no tabular figures (the audit found that tabular figures give a slab-footed "1" in caps names), and `readoutL` and `DlType.s` keep them. `PartnerKeyTag` now defaults to "Unlocks Partner", which the audit asked for.
