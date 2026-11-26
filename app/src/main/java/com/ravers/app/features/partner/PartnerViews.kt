package com.ravers.app.features.partner

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalMatches
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.Route
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.PartnerKeyTag
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.SignalBackground
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.TabHeader
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvGradient
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.match.ChatUnlockLabel
import com.ravers.app.features.match.MatchStore
import com.ravers.app.features.match.MonogramPortrait
import com.ravers.app.features.match.RaverPortrait
import com.ravers.app.features.match.rememberIsUnlocked
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

// ───────────────────────── Discovery ─────────────────────────

@Composable
fun PartnerView(goToProfile: () -> Unit = {}) {
    val store = LocalMatches.current
    val profile = LocalProfile.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()

    // Silent background refresh: no spinner, swipes stay enabled, the deck order is preserved.
    LaunchedEffect(Unit) {
        while (true) {
            store.load()
            delay(8000)
        }
    }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        // Soft red bloom and a light streak sweeping across the top right of the screen.
        Box(Modifier.fillMaxWidth().height(420.dp).background(Brush.radialGradient(listOf(Rv.RedDeep.copy(alpha = 0.28f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(900f, 250f), radius = 900f)))
        LightStreak(Modifier.fillMaxWidth().height(380.dp), from = Offset(0.55f, 0.18f), bend = Offset(0.72f, 0.78f), to = Offset(1.05f, 0.9f))
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            Row(
                Modifier.fillMaxWidth().padding(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RvImage("subscription-logo", Modifier.width(140.dp).height(38.dp), contentScale = ContentScale.Crop, contentDescription = "RAVERS.IN")
                Spacer(Modifier.weight(1f))
                CrewPill(store.crewCount) { nav.push(Route.MatchesInbox) }
            }
            Column(Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.m, bottom = RvSpace.m)) {
                Text("FIND YOUR\nCREW", style = PartnerLook.hero, color = Rv.Text, modifier = Modifier.semantics { heading() })
                Text("CONNECT  •  RAVE  •  REPEAT", style = PartnerLook.tracked, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.s))
                Box(Modifier.padding(top = RvSpace.s).width(232.dp).height(1.dp).background(Brush.horizontalGradient(listOf(Rv.BorderStrong, Color.Transparent))))
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter),
                verticalArrangement = Arrangement.spacedBy(RvSpace.s),
            ) {
                if (!profile.isLoading && (profile.ghostMode || profile.profile?.displayName.isNullOrEmpty())) {
                    GlassNudge(
                        if (profile.ghostMode) "Ghost mode is on, so nobody can swipe on you. Complete your profile and turn it off to be found."
                        else "Complete your profile so other members can swipe on you.",
                        symbol = if (profile.ghostMode) "eye.slash" else "person",
                        actionTitle = "Update",
                        onAction = goToProfile,
                    )
                }
                store.errorMessage?.let { error ->
                    RvBanner(error, actionTitle = "Retry", onAction = { scope.launch { store.refresh() } })
                }
                store.notice?.let { Text(it, style = RvType.bodyS, color = Rv.TextMuted) }
                if (store.showingSamples) {
                    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of("sparkles"), null, tint = Rv.Red, modifier = Modifier.size(13.dp))
                        Eyebrow("Sample profiles", color = Rv.RedText)
                    }
                    Text(
                        "Try swiping with sample ravers. Real profiles appear here when other members are discoverable.",
                        style = RvType.bodyS, color = Rv.TextMuted,
                    )
                }
            }
            SwipeDeck(
                store,
                Modifier.height(620.dp).fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.m),
                onViewMatches = { nav.push(Route.MatchesInbox) },
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.xl).padding(top = RvSpace.s, bottom = RvSpace.xl),
                horizontalArrangement = Arrangement.spacedBy(RvSpace.m, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(RvIcons.of("lock"), null, tint = Rv.TextMuted, modifier = Modifier.size(18.dp))
                Text(
                    "Real connections need two right swipes. Messages unlock 3 hours after a mutual match.".uppercase(),
                    style = PartnerLook.tracked.copy(fontSize = 11.sp, lineHeight = 17.sp, letterSpacing = 0.1.em),
                    color = Rv.TextMuted,
                )
            }
        }
    }

    store.lastMatch?.let { matched ->
        MatchMoment(
            store,
            matched,
            onMessage = {
                store.lastMatch = null
                nav.push(Route.Chat(matched))
            },
            onDismiss = { store.lastMatch = null },
        )
    }
}

