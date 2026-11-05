package com.ravers.app.features.till

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.BuildConfig
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.MenuItem
import com.ravers.app.core.wallet.RedeemOutcome
import com.ravers.app.core.wallet.StaffAssignment
import com.ravers.app.core.wallet.TillPayment
import com.ravers.app.core.wallet.WalletResult
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant

/*
 * Staff till (CONTRACT section 4): register this phone as a till for an event + vendor, build an
 * order from the menu, scan the attendee's payment QR, show ✓ / decline, recent payments with
 * supervisor-PIN refunds, and organizer tools (settlement, close event, block a wallet).
 * The till is always online: a payment is only taken when the server approves it.
 */

private fun parseInstant(iso: String): Instant? = runCatching { Instant.parse(iso) }.getOrNull()

private fun failureMessage(r: WalletResult<*>): String = when (r) {
    is WalletResult.Declined -> TillMessages.forCode(r.code)
    is WalletResult.Failure -> TillMessages.forOutcome(RedeemOutcome.Failure(r.kind, r.detail))
    is WalletResult.Approved -> ""
}

/** Route.Till. */
@Composable
fun TillEntry() {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    if (!(BuildConfig.WALLET_ENABLED && session.flags.showStaffTill)) {
        Column(Modifier.fillMaxSize().background(Rv.Background)) { RvTopBar(onBack = { nav.pop() }, title = "Staff till") }
        return
    }
    val till = session.till
    if (!till.isRegistered) RegisterTillScreen() else TillScreen()
}

// region Registration ----------------------------------------------------------------------------

@Composable
private fun RegisterTillScreen() {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val till = session.till
    var error by remember { mutableStateOf<String?>(null) }
    val assignments = session.flags.staff.filter { it.isOpen }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Set up this till")
        LazyColumn(
            contentPadding = PaddingValues(horizontal = RvSpace.gutter, vertical = RvSpace.l),
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            item {
                Text(
                    "Pick the event and the bar or stall this phone takes payments for. The phone gets its own key so only it can charge as this till.",
                    style = RvType.body,
                    color = Rv.TextMuted,
                )
            }
            if (assignments.isEmpty()) {
                item { RvEmptyState(symbol = "calendar", title = "No open events", message = "You aren't staff at an open event right now.") }
            }
            items(assignments, key = { it.eid }) { a -> AssignmentCard(a, busy = till.isBusy) { vendorId ->
                session.scope.launch {
                    val r = till.register(a.eid, vendorId)
                    if (r is WalletResult.Approved) till.sync() else error = failureMessage(r)
                }
            } }
        }
    }
    error?.let { RvAlert("Couldn't set up the till", it) { error = null } }
}

@Composable
private fun AssignmentCard(a: StaffAssignment, busy: Boolean, onPick: (String) -> Unit) {
    RvCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(a.title.uppercase(), style = RvType.displayS, color = Rv.Text, modifier = Modifier.weight(1f))
            Chip(a.role.uppercase())
        }
        Spacer(Modifier.height(RvSpace.m))
        if (a.vendors.isEmpty()) Text("No active bars or stalls for this event yet.", style = RvType.bodyS, color = Rv.TextDim)
        a.vendors.forEach { v ->
            RvButton(v.name, onClick = { onPick(v.id) }, variant = RvButtonVariant.Secondary, height = 48.dp, loading = busy,
                modifier = Modifier.padding(top = RvSpace.s))
        }
    }
}

// endregion

// region Till ------------------------------------------------------------------------------------

