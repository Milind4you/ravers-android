package com.ravers.app.features.checkout

import com.ravers.app.core.components.RvAutofill
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RaveTokenSymbol
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.Chip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ravers.app.app.LocalPayments
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvFrostedBar
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvIconButton
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvIconTile
import com.ravers.app.core.components.RvSpinner
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberRvHaze
import com.ravers.app.core.components.rvHazeSource
import com.ravers.app.core.model.PaymentMethod
import com.ravers.app.core.model.Product
import com.ravers.app.core.model.VaultItem
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.launch

private val SheetShape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = RvRadius.sheet, topEnd = RvRadius.sheet)

/** Max content width for checkout forms on large screens. */
internal val CheckoutMaxWidth = 480.dp

/**
 * Checkout header, the pushed bar (unchanged in 2b): a 48dp close glyph on the left and the [title] centred in
 * Title style. When the flow has more than one step, a bone progress rail and a Caption Dim
 * step line ([eyebrow], e.g. "Step 1 of 2 · Delivery address") sit under the bar. Single-step
 * flows show no kicker: [eyebrow] is only read by TalkBack there.
 */
@Composable
fun CheckoutHeader(
    title: String,
    eyebrow: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    step: Int = 1,
    stepCount: Int = 1,
    closeEnabled: Boolean = true,
) {
    Column(modifier.fillMaxWidth().statusBarsPadding()) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = RvSpace.xs),
        ) {
            RvIconButton(
                "rv.close",
                contentDescription = "Close checkout",
                onClick = onClose,
                modifier = Modifier.align(Alignment.CenterStart),
                enabled = closeEnabled,
            )
            Text(
                title,
                style = RvType.title,
                color = Rv.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 56.dp)
                    .semantics { heading() },
            )
        }
        if (stepCount > 1) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RvSpace.gutter)
                    .padding(top = RvSpace.xs, bottom = RvSpace.s),
                verticalArrangement = Arrangement.spacedBy(RvSpace.s),
            ) {
                Row(
                    Modifier.fillMaxWidth().semantics { contentDescription = "Step $step of $stepCount" },
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
                ) {
                    repeat(stepCount) { i ->
                        val color by animateColorAsState(if (i < step) Rv.Text else Rv.Hairline12, RvMotion.tween(), label = "stepRail")
                        Box(Modifier.weight(1f).height(3.dp).clip(RvRadius.pill).background(color))
                    }
                }
                Text(eyebrow, style = RvType.caption, color = Rv.TextDim)
            }
        }
    }
}

/**
 * Scrolling checkout body with a frosted bottom bar floating over it. The content
 * scrolls under the bar (and is blurred by it); the bar rides above the keyboard.
 */
@Composable
fun CheckoutScaffold(
    header: @Composable () -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val haze = rememberRvHaze()
    val density = LocalDensity.current
    var barHeight by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().background(Rv.Background).imePadding()) {
        Column(Modifier.fillMaxSize().rvHazeSource(haze)) {
            header()
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .widthIn(max = CheckoutMaxWidth)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = RvSpace.gutter)
                        .padding(top = RvSpace.l, bottom = RvSpace.xl),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
                ) {
                    content()
                    Spacer(Modifier.height(with(density) { barHeight.toDp() }))
                }
            }
        }
        RvFrostedBar(haze, Modifier.align(Alignment.BottomCenter).onSizeChanged { barHeight = it.height }) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .widthIn(max = CheckoutMaxWidth)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = RvSpace.gutter, vertical = RvSpace.m),
                verticalArrangement = Arrangement.spacedBy(RvSpace.s),
                content = bottom,
            )
        }
    }
}

/**
 * Order summary (2b): one outlined card (Base, Hairline 12 ring, radius 24, 20 padding) listing each
 * line (thumb, name, size and quantity, line price), split by Hairline 12 rules.
 */
