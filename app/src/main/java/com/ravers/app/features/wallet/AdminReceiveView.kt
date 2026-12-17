package com.ravers.app.features.wallet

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.RaveTokenAmount
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.AdminReceipt
import com.ravers.app.features.organizer.organizerMenuVisible
import com.ravers.app.features.till.QrScanner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import java.security.MessageDigest

/*
 * Take payment (Organizer): a party admin or super admin takes Rave Tokens from anyone's normal Pay QR at
 * one party, with no till. Amount → scan → result. The tokens go to RAVERS.IN for that party; the admin's
 * own balance never changes. Reachable only from an Organizer party view (Route.OrganizerTake).
 */

/**
 * Server cap per payment (wallet.app_config max_payment). GET /wallet does not carry it, so the app uses the
 * config default; the server enforces the real value (AMOUNT_MISMATCH).
 */
const val RECEIVE_MAX_PAYMENT = 5_000L

/** Why [text] can't be received yet, or null when it is a whole amount from 1 to [maxPayment]. */
fun receiveAmountProblem(text: String, maxPayment: Long): String? {
    val digits = text.trim()
    if (digits.isEmpty() || !digits.all { it.isDigit() }) return "Enter an amount"
    if (digits.trimStart('0').isEmpty()) return "Enter an amount"
    val amount = digits.toLongOrNull()
    if (amount == null || amount > maxPayment) return "Up to ${RaveTokens.number(maxPayment)} tokens at a time"
    return null
}

/**
 * The receive order id for a scanned QR: "rcv-" + the first 32 hex digits of SHA-256(qr). The same code
 * scanned again gives the same id, so a retry after a lost reply is a replay, not CODE_USED.
 */
fun receiveOrderId(qr: String): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(qr.encodeToByteArray())
    return "rcv-" + hash.take(16).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

/** What the result screen shows. Only an explicit [ReceiveResult.Declined] says "Nothing was taken". */
sealed interface ReceiveLook {
    val detail: String

    data class Approved(val amount: Long, val replay: Boolean) : ReceiveLook {
        override val detail: String get() = "Paid to RAVERS.IN"
    }
    data class Declined(val message: String) : ReceiveLook {
        override val detail: String get() = "Nothing was taken"
    }
    /** The receipt may have committed: RETRY with the kept code, else check Received. */
    data class Unconfirmed(val message: String, val canRetry: Boolean) : ReceiveLook {
        override val detail: String get() = message
    }
}

/** [result] null (lost to a recreate / restart) or unknown is never "nothing taken". */
fun receiveLook(result: ReceiveResult?, hasQr: Boolean): ReceiveLook = when (result) {
    is ReceiveResult.Approved -> ReceiveLook.Approved(result.amount, result.replay)
    is ReceiveResult.Declined -> ReceiveLook.Declined(result.message)
    is ReceiveResult.Unknown ->
        if (hasQr) ReceiveLook.Unconfirmed(result.message, canRetry = true)
        else ReceiveLook.Unconfirmed(WalletMessages.RECEIVE_CHECK_RECEIVED, canRetry = false)
    null -> ReceiveLook.Unconfirmed(WalletMessages.RECEIVE_CHECK_RECEIVED, canRetry = false)
}

/** How long the approved result shows before returning to the party view. */
private const val APPROVED_RETURN_MS = 1_500L

