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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ravers.app.BuildConfig
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.Route
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RaveTokenAmount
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
import com.ravers.app.core.wallet.TokenLot
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.checkout.TEST_PAYMENT_APPROVED_MS
import com.ravers.app.features.checkout.TEST_PAYMENT_PROCESSING_MS
import com.ravers.app.features.checkout.TestPaymentGateway
import com.ravers.app.features.checkout.TestPaymentPhase
import com.ravers.app.features.checkout.GatewayPayResult
import com.ravers.app.features.checkout.PAYMENTS_UNREACHABLE
import com.ravers.app.features.checkout.PayAction
import com.ravers.app.features.checkout.TOPUP_STILL_PROCESSING
import com.ravers.app.features.checkout.payActionFor
import com.ravers.app.features.checkout.tokenLoadsShown
import com.ravers.app.features.checkout.topUpPayBlocked
import com.ravers.app.features.checkout.PAYMENT_PROCESSING
import com.ravers.app.features.checkout.PAYMENT_PROCESSING_TITLE
import com.ravers.app.features.checkout.PhonePrompt
import com.ravers.app.features.checkout.payWithGateway
import com.ravers.app.core.wallet.FailureKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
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
    RaveTokensIntroGate()
    val session = LocalSession.current
    val store = session.wallet
    val nav = LocalNavigator.current
    var showTopUp by rememberSaveable { mutableStateOf(false) }
    var alert by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(store) {
        store.refreshKeyState()
        store.refresh()
    }
    LaunchedEffect(session) { session.confirmPendingPayments() }

    Column(
        // No side padding: the Vault list already insets its items by the gutter.
        modifier.fillMaxWidth().padding(vertical = RvSpace.l),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        val snapshot = store.snapshot
        when {
            snapshot == null && store.isLoading -> {
                TokensCardSkeleton()
                TokensCardSkeleton()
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

                val frozen = snapshot?.isFrozen == true
                val loadsOn = tokenLoadsShown(session.gatewayConfig)
                if (snapshot == null || (snapshot.balance <= 0 && snapshot.lots.none { it.remaining > 0 })) {
                    RvEmptyState(
                        symbol = "creditcard",
                        title = "No Rave Tokens yet",
                        message = "Load Rave Tokens once, then pay at any RAVERS.IN party and in the store, even offline.",
                        actionTitle = if (frozen || !loadsOn) null else "LOAD TOKENS",
                        onAction = if (frozen || !loadsOn) null else ({ showTopUp = true }),
                    )
                } else {
                    SectionHeader("Your Rave Tokens")
                    TokensCard(
                        onPay = { nav.push(Route.WalletPay) },
                        onLoad = { showTopUp = true },
                    )
                }

                val history = snapshot?.history.orEmpty()
                if (history.isNotEmpty()) {
                    HistorySection(history)
                }
                if (store.pending.isNotEmpty()) {
                    Text(
                        "Tokens you spent show here once they sync. What's left already counts them.",
                        style = RvType.bodyS,
                        color = Rv.TextDim,
                    )
                }
            }
        }
    }

    LoadTokensSheet(isPresented = showTopUp, onDismiss = { showTopUp = false })
    alert?.let { (title, message) -> RvAlert(title, message) { alert = null } }
}

/**
 * The load-tokens flow (amount → test gateway) as a full-screen cover, so any screen can open it.
 * Renders nothing while the wallet is hidden.
 */
