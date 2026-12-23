package com.ravers.app.features.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the tour stays after a press, and after one that gets an answer. */
private const val MOVE_ON_MS = 650L
private const val PRAISE_MS = 2000L
/** How long a button may take to show up before the tour goes on without it. */
private const val PATIENCE_MS = 3500L
/** How long the bunny says goodbye before it jumps into its button. */
private const val GOODBYE_MS = 1900L

/**
 * The tour on screen (iOS WalkthroughOverlay.swift). The page behind is dimmed and one real button shows through. Only
 * that button takes touches; Rave Bunny walks to it and says what it does. System Back goes one step back.
 *
 * A pass covers the whole screen, so the tour is drawn on it as well ([onPass]).
 */
@Composable
fun WalkthroughOverlay(tour: Walkthrough, onPass: Boolean = false) {
    val index = tour.index
    val step = tour.step
    val haptics = rememberHaptics()
    if (!onPass) {
        // One clock for both places, or closing the pass would stop it.
        LaunchedEffect(tour.index, tour.done) {
            val from = tour.index ?: return@LaunchedEffect
            if (!tour.done) return@LaunchedEffect
            haptics.confirm()
            delay(if (tour.step?.praise == null) MOVE_ON_MS else PRAISE_MS)
            tour.moveOn(from)
        }
        LaunchedEffect(tour.active) { if (!tour.active) TourFrames.clear() }
    }
    if (index == null || step == null) return
    if ((step.page == TourPage.Qr) == onPass) Stage(tour, step, index, onPass)
    else Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)).pointerInput(Unit) { detectTapGestures { } })
}

