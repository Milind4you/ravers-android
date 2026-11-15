package com.ravers.app.core.components.door

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.theme.Dl
import com.ravers.app.core.theme.DlMotion
import com.ravers.app.core.theme.DlType
import com.ravers.app.core.theme.LocalReducedMotion

/*
 * Doorlight components (Phase 3 "Components and states" board). Read animated values only in
 * draw or layout lambdas. A press brightens; nothing scales. No blur anywhere.
 */

// ───────────────────────── press and exposure ─────────────────────────

/**
 * Doorlight press: no ripple, no scale. While pressed, [pressedFill] fades in behind the content
 * (120 ms in, 220 ms out). Use for rows, cells and icon buttons.
 */
fun Modifier.dlPress(
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
    pressedFill: Color = Dl.Lift2,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val p by animateFloatAsState(
        if (pressed && enabled) 1f else 0f,
        DlMotion.tween(reduced, if (pressed) DlMotion.PRESS_IN else DlMotion.PRESS_OUT),
        label = "dlPress",
    )
    this
        .drawBehind { if (p > 0f) drawRect(pressedFill, alpha = p) }
        .clickable(interaction, indication = null, enabled = enabled, role = role, onClickLabel = onClickLabel, onClick = onClick)
}

/**
 * Light follows focus: the item in focus is fully exposed, the rest sit at [Dl.DIM].
 * [exposure] is read in the draw phase, so scrubbing with a finger never recomposes.
 */
fun Modifier.exposure(exposure: () -> Float): Modifier = graphicsLayer { alpha = exposure().coerceIn(0f, 1f) }

/** Animated exposure for a focused or unfocused item (320 ms ease-out). */
@Composable
fun rememberExposure(focused: Boolean): () -> Float {
    val reduced = LocalReducedMotion.current
    val a by animateFloatAsState(if (focused) 1f else Dl.DIM, DlMotion.tween(reduced, DlMotion.EXPOSE), label = "exposure")
    return { a }
}

/** A photo arriving: opacity 0 to 1 over 420 ms (brightness is folded into opacity on black). */
fun Modifier.develop(key: Any? = Unit): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val a = remember(key) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(key, reduced) { a.animateTo(1f, DlMotion.tween(reduced, DlMotion.DEVELOP)) }
    graphicsLayer { alpha = a.value }
}

/** First-show stagger for list rows: 40 ms per row, 240 ms each, at most 6 rows. */
fun Modifier.dlStagger(index: Int, play: Boolean = true): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val a = remember { Animatable(if (!play || reduced || index >= DlMotion.STAGGER_MAX) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (a.value < 1f) {
            kotlinx.coroutines.delay(DlMotion.STAGGER * index)
            a.animateTo(1f, tween(DlMotion.STAGGER_ITEM, easing = DlMotion.EaseOut))
        }
    }
    graphicsLayer { alpha = a.value }
}

/**
 * Photo fades into black: bottom fade (top [solid] untouched). Drawn as a black overlay rather than
 * an alpha mask, so no offscreen layer is needed; on the black room the result is identical.
 */
fun Modifier.fadeBottom(solid: Float = 0.52f, end: Float = 0.96f): Modifier = this.drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(solid to Color.Transparent, end to Color.Black, startY = 0f, endY = size.height))
}

/** Photo fades in from black at the top and out at the bottom (black overlay, no offscreen layer). */
fun Modifier.fadeTopBottom(): Modifier = this.drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(0f to Color.Black, 0.14f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color.Black))
}

/** Status bar scrim over photos: 190dp black at 72% fading to clear. */
@Composable
fun BoxScope.DlTopScrim(height: Dp = 190.dp) {
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(height).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent))))
}

/** Bottom fade that content scrolls under, behind the dock or a bottom bar. */
@Composable
fun BoxScope.DlBottomFade(height: Dp = 132.dp) {
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(height).background(Brush.verticalGradient(0f to Color.Transparent, 0.62f to Color.Black)))
}

// ───────────────────────── icons ─────────────────────────

@Composable
fun DlGlyph(symbol: String, modifier: Modifier = Modifier, tint: Color = Dl.Bone, size: Dp = 22.dp) {
    Icon(RvIcons.of(symbol), null, tint = tint, modifier = modifier.size(size))
}

