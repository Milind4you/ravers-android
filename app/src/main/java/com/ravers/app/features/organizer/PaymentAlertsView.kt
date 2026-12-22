package com.ravers.app.features.organizer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvFeatureRow
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvMenuCard
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.PaymentAlert
import com.ravers.app.features.wallet.walletVisible
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant

/*
 * Payment alerts (super admins): payments something went wrong with (`payment_alerts`). What needs a person comes
 * first; refunds the server sends by itself and payments somebody sorted sit below. Nothing here sends money.
 * Marking a payment as sorted takes it off the first list, and for a refund that Cashfree refused it also stops the
 * server from asking again, so a buyer who was paid back another way isn't paid twice. Undo has it ask again.
 */

/** How often the list refreshes while the screen is resumed (the server looks at payments every 5 minutes). */
private const val ALERTS_POLL_MS = 30_000L

/** What an entry says: [title], [what] happened and [todo], the next step for the person reading it. */
data class AlertCopy(val title: String, val what: String, val todo: String)

fun alertCopy(a: PaymentAlert): AlertCopy {
    val sendBack = "Send it back in the Cashfree dashboard."
    return when (a.kind) {
        "gateway_refund_failed" -> if (a.refund == "cancelled") {
            AlertCopy("Refund stopped", "This payment bought nothing. Cashfree began to send it back, then stopped.", sendBack)
        } else {
            val server = if (a.retrying) "the server keeps trying" else "the server has stopped trying"
            AlertCopy("Refund refused", "This payment bought nothing. Cashfree refused to send it back, and $server.", sendBack)
        }
        "gateway_payment_unapplied" -> AlertCopy(
            "Check this payment",
            if (a.bought == "ticket") "It came in for a pass that was already marked as paid."
            else "It came in for an order that was already marked as paid or shipped.",
            "If it's an extra payment, send it back in the Cashfree dashboard.",
        )
        "gateway_amount_mismatch" -> AlertCopy(
            "Wrong amount paid",
            "${alertAmount(a)} came in, but the price is ${Fmt.rupees(a.amount)}. Nothing was confirmed.",
            sendBack,
        )
        "gateway_duplicate_payment", "topup_duplicate_payment" -> AlertCopy(
            "Paid twice",
            when (a.bought) {
                "ticket" -> "This pass was"
                "topup" -> "These Rave Tokens were"
                else -> "This order was"
            } + " already paid when a second payment came in.",
            "Send the extra payment back in the Cashfree dashboard.",
        )
        "gateway_payment_reused", "topup_payment_reused" -> AlertCopy(
            "One payment, two orders",
            "Cashfree reported the same payment for two orders. It only counted for the first one.",
            "Check this order in the Cashfree dashboard.",
        )
        "gateway_topup_refused" -> AlertCopy(
            "Tokens not added",
            "The payment came in, but the Rave Tokens could not be added.",
            "If the buyer got no tokens for it, send it back in the Cashfree dashboard.",
        )
        else -> AlertCopy("Check this payment", "Something went wrong with it.", "Look it up in the Cashfree dashboard.")
    }
}

/** The money that came in: "₹998", "₹400.50" or, in another currency, "12.50 USD". */
fun alertAmount(a: PaymentAlert): String {
    val paid = a.paidAmount ?: return Fmt.rupees(a.amount)
    val cents = Math.round(paid * 100)
    val rest = (cents % 100).toString().padStart(2, '0')
    return if (a.currency == null || a.currency == "INR") {
        Fmt.rupees(cents / 100) + if (rest == "00") "" else ".$rest"
    } else {
        "${cents / 100}.$rest ${a.currency}"
    }
}

/** "GA ×2, Sunset Party", "Shop order: Tech Hoodie L, Cap" or "Rave Tokens". A deleted pass or order has no lines. */
fun alertBought(a: PaymentAlert): String {
    val lines = a.items.orEmpty().joinToString(", ") { i ->
        listOfNotNull(Fmt.displayName(i.name ?: "Item"), i.size).joinToString(" ") + if (i.quantity > 1) " ×${i.quantity}" else ""
    }
    return when (a.bought) {
        "ticket" -> listOfNotNull(lines.ifEmpty { "Party pass" }, a.party?.let(Fmt::displayName)).joinToString(", ")
        "order" -> if (lines.isEmpty()) "Shop order" else "Shop order: $lines"
        "topup" -> "Rave Tokens"
        else -> lines.ifEmpty { "Payment" }
    }
}

private fun instantOf(at: String?): Instant? = at?.let { runCatching { Instant.parse(it) }.getOrNull() }

/** "20 Dec, 9:42 PM", or null when the server's time can't be read. */
fun alertTime(at: String?): String? = instantOf(at)?.let { Fmt.pattern(it, "d MMM, h:mm a") }

