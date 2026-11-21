package com.ravers.app.features.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.BuildConfig
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.DateReadout
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.QrImage
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.TabHeader
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.TicketStub
import com.ravers.app.core.model.Order
import com.ravers.app.core.model.PaymentMode
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.model.VaultItem
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.CheckoutFlowView
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.features.party.isHostedRave
import com.ravers.app.features.party.partyChip
import com.ravers.app.features.checkout.SegmentedPicker
import com.ravers.app.features.wallet.RaveTokenBalancePill
import com.ravers.app.features.wallet.pillTokens
import com.ravers.app.features.wallet.EventKicks
import com.ravers.app.features.wallet.LoadTokensSheet
import com.ravers.app.features.wallet.PassTokensRow
import com.ravers.app.features.wallet.WalletFreshness
import com.ravers.app.features.wallet.WalletVaultSection
import com.ravers.app.features.wallet.rememberEventKicks
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

enum class VaultTab(val title: String) {
    Holding("HOLDING"), Passes("PASSES"), Orders("ORDERS"),

    /** Event tokens (Rave Tokens). Hidden, and never selectable, unless the wallet flag is on ([visibleVaultTabs]). */
    Wallet("TOKENS"),
}

/** The Vault segments to show: [VaultTab.Wallet] only when the wallet is enabled. */
fun visibleVaultTabs(walletEnabled: Boolean): List<VaultTab> =
    VaultTab.entries.filter { it != VaultTab.Wallet || walletEnabled }

/** A saved or requested tab that isn't visible (Wallet with the flag off) falls back to Holding. */
fun VaultTab.orVisible(walletEnabled: Boolean): VaultTab =
    if (this == VaultTab.Wallet && !walletEnabled) VaultTab.Holding else this

