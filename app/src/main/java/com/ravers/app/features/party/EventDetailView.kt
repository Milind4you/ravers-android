package com.ravers.app.features.party

import com.ravers.app.features.onboarding.tourSpot
import com.ravers.app.features.onboarding.TourSpot
import com.ravers.app.features.onboarding.LocalTour
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.graphics.Color
import com.ravers.app.features.checkout.PASS_GST_NOTE
import com.ravers.app.features.checkout.withPassGst
import com.ravers.app.core.components.rvStampIn
import com.ravers.app.core.components.RvEyebrow
import kotlinx.datetime.Instant
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.derivedStateOf
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import com.ravers.app.core.model.place
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalBookmarks
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalShowVaultPasses
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.EventFallbackBrush
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvFeatureTag
import com.ravers.app.core.components.rvEntrance
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvMonogram
import com.ravers.app.core.components.RvQrBlock
import com.ravers.app.core.components.RvSheetSurface
import com.ravers.app.core.components.RvTierTile
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.ScanBoost
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.components.rvSharedElement
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.LineupSlot
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.RideKind
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvGradient
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.TicketCheckoutFlowView
import com.ravers.app.features.vault.VaultTab
import kotlinx.datetime.Clock
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/** Hero image height (detail.png). */
private val HeroHeight = 250.dp
/** How far the Display XL title is pulled up over the bottom of the hero. */
private val TitlePull = 18.dp
private val ContentMaxWidth = 560.dp
/** Height of the pushed top bar the hero sits under; the bar fills in once the hero has scrolled past it. */
private val BarHeight = 56.dp
/** Lineup time column. */
private val TimeColumn = 68.dp

private const val TAB_NIGHT = "Night"
private const val TAB_VENUE = "Venue"
private const val TAB_PASSES = "Passes"
private const val TAB_GROUP = "Community"

