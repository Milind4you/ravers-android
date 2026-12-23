package com.ravers.app.app

import com.ravers.app.features.onboarding.tourSpot
import com.ravers.app.features.onboarding.TourSpot
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Capsule height (icon plus label). The bar floats [RvSpace.gutter] in from the sides and [BarBottomGap] above the gesture inset. */
internal val BarHeight = 80.dp

/** Gap between the capsule and the gesture inset (or the 3-button bar). */
internal val BarBottomGap = RvSpace.s

/** Gap between the capsule's edge and the drop ([Waterline.EDGE]). */
private val LensInset = RvSpace.s

/**
 * Both shapes are capsules, so they stay concentric: the bar's corner radius is 36 (72 / 2) and the
 * drop sits 8 in, so its radius is 36 − 8 = 28, exactly half its 56 height.
 */
private val CapsuleShape = RoundedCornerShape(50)

/** 2b capsule: Base at 96% over the content (92% let rows read through), 1dp Hairline 12 ring. No blur, sheen or gradient rim. */
private val CapsuleFill = Rv.Base.copy(alpha = 0.96f)

/**
 * TalkBack text for one tab of the bar ("Vault, 1 item, pass tonight"). The visible label is cleared,
 * so the name, cart count and tonight dot are spoken here once. The tab role, selected state and
 * position come from [tabSemantics] and the selectable group, so TalkBack adds them itself.
 */
internal fun tabContentDescription(tab: AppTab, badge: Int, tonight: Boolean = false): String = buildString {
    append(tab.label)
    if (badge > 0) append(", ").append(Fmt.count(badge, "item"))
    if (tonight) append(", pass tonight")
}

/**
 * One tab's semantics: role Tab, its selected state and [tabContentDescription] as the only text. The
 * click comes from the outer [pressable], which this keeps; the icon and badge below are cleared.
 */
internal fun Modifier.tabSemantics(tab: AppTab, selected: Boolean, badge: Int, tonight: Boolean): Modifier =
    clearAndSetSemantics {
        role = Role.Tab
        this.selected = selected
        contentDescription = tabContentDescription(tab, badge, tonight)
    }

/** The little scene each icon plays when its tab is tapped (after the Waterline navbar). */
private enum class IconFx(val millis: Int) { Spin(1000), Hop(800), Drop(950), Wave(900), Pop(500) }

private fun fxFor(tab: AppTab) = when (tab) {
    AppTab.Partner -> IconFx.Spin
    AppTab.Party -> IconFx.Hop
    AppTab.Home -> IconFx.Drop
    AppTab.Vault -> IconFx.Wave
    AppTab.Profile -> IconFx.Pop
}

private fun nowMs() = System.nanoTime() / 1_000_000

/**
 * The app's bottom navigation: a floating liquid-glass capsule (name kept from the old fluid bar).
 *
 * - 2b capsule: 72 tall, Base at 92% with a 1dp Hairline 12 ring, 16 in from the sides.
 * - A drop of water marks the selected tab ([Waterline]): it stretches toward the new tab, splits into
 *   droplets on long jumps and merges back with a ripple. A touch lifts the water under the finger;
 *   sliding a finger along the bar drags the drop and picks the tab where the finger lifts.
 * - A tap turns the icon red at once. The drop and the icon's movement start when the new section is built,
 *   so they run in one go.
 * - Each icon plays its own short scene when tapped. With reduced motion there is no stretch,
 *   ripple or scene: the drop jumps.
 * - Five equal items in the order of [tabs]: a 24 icon over an 11sp label (direction 3). Selected: the
 *   filled icon in Red, from the tap until another tab is picked, over a SemiBold Bone label on the
 *   bubble. Others: the stroke icon and label in Dim.
 * - Labels are visual only: each item speaks [tabSemantics], so TalkBack hears name, badge, then
 *   "Tab" and "Selected" once each.
 * - [badgeFor] shows a count (bone pill, ink digits); [dotFor] shows a small bone dot (Vault: a pass
 *   tonight). Both are spoken.
 */
