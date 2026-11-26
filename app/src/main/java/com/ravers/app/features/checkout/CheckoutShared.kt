package com.ravers.app.features.checkout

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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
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
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvFrostedBar
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberRvHaze
import com.ravers.app.core.components.rvHazeSource
import com.ravers.app.core.model.PaymentMethod
import com.ravers.app.core.model.Product
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.launch

private val SheetShape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = RvRadius.l, topEnd = RvRadius.l)

/** Max content width for checkout forms on large screens. */
internal val CheckoutMaxWidth = 480.dp

/**
 * Checkout header: close button, a red mono eyebrow ("STEP 1/2 · ADDRESS") over a
 * Syne title, and a segmented progress rail when the flow has more than one step.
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
    Column(
        modifier.fillMaxWidth().statusBarsPadding().padding(start = RvSpace.gutter - RvSpace.xs, end = RvSpace.gutter, top = RvSpace.xs),
        verticalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircleIconButton("xmark", contentDescription = "Close checkout", enabled = closeEnabled, onClick = onClose)
            Spacer(Modifier.width(RvSpace.s))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Eyebrow(eyebrow, color = Rv.Red)
                Text(
                    title.uppercase(),
                    style = RvType.displayS,
                    color = Rv.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
            }
        }
        if (stepCount > 1) {
            Row(
                Modifier.fillMaxWidth().padding(start = RvSpace.xs).semantics { contentDescription = "Step $step of $stepCount" },
                horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
            ) {
                repeat(stepCount) { i ->
                    val color by animateColorAsState(if (i < step) Rv.Red else Rv.Border, RvMotion.tween(), label = "stepRail")
                    Box(Modifier.weight(1f).height(2.dp).clip(RvRadius.pill).background(color))
                }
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

/** Product line in a checkout summary: thumbnail, name, size/qty readout and line price. */
@Composable
fun CheckoutSummaryStrip(product: Product, size: String?, quantity: Int) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RvRadius.shapeM)
            .background(Rv.Surface)
            .border(1.dp, Rv.Hairline, RvRadius.shapeM)
            .semantics(mergeDescendants = true) {}
            .padding(RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RvImage(
            product.imageName,
            Modifier.size(width = 56.dp, height = 70.dp).clip(RvRadius.shapeS).background(Rv.Surface2),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            Text(product.name, style = RvType.titleS, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(size?.let { "SIZE $it" }, "QTY $quantity").joinToString(" · "),
                style = RvType.monoS,
                color = Rv.TextMuted,
            )
        }
        Price(product.price * quantity)
    }
}

/** Labelled input used by checkout and payment forms. */
@Composable
fun CheckoutField(
    title: String,
    text: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
    height: Dp = 52.dp,
    error: String? = null,
    onChange: (String) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val stroke by animateColorAsState(
        when {
            error != null -> Rv.Red
            focused -> Rv.BorderStrong
            else -> Rv.Border
        },
        RvMotion.tween(RvMotion.FAST),
        label = "fieldStroke",
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Eyebrow(title)
        Box(
            Modifier
                .fillMaxWidth()
                .height(height)
                .clip(RvRadius.shapeS)
                .background(Rv.Surface0)
                .border(1.dp, stroke, RvRadius.shapeS)
                .padding(horizontal = RvSpace.m + RvSpace.xxs),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (text.isEmpty()) Text(placeholder, style = RvType.body, color = Rv.TextDim)
            BasicTextField(
                value = text,
                onValueChange = onChange,
                singleLine = true,
                textStyle = RvType.body.copy(color = Rv.Text),
                cursorBrush = SolidColor(Rv.Red),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = keyboard == KeyboardType.Text),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        contentDescription = title
                        if (error != null) stateDescription = error
                    }
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        error?.let { Text(it, style = RvType.bodyS, color = Rv.Red) }
    }
}