/** "3f2a91c4…b07e": long order numbers show both ends; Copy gives the whole one. */
fun shortOrderNumber(id: String): String = if (id.length > 16) "${id.take(8)}…${id.takeLast(4)}" else id

/** The title of an entry that needs nobody: what became of the money, or the problem somebody sorted. */
fun closedTitle(a: PaymentAlert): String = when (a.state) {
    "on_its_way" -> "On its way back"
    "returned" -> "Sent back to the bank"
    else -> alertCopy(a).title
}

/** "Automatic, 19 Dec" or "Marked as sorted, 18 Dec". */
fun closedLine(a: PaymentAlert): String {
    val day = instantOf(a.closedAt)?.let { Fmt.pattern(it, "d MMM") }
    return when (a.state) {
        "on_its_way" -> "Automatic, nothing to do"
        "returned" -> listOfNotNull("Automatic", day).joinToString(", ")
        else -> listOfNotNull("Marked as sorted", day).joinToString(", ")
    }
}

/** The line on the Organizer card. The last list still counts when a refresh fails. */
fun alertsCardLine(alerts: List<PaymentAlert>?, error: String?): String {
    if (alerts == null) return if (error == null) "Checking payments" else "Couldn't load. Tap to try again."
    return when (val n = alerts.count { it.needsYou }) {
        0 -> "Nothing needs you"
        1 -> "1 payment needs you"
        else -> "$n payments need you"
    }
}

/** Ask first: marking this one stops the server from sending the money back, and undoing that starts it again. */
fun asksFirst(a: PaymentAlert): Boolean = a.refund == "refused"

/** What that question says about the automatic refund. */
fun askMessage(a: PaymentAlert): String = when {
    !a.needsYou -> "Cashfree gets asked again within 5 minutes. If the buyer already has the money, they would be paid twice."
    a.retrying -> "Marking it as sorted stops the automatic refund, so the buyer isn't paid twice."
    else -> "The server has stopped trying to send it back."
}

/** The super admin's card on the Organizer screen: how many payments need a person. */
@Composable
internal fun PaymentAlertsCard(alerts: List<PaymentAlert>?, error: String?, onClick: () -> Unit) {
    RvFeatureRow(
        icon = if (alerts.orEmpty().any { it.needsYou }) RvIcons.Warning else RvIcons.of("creditcard"),
        title = "Payment alerts",
        body = alertsCardLine(alerts, error),
        onClick = onClick,
    )
}

/** Route.OrganizerAlerts. The server lets only super admins see and change the list. */
@Composable
fun PaymentAlertsView() {
    val nav = LocalNavigator.current
    if (!walletVisible()) {
        Locked(onBack = { nav.pop() })
        return
    }
    val session = LocalSession.current
    PaymentAlertsScreen(session.organizer, session.scope, onBack = { nav.pop() })
}