@Composable
fun EventDetailView(event: Event) {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val vault = LocalVault.current
    val bookmarks = LocalBookmarks.current
    val showVaultPasses = LocalShowVaultPasses.current
    val haptics = rememberHaptics()
    val reduced = LocalReducedMotion.current
    val scroll = rememberScrollState()
    var showBooking by rememberSaveable { mutableStateOf(false) }
    var bookingTierId by rememberSaveable { mutableStateOf<String?>(null) }
    var showQr by rememberSaveable { mutableStateOf(false) }
    var tabIndex by rememberSaveable { mutableStateOf(0) }
    var pickedTierId by rememberSaveable { mutableStateOf<String?>(null) }

    val hosted = event.isHostedRave
    val ticket = if (hosted) null else vault.ticket(event.id)
    val bookings = if (hosted) emptyList() else vault.tickets(event.id)
    val availableTiers: List<Pass> = remember(event) {
        when {
            hosted -> emptyList()
            event.passes.isEmpty() && event.fromPrice > 0 -> listOf(Pass("general", "General admission", "Entry", event.fromPrice))
            else -> event.passes.filter { (it.remaining ?: 1) > 0 }.sortedBy { it.price }
        }
    }
    // Every tier for the pass sheet, sold-out ones included (shown disabled), cheapest first.
    val sheetTiers: List<Pass> = remember(event, availableTiers) {
        if (event.passes.isEmpty()) availableTiers else event.passes.sortedBy { it.price }
    }
    // The tier the sheet's button books: the one picked, else the cheapest open one.
    val pickedTier: Pass? = availableTiers.firstOrNull { it.id == pickedTierId } ?: availableTiers.firstOrNull()
    val feedState by PartyRepository.state.collectAsState()
    val chip = feedState.chipFor(event)
    val salesClosed = remember(event) { event.date <= Clock.System.now() }
    val saved = bookmarks.isSaved(event.id)
    // Read again when the feed changes: the plan arrives with the party's row.
    val venuePlan = remember(event.id, feedState) { planFor(event) }
    val heldZoneId = ticket?.let { t -> venuePlan?.zoneFor(t.tier)?.id }
    var selectedZoneId by rememberSaveable { mutableStateOf<String?>(null) }
    // The Night tab's venue thumbnail draws its outlines in once per visit to this page.
    var venueThumbDrawn by rememberSaveable { mutableStateOf(false) }
    val shownZoneId = selectedZoneId ?: heldZoneId
    val collapseRange = with(LocalDensity.current) { (HeroHeight - BarHeight).toPx() }
    // Rave Tokens are universal (one balance for every party), so the party page shows none: loading and paying
    // live in Vault.

    val tabs = if (hosted) listOf(TAB_NIGHT, TAB_VENUE) else listOf(TAB_NIGHT, TAB_VENUE, TAB_PASSES, TAB_GROUP)
    val selectedTab = tabIndex.coerceIn(0, tabs.lastIndex)
    // The section tabs pin under the top bar once they reach it, so switching never needs a scroll back up.
    val scope = rememberCoroutineScope()
    var tabsTop by remember { mutableStateOf(Float.MAX_VALUE) }
    var barBottom by remember { mutableStateOf(0f) }
    val tabsPinned by remember { derivedStateOf { scroll.value + barBottom >= tabsTop } }
    val collapsed by remember { derivedStateOf { scroll.value >= collapseRange } }
    fun selectTab(i: Int) {
        if (i != tabIndex) haptics.tick()
        tabIndex = i
        // Already scrolled into the content: start the new section at its top, right under the pinned tabs.
        if (tabsPinned) scope.launch {
            scroll.animateScrollTo((tabsTop - barBottom).toInt().coerceAtLeast(0), tween(240, easing = FastOutSlowInEasing))
        }
    }

    // Passes can be picked and bought on the Passes tab, the Venue tab (per zone) and the bottom sheet; all three
    // share one pick, so choosing in one place shows in the others.
    val canBuy = !hosted && !salesClosed && chip == null && availableTiers.isNotEmpty()
    fun buy(pass: Pass) {
        if (session.needsSignIn()) return
        pickedTierId = pass.id
        bookingTierId = pass.id
        showBooking = true
    }
    // On Passes, and on Venue once a zone is open, the tab itself offers Buy, so the sheet's picker steps aside.
    val chooserInTab = canBuy && when (tabs[selectedTab]) {
        TAB_PASSES -> true
        TAB_VENUE -> venuePlan?.zone(shownZoneId) != null
        else -> false
    }
    val sheetHidden = chooserInTab && ticket?.isActive != true

    fun openPasses() {
        if (showVaultPasses != null) showVaultPasses() else nav.push(Route.Vault(VaultTab.Passes))
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Hero(event, scroll, collapseRange, parallax = !reduced)
                TitleBlock(event, Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().pullUp(TitlePull))
                // What this party offers, said once here and not on every feed card (direction 3).
                // The group pass and the 3D venue have their own blocks (pass picker, venue thumbnail), so only
                // Community and Rides are tagged here, as links.
                if (!hosted) PartyFeatureTags(
                    onCommunity = { tabs.indexOf(TAB_GROUP).takeIf { it >= 0 }?.let(::selectTab) },
                    onRides = { nav.push(Route.CommunityRides(event.id, RideKind.Carpool)) },
                    modifier = Modifier
                        .widthIn(max = ContentMaxWidth)
                        .fillMaxWidth()
                        .padding(horizontal = RvSpace.gutter)
                        .padding(top = RvSpace.m),
                )

                PartyTabs(
                    tabs,
                    selectedTab,
                    onSelect = ::selectTab,
                    modifier = Modifier
                        .widthIn(max = ContentMaxWidth)
                        .fillMaxWidth()
                        .padding(top = RvSpace.m)
                        .onGloballyPositioned { tabsTop = it.positionInParent().y },
                )

                // Things about you and this party that hold for every tab: status and your pass.
                val hasStatus = chip != null || ticket != null
                if (hasStatus) {
                    Column(
                        Modifier
                            .widthIn(max = ContentMaxWidth)
                            .fillMaxWidth()
                            .padding(horizontal = RvSpace.gutter)
                            .padding(top = RvSpace.l),
                        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                    ) {
                        chip?.let { RvInlineError(it, warning = true) }
                        ticket?.let { held ->
                            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                                HeldPassCard(held, event.date, onShowQr = { showQr = true }, onOpenVault = ::openPasses)
                                if (bookings.size > 1) {
                                    val people = bookings.filter { it.isActive }.sumOf { it.quantity }
                                    Text(
                                        "You have ${bookings.size} bookings for this party" +
                                            (if (people > 0) " · $people ${if (people == 1) "entry" else "entries"} paid" else "") + ".",
                                        style = RvType.label,
                                        color = Rv.TextMuted,
                                    )
                                    TextAction("See all in Vault", ::openPasses)
                                }
                                if (!salesClosed && chip == null && availableTiers.isNotEmpty()) {
                                    RvButton(
                                        "Buy more passes",
                                        { bookingTierId = null; showBooking = true },
                                        // Outline: the sheet below already holds this page's main action.
                                        variant = RvButtonVariant.Outline,
                                        enabled = !vault.isBusy,
                                        leadingSymbol = "rv.add",
                                        disabledReason = if (vault.isBusy) "Updating your passes…" else null,
                                    )
                                }
                            }
                        }
                    }
                }

                // No gaps of its own: a 2b section head brings about 36 above its title (24 padding plus its
                // centred 48 row) and 16 below, and blocks without a head start 24 under the tabs.
                Column(
                    Modifier
                        .widthIn(max = ContentMaxWidth)
                        .fillMaxWidth()
                        .padding(horizontal = RvSpace.gutter)
                        .padding(bottom = RvSpace.xxl),
                ) {
                    when (tabs[selectedTab]) {
                        TAB_NIGHT -> {
                            venuePlan?.let { plan ->
                                VenueThumb(
                                    plan,
                                    onOpen = { tabs.indexOf(TAB_VENUE).takeIf { it >= 0 }?.let(::selectTab) },
                                    play = !venueThumbDrawn,
                                    onPlayed = { venueThumbDrawn = true },
                                    modifier = Modifier.padding(top = RvSpace.xl),
                                )
                            }
                            if (event.lineup.isNotEmpty()) {
                                RvSectionHeader("Lineup")
                                Lineup(event.lineup, event.endTimeText)
                            }
                            event.about?.let { About(event.aboutTitle, it) }
                            if (event.lineup.isEmpty() && event.about == null) {
                                Text("No lineup listed yet.", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.xl))
                            }
                        }
                        TAB_VENUE -> {
                            VenueFacts(event, Modifier.padding(top = RvSpace.xl))
                            venuePlan?.let { plan ->
                                VenueSection(
                                    plan = plan,
                                    passes = event.passes,
                                    heldZoneId = heldZoneId,
                                    selectedZoneId = shownZoneId,
                                    onSelect = { haptics.tick(); selectedZoneId = it },
                                    pickedPassId = pickedTierId,
                                    onPick = { haptics.tick(); pickedTierId = it },
                                    onBuy = if (canBuy) ::buy else null,
                                    busy = vault.isBusy,
                                    theme = venueThemeFor(event),
                                )
                            }
                        }
                        TAB_PASSES -> {
                            val listed = event.passes.ifEmpty { availableTiers }
                            if (listed.isEmpty()) {
                                Text("No passes listed for this party.", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.xl))
                            } else {
                                PassChooser(
                                    passes = listed,
                                    plan = venuePlan.takeIf { event.passes.isNotEmpty() },
                                    pickedId = pickedTierId,
                                    onPick = { haptics.tick(); pickedTierId = it },
                                    onBuy = if (canBuy) ::buy else null,
                                    busy = vault.isBusy,
                                    modifier = Modifier.padding(top = RvSpace.xl),
                                )
                            }
                        }
                        TAB_GROUP -> EventChatEntry(
                            ticket,
                            Modifier.padding(top = RvSpace.xl),
                            onRides = { nav.push(Route.CommunityRides(event.id, RideKind.Carpool)) },
                        ) { nav.push(Route.EventChat(event)) }
                    }
                }
            }

            // The bar fills in with the canvas as the hero scrolls away; read in the draw phase only.
            Column(Modifier.fillMaxWidth()) {
            RvTopBar(
                onBack = { nav.pop() },
                overImage = true,
                title = if (collapsed) Fmt.displayName(event.name) else null,
                modifier = Modifier.onGloballyPositioned { barBottom = it.size.height.toFloat() }.drawBehind {
                    val f = (scroll.value / collapseRange).coerceIn(0f, 1f)
                    drawRect(Rv.Background.copy(alpha = f)) // fully opaque once collapsed, so text never ghosts through
                    if (f >= 1f) drawLine(Rv.Hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                },
            ) {
                CircleIconButton(
                    if (saved) "rv.save.fill" else "rv.save",
                    tint = Rv.Text,
                    background = Rv.Background.copy(alpha = 0.6f),
                    bordered = false,
                    contentDescription = if (saved) "Remove ${event.name} from saved" else "Save ${event.name}",
                ) {
                    haptics.tick()
                    bookmarks.toggle(event.id)
                }
            }
            if (tabsPinned) {
                PartyTabs(
                    tabs,
                    selectedTab,
                    onSelect = ::selectTab,
                    modifier = Modifier.fillMaxWidth().background(Rv.Background).wrapContentWidth().widthIn(max = ContentMaxWidth),
                )
            }
            }
        }

        // Sticky bottom sheet: the pass picker, or what you can do with the pass you hold.
        if (!sheetHidden) RvSheetSurface(
            contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.l, bottom = RvSpace.l),
        ) {
            Box(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().align(Alignment.CenterHorizontally)) {
                val canBuy = !salesClosed && chip == null && availableTiers.isNotEmpty()
                val pickPass: @Composable () -> Unit = {
                    PassPicker(
                        tiers = sheetTiers,
                        open = availableTiers,
                        picked = pickedTier,
                        busy = vault.isBusy,
                        onPick = { haptics.tick(); pickedTierId = it },
                        onGet = ::buy,
                    )
                }
                when {
                    hosted -> HostedNotice()
                    ticket != null && ticket.isActive ->
                        RvButton("View pass", { showQr = true }, variant = RvButtonVariant.Secondary, leadingSymbol = "rv.qr")
                    ticket != null && canBuy -> pickPass()
                    ticket != null ->
                        RvButton("View in Vault", ::openPasses, variant = RvButtonVariant.Secondary, leadingSymbol = "rv.vault")
                    chip != null ->
                        RvButton(chip, {}, variant = RvButtonVariant.Secondary, enabled = false, disabledReason = "Passes can't be booked for this party.")
                    salesClosed ->
                        RvButton("Sales closed", {}, variant = RvButtonVariant.Secondary, enabled = false, disabledReason = "This party has started, so passes can't be booked.")
                    availableTiers.isEmpty() ->
                        RvButton("Sold out", {}, variant = RvButtonVariant.Secondary, enabled = false, disabledReason = "Every pass is sold out.")
                    else -> pickPass()
                }
            }
        }
    }

    FullScreenCover(showBooking && !hosted, onDismiss = { showBooking = false }) {
        TicketCheckoutFlowView(
            event, availableTiers,
            initialTierId = bookingTierId,
            onFinish = { showBooking = false },
            onCompleted = {
                showBooking = false
                openPasses()
            },
        )
    }


    if (showQr && ticket != null && ticket.isActive) {
        PassQrSheet(event, ticket, onDismiss = { showQr = false })
    }
}

