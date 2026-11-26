package com.ravers.app.features.party

import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalBookmarks
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalShowVaultPasses
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.DateReadout
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.EventFallbackBrush
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.QrImage
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvFrostedBar
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.TicketStub
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.components.rememberRvHaze
import com.ravers.app.core.components.rvHazeSource
import com.ravers.app.core.components.rvSharedElement
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.LineupSlot
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.TicketCheckoutFlowView
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.wallet.TokensCard
import com.ravers.app.features.wallet.LoadTokensPromptCard
import com.ravers.app.features.wallet.LoadTokensSheet
import com.ravers.app.features.wallet.WalletFreshness
import com.ravers.app.features.wallet.rememberCanPayLive
import com.ravers.app.features.wallet.rememberEventKicks
import kotlinx.datetime.Clock

private val HeroHeight = 460.dp
private val ContentMaxWidth = 560.dp
/** Room left under the content for the frosted CTA bar (56dp button + padding). */
private val BarClearance = 104.dp

@Composable
fun EventDetailView(event: Event) {
    val nav = LocalNavigator.current
    val vault = LocalVault.current
    val bookmarks = LocalBookmarks.current
    val showVaultPasses = LocalShowVaultPasses.current
    val haptics = rememberHaptics()
    val reduced = LocalReducedMotion.current
    val haze = rememberRvHaze()
    val scroll = rememberScrollState()
    var showBooking by rememberSaveable { mutableStateOf(false) }
    var bookingTierId by rememberSaveable { mutableStateOf<String?>(null) }
    var showQr by rememberSaveable { mutableStateOf(false) }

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
    val feedState by PartyRepository.state.collectAsState()
    val chip = feedState.chipFor(event)
    val salesClosed = remember(event) { event.date <= Clock.System.now() }
    val saved = bookmarks.isSaved(event.id)
    val venuePlan = remember(event.id) { planFor(event) }
    val heldZoneId = ticket?.let { t -> venuePlan?.zoneFor(t.tier)?.id }
    var selectedZoneId by rememberSaveable { mutableStateOf<String?>(null) }
    val shownZoneId = selectedZoneId ?: heldZoneId
    val collapseRange = with(LocalDensity.current) { (HeroHeight - 120.dp).toPx() }
    // Wallet (Rave Tokens): all null/false with the flag off, so the screen is unchanged.
    WalletFreshness()
    val kicks = rememberEventKicks(event.id)
    val payLive = rememberCanPayLive(kicks, fallbackStart = event.date)
    var showLoadKicks by rememberSaveable { mutableStateOf(false) }

    fun openPasses() {
        if (showVaultPasses != null) showVaultPasses() else nav.push(Route.Vault(VaultTab.Passes))
    }

    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        Column(
            Modifier.fillMaxSize().rvHazeSource(haze).verticalScroll(scroll),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Hero(event, scroll, collapseRange, parallax = !reduced)
            Column(
                Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(horizontal = RvSpace.gutter),
                verticalArrangement = Arrangement.spacedBy(RvSpace.xxl),
            ) {
                chip?.let { Chip(it, background = Rv.Overlay, color = Rv.Warning) }
                Facts(event)
                ticket?.let { held ->
                    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                        HeldPassCard(held, onShowQr = { showQr = true }, onOpenVault = ::openPasses)
                        if (bookings.size > 1) {
                            val people = bookings.filter { it.isActive }.sumOf { it.quantity }
                            Text(
                                "You have ${bookings.size} bookings for this party" +
                                    (if (people > 0) " · $people ${if (people == 1) "entry" else "entries"} paid" else "") + ".",
                                style = RvType.bodyS,
                                color = Rv.TextMuted,
                            )
                            TextAction("SEE ALL IN VAULT", ::openPasses)
                        }
                        if (!salesClosed && chip == null && availableTiers.isNotEmpty()) {
                            RvButton(
                                "BUY MORE PASSES",
                                { bookingTierId = null; showBooking = true },
                                variant = RvButtonVariant.Secondary,
                                enabled = !vault.isBusy,
                                leadingSymbol = "plus",
                                height = 48.dp,
                            )
                        }
                    }
                }
                kicks?.let { k ->
                    if (k.canPay) TokensCard(onPay = { nav.push(Route.WalletPay) }, onLoad = { showLoadKicks = true })
                    else LoadTokensPromptCard(onLoad = { showLoadKicks = true })
                }
                if (event.lineup.isNotEmpty()) Lineup(event.lineup)
                event.about?.let { About(event.aboutTitle, it) }
                venuePlan?.let { plan ->
                    VenueSection(
                        plan = plan,
                        passes = event.passes,
                        heldZoneId = heldZoneId,
                        selectedZoneId = shownZoneId,
                        onSelect = { haptics.tick(); selectedZoneId = it },
                        onBook = if (!salesClosed) { pass ->
                            bookingTierId = pass.id
                            showBooking = true
                        } else null,
                    )
                }
                if (!hosted && event.passes.isNotEmpty()) TicketTiers(event.passes, venuePlan)
                if (!hosted) EventChatEntry(ticket) { nav.push(Route.EventChat(event)) }
                Spacer(Modifier.height(BarClearance))
            }
        }

        // The bar fills in with the canvas as the hero scrolls away; read in the draw phase only.
        RvTopBar(
            onBack = { nav.pop() },
            overImage = true,
            modifier = Modifier.drawBehind {
                val f = (scroll.value / collapseRange).coerceIn(0f, 1f)
                drawRect(Rv.Background.copy(alpha = 0.94f * f))
                if (f >= 1f) drawLine(Rv.Hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            },
        ) {
            CircleIconButton(
                if (saved) "bookmark.fill" else "bookmark",
                tint = if (saved) Rv.Red else Rv.Text,
                background = Color.Black.copy(alpha = 0.45f),
                contentDescription = if (saved) "Remove ${event.name} from saved" else "Save ${event.name}",
            ) {
                haptics.tick()
                bookmarks.toggle(event.id)
            }
        }

        RvFrostedBar(haze, Modifier.align(Alignment.BottomCenter)) {
            Box(
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.m),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.widthIn(max = ContentMaxWidth)) {
                    when {
                        hosted -> HostedNotice()
                        ticket != null && ticket.isActive && payLive && kicks != null ->
                            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                                RvButton(
                                    "VIEW PASS",
                                    { showQr = true },
                                    Modifier.weight(1f),
                                    variant = RvButtonVariant.Secondary,
                                    leadingSymbol = "qrcode",
                                )
                                RvButton("PAY", { nav.push(Route.WalletPay) }, Modifier.weight(1f))
                            }
                        ticket != null && ticket.isActive ->
                            RvButton("VIEW PASS", { showQr = true }, variant = RvButtonVariant.Secondary, leadingSymbol = "qrcode")
                        ticket != null && !salesClosed && chip == null && availableTiers.isNotEmpty() -> RvButton(
                            "GET PASS · FROM ${Fmt.rupees(availableTiers.first().price)}",
                            { bookingTierId = null; showBooking = true },
                            enabled = !vault.isBusy,
                            leadingSymbol = "ticket.fill",
                        )
                        ticket != null ->
                            RvButton("VIEW IN VAULT", ::openPasses, variant = RvButtonVariant.Secondary, leadingSymbol = "ticket")
                        chip != null ->
                            RvButton(chip.uppercase(), {}, variant = RvButtonVariant.Secondary, enabled = false)
                        salesClosed ->
                            RvButton("SALES CLOSED", {}, variant = RvButtonVariant.Secondary, enabled = false)
                        availableTiers.isEmpty() ->
                            RvButton("SOLD OUT", {}, variant = RvButtonVariant.Secondary, enabled = false)
                        else -> RvButton(
                            "GET PASS · FROM ${Fmt.rupees(availableTiers.first().price)}",
                            { bookingTierId = null; showBooking = true },
                            enabled = !vault.isBusy,
                            leadingSymbol = "ticket.fill",
                        )
                    }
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

    if (kicks != null) LoadTokensSheet(isPresented = showLoadKicks, onDismiss = { showLoadKicks = false })

    if (showQr && ticket != null && ticket.isActive) {
        PassQrSheet(event, ticket, onDismiss = { showQr = false })
    }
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
        // Top shade for the bar, bottom fade into the canvas.
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.55f),
                    0.25f to Color.Transparent,
                    0.5f to Color.Transparent,
                    0.82f to Rv.Background.copy(alpha = 0.85f),
                    1f to Rv.Background,
                ),
            ),
        )
        // Collapse: the poster sinks into the canvas as it scrolls away.
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = 0.7f * (scroll.value / collapseRange).coerceIn(0f, 1f) }
                .background(Rv.Background),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = RvSpace.gutter)
                .padding(bottom = RvSpace.l),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            if (event.isHostedRave) Eyebrow("Hosted by you", color = Rv.Red)
            if (event.genres.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.xs + RvSpace.xxs)) {
                    event.genres.take(3).forEach { Chip(it) }
                }
            }
            Text(
                event.name.uppercase(),
                style = RvType.displayXL,
                color = Rv.Text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        }
    }
}