@Composable
fun FluidTabBar(
    tabs: List<AppTab>,
    selection: AppTab,
    onSelect: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
    badgeFor: (AppTab) -> Int = { 0 },
    dotFor: (AppTab) -> Boolean = { false },
) {
    val haptics = rememberHaptics()
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    // The tapped tab shows as selected right away; the section itself is opened two frames later.
    var picked by remember { mutableStateOf<AppTab?>(null) }
    val openPicked = remember { arrayOfNulls<Job>(1) }
    val shown = picked ?: selection
    val shownIndex = tabs.indexOf(shown).coerceAtLeast(0)
    // Where the drop and the raised icon are. It follows [shownIndex] once the new section has been built.
    var settledIndex by remember { mutableIntStateOf(shownIndex) }
    var playOnArrival by remember { mutableStateOf(false) }
    val currentTabs by rememberUpdatedState(tabs)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentSelection by rememberUpdatedState(selection)

    val water = remember { Waterline() }
    val frame = remember { mutableLongStateOf(0L) }
    val wake = remember { Channel<Unit>(Channel.CONFLATED) }
    // Taps per tab, so an icon finishes its own movement even when another tab is tapped meanwhile.
    val fx = remember { mutableStateMapOf<Int, Int>() }
    // While a finger scrubs the bar, the drop follows it before the tab is picked.
    var scrubIndex by remember { mutableStateOf(-1) }
    water.reduced = reduced

    fun slotWidth() = (water.width - 2 * Waterline.EDGE) / tabs.size
    fun aim(index: Int) {
        if (water.width <= 0f) return
        val w = slotWidth()
        water.target(Waterline.EDGE + w * (index + 0.5f), water.height / 2f, w / 2f, water.height / 2f - Waterline.EDGE, nowMs())
        wake.trySend(Unit)
    }
    fun play(index: Int) {
        fx[index] = (fx[index] ?: 0) + 1
    }
    fun pick(index: Int) {
        val tab = currentTabs[index]
        if (tab == (picked ?: currentSelection)) {
            play(index)
            if (picked == null) currentOnSelect(tab)
            return
        }
        picked = tab
        playOnArrival = true
        openPicked[0]?.cancel()
        openPicked[0] = scope.launch {
            // Lets the red icon reach the screen before the new section keeps the main thread busy.
            repeat(2) { withFrameNanosCompat() }
            currentOnSelect(tab)
            // The tab may not open (a signed-out person is asked to sign in): go back to the one that is open.
            repeat(3) { withFrameNanosCompat() }
            if (picked == tab && currentSelection != tab) picked = null
        }
    }

    LaunchedEffect(selection) { if (picked == selection) picked = null }
    LaunchedEffect(shownIndex, tabs.size) {
        if (settledIndex != shownIndex) {
            if (!reduced) awaitSmoothFrames()
            settledIndex = shownIndex
            if (playOnArrival) play(shownIndex)
        }
        playOnArrival = false
        if (scrubIndex < 0) aim(shownIndex)
    }

    // One frame loop for the water. It sleeps whenever the water is still, so an idle bar costs nothing.
    LaunchedEffect(water) {
        while (true) {
            var last = withFrameNanosCompat()
            while (water.busy(nowMs())) {
                val now = withFrameNanosCompat()
                val dt = ((now - last) / 1e9f).coerceIn(0f, 1f / 30f)
                last = now
                water.step(dt, now / 1_000_000)
                frame.longValue = now
            }
            frame.longValue = System.nanoTime()
            wake.receive()
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = RvSpace.gutter, end = RvSpace.gutter, bottom = BarBottomGap),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(BarHeight)
                .clip(CapsuleShape)
                .background(CapsuleFill)
                .border(1.dp, Rv.Hairline12, CapsuleShape)
                .onSizeChanged {
                    water.resize(it.width / density, it.height / density)
                    aim(if (scrubIndex >= 0) scrubIndex else settledIndex)
                }
                // Touch: a ripple where the finger lands, the meniscus follows it, and a horizontal slide
                // drags the drop. Taps still go to the items; a slide takes the gesture over.
                .pointerInput(tabs.size) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        fun idxAt(x: Float) = (((x / density) - Waterline.EDGE) / slotWidth()).toInt().coerceIn(0, currentTabs.size - 1)
                        water.touch(down.position.x / density, down.position.y / density, down = true, nowMs())
                        wake.trySend(Unit)
                        var dragging = false
                        var lastX = down.position.x
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            lastX = change.position.x
                            water.touch(change.position.x / density, change.position.y / density, down = true, nowMs())
                            if (!dragging && abs(change.position.x - down.position.x) > slop) dragging = true
                            if (dragging) {
                                change.consume()
                                val i = idxAt(lastX)
                                if (i != scrubIndex) {
                                    if (scrubIndex >= 0) haptics.tick()
                                    scrubIndex = i
                                    aim(i)
                                }
                            }
                            wake.trySend(Unit)
                        }
                        water.touch(lastX / density, down.position.y / density, down = false, nowMs())
                        if (dragging) {
                            val i = idxAt(lastX)
                            scrubIndex = -1
                            if (currentTabs[i] != (picked ?: currentSelection)) pick(i) else aim(i)
                        }
                        wake.trySend(Unit)
                    }
                },
        ) {
            Spacer(
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        frame.longValue // redraw on every water frame
                        water.draw(this, null)
                    },
            )
            Row(Modifier.fillMaxSize().padding(LensInset).selectableGroup()) {
                tabs.forEachIndexed { index, tab ->
                    val selected = tab == shown
                    val badge = badgeFor(tab)
                    val dot = dotFor(tab)
                    NavItem(
                        tab = tab,
                        selected = selected,
                        raised = index == settledIndex,
                        badge = badge,
                        dot = dot,
                        fxTick = fx[index] ?: 0,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .tourSpot(TourSpot.of(tab))
                            // The click stays outer so its action survives; the cleared node below
                            // speaks one sentence and carries the Tab role and selected state.
                            .pressable(role = Role.Tab, pressedScale = 0.92f, focusShape = CapsuleShape) {
                                if (!selected) haptics.tick()
                                pick(index)
                            }
                            .tabSemantics(tab, selected, badge, tonight = dot),
                    )
                }
            }
        }
    }
}