// ───────────────────────── Swipe deck ─────────────────────────

/** Deck animation state, hoisted so the card underneath can react to the top card's drag. */
@Stable
private class DeckState {
    val offsetX = Animatable(0f)
    val fade = Animatable(1f)
    var flinging by mutableStateOf(false)

    /** 0 → 1 as the top card leaves; drives the peeking card's scale-up. */
    fun progress(threshold: Float): Float = max((abs(offsetX.value) / threshold).coerceIn(0f, 1f), 1f - fade.value)
}

private val StampStyle = RvType.eyebrow.copy(fontSize = 28.sp, lineHeight = 30.sp, letterSpacing = 0.12.em)

@Composable
private fun SwipeDeck(store: MatchStore, modifier: Modifier, onViewMatches: () -> Unit) {
    val scope = rememberCoroutineScope()
    val deck = remember { DeckState() }
    val haptics = rememberHaptics()
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val threshold = with(density) { 96.dp.toPx() }
    var widthPx by remember { mutableStateOf(with(density) { 360.dp.toPx() }) }
    val top = store.topCandidate

    // Whatever removed the old top card (a swipe, a poll), the new one starts centred.
    LaunchedEffect(top?.id) {
        if (!deck.flinging) {
            deck.offsetX.snapTo(0f)
            deck.fade.snapTo(1f)
        }
    }

    fun commit(raver: RaverProfile, liked: Boolean, velocity: Float) {
        if (deck.flinging) return
        if (!store.canSwipe(raver)) {
            haptics.reject()
            scope.launch { deck.offsetX.animateTo(0f, RvMotion.springSpec(reduced, Spring.DampingRatioMediumBouncy)) }
            store.swipe(raver, liked) // surfaces the reason in errorMessage
            return
        }
        deck.flinging = true
        scope.launch {
            var recorded = false
            try {
                if (reduced) {
                    deck.fade.animateTo(0f, tween(RvMotion.FAST))
                } else {
                    val direction = if (liked) 1f else -1f
                    val target = direction * widthPx * 1.5f
                    val remaining = abs(target - deck.offsetX.value)
                    val flungFast = abs(velocity) > threshold * 6f && velocity * direction > 0
                    val speed = max(abs(velocity), widthPx * 3.2f)
                    val duration = (remaining / speed * 1000f).toInt().coerceIn(140, 320)
                    deck.offsetX.animateTo(
                        target,
                        tween(duration, easing = if (flungFast) LinearEasing else FastOutLinearInEasing),
                        initialVelocity = if (flungFast) velocity else 0f,
                    )
                }
                store.swipe(raver, liked)
                recorded = true
                deck.offsetX.snapTo(0f)
                deck.fade.snapTo(1f)
            } finally {
                // Leaving the tab mid-fling cancels the animation; the swipe still counts.
                if (!recorded) store.swipe(raver, liked)
                deck.flinging = false
            }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
        Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { widthPx = it.width.toFloat() }) {
            val visible = store.candidates.take(2)
            if (visible.isNotEmpty()) {
                // Glass edges peeking under the deck, like a stack of cards.
                DeckEdge(Modifier.matchParentSize().padding(horizontal = 26.dp).offset(y = 18.dp))
                DeckEdge(Modifier.matchParentSize().padding(horizontal = 12.dp).offset(y = 9.dp))
            }
            when {
                visible.isEmpty() && !store.hasCompletedFirstLoad -> Skeleton(Modifier.fillMaxSize(), RvRadius.shapeL)
                visible.isEmpty() -> Column(
                    Modifier.fillMaxSize().clip(RvRadius.shapeL).background(Rv.Surface).border(1.dp, Rv.Hairline, RvRadius.shapeL),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    RvEmptyState(
                        "waveform", "You're all caught up", "Scan again for ravers who just joined, or explore your matches.",
                        actionTitle = if (store.isLoading) "SCANNING…" else "SCAN NEARBY RAVERS",
                        onAction = { if (!store.isLoading) scope.launch { store.refresh() } },
                    )
                    TextAction("VIEW MATCHES", onViewMatches)
                }
                else -> {
                    // Bottom card first so the top card draws over it.
                    for (index in visible.indices.reversed()) {
                        val raver = visible[index]
                        key(raver.id) {
                            // One call site for both slots, so the peeking card is promoted in place
                            // (same composition, no image reload) when the top card leaves.
                            val isTop = index == 0
                            DeckCard(
                                raver,
                                if (isTop) {
                                    Modifier.fillMaxSize().swipeable(
                                        raver, deck, scope, threshold, { widthPx }, reduced, { haptics.tick() },
                                        onCommit = { liked, v -> commit(raver, liked, v) },
                                    )
                                } else {
                                    Modifier.fillMaxSize().clearAndSetSemantics {}.graphicsLayer {
                                        val p = deck.progress(threshold)
                                        val s = 0.95f + 0.05f * p
                                        scaleX = s
                                        scaleY = s
                                        translationY = (1f - p) * 14.dp.toPx()
                                        alpha = p
                                    }
                                },
                            ) { if (isTop) Stamps(deck, threshold) }
                        }
                    }
                }
            }
        }
        val raver = top
        Row(
            Modifier.fillMaxWidth().padding(top = RvSpace.m),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.xxl, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeckButton(
                symbol = "xmark", label = raver?.let { "Pass on ${it.name}" } ?: "Pass",
                size = 64.dp, primary = false, enabled = raver != null && !deck.flinging,
            ) { raver?.let { commit(it, liked = false, velocity = 0f) } }
            DeckButton(
                symbol = "heart.fill", label = raver?.let { "Like ${it.name}" } ?: "Like",
                size = 84.dp, primary = true, enabled = raver != null && !deck.flinging,
            ) { raver?.let { commit(it, liked = true, velocity = 0f) } }
        }
    }
}