// ───────────────────────── Facts ─────────────────────────

@Composable
private fun Facts(event: Event) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DateReadout(event)
            Spacer(Modifier.weight(1f))
            val start = event.startTimeText
            val end = event.endTimeText
            if (start != null && end != null) {
                Row(
                    Modifier.semantics(mergeDescendants = true) { contentDescription = "From $start to $end" },
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.xs + RvSpace.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(RvIcons.of("clock"), null, tint = Rv.TextMuted, modifier = Modifier.size(14.dp))
                    Text("$start — $end", style = RvType.mono, color = Rv.Text)
                }
            }
        }
        RvDivider()
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(RvIcons.of("mappin.and.ellipse"), null, tint = Rv.Red, modifier = Modifier.padding(top = RvSpace.xxs).size(18.dp))
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Text(event.venue, style = RvType.titleS, color = Rv.Text)
                if (event.city.isNotBlank()) Text(event.city.uppercase(), style = RvType.monoS, color = Rv.TextDim)
            }
        }
    }
}

// ───────────────────────── Your pass ─────────────────────────

private fun entries(n: Int) = if (n == 1) "1 entry" else "$n entries"

@Composable
private fun HeldPassCard(ticket: Ticket, onShowQr: () -> Unit, onOpenVault: () -> Unit) {
    val pending = ticket.paymentStatus == "pending" && !ticket.isTestPaid
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        TicketStub(
            Modifier.alpha(if (pending) 0.5f else 1f),
            splitFraction = 0.62f,
            accent = if (pending) Rv.Warning else Rv.Red,
            top = {
                Eyebrow("Your pass", color = if (pending) Rv.Warning else Rv.Red)
                Spacer(Modifier.height(RvSpace.s))
                Text(ticket.tier.name.uppercase(), style = RvType.displayS, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(RvSpace.xs))
                Text(
                    "${entries(ticket.quantity)} · ${ticket.statusLabel}".uppercase(),
                    style = RvType.monoS,
                    color = Rv.TextMuted,
                )
            },
            bottom = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        val code = ticket.code
                        Eyebrow(if (code != null) "Code" else "Booking", color = Rv.TextDim)
                        Text(code ?: ticket.id.take(8).uppercase(), style = RvType.mono, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (ticket.isActive) {
                        RvButton(
                            "SHOW QR",
                            onShowQr,
                            Modifier.width(136.dp),
                            variant = RvButtonVariant.Secondary,
                            leadingSymbol = "qrcode",
                            height = 48.dp,
                        )
                    } else {
                        TextAction("VIEW IN VAULT", onOpenVault)
                    }
                }
            },
        )
        if (pending) {
            Text("PAYMENT PENDING — not valid for entry yet", style = RvType.monoS, color = Rv.Warning)
        }
    }
}