/** Each section's icon, so the tabs read at a glance and not only by their labels. */
private fun tabIcon(tab: String): ImageVector = when (tab) {
    TAB_NIGHT -> RvIcons.Time
    TAB_VENUE -> RvIcons.Venue
    TAB_PASSES -> RvIcons.Party
    else -> RvIcons.Partner
}

/**
 * The party's section tabs: icon over label, 56dp tall. The open one is bone (icon, label and a bone bar that
 * slides between tabs, 200 ms, still under reduced motion). Red never marks selection in 2b, so the page's
 * one red stays on the Buy button. The rest stay readable in muted text.
 */
@Composable
private fun PartyTabs(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val position by animateFloatAsState(
        selected.toFloat(),
        if (reduced) snap() else tween(200, easing = FastOutSlowInEasing),
        label = "partyTabIndicator",
    )
    Row(
        modifier
            .fillMaxWidth()
            .drawBehind {
                val line = 1.dp.toPx()
                drawLine(Rv.Hairline8, Offset(0f, size.height - line / 2), Offset(size.width, size.height - line / 2), line)
                val w = size.width / tabs.size
                val h = 2.dp.toPx()
                val inset = w * 0.22f
                drawRoundRect(
                    Rv.Bone,
                    topLeft = Offset(position * w + inset, size.height - h),
                    size = androidx.compose.ui.geometry.Size(w - inset * 2, h),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2),
                )
            }
            .selectableGroup(),
    ) {
        tabs.forEachIndexed { i, tab ->
            val on = i == selected
            Column(
                Modifier
                    .weight(1f)
                    .height(56.dp)
                    .semantics { this.selected = on }
                    .pressable(role = Role.Tab, pressedScale = 0.97f, focusShape = RvRadius.shapeThumb) { onSelect(i) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(tabIcon(tab), null, tint = if (on) Rv.Text else Rv.TextMuted, modifier = Modifier.size(20.dp))
                Text(
                    tab,
                    style = if (on) RvType.labelStrong else RvType.label,
                    color = if (on) Rv.Text else Rv.TextMuted,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** Lays the content out [by] higher and gives that much height back, so it overlaps what sits above it. */
private fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val d = by.roundToPx()
    layout(placeable.width, (placeable.height - d).coerceAtLeast(0)) { placeable.place(0, -d) }
}

// ───────────────────────── Hero ─────────────────────────

@Composable
private fun Hero(event: Event, scroll: ScrollState, collapseRange: Float, parallax: Boolean) {
    Box(Modifier.fillMaxWidth().height(HeroHeight).clipToBounds()) {
        RvImage(
            event.imageName,
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    // Parallax: the poster drifts at half speed and eases back as it leaves.
                    if (parallax) {
                        val s = scroll.value.toFloat()
                        translationY = s * 0.5f
                        val zoom = 1f + 0.06f * (s / collapseRange).coerceIn(0f, 1f)
                        scaleX = zoom
                        scaleY = zoom
                    }
                }
                .rvSharedElement("event-image-${event.id}", RvRadius.shapeL),
            fallback = { Box(it.background(EventFallbackBrush)) },
        )
        // Black 60% at the top for the bar, clear through the middle, black at the bottom for the title.
        Box(Modifier.matchParentSize().background(RvGradient.heroScrim))
        // Collapse: the poster sinks into the canvas as it scrolls away.
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = 0.7f * (scroll.value / collapseRange).coerceIn(0f, 1f) }
                .background(Rv.Background),
        )
    }
}

/** "Sat 28 Nov · 9 PM – 5 AM · Warehouse 7, Peenya". */
private fun metaLine(event: Event): String {
    val start = event.startTimeText?.let(::metaTime)
    val end = event.endTimeText?.let(::metaTime)
    val whenText = when {
        start != null && end != null -> "${Fmt.pattern(event.date, "EEE d MMM")} · $start – $end"
        start != null -> "${Fmt.pattern(event.date, "EEE d MMM")} · $start"
        else -> Fmt.partyDate(event.date)
    }
    val where = event.place()
    return if (where.isEmpty()) whenText else "$whenText · $where"
}

@Composable
private fun TitleBlock(event: Event, modifier: Modifier) {
    Column(modifier.padding(horizontal = RvSpace.gutter), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        // Display XL; names saved in all capitals show in title case (Fmt.displayName).
        Text(
            Fmt.displayName(event.name),
            style = RvType.displayXL.copy(hyphens = Hyphens.Auto),
            color = Rv.Text,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        Text(metaLine(event), style = RvType.label, color = Rv.TextMuted)
        if (event.genres.isNotEmpty()) {
            Text(event.genres.take(3).joinToString(" · "), style = RvType.label, color = Rv.TextDim)
        }
        if (event.isHostedRave) Text("Hosted by you", style = RvType.labelStrong, color = Rv.Text)
    }
}

/**
 * A listed party's Community and Rides as small links under the title: Community opens the Community
 * tab, Rides opens the carpool board. The group pass and the 3D venue are said by their own blocks.
 * They rise in one after another on first show.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PartyFeatureTags(onCommunity: () -> Unit, onRides: () -> Unit, modifier: Modifier = Modifier) {
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
    ) {
        RvFeatureTag(RvIcons.of("bubble.left.and.bubble.right"), "Community", Modifier.rvEntrance(1, rise = 12), onClick = onCommunity)
        RvFeatureTag(RvIcons.of("location"), "Rides", Modifier.rvEntrance(2, rise = 12), onClick = onRides)
    }
}

// ───────────────────────── Venue facts ─────────────────────────

/**
 * Date, time and place as three ruled rows with a leading icon (from the ravers.in party page).
 * "Tonight" or "Tomorrow" sits under the date in Lime: the one now-and-soon accent.
 */
@Composable
private fun VenueFacts(event: Event, modifier: Modifier = Modifier) {
    val start = event.startTimeText?.let(::displayTime)
    val end = event.endTimeText?.let(::displayTime)
    Column(modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 1.dp, color = Rv.Hairline12)
        FactRow(RvIcons.Date, Fmt.longDay(event.date), Fmt.relativeDay(event.date), subColor = Rv.Lime)
        if (start != null) FactRow(RvIcons.Time, if (end != null) "$start to $end" else start, "Doors")
        PartyPlace(event, Modifier.padding(vertical = RvSpace.m))
        HorizontalDivider(thickness = 1.dp, color = Rv.Hairline12)
    }
}

@Composable
private fun FactRow(icon: ImageVector, title: String, sub: String?, subColor: Color = Rv.TextMuted) {
    Column {
        Row(
            Modifier.fillMaxWidth().padding(vertical = RvSpace.m).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(RvSpace.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = Rv.TextMuted, modifier = Modifier.size(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Text(title, style = RvType.bodyStrong, color = Rv.Text)
                if (sub != null) Text(sub, style = RvType.label, color = subColor)
            }
        }
        HorizontalDivider(thickness = 1.dp, color = Rv.Hairline12)
    }
}

// ───────────────────────── Your pass ─────────────────────────

private fun entries(n: Int) = if (n == 1) "1 entry" else "$n entries"

/**
 * The pass you hold for this party: tier name in Display M, entries and status, and a round stamp
 * ("3 entries / 13 Nov", tilted like an ink stamp, from the ravers.in pass view). Show QR is the
 * card's one action.
 */
@Composable
private fun HeldPassCard(ticket: Ticket, date: Instant, onShowQr: () -> Unit, onOpenVault: () -> Unit) {
    RvCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
            ) {
                RvEyebrow("Your pass")
                Text(ticket.tier.name, style = RvType.displayM, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${entries(ticket.quantity)}, ${ticket.statusLabel.lowercase()}", style = RvType.label, color = Rv.TextMuted)
                val code = ticket.code
                Text(
                    if (code != null) "Code $code" else "Booking ${ticket.id.take(8).uppercase()}",
                    style = RvType.codeS,
                    color = Rv.TextDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(RvSpace.m))
            PassStamp(entries(ticket.quantity), Fmt.pattern(date, "d MMM"))
        }
        Spacer(Modifier.height(RvSpace.l))
        if (ticket.isActive) {
            RvButton(
                "Show QR",
                onShowQr,
                variant = RvButtonVariant.Secondary,
                leadingSymbol = "rv.qr",
                contentDescription = "Show QR for your ${ticket.tier.name} pass",
            )
        } else {
            TextAction("View in Vault", onOpenVault)
        }
    }
}

/** Round double-ring stamp, tilted 10 degrees. Decorative: the facts are read from the card text. */
@Composable
private fun PassStamp(top: String, bottom: String) {
    Box(
        Modifier
            .size(96.dp)
            .rvStampIn()
            .graphicsLayer { rotationZ = -10f }
            .border(2.dp, Rv.Bone, CircleShape)
            .padding(5.dp)
            .border(1.dp, Rv.Bone.copy(alpha = 0.5f), CircleShape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(top, style = RvType.captionStrong, color = Rv.Text, maxLines = 1)
            Text(bottom, style = RvType.title, color = Rv.Text, maxLines = 1)
        }
    }
}

@Composable
private fun PassQrSheet(event: Event, ticket: Ticket, onDismiss: () -> Unit) {
    val content = ticket.qr ?: return
    RvBottomSheet(onDismiss) {
        // Full brightness and screen on while the QR is up, so the door scanner reads it first time.
        ScanBoost()
        Column(
            Modifier.fillMaxWidth().padding(bottom = RvSpace.l),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Text(
                Fmt.displayName(event.name),
                style = RvType.title,
                color = Rv.Text,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(ticket.tier.name, style = RvType.label, color = Rv.TextMuted, textAlign = TextAlign.Center)
            RvQrBlock(
                content,
                Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(vertical = RvSpace.xs),
                admitsLabel = "Admits ${ticket.quantity}",
                passId = content,
                contentDescription = "Entry QR code for ${event.name}",
            )
            Text(
                "Show this at the door. One scan lets ${if (ticket.quantity == 1) "you" else "all ${ticket.quantity} of you"} in.",
                style = RvType.label,
                color = Rv.TextMuted,
                textAlign = TextAlign.Center,
            )
            RvButton("Done", onDismiss, Modifier.padding(top = RvSpace.xs), variant = RvButtonVariant.Ghost)
        }
    }
}

// ───────────────────────── Night: lineup timeline ─────────────────────────

private val SlotTimeFormats: List<DateTimeFormatter> = listOf("h:mm a", "h a", "h:mma", "ha", "H:mm").map {
    DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.US)
}

/** Minutes after midnight for a slot time such as "9:00 PM", "11 PM" or "23:30"; null when it can't be read. */
private fun minutesOfDay(text: String?): Int? {
    val t = text?.trim()?.uppercase(Locale.US)?.replace("A.M.", "AM")?.replace("P.M.", "PM") ?: return null
    if (t.isEmpty()) return null
    for (f in SlotTimeFormats) {
        val time = runCatching { LocalTime.parse(t, f) }.getOrNull()
        if (time != null) return time.hour * 60 + time.minute
    }
    return null
}

private val DisplayTime: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/** "21:00" → "9:00 PM", so the page uses the same clock as checkout and the pass; unreadable text is shown as sent. */
private fun displayTime(text: String): String =
    minutesOfDay(text)?.let { LocalTime.of(it / 60, it % 60).format(DisplayTime) } ?: text

private val DisplayHour: DateTimeFormatter = DateTimeFormatter.ofPattern("h a", Locale.US)

/** Meta-line time: "9 PM" on the hour, "9:30 PM" otherwise, matching the feed's date pill. */
private fun metaTime(text: String): String =
    minutesOfDay(text)?.let { LocalTime.of(it / 60, it % 60).format(if (it % 60 == 0) DisplayHour else DisplayTime) } ?: text

/** "Kaal" → "KA", "NULLPOINT b2b Kaal" → "NK". */
private fun initials(name: String): String {
    val words = name.split(' ', '-', '_').map { w -> w.filter { it.isLetterOrDigit() } }.filter { it.isNotEmpty() }
    return when {
        words.isEmpty() -> "?"
        words.size == 1 -> words[0].take(2).uppercase()
        else -> "${words.first().first()}${words.last().first()}".uppercase()
    }
}

@Composable
private fun Lineup(slots: List<LineupSlot>, endTimeText: String?) {
    Column {
        HorizontalDivider(thickness = 1.dp, color = Rv.Hairline12)
        slots.forEachIndexed { i, slot ->
            val next = slots.getOrNull(i + 1)
            val until = next?.time ?: endTimeText
            val start = minutesOfDay(slot.time)
            val end = minutesOfDay(until)
            val length = if (start != null && end != null) ((end - start) + 1440) % 1440 else null
            SetRow(slot, until, length?.takeIf { it > 0 })
        }
        endTimeText?.let {
            Text(
                "${displayTime(it)} · lights up",
                style = RvType.label,
                color = Rv.TextMuted,
                modifier = Modifier.padding(top = RvSpace.xs),
            )
        }
    }
}

/**
 * One set as a ruled row (from the ravers.in lineup): time in mono on the left, the artist in the
 * display face. The headline set is Bone with "Headline set" under it; the others are Muted so the
 * closer stands out.
 */
@Composable
private fun SetRow(slot: LineupSlot, until: String?, minutes: Int?) {
    val time = displayTime(slot.time)
    val untilTime = until?.let(::displayTime)
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = "$time, ${slot.artist}" +
                (if (slot.isHeadline) ", headline set" else "") +
                (untilTime?.let { ", until $it" } ?: "")
        },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = RvSpace.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(time, style = RvType.mono, color = Rv.TextMuted, maxLines = 1, modifier = Modifier.width(TimeColumn))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Text(
                    slot.artist,
                    style = RvType.displayM,
                    color = if (slot.isHeadline) Rv.Text else Rv.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (slot.isHeadline) Text("Headline set", style = RvType.label, color = Rv.TextMuted)
            }
        }
        HorizontalDivider(thickness = 1.dp, color = Rv.Hairline12)
    }
}