/**
 * Vault tab root. [requestedTab] lets other screens jump to a section
 * (`showVault(VaultTab)`). When pushed from another tab, [pushed] adds a back bar.
 * One lazy list for the whole screen; each section has loading, error and empty states.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultView(
    requestedTab: VaultTab? = null,
    onRequestConsumed: () -> Unit = {},
    initialTab: VaultTab = VaultTab.Holding,
    pushed: Boolean = false,
) {
    val vault = LocalVault.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
    // The compile flag short-circuits: with it off the session's wallet flags are never touched.
    val walletEnabled = BuildConfig.WALLET_ENABLED && LocalSession.current.flags.walletEnabled
    val visibleTabs = visibleVaultTabs(walletEnabled)
    val shownTab = selectedTab.orVisible(walletEnabled)
    // Saved as ids so the open checkout (and its idempotency key) survives rotation.
    var checkoutIDs by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    val checkoutItems = checkoutIDs?.let { ids -> vault.items.filter { it.id in ids } }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoval by remember { mutableStateOf<VaultItem?>(null) }
    var qrTicketID by rememberSaveable { mutableStateOf<String?>(null) }
    var userRefreshing by remember { mutableStateOf(false) }
    var showLoadKicks by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { vault.load() }
    if (walletEnabled && shownTab == VaultTab.Passes) WalletFreshness()
    LaunchedEffect(requestedTab) {
        requestedTab?.let {
            selectedTab = it
            onRequestConsumed()
        }
    }

    fun reload() {
        scope.launch { vault.load() }
    }

    fun refresh() {
        if (userRefreshing) return
        userRefreshing = true
        scope.launch {
            try {
                vault.load()
                // A load may already have been running; keep the indicator until it lands.
                snapshotFlow { vault.isLoading }.first { !it }
            } finally {
                userRefreshing = false
            }
        }
    }

    fun updateCart(action: suspend () -> Unit) = scope.launch {
        try {
            action()
        } catch (e: Exception) {
            errorMessage = e.message
        }
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        // Header badge: the user's Rave Tokens (wallet flag only); tapping it opens the TOKENS segment.
        val badge: @Composable () -> Unit = {
            if (walletEnabled) {
                val tokens = pillTokens(LocalSession.current.wallet.snapshot)
                RaveTokenBalancePill(tokens) { selectedTab = VaultTab.Wallet }
            }
        }
        if (pushed) {
            RvTopBar(onBack = { nav.pop() }, title = "Vault") { badge() }
        } else {
            TabHeader("Vault") { badge() }
        }
        val pullState = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = userRefreshing,
            onRefresh = ::refresh,
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
            indicator = {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = RvSpace.m)
                        .graphicsLayer {
                            val f = if (userRefreshing) 1f else pullState.distanceFraction.coerceIn(0f, 1f)
                            alpha = f
                            translationY = (f - 1f) * 48.dp.toPx()
                        }
                        .size(44.dp)
                        .clip(RvRadius.pill)
                        .background(Rv.Surface2)
                        .border(1.dp, Rv.Border, RvRadius.pill),
                    contentAlignment = Alignment.Center,
                ) { RvLoader(barWidth = 3.dp, height = 16.dp) }
            },
        ) {
            LazyColumn(
                state = rememberLazyListState(),
                modifier = Modifier.widthIn(max = 480.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxl),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                item(key = "segments", contentType = "segments") {
                    val counts = mapOf(
                        VaultTab.Holding to vault.count,
                        VaultTab.Passes to vault.tickets.size,
                        VaultTab.Orders to vault.orders.size,
                    )
                    SegmentedPicker(
                        options = visibleTabs.map { it.title },
                        selected = visibleTabs.indexOf(shownTab),
                        badges = visibleTabs.map { tab -> counts[tab]?.takeIf { it > 0 }?.toString() },
                    ) { selectedTab = visibleTabs[it] }
                }
                when (shownTab) {
                    VaultTab.Holding -> holdingSection(
                        items = vault.items,
                        state = sectionState(vault.items.isEmpty(), vault.itemsAreCurrent, vault.hasLoaded, vault.isLoading),
                        showingSaved = !vault.itemsAreCurrent && vault.hasLoaded && !vault.isLoading,
                        busy = vault.isBusy,
                        total = vault.goodsTotal,
                        count = vault.count,
                        onRetry = ::reload,
                        onIncrement = { updateCart { vault.increment(it) } },
                        onDecrement = { updateCart { vault.decrement(it) } },
                        onRemove = { pendingRemoval = it },
                        onCheckout = { checkoutIDs = ArrayList(vault.items.map { it.id }) },
                    )
                    VaultTab.Passes -> passesSection(
                        tickets = vault.tickets,
                        state = sectionState(vault.tickets.isEmpty(), vault.ticketsAreCurrent, vault.hasLoaded, vault.isLoading),
                        showingSaved = vault.isShowingSavedTickets && vault.hasLoaded && !vault.isLoading,
                        onRetry = ::reload,
                        onShowQr = { qrTicketID = it.id },
                        onOpenChat = { nav.push(Route.EventChat(it.event)) },
                        onPayKicks = { nav.push(Route.WalletPay) },
                        onLoadKicks = { showLoadKicks = true },
                    )
                    VaultTab.Orders -> ordersSection(
                        orders = vault.orders,
                        state = sectionState(vault.orders.isEmpty(), vault.ordersAreCurrent, vault.hasLoaded, vault.isLoading),
                        showingSaved = vault.isShowingSavedOrders && vault.hasLoaded && !vault.isLoading,
                        onRetry = ::reload,
                    )
                    VaultTab.Wallet -> item(key = "wallet", contentType = "wallet") { WalletVaultSection() }
                }
            }
        }
    }

    if (walletEnabled) {
        LoadTokensSheet(isPresented = showLoadKicks, onDismiss = { showLoadKicks = false })
    }
    RvAlert("Couldn't update Vault", errorMessage) { errorMessage = null }
    pendingRemoval?.let { item ->
        RvConfirmDialog(
            title = "Remove from Vault?",
            message = "${item.product.name}${item.size?.let { " · size $it" } ?: ""} will be taken out of your Vault.",
            confirmTitle = "REMOVE",
            onConfirm = {
                pendingRemoval = null
                updateCart { vault.remove(item) }
            },
            onDismiss = { pendingRemoval = null },
        )
    }
    qrTicketID?.let { id -> vault.tickets.firstOrNull { it.id == id } }?.let { ticket ->
        RvBottomSheet(onDismiss = { qrTicketID = null }) { TicketQrSheet(ticket) }
    }
    FullScreenCover(checkoutIDs != null, onDismiss = { checkoutIDs = null }) {
        CheckoutFlowView(
            items = checkoutItems ?: emptyList(),
            fromVault = true,
            onClose = { checkoutIDs = null },
            onOrderCompleted = { selectedTab = VaultTab.Orders },
        )
    }
}

/** What a Vault section should show when it has no rows to list. */
private enum class SectionState { Content, Loading, Error, Empty }