@Composable
fun CheckoutSummaryCard(items: List<VaultItem>) {
    RvCard(Modifier.fillMaxWidth()) {
        items.forEachIndexed { i, item ->
            if (i > 0) RvDivider(Modifier.padding(vertical = RvSpace.l), color = Rv.Hairline12)
            CheckoutSummaryLine(item.product, item.size, item.quantity)
        }
    }
}

/**
 * One summary line: a 56×70 thumb (radius 12), the name (two lines), "Size M · Qty 1" and the line
 * price. The price sits on the right; at large font sizes it moves under the size line so the name
 * keeps room for whole words.
 */
@Composable
private fun CheckoutSummaryLine(product: Product, size: String?, quantity: Int) {
    val stacked = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    Row(
        Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RvImage(
            product.imageName,
            Modifier.size(width = 56.dp, height = 70.dp).clip(RvRadius.shapeThumb).background(Rv.Surface),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            Text(Fmt.displayName(product.name), style = RvType.bodyStrong, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(size?.let { "Size $it" }, "Qty $quantity").joinToString(" · "),
                style = RvType.label,
                color = Rv.TextMuted,
            )
            if (stacked) Price(product.price * quantity)
        }
        if (!stacked) Price(product.price * quantity)
    }
}

/** Font scale from which summary lines stack the price under the text (Android's "largest" steps). */
private const val LARGE_FONT_SCALE = 1.5f

/**
 * A checkout section (2b): its head in Title style (a heading for TalkBack) on a 48 row with an
 * optional trailing text action in Muted ("Edit"), then [content] about 16 under the title and
 * [spacing] apart. The scaffold's 24 gap plus the row's half height puts about 36 above the title,
 * the 2b section rhythm, without [com.ravers.app.core.components.RvSectionHeader]'s own top padding
 * stacking on the scaffold gap.
 */
@Composable
internal fun CheckoutSection(
    title: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    spacing: Dp = RvSpace.m,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = RvSpace.touch), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = RvType.title,
                color = Rv.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (action != null && onAction != null) {
                TextAction(action, onAction, color = Rv.TextMuted, contentDescription = "$action, $title")
            }
        }
        Spacer(Modifier.height(RvSpace.xs))
        Column(verticalArrangement = Arrangement.spacedBy(spacing), content = content)
    }
}

/**
 * Labelled input used by checkout and payment forms: the 2a [RvTextField] (label above, 52 tall,
 * radius 16, 12% ring, 2dp bone focus ring, Signal-text error and Warning rings with a helper line).
 * [height] is kept for callers; the field is 52 tall.
 */
@Composable
fun CheckoutField(
    title: String,
    text: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
    @Suppress("UNUSED_PARAMETER") height: Dp = 52.dp,
    error: String? = null,
    helper: String? = null,
    warning: String? = null,
    autofill: RvAutofill? = null,
    onChange: (String) -> Unit,
) {
    RvTextField(
        autofill = autofill,
        value = text,
        onValueChange = onChange,
        modifier = modifier,
        label = title,
        placeholder = placeholder,
        helper = helper,
        error = error,
        warning = warning,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = keyboard == KeyboardType.Text),
    )
}

/**
 * Segmented control for checkout forms (2b, matching [com.ravers.app.core.components.RvSegmented]):
 * an outlined pill track (no fill, 1dp Hairline 12 ring) and a Surface 3 pill indicator with a 10%
 * ring (never red). Each segment is a full 48dp target that announces its role and selected state.
 *
 * - Pills inside a pill: the track's [RvSpace.xs] inner padding keeps the indicator concentric.
 * - Labels are one line and ellipsize; [badges] (e.g. counts) render as a separate small mono
 *   badge after the label instead of being concatenated into it.
 * - With [scrollable] (default: 4 or more segments) segments take their intrinsic width and the
 *   track scrolls horizontally, keeping the selected segment in view.
 * The indicator is drawn in the draw phase, so moving it never re-lays out the row.
 */