/**
 * Segmented control with an animated red-tinted indicator. Each segment is a full
 * 48dp target that announces its role and selected state.
 *
 * - Concentric radii: the track is [RvRadius.m] with [RvSpace.xs] inner padding, so the
 *   indicator uses `RvRadius.m − RvSpace.xs`.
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
    val trackShape = RoundedCornerShape(RvRadius.m)
    val indicatorRadius = RvRadius.m - RvSpace.xs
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
    val fill = Rv.RedTint
    val stroke = Rv.Red.copy(alpha = 0.55f)
    Box(
        modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(Rv.Surface0)
            .border(1.dp, Rv.Hairline, trackShape)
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
                    val r = CornerRadius(indicatorRadius.toPx())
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
                val tint by animateColorAsState(if (isSelected) Rv.Text else Rv.TextDim, RvMotion.tween(RvMotion.FAST), label = "segmentTint")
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
                        label.uppercase(),
                        style = RvType.eyebrow,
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
            .background(if (selected) Rv.Red else Rv.Surface2)
            .padding(horizontal = RvSpace.xs + RvSpace.xxs, vertical = RvSpace.xxs),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = RvType.monoS, color = if (selected) Rv.OnRed else Rv.TextMuted, maxLines = 1, softWrap = false)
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
            .clip(RvRadius.shapeS)
            .background(Rv.Surface0)
            .border(1.dp, Rv.Border, RvRadius.shapeS)
            .semantics(mergeDescendants = true) { stateDescription = display(value) }
            .pressable(role = Role.DropdownList, pressedScale = 1f) { open = true }
            .padding(start = RvSpace.m + RvSpace.xxs, end = RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = RvType.body, color = Rv.TextMuted, modifier = Modifier.weight(1f))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Text(display(value), style = RvType.titleS, color = Rv.Text)
                Icon(RvIcons.of("chevron.down"), null, tint = Rv.Red, modifier = Modifier.size(18.dp))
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
            Text("Enter your UPI ID. Never enter a UPI PIN.", style = RvType.bodyS, color = Rv.TextMuted)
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
                style = RvType.bodyS,
                color = Rv.TextMuted,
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

/** A selectable row: radio semantics, red stroke when selected. */
@Composable
internal fun ChoiceRow(
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val stroke by animateColorAsState(if (selected) Rv.Red else Rv.Hairline, RvMotion.tween(RvMotion.FAST), label = "choiceStroke")
    val fill by animateColorAsState(if (selected) Rv.RedTint else Rv.Surface, RvMotion.tween(RvMotion.FAST), label = "choiceFill")
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RvRadius.shapeM)
            .background(fill)
            .border(1.dp, stroke, RvRadius.shapeM)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .pressable(enabled = enabled, role = Role.RadioButton, pressedScale = 0.985f, onClick = onClick)
            .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        RadioDot(selected)
    }
}

