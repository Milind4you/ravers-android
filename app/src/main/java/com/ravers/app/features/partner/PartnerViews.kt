package com.ravers.app.features.partner

import com.ravers.app.features.party.heldPassEvent
import com.ravers.app.features.party.PartyRepository
import androidx.compose.runtime.collectAsState
import com.ravers.app.core.components.LocalTabBarInset
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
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
import com.ravers.app.app.LocalMatches
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvHeaderIconButton
import com.ravers.app.core.components.RvRootTopBar
import com.ravers.app.core.components.RvSegmented
import com.ravers.app.core.components.SkeletonLine
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvTag
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.community.CommunityView
import com.ravers.app.features.community.partyEnd
import com.ravers.app.features.match.ChatUnlockLabel
import com.ravers.app.features.match.MatchStore
import com.ravers.app.features.match.MonogramPortrait
import com.ravers.app.features.match.RaverPortrait
import com.ravers.app.features.match.rememberIsUnlocked
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.math.abs
import kotlin.math.max

// ───────────────────────── Discovery ─────────────────────────

/**
 * Nearby: ravers around you at the party, even with no signal. Stage 3 fills it in. Until then it is
 * one quiet line under the swipe deck with a Soon tag (no tap, no chevron), not a segment of its own.
 */
@Composable
internal fun NearbySoonRow(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RvIcons.Offline, null, tint = Rv.TextDim, modifier = Modifier.size(16.dp))
        Text(
            "Nearby: see ravers around you at the party, even with no signal.",
            style = RvType.caption,
            color = Rv.TextMuted,
            modifier = Modifier.weight(1f, fill = false),
        )
        RvTag("Soon")
    }
}

/**
 * The Partner switch, in order: the swipe deck, then Community. Indexes are what [RvSegmented] and the
 * saved state use. Nearby is not a segment; it is a Soon line under the deck ([NearbySoonRow]).
 */
internal object PartnerSection {
    const val Swipe = 0
    const val Community = 1
    val labels = listOf("Swipe", "Community")

    /** Community when you hold a pass for a party that has not ended yet, otherwise Swipe. */
    fun default(hasUpcomingPass: Boolean): Int = if (hasUpcomingPass) Community else Swipe
}