@Composable
private fun Stage(tour: Walkthrough, step: TourStep, index: Int, onPass: Boolean) {
    val reduced = LocalReducedMotion.current
    val haptics = rememberHaptics()
    val assets = LocalContext.current.assets
    val density = LocalDensity.current.density
    val pen = remember { TourPen() }
    /** The step the bunny has reached. */
    var reached by remember { mutableStateOf<Int?>(null) }
    val arrived = reached == index
    var target by remember { mutableStateOf<Rect?>(null) }
    var bubble by remember { mutableStateOf(Size(270f, 150f)) }
    var misses by remember { mutableIntStateOf(0) }
    var pressedAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(tour.done) { if (tour.done) pressedAt = System.nanoTime() }

    // Pages that open register their own Back later, so this one is put on top again once the bunny is there.
    key(index, arrived) { BackHandler { if (tour.isFirst) tour.finish() else tour.back() } }

    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    BoxWithConstraints(Modifier.fillMaxSize().semantics { paneTitle = "App tour" }) {
        val area = Size(maxWidth.value, (maxHeight - top - bottom).value)

        /** The lit button in dp, measured from the top of the area the tour uses. */
        fun place(): Rect? {
            val r = tour.whereIs(step.spot) ?: return null
            val here = Rect(r.left / density, r.top / density - top.value, r.right / density, r.bottom / density - top.value)
                .intersect(Rect(Offset.Zero, area))
            return here.takeIf { it.width >= 8 && it.height >= 8 }
        }

        // The arrows at the top left: the page they close stays in view.
        val beside = step.spot == TourSpot.Back || step.spot == TourSpot.CloseQr
        val height = if (step.spot == TourSpot.Bunny) minOf(area.height * 0.36f, 280f) else tourBunnyHeight(area)
        val lamp = target
        val plan = if (tour.landed && lamp != null) TourPlan.landed(lamp, area, bubble) else TourPlan.make(lamp, area, height, bubble, beside)
        val latest by rememberUpdatedState(plan)

        LaunchedEffect(index) {
            val next = TourSteps[(index + 1).coerceAtMost(TourSteps.lastIndex)]
            launch { TourFrames.want(assets, (TourMove.always + listOfNotNull(step.move, next.move, TourMove.Love.takeIf { step.praise != null })).distinct()) }
            // Waits until the lit button stands still, then walks there.
            target = null
            val since = System.nanoTime()
            var steady = 0
            while (true) {
                val now = place()
                steady = if (step.spot == TourSpot.Bunny || (now != null && now == target)) steady + 1 else 0
                target = now
                if (steady >= 2 && (reduced || TourFrames.has(TourMove.Walkr))) break
                if ((System.nanoTime() - since) / 1_000_000 > PATIENCE_MS) {
                    if (now == null && step.spot.mayBeMissing) { tour.skipMissing(index); return@LaunchedEffect }
                    break
                }
                delay(90)
            }
            // The plan is worked out again for the place that was just found.
            repeat(2) { withFrameNanos { } }
            if (!reduced) {
                pen.go(latest.stand)
                while (pen.onItsWay()) delay(30)
            }
            pen.arrivedAt = System.nanoTime()
            reached = index
            haptics.tick()
            tour.settle()
            launch {
                // The page can still move a little: the light stays on the button.
                while (true) withFrameNanos { place()?.let { if (it != target) target = it } }
            }
            if (step.spot != TourSpot.Button) return@LaunchedEffect
            delay(GOODBYE_MS)
            if (!reduced) {
                target?.let { pen.jump(it.center); delay((TourPen.JUMP_SECONDS * 1000).toLong()) }
            }
            tour.land()
        }

        val lit = arrived && !tour.done && (step.spot != TourSpot.Button || tour.landed)
        /** On the way: hurry up. Standing there: point it out again. */
        fun missed() {
            if (reached != index) { pen.hurry(); return }
            if (tour.done) return
            misses++
            haptics.reject()
            pen.play(TourMove.Tap)
        }

        Dim(
            hole = lamp.takeIf { lit }, radius = lamp?.let { radius(step, it) } ?: 0f, misses = misses, top = top.value,
            shade = if (tour.done && step.opensPage) 0.3f else if (onPass) 0.45f else 0.66f,
            onMiss = ::missed, onHole = if (step.spot.lookOnly) ({ tour.pressed(step.spot) }) else null,
        )
        Box(Modifier.padding(top = top, bottom = bottom).fillMaxSize()) {
            if (step.spot == TourSpot.Swipe) {
                TourSwipeCard(
                    tour, enabled = arrived,
                    Modifier.offset(x = ((area.width - minOf(area.width - 96, 300f)) / 2).dp, y = (area.height * 0.165f).dp)
                        .size(minOf(area.width - 96, 300f).dp, minOf(area.height * 0.3f, 230f).dp),
                )
                // Drawn again over the card, which lies on top of the dimmed page.
                if (lit && lamp != null) Ring(lamp, radius(step, lamp), misses)
            }
            if (!tour.landed) {
                val after = when {
                    !tour.done -> null
                    step.spot == TourSpot.Swipe -> TourMove.Love
                    step.opensPage -> TourMove.Duck
                    else -> TourMove.Cheer
                }
                TourBunny(pen, plan.stand, plan.points, step.move, after?.let { it to pressedAt })
                if (arrived && !(step.spot == TourSpot.Swipe && tour.done)) {
                    // Tapping the bunny starts the tour; after that it just gets a cheer.
                    val touch = tourBunnyTouch(plan.stand)
                    Box(
                        Modifier.offset(touch.left.dp, touch.top.dp).size(touch.width.dp, touch.height.dp)
                            .pointerInput(index) {
                                detectTapGestures { if (step.spot == TourSpot.Bunny) tour.pressed(TourSpot.Bunny) else pen.play(TourMove.Cheer) }
                            }
                            .clearAndSetSemantics { },
                    )
                }
            }
            // The bubble goes away while the bunny is moving. A step worth a moment keeps it for the praise.
            val shown = arrived && (!tour.done || step.praise != null)
            val pop by animateFloatAsState(
                if (shown) 1f else 0f, if (shown && !reduced) spring(dampingRatio = 0.7f, stiffness = 340f) else snap(), label = "bubble",
            )
            Bubble(
                tour, step, plan.tail,
                Modifier
                    .offset(plan.bubble.left.dp, plan.bubble.top.dp)
                    .width(TourPlan.bubbleWidth(area, tourBunnyHeight(area)).dp)
                    .heightIn(max = (area.height * 0.46f).dp)
                    .onSizeChanged { bubble = Size(it.width / density, it.height / density) }
                    // Measured all the time, but only there to see and to press once the bunny has arrived.
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints)
                        layout(p.width, p.height) {
                            if (shown) p.placeWithLayer(0, 0) {
                                val scale = 0.6f + 0.4f * pop
                                scaleX = scale
                                scaleY = scale
                                alpha = pop.coerceIn(0f, 1f)
                                transformOrigin = origin(plan)
                            }
                        }
                    },
            )
        }
    }
}