@Composable
private fun TillScreen() {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val till = session.till
    var scanning by rememberSaveable { mutableStateOf(false) }
    var showPayments by rememberSaveable { mutableStateOf(false) }
    var showOrganizer by rememberSaveable { mutableStateOf(false) }
    var confirmAbandon by remember { mutableStateOf(false) }
    var confirmSwitch by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(till.tillId) { if (till.info == null) till.sync() }

    val info = till.info
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = info?.till?.vendorName ?: "Staff till") {
            CircleIconButton("clock", contentDescription = "Recent payments") { showPayments = true }
            if (till.isOrganizer) CircleIconButton("doc.text", contentDescription = "Organizer tools") { showOrganizer = true }
        }
        when {
            info == null && till.errorMessage != null ->
                RvErrorState(till.errorMessage ?: "", onRetry = { session.scope.launch { till.sync() } }, title = "Till offline")
            info == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { RvLoader() }
            else -> {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                ) {
                    Eyebrow(info.event.name, modifier = Modifier.weight(1f))
                    Chip(info.role.uppercase())
                    TextAction("SWITCH", { confirmSwitch = true }, color = Rv.TextMuted)
                }
                if (info.event.status != "open") {
                    RvBanner("This event is closed. The till can't take payments.", Modifier.padding(RvSpace.gutter))
                }
                till.unresolvedOrder?.let { order ->
                    RvBanner(
                        "Last payment of ${Fmt.rupees(order.total)} wasn't confirmed. Check before charging again.",
                        Modifier.padding(horizontal = RvSpace.gutter, vertical = RvSpace.s),
                        actionTitle = "Check",
                        onAction = {
                            session.scope.launch {
                                notice = when (val c = till.checkUnresolvedOrder()) {
                                    is OrderCheck.Paid -> "Payment confirmed" to "That order was paid (${Fmt.rupees(c.payment.amount)}). Start the next order."
                                    is OrderCheck.Refunded -> "Payment refunded" to "That order was paid and then refunded."
                                    OrderCheck.NotFound -> { confirmAbandon = true; null }
                                    OrderCheck.NothingUnresolved -> null
                                    is OrderCheck.Failed -> "Couldn't check" to c.message
                                }
                            }
                        },
                    )
                }
                MenuGrid(till.menu, till.quantities, Modifier.weight(1f), onAdd = till::add, onRemove = till::remove)
                OrderBar(
                    total = till.total,
                    canClear = till.total > 0 && !till.hasUnresolvedOrder,
                    onClear = { till.newOrder() },
                    onCharge = { scanning = true },
                    enabled = till.total > 0 && info.event.status == "open",
                )
            }
        }
    }

    FullScreenCover(isPresented = scanning, onDismiss = { if (till.redeemState != RedeemState.Processing) { scanning = false; till.dismissResult() } }) {
        ChargeScreen(onClose = { scanning = false; till.dismissResult() })
    }
    FullScreenCover(isPresented = showPayments, onDismiss = { showPayments = false }) {
        PaymentsScreen(onClose = { showPayments = false })
    }
    FullScreenCover(isPresented = showOrganizer, onDismiss = { showOrganizer = false }) {
        OrganizerScreen(onClose = { showOrganizer = false })
    }
    if (confirmAbandon) {
        RvConfirmDialog(
            title = "Payment not found",
            message = "The server has no payment for that order. Only drop it if the customer confirms they weren't charged.",
            confirmTitle = "Drop order",
            onConfirm = { confirmAbandon = false; session.scope.launch { till.abandonUnresolvedOrder() } },
            onDismiss = { confirmAbandon = false },
        )
    }
    if (confirmSwitch) {
        RvConfirmDialog(
            title = "Switch till?",
            message = "This phone stops taking payments for ${info?.till?.vendorName ?: "this till"}. You can set it up again any time.",
            confirmTitle = "Switch",
            onConfirm = {
                confirmSwitch = false
                if (!till.unregister()) notice = "Can't switch yet" to TillMessages.forCode(TillStore.ORDER_UNRESOLVED)
            },
            onDismiss = { confirmSwitch = false },
        )
    }
    notice?.let { (t, m) -> RvAlert(t, m) { notice = null } }
}

@Composable
private fun MenuGrid(menu: List<MenuItem>, quantities: Map<String, Int>, modifier: Modifier, onAdd: (MenuItem) -> Unit, onRemove: (MenuItem) -> Unit) {
    if (menu.isEmpty()) {
        Box(modifier.fillMaxWidth()) { RvEmptyState(symbol = "doc.text", title = "No menu", message = "Ask the organizer to add items for this stall.") }
        return
    }
    val haptics = rememberHaptics()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 150.dp),
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(RvSpace.gutter),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        verticalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        items(menu, key = { it.id }) { item ->
            val q = quantities[item.id] ?: 0
            Column(
                Modifier
                    .clip(RvRadius.shapeM)
                    .background(if (q > 0) Rv.RedTint else Rv.Surface)
                    .border(1.dp, if (q > 0) Rv.Red else Rv.Hairline, RvRadius.shapeM)
                    .semantics(mergeDescendants = true) { contentDescription = "${item.name}, ${Fmt.rupees(item.price)}, $q in order" }
                    .pressable { haptics.tick(); onAdd(item) }
                    .padding(RvSpace.m)
                    .heightIn(min = 92.dp),
            ) {
                Text(item.name, style = RvType.titleS, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f, fill = false).height(RvSpace.s))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Fmt.rupees(item.price), style = RvType.price, color = Rv.TextMuted, modifier = Modifier.weight(1f))
                    if (q > 0) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(Rv.Surface2)
                                .semantics { contentDescription = "Remove one ${item.name}" }
                                .pressable { haptics.tick(); onRemove(item) },
                            contentAlignment = Alignment.Center,
                        ) { Icon(RvIcons.of("minus"), null, tint = Rv.Text, modifier = Modifier.size(14.dp)) }
                        Text("×$q", style = RvType.price, color = Rv.Text, modifier = Modifier.padding(start = RvSpace.s))
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderBar(total: Long, canClear: Boolean, onClear: () -> Unit, onCharge: () -> Unit, enabled: Boolean) {
    Column(
        Modifier.fillMaxWidth().background(Rv.Surface).navigationBarsPadding().padding(RvSpace.gutter),
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Eyebrow("Order total")
                Text(Fmt.rupees(total), style = RvType.displayM, color = Rv.Text)
            }
            if (canClear) TextAction("CLEAR", onClear, color = Rv.TextMuted)
        }
        RvButton("SCAN TO CHARGE ${Fmt.rupees(total)}", onCharge, enabled = enabled, leadingSymbol = "qrcode")
    }
}

