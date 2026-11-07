package com.ravers.app.features.wallet

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ravers.app.BuildConfig
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.Route
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.QrImage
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
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.HistoryItem
import com.ravers.app.core.wallet.OpenEvent
import com.ravers.app.core.wallet.Purse
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.checkout.TEST_PAYMENT_APPROVED_MS
import com.ravers.app.features.checkout.TEST_PAYMENT_PROCESSING_MS
import com.ravers.app.features.checkout.TestPaymentGateway
import com.ravers.app.features.checkout.TestPaymentPhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant

/*
 * Wallet screens (CONTRACT section 4): the Vault "WALLET" segment, the top-up flow (dummy gateway)
 * and the pay flow (amount → screen lock / biometric → full-screen QR with a 120 s countdown).
 * Everything here is reachable only when the compile flag AND the server flag are on.
 */

/** True only when the compile flag AND the server flag are on. Never touches flags otherwise. */
@Composable
internal fun walletVisible(): Boolean = BuildConfig.WALLET_ENABLED && LocalSession.current.flags.walletEnabled

private val TOPUP_AMOUNTS = listOf(100L, 500L, 1_000L, 2_000L)
private val PAY_QUICK_AMOUNTS = listOf(100L, 500L, 1_000L, 2_000L)

private fun parseInstant(iso: String): Instant? = runCatching { Instant.parse(iso) }.getOrNull()

// region Vault section ---------------------------------------------------------------------------

/** The Vault "WALLET" segment body. */
@Composable
fun WalletVaultSection(modifier: Modifier = Modifier) {
    if (!walletVisible()) return
    val session = LocalSession.current
    val store = session.wallet
    val nav = LocalNavigator.current
    var showTopUp by rememberSaveable { mutableStateOf(false) }
    var topUpEid by rememberSaveable { mutableStateOf<Long?>(null) }
    var alert by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(store) {
        store.refreshKeyState()
        store.refresh()
    }

    Column(
        modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.l),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        val snapshot = store.snapshot
        when {
            snapshot == null && store.isLoading -> {
                Skeleton(Modifier.fillMaxWidth().height(132.dp))
                Skeleton(Modifier.fillMaxWidth().height(132.dp))
            }
            snapshot == null && store.loadError != null ->
                RvErrorState(store.loadError ?: "", onRetry = { session.scope.launch { store.refresh() } })
            else -> {
                if (snapshot?.isFrozen == true) {
                    RvBanner("Your wallet is blocked. Contact support.", symbol = "lock.fill")
                } else if (store.loadError != null && snapshot != null) {
                    RvBanner("Showing saved balances. ${store.loadError}", actionTitle = "Retry", onAction = { session.scope.launch { store.refresh() } })
                }

                KeySetupCard(onError = { alert = it })

                val purses = snapshot?.purses.orEmpty().sortedWith(compareByDescending<Purse> { it.isOpen }.thenBy { it.endsAt })
                if (purses.isEmpty()) {
                    RvEmptyState(
                        symbol = "creditcard",
                        title = "No tokens yet",
                        message = "Buy tokens for an event, then pay at bars and stalls with your phone, even without internet.",
                    )
                } else {
                    SectionHeader("Your event tokens")
                    purses.forEach { purse ->
                        PurseCard(
                            purse = purse,
                            onPay = { nav.push(Route.WalletPay(purse.eid)) },
                            onTopUp = { topUpEid = purse.eid; showTopUp = true },
                        )
                    }
                }

                RvButton(
                    "TOP UP TOKENS",
                    onClick = { topUpEid = null; showTopUp = true },
                    enabled = snapshot?.isFrozen != true,
                    leadingSymbol = "plus",
                )

                val history = snapshot?.history.orEmpty()
                if (history.isNotEmpty()) {
                    SectionHeader("History")
                    RvCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = RvSpace.l, vertical = RvSpace.s)) {
                        history.forEachIndexed { i, item ->
                            if (i > 0) RvDivider()
                            HistoryRow(item, purses.firstOrNull { it.eid == item.eid }?.name)
                        }
                    }
                }
                if (store.pending.isNotEmpty()) {
                    Text(
                        "Payments made offline show here once a till confirms them. Your balance already counts them.",
                        style = RvType.bodyS,
                        color = Rv.TextDim,
                    )
                }
            }
        }
    }

    FullScreenCover(isPresented = showTopUp, onDismiss = { showTopUp = false }) {
        TopUpScreen(initialEid = topUpEid, onClose = { showTopUp = false })
    }
    alert?.let { (title, message) -> RvAlert(title, message) { alert = null } }
}