@Composable
fun SegmentedPicker(
    options: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role = Role.Tab,
    badges: List<String?> = emptyList(),
    scrollable: Boolean = options.size >= 4,
    onSelect: (Int) -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val trackShape = RvRadius.shapePill
    // Measured segment bounds (px, relative to the row's content), keyed by index.
    val lefts = remember(options.size) { mutableStateListOf(*Array(options.size) { 0f }) }
    val widths = remember(options.size) { mutableStateListOf(*Array(options.size) { 0f }) }
    val targetLeft = lefts.getOrNull(selected) ?: 0f
    val targetWidth = widths.getOrNull(selected) ?: 0f
    val indicatorLeft = remember { Animatable(0f) }
    val indicatorWidth = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(targetLeft, targetWidth) {
        if (targetWidth <= 0f) return@LaunchedEffect
        if (!placed || reduced) {
            indicatorLeft.snapTo(targetLeft)
            indicatorWidth.snapTo(targetWidth)
            placed = true
        } else {
            launch { indicatorLeft.animateTo(targetLeft, RvMotion.springSpec(reduced)) }
            indicatorWidth.animateTo(targetWidth, RvMotion.springSpec(reduced))
        }
    }
    val scrollState = rememberScrollState()
    if (scrollable) {
        LaunchedEffect(selected, targetLeft, targetWidth) {
            if (targetWidth <= 0f) return@LaunchedEffect
            val viewport = scrollState.viewportSize.toFloat()
            val current = scrollState.value.toFloat()
            val dest = when {
                targetLeft < current -> targetLeft
                targetLeft + targetWidth > current + viewport -> targetLeft + targetWidth - viewport
                else -> return@LaunchedEffect
            }.toInt().coerceIn(0, scrollState.maxValue)
            if (reduced) scrollState.scrollTo(dest) else scrollState.animateScrollTo(dest, RvMotion.tweenSpec(reduced))
        }
    }
    val fill = Rv.Surface3
    val stroke = Rv.Hairline10
    Box(
        modifier
            .fillMaxWidth()
            .clip(trackShape)
            .border(1.dp, Rv.Hairline12, trackShape)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(RvSpace.xs),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (scrollable) Modifier.horizontalScroll(scrollState) else Modifier)
                .drawBehind {
                    val w = indicatorWidth.value
                    if (w <= 0f) return@drawBehind
                    val r = CornerRadius(size.height / 2f)
                    val topLeft = Offset(indicatorLeft.value, 0f)
                    val box = Size(w, size.height)
                    drawRoundRect(fill, topLeft, box, r)
                    val sw = 1.dp.toPx()
                    drawRoundRect(
                        stroke,
                        topLeft + Offset(sw / 2, sw / 2),
                        Size(box.width - sw, box.height - sw),
                        CornerRadius(r.x - sw / 2),
                        style = Stroke(sw),
                    )
                },
        ) {
            options.forEachIndexed { i, label ->
                val isSelected = i == selected
                val tint by animateColorAsState(if (isSelected) Rv.Text else Rv.TextMuted, RvMotion.tween(RvMotion.FAST), label = "segmentTint")
                val badge = badges.getOrNull(i)
                Row(
                    Modifier
                        .then(if (scrollable) Modifier else Modifier.weight(1f))
                        .height(RvSpace.touch)
                        .onPlaced { c ->
                            val x = c.positionInParent().x
                            val w = c.size.width.toFloat()
                            if (i < lefts.size && (lefts[i] != x || widths[i] != w)) {
                                lefts[i] = x
                                widths[i] = w
                            }
                        }
                        .semantics(mergeDescendants = true) {
                            this.selected = isSelected
                            if (badge != null) contentDescription = "$label, $badge"
                        }
                        .pressable(enabled = enabled, role = role, pressedScale = 0.96f) { if (!isSelected) onSelect(i) }
                        .padding(horizontal = if (scrollable) RvSpace.l else RvSpace.xs),
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.xs, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        label,
                        style = if (isSelected) RvType.labelStrong else RvType.label,
                        color = tint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                        modifier = if (scrollable) Modifier else Modifier.weight(1f, fill = false),
                    )
                    if (badge != null) SegmentBadge(badge, isSelected)
                }
            }
        }
    }
}

