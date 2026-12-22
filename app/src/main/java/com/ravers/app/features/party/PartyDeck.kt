package com.ravers.app.features.party

import android.view.accessibility.AccessibilityManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.R
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.delay
import java.time.LocalDate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** How long a card stays before the deck moves on. */
internal const val DECK_HOLD_MS = 3_500L
private const val DECK_SLIDE_MS = 550

/** Times the cards repeat, so the deck can be swiped either way without reaching an end. */
private const val DECK_LAPS = 2_000

/** One card in the deck that opens the Party tab. */
internal sealed interface DeckCard {
    val key: String

    /** Your pass for an upcoming party. [admits] adds up every pass you hold for it. */
    data class Pass(val event: Event, val admits: Int, val isNext: Boolean) : DeckCard {
        override val key get() = "pass-${event.id}"
    }

    /** Something the app does. */
    data class Feature(val feature: DeckFeature, val line: String) : DeckCard {
        override val key get() = feature.name
    }
}

internal enum class DeckFeature(val eyebrow: String, val headline: String, val line: String, @DrawableRes val photo: Int, val action: String) {
    GroupPass("Group pass", "Book once. Walk in together.", "One QR for your crew · 3D Venue · Community", R.drawable.img_party_2, "See parties"),
    Planner("Party planner", "Plan your night", "Ask for a party, an outfit or a crew", R.drawable.img_night_booth, "Open the planner"),
    Rides("Carpools", "Share a ride", "Find or offer a seat", R.drawable.img_night_coast, "See rides"),
    Partner("Partner", "Meet people on your frequency", "Opens with a pass or a Shop order", R.drawable.img_night_rooftop, "Open Partner"),
}

/**
 * The deck's cards: your passes for today or later, soonest first, then the app's features. Without a pass the
 * group pass promise leads. Rides need a party to go to ([rideTo]).
 */
internal fun partyDeck(tickets: List<Ticket>, today: LocalDate, rideTo: Event?): List<DeckCard> {
    val passes = tickets
        .filter { it.isActive && it.event.doorsDay >= today }
        .groupBy { it.event.id }
        .values
        .sortedBy { it.first().event.scheduledDate }
        .mapIndexed { i, held -> DeckCard.Pass(heldPassEvent(held.first(), PartyRepository.allEvents.value), held.sumOf { it.quantity }, isNext = i == 0) }
    val features = buildList {
        if (passes.isEmpty()) add(DeckFeature.GroupPass)
        add(DeckFeature.Planner)
        if (rideTo != null) add(DeckFeature.Rides)
        add(DeckFeature.Partner)
        if (passes.isNotEmpty()) add(DeckFeature.GroupPass)
    }.map { f ->
        DeckCard.Feature(f, if (f == DeckFeature.Rides && rideTo != null) "Find or offer a seat to ${Fmt.displayName(rideTo.name)}" else f.line)
    }
    return passes + features
}

/**
 * The cards side by side. Every [DECK_HOLD_MS] the next one slides in from the right, round and round, and a swipe
 * goes either way. It waits while a finger holds it, while [paused], and while the app is in the background, and it
 * moves only by hand with TalkBack on or animations off. All cards share the tallest one's height.
 */
@Composable
internal fun PartyDeck(
    cards: List<DeckCard>,
    paused: Boolean,
    modifier: Modifier = Modifier,
    card: @Composable (card: DeckCard, modifier: Modifier) -> Unit,
) {
    if (cards.isEmpty()) return
    // A pass that loads or is bought later starts the deck again at its first card.
    key(cards.map { it.key }) {
        val pager = rememberPagerState(initialPage = cards.size * (DECK_LAPS / 2)) { cards.size * DECK_LAPS }
        val reduced = LocalReducedMotion.current
        val context = LocalContext.current
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val haptics = rememberHaptics()
        // A light tick as a card passes, only when a finger moved it. The deck's own slides stay silent.
        var byHand by remember { mutableStateOf(false) }
        LaunchedEffect(pager) {
            launch { pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) byHand = true } }
            snapshotFlow { pager.currentPage }.drop(1).collect { if (byHand) haptics.tick() }
        }
        val dragged by pager.interactionSource.collectIsDraggedAsState()
        // Kept above the effect and never reset by a touch: losing it made every card shrink mid-swipe.
        val density = LocalDensity.current
        var tallest by remember(density.fontScale) { mutableIntStateOf(0) }
        val moving = !paused && !dragged && !reduced && cards.size > 1
        LaunchedEffect(pager.settledPage, moving) {
            if (moving) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    delay(DECK_HOLD_MS)
                    val a11y = context.getSystemService(AccessibilityManager::class.java)
                    if (a11y?.isTouchExplorationEnabled != true) {
                        byHand = false
                        pager.animateScrollToPage(pager.settledPage + 1, animationSpec = RvMotion.tweenSpec(false, DECK_SLIDE_MS))
                    }
                }
            }
        }

        Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            HorizontalPager(
                pager,
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = RvSpace.gutter),
                pageSpacing = RvSpace.s,
                beyondViewportPageCount = 1,
            ) { page ->
                card(
                    cards[page % cards.size],
                    Modifier
                        .onSizeChanged { if (it.height > tallest) tallest = it.height }
                        .heightIn(min = with(density) { tallest.toDp() }),
                )
            }
            if (cards.size > 1) DeckDots(pager.currentPage % cards.size, cards.size)
        }
    }
}

/** Where you are in the deck: the current card is a wider bone pill. Silent, since TalkBack reads the card itself. */
@Composable
private fun DeckDots(current: Int, count: Int) {
    Row(Modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
        repeat(count) { i ->
            Box(
                Modifier
                    .width(if (i == current) 16.dp else 6.dp)
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(if (i == current) Rv.Bone else Rv.TextDim),
            )
        }
    }
}
