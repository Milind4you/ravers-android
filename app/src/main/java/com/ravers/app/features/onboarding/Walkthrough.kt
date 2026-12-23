package com.ravers.app.features.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ravers.app.app.AppTab
import com.ravers.app.app.BarBottomGap
import com.ravers.app.app.BarHeight
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/** What a step points at. */
enum class TourSpot { None, Tab, Planner }

/** One step of the app tour: the section it opens, what it points at and its words. */
data class TourStep(val tab: AppTab, val spot: TourSpot, val title: String, val body: String)

/** The tour, in order. The same steps and words as iOS Walkthrough.swift. */
val TourSteps = listOf(
    TourStep(AppTab.Home, TourSpot.None, "Welcome to RAVERS.IN", "Take a quick look around. It takes about a minute, and you can skip it any time."),
    TourStep(AppTab.Home, TourSpot.Tab, "Shop", "The app opens here. Browse the latest gear, save what you like and add it to your cart."),
    TourStep(AppTab.Party, TourSpot.Tab, "Party", "Pick your city and search by party, artist or venue. Open a party to see the lineup and venue, then book your pass."),
    TourStep(AppTab.Party, TourSpot.Planner, "Party planner", "Tap the bunny, then type or say what you feel like. It suggests parties, outfits and groups."),
    TourStep(AppTab.Partner, TourSpot.Tab, "Partner", "Tap Swipe to meet people who are going out too. When you both like each other, you can chat."),
    TourStep(AppTab.Partner, TourSpot.Tab, "Community", "Community is on the Partner page. It has extra tickets, carpools, and lost and found. Offline Groups let friends chat over Bluetooth with no internet."),
    TourStep(AppTab.Vault, TourSpot.Tab, "Vault", "Your passes, cart and orders are here. At the door, open a pass and show its QR code."),
    TourStep(AppTab.Profile, TourSpot.Tab, "Profile", "Edit your photos and details, ask to host a party or apply as a DJ. Tap App tour here to see this again."),
)

/** Where the tour is. [remember] is called once somebody finishes or skips it, so it never starts by itself again. */
class Walkthrough(seen: Boolean, private val remember: () -> Unit) {
    /** The step on screen, or null while the tour is closed. */
    var index by mutableStateOf<Int?>(null)
        private set
    private var seen by mutableStateOf(seen)

    val active: Boolean get() = index != null
    val step: TourStep? get() = index?.let(TourSteps::get)
    val isFirst: Boolean get() = index == 0
    val isLast: Boolean get() = index == TourSteps.lastIndex

    /** True until this account has finished or skipped the tour on this phone. */
    val due: Boolean get() = !seen && !active

    fun start() { index = 0 }

    fun next() {
        val i = index ?: return
        if (i < TourSteps.lastIndex) index = i + 1 else finish()
    }

    fun back() {
        val i = index ?: return
        if (i > 0) index = i - 1
    }

    /** Skip and Finish. */
    fun finish() {
        if (index == null) return
        index = null
        seen = true
        remember()
    }
}

/**
 * The tour over the real app: the page behind is the section being explained, and the light falls on the tab
 * (or the planner's bunny). Tapping the lit spot goes on, like Next. The system Back button goes one step back.
 */
