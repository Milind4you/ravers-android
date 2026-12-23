package com.ravers.app.core.components

import com.ravers.app.core.theme.LocalReducedMotion
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

// ───────────────────────── Segmented control ─────────────────────────

/**
 * Segmented control (2–3 filters over one set of content: Today / Tomorrow / This weekend).
 * 2b, outlined because it sits on the page: a pill track with no fill and a 1dp Hairline 12 ring.
 * Segments are pills 40 tall inside a 48 touch row, Label 14 Muted; selected Surface 3 with a 10%
 * ring, Bone 600. Never red. Large fonts: a label wraps at its spaces onto a second line, and one
 * long word shrinks (down to 60%) rather than breaking, so "Community" never reads "Comm…". Every
 * segment grows to the tallest one.
 */
@Composable
fun RvSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Extra for one segment's touch box, by its index (the app tour lights one up). */
    segmentModifier: @Composable (Int) -> Modifier = { Modifier },
) {
    // The selected pill is drawn once behind the row and slides to the chosen segment (spring, no
    // bounce); under reduced motion it moves at once.
    val reduced = LocalReducedMotion.current
    val haptics = rememberHaptics()
    val target = selectedIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0)).toFloat()
    val pos = remember { Animatable(target) }
    LaunchedEffect(target, reduced) {
        if (reduced) pos.snapTo(target) else pos.animateTo(target, spring(dampingRatio = 0.9f, stiffness = 600f))
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(RvRadius.shapePill)
            .border(1.dp, Rv.Hairline12, RvRadius.shapePill)
            .padding(horizontal = RvSpace.xxs)
            .drawBehind {
                if (options.isEmpty()) return@drawBehind
                val seg = size.width / options.size
                val inX = RvSpace.xxs.toPx()
                val inY = RvSpace.xs.toPx()
                val w = seg - 2 * inX
                val h = size.height - 2 * inY
                val r = CornerRadius(h / 2, h / 2)
                val tl = Offset(pos.value * seg + inX, inY)
                drawRoundRect(Rv.Surface3, tl, Size(w, h), r)
                drawRoundRect(Rv.ControlStroke, tl, Size(w, h), r, style = Stroke(1.dp.toPx()))
            }
            .selectableGroup(),
    ) {
        options.forEachIndexed { i, label ->
            val selected = i == selectedIndex
            // The touch box is the full 48 row; the visible pill sits 4 in from the track and 4 from its neighbour.
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = RvSpace.touch)
                    .then(segmentModifier(i))
                    .semantics { this.selected = selected }
                    .pressable(role = Role.Tab, pressedScale = 1f, focusShape = RvRadius.shapePill) {
                        if (!selected) haptics.tick()
                        onSelect(i)
                    }
                    .padding(horizontal = RvSpace.xxs, vertical = RvSpace.xs),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(RvRadius.shapePill)
                        // 4 a side, so "This weekend" fits a third of a 360 screen on one line.
                        .padding(horizontal = RvSpace.xs, vertical = RvSpace.s),
                    contentAlignment = Alignment.Center,
                ) {
                    SegmentLabel(label, selected)
                }
            }
        }
    }
}

/** Up to two lines, wrapped only at spaces; shrinks while a word would break or the text overflows. */
@Composable
private fun SegmentLabel(label: String, selected: Boolean) {
    val base = if (selected) RvType.labelStrong else RvType.label
    var scale by remember(label) { mutableFloatStateOf(1f) }
    var ready by remember(label) { mutableStateOf(false) }
    Text(
        label,
        style = base.copy(fontSize = base.fontSize * scale, lineHeight = base.lineHeight * scale),
        color = if (selected) Rv.Text else Rv.TextMuted,
        maxLines = 2,
        textAlign = TextAlign.Center,
        overflow = TextOverflow.Ellipsis,
        // Skip drawing the in-between sizes.
        modifier = Modifier.drawWithContent { if (ready) drawContent() },
        onTextLayout = { r ->
            val ends = (0 until r.lineCount).map { r.getLineEnd(it) }
            if (segmentLabelNeedsShrink(label, ends, r.hasVisualOverflow) && scale > SEGMENT_MIN_SCALE) {
                scale = (scale - 0.08f).coerceAtLeast(SEGMENT_MIN_SCALE)
            } else {
                ready = true
            }
        },
    )
}

private const val SEGMENT_MIN_SCALE = 0.85f

/**
 * True when a segment label laid out with [lineEnds] (end offset of each line) overflows, or breaks
 * inside a word: every line but the last must end at a space.
 */
internal fun segmentLabelNeedsShrink(text: String, lineEnds: List<Int>, overflow: Boolean): Boolean {
    if (overflow) return true
    return lineEnds.dropLast(1).any { end ->
        val before = text.getOrNull(end - 1)
        val at = text.getOrNull(end)
        !(before?.isWhitespace() == true || at?.isWhitespace() == true)
    }
}

// ───────────────────────── Page tabs ─────────────────────────