@Composable
private fun About(title: String, text: String) {
    // Headings are sentence case. Older parties stored this heading in capitals ("THE ROOM"), so an
    // all-caps heading is shown as "The room"; a heading the organizer typed in mixed case is kept.
    val heading = if (title.any { it.isLetter() } && title.none { it.isLowerCase() })
        title.lowercase().replaceFirstChar { it.titlecase() } else title
    Column {
        RvSectionHeader(heading)
        Text(text, style = RvType.body, color = Rv.TextMuted)
    }
}

// ───────────────────────── Passes ─────────────────────────

/** The sticky sheet's content: tier tiles in a row and the button that books the picked one. */
@Composable
private fun PassPicker(
    tiers: List<Pass>,
    open: List<Pass>,
    picked: Pass?,
    busy: Boolean,
    onPick: (String) -> Unit,
    onGet: (Pass) -> Unit,
) {
    // The app tour asks for another pass than the one already picked, so the price changes.
    val tour = LocalTour.current
    val tourTier = (open.getOrNull(1) ?: open.firstOrNull())?.id
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        // The sheet's one heading: the group pass promise. The tiles below are the choice. Left out at large
        // font sizes (over 130%) so the sheet keeps room for the tiles and the button.
        // The line under it carries the GST note, and how many are left when one pass is on sale.
        val single = tiers.singleOrNull()?.takeIf { it.id == picked?.id }
        val note = listOfNotNull(
            single?.remaining?.let { "$it left" },
            PASS_GST_NOTE.takeIf { tiers.any { it.price > 0 } },
        ).joinToString(" · ")
        val showHeader = LocalDensity.current.fontScale <= 1.3f
        if (showHeader) GroupPassHeader(note.ifEmpty { "Your crew walks in on one pass" })
        // One pass on sale needs no choice: the button names it and its price.
        if (single == null) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            tiers.forEach { tier ->
                val isOpen = open.any { it.id == tier.id }
                val remaining = tier.remaining
                RvTierTile(
                    name = tier.name,
                    price = Fmt.rupees(withPassGst(tier.price)),
                    selected = isOpen && picked?.id == tier.id,
                    onClick = { onPick(tier.id); tour?.pressed(TourSpot.Pass) },
                    modifier = Modifier.tourSpot(TourSpot.Pass.takeIf { tier.id == tourTier }),
                    availability = when {
                        !isOpen -> "Sold out"
                        remaining != null -> "$remaining left"
                        else -> null
                    },
                    enabled = isOpen,
                )
            }
        }
        if (!showHeader && note.isNotEmpty()) Text(note, style = RvType.caption, color = Rv.TextMuted)
        RvButton(
            if (picked != null) "Get ${picked.name} · ${Fmt.rupees(withPassGst(picked.price))}" else "Get a pass",
            { picked?.let(onGet) },
            Modifier.tourSpot(TourSpot.Book),
            enabled = picked != null && !busy,
            disabledReason = when {
                picked == null -> "Pick a pass first"
                busy -> "Updating your passes…"
                else -> null
            },
        )
    }
}