/** Camera → redeem → result. */
@Composable
private fun ChargeScreen(onClose: () -> Unit) {
    val session = LocalSession.current
    val till = session.till
    val haptics = rememberHaptics()
    val state = till.redeemState
    BackHandler(enabled = state != RedeemState.Processing, onBack = onClose)

    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        when (state) {
            RedeemState.Idle -> {
                QrScanner(
                    active = true,
                    onCode = { code ->
                        session.scope.launch {
                            when (till.redeem(code)) {
                                is RedeemOutcome.Approved -> haptics.confirm()
                                else -> haptics.reject()
                            }
                        }
                    },
                )
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(RvSpace.gutter)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircleIconButton("xmark", contentDescription = "Close scanner", onClick = onClose)
                        Spacer(Modifier.weight(1f))
                        Text("CHARGE ${Fmt.rupees(till.total)}", style = RvType.titleM, color = Rv.Text)
                    }
                }
            }
            RedeemState.Processing -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                RvLoader(height = 36.dp, barWidth = 5.dp)
                Spacer(Modifier.height(RvSpace.l))
                Text("CHECKING PAYMENT…", style = RvType.eyebrow, color = Rv.Text)
            }
            is RedeemState.Done -> ResultView(state, onClose = onClose)
        }
    }
}

@Composable
private fun ResultView(state: RedeemState.Done, onClose: () -> Unit) {
    val session = LocalSession.current
    val till = session.till
    val outcome = state.outcome
    val approved = outcome is RedeemOutcome.Approved
    val tint = if (approved) Rv.Success else Rv.Red
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(RvSpace.gutter)
            .semantics { liveRegion = LiveRegionMode.Assertive },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.size(120.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)).border(2.dp, tint.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(RvIcons.of(if (approved) "checkmark" else "xmark"), null, tint = tint, modifier = Modifier.size(56.dp))
        }
        if (outcome is RedeemOutcome.Approved) {
            Text(Fmt.rupees(outcome.amount), style = RvType.displayXL, color = Rv.Text)
            Text(state.message.uppercase(), style = RvType.displayS, color = Rv.Success, textAlign = TextAlign.Center)
            Text("Customer's balance: ${Fmt.rupees(outcome.balance)}", style = RvType.mono, color = Rv.TextMuted)
        } else {
            Text(state.message, style = RvType.displayS, color = Rv.Text, textAlign = TextAlign.Center)
            Text("Payment not taken", style = RvType.mono, color = Rv.TextMuted)
        }
        Spacer(Modifier.weight(1f))
        if (state.canRetry) {
            RvButton("RETRY", { session.scope.launch { till.retry() } }, leadingSymbol = "arrow.clockwise")
        }
        if (!approved) {
            RvButton("SCAN AGAIN", { till.dismissResult() }, variant = RvButtonVariant.Secondary)
        }
        RvButton(if (approved) "NEXT ORDER" else "BACK TO ORDER", onClose, variant = if (approved) RvButtonVariant.Primary else RvButtonVariant.Ghost)
    }
}

// endregion

// region Recent payments + refunds -----------------------------------------------------------------

