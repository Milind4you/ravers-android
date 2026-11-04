package com.ravers.app.core.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/**
 * The brand loader: five equaliser bars pumping out of phase, replacing spinners.
 * With reduced motion the bars hold a static waveform.
 */
@Composable
fun RvLoader(
    modifier: Modifier = Modifier,
    color: Color = Rv.Red,
    barWidth: Dp = 4.dp,
    height: Dp = 28.dp,
    bars: Int = 5,
) {
    val reduced = LocalReducedMotion.current
    val transition = rememberInfiniteTransition(label = "loader")
    val phase = if (reduced) null else transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "phase",
    )
    Row(
        modifier.height(height).semantics { contentDescription = "Loading" },
        horizontalArrangement = Arrangement.spacedBy(barWidth * 0.75f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(bars) { i ->
            Box(
                Modifier
                    .width(barWidth)
                    .height(height)
                    .graphicsLayer {
                        val p = phase?.value ?: 0.35f
                        val wave = kotlin.math.sin((p + i / bars.toFloat()) * 2f * Math.PI).toFloat()
                        scaleY = 0.3f + 0.7f * (0.5f + 0.5f * wave)
                    }
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

/** Shimmering placeholder block for skeleton layouts. */
@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: Shape = RvRadius.shapeS) {
    val reduced = LocalReducedMotion.current
    val transition = rememberInfiniteTransition(label = "skeleton")
    val x = if (reduced) null else transition.animateFloat(
        -1f, 2f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "x",
    )
    Box(
        modifier
            .clip(shape)
            .background(Rv.Surface)
            .drawWithCache {
                onDrawBehind {
                    val p = x?.value ?: return@onDrawBehind
                    val w = size.width
                    drawRect(
                        Brush.linearGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.05f), Color.Transparent),
                            start = Offset(w * p - w * 0.5f, 0f),
                            end = Offset(w * p, size.height),
                        ),
                    )
                }
            },
    )
}

/** Centered empty state with an optional call to action. */
@Composable
fun RvEmptyState(
    symbol: String,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionTitle: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = RvSpace.xl, vertical = RvSpace.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(Rv.RedTint).border(1.dp, Rv.Red.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(RvIcons.of(symbol), null, tint = Rv.Red, modifier = Modifier.size(26.dp))
        }
        Text(title.uppercase(), style = RvType.displayS, color = Rv.Text, textAlign = TextAlign.Center)
        Text(message, style = RvType.bodyS, color = Rv.TextMuted, textAlign = TextAlign.Center)
        if (actionTitle != null && onAction != null) {
            RvButton(actionTitle, onAction, Modifier.padding(top = RvSpace.s), RvButtonVariant.Secondary, height = 48.dp)
        }
    }
}

/** Error state with retry. Announced to screen readers when it appears. */
@Composable
fun RvErrorState(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier, title: String = "Signal lost") {
    Box(modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        RvEmptyState(
            symbol = "wifi.slash",
            title = title,
            message = message,
            actionTitle = if (onRetry != null) "Try again" else null,
            onAction = onRetry,
        )
    }
}

/** Inline banner for non-blocking problems (offline cache, partial failures). */
@Composable
fun RvBanner(message: String, modifier: Modifier = Modifier, symbol: String = "exclamationmark.triangle", actionTitle: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RvRadius.shapeS)
            .background(Rv.Surface)
            .border(1.dp, Rv.Warning.copy(alpha = 0.35f), RvRadius.shapeS)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = RvSpace.m, vertical = RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        Icon(RvIcons.of(symbol), null, tint = Rv.Warning, modifier = Modifier.size(16.dp))
        Text(message, style = RvType.bodyS, color = Rv.TextMuted, modifier = Modifier.weight(1f))
        if (actionTitle != null && onAction != null) TextAction(actionTitle, onAction)
    }
}
