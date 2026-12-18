package com.ravers.app.features.vault

import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.AnimatedVisibility
import com.ravers.app.core.components.LocalTabBarInset
import com.ravers.app.features.checkout.QuantityStepper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.BuildConfig
import com.ravers.app.app.AppTab
import com.ravers.app.app.LocalAppNavigator
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.DoorTicketCell
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.Price
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RaveTokenSymbol
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvEyebrow
import com.ravers.app.core.components.SkeletonLine
import com.ravers.app.core.components.rememberCountUp
import com.ravers.app.core.components.rvEntrance
import com.ravers.app.features.checkout.tokenLoadsShown
import com.ravers.app.features.wallet.rememberReadiness
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvDoorTicket
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvIconButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.RvOrderCard
import com.ravers.app.core.components.RvPassTicketCard
import com.ravers.app.core.components.RvSegmented
import com.ravers.app.core.components.RvRootTopBar
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.ScanBoost
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.model.Order
import com.ravers.app.core.model.place
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.model.VaultItem
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.CheckoutFlowView
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.features.party.heldPassEvent
import com.ravers.app.features.wallet.RaveTokenBalancePill
import com.ravers.app.features.wallet.pillTokens
import com.ravers.app.features.wallet.EventKicks
import com.ravers.app.features.wallet.LoadTokensSheet
import com.ravers.app.features.wallet.PassTokensRow
import com.ravers.app.features.wallet.WalletFreshness
import com.ravers.app.features.wallet.WalletVaultSection
import com.ravers.app.features.wallet.rememberEventKicks
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.datetime.Clock
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.launch

/**
 * The Vault segments, in the order they show (direction 3): Passes first, then Rave Tokens, Cart,
 * Orders. Callers pick a tab by name (`showVault(VaultTab.Passes)`), never by position.
 */
enum class VaultTab(val title: String) {
    Passes("Passes"),

    /** Rave Tokens. Hidden, and never selectable, unless the wallet flag is on ([visibleVaultTabs]). */
    Wallet("Tokens"),

    Holding("Cart"),
    Orders("Orders"),
}

/** The Vault segments to show, in order: [VaultTab.Wallet] only when the wallet is enabled. */
fun visibleVaultTabs(walletEnabled: Boolean): List<VaultTab> =
    VaultTab.entries.filter { it != VaultTab.Wallet || walletEnabled }