@Composable
private fun PassQrSheet(event: Event, ticket: Ticket, onDismiss: () -> Unit) {
    val content = ticket.code ?: ticket.id
    RvBottomSheet(onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(bottom = RvSpace.l),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Eyebrow("Your pass", color = Rv.Red)
            Text(event.name.uppercase(), style = RvType.displayS, color = Rv.Text, textAlign = TextAlign.Center)
            Text(ticket.admitsLabel, style = RvType.displayS, color = Rv.Red, textAlign = TextAlign.Center)
            Text(ticket.tier.name.uppercase(), style = RvType.monoS, color = Rv.TextMuted)
            QrImage(content, Modifier.padding(vertical = RvSpace.s), contentDescription = "Entry QR code for ${event.name}")
            Text(content, style = RvType.mono, color = Rv.Text)
            Text("Show this at the door. One scan lets ${if (ticket.quantity == 1) "you" else "all ${ticket.quantity} of you"} in.", style = RvType.bodyS, color = Rv.TextMuted, textAlign = TextAlign.Center)
            RvButton("DONE", onDismiss, Modifier.padding(top = RvSpace.s), variant = RvButtonVariant.Ghost, height = 48.dp)
        }
    }
}

// ───────────────────────── Lineup, room, tiers ─────────────────────────

