package com.ravers.app.core.components

import com.ravers.app.features.onboarding.tourSpot
import com.ravers.app.features.onboarding.TourSpot
import com.ravers.app.features.onboarding.LocalTour
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/**
 * Button looks (direction 2b). Every variant is a full pill.
 * - Primary: Button red fill, Ink label. The one main action on a screen.
 * - Secondary: Bone fill, Ink label; pressed dims to Muted.
 * - Outline: transparent, 1dp Hairline 14 ring, Bone label.
 * - Ghost: transparent, Bone label.
 * - Destructive: transparent, red label and a thin red ring.
 */
enum class RvButtonVariant { Primary, Secondary, Outline, Ghost, Destructive }

/** 52dp regular (Body 600) or 40dp small (Label 600). Both keep a 48dp touch target. */
enum class RvButtonSize { Regular, Small }

/** Resolved colours for one button state. [ring] is null when the variant draws no outline. */
internal data class ButtonColors2b(val fill: Color, val label: Color, val ring: Color?)

/** Fill, label and ring for an enabled [variant], [pressed] or at rest. Disabled is drawn separately. */
internal fun buttonColors(variant: RvButtonVariant, pressed: Boolean): ButtonColors2b = when (variant) {
    RvButtonVariant.Primary -> ButtonColors2b(
        fill = if (pressed) Rv.RedDeep else Rv.ButtonRed,
        label = if (pressed) Rv.Bone else Rv.Ink,
        ring = null,
    )
    RvButtonVariant.Secondary -> ButtonColors2b(
        fill = if (pressed) Rv.Muted else Rv.Bone,
        label = Rv.Ink,
        ring = null,
    )
    RvButtonVariant.Outline -> ButtonColors2b(
        fill = if (pressed) Rv.StateLayer else Color.Transparent,
        label = Rv.Bone,
        ring = if (pressed) Rv.BorderStrong else Rv.Hairline14,
    )
    RvButtonVariant.Ghost -> ButtonColors2b(
        fill = if (pressed) Rv.StateLayer else Color.Transparent,
        label = Rv.Bone,
        ring = null,
    )
    RvButtonVariant.Destructive -> ButtonColors2b(
        fill = if (pressed) Rv.ButtonRed.copy(alpha = 0.14f) else Color.Transparent,
        label = Rv.ButtonRed,
        ring = Rv.ButtonRed.copy(alpha = if (pressed) 0.7f else 0.55f),
    )
}

/**
 * The app's button (direction 2b): a pill in one of [RvButtonVariant]'s looks, see [buttonColors].
 * - Regular is 52 tall (Body 600, 24 side padding); Small is 40 tall (Label 600, 16 side padding)
 *   inside a 48dp touch target.
 * - Press: scales to 0.98 (static under reduced motion) and the fill steps to its pressed colour.
 * - Disabled: transparent, 1.5dp dashed bone 22% outline, Dim label, never a grey fill. Pass
 *   [disabledReason] to show the reason line (Info 14 + Caption Muted) under it; it is also spoken.
 * - Loading: keeps its fill, shows a 16dp spinner + [loadingTitle] (or [title]) and blocks taps,
 *   so a fast double tap can never submit twice.
 * - Haptics: the filled looks (Primary, Secondary) give a firm tap; the quiet ones stay silent.
 * - Keyboard focus: 2dp bone ring with a black gap (from [pressable]).
 *
 * [height] is a minimum height for Regular (labels may wrap to two lines at large font scales).
 * The [modifier] goes on the outer column (button + reason line).
 */