/** A saved or requested tab that isn't visible (Wallet with the flag off) falls back to Passes. */
fun VaultTab.orVisible(walletEnabled: Boolean): VaultTab =
    if (this == VaultTab.Wallet && !walletEnabled) VaultTab.Passes else this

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
    initialTab: VaultTab = VaultTab.Passes,
    pushed: Boolean = false,
) {
    val vault = LocalVault.current
    val nav = LocalNavigator.current
    val appNav = LocalAppNavigator.current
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
    // The first blocks rise in once, on the segment the Vault opened on. Switching segments, scrolling
    // back, or coming back later shows content at once.
    var entranceDone by rememberSaveable { mutableStateOf(false) }
    val firstShownTab = remember { shownTab }
    val playEntrance = !entranceDone && shownTab == firstShownTab
    LaunchedEffect(shownTab) { if (shownTab != firstShownTab) entranceDone = true }
    LaunchedEffect(Unit) {
        delay(ENTRANCE_WINDOW_MS)
        entranceDone = true
    }

    LaunchedEffect(Unit) { vault.load() }
    val session = LocalSession.current
    LaunchedEffect(Unit) { session.confirmPendingPayments() }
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
        // Header badge: the user's Rave Tokens (wallet flag only); tapping it opens the Rave Tokens segment.
        // Hidden on Passes, where the Rave Tokens hero already shows the amount (said once per screen).
        val badge: @Composable () -> Unit = {
            if (walletEnabled && shownTab != VaultTab.Passes) {
                val tokens = pillTokens(LocalSession.current.wallet.snapshot)
                RaveTokenBalancePill(tokens) { selectedTab = VaultTab.Wallet }
            }
        }
        if (pushed) {
            RvTopBar(onBack = { nav.pop() }, title = "Vault") { badge() }
        } else {
            // Tab root (2b): "Vault" in Display L, no context line; the token pill is the only trailing control.
            RvRootTopBar(title = "Vault") { badge() }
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
            val cartBarShown = shownTab == VaultTab.Holding && vault.items.isNotEmpty() && vault.hasLoaded
            LazyColumn(
                state = rememberLazyListState(),
                modifier = Modifier.widthIn(max = 480.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxl + LocalTabBarInset.current + if (cartBarShown) CART_BAR_SPACE else 0.dp),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                item(key = "segments", contentType = "segments") {
                    val counts = mapOf(
                        VaultTab.Holding to vault.count,
                        VaultTab.Passes to vault.tickets.size,
                        VaultTab.Orders to vault.orders.size,
                    )
                    // Core segmented control: selection is Surface 3 + Bone, never red. Counts ride in the label.
                    // Four segments fit a 360 screen: a two-word label ("Rave Tokens") wraps at its space and a
                    // long word shrinks at large font sizes, so no segment is cut off.
                    // At large font sizes the counts drop out of the labels so every segment still fits.
                    val showCounts = LocalDensity.current.fontScale <= 1.3f
                    RvSegmented(
                        options = visibleTabs.map { tab ->
                            counts[tab]?.takeIf { showCounts && it > 0 }?.let { "${tab.title} $it" } ?: tab.title
                        },
                        selectedIndex = visibleTabs.indexOf(shownTab),
                        onSelect = { selectedTab = visibleTabs[it] },
                        modifier = Modifier.rvEntrance(0, play = playEntrance),
                    )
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
                        playEntrance = playEntrance,
                    )
                    VaultTab.Passes -> {
                        passesSection(
                            tickets = vault.tickets,
                            state = sectionState(vault.tickets.isEmpty(), vault.ticketsAreCurrent, vault.hasLoaded, vault.isLoading),
                            showingSaved = vault.isShowingSavedTickets && vault.hasLoaded && !vault.isLoading,
                            onRetry = ::reload,
                            onShowQr = { qrTicketID = it.id },
                            onOpenChat = { nav.push(Route.EventChat(it.event)) },
                            onPayKicks = { nav.push(Route.WalletPay) },
                            onLoadKicks = { showLoadKicks = true },
                            onFindParty = { appNav.selectTab(AppTab.Party) },
                            // The Rave Tokens hero below already pitches tokens, so the empty state doesn't.
                            mentionTokens = false,
                            playEntrance = playEntrance,
                            firstEntranceIndex = 1,
                        )
                        // Passes lead; the Rave Tokens hero comes after them (wallet on only).
                        if (walletEnabled) {
                            val hasPass = vault.tickets.isNotEmpty()
                            item(key = "tokens-hero", contentType = "tokens-hero") {
                                RaveTokensHeroCard(
                                    hasPass = hasPass,
                                    onPay = { nav.push(Route.WalletPay) },
                                    onLoad = { showLoadKicks = true },
                                    playEntrance = playEntrance,
                                    modifier = Modifier.rvEntrance(1 + vault.tickets.size.coerceAtLeast(1), play = playEntrance),
                                )
                            }
                        }
                    }
                    VaultTab.Orders -> ordersSection(
                        orders = vault.orders,
                        state = sectionState(vault.orders.isEmpty(), vault.ordersAreCurrent, vault.hasLoaded, vault.isLoading),
                        showingSaved = vault.isShowingSavedOrders && vault.hasLoaded && !vault.isLoading,
                        onRetry = ::reload,
                        playEntrance = playEntrance,
                    )
                    VaultTab.Wallet -> item(key = "wallet", contentType = "wallet") {
                        WalletVaultSection(Modifier.rvEntrance(1, play = playEntrance))
                    }
                }
            }
            // Cart total pinned above the tab bar, so Checkout is always one tap away however
            // long the cart is. It slides up when the cart has items and hides on other tabs.
            androidx.compose.animation.AnimatedVisibility(
                visible = cartBarShown,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = 480.dp),
            ) {
                CartTotalBar(
                    total = vault.goodsTotal,
                    count = vault.count,
                    enabled = !vault.isBusy,
                    onCheckout = { checkoutIDs = ArrayList(vault.items.map { it.id }) },
                    modifier = Modifier.padding(bottom = LocalTabBarInset.current),
                )
            }
        }
    }

    if (walletEnabled) {
        LoadTokensSheet(isPresented = showLoadKicks, onDismiss = { showLoadKicks = false })
    }
    RvAlert("Couldn't update your cart", errorMessage) { errorMessage = null }
    pendingRemoval?.let { item ->
        RvConfirmDialog(
            title = "Remove from cart?",
            message = "${item.product.name}${item.size?.let { " · size $it" } ?: ""} will be taken out of your cart.",
            confirmTitle = "Remove",
            onConfirm = {
                pendingRemoval = null
                updateCart { vault.remove(item) }
            },
            onDismiss = { pendingRemoval = null },
        )
    }
    // Full-screen door pass: swipe between passes; closes if the open pass leaves the list.
    val openPassID = qrTicketID?.takeIf { id -> vault.tickets.any { it.id == id } }
    FullScreenCover(openPassID != null, onDismiss = { qrTicketID = null }) {
        DoorPassScreen(
            tickets = vault.tickets,
            initialID = openPassID ?: "",
            onPageChange = { qrTicketID = it },
            onClose = { qrTicketID = null },
        )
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

/** How long after the Vault opens its first blocks may still rise in; later rows show at once. */
private const val ENTRANCE_WINDOW_MS = 1_500L

/** What a Vault section should show when it has no rows to list. */
private enum class SectionState { Content, Loading, Error, Empty }

private fun sectionState(isEmpty: Boolean, isCurrent: Boolean, hasLoaded: Boolean, isLoading: Boolean): SectionState = when {
    !isEmpty -> SectionState.Content
    isLoading || !hasLoaded -> SectionState.Loading
    !isCurrent -> SectionState.Error
    else -> SectionState.Empty
}

/** Skeleton rows in the shape of the loaded card for the section. */
private fun LazyListScope.skeletonRows(prefix: String, height: Dp, shape: Shape) {
    items(3, key = { "$prefix-skeleton-$it" }, contentType = { "skeleton" }) {
        Skeleton(Modifier.fillMaxWidth().height(height), shape)
    }
}

// ───────────────────────── Cart (Holding) ─────────────────────────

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
    playEntrance: Boolean = false,
) {
    when (state) {
        SectionState.Loading -> skeletonRows("holding", 130.dp, RvRadius.shapeCard)
        SectionState.Error -> item(key = "holding-error") {
            RvErrorState("Check your connection and try again.", onRetry, title = "Couldn't load your cart", inset = 0.dp)
        }
        SectionState.Empty -> item(key = "holding-empty") {
            RvEmptyState(
                "bag",
                "Nothing in your cart yet",
                "Pieces you add from the store land here, ready for checkout.",
                Modifier.rvEntrance(1, play = playEntrance),
                inset = 0.dp,
            )
        }
        SectionState.Content -> {
            if (showingSaved) {
                item(key = "holding-saved") {
                    RvBanner("Couldn't refresh your cart. Showing what we last saw.", actionTitle = "Retry", onAction = onRetry)
                }
            }
            itemsIndexed(items, key = { _, it -> "item-${it.id}" }, contentType = { _, _ -> "item" }) { i, item ->
                VaultItemCard(
                    item,
                    enabled = !busy,
                    onIncrement = { onIncrement(item) },
                    onDecrement = { onDecrement(item) },
                    onRemove = { onRemove(item) },
                    modifier = Modifier.animateItem().rvEntrance(1 + i, play = playEntrance),
                )
            }
            item(key = "holding-note", contentType = "note") {
                Text(
                    "Delivery details are confirmed at checkout.",
                    style = RvType.labelRegular,
                    color = Rv.TextDim,
                    modifier = Modifier.animateItem().padding(horizontal = RvSpace.xs),
                )
            }
        }
    }
}