/**
 * Tabs for sections of one page (Night / Venue / Passes / Group): 48 tall, equal width, Label 14;
 * selected Bone 600 with a 2dp bone bottom indicator; others Dim; 8% hairline under the row.
 */
@Composable
fun RvPageTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .drawBehind { drawLine(Rv.Hairline8, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1.dp.toPx()) }
            .selectableGroup(),
    ) {
        tabs.forEachIndexed { i, label ->
            val selected = i == selectedIndex
            val indicator by animateColorAsState(if (selected) Rv.Bone else Color.Transparent, RvMotion.tween(RvMotion.MICRO), label = "tabInd")
            Box(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .semantics { this.selected = selected }
                    .pressable(role = Role.Tab, pressedScale = 1f, focusShape = RvRadius.shapeThumb) { onSelect(i) }
                    .drawBehind {
                        val h = 2.dp.toPx()
                        drawRect(indicator, topLeft = Offset(0f, size.height - h), size = androidx.compose.ui.geometry.Size(size.width, h))
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = if (selected) RvType.labelStrong else RvType.label,
                    color = if (selected) Rv.Text else Rv.TextDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ───────────────────────── List rows ─────────────────────────

/** 40dp icon tile (radius 12, Surface 2) with a 20 icon. */
@Composable
fun RvIconTile(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = Rv.Text) {
    Box(Modifier.then(modifier).size(40.dp).clip(RvRadius.shapeThumb).background(Rv.Surface), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/**
 * List row: min 64, optional 40dp icon tile ([symbol] or [icon]), gap 14, [title] Body 16,
 * [subtitle] Caption Dim, trailing 20 chevron Dim (when [onClick] is set and [trailing] is null) or
 * [trailing] (e.g. a value text or an [RvSwitch]). [destructive]: Signal-text title and icon.
 * [showDivider] draws the 7% hairline under the row (between rows). Pressed: bone 12% layer.
 */
@Composable
fun RvListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    symbol: String? = null,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    showChevron: Boolean = true,
    showDivider: Boolean = false,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val titleColor = when {
        !enabled -> Rv.TextDim
        destructive -> Rv.RedText
        else -> Rv.Text
    }
    val glyph = icon ?: symbol?.let { RvIcons.of(it) }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clip(RvRadius.shapeControl)
                .background(if (pressed) Rv.StateLayer else Color.Transparent)
                .then(
                    if (onClick != null) Modifier.pressable(enabled = enabled, onClickLabel = onClickLabel, pressedScale = 1f, interactionSource = interaction, onClick = onClick)
                    else Modifier.semantics(mergeDescendants = true) {},
                )
                .padding(vertical = RvSpace.s),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            glyph?.let { RvIconTile(it, tint = if (destructive) Rv.RedText else Rv.Text) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = RvType.body, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                subtitle?.let { Text(it, style = RvType.caption, color = Rv.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            when {
                trailing != null -> trailing()
                onClick != null && showChevron && !destructive -> Icon(RvIcons.ChevronRight, null, tint = Rv.TextDim, modifier = Modifier.size(20.dp))
            }
        }
        if (showDivider) RvDivider()
    }
}

/** A list row whose trailing control is an [RvSwitch]; the whole row toggles (one TalkBack stop). */
@Composable
fun RvSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    symbol: String? = null,
    enabled: Boolean = true,
    showDivider: Boolean = false,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .semantics(mergeDescendants = true) {
                    role = Role.Switch
                    toggleableState = ToggleableState(checked)
                    if (!enabled) disabled()
                }
                .pressable(enabled = enabled, role = Role.Switch, pressedScale = 1f) { onCheckedChange(!checked) }
                .padding(vertical = RvSpace.s),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            symbol?.let { RvIconTile(RvIcons.of(it)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = RvType.body, color = if (enabled) Rv.Text else Rv.TextDim)
                subtitle?.let { Text(it, style = RvType.caption, color = Rv.TextDim) }
            }
            RvSwitch(checked, onCheckedChange = null, enabled = enabled)
        }
        if (showDivider) RvDivider()
    }
}

// ───────────────────────── Switch ─────────────────────────

/**
 * Switch, 52×32 (48 touch). On: Bone track, 24 black thumb. Off: 2dp Dim outline track, 16 Dim
 * thumb. Pass [onCheckedChange] = null when a parent row handles the toggle.
 */
@Composable
fun RvSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val thumb by animateDpAsState(if (checked) 24.dp else 16.dp, RvMotion.tween(RvMotion.MICRO), label = "thumb")
    // Thumb left edge: on 52 - 4 - 24 = 24, off (32 - 16) / 2 = 8.
    val x by animateDpAsState(if (checked) 24.dp else 8.dp, RvMotion.tween(RvMotion.MICRO), label = "thumbX")
    val track by animateColorAsState(if (checked) Rv.Bone else Color.Transparent, RvMotion.tween(RvMotion.MICRO), label = "track")
    Box(
        modifier
            .heightIn(min = RvSpace.touch)
            .then(
                if (onCheckedChange != null) {
                    Modifier
                        .semantics {
                            contentDescription?.let { this.contentDescription = it }
                            toggleableState = ToggleableState(checked)
                        }
                        .pressable(enabled = enabled, role = Role.Switch, pressedScale = 0.96f, focusShape = CircleShape) { onCheckedChange(!checked) }
                } else Modifier.clearAndSetSemantics { },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(width = 52.dp, height = 32.dp)
                .clip(CircleShape)
                .background(track)
                .then(if (!checked) Modifier.border(2.dp, Rv.TextDim, CircleShape) else Modifier)
                .then(if (!enabled) Modifier.background(Color.Black.copy(alpha = 0.4f)) else Modifier),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .offset(x = x)
                    .size(thumb)
                    .clip(CircleShape)
                    .background(if (checked) Rv.Ink else Rv.TextDim),
            )
        }
    }
}

// ───────────────────────── Text field ─────────────────────────

/**
 * Text field (2a): [label] above (Label 500 Muted), field 52 tall, radius 16, Surface 1, 12% ring,
 * Body text. Focused: 2dp Bone ring. [error]: 2dp Signal-text ring + helper in Signal text.
 * [warning]: 2dp Warning ring + helper in Warning. Disabled: transparent, 7% ring, Dim text.
 * [helper]: Caption Dim below. Pick the right [keyboardOptions] per field, and [autofill] when the phone
 * may already know the value.
 */
@Composable
fun RvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    helper: String? = null,
    error: String? = null,
    warning: String? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leadingSymbol: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    interactionSource: MutableInteractionSource? = null,
    autofill: RvAutofill? = null,
) {
    val interaction = interactionSource ?: remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val (ringColor, ringWidth) = when {
        !enabled -> Rv.Hairline7 to 1.dp
        error != null -> Rv.RedText to 2.dp
        warning != null -> Rv.Warning to 2.dp
        focused -> Rv.Bone to 2.dp
        else -> Rv.Hairline12 to 1.dp
    }
    val ring by animateColorAsState(ringColor, RvMotion.tween(RvMotion.MICRO), label = "ring")
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        label?.let { Text(it, style = RvType.label, color = if (enabled) Rv.TextMuted else Rv.TextDim) }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            readOnly = readOnly,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            textStyle = RvType.body.copy(color = if (enabled) Rv.Text else Rv.TextDim),
            cursorBrush = SolidColor(Rv.Text),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = visualTransformation,
            interactionSource = interaction,
            modifier = Modifier
                .fillMaxWidth()
                .rvAutofill(autofill, onValueChange)
                .semantics {
                    label?.let { this.contentDescription = it }
                    (error ?: warning)?.let { this.error(it) }
                },
            decorationBox = { inner ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RvRadius.shapeControl)
                        .background(if (enabled) Rv.Surface1 else Color.Transparent)
                        .border(ringWidth, ring, RvRadius.shapeControl)
                        .padding(horizontal = RvSpace.l, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                ) {
                    leadingSymbol?.let { Icon(RvIcons.of(it), null, tint = Rv.TextMuted, modifier = Modifier.size(20.dp)) }
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty() && placeholder != null) Text(placeholder, style = RvType.body, color = Rv.TextDim, maxLines = 1)
                        inner()
                    }
                    trailing?.invoke()
                }
            },
        )
        when {
            error != null -> RvInlineError(error)
            warning != null -> RvInlineError(warning, warning = true)
            helper != null -> Text(helper, style = RvType.caption, color = Rv.TextDim)
        }
    }
}