@Composable
fun LoadTokensSheet(isPresented: Boolean, onDismiss: () -> Unit) {
    if (!walletVisible()) return
    FullScreenCover(isPresented = isPresented, onDismiss = onDismiss) {
        TopUpScreen(onClose = onDismiss)
    }
    if (isPresented) RaveTokensIntroGate()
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

/**
 * The user's Rave Tokens: what's left, when the next lot expires, the lots with their dates, PAY
 * and LOAD. Reusable outside the Vault (e.g. event detail). Renders nothing while the wallet is hidden.
 */
@Composable
fun TokensCard(onPay: () -> Unit, onLoad: () -> Unit, modifier: Modifier = Modifier) {
    if (!walletVisible()) return
    val store = LocalSession.current.wallet
    // Re-evaluated when the next lot expires, so an expiring lot stops showing as spendable.
    val readiness = rememberReadiness()
    val snapshot = store.snapshot
    val now = remember(readiness) { Clock.System.now() }
    val left = readiness.available
    val lots = remember(snapshot?.lots, readiness) { expiringLots(snapshot?.lots.orEmpty(), now) }
    RvCard(modifier = modifier.fillMaxWidth()) {
        // Own row, so the chip never squeezes the eyebrow.
        if (readiness.isReady) Chip("READY OFFLINE", background = Rv.Success.copy(alpha = 0.14f), color = Rv.Success)
        else Chip("NOT READY", background = Rv.Warning.copy(alpha = 0.14f), color = Rv.Warning)
        Spacer(Modifier.height(RvSpace.s))
        Eyebrow(RaveTokens.WALLET)
        Spacer(Modifier.height(RvSpace.m))
        Row(
            Modifier.semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            RaveTokenAmount(
                left,
                modifier = Modifier.alignByBaseline(),
                numberStyle = RvType.displayL,
                unitStyle = RvType.monoS,
                color = Rv.Text,
            )
            Text("left", style = RvType.monoS, color = Rv.TextDim, modifier = Modifier.alignByBaseline())
        }
        Text(RaveTokens.RATE_NOTE, style = RvType.bodyS, color = Rv.TextDim)
        val groups = expiryGroups(lots)
        if (groups.isNotEmpty()) {
            Spacer(Modifier.height(RvSpace.xs))
            Text(validityLine(groups), style = RvType.bodyS, color = Rv.TextMuted)
        }
        if (readiness.pending > 0) {
            Text("${RaveTokens.label(readiness.pending)} spent, not synced yet", style = RvType.bodyS, color = Rv.TextDim)
        }
        readiness.reason?.let { reason ->
            if (reason != NotReadyReason.KeyNotRegistered) {
                Spacer(Modifier.height(RvSpace.xs))
                Text(WalletMessages.forReason(reason), style = RvType.bodyS, color = Rv.Warning)
            }
        }
        Spacer(Modifier.height(RvSpace.xs))
        Text(RaveTokens.EXPIRY_NOTE, style = RvType.bodyS, color = Rv.TextDim)
        if (groups.size > 1) {
            Spacer(Modifier.height(RvSpace.m))
            Eyebrow("Expiring")
            Spacer(Modifier.height(RvSpace.xs))
            groups.forEach { g -> ExpiringLotRow(g) }
        }
        Spacer(Modifier.height(RvSpace.m))
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            RvButton("PAY", onPay, Modifier.weight(1f), enabled = readiness.isReady, leadingSymbol = "qrcode", height = 48.dp)
            RvButton("LOAD", onLoad, Modifier.weight(1f), variant = RvButtonVariant.Secondary, enabled = !readiness.frozen && tokenLoadsShown(LocalSession.current.gatewayConfig), height = 48.dp)
        }
    }
}

/** Lots that still hold tokens and haven't expired at [now], soonest expiry first. */
internal fun expiringLots(lots: List<TokenLot>, now: Instant): List<TokenLot> =
    lots.filter { it.remaining > 0 }
        .mapNotNull { lot -> parseInstant(lot.expiresAt)?.takeIf { it > now }?.let { lot to it } }
        .sortedBy { it.second }
        .map { it.first }

/** Unexpired tokens per expiry day, soonest first (a new load moves every lot to one date). */
internal fun expiryGroups(lots: List<TokenLot>): List<TokenLot> =
    lots.groupBy { lot -> parseInstant(lot.expiresAt)?.let { Fmt.pattern(it, "yyyy-MM-dd") } ?: lot.expiresAt }
        .values
        .map { day -> day.first().copy(remaining = day.sumOf { it.remaining }) }

/** "All 11,400 tokens are valid until 16 Nov 2027", or "500 tokens expire 14 Feb 2027" for the soonest of several dates. */
internal fun validityLine(groups: List<TokenLot>): String {
    val first = groups.first()
    val date = parseInstant(first.expiresAt)?.let { Fmt.pattern(it, "d MMM yyyy") } ?: ""
    val amount = RaveTokens.label(first.remaining).lowercase()
    return if (groups.size == 1) "All $amount are valid until $date" else "$amount expire $date"
}