@Composable
fun WalkthroughOverlay(tour: Walkthrough) {
    val open = tour.active
    val reduced = LocalReducedMotion.current
    val shown by animateFloatAsState(if (open) 1f else 0f, RvMotion.tween(RvMotion.BASE), label = "tour")
    // The last step stays drawn while the tour fades away.
    var last by remember { mutableStateOf(0) }
    val index = tour.index ?: last
    LaunchedEffect(tour.index) { tour.index?.let { last = it } }
    if (!open && shown == 0f) return
    BackHandler(enabled = open) { if (tour.isFirst) tour.finish() else tour.back() }

    val step = TourSteps[index]
    val density = LocalDensity.current
    val haptics = rememberHaptics()
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = shown }
            .semantics { paneTitle = "App tour" },
    ) {
        val spot: Rect? = with(density) {
            when (step.spot) {
                TourSpot.None -> null
                TourSpot.Tab -> {
                    val inner = RvSpace.gutter + RvSpace.s
                    val slot = (maxWidth - inner * 2) / AppTab.entries.size
                    val top = maxHeight - navInset - BarBottomGap - BarHeight + RvSpace.s
                    Rect(Offset((inner + slot * step.tab.ordinal).toPx(), top.toPx()), Size(slot.toPx(), (BarHeight - RvSpace.s * 2).toPx()))
                }
                TourSpot.Planner -> {
                    val side = RvSpace.touch + RvSpace.l
                    val center = Offset((maxWidth - RvSpace.gutter - RvSpace.touch / 2).toPx(), (statusInset + RvSpace.s + RvSpace.touch / 2).toPx())
                    Rect(center, side.toPx() / 2)
                }
            }
        }
        val currentSpot by rememberUpdatedState(spot)
        // The light glides from one tab to the next.
        val left = remember { Animatable(spot?.left ?: 0f) }
        var lit by remember { mutableStateOf(spot) }
        val glide = RvMotion.tween<Float>(RvMotion.BASE)
        LaunchedEffect(spot) {
            val from = lit
            lit = spot
            if (spot == null) return@LaunchedEffect
            if (reduced || from == null || from.top != spot.top) left.snapTo(spot.left) else left.animateTo(spot.left, glide)
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .pointerInput(tour) {
                    // Every touch stops here, so the page behind never moves.
                    detectTapGestures { at -> if (tour.active && currentSpot?.contains(at) == true) { haptics.tick(); tour.next() } }
                }
                .clearAndSetSemantics { },
        ) {
            drawRect(Color.Black.copy(alpha = 0.72f))
            lit?.let { r ->
                val at = Offset(left.value, r.top)
                val corner = CornerRadius(r.height / 2)
                drawRoundRect(Color.Black, at, r.size, corner, blendMode = BlendMode.Clear)
                drawRoundRect(Rv.ButtonRed, at, r.size, corner, style = Stroke(2.dp.toPx()))
            }
        }

        val place = when (step.spot) {
            TourSpot.None -> Alignment.Center
            TourSpot.Tab -> Alignment.BottomCenter
            TourSpot.Planner -> Alignment.TopCenter
        }
        val barClear = navInset + BarBottomGap + BarHeight + RvSpace.l
        val topClear = statusInset + RvSpace.s + RvSpace.touch + RvSpace.xl
        Box(
            Modifier
                .fillMaxSize()
                .padding(
                    start = RvSpace.gutter, end = RvSpace.gutter,
                    top = if (step.spot == TourSpot.Planner) topClear else statusInset + RvSpace.l,
                    bottom = if (step.spot == TourSpot.Tab) barClear else navInset + RvSpace.l,
                ),
            contentAlignment = place,
        ) { TourCard(tour, index) }
    }
}

@Composable
private fun TourCard(tour: Walkthrough, index: Int) {
    val shape = RoundedCornerShape(RvRadius.card)
    val count = TourSteps.size
    Column(
        Modifier
            .widthIn(max = 440.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(Rv.Surface)
            .border(1.dp, Rv.Hairline12, shape)
            // Taps on the card itself do nothing.
            .pointerInput(Unit) { detectTapGestures { } }
            // Large text on a small phone: the card scrolls instead of being cut off.
            .verticalScroll(rememberScrollState())
            .padding(RvSpace.cardInner),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${index + 1} of $count", style = RvType.monoS, color = Rv.TextMuted,
                modifier = Modifier.weight(1f).semantics { contentDescription = "Step ${index + 1} of $count" },
            )
            if (index < count - 1) TextAction("Skip", tour::finish, color = Rv.TextMuted, contentDescription = "Skip the tour")
            else Box(Modifier.height(RvSpace.touch))
        }
        val fadeInWords = RvMotion.tween<Float>(RvMotion.BASE)
        val fadeOutWords = RvMotion.tween<Float>(RvMotion.MICRO)
        AnimatedContent(
            index,
            transitionSpec = { fadeIn(fadeInWords) togetherWith fadeOut(fadeOutWords) },
            label = "tour words",
        ) { i ->
            Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Text(TourSteps[i].title, style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
                Text(TourSteps[i].body, style = RvType.body, color = Rv.TextMuted)
            }
        }
        Row(
            Modifier.padding(top = RvSpace.l).clearAndSetSemantics { },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(count) { i ->
                Box(Modifier.width(if (i == index) 20.dp else 6.dp).height(6.dp).clip(CircleShape).background(if (i == index) Rv.ButtonRed else Rv.Hairline14))
            }
        }
        val forward = if (index == count - 1) "Finish" else "Next"
        // Side by side, or one under the other when the text is very large.
        if (LocalDensity.current.fontScale >= 1.6f) {
            Column(Modifier.fillMaxWidth().padding(top = RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                if (index > 0) RvButton("Back", tour::back, Modifier.fillMaxWidth(), variant = RvButtonVariant.Outline)
                RvButton(forward, tour::next, Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(top = RvSpace.l), horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                if (index > 0) RvButton("Back", tour::back, Modifier.weight(1f), variant = RvButtonVariant.Outline)
                RvButton(forward, tour::next, Modifier.weight(1f))
            }
        }
    }
}