/** The small mono count badge inside a segment. */
@Composable
private fun SegmentBadge(text: String, selected: Boolean) {
    Box(
        Modifier
            .clip(RvRadius.pill)
            .background(if (selected) Rv.Text else Rv.Surface2)
            .padding(horizontal = RvSpace.xs + RvSpace.xxs, vertical = RvSpace.xxs),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = RvType.monoS, color = if (selected) Rv.Ink else Rv.TextMuted, maxLines = 1, softWrap = false)
    }
}

/** A menu-style picker row: label on the left, current value + dropdown on the right. */
@Composable
fun <T> MenuPicker(label: String, value: T, options: List<T>, display: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = RvSpace.touch)
            .heightIn(min = 52.dp)
            .clip(RvRadius.shapeControl)
            .background(Rv.Surface1)
            .border(1.dp, Rv.Border, RvRadius.shapeControl)
            .semantics(mergeDescendants = true) { stateDescription = display(value) }
            .pressable(role = Role.DropdownList, pressedScale = 1f) { open = true }
            .padding(start = RvSpace.m + RvSpace.xxs, end = RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = RvType.body, color = Rv.TextMuted, modifier = Modifier.weight(1f))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Text(display(value), style = RvType.bodyStrong, color = Rv.Text)
                Icon(RvIcons.of("rv.expand"), null, tint = Rv.TextMuted, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(display(option), style = RvType.body, color = Rv.Text) },
                        onClick = {
                            onSelect(option)
                            open = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun PaymentMethodFields(draft: PaymentMethodDraft, editing: Boolean = false, onChange: (PaymentMethodDraft) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
        val kinds = PaymentMethod.Kind.entries
        SegmentedPicker(kinds.map { it.title }, kinds.indexOf(draft.kind), enabled = !editing, role = Role.RadioButton) {
            onChange(draft.copy(kind = kinds[it]))
        }
        if (draft.kind == PaymentMethod.Kind.UPI) {
            CheckoutField("UPI ID", draft.upiID, "name@bank", keyboard = KeyboardType.Email) {
                onChange(draft.copy(upiID = it))
            }
            Text("Enter your UPI ID. Never enter a UPI PIN.", style = RvType.caption, color = Rv.TextDim)
        } else {
            CheckoutField("Name on card", draft.cardholderName, "Name") { onChange(draft.copy(cardholderName = it)) }
            MenuPicker("Card network", draft.cardBrand, PaymentMethodDraft.BRANDS, { it }) { onChange(draft.copy(cardBrand = it)) }
            CheckoutField("Last four digits", draft.cardLastFour, "1234", keyboard = KeyboardType.Number) {
                onChange(draft.copy(cardLastFour = it))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                CheckoutField("Expiry month", draft.expiryMonth, "MM", Modifier.weight(1f), KeyboardType.Number) {
                    onChange(draft.copy(expiryMonth = it))
                }
                CheckoutField("Expiry year", draft.expiryYear, "YYYY", Modifier.weight(1f), KeyboardType.Number) {
                    onChange(draft.copy(expiryYear = it))
                }
            }
            Text(
                "This saves a card preference only. Full card details will be entered securely when payments are available.",
                style = RvType.caption,
                color = Rv.TextDim,
            )
        }
    }
}

private fun PaymentMethodDraft.isValid() = runCatching { value() }.isSuccess

fun paymentIsValid(methods: List<PaymentMethod>, selectedID: String?, draft: PaymentMethodDraft): Boolean {
    if (selectedID != null) {
        val method = methods.firstOrNull { it.id == selectedID } ?: return false
        return PaymentMethodDraft.from(method).isValid()
    }
    return draft.isValid()
}