private fun sectionState(isEmpty: Boolean, isCurrent: Boolean, hasLoaded: Boolean, isLoading: Boolean): SectionState = when {
    !isEmpty -> SectionState.Content
    isLoading || !hasLoaded -> SectionState.Loading
    !isCurrent -> SectionState.Error
    else -> SectionState.Empty
}

private fun LazyListScope.skeletonRows(prefix: String, height: Int) {
    items(3, key = { "$prefix-skeleton-$it" }, contentType = { "skeleton" }) {
        Skeleton(Modifier.fillMaxWidth().height(height.dp), RvRadius.shapeM)
    }
}

// ───────────────────────── Holding ─────────────────────────

private fun LazyListScope.holdingSection(
    items: List<VaultItem>,
    state: SectionState,
    showingSaved: Boolean,
    busy: Boolean,
    total: Int,
    count: Int,
    onRetry: () -> Unit,
    onIncrement: (VaultItem) -> Unit,
    onDecrement: (VaultItem) -> Unit,
    onRemove: (VaultItem) -> Unit,
    onCheckout: () -> Unit,
) {
    when (state) {
        SectionState.Loading -> skeletonRows("holding", 124)
        SectionState.Error -> item(key = "holding-error") {
            RvErrorState("We couldn't load your Vault. Check your connection and try again.", onRetry)
        }
        SectionState.Empty -> item(key = "holding-empty") {
            RvEmptyState("bag", "Nothing in your vault yet", "Pieces you add from the store land here, ready for checkout.")
        }
        SectionState.Content -> {
            if (showingSaved) {
                item(key = "holding-saved") {
                    RvBanner("Couldn't refresh your Vault. Showing what we last saw.", actionTitle = "RETRY", onAction = onRetry)
                }
            }
            items(items, key = { "item-${it.id}" }, contentType = { "item" }) { item ->
                VaultItemCard(
                    item,
                    enabled = !busy,
                    onIncrement = { onIncrement(item) },
                    onDecrement = { onDecrement(item) },
                    onRemove = { onRemove(item) },
                    modifier = Modifier.animateItem(),
                )
            }
            item(key = "holding-summary", contentType = "summary") {
                SummaryCard(total, count, enabled = !busy, onCheckout = onCheckout, modifier = Modifier.animateItem())
            }
        }
    }
}

@Composable
private fun SummaryCard(total: Int, count: Int, enabled: Boolean, onCheckout: () -> Unit, modifier: Modifier = Modifier) {
    RvCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Eyebrow("Items", modifier = Modifier.weight(1f))
                Text(count.toString().padStart(2, '0'), style = RvType.mono, color = Rv.Text)
            }
            RvDivider()
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                Eyebrow("Total", color = Rv.Text, modifier = Modifier.weight(1f))
                Price(total, style = RvType.price.copy(fontSize = RvType.titleL.fontSize))
            }
            Text("Delivery details are confirmed at checkout.", style = RvType.bodyS, color = Rv.TextDim)
            RvButton("CHECKOUT", onCheckout, Modifier.padding(top = RvSpace.xs), enabled = enabled)
        }
    }
}