/** True when an active pass is for a party that has not ended yet (same "upcoming" rule as Community's picker). */
internal fun hasUpcomingPass(tickets: List<Ticket>, now: Instant): Boolean =
    tickets.any { it.isActive && now <= partyEnd(it.event) }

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

    // Swipe or Community. Until you pick one it follows your passes (Community when you hold one for an
    // upcoming party), so passes that load a moment later still move it. Your pick is saved, so coming
    // back from a pushed screen lands on the same one.
    val partyFeed by PartyRepository.allEvents.collectAsState()
    val booked = LocalVault.current.tickets
    // Judged on the party as it is now: it may have moved since the pass was booked.
    val tickets = remember(booked, partyFeed) { booked.map { it.copy(event = heldPassEvent(it, partyFeed)) } }
    val passDefault = remember(tickets) { PartnerSection.default(hasUpcomingPass(tickets, Clock.System.now())) }
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    val section = picked ?: passDefault

    Box(Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
        // The deck is sized to what is left of the screen under the header, so the card and its
        // pass / like buttons sit fully above the tab bar without scrolling.
        val density = LocalDensity.current
        // Top bar and the switch stay pinned; the notes above the deck (Swipe only) scroll with it.
        var headerPx by remember { mutableStateOf(0) }
        var notesPx by remember { mutableStateOf(0) }
        BoxWithConstraints(Modifier.widthIn(max = 480.dp).fillMaxSize()) {
        val barInset = LocalTabBarInset.current
        val viewport = maxHeight - barInset
        val deckHeight = (viewport - with(density) { (headerPx + notesPx).toDp() } - RvSpace.s).coerceIn(440.dp, 620.dp)
        Column(Modifier.fillMaxSize()) {
          Column(Modifier.fillMaxWidth().onSizeChanged { headerPx = it.height }) {
            RvRootTopBar("Partner", logo = true) {
                CrewPill(store.crewCount) { nav.push(Route.MatchesInbox) }
                RvHeaderIconButton(RvIcons.Profile, "Your profile", onClick = goToProfile)
            }
            RvSegmented(
                PartnerSection.labels,
                selectedIndex = section,
                onSelect = { picked = it },
                modifier = Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s),
            )
          }
          when (section) {
            PartnerSection.Swipe -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = barInset)) {
            Column(
                Modifier.fillMaxWidth().onSizeChanged { notesPx = it.height }.padding(horizontal = RvSpace.gutter),
                verticalArrangement = Arrangement.spacedBy(RvSpace.s),
            ) {
                if (!profile.isLoading && (profile.ghostMode || profile.profile?.displayName.isNullOrEmpty())) {
                    GlassNudge(
                        if (profile.ghostMode) "Ghost mode is on, so other ravers can't find you. Turn it off in your profile."
                        else "Complete your profile so other members can swipe on you.",
                        symbol = if (profile.ghostMode) "eye.slash" else "person",
                        actionTitle = "Open profile",
                        onAction = goToProfile,
                    )
                }
                store.errorMessage?.let { error ->
                    RvBanner(error, actionTitle = "Retry", onAction = { scope.launch { store.refresh() } })
                }
                store.notice?.let { Text(it, style = RvType.labelRegular, color = Rv.TextMuted) }
                if (store.showingSamples) {
                    Row(
                        Modifier.semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(RvIcons.Info, null, tint = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.xxs).size(16.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                            Text("Sample profiles", style = RvType.labelStrong, color = Rv.Text)
                            Text(
                                "Try swiping with sample ravers. Real profiles appear here when other members are discoverable.",
                                style = RvType.labelRegular, color = Rv.TextMuted,
                            )
                        }
                    }
                }
            }
            SwipeDeck(
                store,
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.m),
                height = deckHeight,
                onViewMatches = { nav.push(Route.MatchesInbox) },
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(top = RvSpace.s, bottom = RvSpace.l),
                horizontalArrangement = Arrangement.spacedBy(RvSpace.s, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(RvIcons.of("lock"), null, tint = Rv.TextDim, modifier = Modifier.size(16.dp))
                Text(
                    "Chat opens only when you both swipe right.",
                    style = RvType.caption,
                    color = Rv.TextMuted,
                )
            }
            NearbySoonRow(Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.xl))
            }
            else -> CommunityView(Modifier.weight(1f).fillMaxWidth())
          }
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

private val StampStyle = RvType.displayM

/** No one left to swipe: centred title, line and the two ways on. */
@Composable
private fun AllCaughtUp(scanning: Boolean, onScan: () -> Unit, onViewMatches: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .border(1.dp, Rv.Hairline12, RvRadius.shapeCard)
            .padding(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.xxl, bottom = RvSpace.l),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "You're All Caught Up",
            style = RvType.displayM, color = Rv.Text, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            "Scan again for ravers who just joined, or explore your matches.",
            style = RvType.labelRegular, color = Rv.TextMuted, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = RvSpace.m, bottom = RvSpace.xl).widthIn(max = 300.dp),
        )
        RvButton("Scan for nearby ravers", { if (!scanning) onScan() }, loading = scanning, loadingTitle = "Scanning…")
        RvButton("View matches", onViewMatches, Modifier.padding(top = RvSpace.s), variant = RvButtonVariant.Ghost)
    }
}