@Composable
private fun ExpiringLotRow(lot: TokenLot) {
    val at = parseInstant(lot.expiresAt)
    val spoken = "${RaveTokens.label(lot.remaining).lowercase()} expire ${at?.let { Fmt.pattern(it, "d MMM yyyy") } ?: ""}"
    Row(
        Modifier.fillMaxWidth().padding(vertical = RvSpace.xxs).clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(at?.let { Fmt.pattern(it, "d MMM yyyy").uppercase() } ?: "", style = RvType.monoS, color = Rv.TextMuted, modifier = Modifier.weight(1f))
        RaveTokenAmount(lot.remaining, numberStyle = RvType.titleS, unitStyle = RvType.monoS, color = Rv.Text, unitColor = Rv.TextDim)
    }
}

/** "14 NOV · 4 AM" (minutes only when they aren't :00). */
private fun endsLabel(at: Instant): String {
    val time = if (Fmt.pattern(at, "mm") == "00") Fmt.pattern(at, "h a") else Fmt.pattern(at, "h:mm a")
    return "${Fmt.pattern(at, "d MMM")} · $time".uppercase()
}

/** Loading placeholder shaped like [TokensCard]: eyebrow, title, amount, two buttons. */
@Composable
private fun TokensCardSkeleton() {
    RvCard(modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Loading" }) {
        Skeleton(Modifier.width(120.dp).height(12.dp), RvRadius.shapeXS)
        Spacer(Modifier.height(RvSpace.s))
        Skeleton(Modifier.fillMaxWidth(0.7f).height(22.dp), RvRadius.shapeXS)
        Spacer(Modifier.height(RvSpace.m))
        Skeleton(Modifier.width(160.dp).height(36.dp), RvRadius.shapeXS)
        Spacer(Modifier.height(RvSpace.m))
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Skeleton(Modifier.weight(1f).height(48.dp), RvRadius.shapeM)
            Skeleton(Modifier.weight(1f).height(48.dp), RvRadius.shapeM)
        }
    }
}

/** History grouped under day headers ("SAT · 7 NOV"); rows show only the time. */
@Composable
private fun HistorySection(history: List<HistoryItem>) {
    // groupBy keeps the server's (newest-first) order within and across days.
    val days = history.groupBy { item -> parseInstant(item.at)?.let { Fmt.pattern(it, "yyyy-MM-dd") } ?: "" }
    SectionHeader("History")
    days.forEach { (_, items) ->
        val at = parseInstant(items.first().at)
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            if (at != null) Eyebrow(Fmt.pattern(at, "EEE · d MMM"), modifier = Modifier.semantics { heading() })
            RvCard(contentPadding = PaddingValues(horizontal = RvSpace.l, vertical = RvSpace.s)) {
                items.forEachIndexed { i, item ->
                    if (i > 0) RvDivider()
                    HistoryRow(item)
                }
            }
        }
    }
}

/** The history row for a cancelled party's refund: "Party cancelled · 799 tokens refunded". */
internal fun refundHistoryLabel(amount: Long): String {
    val n = kotlin.math.abs(amount)
    return "Party cancelled · ${RaveTokens.number(n)} ${RaveTokens.unit(n).lowercase()} refunded"
}

@Composable
private fun HistoryRow(item: HistoryItem) {
    val amount = kotlin.math.abs(item.amount)
    val at = parseInstant(item.at)
    val time = at?.let { Fmt.time(it) }
    val kicks = RaveTokens.label(amount)
    // label, signed amount, colour, spoken summary
    data class Look(val label: String, val signed: Long, val color: androidx.compose.ui.graphics.Color, val spoken: String)
    val look = when (item.type) {
        "topup" -> Look("Loaded", amount, Rv.Success, "Loaded $kicks")
        "payment" -> Look(item.vendorName ?: "Payment", -amount, Rv.Text, "Paid $kicks" + (item.vendorName?.let { " at $it" } ?: ""))
        "reversal" -> Look("Refund${item.vendorName?.let { " · $it" } ?: ""}", amount, Rv.Success, "Refunded $kicks" + (item.vendorName?.let { " from $it" } ?: ""))
        "refund" -> Look(refundHistoryLabel(amount), amount, Rv.Success, "Refunded $kicks for a cancelled party")
        "expired", "forfeit" -> Look("Expired", -amount, Rv.TextDim, "$kicks expired")
        "order" -> Look(item.label ?: "Store order", -amount, Rv.Text, "Spent $kicks" + (item.label?.let { " on $it" } ?: " in the store"))
        "ticket" -> Look(item.label ?: "Pass", -amount, Rv.Text, "Spent $kicks" + (item.label?.let { " on $it" } ?: " on a pass"))
        "admin_receipt" -> Look(item.label ?: "Paid to RAVERS.IN", -amount, Rv.Text, "Paid $kicks to RAVERS.IN")
        "test_grant" -> Look(item.label ?: "Test tokens", amount, Rv.Success, "Got $kicks test tokens")
        else -> Look(item.type, amount, Rv.Text, "${item.type} $kicks")
    }
    val spoken = listOfNotNull(look.spoken, time).joinToString(", ")
    Row(
        Modifier.fillMaxWidth().padding(vertical = RvSpace.m).clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(look.label, style = RvType.titleS, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(time).joinToString(" · "), style = RvType.bodyS, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(RvSpace.m))
        RaveTokenAmount(look.signed, color = look.color, unitColor = if (look.color == Rv.Text) Rv.TextMuted else look.color, signed = true)
    }
}

