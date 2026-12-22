package com.ravers.app.features.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvEyebrow
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvWordmark
import com.ravers.app.core.components.SignalBackground
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * First-launch welcome, shown once to somebody who is signed out: two pages to swipe. The twin of iOS OnboardingView.
 *   1. Parties & tickets: a fan of tickets that deals out, a scanned barcode and a search that types.
 *   2. Community: crews, carpools, extra tickets and chat circling a pulsing crew.
 * The pictures are drawings (their tickets are samples) and hidden from screen readers. Reduced motion keeps them still.
 */

internal data class WelcomePage(val eyebrow: String, val title: String, val body: String, val points: List<Pair<String, String>>)

internal val WelcomePages = listOf(
    WelcomePage(
        "Parties & tickets", "Find your\nnext night.",
        "Every rave in your city, one search away. Book in seconds and your ticket waits in your Vault.",
        listOf(
            "rv.search" to "Search by party, artist, venue or genre",
            "rv.qr" to "QR tickets that scan straight in at the door",
            "bookmark.fill" to "Save parties and never miss a drop",
        ),
    ),
    WelcomePage(
        "Community", "Never rave\nalone.",
        "Meet the people going to the same party. Everything updates live, the moment it happens.",
        listOf(
            "person.3.fill" to "Start a crew and chat in real time",
            "car.fill" to "Carpool or plan the trip together",
            "ticket.fill" to "Pass on extra tickets, 18+ only",
        ),
    ),
)

private fun icon(name: String): ImageVector = if (name == "car.fill") Icons.Filled.DirectionsCar else RvIcons.of(name)

@Composable
fun WelcomeView(onDone: () -> Unit) {
    val pager = rememberPagerState { WelcomePages.size }
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val last = pager.currentPage == WelcomePages.lastIndex
    BackHandler(enabled = pager.currentPage > 0) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }

    SignalBackground(Modifier.fillMaxSize().background(Rv.Background), intensity = 0.75f) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(top = RvSpace.s).heightIn(min = RvSpace.touch),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RvWordmark()
                Spacer(Modifier.weight(1f))
                if (!last) TextAction("Skip", onDone, color = Rv.TextMuted, contentDescription = "Skip the welcome pages")
            }
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f)) { i ->
                val active = pager.currentPage == i
                Page(
                    WelcomePages[i], active,
                    // The picture trails the swipe a little, shrinks and fades.
                    hero = Modifier.graphicsLayer {
                        val away = ((pager.currentPage - i) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
                        translationX = -away * 90.dp.toPx()
                        val s = 1f - abs(away) * 0.12f
                        scaleX = s; scaleY = s
                        alpha = 1f - abs(away) * 0.6f
                    },
                ) { if (i == 0) TicketsPicture(active) else CommunityPicture(active) }
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                Dots(pager.currentPage, WelcomePages.size)
                RvButton(
                    if (last) "Get started" else "Next",
                    onClick = {
                        haptics.tick()
                        if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                    },
                    modifier = Modifier.widthIn(max = 440.dp),
                )
            }
        }
    }
}

