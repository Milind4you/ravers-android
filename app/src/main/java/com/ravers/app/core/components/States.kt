package com.ravers.app.core.components

import android.app.Activity
import android.content.ContextWrapper
import android.view.WindowManager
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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt

/**
 * The brand loader: five equaliser bars pumping out of phase, replacing spinners.
 * With reduced motion the bars hold a static waveform.
 */
@Composable
fun RvLoader(
    modifier: Modifier = Modifier,
    color: Color = Rv.Text,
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

/**
 * Skeleton block: Surface 2 (or [color]), radius 8 by default, slow shimmer; static under reduced
 * motion. Build skeletons in the same shapes as the loaded card ([RvSkeletonPartyCard], [SkeletonLine]).
 */
@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: Shape = RvRadius.shapeSkeleton, color: Color = Rv.Surface) {
    val reduced = LocalReducedMotion.current
    val transition = rememberInfiniteTransition(label = "skeleton")
    val x = if (reduced) null else transition.animateFloat(
        -1f, 2f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "x",
    )
    Box(
        modifier
            .clip(shape)
            .background(color)
            .drawWithCache {
                onDrawBehind {
                    val p = x?.value ?: return@onDrawBehind
                    val w = size.width
                    drawRect(
                        Brush.linearGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.04f), Color.Transparent),
                            start = Offset(w * p - w * 0.5f, 0f),
                            end = Offset(w * p, size.height),
                        ),
                    )
                }
            },
    )
}

/** A skeleton text line: Surface 1, radius 8, [height] tall. */
@Composable
fun SkeletonLine(modifier: Modifier = Modifier, height: Dp = 14.dp) =
    Skeleton(modifier.height(height), RvRadius.shapeSkeleton, Rv.Surface1)

/** Skeleton in the shape of [RvPartyCard]: 196 image (radius 24) + title and venue lines. */
@Composable
fun RvSkeletonPartyCard(modifier: Modifier = Modifier, imageHeight: Dp = 196.dp) {
    Column(modifier.fillMaxWidth().semantics { contentDescription = "Loading" }, verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Skeleton(Modifier.fillMaxWidth().height(imageHeight), RvRadius.shapeCard)
        SkeletonLine(Modifier.padding(top = RvSpace.xs).fillMaxWidth(0.6f), height = 24.dp)
        SkeletonLine(Modifier.fillMaxWidth(0.4f))
    }
}

/**
 * Empty state (start-aligned): Display M title, shown in Title case ([Fmt.titleCase]), Label Muted body (≤34ch) and a
 * small Secondary button ("Find a party"). [symbol] is kept for old call sites and not drawn.
 * [inset] is the side padding: 0 inside a list that already insets its items by the gutter (Vault).
 */
@Composable
fun RvEmptyState(
    @Suppress("UNUSED_PARAMETER") symbol: String,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionTitle: String? = null,
    onAction: (() -> Unit)? = null,
    inset: Dp = RvSpace.gutter,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = inset, vertical = RvSpace.xl),
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Text(Fmt.titleCase(title), style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
        Text(message, style = RvType.labelRegular.copy(lineHeight = 21.sp), color = Rv.TextMuted, modifier = Modifier.widthIn(max = 300.dp))
        if (actionTitle != null && onAction != null) {
            RvButton(actionTitle, onAction, Modifier.padding(top = RvSpace.xs), RvButtonVariant.Secondary, size = RvButtonSize.Small, fillWidth = false)
        }
    }
}

/**
 * Error state (2a, start-aligned): 20 Offline icon in Signal text + Body 600 [title]
 * ("Couldn't load parties"), Label Muted [message] ("The signal dropped. Your filters are kept.")
 * and a small Secondary "Try again". Announced to screen readers when it appears. [inset] as on
 * [RvEmptyState].
 */
@Composable
fun RvErrorState(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier, title: String = "Couldn't load this", inset: Dp = RvSpace.gutter) {
    Column(
        modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = inset, vertical = RvSpace.xl),
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Row(Modifier.semantics(mergeDescendants = true) { heading() }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Icon(RvIcons.Offline, null, tint = Rv.RedText, modifier = Modifier.size(20.dp))
            Text(title, style = RvType.bodyStrong, color = Rv.Text)
        }
        Text(message, style = RvType.labelRegular.copy(lineHeight = 21.sp), color = Rv.TextMuted, modifier = Modifier.widthIn(max = 300.dp))
        if (onRetry != null) {
            RvButton("Try again", onRetry, variant = RvButtonVariant.Secondary, size = RvButtonSize.Small, fillWidth = false)
        }
    }
}