/** Route.OrganizerTake: take a payment at party [eid]; an approved payment returns to the party view. */
@Composable
fun AdminReceiveView(eid: Int) {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val visible = walletVisible()
    val store = if (visible) session.wallet else null
    LaunchedEffect(store) { store?.refreshRole() }
    val partyName = if (visible) session.organizer.overview?.parties?.firstOrNull { it.eid == eid }?.name else null

    if (store == null || !organizerMenuVisible(store.role, visible)) {
        Column(Modifier.fillMaxSize().background(Rv.Background)) {
            RvTopBar(onBack = { nav.pop() }, title = "Take payment")
            RvEmptyState(
                symbol = "lock.fill",
                title = "Admins only",
                message = WalletMessages.forCode("NOT_ADMIN"),
            )
        }
        return
    }

    val haptics = rememberHaptics()
    // The flow lives in the store (memory only), so rotation / theme changes keep an in-flight or unconfirmed
    // receive. Only the step is saved here, to detect a process restart after a scan (restoreReceive).
    val step = store.receiveStep
    var savedStep by rememberSaveable { mutableStateOf(store.receiveStep) }
    LaunchedEffect(Unit) { store.restoreReceive(savedStep) }
    LaunchedEffect(step) { savedStep = step }
    val amountText = store.receiveAmountText
    val amount = amountText.toLongOrNull() ?: 0L
    val problem = receiveAmountProblem(amountText, RECEIVE_MAX_PAYMENT)

    LaunchedEffect(store) { store.loadReceipts() }

    // An approved payment goes back to the party view (which refreshes) after a beat, or on DONE. The flow
    // is reset once this screen has gone (so the exit animation still shows the result), and only once.
    var left by remember { mutableStateOf(false) }
    fun backToParty() {
        if (left) return
        left = true
        nav.pop()
    }
    DisposableEffect(store) { onDispose { if (left) store.resetReceive() } }

    /** Runs in the session scope: the outcome lands in the store even if this screen is recreated. */
    fun submit(block: suspend () -> Unit) {
        session.scope.launch {
            block()
            if (store.receiveResult is ReceiveResult.Approved) haptics.confirm() else haptics.reject()
        }
    }
    BackHandler(enabled = step == ReceiveStep.Scan) { store.showReceiveStep(ReceiveStep.Amount) }

    when (step) {
        ReceiveStep.Amount -> Column(Modifier.fillMaxSize().background(Rv.Background)) {
            RvTopBar(onBack = { nav.pop() }, title = "Take payment")
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                    Text(partyName ?: "RAVERS.IN", style = RvType.title, color = Rv.Text, modifier = Modifier.padding(top = RvSpace.s))
                    Text(
                        "Enter the amount, then scan the payer's Pay code. The tokens go to RAVERS.IN" +
                            (partyName?.let { " for $it." } ?: "."),
                        style = RvType.labelRegular,
                        color = Rv.TextMuted,
                    )
                }
                Column(
                    Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
                ) {
                    RaveTokenAmount(
                        amount,
                        numberStyle = RvType.displayXL,
                        unitStyle = RvType.label,
                        color = when {
                            amount == 0L -> Rv.TextDim
                            problem != null -> Rv.Warning
                            else -> Rv.Text
                        },
                    )
                    if (amount > 0 && problem != null) Text(problem, style = RvType.mono, color = Rv.Warning)
                }
                AmountKeypad(
                    onDigit = { d ->
                        val next = (amountText + d).trimStart('0')
                        if (next.length <= RECEIVE_MAX_DIGITS) { haptics.tick(); store.setReceiveAmount(next) }
                    },
                    onBackspace = { if (amountText.isNotEmpty()) { haptics.tick(); store.setReceiveAmount(amountText.dropLast(1)) } },
                    onClear = { if (amountText.isNotEmpty()) { haptics.tick(); store.setReceiveAmount("") } },
                )
                if (store.receipts.isNotEmpty()) RecentReceipts(store.receipts)
                Spacer(Modifier.height(RvSpace.s))
            }
            Box(Modifier.navigationBarsPadding().padding(RvSpace.gutter)) {
                RvButton(
                    if (problem == null) "Scan to receive ${RaveTokens.label(amount)}" else "Scan to receive",
                    onClick = { store.showReceiveStep(ReceiveStep.Scan) },
                    enabled = problem == null,
                    leadingSymbol = "qrcode",
                    disabledReason = if (amount == 0L) "Enter the amount first" else problem,
                )
            }
        }

        ReceiveStep.Scan -> Box(Modifier.fillMaxSize().background(Rv.Background)) {
            QrScanner(
                active = true,
                onCode = { code -> submit { store.submitReceive(code, eid = eid) } },
            )
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(RvSpace.gutter), verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton("xmark", contentDescription = "Close scanner") { store.showReceiveStep(ReceiveStep.Amount) }
                Spacer(Modifier.weight(1f))
                Text("Receive ${RaveTokens.label(amount)}", style = RvType.title, color = Rv.Text)
            }
        }

        ReceiveStep.Working -> Column(
            Modifier.fillMaxSize().background(Rv.Background),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            RvLoader(height = 36.dp, barWidth = 5.dp)
            Spacer(Modifier.height(RvSpace.l))
            Text("Checking code…", style = RvType.bodyStrong, color = Rv.Text)
        }

        ReceiveStep.Done -> {
            val look = receiveLook(store.receiveResult, store.hasReceiveQr)
            if (look is ReceiveLook.Approved) LaunchedEffect(look) {
                delay(APPROVED_RETURN_MS)
                backToParty()
            }
            ReceiveResultView(
                look,
                receipts = store.receipts,
                onRetry = { submit { store.retryReceive() } },
                onCheckReceived = {
                    store.resetReceive()
                    session.scope.launch { store.loadReceipts() }
                },
                onScanAgain = {
                    store.resetReceive()
                    if (amountText.isNotEmpty()) store.showReceiveStep(ReceiveStep.Scan)
                },
                onDone = { if (look is ReceiveLook.Approved) backToParty() else store.resetReceive() },
            )
        }
    }
}

