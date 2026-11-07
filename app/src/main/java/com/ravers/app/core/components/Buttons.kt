package com.ravers.app.core.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvGradient
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

enum class RvButtonVariant { Primary, Secondary, Ghost, Destructive }

/**
 * The app's button. [loading] swaps the label for the waveform loader and blocks
 * further taps, so a fast double tap can never submit twice.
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
    height: Dp = 56.dp,
) {
    val shape = RvRadius.shapeM
    val (fill, content, border) = when (variant) {
        RvButtonVariant.Primary -> Triple(null, Rv.OnRed, null)
        RvButtonVariant.Secondary -> Triple(Rv.Surface2, Rv.Text, Rv.Border)
        RvButtonVariant.Ghost -> Triple(Color.Transparent, Rv.Text, Rv.Border)
        RvButtonVariant.Destructive -> Triple(Color.Transparent, Rv.Red, Rv.Red.copy(alpha = 0.55f))
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .alpha(if (enabled || loading) 1f else 0.4f)
            .clip(shape)
            .then(if (variant == RvButtonVariant.Primary) Modifier.background(RvGradient.redCTA) else Modifier.background(fill!!))
            .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
            .clearAndSetSemantics {
                contentDescription = title
                role = Role.Button
                if (loading) stateDescription = "Working"
                if (!enabled || loading) disabled()
            }
            .pressable(enabled = enabled && !loading, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val fade = RvMotion.tween<Float>()
        AnimatedContent(loading, transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) }, label = "btn") { busy ->
            if (busy) {
                RvLoader(color = content, barWidth = 3.dp, height = 18.dp)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
                    leadingSymbol?.let { Icon(RvIcons.of(it), null, tint = content, modifier = Modifier.size(18.dp)) }
                    Text(title, style = RvType.button, color = content, maxLines = 1)
                }
            }
        }
    }
}

/** The red CTA. Kept for existing call sites; delegates to [RvButton]. */
@Composable
fun PrimaryButton(
    title: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    height: Dp = 56.dp,
    onClick: () -> Unit,
) = RvButton(title, onClick, modifier, RvButtonVariant.Primary, enabled, loading, height = height)

/**
 * Round icon button with a 48dp touch target. [contentDescription] defaults to a
 * label derived from the symbol ("chevron.left" → "Back") so screen readers always
 * have something to say; pass an explicit one when the action is more specific.
 */
@Composable
fun CircleIconButton(
    symbol: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 18.dp,
    tint: Color = Rv.Text,
    background: Color = Rv.Overlay,
    contentDescription: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val label = contentDescription ?: RvIcons.label(symbol)
    Box(
        modifier
            .size(maxOf(size, RvSpace.touch))
            .semantics { this.contentDescription = label }
            .pressable(enabled = enabled, pressedScale = 0.9f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(background)
                .border(1.dp, Rv.Border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(RvIcons.of(symbol), contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
        }
    }
}

/** The single back button style used by every pushed screen. */
@Composable
fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier, overImage: Boolean = false) =
    CircleIconButton(
        "chevron.left",
        modifier,
        background = if (overImage) Color.Black.copy(alpha = 0.45f) else Rv.Overlay,
        contentDescription = "Back",
        onClick = onClick,
    )

/** Inline text action ("Edit", "Resend code") with a 48dp-tall hit area. */
@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Rv.RedText, enabled: Boolean = true) {
    Box(
        modifier
            .heightIn(min = RvSpace.touch)
            .alpha(if (enabled) 1f else 0.4f)
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = RvSpace.xs),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = RvType.label, color = color)
    }
}