@Composable
private fun VaultItemCard(
    item: VaultItem,
    enabled: Boolean,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val name = item.product.name
    RvCard(modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.7f), contentPadding = PaddingValues(RvSpace.m)) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            RvImage(
                item.product.imageName,
                Modifier.width(84.dp).aspectRatio(0.8f).clip(RvRadius.shapeS).background(Rv.Surface2),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f).padding(top = RvSpace.xs), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                        Text(name, style = RvType.titleS, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        item.size?.let { Text("SIZE $it", style = RvType.monoS, color = Rv.TextMuted) }
                    }
                    CircleIconButton(
                        "trash",
                        size = 36.dp,
                        iconSize = 16.dp,
                        tint = Rv.TextMuted,
                        contentDescription = "Remove $name from Vault",
                        enabled = enabled,
                        onClick = onRemove,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Stepper(item.quantity, name, enabled, onDecrement, onIncrement)
                    Spacer(Modifier.weight(1f))
                    Price(item.total)
                }
            }
        }
    }
}

@Composable
private fun Stepper(quantity: Int, name: String, enabled: Boolean, onDecrement: () -> Unit, onIncrement: () -> Unit) {
    Row(
        Modifier.clip(RvRadius.shapeS).background(Rv.Surface0).border(1.dp, Rv.Border, RvRadius.shapeS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton(
            "minus",
            size = 32.dp,
            iconSize = 14.dp,
            background = Rv.Surface0,
            contentDescription = "Decrease quantity of $name",
            enabled = enabled && quantity > 1,
            onClick = onDecrement,
        )
        Text(
            "$quantity",
            style = RvType.mono,
            color = Rv.Text,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 24.dp).semantics { contentDescription = "Quantity $quantity" },
        )
        CircleIconButton(
            "plus",
            size = 32.dp,
            iconSize = 14.dp,
            background = Rv.Surface0,
            contentDescription = "Increase quantity of $name",
            enabled = enabled && quantity < 99,
            onClick = onIncrement,
        )
    }
}

// ───────────────────────── Passes ─────────────────────────