private val CART_BAR_SPACE = 96.dp

/** Pinned cart total: item count and total on the left, Checkout on the right (stacked at large font). */
@Composable
private fun CartTotalBar(total: Int, count: Int, enabled: Boolean, onCheckout: () -> Unit, modifier: Modifier = Modifier) {
    val large = LocalDensity.current.fontScale > 1.3f
    val totalBlock: @Composable () -> Unit = {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(if (count == 1) "Total, 1 item" else "Total, $count items", style = RvType.label, color = Rv.TextMuted)
            Price(total)
        }
    }
    val button: @Composable (Modifier) -> Unit = { m ->
        RvButton(
            "Checkout",
            onCheckout,
            m,
            enabled = enabled,
            disabledReason = if (enabled) null else "Wait a moment, your cart is updating",
        )
    }
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = RvSpace.gutter, vertical = RvSpace.s)
            .clip(RvRadius.shapeCard)
            .background(Rv.Surface1)
            .border(1.dp, Rv.Border, RvRadius.shapeCard)
            .padding(RvSpace.m),
    ) {
        if (large) {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) { totalBlock(); button(Modifier.fillMaxWidth()) }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                Box(Modifier.weight(1f)) { totalBlock() }
                button(Modifier.weight(1.2f))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VaultItemCard(
    item: VaultItem,
    enabled: Boolean,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val name = Fmt.displayName(item.product.name)
    // Outlined 2b card (Base, Hairline 12 ring, radius 24, 20 padding).
    RvCard(modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.7f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            RvImage(
                item.product.imageName,
                Modifier.width(72.dp).aspectRatio(0.8f).clip(RvRadius.shapeThumb).background(Rv.Surface),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f).padding(top = RvSpace.xs), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Text(name, style = RvType.bodyStrong, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        item.size?.let { Text("Size $it", style = RvType.label, color = Rv.TextMuted) }
                    }
                    RvIconButton(
                        "trash",
                        contentDescription = "Remove $name from cart",
                        onClick = onRemove,
                        tint = Rv.TextMuted,
                        iconSize = 18.dp,
                        enabled = enabled,
                    )
                }
                // Stepper start, price end; at large font sizes the price wraps under the stepper.
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
                ) {
                    QuantityStepper(item.quantity, name, enabled, max = 99, onDecrement = onDecrement, onIncrement = onIncrement)
                    // The stepper is the taller item (48 touch), so the price centres on it.
                    Price(item.total, Modifier.align(Alignment.CenterVertically))
                }
            }
        }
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
    onFindParty: () -> Unit,
    mentionTokens: Boolean = false,
    playEntrance: Boolean = false,
    firstEntranceIndex: Int = 1,
) {
    when (state) {
        SectionState.Loading -> skeletonRows("passes", 132.dp, RvRadius.ticketS)
        SectionState.Error -> item(key = "passes-error") {
            RvErrorState("Check your connection and try again.", onRetry, title = "Couldn't load your passes", inset = 0.dp)
        }
        SectionState.Empty -> item(key = "passes-empty") {
            PassesEmptyState(onFindParty, mentionTokens = mentionTokens, modifier = Modifier.rvEntrance(firstEntranceIndex, play = playEntrance))
        }
        SectionState.Content -> {
            if (showingSaved) {
                item(key = "passes-saved") {
                    RvBanner("Showing saved bookings. Refreshing when connected.", actionTitle = "Retry", onAction = onRetry)
                }
            }
            itemsIndexed(tickets, key = { _, it -> "ticket-${it.id}" }, contentType = { _, _ -> "ticket" }) { i, ticket ->
                // Null unless the wallet is visible and this pass's event is an open wallet event.
                val kicks = rememberEventKicks(ticket.event.id)
                PassStub(
                    ticket,
                    onShowQr = { onShowQr(ticket) },
                    onOpenChat = { onOpenChat(ticket) },
                    kicks = kicks,
                    onPayKicks = onPayKicks,
                    onLoadKicks = onLoadKicks,
                    modifier = Modifier.animateItem().rvEntrance(firstEntranceIndex + i, play = playEntrance),
                )
            }
        }
    }
}