// ───────────────────────── Event group ─────────────────────────

@Composable
private fun EventChatEntry(ticket: Ticket?, modifier: Modifier = Modifier, onRides: (() -> Unit)? = null, onOpen: () -> Unit) {
    val enabled = ticket?.grantsEventChat == true
    val message = when {
        enabled -> "Talk to the other pass holders heading to this one."
        ticket != null -> "The chat is open to confirmed pass holders only."
        else -> "Book a pass to join this party's chat. Access opens once payment is confirmed."
    }
    RvCard(modifier.fillMaxWidth()) {
        Row(
            Modifier.semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                RvIcons.of(if (enabled) "bubble.left.and.bubble.right.fill" else "lock"),
                null,
                tint = Rv.TextMuted,
                modifier = Modifier.padding(top = RvSpace.xxs).size(20.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Text("Pass holders chat", style = RvType.bodyStrong, color = Rv.Text)
                Text("Pass holders only", style = RvType.label, color = Rv.TextDim)
                Text(message, style = RvType.label, color = Rv.TextMuted)
            }
        }
        Spacer(Modifier.height(RvSpace.l))
        RvButton(
            "Open chat",
            onOpen,
            variant = RvButtonVariant.Outline,
            enabled = enabled,
            leadingSymbol = "person.3.fill",
            disabledReason = if (enabled) null else "For confirmed pass holders",
        )
        onRides?.let {
            Spacer(Modifier.height(RvSpace.s))
            // The rides board has no pass check, so this stays enabled while the group is locked.
            RvButton(
                "Find a ride",
                it,
                variant = RvButtonVariant.Ghost,
                leadingSymbol = "location",
                contentDescription = "Find a ride to this party",
            )
        }
    }
}

// ───────────────────────── Hosted ─────────────────────────

@Composable
private fun HostedNotice() {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RvIcons.Info, null, tint = Rv.TextMuted, modifier = Modifier.size(20.dp))
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text("Hosted by you", style = RvType.bodyStrong, color = Rv.Text)
            Text("Only you can see this. Other ravers can't find it or book it yet.", style = RvType.label, color = Rv.TextMuted)
        }
    }
}