@Composable
private fun Lineup(slots: List<LineupSlot>) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        SectionHeader("Lineup")
        RvCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
            slots.forEachIndexed { i, slot ->
                if (i > 0) RvDivider()
                val headline = slot.isHeadline
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = "${slot.time}, ${slot.artist}" + if (headline) ", headliner" else ""
                        }
                        .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(width = 3.dp, height = if (headline) 32.dp else 12.dp).background(if (headline) Rv.Red else Rv.BorderStrong))
                    Spacer(Modifier.width(RvSpace.m))
                    Text(slot.time, style = RvType.mono, color = if (headline) Rv.Red else Rv.TextDim, modifier = Modifier.width(56.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        if (headline) Eyebrow("Headliner", color = Rv.Red)
                        Text(
                            if (headline) slot.artist.uppercase() else slot.artist,
                            style = if (headline) RvType.displayS else RvType.titleS,
                            color = Rv.Text,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun About(title: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        SectionHeader(title)
        Text(text, style = RvType.body, color = Rv.TextMuted)
    }
}

@Composable
private fun TicketTiers(passes: List<Pass>, plan: VenuePlan?) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        SectionHeader("Tickets")
        RvCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
            passes.sortedBy { it.price }.forEachIndexed { i, pass ->
                if (i > 0) RvDivider()
                val remaining = pass.remaining
                val soldOut = remaining == 0
                Row(
                    Modifier
                        .fillMaxWidth()
                        .alpha(if (soldOut) 0.45f else 1f)
                        .semantics(mergeDescendants = true) {}
                        .padding(RvSpace.l),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    plan?.let {
                        Box(Modifier.size(width = 3.dp, height = 32.dp).background(it.zoneFor(pass).color))
                        Spacer(Modifier.width(RvSpace.m))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Text(pass.name, style = RvType.titleS, color = Rv.Text)
                        pass.detail?.let { Text(it, style = RvType.bodyS, color = Rv.TextMuted) }
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Price(pass.price)
                        when {
                            remaining == null -> Unit
                            soldOut -> Text("SOLD OUT", style = RvType.monoS, color = Rv.TextDim)
                            else -> Text("$remaining LEFT", style = RvType.monoS, color = if (remaining <= 20) Rv.Warning else Rv.TextDim)
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────── Event group ─────────────────────────

@Composable
private fun EventChatEntry(ticket: Ticket?, onOpen: () -> Unit) {
    val enabled = ticket?.grantsEventChat == true
    val message = when {
        enabled -> "Talk to the other pass holders heading to this one."
        ticket?.paymentStatus == "pending" -> "Your access opens once payment is confirmed."
        ticket != null -> "The group is open to confirmed pass holders only."
        else -> "Book a pass to join this event's group. Access opens once payment is confirmed."
    }
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        SectionHeader("Event group")
        RvCard(Modifier.fillMaxWidth()) {
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    RvIcons.of(if (enabled) "bubble.left.and.bubble.right.fill" else "lock"),
                    null,
                    tint = if (enabled) Rv.Red else Rv.TextMuted,
                    modifier = Modifier.padding(top = RvSpace.xxs).size(18.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                    Text("Pass holders only", style = RvType.titleS, color = Rv.Text)
                    Text(message, style = RvType.bodyS, color = Rv.TextMuted)
                }
            }
            Spacer(Modifier.height(RvSpace.l))
            RvButton(
                "OPEN EVENT GROUP",
                onOpen,
                variant = RvButtonVariant.Secondary,
                enabled = enabled,
                leadingSymbol = "person.3.fill",
                height = 48.dp,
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
        Box(Modifier.size(width = 3.dp, height = 32.dp).background(Rv.Red))
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Eyebrow("Hosted by you", color = Rv.Red)
            Text("Ticketing coming soon. Passes can't be booked for hosted raves yet.", style = RvType.bodyS, color = Rv.TextMuted)
        }
    }
}
