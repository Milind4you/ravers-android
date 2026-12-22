package com.ravers.app.core.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.RvMotion

/** 2b press scale: pressable cards and buttons dip to this while held. */
const val PRESS_SCALE = 0.98f

/**
 * Scale for a pressed surface: [pressedScale] (0.98 by default) while [pressed], 1 at rest, and
 * always 1 under reduced motion so nothing moves (the press dim still shows).
 */
internal fun pressScale(pressed: Boolean, reduced: Boolean, pressedScale: Float = PRESS_SCALE): Float =
    if (pressed && !reduced) pressedScale else 1f

/**
 * The app's one tap behaviour: no Material ripple, a quick press-in (scale + dim)
 * on the graphics layer, and a proper accessibility [role]. Use [pressedScale] = 1f
 * for full-width rows where scaling would feel loose.
 *
 * Keyboard / D-pad focus draws the 2a focus ring inside the bounds: a 2dp bone ring at the edge
 * with a 2dp black gap inside it, following [focusShape] (null = no ring). [interactionSource]
 * lets a component read the pressed state to draw its own pressed fill.
 */
fun Modifier.pressable(
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
    pressedScale: Float = 0.97f,
    focusShape: Shape? = RvRadius.shapeControl,
    interactionSource: MutableInteractionSource? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val reduced = LocalReducedMotion.current
    val target = if (pressed && enabled) 1f else 0f
    val progress by animateFloatAsState(target, RvMotion.tween(if (pressed) 60 else RvMotion.MICRO), label = "press")
    val showRing = focused && keyboard && enabled && focusShape != null
    this
        .graphicsLayer {
            val s = 1f - (1f - pressScale(pressed = true, reduced = reduced, pressedScale = pressedScale)) * progress
            scaleX = s
            scaleY = s
            alpha = 1f - 0.12f * progress
        }
        .then(if (showRing) Modifier.focusRing(focusShape!!) else Modifier)
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = role,
            onClickLabel = onClickLabel,
            onClick = onClick,
        )
}

/** The 2a focus ring, drawn inside the bounds: 2dp bone at the edge, then a 2dp black gap. */
fun Modifier.focusRing(shape: Shape): Modifier = drawWithContent {
    drawContent()
    val w = 2.dp.toPx()
    fun ring(inset: Float, color: androidx.compose.ui.graphics.Color) {
        val sz = Size(size.width - inset * 2 - w, size.height - inset * 2 - w)
        if (sz.width <= 0f || sz.height <= 0f) return
        translate(inset + w / 2, inset + w / 2) {
            drawOutline(shape.createOutline(sz, layoutDirection, this), color, style = Stroke(w))
        }
    }
    ring(0f, Rv.Text)
    ring(w, Rv.Background)
}

/** `.buttonStyle(.plain)` — kept for existing call sites; now gives press feedback and a button role. */
fun Modifier.plainClick(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    pressable(enabled = enabled, pressedScale = 0.985f, onClick = onClick)

/** Haptic vocabulary. Every call is a no-op when the user turned haptics off system-wide. */
class RvHaptics(private val view: View) {
    /** Light tick: toggles, chip selection, swipe threshold crossed. */
    fun tick() = view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)

    /** Firmer tap: the main red and white buttons. */
    fun press() = view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

    /** Success: added to Vault, booking confirmed, it's a match. */
    fun confirm() = view.performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS,
    )

    /** Failure / destructive. */
    fun reject() = view.performHapticFeedback(
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS,
    )
}

@Composable
fun rememberHaptics(): RvHaptics {
    val view = LocalView.current
    return remember(view) { RvHaptics(view) }
}