// endregion

// region Top-up ----------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopUpScreen(onClose: () -> Unit) {
    val session = LocalSession.current
    val store = session.wallet
    val haptics = rememberHaptics()
    var amount by rememberSaveable { mutableLongStateOf(500L) }
    var agreed by rememberSaveable { mutableStateOf(false) }
    var phase by remember { mutableStateOf<TestPaymentPhase?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var errorTitle by remember { mutableStateOf(LOAD_FAILED_TITLE) }
    // Cashfree: the screen's own scope, so the SDK never outlives it (a lost result is confirmed on resume).
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current.findFragmentActivity()
    var paying by remember { mutableStateOf(false) }
    var askPhone by remember { mutableStateOf(false) }

    fun fail(title: String, message: String) { errorTitle = title; error = message }

    // Pay route -> SDK -> server confirm; the dummy gateway keeps the simulated sheet below.
    fun payWithGateway(phone: String? = null) {
        if (paying) return
        val act = activity ?: return fail(LOAD_FAILED_TITLE, "Open the app again and retry.")
        paying = true
        scope.launch {
            try {
                when (val r = session.payWithGateway(act, phone, topup = true) { p -> session.gatewayPayments.startTopup(amount, p) }) {
                    is GatewayPayResult.Paid -> {
                        haptics.confirm()
                        store.load()
                        onClose()
                    }
                    GatewayPayResult.Processing -> fail(PAYMENT_PROCESSING_TITLE, PAYMENT_PROCESSING)
                    is GatewayPayResult.Failed -> { haptics.reject(); fail(LOAD_FAILED_TITLE, r.message) }
                    GatewayPayResult.PhoneRequired -> askPhone = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptics.reject()
                fail(LOAD_FAILED_TITLE, WalletMessages.forFailure(FailureKind.Server))
            } finally {
                paying = false
            }
        }
    }

    // An earlier load still unsettled at the gateway: no second PAY (it could charge twice). Re-checked on open.
    val loadPending = topUpPayBlocked(session.pendingPayments)
    val loadsOn = tokenLoadsShown(session.gatewayConfig)
    LaunchedEffect(session) { session.confirmPendingPayments() }

    fun proceed() {
        if (paying || topUpPayBlocked(session.pendingPayments)) return
        scope.launch {
            when (payActionFor(session.gatewayConfig.current())) {
                PayAction.Simulated -> phase = TestPaymentPhase.Review
                PayAction.Gateway -> payWithGateway()
                PayAction.Unreachable -> fail(LOAD_FAILED_TITLE, PAYMENTS_UNREACHABLE)
            }
        }
    }


    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        Column(Modifier.fillMaxSize()) {
            RvTopBar(onBack = onClose, title = "Load Rave Tokens")
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
                verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    SectionHeader("Amount")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                        TOPUP_AMOUNTS.forEach { a -> SelectChip(RaveTokens.label(a), selected = amount == a) { amount = a } }
                    }
                    Text(RaveTokens.RATE_NOTE, style = RvType.monoS, color = Rv.TextDim)
                }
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
                        RaveTokens.LOAD_NOTICE,
                        style = RvType.bodyS,
                        color = Rv.Text,
                        modifier = Modifier.weight(1f),
                    )
                }
                when {
                    !loadsOn -> RvBanner(WalletMessages.forCode("TOKEN_LOADS_OFF"))
                    loadPending -> RvBanner(TOPUP_STILL_PROCESSING)
                }
                Spacer(Modifier.height(RvSpace.l))
            }
            Box(Modifier.navigationBarsPadding().padding(RvSpace.gutter)) {
                RvButton(
                    "PAY ${Fmt.rupees(amount)} FOR ${RaveTokens.label(amount)}",
                    onClick = ::proceed,
                    enabled = agreed && !loadPending && loadsOn,
                    loading = paying,
                )
            }
        }
        phase?.let { p ->
            TestPaymentGateway(
                amount = amount.toInt(),
                phase = p,
                onPay = {
                    phase = TestPaymentPhase.Processing
                    session.scope.launch {
                        delay(TEST_PAYMENT_PROCESSING_MS)
                        when (val r = store.topUp(amount)) {
                            is WalletResult.Approved -> {
                                phase = TestPaymentPhase.Approved
                                haptics.confirm()
                                delay(TEST_PAYMENT_APPROVED_MS)
                                phase = null
                                onClose()
                            }
                            is WalletResult.Declined -> { phase = null; fail(LOAD_FAILED_TITLE, WalletMessages.forCode(r.code, r.message)) }
                            is WalletResult.Failure -> { phase = null; fail(LOAD_FAILED_TITLE, WalletMessages.forFailure(r.kind)) }
                        }
                    }
                },
                onCancel = { if (phase == TestPaymentPhase.Review) phase = null },
            )
        }
    }
    error?.let { RvAlert(errorTitle, it) { error = null } }
    if (askPhone) PhonePrompt(onSubmit = { askPhone = false; payWithGateway(it) }, onDismiss = { askPhone = false })
}