/** 48dp target, 22dp glyph, no fill. Optional count badge in UV. */
@Composable
fun DlIconButton(
    symbol: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Dl.Bone,
    enabled: Boolean = true,
    badge: Int = 0,
) {
    Box(
        modifier
            .size(Dl.Target)
            .clip(CircleShape)
            .semantics { this.contentDescription = if (badge > 0) "$contentDescription, $badge" else contentDescription }
            .dlPress(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DlGlyph(symbol, tint = if (enabled) tint else Dl.Ash)
        if (badge > 0) DlBadge(badge, Modifier.align(Alignment.TopEnd).offset(x = (-6).dp, y = 6.dp))
    }
}

@Composable
fun DlBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier.sizeIn(minWidth = 17.dp, minHeight = 17.dp).clip(CircleShape).background(Dl.Uv).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) { Text(count.coerceAtMost(99).toString(), style = DlType.micro.copy(fontSize = DlType.micro.fontSize * 0.92f), color = Dl.OnPearl) }
}

// ───────────────────────── buttons ─────────────────────────

/**
 * The one filled button per screen (pearl, 56dp pill). Pressed and busy dim the fill; disabled is
 * an outline with ash text so it stays readable. [busyText] replaces the label while [loading].
 */
@Composable
fun DlButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    symbol: String? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    busyText: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val active = enabled && !loading
    val fill by animateColorAsState(
        when {
            !enabled && !loading -> Color.Transparent
            pressed || loading -> Dl.PearlPressed
            else -> Dl.Pearl
        },
        DlMotion.tween(reduced, if (pressed) DlMotion.PRESS_IN else DlMotion.PRESS_OUT), label = "dlButton",
    )
    val content = if (!enabled && !loading) Dl.Ash else Dl.OnPearl
    val label = if (loading && busyText != null) busyText else text
    Row(
        modifier
            .heightIn(min = 56.dp)
            .clip(Dl.Pill)
            .background(fill)
            .then(if (!enabled && !loading) Modifier.border(1.dp, Dl.Seam2, Dl.Pill) else Modifier)
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
                if (loading) stateDescription = busyText ?: "Working"
                if (!active) disabled()
            }
            .clickable(interaction, indication = null, enabled = active, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading && busyText == null) DlBusyBars(color = content)
        else {
            if (symbol != null && !loading) DlGlyph(symbol, tint = content, size = 18.dp)
            Text(label, style = DlType.button, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

/** Outline pill on black. Pressed fills with lift-2. */
@Composable
fun DlGhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    symbol: String? = null,
    enabled: Boolean = true,
    height: Dp = 56.dp,
) {
    Row(
        modifier
            .heightIn(min = maxOf(height, Dl.Target))
            .clip(Dl.Pill)
            .border(1.dp, Dl.Seam2, Dl.Pill)
            .semantics(mergeDescendants = true) { if (!enabled) disabled() }
            .dlPress(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val c = if (enabled) Dl.Bone else Dl.Ash
        if (symbol != null) DlGlyph(symbol, tint = c, size = 18.dp)
        Text(text, style = DlType.button, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Underlined text link, 48dp target. */
@Composable
fun DlLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Dl.Bone, enabled: Boolean = true) {
    Box(
        modifier.heightIn(min = Dl.Target).semantics { role = Role.Button; if (!enabled) disabled() }
            .clickable(remember { MutableInteractionSource() }, null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text, style = DlType.strong, color = if (enabled) color else Dl.Ash,
            modifier = Modifier.drawBehind {
                val y = size.height + 4.dp.toPx()
                drawLine(Dl.Seam2, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            },
        )
    }
}

/** Five quiet bars for a busy pearl button when no busy label exists. */
@Composable
fun DlBusyBars(color: Color = Dl.OnPearl, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val t = rememberInfiniteTransition(label = "busy")
    val phase = if (reduced) null else t.animateFloat(0f, 1f, infiniteRepeatable(tween(900)), label = "busyPhase")
    Row(modifier.height(18.dp).semantics { contentDescription = "Working" }, horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(5) { i ->
            Box(
                Modifier.width(3.dp).height(18.dp).graphicsLayer {
                    val p = phase?.value ?: 0.35f
                    scaleY = 0.3f + 0.7f * (0.5f + 0.5f * kotlin.math.sin((p + i / 5f) * 2f * Math.PI).toFloat())
                }.clip(CircleShape).background(color),
            )
        }
    }
}

// ───────────────────────── top bar, tabs ─────────────────────────

/**
 * 56dp top bar under the status bar. [onBack] adds a back button on the left. [title] in title
 * style; [actions] on the right. Nothing but a scrim may sit in the status bar inset.
 */
@Composable
fun DlTopBar(
    modifier: Modifier = Modifier,
    title: String? = null,
    onBack: (() -> Unit)? = null,
    backSymbol: String = "chevron.left",
    backLabel: String = "Back",
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().statusBarsPadding().height(Dl.TopBar)
            .padding(start = if (onBack != null) 8.dp else Dl.Margin, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) DlIconButton(backSymbol, backLabel, onBack)
        if (title != null) Text(title, style = DlType.title, color = Dl.Bone, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() })
        else Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Text tabs: the selected one is bone with a 2dp seam under it. Counts follow in ash. */
@Composable
fun DlTabs(
    items: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    counts: List<Int?> = emptyList(),
    gap: Dp = 22.dp,
) {
    Row(modifier.semantics { role = Role.Tab }, horizontalArrangement = Arrangement.spacedBy(gap)) {
        items.forEachIndexed { i, label ->
            val on = i == selected
            val reduced = LocalReducedMotion.current
            val line by animateFloatAsState(if (on) 1f else 0f, DlMotion.seam(reduced), label = "tabSeam")
            Row(
                Modifier.heightIn(min = Dl.Target)
                    .semantics(mergeDescendants = true) { this.selected = on; role = Role.Tab }
                    .clickable(remember { MutableInteractionSource() }, null) { onSelect(i) }
                    .drawBehind {
                        if (line > 0f) {
                            val y = size.height - 8.dp.toPx()
                            val w = size.width * line
                            drawLine(Dl.Bone, Offset((size.width - w) / 2f, y), Offset((size.width + w) / 2f, y), 2.dp.toPx())
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = DlType.body.copy(fontWeight = if (on) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Medium), color = if (on) Dl.Bone else Dl.Ash, maxLines = 1)
                counts.getOrNull(i)?.let { Text("  $it", style = DlType.body, color = Dl.Ash, maxLines = 1) }
            }
        }
    }
}

// ───────────────────────── rows, seams, label and value ─────────────────────────

@Composable
fun DlSeam(modifier: Modifier = Modifier, strong: Boolean = false) {
    Box(modifier.fillMaxWidth().height(1.dp).background(if (strong) Dl.Seam2 else Dl.Seam))
}

/** Dashed 1dp perforation (passes). */
@Composable
fun DlPerforation(modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().height(1.dp).drawBehind {
            drawLine(Dl.Seam2, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        },
    )
}

/**
 * A row: no card, a seam under it, 64dp minimum. [onClick] makes it pressable (lift-2 fill).
 * [chevron] adds a trailing chevron. Leading and trailing slots are optional.
 */
@Composable
fun DlRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    chevron: Boolean = false,
    titleColor: Color = Dl.Bone,
    topSeam: Boolean = false,
    minHeight: Dp = 64.dp,
    onClick: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        if (topSeam) DlSeam()
        Row(
            Modifier.fillMaxWidth().heightIn(min = minHeight)
                .then(if (onClick != null) Modifier.semantics(mergeDescendants = true) {}.dlPress(onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, style = DlType.strong, color = titleColor)
                if (subtitle != null) Text(subtitle, style = DlType.label, color = Dl.Ash, modifier = Modifier.padding(top = 2.dp))
            }
            trailing?.invoke()
            if (chevron) DlGlyph("chevron.right", tint = Dl.Ash, size = 20.dp)
        }
        DlSeam()
    }
}

/** Label above value. */
@Composable
fun DlKeyValue(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = Dl.Bone, valueStyle: TextStyle = DlType.strong) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = DlType.label, color = Dl.Ash)
        Text(value, style = valueStyle, color = valueColor, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Section heading: title style, optional trailing action link. */
@Composable
fun DlSectionTitle(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = Dl.Target), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = DlType.title, color = Dl.Bone, modifier = Modifier.weight(1f).semantics { heading() })
        if (action != null && onAction != null) DlLink(action, onAction)
    }
}

// ───────────────────────── field chrome ─────────────────────────

/**
 * Field chrome: label above, seam below. Wrap the real `BasicTextField` (or a picker) in
 * [content]; state comes from the caller. Focused = 2dp bone seam; error = 2dp sodium seam plus
 * an icon and the message.
 */
@Composable
fun DlField(
    label: String,
    modifier: Modifier = Modifier,
    focused: Boolean = false,
    error: String? = null,
    helper: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val seamColor by animateColorAsState(
        when { error != null -> Dl.Sodium; focused -> Dl.Bone; else -> Dl.Seam2 },
        DlMotion.tween(reduced, DlMotion.PRESS_OUT), label = "fieldSeam",
    )
    val seamWidth by animateDpAsState(if (error != null || focused) 2.dp else 1.dp, DlMotion.tween(reduced, DlMotion.PRESS_OUT), label = "fieldSeamW")
    Column(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .drawBehind { val w = seamWidth.toPx(); drawLine(seamColor, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w) }
                .padding(top = 8.dp, bottom = 10.dp),
        ) {
            Text(label, style = DlType.label, color = if (focused) Dl.Bone else Dl.Ash)
            Box(Modifier.fillMaxWidth().padding(top = 2.dp), content = content)
        }
        if (error != null) DlInlineError(error, Modifier.padding(top = 6.dp))
        else if (helper != null) Text(helper, style = DlType.label, color = Dl.Ash, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Sodium icon and words. */
@Composable
fun DlInlineError(message: String, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        DlGlyph("exclamationmark.triangle", tint = Dl.Sodium, size = 16.dp)
        Text(message, style = DlType.label, color = Dl.Sodium)
    }
}

// ───────────────────────── cells, switch, radio ─────────────────────────

/** Single-choice cell (sizes, quantities). 48dp minimum, 4dp corners. */
@Composable
fun DlCell(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    available: Boolean = true,
    flagged: Boolean = false,
) {
    val reduced = LocalReducedMotion.current
    val fill by animateColorAsState(if (selected) Dl.Bone else Color.Transparent, DlMotion.tween(reduced, DlMotion.PRESS_IN), label = "cellFill")
    Box(
        modifier.sizeIn(minWidth = Dl.Target, minHeight = Dl.Target)
            .clip(Dl.CellShape)
            .background(fill)
            .then(
                when {
                    selected -> Modifier
                    flagged -> Modifier.border(1.dp, Dl.Sodium, Dl.CellShape)
                    !available -> Modifier.drawBehind {
                        drawRoundRect(Dl.Seam2, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))), cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                    }
                    else -> Modifier.border(1.dp, Dl.Seam2, Dl.CellShape)
                },
            )
            .semantics { this.selected = selected; role = Role.RadioButton; if (!available) disabled() }
            .dlPress(enabled = available, role = null, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = DlType.strong,
            color = when { selected -> Dl.OnPearl; !available -> Dl.Ash; else -> Dl.Bone },
            textDecoration = if (!available) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
        )
    }
}

