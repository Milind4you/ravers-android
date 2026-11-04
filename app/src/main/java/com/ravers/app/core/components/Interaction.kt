package com.ravers.app.core.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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

/**
 * The app's one tap behaviour: no Material ripple, a quick press-in (scale + dim)
 * on the graphics layer, and a proper accessibility [role]. Use [pressedScale] = 1f
 * for full-width rows where scaling would feel loose.
 */
fun Modifier.pressable(
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
    pressedScale: Float = 0.97f,
    onClick: () -> Unit,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val target = if (pressed && enabled) 1f else 0f
    val progress by animateFloatAsState(target, RvMotion.tween(if (pressed) 60 else RvMotion.FAST), label = "press")
    this
        .graphicsLayer {
            val s = if (reduced) 1f else 1f - (1f - pressedScale) * progress
            scaleX = s
            scaleY = s
            alpha = 1f - 0.18f * progress
        }
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = role,
            onClickLabel = onClickLabel,
            onClick = onClick,
        )
}

/** `.buttonStyle(.plain)` — kept for existing call sites; now gives press feedback and a button role. */
fun Modifier.plainClick(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    pressable(enabled = enabled, pressedScale = 0.985f, onClick = onClick)

/** Haptic vocabulary. Every call is a no-op when the user turned haptics off system-wide. */
class RvHaptics(private val view: View) {
    /** Light tick: toggles, chip selection, swipe threshold crossed. */
    fun tick() = view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)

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