/**
 * Drag-to-swipe for the top card. The offset is read only inside [graphicsLayer], so dragging
 * never recomposes the card. The gesture sits before the transform, in untransformed coordinates.
 */
private fun Modifier.swipeable(
    raver: RaverProfile,
    deck: DeckState,
    scope: CoroutineScope,
    threshold: Float,
    widthPx: () -> Float,
    reduced: Boolean,
    tick: () -> Unit,
    onCommit: (liked: Boolean, velocity: Float) -> Unit,
): Modifier = this
    .semantics {
        customActions = listOf(
            CustomAccessibilityAction("Like ${raver.name}") { onCommit(true, 0f); true },
            CustomAccessibilityAction("Pass on ${raver.name}") { onCommit(false, 0f); true },
        )
    }
    .pointerInput(raver.id, reduced) {
        val tracker = VelocityTracker()
        var beyond = false
        detectHorizontalDragGestures(
            onDragStart = {
                tracker.resetTracking()
                beyond = false
            },
            onDragEnd = {
                if (deck.flinging) return@detectHorizontalDragGestures
                val velocity = tracker.calculateVelocity().x
                val x = deck.offsetX.value
                val flick = abs(velocity) > threshold * 6f && abs(x) > threshold * 0.25f && velocity * x > 0
                when {
                    x > threshold || (flick && x > 0) -> onCommit(true, velocity)
                    x < -threshold || (flick && x < 0) -> onCommit(false, velocity)
                    else -> scope.launch {
                        deck.offsetX.animateTo(0f, RvMotion.springSpec(reduced, Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), initialVelocity = velocity)
                    }
                }
            },
            onDragCancel = {
                scope.launch { deck.offsetX.animateTo(0f, RvMotion.springSpec(reduced)) }
            },
        ) { change, amount ->
            if (deck.flinging) return@detectHorizontalDragGestures
            change.consume()
            tracker.addPosition(change.uptimeMillis, change.position)
            val next = deck.offsetX.value + amount
            val over = abs(next) > threshold
            if (over != beyond) {
                if (over) tick()
                beyond = over
            }
            scope.launch(start = CoroutineStart.UNDISPATCHED) { deck.offsetX.snapTo(next) }
        }
    }
    .graphicsLayer {
        val x = deck.offsetX.value
        translationX = x
        rotationZ = if (reduced) 0f else (x / widthPx()) * 14f
        transformOrigin = TransformOrigin(0.5f, 0.85f)
        alpha = deck.fade.value
    }