@Composable
private fun Dots(current: Int, count: Int) {
    Row(
        Modifier.semantics(mergeDescendants = true) { contentDescription = "Page ${current + 1} of $count" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(count) { i ->
            val width by animateDpAsState(if (i == current) 26.dp else 8.dp, RvMotion.tween(), label = "dot")
            Box(Modifier.size(width, 8.dp).clip(RvRadius.pill).background(if (i == current) Rv.Red else Color.White.copy(alpha = 0.25f)))
        }
    }
}

/**
 * The picture over the words. The words take what they need and the picture gets the rest; on a short phone or with
 * large text the paragraph goes first, and then the words scroll.
 */
@Composable
private fun Page(page: WelcomePage, active: Boolean, hero: Modifier, picture: @Composable BoxScope.() -> Unit) {
    var shown by remember { mutableStateOf(false) }
    // The lines come in again every time the page comes into view.
    LaunchedEffect(active) {
        shown = false
        if (active) { delay(60); shown = true }
    }
    Layout(
        content = {
            Box(hero.clearAndSetSemantics { }, contentAlignment = Alignment.Center, content = picture)
            Words(page, shown, paragraph = true)
            Words(page, shown, paragraph = false)
        },
        modifier = Modifier.fillMaxSize(),
    ) { (art, full, short), c ->
        val loose = c.copy(minHeight = 0)
        val whole = full.measure(loose)
        val words = if (c.maxHeight - whole.height >= 300.dp.roundToPx()) whole else short.measure(loose)
        val room = (c.maxHeight - words.height).coerceAtLeast(0)
        val shownArt = if (room >= 96.dp.roundToPx()) art.measure(c.copy(minHeight = room, maxHeight = room)) else null
        layout(c.maxWidth, c.maxHeight) {
            shownArt?.place(0, 0)
            words.place(0, c.maxHeight - words.height)
        }
    }
}

@Composable
private fun Words(page: WelcomePage, shown: Boolean, paragraph: Boolean) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter).padding(top = RvSpace.s, bottom = RvSpace.xl),
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        RvEyebrow(page.eyebrow, Modifier.reveal(shown, 0))
        Text(page.title, style = RvType.displayL, color = Rv.Text, modifier = Modifier.reveal(shown, 1).semantics { heading() })
        if (paragraph) Text(page.body, style = RvType.body, color = Rv.TextMuted, modifier = Modifier.widthIn(max = 440.dp).reveal(shown, 2))
        Column(Modifier.padding(top = RvSpace.xs), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            page.points.forEachIndexed { i, (symbol, text) ->
                Row(Modifier.reveal(shown, 3 + i), horizontalArrangement = Arrangement.spacedBy(RvSpace.m), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(Rv.RedTint), contentAlignment = Alignment.Center) {
                        Icon(icon(symbol), null, tint = Rv.RedText, modifier = Modifier.size(16.dp))
                    }
                    Text(text, style = RvType.label, color = Rv.Text, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** Fades and lifts a line in, one [step] after another. */
@Composable
private fun Modifier.reveal(shown: Boolean, step: Int): Modifier {
    val reduced = LocalReducedMotion.current
    val t by animateFloatAsState(
        if (shown || reduced) 1f else 0f,
        if (reduced || !shown) snap() else tween(500, delayMillis = step * 70, easing = RvMotion.EaseOut),
        label = "reveal",
    )
    return graphicsLayer { alpha = t; translationY = (1f - t) * 18.dp.toPx() }
}

/** Draws [content] at its design size and shrinks it to the room there is. Its text ignores the phone's font size. */
@Composable
private fun Picture(width: Int, height: Int, content: @Composable BoxScope.() -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val scale = min(1f, min(maxHeight / height.dp, maxWidth / width.dp))
            Box(
                Modifier.requiredSize(width.dp, height.dp).graphicsLayer { scaleX = scale; scaleY = scale },
                contentAlignment = Alignment.Center, content = content,
            )
        }
    }
}

/** 0 to 1 when the page comes into view, with a small overshoot. */
@Composable
private fun rememberEntrance(active: Boolean, delayMs: Long): Animatable<Float, *> {
    val reduced = LocalReducedMotion.current
    val t = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(active, reduced) {
        if (reduced) { t.snapTo(1f); return@LaunchedEffect }
        if (!active) return@LaunchedEffect
        t.snapTo(0f)
        delay(delayMs)
        t.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 60f))
    }
    return t
}

/** A label on a dark pill. */
@Composable
private fun Chip(icon: ImageVector, text: String, tint: Color, modifier: Modifier = Modifier) {
    Row(
        modifier.height(34.dp).clip(RvRadius.pill).background(Rv.Surface1).border(1.dp, Rv.Hairline10, RvRadius.pill).padding(horizontal = RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
        Text(text, style = RvType.label, color = Rv.Text, maxLines = 1)
    }
}

/** A chip that bobs gently while [moving]. */
@Composable
private fun BobbingChip(icon: ImageVector, text: String, tint: Color, moving: Boolean, delayMs: Int, modifier: Modifier) {
    if (!moving) return Chip(icon, text, tint, modifier)
    val y = rememberInfiniteTransition(label = "bob").animateFloat(
        5f, -7f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset(delayMs)), label = "y",
    )
    Chip(icon, text, tint, modifier.graphicsLayer { translationY = y.value.dp.toPx() })
}

// ───────────────────────── Page 1: tickets ─────────────────────────

private class SampleTicket(val image: String, val title: String, val time: String, val price: String)

private val Tickets = listOf(
    SampleTicket("party-2", "Warehouse 09", "Fri, 10 PM", "₹999"),
    SampleTicket("party-1", "Deep Signal", "Sat, 9 PM", "₹1,499"),
    SampleTicket("party-3", "Night Shift", "Sun, 6 PM", "₹799"),
)