/**
 * No passes: where they come from and what a pass does here (one QR lets the whole crew in; with the
 * wallet on, Rave Tokens pay at the bar). "Find a party" switches to the Party tab. Laid out like
 * [RvEmptyState] (Display M title, Label Muted body, small Secondary action), so it reads the same.
 */
@Composable
internal fun PassesEmptyState(onFindParty: () -> Unit, modifier: Modifier = Modifier, mentionTokens: Boolean = false) {
    // The Vault list already insets its items by the gutter, so no side padding here.
    Column(
        modifier.fillMaxWidth().padding(vertical = RvSpace.xl),
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Text("No Passes Yet", style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
        Text(
            "When you book a night, its pass lands here and works offline.",
            style = RvType.labelRegular.copy(lineHeight = 21.sp),
            color = Rv.TextMuted,
            modifier = Modifier.widthIn(max = 300.dp),
        )
        Column(
            Modifier.padding(top = RvSpace.xs),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            PassPromiseLine(
                icon = { Icon(RvIcons.Qr, null, tint = Rv.Text, modifier = Modifier.size(20.dp)) },
                title = "One QR for your whole crew",
                body = "Book for your friends and one scan at the door lets you all in.",
            )
            if (mentionTokens) {
                PassPromiseLine(
                    icon = { RaveTokenSymbol(20.dp) },
                    title = "Pay at the bar with Rave Tokens",
                    body = "Load once and pay at every RAVERS.IN party, even offline.",
                )
            }
        }
        RvButton(
            "Find a party",
            onFindParty,
            Modifier.padding(top = RvSpace.xs),
            RvButtonVariant.Primary,
            size = RvButtonSize.Regular,
            fillWidth = true,
        )
    }
}

/** One line of the passes empty state: a 40 ring holding [icon], a Label 600 [title] and a Label Muted [body]. Read as one item. */
@Composable
private fun PassPromiseLine(icon: @Composable () -> Unit, title: String, body: String) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(40.dp).border(1.dp, Rv.Hairline12, CircleShape), contentAlignment = Alignment.Center) { icon() }
        Column(Modifier.weight(1f).padding(top = RvSpace.xxs), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(title, style = RvType.labelStrong, color = Rv.Text)
            Text(body, style = RvType.labelRegular, color = Rv.TextMuted)
        }
    }
}