/** "Set up paying on this phone": creates and registers the hardware-backed payer key. */
@Composable
private fun KeySetupCard(onError: (Pair<String, String>) -> Unit) {
    val session = LocalSession.current
    val store = session.wallet
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmTakeover by remember { mutableStateOf(false) }

    fun register(takeover: Boolean) {
        val activity = context.findFragmentActivity() ?: return onError("Can't set up" to "Open the app again and retry.")
        scope.launch {
            val prompt = store.prepareKeyRegistration(replaceOtherAccountsKey = takeover)
            if (prompt == null) {
                when (store.keyState) {
                    WalletKeyState.InUseByAnotherAccount -> confirmTakeover = true
                    WalletKeyState.LockScreenRequired -> onError("Screen lock needed" to WalletMessages.forReason(NotReadyReason.LockScreenRequired))
                    else -> onError("Can't set up" to "Try again in a moment.")
                }
                return@launch
            }
            when (val auth = activity.authenticateWallet(prompt.mode, prompt.signature, "Set up paying", "Confirm it's you to link this phone to your wallet")) {
                is WalletAuthResult.Success -> {
                    // The session scope keeps the server call alive if the user navigates away.
                    session.scope.launch {
                        when (val r = store.finishKeyRegistration(prompt, auth.signature)) {
                            is WalletResult.Approved -> store.load()
                            is WalletResult.Declined ->
                                if (store.keyState == WalletKeyState.InUseByAnotherAccount) confirmTakeover = true
                                else onError("Couldn't set up" to WalletMessages.forCode(r.code, r.message))
                            is WalletResult.Failure -> onError("Couldn't set up" to WalletMessages.forFailure(r.kind))
                        }
                    }
                }
                WalletAuthResult.Cancelled -> Unit
                is WalletAuthResult.Error -> onError("Couldn't confirm it's you" to auth.message)
            }
        }
    }

    val state = store.keyState
    if (state != WalletKeyState.Registered) {
        RvCard(color = Rv.Surface, modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(Rv.RedTint), contentAlignment = Alignment.Center) {
                    Icon(RvIcons.of("lock.fill"), null, tint = Rv.Red, modifier = Modifier.size(18.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("Set up paying on this phone", style = RvType.titleS, color = Rv.Text)
                    Text(
                        when (state) {
                            WalletKeyState.Invalidated -> WalletMessages.KEY_INVALIDATED
                            WalletKeyState.LockScreenRequired -> WalletMessages.forReason(NotReadyReason.LockScreenRequired)
                            WalletKeyState.InUseByAnotherAccount -> WalletMessages.KEY_IN_USE
                            else -> "A key locked inside this phone signs your payments. Your fingerprint or screen lock confirms each one."
                        },
                        style = RvType.bodyS,
                        color = Rv.TextMuted,
                    )
                }
            }
            Spacer(Modifier.height(RvSpace.m))
            RvButton(
                "SET UP",
                onClick = { if (state == WalletKeyState.InUseByAnotherAccount) confirmTakeover = true else register(false) },
                variant = RvButtonVariant.Secondary,
                height = 48.dp,
                loading = store.isWorking,
            )
        }
    }
    if (confirmTakeover) {
        RvConfirmDialog(
            title = "Use this phone for your account?",
            message = "Another account on this phone pays with it now. It will need to set up paying again.",
            confirmTitle = "Use for my account",
            destructive = false,
            onConfirm = { confirmTakeover = false; register(true) },
            onDismiss = { confirmTakeover = false },
        )
    }
}