@Composable
fun RvButton(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: RvButtonVariant = RvButtonVariant.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingSymbol: String? = null,
    height: Dp = 52.dp,
    disabledReason: String? = null,
    size: RvButtonSize = RvButtonSize.Regular,
    loadingTitle: String? = null,
    fillWidth: Boolean = true,
    contentDescription: String? = null,
) {
    val small = size == RvButtonSize.Small
    val shape: Shape = RvRadius.shapePill
    val minHeight = if (small) 40.dp else height
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val disabled = !enabled && !loading
    val haptics = rememberHaptics()
    val firm = variant == RvButtonVariant.Primary || variant == RvButtonVariant.Secondary

    val colors = buttonColors(variant, pressed)
    val fillTarget = if (disabled) Color.Transparent else colors.fill
    val contentTarget = if (disabled) Rv.TextDim else colors.label
    val ring: Color? = if (disabled) null else colors.ring
    // The fill is read in the draw phase only, so a press never recomposes the button body.
    val fill = animateColorAsState(fillTarget, RvMotion.tween(RvMotion.MICRO), label = "btnFill")
    val content by animateColorAsState(contentTarget, RvMotion.tween(RvMotion.MICRO), label = "btnContent")
    val label = if (loading) (loadingTitle ?: title) else title
    val showReason = disabled && !disabledReason.isNullOrBlank()
    val widthMod = if (fillWidth) Modifier.fillMaxWidth() else Modifier

    Column(modifier.then(widthMod)) {
        // Outer box: the 48dp touch target and the press behaviour. Inner box: the visible pill.
        Box(
            widthMod
                .heightIn(min = maxOf(minHeight, RvSpace.touch))
                // The click sits outside the clear: a clear drops the semantics of every modifier
                // inside it, so the other order loses the button's click action for TalkBack,
                // Switch Access and Voice Access.
                .pressable(enabled = enabled && !loading, pressedScale = PRESS_SCALE, focusShape = shape, interactionSource = interaction) {
                    if (firm) haptics.press()
                    onClick()
                }
                .clearAndSetSemantics {
                    this.contentDescription = contentDescription ?: title
                    role = Role.Button
                    if (loading) stateDescription = label
                    if (showReason) stateDescription = disabledReason!!
                    if (!enabled || loading) disabled()
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                widthMod
                    .heightIn(min = minHeight)
                    .clip(shape)
                    .drawBehind { drawRect(fill.value) }
                    .then(if (ring != null) Modifier.border(1.dp, ring, shape) else Modifier)
                    .then(if (disabled) Modifier.dashedOutline(shape, Rv.BorderStrong) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.padding(horizontal = if (small) RvSpace.l else RvSpace.xl, vertical = RvSpace.s),
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (loading) {
                        RvSpinner(color = content, size = 16.dp)
                    } else {
                        leadingSymbol?.let { Icon(RvIcons.of(it), null, tint = content, modifier = Modifier.size(if (small) 16.dp else 20.dp)) }
                    }
                    Text(
                        label,
                        style = if (small) RvType.labelStrong else RvType.button,
                        color = content,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (showReason) DisabledReason(disabledReason!!, Modifier.padding(top = RvSpace.s))
    }
}

/** The reason line under a disabled control: Info 14 + Caption Muted ("Choose a pass first"). */
@Composable
fun DisabledReason(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RvIcons.Info, null, tint = Rv.TextMuted, modifier = Modifier.size(14.dp))
        Text(text, style = RvType.caption, color = Rv.TextMuted)
    }
}

/** 1.5dp dashed outline following [shape], drawn inside the bounds (disabled controls). */
fun Modifier.dashedOutline(shape: Shape, color: Color, width: Dp = 1.5.dp): Modifier = drawBehind {
    val w = width.toPx()
    val sz = Size(size.width - w, size.height - w)
    translate(w / 2, w / 2) {
        drawOutline(
            shape.createOutline(sz, layoutDirection, this),
            color,
            style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
        )
    }
}

/** 2dp-stroke circular spinner (16dp in buttons). Static arc under reduced motion. */
@Composable
fun RvSpinner(modifier: Modifier = Modifier, color: Color = Rv.Text, size: Dp = 16.dp, strokeWidth: Dp = 2.dp) {
    val reduced = LocalReducedMotion.current
    val transition = rememberInfiniteTransition(label = "spin")
    val angle = if (reduced) null else transition.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "a")
    Canvas(modifier.size(size).semantics { contentDescription = "Loading" }) {
        drawArc(
            color = color,
            startAngle = (angle?.value ?: 0f) - 90f,
            sweepAngle = 270f,
            useCenter = false,
            style = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round),
        )
    }
}