// ───────────────────────── Rave Tokens hero ─────────────────────────

/**
 * The Rave Tokens hero at the top of Passes (wallet on only): what's left, read from the wallet store.
 * Unknown (nothing loaded yet) shows a skeleton line, never 0. Load hides while the server has token
 * loads switched off, and is disabled while the wallet is blocked.
 */
@Composable
private fun RaveTokensHeroCard(hasPass: Boolean, onPay: () -> Unit, onLoad: () -> Unit, playEntrance: Boolean, modifier: Modifier = Modifier) {
    val session = LocalSession.current
    val store = session.wallet
    val scope = rememberCoroutineScope()
    // Re-evaluated at the next lot expiry, so an expired lot stops counting while the screen is open.
    val readiness = rememberReadiness()
    val known = store.snapshot != null
    RaveTokensHero(
        tokensLeft = if (known) readiness.available else null,
        failed = !known && !store.isLoading && store.loadError != null,
        loadShown = tokenLoadsShown(session.gatewayConfig),
        loadEnabled = !readiness.frozen,
        countUp = playEntrance,
        hasPass = hasPass,
        onPay = onPay,
        onLoad = onLoad,
        onRetry = { if (!store.isLoading) scope.launch { store.refresh() } },
        modifier = modifier,
    )
}

/**
 * The hero itself, stateless (previews use it directly). Outlined card, hero padding: red-dot
 * "Rave Tokens" eyebrow, the amount left in Display XL (counts up on first show; TalkBack reads the
 * real amount) with "tokens left" beside it, one Label Muted line, then "Pay at the bar" and "Load".
 * With no tokens left, Pay is disabled ("Load tokens first") and Load is the red action. With no pass
 * yet, both buttons are Outline, so the empty state's "Find a party" is the one red button.
 */
@Composable
internal fun RaveTokensHero(
    tokensLeft: Long?,
    onPay: () -> Unit,
    onLoad: () -> Unit,
    modifier: Modifier = Modifier,
    failed: Boolean = false,
    loadShown: Boolean = true,
    loadEnabled: Boolean = true,
    countUp: Boolean = false,
    hasPass: Boolean = true,
    onRetry: (() -> Unit)? = null,
) {
    RvCard(modifier.fillMaxWidth(), padding = RvSpace.cardHero) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            RvEyebrow(RaveTokens.NAME)
            when {
                tokensLeft != null -> TokensLeftLine(tokensLeft, countUp)
                failed -> Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    Text(
                        "Couldn't check your tokens right now.",
                        style = RvType.bodyStrong,
                        color = Rv.Text,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (onRetry != null) {
                        RvButton(
                            "Try again",
                            onRetry,
                            variant = RvButtonVariant.Outline,
                            size = RvButtonSize.Small,
                            fillWidth = false,
                            contentDescription = "Try checking your Rave Tokens again",
                        )
                    }
                }
                // Loading: a line the height of the amount, never a 0.
                else -> SkeletonLine(
                    Modifier.fillMaxWidth(0.6f).semantics { contentDescription = "Loading your Rave Tokens" },
                    height = 44.dp,
                )
            }
            Text("Works at every RAVERS.IN party.", style = RvType.label, color = Rv.TextMuted)
            val zero = tokensLeft == 0L
            val empty = zero && loadShown && loadEnabled
            val pay: @Composable (Modifier) -> Unit = { m ->
                RvButton(
                    "Pay at the bar",
                    onPay,
                    m,
                    variant = if (empty || !hasPass) RvButtonVariant.Outline else RvButtonVariant.Primary,
                    enabled = !zero,
                    disabledReason = if (zero) "Load tokens first" else null,
                )
            }
            val load: @Composable (Modifier) -> Unit = { m ->
                RvButton(
                    "Load",
                    onLoad,
                    m,
                    variant = if (empty && hasPass) RvButtonVariant.Primary else RvButtonVariant.Outline,
                    enabled = loadEnabled,
                    contentDescription = "Load Rave Tokens",
                )
            }
            // Side by side (Pay wider); stacked once the font is enlarged, so neither label is cut on a 360 screen.
            if (LocalDensity.current.fontScale > 1.15f || !loadShown) {
                Column(Modifier.padding(top = RvSpace.xs), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    pay(Modifier.fillMaxWidth())
                    if (loadShown) load(Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(top = RvSpace.xs), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    pay(Modifier.weight(1.5f))
                    load(Modifier.weight(1f))
                }
            }
        }
    }
}