@Composable
private fun TicketsPicture(active: Boolean) {
    val moving = active && !LocalReducedMotion.current
    val dealt = rememberEntrance(active, 200)
    Picture(380, 420) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.dp)) {
            TypingSearch(active, Modifier.graphicsLayer { alpha = dealt.value.coerceIn(0f, 1f); translationY = (1f - dealt.value) * -12.dp.toPx() })
            Box(Modifier.size(380.dp, 320.dp), contentAlignment = Alignment.Center) {
                Tickets.forEachIndexed { i, t ->
                    val side = i - 1f
                    TicketCard(
                        t, scanning = i == 1 && moving,
                        Modifier.zIndex(if (i == 1) 2f else 0f).graphicsLayer {
                            transformOrigin = TransformOrigin(0.5f, 1f)
                            rotationZ = side * 11f * dealt.value
                            translationX = side * 82.dp.toPx() * dealt.value
                            translationY = (abs(side) * 22f * dealt.value + 40f * (1f - dealt.value)).dp.toPx()
                            alpha = if (i == 1) 1f else dealt.value.coerceIn(0f, 1f)
                        },
                    )
                }
                val chips = Modifier.zIndex(3f).graphicsLayer { alpha = dealt.value.coerceIn(0f, 1f) }
                BobbingChip(RvIcons.of("flame.fill"), "Selling fast", Rv.Warning, moving, 0, Modifier.offset((-112).dp, (-150).dp).then(chips))
                BobbingChip(RvIcons.of("checkmark.seal.fill"), "In your Vault", Rv.Success, moving, 700, Modifier.offset(0.dp, 158.dp).then(chips))
            }
        }
    }
}

private val CardWidth = 176.dp
private val CardImage = 150.dp

/** A rounded card with a half circle bitten out of each side at the tear line. */
private fun ticketShape(density: Density) = GenericShape { size, _ ->
    with(density) {
        val r = 9.dp.toPx(); val y = CardImage.toPx()
        val card = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(18.dp.toPx()))) }
        val bites = Path().apply {
            addOval(Rect(Offset(0f, y), r))
            addOval(Rect(Offset(size.width, y), r))
        }
        op(card, bites, PathOperation.Difference)
    }
}

@Composable
private fun TicketCard(t: SampleTicket, scanning: Boolean, modifier: Modifier) {
    val density = LocalDensity.current
    val shape = remember(density) { ticketShape(density) }
    Column(modifier.width(CardWidth).clip(shape).background(Rv.Surface2).border(1.dp, Rv.Border, shape)) {
        Box(Modifier.size(CardWidth, CardImage)) {
            RvImage(t.image, Modifier.fillMaxSize())
            Text(
                t.price, style = RvType.monoS, color = Rv.OnRed,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RvRadius.pill).background(Rv.ButtonRed).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Canvas(Modifier.fillMaxWidth().height(1.dp).padding(horizontal = 14.dp)) {
            val dash = 4.dp.toPx()
            drawLine(Color.White.copy(alpha = 0.25f), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)))
        }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(t.title, style = RvType.bodyStrong, color = Rv.Text, maxLines = 1)
            Text(t.time, style = RvType.monoS, color = Rv.TextDim)
            Barcode(scanning, Modifier.padding(top = 4.dp).fillMaxWidth().height(26.dp))
        }
    }
}

private val Bars = listOf(2, 1, 3, 1, 1, 2, 4, 1, 2, 1, 3, 2, 1, 1, 3, 1, 2, 4, 1, 2, 1, 1, 3, 1, 2, 2, 1, 3)

/** A barcode; while [scanning] a red line sweeps over it. */
@Composable
private fun Barcode(scanning: Boolean, modifier: Modifier) {
    val sweep = if (!scanning) null else rememberInfiniteTransition(label = "scan")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "x")
    Canvas(modifier.clip(RvRadius.shapeThumb)) {
        var x = 0f
        for (w in Bars) {
            if (x > size.width) break
            drawRect(Rv.TextMuted, Offset(x, 0f), Size(w.dp.toPx(), size.height))
            x += (w + 2).dp.toPx()
        }
        sweep?.let {
            val w = 18.dp.toPx()
            val left = it.value * (size.width - w)
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Rv.Red, Color.Transparent), left, left + w), Offset(left, 0f), Size(w, size.height))
        }
    }
}

private val Searches = listOf("techno this weekend", "warehouse parties", "house in Mumbai", "your favourite DJ")