/** Visual switch (52 x 32). Put the whole row's `toggleable` on the parent. */
@Composable
fun DlSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val x by animateDpAsState(if (checked) 25.dp else 5.dp, DlMotion.seam(reduced), label = "switchX")
    Box(
        modifier.size(52.dp, 32.dp).clip(CircleShape)
            .background(if (checked) Dl.Bone else Color.Transparent)
            .border(1.dp, if (checked) Dl.Bone else Dl.Seam2, CircleShape),
    ) {
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(x.roundToPx(), 5.dp.roundToPx()) }.size(20.dp).clip(CircleShape).background(if (checked) Dl.Black else Dl.Ash))
    }
}

/** Visual radio dot. */
@Composable
fun DlRadio(selected: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.size(22.dp).border(1.5.dp, if (selected) Dl.Bone else Dl.Seam2, CircleShape), contentAlignment = Alignment.Center) {
        if (selected) Box(Modifier.size(12.dp).clip(CircleShape).background(Dl.Bone))
    }
}

// ───────────────────────── notices, stamp, loading ─────────────────────────

/** Notice between seams: sodium icon for trouble, title and body, optional action link. */
@Composable
fun DlNote(
    message: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    symbol: String = "exclamationmark.triangle",
    iconTint: Color = Dl.Sodium,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        DlSeam()
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DlGlyph(symbol, tint = iconTint, size = 20.dp, modifier = Modifier.padding(top = 1.dp))
            Column(Modifier.weight(1f)) {
                if (title != null) Text(title, style = DlType.strong, color = Dl.Bone)
                Text(message, style = DlType.body, color = Dl.Bone2)
                if (action != null && onAction != null) DlLink(action, onAction)
            }
        }
        DlSeam()
    }
}