private const val RECEIVE_MAX_DIGITS = 6

@Composable
private fun ReceiveResultView(
    look: ReceiveLook,
    receipts: List<AdminReceipt>,
    onRetry: () -> Unit,
    onCheckReceived: () -> Unit,
    onScanAgain: () -> Unit,
    onDone: () -> Unit,
) {
    BackHandler(onBack = onDone)
    val tint = when (look) {
        is ReceiveLook.Approved -> Rv.Success
        is ReceiveLook.Unconfirmed -> Rv.Warning
        is ReceiveLook.Declined -> Rv.RedText
    }
    val symbol = when (look) {
        is ReceiveLook.Approved -> "checkmark"
        is ReceiveLook.Unconfirmed -> "exclamationmark.triangle"
        is ReceiveLook.Declined -> "xmark"
    }
    Column(
        Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding().navigationBarsPadding().padding(RvSpace.gutter)
            .semantics { liveRegion = LiveRegionMode.Assertive },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.size(120.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)).border(2.dp, tint.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(RvIcons.of(symbol), null, tint = tint, modifier = Modifier.size(56.dp))
        }
        when (look) {
            is ReceiveLook.Approved -> {
                Text(if (look.replay) "Already Received" else "Received", style = RvType.displayL, color = Rv.Text, textAlign = TextAlign.Center)
                RaveTokenAmount(look.amount, numberStyle = RvType.displayXL, unitStyle = RvType.label)
                Text(look.detail, style = RvType.label, color = Rv.TextMuted)
            }
            is ReceiveLook.Unconfirmed -> {
                // The receipt may have committed: never "nothing was taken", never a new code first.
                Text("Not Confirmed", style = RvType.displayL, color = Rv.Text, textAlign = TextAlign.Center)
                Text(look.detail, style = RvType.label, color = Rv.TextMuted, textAlign = TextAlign.Center)
                if (receipts.isNotEmpty()) RecentReceipts(receipts.take(3))
            }
            is ReceiveLook.Declined -> {
                Text(look.message, style = RvType.title, color = Rv.Text, textAlign = TextAlign.Center)
                Text(look.detail, style = RvType.label, color = Rv.TextMuted)
            }
        }
        Spacer(Modifier.weight(1f))
        when (look) {
            is ReceiveLook.Unconfirmed ->
                if (look.canRetry) RvButton("Retry", onRetry, leadingSymbol = "arrow.clockwise")
                else RvButton("Check received", onCheckReceived, leadingSymbol = "clock")
            is ReceiveLook.Declined -> RvButton("Scan again", onScanAgain, variant = RvButtonVariant.Secondary, leadingSymbol = "qrcode")
            is ReceiveLook.Approved -> Unit
        }
        RvButton("Done", onDone, variant = if (look is ReceiveLook.Approved) RvButtonVariant.Primary else RvButtonVariant.Ghost)
    }
}

@Composable
private fun RecentReceipts(receipts: List<AdminReceipt>) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        RvSectionHeader("Received")
        RvCard(contentPadding = PaddingValues(horizontal = RvSpace.cardInner, vertical = RvSpace.s)) {
            receipts.take(10).forEachIndexed { i, r ->
                if (i > 0) RvDivider()
                val at = runCatching { Instant.parse(r.acceptedAt) }.getOrNull()
                val time = at?.let { "${Fmt.pattern(it, "d MMM")} · ${Fmt.time(it)}" }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = RvSpace.s)
                        .clearAndSetSemantics { contentDescription = listOfNotNull("Received ${RaveTokens.label(r.amount)}", time).joinToString(", ") },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(time ?: "", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.weight(1f))
                    RaveTokenAmount(r.amount, color = Rv.Text, unitColor = Rv.TextMuted)
                }
            }
        }
    }
}