private fun origin(plan: TourPlan): TransformOrigin {
    val along = plan.tail.along
    val x = along / plan.bubble.width.coerceAtLeast(1f)
    val y = along / plan.bubble.height.coerceAtLeast(1f)
    return when (plan.tail.side) {
        TourPlan.Side.Top -> TransformOrigin(x, 0f)
        TourPlan.Side.Bottom -> TransformOrigin(x, 1f)
        TourPlan.Side.Start -> TransformOrigin(0f, y)
        TourPlan.Side.End -> TransformOrigin(1f, y)
    }
}

/** The corner of the light round a button, in dp: the button's own, and 4 more for the gap. */
private fun radius(step: TourStep, target: Rect): Float = when (step.spot) {
    TourSpot.Party, TourSpot.Swipe, TourSpot.NoPass, TourSpot.Offline, TourSpot.Pass -> RvRadius.card.value + 4
    TourSpot.Qr -> RvRadius.control.value + 4
    TourSpot.Feedback -> RvRadius.thumb.value
    else -> minOf(target.width, target.height) / 2 + 4
}

/** The dimmed page with a hole for the lit button. Touches get through only there. [hole] is in dp from [top]. */
@Composable
private fun Dim(hole: Rect?, radius: Float, misses: Int, top: Float, shade: Float, onMiss: () -> Unit, onHole: (() -> Unit)?) {
    val miss by rememberUpdatedState(onMiss)
    val press by rememberUpdatedState(onHole)
    val dark by animateFloatAsState(shade, RvMotion.tween(RvMotion.STATE), label = "dim")
    val out = hole?.inflate(4f)?.translate(0f, top)
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
        val shape = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            if (out != null) addRoundRect(RoundRect(out.scale(density), CornerRadius(radius * density)))
        }
        drawPath(shape, Color.Black.copy(alpha = dark))
    }
    if (hole != null) Box(Modifier.fillMaxSize().padding(top = top.dp)) { Ring(hole, radius, misses) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth.value
        val h = maxHeight.value
        // Four walls round the hole, or one over everything.
        val walls = if (out == null) listOf(Rect(0f, 0f, w, h)) else listOf(
            Rect(0f, 0f, w, out.top), Rect(0f, out.bottom, w, h), Rect(0f, out.top, out.left, out.bottom), Rect(out.right, out.top, w, out.bottom),
        )
        walls.filter { it.width > 0 && it.height > 0 }.forEachIndexed { i, r ->
            key(i) {
                Box(Modifier.offset(r.left.dp, r.top.dp).size(r.width.dp, r.height.dp).pointerInput(Unit) { detectTapGestures { miss() } })
            }
        }
        if (out != null && press != null) {
            Box(Modifier.offset(out.left.dp, out.top.dp).size(out.width.dp, out.height.dp).pointerInput(Unit) { detectTapGestures { press?.invoke() } })
        }
    }
}

private fun Rect.scale(by: Float) = Rect(left * by, top * by, right * by, bottom * by)

/** The ring round the lit button. It breathes, and jumps when somebody presses the wrong place. Places in dp. */
@Composable
private fun Ring(target: Rect, radius: Float, misses: Int) {
    val reduced = LocalReducedMotion.current
    val size = remember { Animatable(if (reduced) 1f else 1.5f) }
    val wave = if (reduced) null else rememberInfiniteTransition(label = "ring")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearOutSlowInEasing)), label = "ring")
    LaunchedEffect(misses) {
        if (reduced) return@LaunchedEffect
        if (misses > 0 && size.value == 1f) size.animateTo(1.14f, tween(140))
        size.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 340f))
    }
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
        fun ring(out: Float, width: Float, alpha: Float) {
            val r = target.inflate(out).scale(density)
            val by = size.value
            val w = r.width * by
            val h = r.height * by
            drawRoundRect(
                Rv.ButtonRed.copy(alpha = alpha), Offset(r.center.x - w / 2, r.center.y - h / 2), Size(w, h),
                CornerRadius((radius - 4 + out).coerceAtLeast(4f) * density * by), style = Stroke(width * density),
            )
        }
        ring(3f, 3f, 1f)
        wave?.value?.let { t -> ring(4 + 14 * t, 2f, 0.9f * (1 - t)) }
    }
}