/** LIKE / PASS stamps whose opacity tracks the drag (read in the draw layer only). */
@Composable
private fun BoxScope.Stamps(deck: DeckState, threshold: Float) {
    Text(
        "LIKE",
        style = StampStyle,
        color = Rv.Red,
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(RvSpace.xl)
            .graphicsLayer {
                alpha = (deck.offsetX.value / threshold).coerceIn(0f, 1f)
                rotationZ = -12f
            }
            .border(3.dp, Rv.Red, RvRadius.shapeXS)
            .padding(horizontal = RvSpace.m, vertical = RvSpace.xs),
    )
    Text(
        "PASS",
        style = StampStyle,
        color = Rv.Text,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(RvSpace.xl)
            .graphicsLayer {
                alpha = (-deck.offsetX.value / threshold).coerceIn(0f, 1f)
                rotationZ = 12f
            }
            .border(3.dp, Rv.Text, RvRadius.shapeXS)
            .padding(horizontal = RvSpace.m, vertical = RvSpace.xs),
    )
}

/** The profile card face, shared by the top card and the one peeking underneath. */
@Composable
private fun DeckCard(raver: RaverProfile, modifier: Modifier, overlay: @Composable BoxScope.() -> Unit = {}) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp)
    Box(
        modifier
            .clip(shape)
            .background(PartnerLook.glass)
            .border(1.dp, PartnerLook.glassStrokeBrush, shape),
    ) {
        // A real photo when there is one; otherwise dark glass with a satin sheen and a red light streak.
        RvImage(
            raver.imageName.takeIf { it.isNotEmpty() },
            Modifier.matchParentSize(),
            contentDescription = "${raver.name}'s profile photo",
            fallback = { m ->
                Box(m) {
                    Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.07f), Color.Transparent), start = androidx.compose.ui.geometry.Offset(400f, 0f), end = androidx.compose.ui.geometry.Offset(1200f, 1100f))))
                    LightStreak(Modifier.matchParentSize(), from = Offset(0.25f, 0.16f), bend = Offset(0.62f, 0.24f), to = Offset(1.02f, 0.58f))
                }
            },
        )
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 0.65f to Color.Black.copy(alpha = 0.55f), 1f to Color.Black.copy(alpha = 0.85f))))
        Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth().padding(RvSpace.l),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (raver.distanceKm > 0) OutlineTag("%.1f km".format(raver.distanceKm), leadingSymbol = "mappin")
            if (raver.isDemo) OutlineTag("Sample")
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = RvSpace.xl, vertical = RvSpace.xl),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Text(
                (raver.name + if (raver.age > 0) ", ${raver.age}" else "").uppercase(),
                style = PartnerLook.name,
                color = Rv.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (raver.genres.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    raver.genres.take(2).forEach { OutlineTag(it) }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                if (raver.anthem.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of("waveform"), null, tint = Rv.Text, modifier = Modifier.size(16.dp))
                        Text(raver.anthem, style = RvType.body.copy(fontSize = 16.sp), color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                raver.city?.takeIf { it.isNotEmpty() && raver.anthem.isEmpty() }?.let { city ->
                    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of("mappin"), null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
                        Text(city, style = RvType.body, color = Rv.TextMuted)
                    }
                }
                if (raver.artists.isNotEmpty()) {
                    Text(raver.artists.joinToString("  ·  "), style = RvType.body, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (raver.bio.isNotEmpty()) {
                Text(raver.bio, style = RvType.body.copy(fontSize = 16.sp, lineHeight = 23.sp), color = Rv.Text.copy(alpha = 0.88f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        overlay()
    }
}

@Composable
private fun DeckButton(symbol: String, label: String, size: Dp, primary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val glow = Rv.Red.copy(alpha = 0.7f)
    Box(
        Modifier
            .size(size)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .then(if (primary) Modifier.shadow(28.dp, CircleShape, ambientColor = glow, spotColor = glow) else Modifier)
            .clip(CircleShape)
            .background(
                if (primary) Brush.radialGradient(listOf(Color(0xFFFF3A4B), Rv.Red, Color(0xFF6E0710)), center = androidx.compose.ui.geometry.Offset(size.value * 0.9f, size.value * 0.7f))
                else PartnerLook.glass,
            )
            .border(1.dp, if (primary) Brush.verticalGradient(listOf(Color(0xFFFF8A94), Rv.Red.copy(alpha = 0.4f))) else PartnerLook.glassStrokeBrush, CircleShape)
            .semantics { contentDescription = label }
            .pressable(enabled = enabled, pressedScale = 0.9f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(RvIcons.of(symbol), null, tint = Color.White, modifier = Modifier.size(size * if (primary) 0.42f else 0.4f))
    }
}

// ───────────────────────── Match moment ─────────────────────────

/** Full-screen celebration when a like becomes a match. Skippable; static under reduced motion. */
@Composable
private fun MatchMoment(store: MatchStore, raver: RaverProfile, onMessage: () -> Unit, onDismiss: () -> Unit) {
    val haptics = rememberHaptics()
    val reduced = LocalReducedMotion.current
    val me = LocalProfile.current.profile
    val unlock = store.chatUnlockDate(raver)
    val open = rememberIsUnlocked(unlock)

    FullScreenCover(isPresented = true, onDismiss = onDismiss) {
        val together = remember(raver.id) { Animatable(if (reduced) 1f else 0f) }
        LaunchedEffect(raver.id) {
            haptics.confirm()
            if (!reduced) together.animateTo(1f, RvMotion.springSpec(false, Spring.DampingRatioLowBouncy, Spring.StiffnessLow))
        }
        SignalBackground(Modifier.fillMaxSize(), intensity = 1.1f) {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .semantics { paneTitle = "It's a match" }
                    .padding(horizontal = RvSpace.gutter, vertical = RvSpace.m),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    CircleIconButton("xmark", contentDescription = "Close", background = Color.Black.copy(alpha = 0.35f), onClick = onDismiss)
                }
                Spacer(Modifier.weight(1f))
                BoxWithConstraints(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                    val tile = minOf(maxWidth * 0.42f, 168.dp)
                    val rest = tile * 0.36f
                    val far = maxWidth
                    MatchTile(
                        Modifier.size(tile).graphicsLayer {
                            val t = together.value
                            translationX = (-rest.toPx()) - (1f - t) * far.toPx()
                            rotationZ = -7f * t
                        },
                        accent = Rv.Text,
                    ) {
                        if (me?.primaryPhoto != null || !me?.avatarName.isNullOrEmpty()) {
                            RvImage(
                                me?.avatarName?.takeIf { it.isNotEmpty() },
                                Modifier.fillMaxSize(),
                                bytes = me?.primaryPhoto,
                                contentDescription = "Your profile photo",
                                fallback = { MonogramPortrait(me?.displayName ?: "You", it) },
                            )
                        } else {
                            MonogramPortrait(me?.displayName?.takeIf { it.isNotEmpty() } ?: "You", Modifier.fillMaxSize())
                        }
                    }
                    MatchTile(
                        Modifier.size(tile).graphicsLayer {
                            val t = together.value
                            translationX = rest.toPx() + (1f - t) * far.toPx()
                            rotationZ = 7f * t
                        },
                        accent = Rv.Red,
                    ) { RaverPortrait(raver, Modifier.fillMaxSize()) }
                }
                Spacer(Modifier.height(RvSpace.xl))
                Column(
                    Modifier.graphicsLayer { alpha = together.value.coerceIn(0f, 1f) }
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(RvSpace.s),
                ) {
                    Eyebrow("Signal locked", color = Rv.RedText)
                    Text("IT'S A MATCH", style = RvType.displayXL, color = Rv.Text, textAlign = TextAlign.Center)
                    Text(
                        "You and ${raver.name} both swiped right.",
                        style = RvType.body, color = Rv.TextMuted, textAlign = TextAlign.Center,
                    )
                    if (unlock != null) ChatUnlockLabel(unlock, color = if (open) Rv.Success else Rv.Text)
                }
                Spacer(Modifier.weight(1f))
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    RvButton(
                        if (open) "SEND A MESSAGE" else "VIEW MATCH",
                        onMessage,
                        leadingSymbol = if (open) "paperplane.fill" else "lock.fill",
                    )
                    if (!open) {
                        Text(
                            "Chat opens 3 hours after matching. We'll keep the countdown in your matches.",
                            style = RvType.bodyS, color = Rv.TextMuted, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    RvButton("KEEP SWIPING", onDismiss, variant = RvButtonVariant.Ghost)
                }
            }
        }
    }
}

@Composable
private fun MatchTile(modifier: Modifier, accent: Color, content: @Composable () -> Unit) {
    Box(
        modifier
            .clip(RvRadius.shapeL)
            .background(Rv.Surface)
            .border(2.dp, accent, RvRadius.shapeL),
    ) { content() }
}

// ───────────────────────── Locked ─────────────────────────

@Composable
fun PartnerLockedView(goToStore: () -> Unit = {}, goToParties: () -> Unit = {}) {
    SignalBackground(Modifier.fillMaxSize(), intensity = 0.8f) {
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 480.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = RvSpace.gutter)
                .padding(top = RvSpace.xl, bottom = RvSpace.xxl),
            verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m), verticalAlignment = Alignment.CenterVertically) {
                RvImage("subscription-logo", Modifier.size(56.dp), contentScale = ContentScale.Fit)
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                    Eyebrow("Rave sync", color = Rv.RedText)
                    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.xs + RvSpace.xxs), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of("lock.fill"), null, tint = Rv.TextMuted, modifier = Modifier.size(12.dp))
                        Text("MEMBERS ONLY", style = RvType.monoS, color = Rv.TextMuted)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                Text("FIND YOUR\nTECHNO PARTNERS", style = RvType.displayL, color = Rv.Text, modifier = Modifier.semantics { heading() })
                Text(
                    "Rave Sync pairs you with people on your frequency: the same genres, the same venues, the same nights out. " +
                        "It isn't sold on its own. You get in by being part of the scene.",
                    style = RvType.body, color = Rv.TextMuted,
                )
            }

            SectionHeader("How to unlock")
            UnlockOption(
                number = "01",
                title = "Order from the drop",
                body = "Any RAVERS.IN order unlocks Rave Sync as soon as it's placed. Partner Key pieces carry the tag below.",
                tag = { PartnerKeyTag() },
            ) { RvButton("SHOP THE DROP", goToStore, leadingSymbol = "bag") }
            UnlockOption(
                number = "02",
                title = "Book a party pass",
                body = "A paid, confirmed pass unlocks Rave Sync while it's active, and puts you in that night's group chat.",
            ) { RvButton("BOOK A PASS", goToParties, variant = RvButtonVariant.Secondary, leadingSymbol = "ticket") }

            SectionHeader("What's inside")
            RvCard(color = Rv.Glass) {
                PerkRow("waveform", "Taste-matched crew", "Paired on the music you live in, never on a photo grid.")
                PerkDivider()
                PerkRow("antenna", "See who's on the same floor", "Spot ravers heading to the parties you hold passes for.")
                PerkDivider()
                PerkRow("bubble.left.and.bubble.right.fill", "Chats that open slowly", "Messages unlock 3 hours after you both match, so it's about the music first.")
                PerkDivider()
                PerkRow("checkmark.seal.fill", "Members only", "Everyone here bought a drop or booked a pass. Ghost mode keeps you hidden whenever you want.")
            }
            Text(
                "NO SUBSCRIPTION · MEMBERSHIP IS EARNED",
                style = RvType.monoS, color = Rv.TextDim, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun UnlockOption(
    number: String,
    title: String,
    body: String,
    tag: (@Composable () -> Unit)? = null,
    action: @Composable () -> Unit,
) {
    RvCard(color = Rv.Glass) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Text(number, style = RvType.price, color = Rv.RedText)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Text(title, style = RvType.titleM, color = Rv.Text)
                Text(body, style = RvType.bodyS, color = Rv.TextMuted)
                tag?.invoke()
            }
        }
        Spacer(Modifier.height(RvSpace.l))
        action()
    }
}

@Composable
private fun PerkDivider() = RvDivider(Modifier.padding(vertical = RvSpace.m))

@Composable
private fun PerkRow(icon: String, title: String, subtitle: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Box(Modifier.size(width = 28.dp, height = 22.dp), contentAlignment = Alignment.Center) {
            Icon(
                if (icon == "antenna") Icons.Filled.SettingsInputAntenna else RvIcons.of(icon), null,
                tint = Rv.Red, modifier = Modifier.size(18.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(title, style = RvType.titleS, color = Rv.Text)
            Text(subtitle, style = RvType.bodyS, color = Rv.TextMuted)
        }
    }
}