private const val LOAD_FAILED_TITLE = "Couldn't load Rave Tokens"

// endregion

// region Pay -------------------------------------------------------------------------------------

/** Route.WalletPay: the pay flow; the till decides which event a payment belongs to. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WalletPayEntry() {
    val nav = LocalNavigator.current
    if (!walletVisible()) {
        Column(Modifier.fillMaxSize().background(Rv.Background)) { RvTopBar(onBack = { nav.pop() }, title = "Pay") }
        return
    }
    RaveTokensIntroGate()
    val session = LocalSession.current
    val store = session.wallet
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var amountText by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }

    // Refresh on open: re-anchors the server clock whenever the phone is online, so a QR is never
    // stamped from a stale anchor. Offline, the cached balance and anchor are used as before.
    LaunchedEffect(Unit) { store.load() }
    val readiness = rememberReadiness()
    val amount = amountText.toLongOrNull() ?: 0L

    fun pay() {
        val activity = context.findFragmentActivity() ?: return
        if (working) return
        working = true
        scope.launch {
            try {
                when (val prep = store.preparePayment(amount)) {
                    is PaymentPreparation.NotReady -> error = WalletMessages.forReason(prep.reason)
                    is PaymentPreparation.Ready -> {
                        val req = prep.request
                        when (val auth = activity.authenticateWallet(req.mode, req.signature, "Pay ${RaveTokens.label(amount)}", "RAVERS.IN ${RaveTokens.UNIT}")) {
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

    val haptics = rememberHaptics()
    val tooMuch = amount > readiness.available

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Pay with ${RaveTokens.NAME}")
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Eyebrow(RaveTokens.WALLET)
                if (readiness.isReady) {
                    Text("Ready to pay offline", style = RvType.monoS, color = Rv.Success)
                } else {
                    readiness.reason?.let { Text(WalletMessages.forReason(it), style = RvType.bodyS, color = Rv.Warning) }
                }
            }
            // Amount readout: what the till shows, with what's left underneath.
            Column(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
            ) {
                RaveTokenAmount(
                    amount,
                    numberStyle = RvType.displayXL,
                    unitStyle = RvType.monoS,
                    color = when {
                        amount == 0L -> Rv.TextDim
                        tooMuch -> Rv.Warning
                        else -> Rv.Text
                    },
                )
                Text(
                    if (tooMuch) "Only ${RaveTokens.label(readiness.available)} left" else "${RaveTokens.label(readiness.available)} left",
                    style = RvType.mono,
                    color = if (tooMuch) Rv.Warning else Rv.TextMuted,
                )
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RvSpace.s, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(RvSpace.s),
            ) {
                PAY_QUICK_AMOUNTS.forEach { a -> SelectChip(RaveTokens.number(a), selected = amount == a) { amountText = a.toString() } }
            }
            AmountKeypad(
                onDigit = { d ->
                    val next = (amountText + d).trimStart('0')
                    if (next.length <= PAY_MAX_DIGITS) { haptics.tick(); amountText = next }
                },
                onBackspace = { if (amountText.isNotEmpty()) { haptics.tick(); amountText = amountText.dropLast(1) } },
                onClear = { if (amountText.isNotEmpty()) { haptics.tick(); amountText = "" } },
            )
            Text(
                "Enter exactly what the till shows. Your phone doesn't need internet: the till checks the code online.",
                style = RvType.bodyS,
                color = Rv.TextDim,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(RvSpace.s))
        }
        Box(Modifier.navigationBarsPadding().padding(RvSpace.gutter)) {
            RvButton(
                if (amount > 0) "PAY ${RaveTokens.label(amount)}" else "PAY",
                onClick = ::pay,
                enabled = readiness.isReady && amount > 0 && !tooMuch,
                loading = working,
                leadingSymbol = "lock.fill",
            )
        }
    }

    val qr = store.activeQr
    FullScreenCover(isPresented = qr != null, onDismiss = { store.dismissQr() }) {
        qr?.let { PaymentQrScreen(it, onDone = { store.dismissQr(); nav.pop() }) }
    }
    error?.let { RvAlert("Can't pay", it) { error = null } }
}

private const val PAY_MAX_DIGITS = 6

/** In-screen 3×4 keypad (no system keyboard, so PAY is never covered). */
@Composable
internal fun AmountKeypad(onDigit: (Char) -> Unit, onBackspace: () -> Unit, onClear: () -> Unit) {
    val rows = listOf("123", "456", "789")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                row.forEach { d -> KeypadKey(d.toString(), d.toString(), Modifier.weight(1f)) { onDigit(d) } }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            KeypadKey("C", "Clear", Modifier.weight(1f), onClick = onClear)
            KeypadKey("0", "0", Modifier.weight(1f)) { onDigit('0') }
            KeypadKey(null, "Delete", Modifier.weight(1f), onClick = onBackspace)
        }
    }
}