/** "1,240 tokens left": the number in Display XL (Display L at large font sizes), the words in Label Muted. */
@Composable
private fun TokensLeftLine(tokensLeft: Long, countUp: Boolean) {
    // Decided once, so a later change of the entrance flag never jumps a count that is running.
    val animate = remember { countUp }
    val shown = if (animate) rememberCountUp(tokensLeft) else tokensLeft
    val large = LocalDensity.current.fontScale > 1.3f
    val numberStyle = (if (large) RvType.displayL else RvType.displayXL).copy(fontFeatureSettings = "tnum")
    val words = "${RaveTokens.unit(tokensLeft)} left"
    val spoken = Modifier.clearAndSetSemantics {
        // The real amount, never the counting one.
        contentDescription = "${RaveTokens.label(tokensLeft)} left"
        heading()
    }
    if (large) {
        // Large fonts: the words go under the number so the number keeps one line.
        Column(spoken, verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(RaveTokens.number(shown), style = numberStyle, color = Rv.Text, maxLines = 1)
            Text(words, style = RvType.label, color = Rv.TextMuted)
        }
    } else {
        Row(spoken, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Text(RaveTokens.number(shown), style = numberStyle, color = Rv.Text, maxLines = 1, modifier = Modifier.alignByBaseline())
            Text(words, style = RvType.label, color = Rv.TextMuted, maxLines = 1, modifier = Modifier.alignByBaseline())
        }
    }
}

/** Why a pass's QR can't be used at the door yet, or null when it's valid. */
private val Ticket.entryNote: String?
    get() = when {
        isActive -> null
        paymentStatus == "pending" -> "Payment pending. Not valid for entry yet"
        status == "Used" -> "Checked in. This pass has been used at the door"
        else -> "$statusLabel. Not valid for entry"
    }

/** The code the door scans (unchanged). */
private val Ticket.passID: String get() = code ?: id

/** The one pass id shown in mono: the booking code, else the short booking ref (never the raw UUID). */
private val Ticket.passRef: String get() = code ?: id.takeLast(8).uppercase()

/** "Sat 28 Nov" */
private fun shortDate(ticket: Ticket) = Fmt.pattern(ticket.event.date, "EEE d MMM")

/** "9 PM" (or "9:30 PM"): the time half of [Fmt.partyDate], so the door pass matches the card. */
private fun doorsTime(ticket: Ticket) = Fmt.partyDate(ticket.event.date).substringAfterLast(" · ")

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
    val feedState by PartyRepository.state.collectAsState()
    // The party's current copy while it is in the app's list; otherwise the snapshot saved on the ticket.
    val event = heldPassEvent(ticket, feedState.all)
    val chip = feedState.chipFor(event)
    // A valid pass for a night that's over says so in words (the QR stays reachable).
    val ended = ticket.isActive && event.date + 8.hours <= Clock.System.now()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        RvPassTicketCard(
            // "Sat 28 Nov · 9 PM · Warehouse 7, Peenya": the city only when the venue doesn't already name it.
            dateLabel = "${Fmt.partyDate(event.date)} · ${event.place()}",
            title = Fmt.displayName(event.name),
            detail = "${ticket.tier.name} · admits ${ticket.quantity}",
            // The QR column only appears on passes that are valid at the door.
            qrContent = if (ticket.isActive) ticket.passID else null,
            statusLabel = listOfNotNull(chip, ticket.entryNote, if (ended) "Ended" else null).joinToString(" · ").ifEmpty { null },
            onClick = onShowQr,
            onClickLabel = "Show pass QR",
        )
        if (ticket.grantsEventChat) {
            TextAction("Open event group", onOpenChat, trailingSymbol = "rv.chevron.right")
        } else if (ticket.paymentStatus == "pending") {
            Text("Event group opens after payment confirmation.", style = RvType.labelRegular, color = Rv.TextDim)
        }
        kicks?.let {
            PassTokensRow(it, onPay = onPayKicks, onLoad = onLoadKicks)
        }
    }
}