private fun LazyListScope.passesSection(
    tickets: List<Ticket>,
    state: SectionState,
    showingSaved: Boolean,
    onRetry: () -> Unit,
    onShowQr: (Ticket) -> Unit,
    onOpenChat: (Ticket) -> Unit,
    onPayKicks: () -> Unit,
    onLoadKicks: () -> Unit,
) {
    when (state) {
        SectionState.Loading -> skeletonRows("passes", 200)
        SectionState.Error -> item(key = "passes-error") {
            RvErrorState("We couldn't load your passes. Check your connection and try again.", onRetry)
        }
        SectionState.Empty -> item(key = "passes-empty") {
            RvEmptyState("ticket", "No passes yet", "Book a party and your entry pass shows up here with its QR code.")
        }
        SectionState.Content -> {
            if (showingSaved) {
                item(key = "passes-saved") {
                    RvBanner("Showing saved bookings. Refreshing when connected.", actionTitle = "RETRY", onAction = onRetry)
                }
            }
            items(tickets, key = { "ticket-${it.id}" }, contentType = { "ticket" }) { ticket ->
                // Null unless the wallet is visible and this pass's event is an open wallet event.
                val kicks = rememberEventKicks(ticket.event.id)
                PassStub(
                    ticket,
                    onShowQr = { onShowQr(ticket) },
                    onOpenChat = { onOpenChat(ticket) },
                    kicks = kicks,
                    onPayKicks = onPayKicks,
                    onLoadKicks = onLoadKicks,
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}

private val Ticket.entriesLabel: String get() = if (quantity == 1) "1 entry" else "$quantity entries"

/** Why a pass's QR can't be used at the door yet, or null when it's valid. */
private val Ticket.entryNote: String?
    get() = when {
        isActive -> null
        paymentStatus == "pending" -> "PAYMENT PENDING — not valid for entry yet"
        else -> "${statusLabel.uppercase()} — not valid for entry"
    }

@Composable
private fun PassStub(
    ticket: Ticket,
    onShowQr: () -> Unit,
    onOpenChat: () -> Unit,
    modifier: Modifier = Modifier,
    kicks: EventKicks? = null,
    onPayKicks: () -> Unit = {},
    onLoadKicks: () -> Unit = {},
) {
    val event = ticket.event
    val feed by PartyRepository.events.collectAsState()
    val everLoaded by PartyRepository.loaded.collectAsState()
    val cancelledIds by PartyRepository.cancelledIds.collectAsState()
    val chip = if (everLoaded && !event.isHostedRave) {
        partyChip(event, listed = feed.any { it.id == event.id }, cancelled = event.id in cancelledIds)
    } else null
    TicketStub(
        modifier,
        splitFraction = 0.62f,
        accent = if (ticket.isActive) Rv.Red else Rv.BorderStrong,
        top = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DateReadout(event)
                Spacer(Modifier.weight(1f))
                Chip(
                    ticket.statusLabel,
                    background = if (ticket.isActive) Rv.RedTint else Rv.Overlay,
                    color = if (ticket.isActive) Rv.Text else Rv.Warning,
                )
            }
            Spacer(Modifier.height(RvSpace.m))
            chip?.let {
                Chip(it, background = Rv.Overlay, color = Rv.Warning)
                Spacer(Modifier.height(RvSpace.s))
            }
            Text(
                event.name.uppercase(),
                style = RvType.displayM,
                color = Rv.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(RvSpace.xs))
            Text("${event.venue}, ${event.city}", style = RvType.bodyS, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(RvSpace.s))
            Text(
                "${ticket.tier.name} · ${ticket.entriesLabel} · ${Fmt.time(event.date)}".uppercase(),
                style = RvType.monoS,
                color = Rv.TextDim,
            )
        },
        bottom = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                    Eyebrow(if (ticket.code != null) "Code" else "Booking ref")
                    SelectionContainer {
                        Text(ticket.code ?: ticket.id.takeLast(8).uppercase(), style = RvType.mono, color = Rv.Text, maxLines = 1)
                    }
                }
                RvButton(
                    "SHOW QR",
                    onShowQr,
                    Modifier.width(132.dp),
                    variant = if (ticket.isActive) RvButtonVariant.Primary else RvButtonVariant.Secondary,
                    leadingSymbol = "qrcode",
                    height = RvSpace.touch,
                )
            }
            ticket.entryNote?.let {
                Text(it, style = RvType.monoS, color = Rv.Warning, modifier = Modifier.padding(top = RvSpace.s))
            }
            if (ticket.grantsEventChat) {
                TextAction("OPEN EVENT GROUP →", onOpenChat, modifier = Modifier.padding(top = RvSpace.xxs))
            } else if (ticket.paymentStatus == "pending") {
                Text("Event group opens after payment confirmation.", style = RvType.bodyS, color = Rv.TextDim, modifier = Modifier.padding(top = RvSpace.xxs))
            }
            kicks?.let {
                RvDivider(Modifier.padding(vertical = RvSpace.m))
                PassTokensRow(it, onPay = onPayKicks, onLoad = onLoadKicks)
            }
        },
    )
}