/**
 * A selectable payment/tier row (2b): min 64, radius 24 like the cards around it, 16 side padding.
 * Unselected rows are outlined (Base, 1dp Hairline 12 ring); the selected row sits on Surface 1 with
 * a 1.5dp bone ring and a bone radio. Red never marks selection.
 */
@Composable
internal fun ChoiceRow(
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val stroke by animateColorAsState(if (selected) Rv.Text else Rv.Hairline12, RvMotion.tween(RvMotion.FAST), label = "choiceStroke")
    val fill by animateColorAsState(if (selected) Rv.Surface1 else Rv.Background, RvMotion.tween(RvMotion.FAST), label = "choiceFill")
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RvRadius.shapeCard)
            .background(fill)
            .border(if (selected) 1.5.dp else 1.dp, stroke, RvRadius.shapeCard)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .pressable(enabled = enabled, role = Role.RadioButton, pressedScale = 0.985f, onClick = onClick)
            .alpha(if (enabled) 1f else 0.6f)
            .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        RadioDot(selected)
    }
}

/** 40dp icon tile (Surface 2, radius 12) with a 20dp bone glyph, for payment rows. */
@Composable
internal fun PayIconTile(symbol: String) {
    RvIconTile(RvIcons.of(symbol))
}

@Composable
private fun RadioDot(selected: Boolean) {
    Box(
        Modifier.size(20.dp).clip(RvRadius.pill).border(if (selected) 2.dp else 1.5.dp, if (selected) Rv.Text else Rv.ControlStroke, RvRadius.pill),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(10.dp).clip(RvRadius.pill).background(Rv.Text))
    }
}

@Composable
fun CheckoutPaymentChoice(
    selectedID: String?,
    onSelect: (String?) -> Unit,
    draft: PaymentMethodDraft,
    onDraftChange: (PaymentMethodDraft) -> Unit,
    tokens: TokenOption? = null,
    tokensSelected: Boolean = false,
    onSelectTokens: () -> Unit = {},
    /** Cashfree mode: one "UPI, card or netbanking" choice; no preference form, never loaded or saved. */
    gatewayCheckout: Boolean = false,
) {
    if (gatewayCheckout) {
        CheckoutSection("Payment") {
            if (tokens != null) TokensChoice(tokens, tokensSelected, enabled = true, onSelectTokens)
            ChoiceRow(selected = !tokensSelected, enabled = true, onClick = { onSelect(null) }) {
                PayIconTile("creditcard")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                    Text(GATEWAY_CHOICE_TITLE, style = RvType.body, color = Rv.Text, maxLines = 2)
                    Text("Choose how to pay on the next screen", style = RvType.caption, color = Rv.TextDim, maxLines = 2)
                }
            }
        }
        return
    }
    val store = LocalPayments.current
    val scope = rememberCoroutineScope()
    var editingMethod by remember { mutableStateOf<PaymentMethod?>(null) }
    LaunchedEffect(Unit) { store.load() }
    val enabled = !store.isBusy

    CheckoutSection("Payment preference") {
        if (tokens != null) TokensChoice(tokens, tokensSelected, enabled, onSelectTokens)
        if (store.isLoading && store.methods.isEmpty()) {
            // Skeleton in the shape of the payment rows.
            repeat(2) {
                Skeleton(
                    Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = "Loading saved payment preferences" },
                    shape = RvRadius.shapeCard,
                )
            }
        }
        store.methods.forEach { method ->
            val valid = PaymentMethodDraft.from(method).isValid()
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                ChoiceRow(selected = !tokensSelected && selectedID == method.id, enabled = enabled, onClick = { onSelect(method.id) }) {
                    PayIconTile(if (method.kind == PaymentMethod.Kind.UPI) "indianrupeesign.circle" else "creditcard")
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Text(method.label, style = RvType.body, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(method.detail, style = RvType.caption, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!valid) RvInlineError("Update this preference before checkout.", Modifier.weight(1f), warning = true)
                    else Spacer(Modifier.weight(1f))
                    TextAction("Edit", { editingMethod = method }, enabled = enabled, contentDescription = "Edit ${method.label}")
                }
            }
        }
        if (store.methods.isNotEmpty()) {
            ChoiceRow(selected = !tokensSelected && selectedID == null, enabled = enabled, onClick = { onSelect(null) }) {
                PayIconTile("rv.add")
                Text("Use a new UPI ID or card", style = RvType.body, color = Rv.Text, modifier = Modifier.weight(1f))
            }
        }
        if (selectedID == null && !tokensSelected) {
            PaymentMethodFields(draft, onChange = onDraftChange)
            Text(
                "Saved to your account for your next checkout. You can edit or remove it in Accounts & Settings.",
                style = RvType.caption,
                color = Rv.TextDim,
            )
        }
        store.errorMessage?.let {
            RvBanner(it, actionTitle = "Try again", onAction = { scope.launch { store.load() } })
        }
    }

    editingMethod?.let { method ->
        PaymentPreferenceEditor(method, onDismiss = { editingMethod = null })
    }
}