@Composable
private fun PurseCard(purse: Purse, onPay: () -> Unit, onTopUp: () -> Unit) {
    val store = LocalSession.current.wallet
    val readiness = store.readiness(purse.eid)
    val ends = parseInstant(purse.endsAt)
    RvCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Eyebrow(if (purse.isOpen) ends?.let { "Ends ${Fmt.dateBadge(it)} · ${Fmt.time(it)}" } ?: "Open" else "Closed")
                Spacer(Modifier.height(RvSpace.xs))
                Text(purse.name.uppercase(), style = RvType.displayS, color = Rv.Text, maxLines = 2)
            }
            if (purse.isOpen) {
                if (readiness.isReady) Chip("READY OFFLINE", background = Rv.Success.copy(alpha = 0.14f), color = Rv.Success)
                else Chip("NOT READY", background = Rv.Warning.copy(alpha = 0.14f), color = Rv.Warning)
            }
        }
        Spacer(Modifier.height(RvSpace.m))
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.semantics(mergeDescendants = true) {}) {
            Text(
                Fmt.rupees(if (purse.isOpen) readiness.available else purse.balance),
                style = RvType.displayL,
                color = if (purse.isOpen) Rv.Text else Rv.TextDim,
            )
            Spacer(Modifier.size(RvSpace.s))
            Text("TOKENS", style = RvType.monoS, color = Rv.TextMuted, modifier = Modifier.padding(bottom = 6.dp))
        }
        if (readiness.pending > 0 && purse.isOpen) {
            Text("${Fmt.rupees(readiness.pending)} paid offline, waiting for the till to confirm", style = RvType.bodyS, color = Rv.TextDim)
        }
        if (!purse.isOpen && purse.forfeited > 0) {
            Text("${Fmt.rupees(purse.forfeited)} expired when the event ended", style = RvType.bodyS, color = Rv.TextDim)
        }
        if (purse.isOpen) {
            readiness.reason?.let { reason ->
                if (reason != NotReadyReason.KeyNotRegistered) {
                    Spacer(Modifier.height(RvSpace.xs))
                    Text(WalletMessages.forReason(reason), style = RvType.bodyS, color = Rv.Warning)
                }
            }
            Spacer(Modifier.height(RvSpace.m))
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                RvButton("PAY", onPay, Modifier.weight(1f), enabled = readiness.isReady, leadingSymbol = "qrcode", height = 48.dp)
                RvButton("TOP UP", onTopUp, Modifier.weight(1f), variant = RvButtonVariant.Secondary, enabled = !readiness.frozen, height = 48.dp)
            }
        }
    }
}

@Composable
private fun HistoryRow(item: HistoryItem, eventName: String?) {
    val (label, sign, color) = when (item.type) {
        "topup" -> Triple("Top-up", "+", Rv.Success)
        "payment" -> Triple(item.vendorName ?: "Payment", "−", Rv.Text)
        "reversal" -> Triple("Refund${item.vendorName?.let { " · $it" } ?: ""}", "+", Rv.Success)
        "forfeit" -> Triple("Expired at event end", "−", Rv.TextDim)
        else -> Triple(item.type, "", Rv.Text)
    }
    val at = parseInstant(item.at)
    Row(
        Modifier.fillMaxWidth().padding(vertical = RvSpace.m).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = RvType.titleS, color = Rv.Text, maxLines = 1)
            Text(listOfNotNull(eventName, at?.let { Fmt.dateTime(it) }).joinToString(" · "), style = RvType.bodyS, color = Rv.TextDim, maxLines = 1)
        }
        Text("$sign${Fmt.rupees(item.amount)}", style = RvType.price, color = color)
    }
}

// endregion