/** Inline banner for non-blocking problems (offline cache, partial failures): Surface 1, radius 16, icon in Warning + words. */
@Composable
fun RvBanner(message: String, modifier: Modifier = Modifier, symbol: String = "exclamationmark.triangle", actionTitle: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RvRadius.shapeControl)
            .background(Rv.Surface1)
            .border(1.dp, Rv.Hairline8, RvRadius.shapeControl)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(start = RvSpace.m, end = RvSpace.xs, top = RvSpace.s, bottom = RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        Icon(RvIcons.of(symbol), null, tint = Rv.Warning, modifier = Modifier.size(16.dp))
        Text(message, style = RvType.labelRegular, color = Rv.TextMuted, modifier = Modifier.weight(1f))
        if (actionTitle != null && onAction != null) TextAction(actionTitle, onAction)
    }
}

/**
 * [RvBanner] for a screen whose contents are a list: goes above the list, lined up with it. As the list's own first line
 * it would sit out of sight, because a list keeps the line it already shows at the top in place.
 */
@Composable
fun ColumnScope.RvBannerAboveList(message: String, symbol: String = "exclamationmark.triangle", actionTitle: String = "Retry", onAction: () -> Unit) {
    RvBanner(
        message,
        Modifier
            .align(Alignment.CenterHorizontally)
            .widthIn(max = 560.dp)
            .padding(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.xs, bottom = RvSpace.m),
        symbol = symbol,
        actionTitle = actionTitle,
        onAction = onAction,
    )
}

/**
 * Inline field/form error: Warning icon 14 + Caption in Signal text ([warning] = amber instead),
 * announced politely. Colour is never the only signal (icon + words).
 */
@Composable
fun RvInlineError(message: String, modifier: Modifier = Modifier, warning: Boolean = false) {
    val tint = if (warning) Rv.Warning else Rv.RedText
    Row(
        modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(RvIcons.Warning, null, tint = tint, modifier = Modifier.size(14.dp))
        Text(message, style = RvType.caption, color = tint)
    }
}

// ───────────────────────── Effects ─────────────────────────

/**
 * Red bloom: radial Signal deep at 55% → 0, about 540×430dp, centred on [anchor]'s corner.
 * Use only top-left of the Party feed and top-right inside the membership card.
 */
fun Modifier.redBloom(anchor: Alignment = Alignment.TopStart, width: Dp = 540.dp, height: Dp = 430.dp, alpha: Float = 0.55f): Modifier = drawBehind {
    val w = width.toPx()
    val h = height.toPx()
    val cx = when (anchor) {
        Alignment.TopEnd, Alignment.CenterEnd, Alignment.BottomEnd -> size.width
        Alignment.TopCenter, Alignment.Center, Alignment.BottomCenter -> size.width / 2f
        else -> 0f
    }
    val cy = when (anchor) {
        Alignment.BottomStart, Alignment.BottomCenter, Alignment.BottomEnd -> size.height
        Alignment.CenterStart, Alignment.Center, Alignment.CenterEnd -> size.height / 2f
        else -> 0f
    }
    val r = h / 2f
    scale(scaleX = w / h, scaleY = 1f, pivot = Offset(cx, cy)) {
        drawCircle(
            Brush.radialGradient(listOf(Rv.RedDeep.copy(alpha = alpha), Rv.RedDeep.copy(alpha = 0f)), center = Offset(cx, cy), radius = r),
            radius = r,
            center = Offset(cx, cy),
        )
    }
}

/** A black background with the [redBloom] behind [content] (Party feed). */
@Composable
fun RedBloomBackground(modifier: Modifier = Modifier, anchor: Alignment = Alignment.TopStart, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.background(Rv.Background).redBloom(anchor), content = content)
}

/** Fades horizontally scrolling rows to [color] at the trailing edge (64dp). */
fun Modifier.trailingFade(width: Dp = 64.dp, color: Color = Rv.Background): Modifier = drawWithContent {
        drawContent()
        val w = width.toPx().coerceAtMost(size.width)
        val rtl = layoutDirection == LayoutDirection.Rtl
        val start = if (rtl) w else size.width - w
        val end = if (rtl) 0f else size.width
        drawRect(
            Brush.horizontalGradient(listOf(color.copy(alpha = 0f), color), startX = start, endX = end),
            topLeft = Offset(if (rtl) 0f else size.width - w, 0f),
            size = Size(w, size.height),
        )
    }

/**
 * While composed: screen brightness to max and keep the screen on (QR and door pass screens);
 * both restored on exit.
 */
@Composable
fun ScanBoost() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()?.window
        val old = window?.attributes?.screenBrightness
        window?.let {
            it.attributes = it.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL }
            it.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.let {
                it.attributes = it.attributes.apply { screenBrightness = old ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
                it.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }
}