/**
 * A read-only field that opens a picker (date, time, city): looks like [RvTextField] with a
 * trailing icon ([symbol], e.g. "rv.date", "rv.time", "rv.expand"). Shows [placeholder] in Dim when
 * [value] is null.
 */
@Composable
fun RvPickerField(
    value: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "Choose",
    symbol: String = "rv.expand",
    helper: String? = null,
    error: String? = null,
    enabled: Boolean = true,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        label?.let { Text(it, style = RvType.label, color = if (enabled) Rv.TextMuted else Rv.TextDim) }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(RvRadius.shapeControl)
                .background(if (enabled) Rv.Surface1 else Color.Transparent)
                .border(if (error != null) 2.dp else 1.dp, if (error != null) Rv.RedText else if (enabled) Rv.Hairline12 else Rv.Hairline7, RvRadius.shapeControl)
                .semantics {
                    stateDescription = value ?: placeholder
                    error?.let { error(it) }
                }
                .pressable(enabled = enabled, onClickLabel = label?.let { "Change $it" }, pressedScale = 1f, onClick = onClick)
                .padding(horizontal = RvSpace.l, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                value ?: placeholder,
                style = RvType.body.copy(fontFeatureSettings = "tnum"),
                color = when {
                    !enabled -> Rv.TextDim
                    value == null -> Rv.TextDim
                    else -> Rv.Text
                },
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(RvIcons.of(symbol), null, tint = Rv.TextMuted, modifier = Modifier.size(20.dp))
        }
        when {
            error != null -> RvInlineError(error)
            helper != null -> Text(helper, style = RvType.caption, color = Rv.TextDim)
        }
    }
}