// ───────────────────────── Door pass (full screen) ─────────────────────────

/**
 * Full-screen door pass (doorqr.png): Close left, "Pass 1 of 2" + dots right, then the bone
 * [RvDoorTicket]. Swipe between passes. [ScanBoost] keeps brightness at max and the screen on
 * while open; everything is drawn from the stored pass, so it works offline.
 */
@Composable
private fun DoorPassScreen(
    tickets: List<Ticket>,
    initialID: String,
    onPageChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    ScanBoost()
    val start = remember { tickets.indexOfFirst { it.id == initialID }.coerceAtLeast(0) }
    val pager = rememberPagerState(initialPage = start) { tickets.size }
    val latestTickets by rememberUpdatedState(tickets)
    val latestOnPageChange by rememberUpdatedState(onPageChange)
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { page ->
            latestTickets.getOrNull(page)?.let { latestOnPageChange(it.id) }
        }
    }
    Column(Modifier.fillMaxSize().background(Rv.Background).systemBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = RvSpace.xs, end = RvSpace.gutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RvIconButton("rv.close", contentDescription = "Close pass", onClick = onClose)
            Spacer(Modifier.weight(1f))
            if (tickets.isNotEmpty()) {
                Text(
                    "Pass ${pager.currentPage + 1} of ${tickets.size}",
                    style = RvType.label,
                    color = Rv.TextMuted,
                )
                if (tickets.size > 1) {
                    Spacer(Modifier.width(RvSpace.s))
                    PagerDots(count = tickets.size, selected = pager.currentPage)
                }
            }
        }
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            key = { tickets.getOrNull(it)?.id ?: it.toString() },
        ) { page ->
            tickets.getOrNull(page)?.let { DoorPassPage(it) }
        }
    }
}

/** 6dp page dots (Bone current, bone 30% others). Decorative: the "Pass 1 of 2" text carries the meaning. */
@Composable
private fun PagerDots(count: Int, selected: Int) {
    Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
        repeat(count.coerceAtMost(8)) { i ->
            Box(
                Modifier
                    .size(6.dp)
                    .clip(RvRadius.pill)
                    .background(if (i == selected) Rv.Bone else Rv.Bone.copy(alpha = 0.3f)),
            )
        }
    }
}

@Composable
private fun DoorPassPage(ticket: Ticket) {
    val event = ticket.event
    val note = ticket.entryNote
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = RvSpace.xl, end = RvSpace.xl, top = RvSpace.l, bottom = RvSpace.xl),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        RvDoorTicket(
            title = Fmt.displayName(event.name),
            meta = "${shortDate(ticket)} · Doors ${doorsTime(ticket)} · ${event.venue}",
            qrContent = ticket.passID,
            cells = listOf(
                DoorTicketCell("Admits", ticket.quantity.toString(), display = true),
                DoorTicketCell("Tier", ticket.tier.name),
                DoorTicketCell("Entry", if (note == null) "Valid" else ticket.statusLabel),
            ),
            // A pass that isn't valid yet is dimmed and says why in words below.
            modifier = Modifier.alpha(if (note == null) 1f else 0.5f),
            qrContentDescription = if (note == null) "Entry QR code for ${event.name}" else "Entry QR code for ${event.name}, not valid for entry yet",
        )
        note?.let {
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
            ) {
                Icon(RvIcons.Warning, null, tint = Rv.Warning, modifier = Modifier.size(20.dp))
                Text(it, style = RvType.labelStrong, color = Rv.Text)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            DoorChip(RvIcons.Brightness, "Brightness at max")
            DoorChip(RvIcons.Done, "Works offline")
        }
        SelectionContainer {
            Text(
                buildAnnotatedString {
                    if (note == null) {
                        append("Show this at the door. ")
                        append(if (ticket.quantity == 1) "It scans once and lets you in. " else "It scans once and lets all ${ticket.quantity} of you in. ")
                    }
                    append("Pass ID ")
                    withStyle(RvType.code.toSpanStyle().copy(color = Rv.Text)) { append(ticket.passRef) }
                },
                style = RvType.label,
                color = Rv.TextMuted,
            )
        }
    }
}