/**
 * The UV entry stamp: marks a pass that is yours and valid. Lands once with [play]: scale 1.35 to 1
 * in 180 ms, glow to 100% in 400 ms then 60%. Under reduced motion it appears without scaling.
 */
@Composable
fun DlStamp(top: String, middle: String, bottom: String, modifier: Modifier = Modifier, play: Boolean = false, size: Dp = 104.dp) {
    val reduced = LocalReducedMotion.current
    val animate = play && !reduced
    val scale = remember { Animatable(if (animate) 1.35f else 1f) }
    val alpha = remember { Animatable(if (animate) 0f else 1f) }
    val glow = remember { Animatable(if (animate) 0f else 0.6f) }
    LaunchedEffect(animate) {
        if (animate) {
            kotlinx.coroutines.coroutineScope {
                launch { alpha.animateTo(1f, tween(60)) }
                launch { scale.animateTo(1f, tween(180, easing = DlMotion.EaseStamp)) }
                launch { glow.animateTo(1f, tween(400)); glow.animateTo(0.6f, tween(500)) }
            }
        }
    }
    Box(
        modifier.size(size).rotate(-11f)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value; this.alpha = alpha.value }
            .drawBehind {
                val r = this.size.minDimension / 2f
                drawCircle(Brush.radialGradient(listOf(Dl.UvGlow.copy(alpha = 0.55f * glow.value), Color.Transparent), radius = r * 1.35f), radius = r * 1.35f)
                drawCircle(Dl.Uv, radius = r - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                drawCircle(Dl.Uv.copy(alpha = 0.7f), radius = r - 7.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }
            .clearAndSetSemantics { contentDescription = "Entry stamp, $top $middle $bottom" },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(top, style = DlType.micro.copy(fontFamily = DlType.s.fontFamily, fontSize = DlType.label.fontSize), color = Dl.UvInk)
            Text(middle, style = DlType.s.copy(fontSize = DlType.s.fontSize * 0.74f), color = Dl.UvInk)
            Text(bottom, style = DlType.micro.copy(fontFamily = DlType.s.fontFamily, fontSize = DlType.label.fontSize), color = Dl.UvInk)
        }
    }
}