@Composable
private fun RadioDot(selected: Boolean) {
    Box(
        Modifier.size(20.dp).clip(RvRadius.pill).border(1.5.dp, if (selected) Rv.Red else Rv.BorderStrong, RvRadius.pill),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(10.dp).clip(RvRadius.pill).background(Rv.Red))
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
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            SectionHeader("Payment")
            if (tokens != null) TokensChoice(tokens, tokensSelected, enabled = true, onSelectTokens)
            ChoiceRow(selected = !tokensSelected, enabled = true, onClick = { onSelect(null) }) {
                Icon(RvIcons.of("creditcard"), null, tint = Rv.Red, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                    Text(GATEWAY_CHOICE_TITLE, style = RvType.titleS, color = Rv.Text, maxLines = 2)
                    Text("Choose how to pay on the next screen", style = RvType.bodyS, color = Rv.TextMuted, maxLines = 2)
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

    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        SectionHeader("Payment preference")
        if (tokens != null) TokensChoice(tokens, tokensSelected, enabled, onSelectTokens)
        if (store.isLoading && store.methods.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) { RvLoader(height = 20.dp, barWidth = 3.dp) }
        }
        store.methods.forEach { method ->
            val valid = PaymentMethodDraft.from(method).isValid()
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                ChoiceRow(selected = !tokensSelected && selectedID == method.id, enabled = enabled, onClick = { onSelect(method.id) }) {
                    Icon(
                        RvIcons.of(if (method.kind == PaymentMethod.Kind.UPI) "indianrupeesign.circle" else "creditcard"),
                        null,
                        tint = Rv.Red,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Text(method.label, style = RvType.titleS, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(method.detail, style = RvType.bodyS, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!valid) Text("Update this preference before checkout.", style = RvType.bodyS, color = Rv.Red, modifier = Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                    TextAction("EDIT", { editingMethod = method }, enabled = enabled)
                }
            }
        }
        if (store.methods.isNotEmpty()) {
            ChoiceRow(selected = !tokensSelected && selectedID == null, enabled = enabled, onClick = { onSelect(null) }) {
                Icon(RvIcons.of("plus"), null, tint = Rv.Red, modifier = Modifier.size(20.dp))
                Text("Use a new UPI ID or card", style = RvType.titleS, color = Rv.Text, modifier = Modifier.weight(1f))
            }
        }
        if (selectedID == null && !tokensSelected) {
            PaymentMethodFields(draft, onChange = onDraftChange)
            Text(
                "Saved to your account for your next checkout. You can edit or remove it in Accounts & Settings.",
                style = RvType.bodyS,
                color = Rv.TextDim,
            )
        }
        store.errorMessage?.let {
            RvBanner(it, actionTitle = "RETRY", onAction = { scope.launch { store.load() } })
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
        RaveTokenSymbol(size = 22.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text("Rave Tokens", style = RvType.titleS, color = Rv.Text, maxLines = 1)
            Text(tokens.hint, style = RvType.bodyS, color = if (tokens.enabled) Rv.TextMuted else Rv.TextDim, maxLines = 2)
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
                    .background(Rv.Surface)
                    .border(1.dp, Rv.Border, SheetShape)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = RvSpace.gutter, vertical = RvSpace.l),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Eyebrow("Payment preference", color = Rv.Red)
                        Text(
                            if (method == null) "ADD PREFERENCE" else "EDIT PREFERENCE",
                            style = RvType.displayS,
                            color = Rv.Text,
                            modifier = Modifier.semantics { heading() },
                        )
                    }
                    CircleIconButton("xmark", contentDescription = "Cancel", enabled = !isSaving, onClick = onDismiss)
                }
                PaymentMethodFields(draft, editing = method != null) { draft = it }
                errorMessage?.let { RvBanner(it) }
                RvButton(
                    "SAVE PREFERENCE",
                    onClick = {
                        if (isSaving) return@RvButton
                        isSaving = true
                        errorMessage = null
                        scope.launch {
                            try {
                                store.save(draft)
                                onDismiss()
                            } catch (e: Exception) {
                                errorMessage = e.message ?: "Couldn't save this payment preference. Please retry."
                            } finally {
                                isSaving = false
                            }
                        }
                    },
                    enabled = !store.isBusy && draft.isValid(),
                    loading = isSaving,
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
                .clip(RoundedCornerShape(topStart = RvRadius.l, topEnd = RvRadius.l))
                .background(Rv.Surface)
                .border(1.dp, Rv.Border, RoundedCornerShape(topStart = RvRadius.l, topEnd = RvRadius.l))
                .pointerInput(Unit) { detectTapGestures { } }
                .navigationBarsPadding()
                .padding(horizontal = RvSpace.gutter, vertical = RvSpace.xl)
                .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Chip("Test mode", background = Rv.Warning.copy(alpha = 0.16f), color = Rv.Warning)
                Eyebrow("RAVERS.IN Pay")
            }
            AnimatedContent(phase, label = "testPay") { p ->
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                ) {
                    when (p) {
                        TestPaymentPhase.Review -> {
                            Price(amount, style = RvType.price.copy(fontSize = RvType.displayL.fontSize, lineHeight = RvType.displayL.lineHeight))
                            Text(
                                "Payments are simulated until a gateway is connected. Tapping Pay approves this instantly and charges nothing.",
                                style = RvType.bodyS,
                                color = Rv.TextMuted,
                                textAlign = TextAlign.Center,
                            )
                            RvButton("PAY ${Fmt.rupees(amount)}", onPay, leadingSymbol = "lock.fill")
                            RvButton("Cancel", onCancel, variant = RvButtonVariant.Ghost, height = 48.dp)
                        }
                        TestPaymentPhase.Processing -> {
                            RvLoader(height = 36.dp, barWidth = 5.dp)
                            Text("PROCESSING PAYMENT…", style = RvType.eyebrow, color = Rv.Text)
                            Text("Don't close the app.", style = RvType.bodyS, color = Rv.TextDim)
                        }
                        TestPaymentPhase.Approved -> {
                            Box(
                                Modifier.size(72.dp).clip(RvRadius.pill).background(Rv.Success.copy(alpha = 0.14f))
                                    .border(1.dp, Rv.Success.copy(alpha = 0.5f), RvRadius.pill),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(RvIcons.of("checkmark"), null, tint = Rv.Success, modifier = Modifier.size(32.dp))
                            }
                            Text("PAYMENT APPROVED", style = RvType.displayS, color = Rv.Text)
                            Text("Test payment · no money charged", style = RvType.monoS, color = Rv.TextDim)
                        }
                    }
                }
            }
        }
    }
}

/** − n + for a quantity from 1 to [max]; [name] labels the buttons for TalkBack. */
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
        Modifier.clip(RvRadius.shapeS).background(Rv.Surface0).border(1.dp, Rv.Border, RvRadius.shapeS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(
            "minus",
            size = 32.dp,
            iconSize = 14.dp,
            background = Rv.Surface0,
            contentDescription = "Decrease quantity of $name",
            enabled = enabled && quantity > 1,
            onClick = onDecrement,
        )
        Text(
            "$quantity",
            style = RvType.mono,
            color = Rv.Text,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.widthIn(min = 24.dp).semantics { contentDescription = "Quantity $quantity" },
        )
        CircleIconButton(
            "plus",
            size = 32.dp,
            iconSize = 14.dp,
            background = Rv.Surface0,
            contentDescription = "Increase quantity of $name",
            enabled = enabled && quantity < max,
            onClick = onIncrement,
        )
    }
}