const val GATEWAY_CHOICE_TITLE = "Pay with UPI, card or netbanking"

@Composable
private fun TokensChoice(tokens: TokenOption, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    ChoiceRow(selected = selected, enabled = enabled && tokens.enabled, onClick = onSelect) {
        Box(Modifier.size(40.dp).clip(RvRadius.shapeThumb).background(Rv.Surface), contentAlignment = Alignment.Center) {
            RaveTokenSymbol(size = 20.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text("Rave Tokens", style = RvType.body, color = Rv.Text, maxLines = 1)
            Text(
                if (tokens.enabled) "${tokens.hint} · ${RaveTokens.number(tokens.balance)} in your wallet" else tokens.hint,
                style = RvType.caption.copy(fontFeatureSettings = "tnum"),
                color = Rv.TextDim,
                maxLines = 2,
            )
        }
    }
}

/** Dialog for adding or editing a saved payment preference. */
@Composable
fun PaymentPreferenceEditor(method: PaymentMethod?, onDismiss: () -> Unit) {
    val store = LocalPayments.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(PaymentMethodDraft.from(method)) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .widthIn(max = CheckoutMaxWidth)
                    .fillMaxWidth()
                    .clip(SheetShape)
                    .background(Rv.Surface1)
                    .border(1.dp, Rv.Hairline9, SheetShape)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = RvSpace.gutter, vertical = RvSpace.l),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (method == null) "Add payment preference" else "Edit payment preference",
                        style = RvType.title,
                        color = Rv.Text,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    RvIconButton("rv.close", contentDescription = "Cancel", onClick = onDismiss, enabled = !isSaving)
                }
                PaymentMethodFields(draft, editing = method != null) { draft = it }
                errorMessage?.let { RvInlineError(it) }
                RvButton(
                    "Save preference",
                    onClick = {
                        if (isSaving) return@RvButton
                        isSaving = true
                        errorMessage = null
                        scope.launch {
                            try {
                                store.save(draft)
                                onDismiss()
                            } catch (e: Exception) {
                                errorMessage = plainError(e, "Couldn't save this payment preference. Please retry.")
                            } finally {
                                isSaving = false
                            }
                        }
                    },
                    enabled = !store.isBusy && draft.isValid(),
                    loading = isSaving,
                    loadingTitle = "Saving…",
                    disabledReason = if (!isSaving && !draft.isValid()) "Fill in every field above first" else null,
                )
            }
        }
    }
}

// ───────────────────────── Test payment (no gateway yet) ─────────────────────────

enum class TestPaymentPhase { Review, Processing, Approved }

/** Simulated gateway time, so the flow feels like a real payment. */
const val TEST_PAYMENT_PROCESSING_MS = 1400L
/** How long the "approved" state shows before the confirmation screen. */
const val TEST_PAYMENT_APPROVED_MS = 900L