/** [scope] outlives the screen, so leaving it doesn't cut off a payment that is being marked. */
@Composable
internal fun PaymentAlertsScreen(store: OrganizerStore, scope: CoroutineScope, onBack: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val toaster = LocalToaster.current
    var attempt by remember { mutableIntStateOf(0) }
    var busyId by remember { mutableStateOf<Long?>(null) }
    var asking by remember { mutableStateOf<PaymentAlert?>(null) }

    LaunchedEffect(store, lifecycle, attempt) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                store.refreshAlerts()
                delay(ALERTS_POLL_MS)
            }
        }
    }

    fun set(a: PaymentAlert, sorted: Boolean) {
        if (busyId != null) return
        busyId = a.id
        scope.launch {
            val problem = try { store.setAlertSorted(a.id, sorted) } finally { busyId = null }
            if (problem != null) toaster?.show(problem, RvToastKind.Error)
            else toaster?.show(if (sorted) "Marked as sorted." else "Back on the list.")
        }
    }

    fun copy(number: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Cashfree order number", number))
        toaster?.show("Order number copied.")
    }

    asking?.let { a ->
        val undo = !a.needsYou
        RvConfirmDialog(
            title = if (undo) "Try the refund again?" else "Does the buyer have the money?",
            message = askMessage(a),
            confirmTitle = if (undo) "Try again" else "Yes, it's sorted",
            dismissTitle = if (undo) "Cancel" else "Not yet",
            destructive = false,
            onConfirm = { asking = null; set(a, sorted = !undo) },
            onDismiss = { asking = null },
        )
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = onBack, title = "Payment alerts")
        val alerts = store.alerts
        val error = store.alertsError
        when {
            alerts == null && error != null -> RvErrorState(error, onRetry = { attempt++ }, title = "Couldn't load the payment alerts")
            alerts == null -> Column(Modifier.padding(horizontal = RvSpace.gutter, vertical = RvSpace.s)) { SkeletonRows(2) }
            else -> {
                val (open, closed) = alerts.partition { it.needsYou }
                if (error != null) StaleNotice("Couldn't refresh. Showing the last list. $error", onRetry = { attempt++ })
                LazyColumn(
                    Modifier.widthIn(max = 560.dp).fillMaxSize(),
                    contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxxl),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                ) {
                    if (open.isEmpty()) item(key = "none") {
                        RvEmptyState(
                            symbol = "checkmark",
                            title = "Nothing needs you",
                            message = "If a payment goes wrong, it shows up here with what to do.",
                            inset = 0.dp,
                        )
                    } else item(key = "open-title") { RvSectionHeader("Needs you", top = 0.dp, bottom = 0.dp) }
                    items(open, key = { it.id }) { a ->
                        OpenAlert(a, busy = busyId == a.id, onCopy = ::copy, onSorted = { if (asksFirst(a)) asking = a else set(a, sorted = true) })
                    }
                    if (closed.isNotEmpty()) {
                        item(key = "closed-title") { RvSectionHeader("Sorted", top = RvSpace.l, bottom = 0.dp) }
                        item(key = "closed") {
                            RvMenuCard {
                                closed.forEachIndexed { i, a ->
                                    if (i > 0) RvDivider()
                                    ClosedAlert(a, busy = busyId == a.id, onCopy = ::copy, onUndo = { if (asksFirst(a)) asking = a else set(a, sorted = false) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A payment that needs a person: what happened, what to do, the order number and "Mark as sorted". */
@Composable
private fun OpenAlert(a: PaymentAlert, busy: Boolean, onCopy: (String) -> Unit, onSorted: () -> Unit) {
    val text = alertCopy(a)
    RvCard(Modifier.fillMaxWidth()) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                Text(text.title, style = RvType.title, color = Rv.Text, modifier = Modifier.weight(1f).alignByBaseline())
                Text(alertAmount(a), style = RvType.price, color = Rv.Text, modifier = Modifier.alignByBaseline())
            }
            Text(
                listOfNotNull(alertBought(a), alertTime(a.createdAt)).joinToString(" · "),
                style = RvType.label,
                color = Rv.TextMuted,
                modifier = Modifier.padding(top = RvSpace.xs),
            )
            Text(text.what, style = RvType.labelRegular, color = Rv.Text, modifier = Modifier.padding(top = RvSpace.m))
            Text(text.todo, style = RvType.labelStrong, color = Rv.Text, modifier = Modifier.padding(top = RvSpace.xs))
        }
        OrderNumber(a, onCopy, Modifier.padding(top = RvSpace.xs))
        RvButton(
            "Mark as sorted",
            onClick = onSorted,
            modifier = Modifier.padding(top = RvSpace.xs),
            variant = RvButtonVariant.Outline,
            size = RvButtonSize.Small,
            fillWidth = false,
            loading = busy,
            contentDescription = "Mark as sorted: ${text.title}, ${alertAmount(a)}",
        )
    }
}

/** A payment that needs nobody: on its way back, returned, or sorted by somebody (with Undo). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClosedAlert(a: PaymentAlert, busy: Boolean, onCopy: (String) -> Unit, onUndo: () -> Unit) {
    val onItsWay = a.state == "on_its_way"
    Row(Modifier.fillMaxWidth().padding(top = RvSpace.m), horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Icon(
            if (onItsWay) RvIcons.Time else RvIcons.Done,
            null,
            tint = if (onItsWay) Rv.TextMuted else Rv.Success,
            modifier = Modifier.padding(top = 2.dp).size(20.dp),
        )
        Column(Modifier.weight(1f)) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    Text(closedTitle(a), style = RvType.body, color = Rv.Text, modifier = Modifier.weight(1f).alignByBaseline())
                    Text(alertAmount(a), style = RvType.price, color = Rv.Text, modifier = Modifier.alignByBaseline())
                }
                Text(closedLine(a), style = RvType.label, color = Rv.TextMuted)
                Text(alertBought(a), style = RvType.caption, color = Rv.TextDim, modifier = Modifier.padding(top = RvSpace.xxs))
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                OrderNumber(a, onCopy)
                if (a.state == "sorted") TextAction("Undo", onUndo, enabled = !busy, contentDescription = "Undo: ${closedTitle(a)}, ${alertAmount(a)}")
            }
        }
    }
}

/** "Order 3f2a91c4…b07e" with Copy, to find the payment in the Cashfree dashboard. Large text moves Copy below. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrderNumber(a: PaymentAlert, onCopy: (String) -> Unit, modifier: Modifier = Modifier) {
    val number = a.gatewayOrderId ?: return
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Text("Order ${shortOrderNumber(number)}", style = RvType.codeS, color = Rv.TextMuted, modifier = Modifier.align(Alignment.CenterVertically))
        TextAction("Copy", onClick = { onCopy(number) }, contentDescription = "Copy the order number")
    }
}