// The bubble

@Composable
private fun Bubble(tour: Walkthrough, step: TourStep, tail: TourPlan.Tail, modifier: Modifier) {
    val praise = step.praise.takeIf { tour.done }
    Column(
        modifier
            .drawWithCache {
                val box = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(20.dp.toPx()))) }
                val w = 11.dp.toPx()
                val long = TourPlan.TAIL.dp.toPx()
                val at = tail.along.dp.toPx()
                val (a, tip, b) = when (tail.side) {
                    TourPlan.Side.Top -> Triple(Offset(at - w, 1f), Offset(at, -long), Offset(at + w, 1f))
                    TourPlan.Side.Bottom -> Triple(Offset(at - w, size.height - 1), Offset(at, size.height + long), Offset(at + w, size.height - 1))
                    TourPlan.Side.Start -> Triple(Offset(1f, at - w), Offset(-long, at), Offset(1f, at + w))
                    TourPlan.Side.End -> Triple(Offset(size.width - 1, at - w), Offset(size.width + long, at), Offset(size.width - 1, at + w))
                }
                val point = Path().apply { moveTo(a.x, a.y); lineTo(tip.x, tip.y); lineTo(b.x, b.y); close() }
                val whole = Path().apply { op(box, point, PathOperation.Union) }
                onDrawBehind {
                    drawPath(whole, Rv.Surface2)
                    drawPath(whole, Rv.Hairline14, style = Stroke(1.dp.toPx()))
                }
            }
            // Taps on the bubble itself do nothing, and nothing under it reacts.
            .pointerInput(Unit) { detectTapGestures { } }
            // Very large text: the bubble scrolls instead of being cut off.
            .verticalScroll(rememberScrollState())
            .padding(start = RvSpace.l, end = RvSpace.l, top = RvSpace.m, bottom = if (tour.done) RvSpace.l else 0.dp),
    ) {
        Row(Modifier.padding(bottom = RvSpace.s).clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            TourChapter.entries.forEach { c ->
                val color = when { c == step.chapter -> Rv.ButtonRed; c < step.chapter -> Rv.TextDim; else -> Rv.Hairline14 }
                Box(Modifier.width(if (c == step.chapter) 18.dp else 6.dp).height(6.dp).clip(CircleShape).background(color))
            }
        }
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(
                praise ?: step.title, style = RvType.title, color = Rv.Text,
                modifier = Modifier.semantics { heading(); stateDescription = "Part ${step.chapter.ordinal + 1} of ${TourChapter.entries.size}" },
            )
            if (praise == null) Text(step.body, style = RvType.labelRegular, color = Rv.TextMuted, modifier = Modifier.padding(top = 2.dp))
        }
        if (!tour.done) {
            val skip: @Composable () -> Unit = {
                if (!tour.isLast) TextAction("Skip", tour::finish, color = Rv.TextMuted, contentDescription = "Skip the tour")
            }
            val rest: @Composable () -> Unit = {
                if (!tour.isFirst) TextAction("Back", tour::back, color = Rv.TextMuted)
                TextAction(if (tour.isLast) "Done" else if (tour.isFirst) "Start" else "Next", tour::next)
            }
            if (LocalDensity.current.fontScale >= 1.6f) Column { skip(); rest() }
            else Row(Modifier.fillMaxWidth().heightIn(min = RvSpace.touch), Arrangement.spacedBy(RvSpace.s), Alignment.CenterVertically) {
                skip()
                Spacer(Modifier.weight(1f))
                rest()
            }
        }
    }
}