@Composable
private fun TicketQrSheet(ticket: Ticket) {
    val note = ticket.entryNote
    Column(
        Modifier.fillMaxWidth().padding(bottom = RvSpace.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Eyebrow("// Entry pass", color = Rv.Red)
        Text(
            ticket.event.name.uppercase(),
            style = RvType.displayM,
            color = Rv.Text,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text("${ticket.tier.name} · ${ticket.entriesLabel}".uppercase(), style = RvType.monoS, color = Rv.TextMuted)
        Box(Modifier.padding(vertical = RvSpace.s), contentAlignment = Alignment.Center) {
            QrImage(
                ticket.code ?: ticket.id,
                Modifier.alpha(if (note == null) 1f else 0.25f),
                contentDescription = if (note == null) "Entry QR code for ${ticket.event.name}" else "Entry QR code, not valid yet",
            )
            if (note != null) {
                Icon(RvIcons.of("hourglass"), null, tint = Rv.Warning, modifier = Modifier.size(40.dp))
            }
        }
        note?.let {
            Text(it, style = RvType.eyebrow, color = Rv.Warning, textAlign = TextAlign.Center)
        }
        SelectionContainer {
            Text(ticket.code ?: ticket.id, style = RvType.mono, color = Rv.TextMuted, textAlign = TextAlign.Center)
        }
        Text(Fmt.dateBadge(ticket.event.date) + " · " + Fmt.time(ticket.event.date), style = RvType.monoS, color = Rv.TextDim)
    }
}

// ───────────────────────── Orders ─────────────────────────

private fun LazyListScope.ordersSection(
    orders: List<Order>,
    state: SectionState,
    showingSaved: Boolean,
    onRetry: () -> Unit,
) {
    when (state) {
        SectionState.Loading -> skeletonRows("orders", 180)
        SectionState.Error -> item(key = "orders-error") {
            RvErrorState("We couldn't load your orders. Check your connection and try again.", onRetry)
        }
        SectionState.Empty -> item(key = "orders-empty") {
            RvEmptyState("shippingbox", "No orders yet", "Orders you place show up here with their status and delivery address.")
        }
        SectionState.Content -> {
            if (showingSaved) {
                item(key = "orders-saved") {
                    RvBanner("Showing saved orders. Refreshing when connected.", actionTitle = "RETRY", onAction = onRetry)
                }
            }
            items(orders, key = { "order-${it.id}" }, contentType = { "order" }) { order ->
                OrderCard(order, Modifier.animateItem())
            }
        }
    }
}

@Composable
private fun OrderCard(order: Order, modifier: Modifier = Modifier) {
    RvCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                    Eyebrow("Order · " + order.id.takeLast(8).uppercase(), color = Rv.Text)
                    Text(Fmt.dateTime(order.placedAt), style = RvType.monoS, color = Rv.TextDim)
                }
                Chip(
                    order.statusLabel,
                    background = if (order.paymentStatus == "pending" && !PaymentMode.TEST) Rv.Overlay else Rv.RedTint,
                    color = if (order.paymentStatus == "pending" && !PaymentMode.TEST) Rv.Warning else Rv.Text,
                )
            }
            order.items.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RvImage(item.product.imageName, Modifier.size(width = 48.dp, height = 60.dp).clip(RvRadius.shapeS).background(Rv.Surface2))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Text(item.product.name, style = RvType.titleS, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(item.size?.let { "SIZE $it" }, "QTY ${item.quantity}").joinToString(" · "),
                            style = RvType.monoS,
                            color = Rv.TextMuted,
                        )
                    }
                    Price(item.total)
                }
            }
            RvDivider()
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                Eyebrow("Total", color = Rv.Text, modifier = Modifier.weight(1f))
                Price(order.total)
            }
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Text("${order.address.name} · ${order.address.oneLine}", style = RvType.bodyS, color = Rv.TextMuted)
                Text((if (order.paidWithTokens) "Paid with Rave Tokens" else "${order.paymentLabel} preference").uppercase(), style = RvType.monoS, color = Rv.TextDim)
            }
        }
    }
}
