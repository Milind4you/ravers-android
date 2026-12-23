package com.ravers.app.features.party

import kotlinx.datetime.Clock
import com.ravers.app.features.onboarding.tourSpot
import com.ravers.app.features.onboarding.TourSpot
import com.ravers.app.features.onboarding.TourPage
import com.ravers.app.features.onboarding.LocalTour
import androidx.compose.animation.core.animateDpAsState
import com.ravers.app.core.components.RvHeaderIconButton
import com.ravers.app.core.components.LocalTabBarInset
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.border
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.ravers.app.app.AppTab
import com.ravers.app.app.LocalBookmarks
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalShowVaultPasses
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.ENTRANCE_LIMIT
import com.ravers.app.core.components.ENTRANCE_STEP_MS
import com.ravers.app.core.components.RaveTokenSymbol
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvLiveDot
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvFeatureTag
import com.ravers.app.core.components.RvEyebrow
import com.ravers.app.core.components.featureTagsSemantics
import com.ravers.app.core.components.RvPromiseCard
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberCountUp
import com.ravers.app.core.components.rvEntrance
import com.ravers.app.core.components.ContextLine
import com.ravers.app.core.components.RvRootTopBar
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvSignOff
import com.ravers.app.core.components.SignOffCopy
import com.ravers.app.core.components.RvTokenPill
import com.ravers.app.core.components.RvSkeletonPartyCard
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.components.redBloom
import com.ravers.app.core.components.trailingFade
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.model.RideKind
import com.ravers.app.features.planner.PlannerButtonScroll
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.wallet.pillTokens
import com.ravers.app.features.wallet.walletVisible
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate


/** Skeleton cards shown while the first feed is still loading. */
private const val SKELETON_CARDS = 3

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PartyView() {
    val nav = LocalNavigator.current
    val bookmarks = LocalBookmarks.current
    val profile = LocalProfile.current.profile
    val vault = LocalVault.current
    val showVaultPasses = LocalShowVaultPasses.current
    val session = LocalSession.current
    val haptics = rememberHaptics()
    val reduced = LocalReducedMotion.current
    val model = remember { PartyViewModel() }
    // Reading the flow recomposes the feed when a refresh lands; model.events reads the same value.
    val feed by PartyRepository.events.collectAsState()
    val feedState by PartyRepository.state.collectAsState()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var genre by rememberSaveable { mutableStateOf(PartyViewModel.ALL) }
    val listState = rememberLazyListState()
    PlannerButtonScroll(session.planner, AppTab.Party, listState)

    // The entrance plays on the first load only, not when coming back from a detail page.
    // Rows capture the flag when they first compose, so flipping it never cuts a running entrance short.
    var hasEntered by rememberSaveable { mutableStateOf(reduced) }
    LaunchedEffect(Unit) {
        if (!hasEntered) {
            delay(ENTRANCE_LIMIT * ENTRANCE_STEP_MS + RvMotion.SLOW)
            hasEntered = true
        }
    }

    // City filter (the top bar title). null = every city.
    var city by rememberSaveable { mutableStateOf<String?>(null) }
    // Today / Tomorrow / This weekend. null = any date.
    var whenSel by rememberSaveable { mutableStateOf<PartyWhen?>(null) }
    val partyCities = remember(feed) { feed.map { it.city } }
    val hosted = PartyViewModel.hostedRave(profile)
        ?.takeIf { genre == PartyViewModel.ALL || genre in it.genres }
        ?.takeIf { cityMatches(city, it.city) }
        ?.takeIf { w -> whenSel?.let { w.isOn(it) } ?: true }
    val inCity = model.eventsFor(genre).filter { cityMatches(city, it.city) }
    val events = inCity.filter { e -> whenSel?.let { e.isOn(it) } ?: true }
    val loading = feed.isEmpty() && !feedState.loaded

    val today = remember { LocalDate.now() }
    // Rave Tokens left, only where the wallet is switched on.
    val walletOn = walletVisible()
    val tokenBalance = if (walletOn) pillTokens(session.wallet.snapshot) else null
    // Carpools on the deck are for the party you go to next, else the soonest one.
    val nextPass = vault.tickets.filter { it.isActive && it.event.doorsDay >= today }.minByOrNull { it.event.scheduledDate }
    val rideTo = nextPass?.event ?: model.eventsFor(PartyViewModel.ALL).firstOrNull()
    val deck = partyDeck(vault.tickets, today, rideTo)
    // The pass cards offer "Pay at the bar" and show the amount left when there is something to spend;
    // the top bar pill then steps aside.
    val cardTokens = tokenBalance?.takeIf { nextPass != null && session.wallet.snapshot != null && it > 0 }
    val pillBalance = tokenBalance?.takeIf { cardTokens == null }

    fun open(event: Event) = nav.push(Route.EventDetail(event))
    fun openPasses() {
        if (showVaultPasses != null) showVaultPasses() else nav.push(Route.Vault(VaultTab.Passes))
    }
    // DJs on the lineups of what's shown (follows the genre filter); tap opens their profile.
    val djs = remember(inCity) { djsFrom(inCity) }
    // The app tour opens one party: one with more than one kind of pass to pick, when there is one.
    val tour = LocalTour.current
    val tourParty = if (tour?.active == true) tourParty(listOfNotNull(hosted) + events, vault.tickets.map { it.event.id }.toSet(), Clock.System.now()) else null
    val tourRow = (if (djs.isNotEmpty()) 3 else 2) + (listOfNotNull(hosted) + events).indexOfFirst { it.id == tourParty?.id }.coerceAtLeast(0)
    val underGenres = with(LocalDensity.current) { 72.dp.roundToPx() }
    LaunchedEffect(tour?.step?.spot == TourSpot.Party, tourRow, loading) {
        if (tour?.step?.spot != TourSpot.Party || tourParty == null || loading) return@LaunchedEffect
        delay(400)
        listState.animateScrollToItem(tourRow, -underGenres)
    }
    // Next instead of a tap on the card opens it too. Coming back with the real arrow (done) leaves it closed.
    LaunchedEffect(tour?.page) { if (tour?.page == TourPage.Event && !tour.done && nav.entries.isEmpty()) tourParty?.let(::open) }
    fun openCard(event: Event) {
        open(event)
        if (event.id == tourParty?.id) tour?.pressed(TourSpot.Party)
    }
    fun spot(event: Event) = TourSpot.Party.takeIf { event.id == tourParty?.id }
    var openDjId by rememberSaveable { mutableStateOf<String?>(null) }
    val openDj = djs.firstOrNull { it.id == openDjId }
    var searching by rememberSaveable { mutableStateOf(false) }
    fun toggleSaved(event: Event) {
        haptics.tick()
        bookmarks.toggle(event.id)
    }

    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        // Red bloom, top-left. It fades as the top bar scrolls away (read in the layer, so no recomposition),
        // so the stuck genre row always sits on black.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = if (listState.firstVisibleItemIndex > 0) 0f
                    else (1f - listState.firstVisibleItemScrollOffset / 240.dp.toPx()).coerceIn(0f, 1f)
                }
                .redBloom(),
        )

        // statusBarsPadding here consumes the inset, so the sticky genre row never slides under the status bar.
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    try { PartyRepository.refresh() } finally { refreshing = false }
                }
            },
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                Modifier.widthIn(max = 560.dp).fillMaxSize(),
                state = listState,
                // Clears the floating bar. Once loaded the sign-off closes the list and brings its own 48
                // under the wordmark; while skeletons show, the list keeps a 32 gap of its own.
                contentPadding = PaddingValues(bottom = LocalTabBarInset.current + if (loading) RvSpace.xxl else 0.dp),
            ) {
                item(key = "header", contentType = "header") {
                    Column(Modifier.fillMaxWidth()) {
                        CityTopBar(
                            selected = city,
                            partyCities = partyCities,
                            tokenBalance = pillBalance,
                            onSearch = { searching = true },
                            onSelect = { city = it },
                        )
                        // The tab's opening deck: your passes for upcoming parties, then what the app can do.
                        PartyDeck(deck, paused = session.planner.isOpen, modifier = Modifier.padding(top = RvSpace.xs)) { card, cardModifier ->
                            when (card) {
                                is DeckCard.Pass -> TonightCard(
                                    eyebrow = if (card.isNext) "Your next pass" else "Upcoming pass",
                                    date = Fmt.partyDate(card.event.scheduledDate),
                                    soon = Fmt.relativeDay(card.event.scheduledDate),
                                    title = Fmt.displayName(card.event.name),
                                    admits = card.admits,
                                    tokensLeft = cardTokens,
                                    onOpen = { open(card.event) },
                                    onShowPass = ::openPasses,
                                    onPay = if (cardTokens != null) ({ nav.push(Route.WalletPay) }) else null,
                                    playEntrance = !hasEntered && card.isNext,
                                    modifier = cardModifier,
                                )
                                is DeckCard.Feature -> FeatureCard(card.feature, cardModifier, card.line) {
                                    when (card.feature) {
                                        DeckFeature.GroupPass -> scope.launch { listState.animateScrollToItem(1) }
                                        DeckFeature.Planner -> session.planner.isOpen = true
                                        DeckFeature.Rides -> rideTo?.let { nav.push(Route.CommunityRides(it.id, RideKind.Carpool)) }
                                        DeckFeature.Partner -> session.selectedTab = AppTab.Partner
                                    }
                                }
                            }
                        }
                        WhenTabs(
                            whenSel,
                            onSelect = { whenSel = it },
                            modifier = Modifier
                                .padding(horizontal = RvSpace.gutter)
                                .padding(top = RvSpace.l),
                        )
                    }
                }

                stickyHeader(key = "genres", contentType = "genres") {
                    // Stuck at the top, the row ends before the planner button whenever that is showing.
                    val stuck by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
                    val room by animateDpAsState(
                        if (stuck && session.planner.buttonHidden[AppTab.Party] != true) RvSpace.touch + RvSpace.l else 0.dp,
                        RvMotion.tween(RvMotion.MICRO), label = "genre row end",
                    )
                    LazyRow(
                        Modifier
                            .fillMaxWidth()
                            // Black only once stuck; at rest the bloom shows through.
                            .drawBehind { if (listState.firstVisibleItemIndex > 0) drawRect(Rv.Background) }
                            .padding(end = room)
                            .trailingFade(),
                        contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.m, bottom = RvSpace.s),
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap),
                    ) {
                        items(model.genres, key = { it }) { g ->
                            GenreChip(g, selected = g == genre) { genre = g }
                        }
                    }
                }

                if (djs.isNotEmpty()) {
                    item(key = "djs", contentType = "djs") {
                        DjRow(djs, onOpen = { openDjId = it.id }, modifier = Modifier.padding(top = RvSpace.s, bottom = RvSpace.l))
                    }
                }

                if (loading) {
                    items(SKELETON_CARDS, key = { "skeleton-$it" }, contentType = { "skeleton" }) {
                        RvSkeletonPartyCard(
                            Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.xl),
                        )
                    }
                }


                if (hosted != null) {
                    item(key = hosted.id, contentType = "event") {
                        PartyRowCard(
                            hosted,
                            isSaved = bookmarks.isSaved(hosted.id),
                            onSave = { toggleSaved(hosted) },
                            onClick = { openCard(hosted) },
                            showCity = city == null,
                            // First card under the filters.
                            modifier = Modifier.padding(horizontal = RvSpace.gutter).tourSpot(spot(hosted)),
                        )
                    }
                }

                if (!loading && events.isEmpty() && hosted == null) {
                    item(key = "empty-$genre", contentType = "empty") {
                        RvEmptyState(
                            symbol = "waveform",
                            title = when {
                                whenSel != null -> "No parties ${whenSel!!.label.lowercase()}"
                                city != null && genre == PartyViewModel.ALL -> "No nights in $city yet"
                                else -> "No $genre nights yet"
                            },
                            message = if (whenSel != null) "Nothing on for that date yet. Browse every upcoming party instead."
                            else "Nothing on the calendar for this sound right now. Check back soon or browse every party.",
                            actionTitle = "Show all",
                            onAction = { genre = PartyViewModel.ALL; city = null; whenSel = null },
                            modifier = Modifier
                                .animateItem(
                                    fadeInSpec = RvMotion.tween(),
                                    placementSpec = null,
                                    fadeOutSpec = RvMotion.tween(RvMotion.FAST),
                                )
                                .padding(top = RvSpace.xl),
                        )
                    }
                }

                itemsIndexed(events, key = { _, e -> e.id }, contentType = { _, _ -> "event" }) { i, event ->
                    PartyRowCard(
                        event,
                        isSaved = bookmarks.isSaved(event.id),
                        onSave = { toggleSaved(event) },
                        onClick = { openCard(event) },
                        showCity = city == null,
                        modifier = Modifier
                            .animateItem(
                                fadeInSpec = RvMotion.tween(),
                                placementSpec = RvMotion.spring(),
                                fadeOutSpec = RvMotion.tween(RvMotion.FAST),
                            )
                            .rvEntrance(i + if (hosted != null) 1 else 0, !hasEntered)
                            .padding(horizontal = RvSpace.gutter)
                            .padding(top = if (i == 0 && hosted == null) 0.dp else RvSpace.xl)
                            .tourSpot(spot(event)),
                    )
                }

                // The closing sign-off ends the feed (empty or not) once it has loaded.
                if (!loading) {
                    item(key = "sign-off", contentType = "sign-off") {
                        PartySignOff()
                    }
                }
            }
        }
    }

    FullScreenCover(searching, onDismiss = { searching = false }) {
        PartySearchView(
            events = model.eventsFor(PartyViewModel.ALL),
            isSaved = { bookmarks.isSaved(it.id) },
            onSave = ::toggleSaved,
            onOpen = { searching = false; open(it) },
            onClose = { searching = false },
        )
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

/**
 * What TalkBack hears for the tonight card's text: party name, date, "Admits N" and the Rave Tokens
 * left, as one sentence each. Pure, so previews and tests share it.
 */
internal fun tonightSpoken(title: String, date: String, admits: Int?, tokensLeft: Long?): String =
    listOfNotNull(
        title,
        date,
        admits?.takeIf { it > 0 }?.let { "Admits $it" },
        tokensLeft?.let { "${RaveTokens.label(it)} left" },
    ).joinToString(". ")

/**
 * A pass in the Party tab's opening deck (direction 3, "C context first"): filled Surface 1,
 * radius 24, hero padding 24. Red-dot eyebrow "Your next pass" with the Rave Tokens left on its right
 * (counted up once), the party name in Display M, then the date in Label Muted and "Admits N" in Label
 * 600 Bone, then "Show pass" (Primary, the feed's one red action, since the door is what matters most)
 * and, when there are tokens to spend, a quieter "Pay at the bar" (Outline). Tapping the card body opens the party. TalkBack hears the text as one
 * heading.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TonightCard(
    eyebrow: String = "Your next pass",
    date: String,
    // "Tonight" or "Tomorrow", shown before the date in Lime (the now-and-soon accent).
    soon: String? = null,
    title: String,
    admits: Int?,
    tokensLeft: Long?,
    onOpen: () -> Unit,
    onShowPass: () -> Unit,
    onPay: (() -> Unit)?,
    modifier: Modifier = Modifier,
    playEntrance: Boolean = true,
) {
    val shape = RvRadius.shapeCard
    // Read once, so scrolling the card away and back never counts the tokens up again.
    val playOnce = remember { playEntrance }
    val shownAdmits = admits?.takeIf { it > 0 }
    // The click sits on the outer column; the text column below only replaces its children's semantics.
    Column(
        modifier
            .fillMaxWidth()
            .rvEntrance(0, playEntrance)
            .pressable(onClickLabel = "Open party", pressedScale = 0.99f, focusShape = shape, onClick = onOpen)
            .clip(shape)
            .background(Rv.Surface1)
            .border(1.dp, Rv.Hairline8, shape)
            .padding(RvSpace.cardHero),
        // Centred, for when the deck makes it as tall as its tallest card.
        verticalArrangement = Arrangement.spacedBy(RvSpace.l, Alignment.CenterVertically),
    ) {
        Column(
            Modifier.clearAndSetSemantics {
                contentDescription = tonightSpoken(title, date, admits, tokensLeft)
                heading()
            },
            verticalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                RvEyebrow(eyebrow, Modifier.weight(1f))
                tokensLeft?.let { TokensLeft(it, play = playOnce) }
            }
            Text(
                title,
                style = RvType.displayM,
                color = Rv.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                verticalArrangement = Arrangement.spacedBy(RvSpace.xxs),
            ) {
                if (soon != null) Row(
                    Modifier.align(Alignment.CenterVertically),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
                ) {
                    if (soon == "Tonight") RvLiveDot()
                    Text(soon, style = RvType.labelStrong, color = Rv.Lime)
                }
                Text(date, style = RvType.label, color = Rv.TextMuted, modifier = Modifier.align(Alignment.CenterVertically))
                shownAdmits?.let { n ->
                    Row(
                        Modifier.align(Alignment.CenterVertically),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
                    ) {
                        Icon(RvIcons.of("person.3"), null, tint = Rv.Text, modifier = Modifier.size(16.dp))
                        Text("Admits $n", style = RvType.labelStrong, color = Rv.Text, maxLines = 1)
                    }
                }
            }
        }
        val show: @Composable (Modifier) -> Unit = { m ->
            RvButton(
                "Show pass",
                onShowPass,
                m,
                variant = RvButtonVariant.Primary,
                size = RvButtonSize.Small,
                leadingSymbol = "rv.qr",
                contentDescription = "Show pass for $title",
            )
        }
        val pay: @Composable (Modifier) -> Unit = { m ->
            if (onPay != null) RvButton("Pay at the bar", onPay, m, variant = RvButtonVariant.Outline, size = RvButtonSize.Small)
        }
        // Side by side; stacked once the font is enlarged, so neither label wraps on a 360 screen.
        if (LocalDensity.current.fontScale > 1.15f) {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                show(Modifier.fillMaxWidth())
                pay(Modifier.fillMaxWidth())
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                show(Modifier.weight(1f))
                if (onPay != null) pay(Modifier.weight(1f))
            }
        }
    }
}

/**
 * Coin + amount (counted up from 70% the first time, unless [play] is false) + "left". TalkBack hears
 * the real amount.
 */
@Composable
private fun TokensLeft(balance: Long, play: Boolean) {
    val shown = rememberCountUp(balance, play = play)
    Row(
        Modifier.clearAndSetSemantics { contentDescription = "${RaveTokens.label(balance)} left" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
    ) {
        RaveTokenSymbol(16.dp)
        Text(RaveTokens.number(shown), style = RvType.price.copy(fontSize = RvType.label.fontSize, lineHeight = RvType.label.lineHeight), color = Rv.Text, maxLines = 1)
        Text("left", style = RvType.caption, color = Rv.TextMuted, maxLines = 1)
    }
}

/** The feed's closing sign-off (2b): 64 above, three lines, tagline and wordmark, 48 above the bar's inset. */
@Composable
internal fun PartySignOff(modifier: Modifier = Modifier) {
    RvSignOff(SignOffCopy.lines, SignOffCopy.tagline, modifier.padding(horizontal = RvSpace.gutter))
}

/**
 * Tab-root top bar: the RAVERS.IN wordmark, the current city as the context line under it (tap opens
 * the full-screen city picker) and the token pill on the right when the wallet is on.
 */
@Composable
private fun CityTopBar(
    selected: String?,
    partyCities: List<String>,
    tokenBalance: Long?,
    onSearch: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val haptics = rememberHaptics()
    RvRootTopBar(
        title = "Parties",
        logo = true,
        contextLine = ContextLine(selected ?: "All cities", onClick = { open = true }, clickLabel = "Change city"),
        plannerSlot = true,
    ) {
        if (tokenBalance != null) RvTokenPill(tokenBalance)
        RvHeaderIconButton(RvIcons.Search, "Search parties", onClick = onSearch)
    }
    FullScreenCover(isPresented = open, onDismiss = { open = false }) {
        CityPickerView(
            selected = selected,
            partyCities = partyCities,
            onPick = { haptics.tick(); open = false; onSelect(it) },
            onClose = { open = false },
        )
    }
}

/** The party the app tour opens: near the top, not booked yet, and with more than one kind of pass left. Else the first. */
internal fun tourParty(shown: List<Event>, booked: Set<String>, now: kotlinx.datetime.Instant): Event? =
    shown.take(8).firstOrNull { e -> e.id !in booked && e.date > now && e.passes.count { (it.remaining ?: 1) > 0 } > 1 } ?: shown.firstOrNull()