@Composable
private fun KeypadKey(text: String?, spoken: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(64.dp)
            .clip(RvRadius.shapeM)
            .background(Rv.Surface)
            .border(1.dp, Rv.Hairline, RvRadius.shapeM)
            .clearAndSetSemantics { contentDescription = spoken; role = Role.Button }
            .pressable(onClickLabel = spoken, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (text != null) Text(text, style = RvType.displayS, color = if (text == "C") Rv.TextMuted else Rv.Text)
        else Icon(Icons.AutoMirrored.Filled.Backspace, null, tint = Rv.Text, modifier = Modifier.size(24.dp))
    }
}

/** Full-screen QR at maximum brightness with the 120 s countdown. */
@Composable
private fun PaymentQrScreen(qr: PaymentQr, onDone: () -> Unit) {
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
        PaymentDoneView(paid, balance = store.readiness().available, onDone = onDone)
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
        Eyebrow(RaveTokens.WALLET)
        RaveTokenAmount(qr.amount, numberStyle = RvType.displayXL, unitStyle = RvType.monoS)
        Box(contentAlignment = Alignment.Center) {
            QrImage(qr.qr, size = 280.dp, contentDescription = "Payment code for ${RaveTokens.label(qr.amount)}")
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
private fun PaymentDoneView(paid: HistoryItem, balance: Long, onDone: () -> Unit) {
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
        RaveTokenAmount(kotlin.math.abs(paid.amount), numberStyle = RvType.displayXL, unitStyle = RvType.monoS)
        Text("PAID", style = RvType.displayS, color = Rv.Success)
        Text(
            listOfNotNull(paid.vendorName ?: paid.label).joinToString(" · "),
            style = RvType.mono,
            color = Rv.TextMuted,
            textAlign = TextAlign.Center,
        )
        Text("${RaveTokens.label(balance)} left", style = RvType.mono, color = Rv.TextMuted)
        Spacer(Modifier.weight(1f))
        RvButton("DONE", onDone)
    }
}

// endregion