@Composable
private fun PaymentsScreen(onClose: () -> Unit) {
    val session = LocalSession.current
    val till = session.till
    var refunding by remember { mutableStateOf<TillPayment?>(null) }
    var blocking by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { till.loadPayments(); loaded = true }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = onClose, title = "Recent payments")
        when {
            !loaded && till.payments.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { RvLoader() }
            till.payments.isEmpty() -> RvEmptyState(symbol = "shippingbox", title = "No payments yet", message = "Payments taken on this till show here.")
            else -> LazyColumn(contentPadding = PaddingValues(horizontal = RvSpace.gutter, vertical = RvSpace.s)) {
                items(till.payments, key = { it.paymentId }) { p ->
                    PaymentRow(
                        p,
                        canRefund = till.isSupervisor && p.status == "posted",
                        onRefund = { refunding = p },
                        onBlock = if (till.isOrganizer && p.walletId != null) ({ blocking = p.walletId }) else null,
                    )
                    RvDivider()
                }
            }
        }
    }
    refunding?.let { p -> RefundDialog(p, onDone = { refunding = null }) }
    blocking?.let { wid -> FreezeDialog(wid, onDone = { blocking = null }) }
}

@Composable
private fun PaymentRow(p: TillPayment, canRefund: Boolean, onRefund: () -> Unit, onBlock: (() -> Unit)?) {
    val at = parseInstant(p.acceptedAt)
    Row(Modifier.fillMaxWidth().padding(vertical = RvSpace.m), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(Fmt.rupees(p.amount), style = RvType.price, color = if (p.status == "reversed") Rv.TextDim else Rv.Text)
            Text(
                listOfNotNull(at?.let { Fmt.time(it) }, if (p.status == "reversed") "Refunded" else null).joinToString(" · "),
                style = RvType.bodyS,
                color = Rv.TextDim,
            )
        }
        if (onBlock != null) TextAction("BLOCK", onBlock, color = Rv.TextMuted)
        if (canRefund) TextAction("REFUND", onRefund)
    }
}