private suspend fun withFrameNanosCompat(): Long = androidx.compose.runtime.withFrameNanos { it }

/**
 * Opening a section builds its whole screen, which holds the main thread for a moment. Anything moving then
 * would stop halfway and skip ahead, so the bar waits for frames to flow again, or [MAX_WAIT_MS] at most.
 */
private suspend fun awaitSmoothFrames() {
    val start = withFrameNanosCompat()
    var last = start
    var frames = 0
    while (true) {
        val now = withFrameNanosCompat()
        val gapMs = (now - last) / 1_000_000
        last = now
        frames++
        if (frames >= 4 && (gapMs < 34 || (now - start) / 1_000_000 > MAX_WAIT_MS)) return
    }
}

private const val MAX_WAIT_MS = 450

/** A late frame moves an icon by this much at most, so a movement never skips ahead. */
private const val MAX_STEP_MS = 34f

/** Keyframes as (t, value) pairs, eased with a smoothstep inside each segment. */
private fun kf(t: Float, vararg p: Float): Float {
    if (t <= p[0]) return p[1]
    var k = 0
    while (k + 2 < p.size) {
        val ta = p[k]; val tb = p[k + 2]
        if (t <= tb) {
            val u = ((t - ta) / (tb - ta)).coerceIn(0f, 1f)
            val e = u * u * (3 - 2 * u)
            return p[k + 1] + (p[k + 3] - p[k + 1]) * e
        }
        k += 2
    }
    return p[p.size - 1]
}