/**
 * Stand-in for a payment gateway until one is connected. It walks through review →
 * processing → approved without charging anything; the caller saves the order or
 * booking while it shows "processing". Draws over the checkout as a scrim plus a
 * bottom panel, inside the app window, so it respects the gesture-bar inset.
 */
@Composable
fun TestPaymentGateway(
    amount: Int,
    phase: TestPaymentPhase,
    onPay: () -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler { if (phase == TestPaymentPhase.Review) onCancel() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Rv.Scrim)
            .pointerInput(phase) { detectTapGestures { if (phase == TestPaymentPhase.Review) onCancel() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = CheckoutMaxWidth)
                .fillMaxWidth()
                .clip(RvRadius.shapeSheetTop)
                .background(Rv.Surface1)
                .border(1.dp, Rv.Hairline9, RvRadius.shapeSheetTop)
                .pointerInput(Unit) { detectTapGestures { } }
                .navigationBarsPadding()
                .padding(horizontal = RvSpace.gutter, vertical = RvSpace.xl)
                .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Chip("Test mode", background = Rv.Warning.copy(alpha = 0.16f), color = Rv.Warning)
                Text("RAVERS.IN Pay", style = RvType.label, color = Rv.TextMuted)
            }
            AnimatedContent(phase, label = "testPay") { p ->
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                ) {
                    when (p) {
                        TestPaymentPhase.Review -> {
                            Price(amount, style = RvType.displayL.copy(fontFeatureSettings = "tnum"))
                            Text(
                                "Payments are simulated until a gateway is connected. Tapping Pay approves this instantly and charges nothing.",
                                style = RvType.label,
                                color = Rv.TextMuted,
                                textAlign = TextAlign.Center,
                            )
                            RvButton("Pay ${Fmt.rupees(amount)}", onPay, leadingSymbol = "lock", loadingTitle = "Paying…")
                            RvButton("Cancel", onCancel, variant = RvButtonVariant.Ghost, height = 48.dp)
                        }
                        TestPaymentPhase.Processing -> {
                            RvSpinner(size = 24.dp)
                            Text(
                                "Processing Payment",
                                style = RvType.displayL,
                                color = Rv.Text,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text("Don't close the app.", style = RvType.label, color = Rv.TextMuted)
                        }
                        TestPaymentPhase.Approved -> {
                            Box(
                                Modifier.size(56.dp).clip(RvRadius.pill).background(Rv.Surface)
                                    .border(1.5.dp, Rv.Success, RvRadius.pill),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(RvIcons.of("rv.done"), null, tint = Rv.Success, modifier = Modifier.size(24.dp))
                            }
                            Text(
                                "Payment Approved",
                                style = RvType.displayL,
                                color = Rv.Text,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text("Test payment · no money charged", style = RvType.caption, color = Rv.TextDim)
                        }
                    }
                }
            }
        }
    }
}

/**
 * − n + for a quantity from 1 to [max]; [name] labels the buttons for TalkBack. One outlined pill
 * (2b: no fill, 1dp Hairline 14 ring, like the token pill) holds two 48dp Remove/Add glyphs and a
 * tabular count.
 */
@Composable
fun QuantityStepper(
    quantity: Int,
    name: String,
    enabled: Boolean,
    max: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
) {
    Row(
        Modifier.clip(RvRadius.shapePill).border(1.dp, Rv.Hairline14, RvRadius.shapePill),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RvIconButton(
            "rv.remove",
            contentDescription = "Decrease quantity of $name",
            onClick = onDecrement,
            iconSize = 20.dp,
            enabled = enabled && quantity > 1,
        )
        Text(
            "$quantity",
            style = RvType.bodyStrong.copy(fontFeatureSettings = "tnum"),
            color = Rv.Text,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .widthIn(min = 24.dp)
                .semantics { contentDescription = "Quantity $quantity" },
        )
        RvIconButton(
            "rv.add",
            contentDescription = "Increase quantity of $name",
            onClick = onIncrement,
            iconSize = 20.dp,
            enabled = enabled && quantity < max,
        )
    }
}