/** Status chip under the door ticket: 36 tall, Surface 2, 16 icon, Label Muted. */
@Composable
private fun DoorChip(icon: ImageVector, text: String) {
    Row(
        Modifier
            .height(36.dp)
            .clip(RvRadius.pill)
            .background(Rv.Surface)
            .padding(horizontal = RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
        Text(text, style = RvType.label, color = Rv.TextMuted, maxLines = 1)
    }
}

// ───────────────────────── Orders ─────────────────────────

private fun LazyListScope.ordersSection(
    orders: List<Order>,
    state: SectionState,
    showingSaved: Boolean,
    onRetry: () -> Unit,
    playEntrance: Boolean = false,
) {
    when (state) {
        SectionState.Loading -> skeletonRows("orders", 138.dp, RvRadius.shapeCard)
        SectionState.Error -> item(key = "orders-error") {
            RvErrorState("Check your connection and try again.", onRetry, title = "Couldn't load your orders", inset = 0.dp)
        }
        SectionState.Empty -> item(key = "orders-empty") {
            RvEmptyState(
                "shippingbox",
                "No orders yet",
                "Orders you place show up here with their status and delivery address.",
                Modifier.rvEntrance(1, play = playEntrance),
                inset = 0.dp,
            )
        }
        SectionState.Content -> {
            if (showingSaved) {
                item(key = "orders-saved") {
                    RvBanner("Showing saved orders. Refreshing when connected.", actionTitle = "Retry", onAction = onRetry)
                }
            }
            itemsIndexed(orders, key = { _, it -> "order-${it.id}" }, contentType = { _, _ -> "order" }) { i, order ->
                OrderCard(order, Modifier.animateItem().rvEntrance(1 + i, play = playEntrance))
            }
        }
    }
}

/** "Bassline Tech Hoodie · L" (+ " ×2" when more than one). */
private fun itemLine(item: VaultItem): String =
    listOfNotNull(item.product.name, item.size).joinToString(" · ") + if (item.quantity > 1) " ×${item.quantity}" else ""

/** Packed · Shipped · Delivered progress; null when the order has no delivery progress to show. */
private val Order.stepsDone: Int?
    get() = when {
        paymentStatus == "pending" || status.equals("Cancelled", ignoreCase = true) -> null
        else -> when (status.lowercase()) {
            "packed" -> 1
            "shipped", "on the way", "out for delivery" -> 2
            "delivered" -> 3
            else -> 0
        }
    }

@Composable
private fun OrderCard(order: Order, modifier: Modifier = Modifier) {
    val first = order.items.firstOrNull()
    val more = order.items.drop(1)
    RvOrderCard(
        title = first?.let(::itemLine) ?: "Order",
        status = "${order.statusLabel} · ${Fmt.date(order.placedAt)}",
        orderId = "Order ${order.id.takeLast(8).uppercase()}",
        imageName = first?.product?.imageName,
        stepsDone = order.stepsDone,
        modifier = modifier,
        trailing = { Price(order.total) },
    ) {
        if (more.isNotEmpty()) {
            Text("Also in this order: " + more.joinToString(", ", transform = ::itemLine), style = RvType.labelRegular, color = Rv.TextMuted)
        }
        Text("${order.address.name} · ${order.address.oneLine}", style = RvType.labelRegular, color = Rv.TextDim)
        Text(
            when {
                order.paidWithTokens -> "Paid with Rave Tokens"
                order.isPaid -> "Paid · ${order.paymentLabel}"
                else -> "Paying by ${order.paymentLabel}"
            },
            style = RvType.caption,
            color = Rv.TextDim,
        )
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Cart total bar", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = 0xFF000000)
@Composable
private fun PreviewCartTotalBar() {
    com.ravers.app.core.theme.RaversTheme {
        Column(Modifier.fillMaxSize().background(Rv.Background), verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
            com.ravers.app.core.components.RvPartyCard(
                title = Fmt.displayName("VOID FREQUENCY"),
                venue = "Warehouse 7, Bengaluru",
                dateLabel = "Sat 28 Nov",
                imageName = null,
                modifier = Modifier.padding(horizontal = RvSpace.gutter),
                fromPrice = 799,
            )
            Box(Modifier.weight(1f))
            CartTotalBar(total = 7497, count = 3, enabled = true, onCheckout = {})
            CartTotalBar(total = 1999, count = 1, enabled = false, onCheckout = {})
        }
    }
}