@Composable
private fun SwipeDeck(store: MatchStore, modifier: Modifier, height: Dp, onViewMatches: () -> Unit) {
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
            scope.launch { deck.offsetX.animateTo(0f, RvMotion.springSpec(reduced, Spring.DampingRatioNoBouncy)) }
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

    // Nobody left: a card only as tall as what it says, so there is no empty box.
    if (store.candidates.isEmpty() && store.hasCompletedFirstLoad) {
        AllCaughtUp(store.isLoading, onScan = { scope.launch { store.refresh() } }, onViewMatches, modifier)
        return
    }

    Column(Modifier.height(height).then(modifier), verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
        Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { widthPx = it.width.toFloat() }) {
            val visible = store.candidates.take(2)
            if (visible.isNotEmpty()) {
                // Card edges peeking under the deck, like a stack of cards.
                DeckEdge(Modifier.matchParentSize().padding(horizontal = RvSpace.xl).offset(y = RvSpace.l))
                DeckEdge(Modifier.matchParentSize().padding(horizontal = RvSpace.m).offset(y = RvSpace.s))
            }
            when {
                visible.isEmpty() -> DeckCardSkeleton(Modifier.fillMaxSize())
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
        // With no card left the pass / like buttons fade out (space kept, so nothing jumps);
        // the empty state's "Scan for nearby ravers" is the next step.
        val shown by animateFloatAsState(if (raver != null) 1f else 0f, tween(if (reduced) 0 else RvMotion.STATE), label = "deckButtons")
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = RvSpace.m)
                .graphicsLayer { alpha = shown }
                .then(if (raver == null) Modifier.clearAndSetSemantics {} else Modifier),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.xxl, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeckButton(
                symbol = "xmark", label = raver?.let { "Pass on ${it.name}" } ?: "Pass",
                size = 64.dp, primary = false, enabled = raver != null && !deck.flinging,
            ) { raver?.let { commit(it, liked = false, velocity = 0f) } }
            DeckButton(
                symbol = "heart.fill", label = raver?.let { "Like ${it.name}" } ?: "Like",
                size = 72.dp, primary = true, enabled = raver != null && !deck.flinging,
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
                        deck.offsetX.animateTo(0f, RvMotion.springSpec(reduced, Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), initialVelocity = velocity)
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
        color = Rv.Text,
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(RvSpace.xl)
            .graphicsLayer {
                alpha = (deck.offsetX.value / threshold).coerceIn(0f, 1f)
                rotationZ = -12f
            }
            .clip(RvRadius.shapeThumb)
            .background(Rv.Background.copy(alpha = 0.6f))
            .border(2.dp, Rv.Text, RvRadius.shapeThumb)
            .padding(horizontal = RvSpace.m, vertical = RvSpace.xs),
    )
    Text(
        "PASS",
        style = StampStyle,
        color = Rv.TextMuted,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(RvSpace.xl)
            .graphicsLayer {
                alpha = (-deck.offsetX.value / threshold).coerceIn(0f, 1f)
                rotationZ = 12f
            }
            .clip(RvRadius.shapeThumb)
            .background(Rv.Background.copy(alpha = 0.6f))
            .border(2.dp, Rv.TextMuted, RvRadius.shapeThumb)
            .padding(horizontal = RvSpace.m, vertical = RvSpace.xs),
    )
}

/** Loading state for the deck: a card-shaped skeleton with name and chip lines. */
@Composable
private fun DeckCardSkeleton(modifier: Modifier) {
    Box(modifier.semantics { contentDescription = "Loading profiles" }) {
        Skeleton(Modifier.matchParentSize(), RvRadius.shapeCard)
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(RvSpace.l),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            SkeletonLine(Modifier.fillMaxWidth(0.6f), height = 30.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                SkeletonLine(Modifier.width(72.dp), height = 28.dp)
                SkeletonLine(Modifier.width(88.dp), height = 28.dp)
            }
            SkeletonLine(Modifier.fillMaxWidth(0.8f))
        }
    }
}