/** The party search, typing its own examples. */
@Composable
private fun TypingSearch(active: Boolean, modifier: Modifier) {
    val reduced = LocalReducedMotion.current
    var typed by remember { mutableStateOf(if (reduced) Searches[0] else "") }
    LaunchedEffect(active, reduced) {
        if (reduced) { typed = Searches[0]; return@LaunchedEffect }
        if (!active) return@LaunchedEffect
        var n = 0
        while (true) {
            val words = Searches[n++ % Searches.size]
            for (i in 0..words.length) { typed = words.take(i); delay(55) }
            delay(1300)
            while (typed.isNotEmpty()) { typed = typed.dropLast(1); delay(22) }
        }
    }
    Row(
        modifier.size(250.dp, 44.dp).clip(RvRadius.pill).background(Rv.Surface1).border(1.dp, Rv.Hairline10, RvRadius.pill).padding(horizontal = RvSpace.l),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RvIcons.Search, null, tint = Rv.TextMuted, modifier = Modifier.size(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(typed, style = RvType.label, color = Rv.Text, maxLines = 1)
            if (!reduced) Box(Modifier.size(2.dp, 16.dp).background(Rv.Red))
        }
    }
}

// ───────────────────────── Page 2: community ─────────────────────────

/** Where circling label [i] of [count] sits after [seconds], in dp from the middle. The first starts at the top. */
internal fun orbitOffset(i: Int, count: Int, seconds: Float): Pair<Float, Float> {
    val angle = i.toDouble() / count * 2 * PI + seconds * 0.18 - PI / 2
    return (cos(angle) * 145).toFloat() to (sin(angle) * 155).toFloat()
}

private const val ORBIT_SECONDS = (2 * PI / 0.18).toFloat()

@Composable
private fun CommunityPicture(active: Boolean) {
    val moving = active && !LocalReducedMotion.current
    val shown = rememberEntrance(active, 100)
    val clock = if (!moving) null else rememberInfiniteTransition(label = "orbit")
        .animateFloat(0f, ORBIT_SECONDS, infiniteRepeatable(tween((ORBIT_SECONDS * 1000).roundToInt(), easing = LinearEasing)), label = "t")
    val labels = listOf(
        Triple("person.3.fill", "Crew, 6 going", Rv.RedText),
        Triple("car.fill", "Carpool, 2 seats", Rv.Success),
        Triple("ticket.fill", "Extra ticket", Rv.Warning),
        Triple("bubble.left.and.bubble.right.fill", "Live chat", Color(0xFF7AA2FF)),
    )
    Picture(440, 400) {
        Pulse(moving)
        Canvas(Modifier.size(290.dp, 310.dp)) {
            drawOval(Color.White.copy(alpha = 0.08f), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 6.dp.toPx()))))
        }
        Crew(Modifier.graphicsLayer { val s = 0.4f + 0.6f * shown.value; scaleX = s; scaleY = s; alpha = shown.value.coerceIn(0f, 1f) })
        labels.forEachIndexed { i, (symbol, text, tint) ->
            Chip(
                icon(symbol), text, tint,
                Modifier.offset {
                    val (x, y) = orbitOffset(i, labels.size, clock?.value ?: 0f)
                    IntOffset((x * shown.value).dp.roundToPx(), (y * shown.value).dp.roundToPx())
                }.graphicsLayer { val s = 0.2f + 0.8f * shown.value; scaleX = s; scaleY = s; alpha = shown.value.coerceIn(0f, 1f) },
            )
        }
    }
}

/** The middle: three ravers side by side and a live mark. */
@Composable
private fun Crew(modifier: Modifier) {
    val people = listOf("A" to Rv.Red, "K" to Color(0xFF7A1FF2), "M" to Color(0xFFF27A05))
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Row(horizontalArrangement = Arrangement.spacedBy((-14).dp)) {
            people.forEach { (initial, color) ->
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(Rv.Background).padding(3.dp).clip(CircleShape)
                        .background(Brush.linearGradient(listOf(color, color.copy(alpha = 0.55f)))),
                    contentAlignment = Alignment.Center,
                ) { Text(initial, style = RvType.title.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold), color = Color.White) }
            }
        }
        Row(
            Modifier.clip(RvRadius.pill).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(Rv.Success))
            Text("Live", style = RvType.monoS, color = Rv.Text)
        }
    }
}

/** A red glow with rings that grow and fade while [moving]. */
@Composable
private fun Pulse(moving: Boolean) {
    val t = if (!moving) null else rememberInfiniteTransition(label = "pulse")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "t")
    Canvas(Modifier.size(290.dp)) {
        val glow = 110.dp.toPx()
        drawCircle(Brush.radialGradient(listOf(Rv.Red.copy(alpha = 0.45f), Color.Transparent), center, glow), glow)
        if (t != null) for (i in 0 until 3) {
            val p = (t.value + i / 3f) % 1f
            val out = 1f - (1f - p) * (1f - p)
            drawCircle(Color.White.copy(alpha = 0.14f * (1f - p)), 60.dp.toPx() * (0.9f + 1.4f * out), style = Stroke(1.5.dp.toPx()))
        }
    }
}