// region Top-up ----------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopUpScreen(initialEid: Long?, onClose: () -> Unit) {
    val session = LocalSession.current
    val store = session.wallet
    val haptics = rememberHaptics()
    var eid by rememberSaveable { mutableStateOf(initialEid) }
    var amount by rememberSaveable { mutableLongStateOf(500L) }
    var agreed by rememberSaveable { mutableStateOf(false) }
    var phase by remember { mutableStateOf<TestPaymentPhase?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { if (store.events.isEmpty()) store.loadEvents() }
    val events = store.events
    LaunchedEffect(events) { if (eid == null && events.size == 1) eid = events.first().eid }
    val event: OpenEvent? = events.firstOrNull { it.eid == eid }

    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        Column(Modifier.fillMaxSize()) {
            RvTopBar(onBack = onClose, title = "Top up tokens")
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
                verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    SectionHeader("Event")
                    if (events.isEmpty()) {
                        Text(if (store.isLoading) "Loading events…" else "No events are selling tokens right now.", style = RvType.body, color = Rv.TextMuted)
                    }
                    events.forEach { e ->
                        EventOption(e, selected = e.eid == eid) { eid = e.eid; agreed = false }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    SectionHeader("Amount")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                        TOPUP_AMOUNTS.forEach { a -> SelectChip(Fmt.rupees(a), selected = amount == a) { amount = a } }
                    }
                    Text("1 token = ₹1", style = RvType.monoS, color = Rv.TextDim)
                }
                if (event != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RvRadius.shapeS)
                            .background(Rv.Surface)
                            .border(1.dp, if (agreed) Rv.Red.copy(alpha = 0.5f) else Rv.Border, RvRadius.shapeS)
                            .semantics {
                                role = Role.Checkbox
                                stateDescription = if (agreed) "Checked" else "Not checked"
                            }
                            .pressable(role = Role.Checkbox) { haptics.tick(); agreed = !agreed }
                            .padding(RvSpace.l),
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            Modifier.size(22.dp).clip(RvRadius.shapeXS).background(if (agreed) Rv.Red else Rv.Surface2)
                                .border(1.dp, if (agreed) Rv.Red else Rv.BorderStrong, RvRadius.shapeXS),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (agreed) Icon(RvIcons.of("checkmark"), null, tint = Rv.OnRed, modifier = Modifier.size(14.dp))
                        }
                        Text(
                            "Tokens can only be used at ${event.name}. Unused tokens expire when the event ends and are not refundable.",
                            style = RvType.bodyS,
                            color = Rv.Text,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(RvSpace.l))
            }
            Box(Modifier.navigationBarsPadding().padding(RvSpace.gutter)) {
                RvButton(
                    "CONTINUE · ${Fmt.rupees(amount)}",
                    onClick = { phase = TestPaymentPhase.Review },
                    enabled = event != null && agreed,
                )
            }
        }
        phase?.let { p ->
            TestPaymentGateway(
                amount = amount.toInt(),
                phase = p,
                onPay = {
                    val target = eid ?: return@TestPaymentGateway
                    phase = TestPaymentPhase.Processing
                    session.scope.launch {
                        delay(TEST_PAYMENT_PROCESSING_MS)
                        when (val r = store.topUp(target, amount)) {
                            is WalletResult.Approved -> {
                                phase = TestPaymentPhase.Approved
                                haptics.confirm()
                                delay(TEST_PAYMENT_APPROVED_MS)
                                phase = null
                                onClose()
                            }
                            is WalletResult.Declined -> { phase = null; error = WalletMessages.forCode(r.code, r.message) }
                            is WalletResult.Failure -> { phase = null; error = WalletMessages.forFailure(r.kind) }
                        }
                    }
                },
                onCancel = { if (phase == TestPaymentPhase.Review) phase = null },
            )
        }
    }
    error?.let { RvAlert("Top-up failed", it) { error = null } }
}

@Composable
private fun EventOption(event: OpenEvent, selected: Boolean, onClick: () -> Unit) {
    val ends = parseInstant(event.endsAt)
    val starts = parseInstant(event.startsAt)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RvRadius.shapeS)
            .background(if (selected) Rv.RedTint else Rv.Surface)
            .border(1.dp, if (selected) Rv.Red else Rv.Border, RvRadius.shapeS)
            .semantics { this.role = Role.RadioButton; stateDescription = if (selected) "Selected" else "Not selected" }
            .pressable(role = Role.RadioButton, onClick = onClick)
            .padding(RvSpace.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(event.name.uppercase(), style = RvType.titleM, color = Rv.Text)
            Text(
                listOfNotNull(starts?.let { Fmt.dateBadge(it) }, ends?.let { "until ${Fmt.time(it)}" }).joinToString(" · "),
                style = RvType.monoS,
                color = Rv.TextMuted,
            )
        }
        if (selected) Icon(RvIcons.of("checkmark"), null, tint = Rv.Red, modifier = Modifier.size(18.dp))
    }
}

// endregion

// region Pay -------------------------------------------------------------------------------------

