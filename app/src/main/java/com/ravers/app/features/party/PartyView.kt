package com.ravers.app.features.party

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ravers.app.core.components.FullScreenCover
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalBookmarks
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.Route
import com.ravers.app.core.components.EventCard
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.TabHeader
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.delay

private val FeaturedHeight = 440.dp
private val CardHeight = 300.dp
private val HostedHeight = 240.dp

/** The stagger delay stops growing at this index, so it only dresses the first screenful. */
private const val STAGGER_LIMIT = 4
private const val STAGGER_STEP_MS = 70L

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PartyView() {
    val nav = LocalNavigator.current
    val bookmarks = LocalBookmarks.current
    val profile = LocalProfile.current.profile
    val haptics = rememberHaptics()
    val reduced = LocalReducedMotion.current
    val model = remember { PartyViewModel() }
    var genre by rememberSaveable { mutableStateOf(PartyViewModel.ALL) }
    val listState = rememberLazyListState()

    // The entrance plays on the first load only, not when coming back from a detail page.
    // Rows capture the flag when they first compose, so flipping it never cuts a running entrance short.
    var hasEntered by rememberSaveable { mutableStateOf(reduced) }
    LaunchedEffect(Unit) {
        if (!hasEntered) {
            delay(STAGGER_LIMIT * STAGGER_STEP_MS + RvMotion.SLOW)
            hasEntered = true
        }
    }

    val hosted = PartyViewModel.hostedRave(profile)?.takeIf { genre == PartyViewModel.ALL || genre in it.genres }
    val events = model.eventsFor(genre)

    fun open(event: Event) = nav.push(Route.EventDetail(event))
    // DJs on the lineups of what's shown (follows the genre filter); tap opens their profile.
    val djs = remember(events) { djsFrom(events) }
    var openDjId by rememberSaveable { mutableStateOf<String?>(null) }
    val openDj = djs.firstOrNull { it.id == openDjId }
    fun toggleSaved(event: Event) {
        haptics.tick()
        bookmarks.toggle(event.id)
    }

    // statusBarsPadding here consumes the inset, so the sticky genre row never slides under the status bar
    // and TabHeader's own status bar padding resolves to zero.
    Box(Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 560.dp).fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(bottom = RvSpace.xxl),
        ) {
            item(key = "header", contentType = "header") {
                TabHeader("Parties")
            }

            stickyHeader(key = "genres", contentType = "genres") {
                LazyRow(
                    Modifier.fillMaxWidth().background(Rv.Background),
                    contentPadding = PaddingValues(horizontal = RvSpace.gutter, vertical = RvSpace.m),
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                ) {
                    items(model.genres, key = { it }) { g ->
                        SelectChip(g, selected = g == genre) { genre = g }
                    }
                }
            }

            if (djs.isNotEmpty()) {
                item(key = "djs", contentType = "djs") {
                    DjRow(djs, onOpen = { openDjId = it.id }, modifier = Modifier.padding(bottom = RvSpace.s))
                }
            }

            if (hosted != null) {
                item(key = hosted.id, contentType = "event") {
                    FeedEntry(
                        caption = "Hosted by you",
                        captionRed = true,
                        city = hosted.city,
                        index = 0,
                        playEntrance = !hasEntered,
                    ) {
                        EventCard(
                            hosted,
                            Modifier.pressable(onClickLabel = "Open ${hosted.name}", pressedScale = 0.985f) { open(hosted) },
                            isSaved = bookmarks.isSaved(hosted.id),
                            onSave = { toggleSaved(hosted) },
                            height = HostedHeight,
                        )
                    }
                }
            }

            if (events.isEmpty() && hosted == null) {
                item(key = "empty-$genre", contentType = "empty") {
                    RvEmptyState(
                        symbol = "waveform",
                        title = "No $genre nights yet",
                        message = "Nothing on the calendar for this sound right now. Check back soon or browse every party.",
                        actionTitle = "Show all",
                        onAction = { genre = PartyViewModel.ALL },
                        modifier = Modifier.animateItem(
                            fadeInSpec = RvMotion.tween(),
                            placementSpec = null,
                            fadeOutSpec = RvMotion.tween(RvMotion.FAST),
                        ),
                    )
                }
            }

            itemsIndexed(events, key = { _, e -> e.id }, contentType = { _, _ -> "event" }) { i, event ->
                val featured = i == 0
                FeedEntry(
                    caption = "№ ${(i + 1).toString().padStart(2, '0')}" + if (featured) " · Featured" else "",
                    captionRed = false,
                    city = event.city,
                    index = i + if (hosted != null) 1 else 0,
                    playEntrance = !hasEntered,
                ) {
                    EventCard(
                        event,
                        Modifier.pressable(onClickLabel = "Open ${event.name}", pressedScale = 0.985f) { open(event) },
                        isSaved = bookmarks.isSaved(event.id),
                        onSave = { toggleSaved(event) },
                        height = if (featured) FeaturedHeight else CardHeight,
                    )
                }
            }
        }
    }

    FullScreenCover(openDj != null, onDismiss = { openDjId = null }) {
        openDj?.let { dj ->
            DjProfile(dj, onClose = { openDjId = null }, onOpenEvent = { event ->
                openDjId = null
                open(event)
            })
        }
    }
}

/** One feed row: a mono caption ("№ 01 · FEATURED ——— BENGALURU") over the poster. */
@Composable
private fun LazyItemScope.FeedEntry(
    caption: String,
    captionRed: Boolean,
    city: String,
    index: Int,
    playEntrance: Boolean,
    card: @Composable () -> Unit,
) {
    Column(
        Modifier
            .animateItem(
                fadeInSpec = RvMotion.tween(),
                placementSpec = RvMotion.spring(),
                fadeOutSpec = RvMotion.tween(RvMotion.FAST),
            )
            .staggeredEntrance(index, playEntrance)
            .padding(horizontal = RvSpace.gutter)
            .padding(top = RvSpace.s, bottom = RvSpace.l),
        verticalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (captionRed) Box(Modifier.size(width = 3.dp, height = 12.dp).background(Rv.Red))
            if (captionRed) Spacer(Modifier.size(RvSpace.s))
            Text(caption.uppercase(), style = RvType.eyebrow, color = if (captionRed) Rv.RedText else Rv.TextMuted)
            Box(
                Modifier
                    .weight(1f)
                    .padding(horizontal = RvSpace.m)
                    .height(1.dp)
                    .background(Rv.Hairline),
            )
            if (city.isNotBlank()) {
                Text(city.uppercase(), style = RvType.monoS, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        card()
    }
}

/**
 * Rise-and-fade on first composition, staggered by [index]. Graphics layer only, so it never
 * relayouts the list. Rows composed later (scrolling, returning to the tab) skip it, and so
 * does reduced motion, because [play] is captured once when the row first appears.
 */
private fun Modifier.staggeredEntrance(index: Int, play: Boolean): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val animate = remember { play && !reduced }
    if (!animate) return@composed Modifier
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(index.coerceAtMost(STAGGER_LIMIT) * STAGGER_STEP_MS)
        progress.animateTo(1f, RvMotion.tweenSpec(reduced, RvMotion.SLOW, RvMotion.EmphasizedDecelerate))
    }
    Modifier.graphicsLayer {
        val p = progress.value
        alpha = p
        translationY = (1f - p) * 28.dp.toPx()
    }
}