/** Underexposed loading block: lift on black, breathing .5 to 1 over 1400 ms; still under reduced motion. */
@Composable
fun DlSkeleton(modifier: Modifier = Modifier, text: Boolean = false) {
    val reduced = LocalReducedMotion.current
    val t = rememberInfiniteTransition(label = "breath")
    val a = if (reduced) null else t.animateFloat(0.5f, 1f, infiniteRepeatable(tween(DlMotion.BREATH, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse), label = "breathA")
    Box(
        modifier.graphicsLayer { alpha = a?.value ?: 0.75f }
            .clip(if (text) CircleShape else androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
            .background(Dl.Lift2)
            .then(if (text) Modifier.height(14.dp) else Modifier),
    )
}

// ───────────────────────── bars, sheet ─────────────────────────

/** Sticky bottom action bar for screens without the dock: fades content under it. */
@Composable
fun DlBottomBar(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.34f to Color.Black))
            .navigationBarsPadding()
            .padding(start = Dl.Margin, end = Dl.Margin, top = 16.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Sheet body look: lift fill, 20dp top corners, a strong seam on top, the 36 x 4 handle. */
@Composable
fun DlSheetSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(Dl.SheetShape).background(Dl.Lift)
            .border(BorderStroke(1.dp, Dl.Seam2), Dl.SheetShape)
            .padding(start = Dl.Margin, end = Dl.Margin, top = 12.dp, bottom = 28.dp),
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).size(36.dp, 4.dp).clip(CircleShape).background(Dl.Seam2))
        Spacer(Modifier.height(16.dp))
        content()
    }
}

/** Big screen title (display M). */
@Composable
fun DlScreenTitle(text: String, modifier: Modifier = Modifier, style: TextStyle = DlType.m) {
    Text(text, style = style, color = Dl.Bone, modifier = modifier.semantics { heading() })
}

/**
 * Colour filter for the wordmark: alpha = r + g + b, so the art's black ground becomes
 * transparent while the white letters and red triangles stay fully opaque. Lets the seam of
 * light pass behind the logo on black.
 */
val LogoKnockout: androidx.compose.ui.graphics.ColorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
    androidx.compose.ui.graphics.ColorMatrix(
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            1f, 1f, 1f, 0f, 0f,
        ),
    ),
)