/** Route.WalletPay(eid): the pay flow for one event. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WalletPayEntry(eid: Long) {
    val nav = LocalNavigator.current
    if (!walletVisible()) {
        Column(Modifier.fillMaxSize().background(Rv.Background)) { RvTopBar(onBack = { nav.pop() }, title = "Pay") }
        return
    }
    val session = LocalSession.current
    val store = session.wallet
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var amountText by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }

    // Refresh on open: re-anchors the server clock whenever the phone is online, so a QR is never
    // stamped from a stale anchor. Offline, the cached balance and anchor are used as before.
    LaunchedEffect(eid) { store.load() }
    val purse = store.snapshot?.purse(eid)
    val readiness = store.readiness(eid)
    val amount = amountText.toLongOrNull() ?: 0L

    fun pay() {
        val activity = context.findFragmentActivity() ?: return
        if (working) return
        working = true
        scope.launch {
            try {
                when (val prep = store.preparePayment(eid, amount)) {
                    is PaymentPreparation.NotReady -> error = WalletMessages.forReason(prep.reason)
                    is PaymentPreparation.Ready -> {
                        val req = prep.request
                        when (val auth = activity.authenticateWallet(req.mode, req.signature, "Pay ${Fmt.rupees(amount)}", purse?.name ?: "RAVERS.IN tokens")) {
                            is WalletAuthResult.Success -> when (val signed = store.finishPayment(req, auth.signature)) {
                                is PaymentSigningResult.Signed -> amountText = ""
                                is PaymentSigningResult.Failed -> error = signed.message
                            }
                            WalletAuthResult.Cancelled -> Unit
                            is WalletAuthResult.Error -> error = auth.message
                        }
                    }
                }
            } finally {
                working = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Pay with tokens")
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
            verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Eyebrow(purse?.name ?: "Event")
                Text(
                    "${Fmt.rupees(readiness.available)} available",
                    style = RvType.titleL,
                    color = Rv.Text,
                )
                if (readiness.isReady) {
                    Text("Ready to pay offline", style = RvType.monoS, color = Rv.Success)
                } else {
                    readiness.reason?.let { Text(WalletMessages.forReason(it), style = RvType.bodyS, color = Rv.Warning) }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                SectionHeader("Amount on the till")
                TextField(
                    value = amountText,
                    onValueChange = { v -> amountText = v.filter(Char::isDigit).take(5).trimStart('0') },
                    textStyle = RvType.displayL.copy(color = Rv.Text),
                    prefix = { Text("₹", style = RvType.displayL, color = Rv.TextMuted) },
                    placeholder = { Text("0", style = RvType.displayL, color = Rv.TextDim) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Rv.Surface0,
                        unfocusedContainerColor = Rv.Surface0,
                        focusedIndicatorColor = Rv.Red,
                        unfocusedIndicatorColor = Rv.Border,
                        cursorColor = Rv.Red,
                    ),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Amount in tokens" },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    PAY_QUICK_AMOUNTS.forEach { a -> SelectChip(Fmt.rupees(a), selected = amount == a) { amountText = a.toString() } }
                }
                Text(
                    "Enter exactly what the till shows. Your phone doesn't need internet: the till checks the code online.",
                    style = RvType.bodyS,
                    color = Rv.TextDim,
                )
            }
        }
        Box(Modifier.padding(RvSpace.gutter)) {
            RvButton(
                if (amount > 0) "PAY ${Fmt.rupees(amount)}" else "PAY",
                onClick = ::pay,
                enabled = readiness.isReady && amount > 0 && amount <= readiness.available,
                loading = working,
                leadingSymbol = "lock.fill",
            )
        }
    }

    val qr = store.activeQr
    FullScreenCover(isPresented = qr != null && qr.eid == eid, onDismiss = { store.dismissQr() }) {
        qr?.let { PaymentQrScreen(it, eventName = purse?.name, onDone = { store.dismissQr(); nav.pop() }) }
    }
    error?.let { RvAlert("Can't pay", it) { error = null } }
}

/** Full-screen QR at maximum brightness with the 120 s countdown. */
@Composable
private fun PaymentQrScreen(qr: PaymentQr, eventName: String?, onDone: () -> Unit) {
    val store = LocalSession.current.wallet
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var secondsLeft by remember(qr) { mutableLongStateOf(store.secondsLeft(qr) ?: PaymentQr.QR_DISPLAY_SECONDS) }
    var charged by remember(qr) { mutableStateOf<HistoryItem?>(null) }
    BackHandler(onBack = onDone)

    // While the code is up and the phone is online, watch for the till's charge (matched by kid/ctr)
    // and swap the QR for a "Paid" confirmation. Offline, nothing is found and the QR stays up.
    LaunchedEffect(qr) {
        // Poll for the code's lifetime plus 30 s (a scan just before expiry can land a little later).
        repeat(((PaymentQr.QR_DISPLAY_SECONDS + 30) / 2).toInt()) {
            delay(2_000)
            store.findCharge(qr)?.let { charged = it; haptics.confirm(); return@LaunchedEffect }
        }
    }
    charged?.let { paid ->
        PaymentDoneView(paid, eventName, balance = store.readiness(qr.eid).available, onDone = onDone)
        return
    }

    // Max brightness + keep the screen on while the code is up; restored on exit.
    DisposableEffect(Unit) {
        val window = (context as? Activity ?: context.findFragmentActivity())?.window
        val old = window?.attributes?.screenBrightness
        window?.let {
            it.attributes = it.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL }
            it.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.let {
                it.attributes = it.attributes.apply { screenBrightness = old ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
                it.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }
    LaunchedEffect(qr) {
        while (true) {
            secondsLeft = store.secondsLeft(qr) ?: (secondsLeft - 1).coerceAtLeast(0)
            if (secondsLeft <= 0) break
            delay(1_000)
        }
    }
    val expired = secondsLeft <= 0

    Column(
        Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding().navigationBarsPadding().padding(RvSpace.gutter),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        Spacer(Modifier.weight(0.4f))
        Eyebrow(eventName ?: "RAVERS.IN tokens")
        Text(Fmt.rupees(qr.amount), style = RvType.displayXL, color = Rv.Text)
        Box(contentAlignment = Alignment.Center) {
            QrImage(qr.qr, size = 280.dp, contentDescription = "Payment code for ${Fmt.rupees(qr.amount)}")
            if (expired) {
                Box(
                    Modifier.size(280.dp + RvSpace.l * 2).clip(RvRadius.shapeM).background(Rv.Background.copy(alpha = 0.88f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("CODE EXPIRED", style = RvType.displayS, color = Rv.Text)
                }
            }
        }
        Text(
            if (expired) "Make a new code if the till didn't scan this one." else "Show this to the till · ${secondsLeft / 60}:${(secondsLeft % 60).toString().padStart(2, '0')}",
            style = RvType.mono,
            color = if (expired) Rv.Warning else Rv.TextMuted,
            textAlign = TextAlign.Center,
            // Announce only the expiry, not every second of the countdown.
            modifier = if (expired) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
        )
        Spacer(Modifier.weight(1f))
        RvButton("DONE", onDone, variant = RvButtonVariant.Secondary)
    }
}

/** Shown on the payer's phone once the till's charge is confirmed. */
@Composable
private fun PaymentDoneView(paid: HistoryItem, eventName: String?, balance: Long, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding().navigationBarsPadding().padding(RvSpace.gutter)
            .semantics { liveRegion = LiveRegionMode.Assertive },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.size(120.dp).clip(CircleShape).background(Rv.Success.copy(alpha = 0.14f))
                .border(2.dp, Rv.Success.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(RvIcons.of("checkmark"), null, tint = Rv.Success, modifier = Modifier.size(56.dp))
        }
        Text(Fmt.rupees(paid.amount), style = RvType.displayXL, color = Rv.Text)
        Text("PAID", style = RvType.displayS, color = Rv.Success)
        Text(
            listOfNotNull(paid.vendorName, eventName).joinToString(" · "),
            style = RvType.mono,
            color = Rv.TextMuted,
            textAlign = TextAlign.Center,
        )
        Text("Balance left: ${Fmt.rupees(balance)}", style = RvType.mono, color = Rv.TextMuted)
        Spacer(Modifier.weight(1f))
        RvButton("DONE", onDone)
    }
}

// endregion
