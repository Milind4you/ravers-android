package com.ravers.app.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvType
import kotlin.math.abs

/** How far the bump rises above the bar's flat top edge. */
private val BumpHeight = 20.dp
/** Half the bump's base width at rest. */
private val BumpHalfWidth = 46.dp
/** How far the selected icon pops up into the bump. */
private val IconLift = 18.dp
private val BarHeight = 64.dp

/**
 * The fluid tab bar. The bar's top edge carries a raised Bézier bump that springs
 * (with a slight jelly stretch while it travels) to the selected tab; the selected
 * icon pops up into it with a red dot beneath. Drawn on Canvas in the draw phase
 * only, so the bump moves at full frame rate without recomposing the bar.
 * Honours reduced motion (the bump jumps straight to the tab) and the bottom
 * system-bar inset.
 */
@Composable
fun FluidTabBar(
    tabs: List<AppTab>,
    selection: AppTab,
    onSelect: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
    badgeFor: (AppTab) -> Int = { 0 },
) {
    val haptics = rememberHaptics()
    val reduced = LocalReducedMotion.current
    val selectedIndex = tabs.indexOf(selection).coerceAtLeast(0)

    // Bump position in "tab units": 0 = centre of the first tab.
    val position = remember { Animatable(selectedIndex.toFloat()) }
    LaunchedEffect(selectedIndex, reduced) {
        position.animateTo(
            selectedIndex.toFloat(),
            RvMotion.springSpec(reduced, dampingRatio = 0.55f, stiffness = 600f),
        )
    }

    val fill = Rv.Surface
    val edge = Rv.Border
    val glow = Rv.Red

    Box(
        modifier
            .fillMaxWidth()
            .drawWithCache {
                val body = Path()
                val outline = Path()
                onDrawBehind {
                    val top = BumpHeight.toPx()
                    val tabWidth = size.width / tabs.size
                    // Jelly: the bump widens and flattens a little in proportion to its speed.
                    val stretch = (abs(position.velocity) * 0.06f).coerceAtMost(0.4f)
                    val half = (BumpHalfWidth.toPx() * (1f + stretch)).coerceAtMost(size.width / 2f)
                    // Clamp the centre so the bump (and its bloom) never runs off the
                    // screen edge on the first / last tab or during spring overshoot.
                    val cx = (tabWidth * (position.value + 0.5f)).coerceIn(half, size.width - half)
                    val lift = top * (1f - stretch * 0.45f)

                    fun bumpEdge(path: Path) {
                        path.lineTo(cx - half, top)
                        path.cubicTo(cx - half * 0.52f, top, cx - half * 0.6f, top - lift, cx, top - lift)
                        path.cubicTo(cx + half * 0.6f, top - lift, cx + half * 0.52f, top, cx + half, top)
                        path.lineTo(size.width, top)
                    }

                    body.reset()
                    body.moveTo(0f, top)
                    bumpEdge(body)
                    body.lineTo(size.width, size.height)
                    body.lineTo(0f, size.height)
                    body.close()

                    outline.reset()
                    outline.moveTo(0f, top)
                    bumpEdge(outline)

                    drawPath(body, fill)
                    // A soft red bloom inside the bump, under the active icon.
                    clipPath(body) {
                        drawCircle(
                            Brush.radialGradient(listOf(glow.copy(alpha = 0.22f), Color.Transparent), center = Offset(cx, top), radius = half * 1.1f),
                            radius = half * 1.1f,
                            center = Offset(cx, top),
                        )
                    }
                    drawPath(outline, edge, style = Stroke(width = 1.dp.toPx()))
                }
            }
            .navigationBarsPadding()
            .padding(top = BumpHeight),
    ) {
        Row(Modifier.fillMaxWidth().height(BarHeight)) {
            tabs.forEachIndexed { index, tab ->
                val selected = tab == selection
                val badge = badgeFor(tab)
                FluidTab(
                    tab = tab,
                    selected = selected,
                    badge = badge,
                    index = index,
                    bumpPosition = { position.value },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics(mergeDescendants = true) {
                            this.selected = selected
                            contentDescription = if (badge > 0) "${tab.label}, $badge ${if (badge == 1) "item" else "items"}" else tab.label
                        }
                        .pressable(role = Role.Tab, pressedScale = 0.92f) {
                            if (!selected) haptics.tick()
                            onSelect(tab)
                        },
                )
            }
        }
    }
}

@Composable
private fun FluidTab(
    tab: AppTab,
    selected: Boolean,
    badge: Int,
    index: Int,
    bumpPosition: () -> Float,
    modifier: Modifier,
) {
    // 0 → resting, 1 → popped into the bump. Driven by how close the travelling bump
    // is, so the icon rises as the curve arrives and dips with the spring's overshoot.
    // Read only inside graphicsLayer: no recomposition while the bump moves.
    fun pop(): Float {
        val d = (1f - abs(bumpPosition() - index)).coerceIn(0f, 1f)
        return d * d * (3f - 2f * d)
    }
    // Icon: Red (a glyph/fill); label: RedText (text contrast). Unselected: TextMuted, full alpha.
    val tint by animateColorAsState(if (selected) Rv.Red else Rv.TextMuted, RvMotion.tween(RvMotion.FAST), label = "tabTint")
    val labelTint by animateColorAsState(if (selected) Rv.RedText else Rv.TextMuted, RvMotion.tween(RvMotion.FAST), label = "tabLabelTint")

    Box(modifier, contentAlignment = Alignment.Center) {
        // Icon (and badge) — lifted and scaled on the graphics layer only.
        // 44dp layer so the badge sits inside the layer's bounds instead of being clipped.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .size(44.dp)
                .graphicsLayer {
                    val p = pop()
                    translationY = -IconLift.toPx() * p
                    val s = 1f + 0.14f * p
                    scaleX = s
                    scaleY = s
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(RvIcons.of(if (selected) tab.selectedSymbol else tab.symbol), null, tint = tint, modifier = Modifier.size(24.dp))
            if (badge > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = 2.dp)
                        .sizeIn(minWidth = 18.dp, minHeight = 18.dp)
                        .clip(CircleShape)
                        .background(Rv.Red)
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (badge > 99) "99+" else "$badge", style = RvType.monoS, color = Rv.OnRed)
                }
            }
        }
        // Active indicator dot, just under the raised icon.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = 20.dp)
                .graphicsLayer {
                    val p = pop()
                    scaleX = p
                    scaleY = p
                    alpha = p
                }
                .size(5.dp)
                .clip(CircleShape)
                .background(Rv.Red),
        )
        Text(
            tab.label.uppercase(),
            style = RvType.monoS,
            color = labelTint,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 10.dp),
        )
    }
}