@Composable
private fun RefundDialog(payment: TillPayment, onDone: () -> Unit) {
    val session = LocalSession.current
    val till = session.till
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    FullScreenCover(isPresented = true, onDismiss = onDone) {
        Column(Modifier.fillMaxSize().background(Rv.Background)) {
            RvTopBar(onBack = onDone, title = "Refund ${Fmt.rupees(payment.amount)}")
            Column(
                Modifier.padding(RvSpace.gutter).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                Text(
                    "The tokens go back to the customer's balance for this event. A supervisor must enter their PIN.",
                    style = RvType.body,
                    color = Rv.TextMuted,
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = { v -> pin = v.filter(Char::isDigit).take(12); error = null },
                    label = { Text("Supervisor PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Rv.Red, cursorColor = Rv.Red, focusedLabelColor = Rv.Red),
                    modifier = Modifier.fillMaxWidth(),
                )
                RvButton(
                    "REFUND ${Fmt.rupees(payment.amount)}",
                    onClick = {
                        session.scope.launch {
                            when (val r = till.refund(payment.paymentId, pin, "refund at till")) {
                                is WalletResult.Approved -> onDone()
                                else -> { error = failureMessage(r); pin = "" }
                            }
                        }
                    },
                    variant = RvButtonVariant.Destructive,
                    enabled = pin.length >= 4,
                    loading = till.isBusy,
                )
            }
        }
    }
}

@Composable
private fun FreezeDialog(walletId: String, onDone: () -> Unit) {
    val session = LocalSession.current
    val till = session.till
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    if (result != null) {
        RvAlert("Wallet", result) { result = null; onDone() }
        return
    }
    RvConfirmDialog(
        title = "Block this wallet?",
        message = "Every till declines it at once and its phone keys stop working. Use this for lost phones or fraud.",
        confirmTitle = "Block wallet",
        loading = working,
        onConfirm = {
            working = true
            session.scope.launch {
                val r = till.freeze(walletId, "blocked at till")
                working = false
                result = if (r is WalletResult.Approved) "Wallet blocked." else failureMessage(r)
            }
        },
        onDismiss = onDone,
    )
}

// endregion

// region Organizer tools -------------------------------------------------------------------------

@Composable
private fun OrganizerScreen(onClose: () -> Unit) {
    val session = LocalSession.current
    val till = session.till
    val eid = till.info?.event?.eid ?: return
    var error by remember { mutableStateOf<String?>(null) }
    var confirmClose by remember { mutableStateOf(false) }
    var scanToBlock by remember { mutableStateOf(false) }
    var blockWallet by remember { mutableStateOf<String?>(null) }
    var closing by remember { mutableStateOf(false) }
    var closeResult by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(eid) {
        val r = till.loadSettlement(eid)
        if (r !is WalletResult.Approved) error = failureMessage(r)
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = onClose, title = "Organizer")
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            SectionHeader("Settlement · ${till.info?.event?.name ?: ""}")
            val s = till.settlement?.takeIf { it.eid == eid }
            if (s == null) {
                if (error == null) RvLoader() else Text(error ?: "", style = RvType.body, color = Rv.Warning)
            } else {
                RvCard(Modifier.fillMaxWidth()) {
                    SettlementLine("Collected", s.totals.gross)
                    SettlementLine("Refunded", -s.totals.reversed)
                    SettlementLine("Platform fee (${s.feeBps / 100.0}%)".replace(".0%", "%"), -s.totals.fee)
                    RvDivider(Modifier.padding(vertical = RvSpace.s))
                    SettlementLine("Payable by RAVERS.IN", s.totals.payable, strong = true)
                    Text("${s.totals.payments} payments · ${Fmt.rupees(s.forfeitedTotal)} expired unused", style = RvType.bodyS, color = Rv.TextDim)
                }
                if (s.organizers.size > 1) {
                    s.organizers.forEach { o ->
                        RvCard(Modifier.fillMaxWidth()) {
                            Text(o.name, style = RvType.titleS, color = Rv.Text)
                            SettlementLine("Payable", o.payable)
                        }
                    }
                }
                Text("Payouts are sent by bank transfer 7 days after the event.", style = RvType.bodyS, color = Rv.TextDim)
            }
            SectionHeader("Safety")
            RvButton("BLOCK A WALLET (SCAN ITS CODE)", { scanToBlock = true }, variant = RvButtonVariant.Secondary, leadingSymbol = "lock.fill")
            SectionHeader("End of event")
            Text(
                "Closing the event stops all payments. Tokens attendees didn't spend expire. You can close it once the event has ended.",
                style = RvType.bodyS,
                color = Rv.TextMuted,
            )
            RvButton("CLOSE EVENT", { confirmClose = true }, variant = RvButtonVariant.Destructive, loading = closing)
            Spacer(Modifier.height(RvSpace.xl))
        }
    }
    FullScreenCover(isPresented = scanToBlock, onDismiss = { scanToBlock = false }) {
        Box(Modifier.fillMaxSize()) {
            QrScanner(active = blockWallet == null, onCode = { code ->
                val wid = TillStore.walletIdFromQr(code)
                if (wid == null) error = "Not a valid RAVERS code" else blockWallet = wid
                scanToBlock = false
            })
            Box(Modifier.statusBarsPadding().padding(RvSpace.gutter)) {
                CircleIconButton("xmark", contentDescription = "Close scanner") { scanToBlock = false }
            }
        }
    }
    blockWallet?.let { wid -> FreezeDialog(wid, onDone = { blockWallet = null }) }
    if (confirmClose) {
        RvConfirmDialog(
            title = "Close the event?",
            message = "No more payments can be taken and unspent tokens expire. This can't be undone.",
            confirmTitle = "Close event",
            onConfirm = {
                confirmClose = false
                closing = true
                session.scope.launch {
                    val r = till.closeEvent(eid)
                    closing = false
                    closeResult = when (r) {
                        is WalletResult.Approved -> "Event closed. ${Fmt.rupees(r.value.forfeitedTotal)} in unspent tokens expired across ${r.value.pursesClosed} wallets."
                        is WalletResult.Declined -> if (r.code == "BAD_REQUEST") "You can close the event after it has ended." else TillMessages.forCode(r.code)
                        is WalletResult.Failure -> failureMessage(r)
                    }
                    till.sync()
                    till.loadSettlement(eid)
                }
            },
            onDismiss = { confirmClose = false },
        )
    }
    closeResult?.let { RvAlert("Close event", it) { closeResult = null } }
    error?.takeIf { till.settlement != null }?.let { RvAlert("Organizer", it) { error = null } }
}

@Composable
private fun SettlementLine(label: String, amount: Long, strong: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = RvSpace.xs).semantics(mergeDescendants = true) {}) {
        Text(label, style = if (strong) RvType.titleS else RvType.body, color = Rv.Text, modifier = Modifier.weight(1f))
        Text(Fmt.rupees(amount), style = RvType.price, color = if (strong) Rv.Text else Rv.TextMuted)
    }
}

// endregion
