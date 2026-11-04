package com.ravers.app.features.vault

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.Order
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.model.VaultItem
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.CheckoutFlowView
import com.ravers.app.features.match.InlineNavBar
import kotlinx.coroutines.launch

enum class VaultTab(val title: String) { Holding("HOLDING"), Passes("PASSES"), Orders("ORDERS") }

/**
 * Vault tab root. [requestedTab] lets other screens jump to a section
 * (`\.showVaultPasses`). When pushed from another tab, [pushed] adds a back bar.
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
    var checkoutItems by androidx.compose.runtime.remember { mutableStateOf<List<VaultItem>?>(null) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { vault.load() }
    LaunchedEffect(requestedTab) {
        requestedTab?.let {
            selectedTab = it
            onRequestConsumed()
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
        if (pushed) InlineNavBar("", onBack = { nav.pop() })
        PullToRefreshBox(
            isRefreshing = false,
            onRefresh = { scope.launch { vault.load() } },
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .widthIn(max = 440.dp)
                    .verticalScroll(rememberScrollState())
                    .then(if (pushed) Modifier else Modifier.statusBarsPadding())
                    .padding(horizontal = 18.dp)
                    .padding(top = 10.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                // Header
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("VAULT", style = RvFont.system(34, FontWeight.ExtraBold), color = Color.White)
                        Text("Everything you hold with us.", style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted)
                    }
                    Row(
                        Modifier.border(1.dp, Rv.Red.copy(alpha = 0.6f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Key, null, tint = Rv.Red, modifier = Modifier.size(13.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            val style = RvFont.system(10, FontWeight.Bold, mono = true).copy(letterSpacing = 1.sp)
                            Text("PARTNER KEY", style = style, color = Rv.Red)
                            Text(if (vault.hasPartnerAccess) "ACTIVE" else "LOCKED", style = style, color = Rv.Red)
                        }
                    }
                }
                // Segmented tabs
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.05f)).padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    VaultTab.entries.forEach { tab ->
                        val selected = selectedTab == tab
                        val bg by animateColorAsState(if (selected) Rv.Red else Color.Transparent, label = "tab")
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(bg).plainClick { selectedTab = tab }.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                tab.title, style = RvFont.system(12, FontWeight.Bold).copy(letterSpacing = 0.5.sp),
                                color = if (selected) Color.White else Rv.TextMuted,
                            )
                        }
                    }
                }
                if (vault.isLoading) CircularProgressIndicator(color = Rv.Red, modifier = Modifier.size(24.dp))
                if (selectedTab == VaultTab.Orders && vault.isShowingSavedOrders) {
                    Text("Showing saved orders. Refreshing when connected.", style = RvFont.system(13), color = Rv.TextMuted)
                }
                if (selectedTab == VaultTab.Passes && vault.isShowingSavedTickets) {
                    Text("Showing saved bookings. Refreshing when connected.", style = RvFont.system(13), color = Rv.TextMuted)
                }
                vault.loadError?.let {
                    Text(it, style = RvFont.system(15), color = Rv.TextMuted)
                    Text("Retry loading Vault", color = Rv.Red, modifier = Modifier.plainClick { scope.launch { vault.load() } })
                }
                when (selectedTab) {
                    VaultTab.Holding -> if (vault.items.isEmpty()) {
                        VaultEmptyState("bag", "Nothing in your vault yet.")
                    } else {
                        Column(Modifier.alpha(if (vault.isBusy) 0.6f else 1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            vault.items.forEach { item ->
                                VaultItemCard(
                                    item, enabled = !vault.isBusy,
                                    onIncrement = { updateCart { vault.increment(item) } },
                                    onDecrement = { updateCart { vault.decrement(item) } },
                                    onRemove = { updateCart { vault.remove(item) } },
                                )
                            }
                            SummaryCard(vault.goodsTotal, enabled = !vault.isBusy) { checkoutItems = vault.items }
                        }
                    }
                    VaultTab.Passes -> if (vault.tickets.isEmpty()) {
                        VaultEmptyState(
                            "ticket",
                            when {
                                vault.isLoading -> "Loading your passes…"
                                !vault.ticketsAreCurrent -> "Couldn't load your passes. Pull down to retry."
                                else -> "No passes yet."
                            },
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            vault.tickets.forEach { TicketCard(it) { nav.push(Route.EventChat(it.event)) } }
                        }
                    }
                    VaultTab.Orders -> if (vault.orders.isEmpty()) {
                        VaultEmptyState(
                            "shippingbox",
                            when {
                                vault.isLoading -> "Loading your orders…"
                                !vault.ordersAreCurrent -> "Couldn't load your orders. Pull down to retry."
                                else -> "No orders yet."
                            },
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { vault.orders.forEach { OrderCard(it) } }
                    }
                }
            }
        }
    }

    RvAlert("Couldn't update Vault", errorMessage) { errorMessage = null }
    FullScreenCover(checkoutItems != null, onDismiss = { checkoutItems = null }) {
        CheckoutFlowView(
            items = checkoutItems ?: emptyList(),
            fromVault = true,
            onClose = { checkoutItems = null },
            onOrderCompleted = { selectedTab = VaultTab.Orders },
        )
    }
}

@Composable
private fun VaultEmptyState(icon: String, message: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 60.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(RvIcons.of(icon), null, tint = Rv.TextMuted, modifier = Modifier.size(38.dp))
        Text(message, style = RvFont.system(13, FontWeight.Medium), color = Rv.TextMuted)
    }
}

@Composable
private fun SummaryCard(total: Int, enabled: Boolean, onCheckout: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Color.White.copy(alpha = 0.08f), shape).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SummaryRow("Goods", Fmt.rupees(total))
        SummaryRow("Shipping", "Free")
        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("TOTAL", style = RvFont.system(14, FontWeight.ExtraBold), color = Color.White)
            Spacer(Modifier.weight(1f))
            Text(Fmt.rupees(total), style = RvFont.system(16, FontWeight.ExtraBold), color = Color.White)
        }
        Box(
            Modifier.padding(top = 2.dp).fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp)).background(Rv.Red).plainClick(enabled, onCheckout),
            contentAlignment = Alignment.Center,
        ) { Text("CHECKOUT", style = RvFont.system(14, FontWeight.Bold).copy(letterSpacing = 1.sp), color = Color.White) }
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Row {
        Text(label, style = RvFont.system(13, FontWeight.Medium), color = Rv.TextMuted)
        Spacer(Modifier.weight(1f))
        Text(value, style = RvFont.system(13, FontWeight.SemiBold), color = Rv.Text)
    }
}

@Composable
private fun VaultItemCard(item: VaultItem, enabled: Boolean, onIncrement: () -> Unit, onDecrement: () -> Unit, onRemove: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Color.White.copy(alpha = 0.08f), shape).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RvImage(
            item.product.imageName,
            Modifier.clip(RoundedCornerShape(14.dp))
                .background(Brush.verticalGradient(listOf(Rv.RedDeep.copy(alpha = 0.4f), Color.Black)))
                .padding(6.dp).size(width = 76.dp, height = 92.dp),
            contentScale = ContentScale.Fit,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.product.name, style = RvFont.system(14, FontWeight.Bold), color = Rv.Text, maxLines = 1)
                item.size?.let { Text("Size $it", style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted) }
                Text(Fmt.rupees(item.product.price), style = RvFont.system(13, FontWeight.Bold), color = Color.White)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val stepShape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.clip(stepShape).background(Color.White.copy(alpha = 0.05f)).border(1.dp, Color.White.copy(alpha = 0.12f), stepShape),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StepButton("minus", enabled, onDecrement)
                    Text("${item.quantity}", style = RvFont.system(14, FontWeight.Bold), color = Color.White, modifier = Modifier.widthIn(min = 28.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    StepButton("plus", enabled, onIncrement)
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.04f))
                        .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape).plainClick(enabled, onRemove),
                    contentAlignment = Alignment.Center,
                ) { Icon(RvIcons.of("trash"), "Remove", tint = Rv.TextMuted, modifier = Modifier.size(16.dp)) }
            }
        }
    }
}

@Composable
private fun StepButton(symbol: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(34.dp).plainClick(enabled, onClick), contentAlignment = Alignment.Center) {
        Icon(RvIcons.of(symbol), null, tint = Color.White, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun OrderCard(order: Order) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ORDER · " + order.id.takeLast(8).uppercase(), style = RvFont.system(11, FontWeight.Bold, mono = true), color = Rv.Text)
            Spacer(Modifier.weight(1f))
            Text(order.statusLabel.uppercase(), style = RvFont.system(10, FontWeight.ExtraBold), color = Rv.Red)
        }
        order.items.forEach { item ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                RvImage(item.product.imageName, Modifier.size(width = 54.dp, height = 64.dp), contentScale = ContentScale.Fit)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.product.name, style = RvFont.system(14, FontWeight.Bold), color = Rv.Text)
                    Text(
                        listOfNotNull(item.size?.let { "Size $it" }, "Qty ${item.quantity}").joinToString(" · "),
                        style = RvFont.system(12), color = Rv.TextMuted,
                    )
                }
                Text(Fmt.rupees(item.total), style = RvFont.system(13, FontWeight.Bold), color = Rv.Text)
            }
        }
        HorizontalDivider(color = Rv.Border)
        Text("Total " + Fmt.rupees(order.total), style = RvFont.system(14, FontWeight.Bold), color = Rv.Text)
        Text("${order.address.name} · ${order.address.oneLine}", style = RvFont.system(12), color = Rv.TextMuted)
        Text("${order.paymentLabel} · ${Fmt.dateTime(order.placedAt)}", style = RvFont.system(12), color = Rv.TextMuted)
    }
}

@Composable
private fun TicketCard(ticket: Ticket, onOpenGroup: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(RvIcons.of("ticket.fill"), null, tint = Rv.Text, modifier = Modifier.size(18.dp))
            Text(ticket.event.name, style = RvFont.system(17, FontWeight.Bold), color = Rv.Text)
        }
        Text("${ticket.tier.name} · ${ticket.quantity} entry · ${Fmt.rupees(ticket.total)}", style = RvFont.system(13), color = Rv.Text)
        Text(Fmt.dateTime(ticket.event.date), style = RvFont.system(12), color = Rv.Text)
        Text("${ticket.event.venue}, ${ticket.event.city}", style = RvFont.system(12), color = Rv.Text)
        Text(ticket.statusLabel.uppercase(), style = RvFont.system(12, FontWeight.ExtraBold), color = Rv.Red)
        ticket.paymentMethod?.let {
            Text("Payment preference: ${if (it == "card") "Card" else "UPI"}", style = RvFont.system(13), color = Rv.TextMuted)
        }
        SelectionContainer {
            Text("Booking reference: ${ticket.id}", style = RvFont.system(11, mono = true, weight = FontWeight.Normal), color = Rv.TextMuted)
        }
        val code = ticket.code
        if (ticket.isActive && code != null) {
            SelectionContainer { Text(code, style = RvFont.system(12, mono = true, weight = FontWeight.Normal), color = Rv.Text) }
        }
        if (ticket.grantsEventChat) {
            Row(Modifier.plainClick(onClick = onOpenGroup), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(RvIcons.of("bubble.left.and.bubble.right.fill"), null, tint = Rv.Red, modifier = Modifier.size(16.dp))
                Text("Open event group", style = RvFont.system(15, FontWeight.Bold), color = Rv.Red)
            }
        } else if (ticket.paymentStatus == "pending") {
            Text("Event group opens after payment confirmation.", style = RvFont.system(13), color = Rv.TextMuted)
        }
    }
}