/** The profile card face, shared by the top card and the one peeking underneath. */
@Composable
private fun DeckCard(raver: RaverProfile, modifier: Modifier, overlay: @Composable BoxScope.() -> Unit = {}) {
    val shape = RvRadius.shapeCard
    Box(
        modifier
            .clip(shape)
            .background(Rv.Surface)
            .border(1.dp, Rv.Hairline12, shape),
    ) {
        // A real photo when there is one; otherwise the Surface 2 matte with the raver's initials.
        RvImage(
            raver.imageName.takeIf { it.isNotEmpty() },
            Modifier.matchParentSize(),
            contentDescription = "${raver.name}'s profile photo",
            fallback = { m -> MonogramPortrait(raver.name, m) },
        )
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 0.65f to Rv.Background.copy(alpha = 0.55f), 1f to Rv.Background.copy(alpha = 0.85f))))
        Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth().padding(RvSpace.l),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (raver.distanceKm > 0) OutlineTag("%.1f km away".format(raver.distanceKm), leadingSymbol = "mappin")
            if (raver.isDemo) OutlineTag("Sample")
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(RvSpace.l),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Text(
                raver.name + if (raver.age > 0) ", ${raver.age}" else "",
                style = PartnerLook.name,
                color = Rv.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (raver.genres.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap)) {
                    raver.genres.take(2).forEach { Chip(it) }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                if (raver.anthem.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of("waveform"), null, tint = Rv.Text, modifier = Modifier.size(16.dp))
                        Text(raver.anthem, style = RvType.body, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                raver.city?.takeIf { it.isNotEmpty() && raver.anthem.isEmpty() }?.let { city ->
                    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.Venue, null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
                        Text(city, style = RvType.label, color = Rv.TextMuted)
                    }
                }
                if (raver.artists.isNotEmpty()) {
                    Text(raver.artists.joinToString("  ·  "), style = RvType.label, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (raver.bio.isNotEmpty()) {
                Text(raver.bio, style = RvType.body, color = Rv.Text, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        overlay()
    }
}

@Composable
private fun DeckButton(symbol: String, label: String, size: Dp, primary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    // Primary (like) is the screen's one red element with an ink glyph; pass is Surface 3 with a bone glyph.
    Box(
        Modifier
            .size(size)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .clip(CircleShape)
            .background(if (primary) Rv.ButtonRed else Rv.Surface2)
            .border(1.dp, if (primary) Color.Transparent else Rv.Hairline12, CircleShape)
            .semantics { contentDescription = label }
            .pressable(enabled = enabled, pressedScale = 0.94f, focusShape = CircleShape, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(RvIcons.of(symbol), null, tint = if (primary) Rv.OnRed else Rv.Text, modifier = Modifier.size(28.dp))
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
            if (!reduced) together.animateTo(1f, RvMotion.springSpec(false, Spring.DampingRatioNoBouncy, Spring.StiffnessLow))
        }
        Box(Modifier.fillMaxSize().background(Rv.Background)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .semantics { paneTitle = "It's a match" }
                    .padding(horizontal = RvSpace.gutter, vertical = RvSpace.m),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    CircleIconButton("xmark", contentDescription = "Close", onClick = onDismiss)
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
                        accent = Rv.Hairline12,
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
                        accent = Rv.Hairline12,
                    ) { RaverPortrait(raver, Modifier.fillMaxSize()) }
                }
                Spacer(Modifier.height(RvSpace.xl))
                Column(
                    Modifier.graphicsLayer { alpha = together.value.coerceIn(0f, 1f) }
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(RvSpace.s),
                ) {
                    Text("It's a Match", style = RvType.displayL, color = Rv.Text, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
                    Text(
                        "You and ${raver.name} both swiped right.",
                        style = RvType.body, color = Rv.TextMuted, textAlign = TextAlign.Center,
                    )
                    if (unlock != null) ChatUnlockLabel(unlock, color = if (open) Rv.Success else Rv.TextMuted)
                }
                Spacer(Modifier.weight(1f))
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    RvButton(
                        if (open) "Send a message" else "View match",
                        onMessage,
                        leadingSymbol = if (open) "paperplane.fill" else "lock.fill",
                    )
                    if (!open) {
                        Text(
                            "Chat opens soon. We'll keep the countdown in your matches.",
                            style = RvType.caption, color = Rv.TextMuted, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    RvButton("Keep swiping", onDismiss, variant = RvButtonVariant.Ghost)
                }
            }
        }
    }
}

@Composable
private fun MatchTile(modifier: Modifier, accent: Color, content: @Composable () -> Unit) {
    Box(
        modifier
            .clip(RvRadius.shapeCard)
            .background(Rv.Surface)
            .border(1.dp, accent, RvRadius.shapeCard),
    ) { content() }
}

// ───────────────────────── Locked ─────────────────────────

@Composable
fun PartnerLockedView(goToStore: () -> Unit = {}, goToParties: () -> Unit = {}, goToProfile: () -> Unit = {}) {
    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
      Column(Modifier.widthIn(max = 480.dp).fillMaxSize()) {
        RvRootTopBar("Partner", logo = true) {
            RvHeaderIconButton(RvIcons.Profile, "Your profile", onClick = goToProfile)
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = RvSpace.gutter)
                .padding(top = RvSpace.s, bottom = RvSpace.xxl + LocalTabBarInset.current),
        ) {
            // No column spacing: the section heads bring their own (about 32 above, 16 below).
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                Row(
                    Modifier.semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(RvIcons.of("lock.fill"), null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
                    Text("Members only", style = RvType.label, color = Rv.TextMuted)
                }
                Text("Find Your Techno Partners", style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
                Text(
                    "Partner pairs you with people on your frequency: the same genres, the same venues, the same nights out. " +
                        "It isn't sold on its own. You get in by being part of the scene.",
                    style = RvType.body, color = Rv.TextMuted,
                )
            }

            RvSectionHeader("How to get in")
            UnlockOption(
                number = "01",
                title = "Order from the drop",
                body = "Any RAVERS.IN order opens Partner as soon as it's placed.",
            ) { RvButton("Shop the drop", goToStore, leadingSymbol = "bag") }
            Spacer(Modifier.height(RvSpace.l))
            UnlockOption(
                number = "02",
                title = "Book a party pass",
                body = "A paid, confirmed pass opens Partner while it's active, and puts you in that night's group chat.",
            ) { RvButton("Book a pass", goToParties, variant = RvButtonVariant.Secondary, leadingSymbol = "ticket") }

            RvSectionHeader("What's inside")
            RvCard(Modifier.fillMaxWidth()) {
                PerkRow("waveform", "Taste-matched crew", "Paired on the music you live in, never on a photo grid.")
                PerkDivider()
                PerkRow("antenna", "See who's on the same floor", "Spot ravers heading to the parties you hold passes for.")
                PerkDivider()
                PerkRow("bubble.left.and.bubble.right.fill", "Chats that open on a match", "Chat opens only when you both swipe right, so it's about the music first.")
                PerkDivider()
                PerkRow("checkmark.seal.fill", "Members only", "Everyone here bought a drop or booked a pass. Ghost mode keeps you hidden whenever you want.")
            }
            Spacer(Modifier.height(RvSpace.xl))
            Text(
                "No subscription · membership is earned",
                style = RvType.caption, color = Rv.TextDim, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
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
    RvCard(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Text(number, style = RvType.mono, color = Rv.TextMuted)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Text(title, style = RvType.title, color = Rv.Text)
                Text(body, style = RvType.labelRegular, color = Rv.TextMuted)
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
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Icon(
                if (icon == "antenna") Icons.Filled.SettingsInputAntenna else RvIcons.of(icon), null,
                tint = Rv.Text, modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(title, style = RvType.bodyStrong, color = Rv.Text)
            Text(subtitle, style = RvType.labelRegular, color = Rv.TextMuted)
        }
    }
}