@Composable
private fun NavItem(tab: AppTab, selected: Boolean, raised: Boolean, badge: Int, dot: Boolean, fxTick: Int, modifier: Modifier) {
    val iconTint by animateColorAsState(if (selected) Rv.Red else Rv.Dim, if (selected) snap() else RvMotion.tween(RvMotion.MICRO), label = "navIconTint")
    val reduced = LocalReducedMotion.current
    val kind = fxFor(tab)
    val scene = remember { mutableFloatStateOf(1f) }
    LaunchedEffect(fxTick) {
        if (fxTick > 0 && !reduced) {
            var played = 0f
            scene.floatValue = 0f
            var last = withFrameNanosCompat()
            while (played < kind.millis) {
                val now = withFrameNanosCompat()
                played += ((now - last) / 1e6f).coerceAtMost(MAX_STEP_MS)
                last = now
                scene.floatValue = (played / kind.millis).coerceAtMost(1f)
            }
        }
    }
    // The selected icon floats up a touch and grows, with a little overshoot.
    val lift by animateFloatAsState(
        if (raised) 1f else 0f,
        if (reduced) tween(0) else spring(dampingRatio = 0.45f, stiffness = 500f),
        label = "navLift",
    )
    val labelColor by animateColorAsState(if (selected) Rv.Bone else Rv.Dim, if (selected) snap() else RvMotion.tween(RvMotion.STATE), label = "navLabel")
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(width = 40.dp, height = 24.dp), contentAlignment = Alignment.Center) {
            Icon(
                RvIcons.of(if (selected) tab.selectedSymbol else tab.symbol),
                null,
                tint = iconTint,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        val t = scene.floatValue
                        var dy = -1.5f * lift
                        var sx = 1f + 0.08f * lift
                        var sy = sx
                        if (t < 1f) when (kind) {
                            IconFx.Spin -> {
                                val e = 1f - (1f - t) * (1f - t) * (1f - t)
                                rotationY = 360f * e
                                cameraDistance = 8f * density
                            }
                            IconFx.Hop -> {
                                transformOrigin = TransformOrigin(0.5f, 1f)
                                dy += kf(t, 0f, 0f, 0.3f, -5f, 0.55f, 0f, 0.75f, -2f, 1f, 0f)
                                sx *= kf(t, 0f, 1f, 0.3f, 1.04f, 0.55f, 1.12f, 0.75f, 0.98f, 1f, 1f)
                                sy *= kf(t, 0f, 1f, 0.3f, 0.96f, 0.55f, 0.88f, 0.75f, 1.04f, 1f, 1f)
                            }
                            IconFx.Drop -> {
                                transformOrigin = TransformOrigin(0.5f, 1f)
                                dy += kf(t, 0f, 0f, 0.26f, -13f, 0.46f, 3f, 0.62f, -3f, 0.8f, 0f, 1f, 0f)
                                sx *= kf(t, 0f, 1f, 0.26f, 0.88f, 0.46f, 1.3f, 0.62f, 0.92f, 0.8f, 1.04f, 1f, 1f)
                                sy *= kf(t, 0f, 1f, 0.26f, 1.12f, 0.46f, 0.68f, 0.62f, 1.08f, 0.8f, 0.97f, 1f, 1f)
                            }
                            IconFx.Wave -> {
                                transformOrigin = TransformOrigin(0.5f, 0.92f)
                                rotationZ = kf(t, 0f, 0f, 0.2f, -15f, 0.4f, 12f, 0.6f, -8f, 0.8f, 4f, 1f, 0f)
                            }
                            IconFx.Pop -> {
                                val s = kf(t, 0f, 0.72f, 0.6f, 1.2f, 1f, 1f)
                                sx *= s; sy *= s
                            }
                        }
                        translationY = dy * density
                        scaleX = sx
                        scaleY = sy
                    },
            )
            if (badge > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-6).dp)
                        .sizeIn(minWidth = 16.dp, minHeight = 16.dp)
                        .clip(CircleShape)
                        .background(Rv.Bone)
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (badge > 99) "99+" else "$badge", style = RvType.captionStrong.copy(fontFeatureSettings = "tnum"), color = Rv.Ink)
                }
            } else if (dot) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-4).dp, y = (-2).dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Rv.Bone),
                )
            }
        }
        // Capped at 120% of 11sp: five labels share the bar, and TalkBack reads the names from
        // tabSemantics, so growing them further would only clip "Partner". The label stays on its
        // baseline; only the icon lifts.
        val d = LocalDensity.current
        val labelSize = with(d) { (11.dp * minOf(d.fontScale, 1.2f)).toSp() }
        Text(
            tab.label,
            style = RvType.captionStrong.copy(fontSize = labelSize, lineHeight = labelSize * 1.2f, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = labelColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}


@Composable
private fun TabBarPreviewFrame(selection: AppTab, vaultCount: Int = 0, passTonight: Boolean = false) {
    Box(Modifier.fillMaxWidth().background(Rv.Background).padding(vertical = RvSpace.l)) {
        FluidTabBar(
            tabs = AppTab.entries,
            selection = selection,
            onSelect = {},
            badgeFor = { if (it == AppTab.Vault) vaultCount else 0 },
            dotFor = { it == AppTab.Vault && passTonight },
        )
    }
}

@Preview(name = "Tab bar, each tab selected", widthDp = 360, showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun PreviewTabBarSelections() = androidx.compose.foundation.layout.Column {
    AppTab.entries.forEach { TabBarPreviewFrame(it) }
}

@Preview(name = "Tab bar, Vault badge and tonight dot", widthDp = 360, showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun PreviewTabBarBadges() = androidx.compose.foundation.layout.Column {
    TabBarPreviewFrame(AppTab.Party, vaultCount = 3)
    TabBarPreviewFrame(AppTab.Vault, passTonight = true)
}