/** The red CTA. Kept for existing call sites; delegates to [RvButton]. */
@Composable
fun PrimaryButton(
    title: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    height: Dp = 52.dp,
    disabledReason: String? = null,
    loadingTitle: String? = null,
    onClick: () -> Unit,
) = RvButton(title, onClick, modifier, RvButtonVariant.Primary, enabled, loading, height = height, disabledReason = disabledReason, loadingTitle = loadingTitle)

/** Secondary button shorthand. */
@Composable
fun SecondaryButton(
    title: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    size: RvButtonSize = RvButtonSize.Regular,
    disabledReason: String? = null,
    onClick: () -> Unit,
) = RvButton(title, onClick, modifier, RvButtonVariant.Secondary, enabled, loading, size = size, disabledReason = disabledReason)

/**
 * Round icon button with a 48dp touch target. [contentDescription] defaults to a
 * label derived from the symbol ("chevron.left" → "Back") so screen readers always
 * have something to say; pass one naming the object ("Close pass", "Save Void Frequency").
 * Disabled: dimmed glyph and announced as disabled. [bordered] draws the 9% ring.
 */
@Composable
fun CircleIconButton(
    symbol: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    tint: Color = Rv.Text,
    background: Color = Rv.Surface,
    contentDescription: String? = null,
    enabled: Boolean = true,
    bordered: Boolean = true,
    onClick: () -> Unit,
) {
    val label = contentDescription ?: RvIcons.label(symbol)
    Box(
        modifier
            .size(maxOf(size, RvSpace.touch))
            .semantics {
                this.contentDescription = label
                if (!enabled) disabled()
            }
            .pressable(enabled = enabled, pressedScale = 0.92f, focusShape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(background)
                .then(if (bordered && background != Color.Transparent) Modifier.border(1.dp, Rv.Hairline9, CircleShape) else Modifier)
                .alpha(if (enabled) 1f else 0.4f),
            contentAlignment = Alignment.Center,
        ) {
            Icon(RvIcons.of(symbol), contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
        }
    }
}

/**
 * Plain 48dp icon button (no circle): top-bar actions, steppers. [contentDescription] is required.
 */
@Composable
fun RvIconButton(
    symbol: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Rv.Text,
    iconSize: Dp = 24.dp,
    enabled: Boolean = true,
) = CircleIconButton(
    symbol, modifier, size = RvSpace.touch, iconSize = iconSize, tint = tint, background = Color.Transparent,
    contentDescription = contentDescription, enabled = enabled, bordered = false, onClick = onClick,
)

/** The single back button used by every pushed screen: a plain 48dp Back glyph, or a 40dp black-60% circle over images. */
@Composable
fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier, overImage: Boolean = false) {
    val tour = LocalTour.current
    CircleIconButton(
        "rv.back",
        modifier.tourSpot(TourSpot.Back),
        size = if (overImage) 40.dp else RvSpace.touch,
        iconSize = if (overImage) 20.dp else 24.dp,
        background = if (overImage) Color.Black.copy(alpha = 0.6f) else Color.Transparent,
        bordered = false,
        contentDescription = "Back",
        onClick = { tour?.pressed(TourSpot.Back); onClick() },
    )
}

/**
 * Inline text action ("See all", "Edit", "Resend code") with a 48dp hit area. Bone by default;
 * [destructive] switches to Signal text. [contentDescription] gives repeated actions context
 * ("Edit Void Frequency"). [trailingSymbol] draws a 16dp icon after the label.
 */
@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Rv.Text,
    enabled: Boolean = true,
    destructive: Boolean = false,
    contentDescription: String? = null,
    trailingSymbol: String? = null,
) {
    val tint = if (destructive) Rv.ButtonRed else color
    Row(
        modifier
            .heightIn(min = RvSpace.touch)
            .widthIn(min = RvSpace.touch)
            .alpha(if (enabled) 1f else 0.4f)
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
            .pressable(enabled = enabled, focusShape = RvRadius.shapeThumb, onClick = onClick)
            .padding(horizontal = RvSpace.xs),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.xs, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = RvType.label, color = tint)
        trailingSymbol?.let { Icon(RvIcons.of(it), null, tint = tint, modifier = Modifier.size(16.dp)) }
    }
}
