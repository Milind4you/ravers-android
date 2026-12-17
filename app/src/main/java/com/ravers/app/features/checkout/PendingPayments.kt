package com.ravers.app.features.checkout

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.PaymentMode
import com.ravers.app.core.wallet.GatewayConfirmResponse
import com.ravers.app.core.wallet.WalletKv
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.services.GatewayPayments
import com.ravers.app.services.isGatewayOrderId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

/*
 * Card / UPI payments through the gateway: pay route -> Cashfree SDK -> confirm. The server's confirm is
 * the only answer the app shows; the SDK callback only says the checkout screen closed.
 */

/** The server's payment gateway (`GET /wallet/config` `gateway_mode`). */
enum class GatewayMode {
    /** Simulated payments: today's test-mode flow and copy. Also no mode or an unknown one. */
    Dummy,
    /** Cashfree sandbox or production: real checkout, no test-mode copy. */
    Cashfree;

    companion object {
        fun parse(raw: String?): GatewayMode = when (raw) {
            "cashfree_sandbox", "cashfree_production" -> Cashfree
            else -> Dummy
        }
    }
}

/**
 * The "Test mode: payments are simulated" copy: shown unless the gateway is Cashfree. Before the mode is
 * known ([mode] null, nothing cached) it shows, as today.
 */
fun showsTestModeCopy(mode: GatewayMode?, simulatedAllowed: Boolean = SIMULATED_PAYMENTS_ALLOWED): Boolean =
    simulatedAllowed && mode != GatewayMode.Cashfree

/**
 * Release builds never run the simulated checkout or show test-mode copy: a server left on the dummy
 * gateway reads as "payments unreachable" instead of handing out free orders and passes.
 */
val SIMULATED_PAYMENTS_ALLOWED: Boolean = com.ravers.app.BuildConfig.DEBUG

/** What a card / UPI pay tap does for a gateway mode (null: not known and couldn't be fetched). */
enum class PayAction { Simulated, Gateway, Unreachable }

fun payActionFor(mode: GatewayMode?, simulatedAllowed: Boolean = SIMULATED_PAYMENTS_ALLOWED): PayAction = when (mode) {
    GatewayMode.Dummy -> if (simulatedAllowed) PayAction.Simulated else PayAction.Unreachable
    GatewayMode.Cashfree -> PayAction.Gateway
    // Never fall back to a simulated payment when we don't know the mode.
    null -> PayAction.Unreachable
}

/**
 * Card / UPI in Cashfree mode: the method (UPI, card, netbanking) is picked in Cashfree's checkout, so the
 * legacy payment-preference form is neither shown, loaded nor saved. Dummy (and a not-yet-known mode) keep it.
 */
fun usesLegacyPreferences(mode: GatewayMode?): Boolean = mode != GatewayMode.Cashfree

/** Whether the card / UPI choice is ready to pay: always in Cashfree mode, else a valid preference. */
fun cardPayReady(mode: GatewayMode?, methods: List<com.ravers.app.core.model.PaymentMethod>, selectedID: String?, draft: PaymentMethodDraft): Boolean =
    !usesLegacyPreferences(mode) || paymentIsValid(methods, selectedID, draft)

/** Where a Cashfree payment is on a checkout screen. */
enum class GatewayStep {
    Idle,
    /** Saving the order or booking before paying. */
    Saving,
    /** Cashfree's checkout is (or was) open; its result may never come back. */
    InCheckout,
    /** Asking the server whether money moved. */
    Confirming,
}

/**
 * Close and Back work unless a short server call is in flight (saving, confirming). While Cashfree's checkout
 * is open they work too: leaving drops the wait, and recovery on resume confirms the payment.
 */
fun canLeaveCheckout(step: GatewayStep): Boolean = step == GatewayStep.Idle || step == GatewayStep.InCheckout

const val CONFIRMING_PAYMENT = "Confirming your payment…"

const val PAYMENT_PROCESSING = "Payment processing. We'll update it shortly."
const val PAYMENT_PROCESSING_TITLE = "Payment processing"
const val PAYMENT_FAILED = "Payment didn't go through. Nothing was taken."
const val PAYMENT_FAILED_TITLE = "Payment failed"
const val PAYMENTS_UNREACHABLE = "Couldn't reach payments. Try again."
const val PAYMENT_SCREEN_FAILED = "Couldn't open the payment screen. Try again."
const val TOPUP_STILL_PROCESSING = "Your last load is still processing. We'll update it shortly."

/** What the pay flow tells the screen. */
sealed interface GatewayPayResult {
    /** Confirmed paid by the server. [balance]: the wallet balance after a token load, when sent. */
    data class Paid(val balance: Long?) : GatewayPayResult
    /** Not settled yet (or the confirm call was lost): [PAYMENT_PROCESSING]; recovery confirms it later. */
    data object Processing : GatewayPayResult
    /** Not paid (as far as the app knows); the order or pass stays pending so it can be paid again. */
    data class Failed(val message: String) : GatewayPayResult
    /** The server needs a mobile number: show [PhonePrompt] and run again with it. */
    data object PhoneRequired : GatewayPayResult
}

/**
 * Gateway orders opened on this device whose outcome isn't known yet. Each id is remembered before the
 * SDK opens and confirmed with the server on app start, resume and when Vault or Wallet opens; it is
 * forgotten once the server says paid or failed (or doesn't know it). Only ids are stored (no amounts,
 * no personal data). Token loads are also listed separately, so the load sheet can refuse a second PAY
 * while one is unsettled ([hasPendingTopup]).
 */
class PendingPayments(private val kv: WalletKv) {
    private val lock = Any()
    private val running = Mutex()

    /** True while a token load opened here is still unsettled. Compose state. */
    var hasPendingTopup by mutableStateOf(read(TOPUPS).isNotEmpty())
        private set

    val ids: List<String>
        get() = synchronized(lock) { read(KEY) }

    /** Remembers [gatewayOrderId] ([topup]: a token load), committed to disk before returning. */
    fun remember(gatewayOrderId: String, topup: Boolean = false) {
        if (!isGatewayOrderId(gatewayOrderId)) return
        synchronized(lock) {
            val current = read(KEY)
            val topups = read(TOPUPS)
            val nextIds = if (gatewayOrderId in current) current else (current + gatewayOrderId).takeLast(MAX_IDS)
            val nextTopups = (if (topup && gatewayOrderId !in topups) topups + gatewayOrderId else topups).filter { it in nextIds }
            write(nextIds, nextTopups)
        }
    }

    fun forget(gatewayOrderId: String) {
        synchronized(lock) {
            write(read(KEY) - gatewayOrderId, read(TOPUPS) - gatewayOrderId)
        }
    }

    /** Keeps [gatewayOrderId] for recovery but stops it blocking a new token load. */
    fun unblock(gatewayOrderId: String) {
        synchronized(lock) {
            val topups = read(TOPUPS)
            if (gatewayOrderId in topups) write(read(KEY), topups - gatewayOrderId)
        }
    }

    data class Summary(val paid: Int = 0, val failed: Int = 0, val kept: Int = 0)

    /**
     * Confirms every remembered order with the server. Paid and failed (or unknown) orders are forgotten;
     * pending ones and any that couldn't be checked (no connection, server error, other declines) are
     * kept. A call while another is running returns an empty summary.
     */
    suspend fun confirmAll(service: GatewayPayments): Summary {
        if (!running.tryLock()) return Summary()
        try {
            var summary = Summary()
            for (id in ids) {
                summary = when (settle(id, service.confirmPayment(id))) {
                    is GatewayPayResult.Paid -> summary.copy(paid = summary.paid + 1)
                    is GatewayPayResult.Failed -> summary.copy(failed = summary.failed + 1)
                    else -> summary.copy(kept = summary.kept + 1)
                }
            }
            return summary
        } finally {
            running.unlock()
        }
    }

    /**
     * Maps one confirm answer. Only an explicit `failed` status or NOT_FOUND / BAD_REQUEST (the server will
     * never know this order for this account) is final and forgets [id]; with `paid` it is forgotten too.
     * Anything else keeps it and reads as processing.
     */
    internal fun settle(id: String, result: WalletResult<GatewayConfirmResponse>): GatewayPayResult = when (result) {
        is WalletResult.Approved -> when (result.value.status) {
            "paid" -> GatewayPayResult.Paid(result.value.balance).also { forget(id) }
            "failed" -> GatewayPayResult.Failed(result.value.code?.let { WalletMessages.forCode(it) } ?: PAYMENT_FAILED)
                .also { forget(id) }
            else -> GatewayPayResult.Processing
        }
        is WalletResult.Declined ->
            if (result.code in FINAL_DECLINES) GatewayPayResult.Failed(PAYMENT_FAILED).also { forget(id) }
            else GatewayPayResult.Processing
        is WalletResult.Failure -> GatewayPayResult.Processing
    }

    private fun read(key: String): List<String> =
        kv.getString(key)?.split(SEP)?.filter { it.isNotEmpty() && isGatewayOrderId(it) }.orEmpty()

    private fun write(ids: List<String>, topups: List<String>) {
        kv.edit(sync = true) {
            putString(KEY, ids.joinToString(SEP).ifEmpty { null })
            putString(TOPUPS, topups.joinToString(SEP).ifEmpty { null })
        }
        hasPendingTopup = topups.isNotEmpty()
    }

    private companion object {
        const val KEY = "gateway.pending.v1"
        const val TOPUPS = "gateway.pending.topups.v1"
        const val SEP = ","
        /** A bound so a server that never settles can't grow this forever. */
        const val MAX_IDS = 20
        val FINAL_DECLINES = setOf("NOT_FOUND", "BAD_REQUEST")
    }
}

/** The load sheet's PAY is refused while an earlier load's gateway order is unsettled (no double charge). */
fun topUpPayBlocked(pending: PendingPayments): Boolean = pending.hasPendingTopup

/**
 * One card / UPI payment: [start] (a pay route, with [phone] when the user just typed one), then the SDK for
 * a checkout, then always the server's confirm, whatever the SDK said. A pending start skips the SDK.
 * PHONE_REQUIRED becomes [GatewayPayResult.PhoneRequired] only when no phone was sent, so the prompt
 * appears at most once per attempt. When the SDK couldn't run and the server has no payment, the result
 * is [PAYMENT_SCREEN_FAILED]. After a Cancelled SDK a pending answer stays [GatewayPayResult.Processing].
 * In both cases the id is kept for recovery but no longer blocks a new token load. After Returned (or a
 * pending start) a processing token load keeps blocking PAY, since the user may have paid.
 */
suspend fun runGatewayPayment(
    phone: String?,
    pending: PendingPayments,
    start: suspend (phone: String?) -> WalletResult<PayStart>,
    openSdk: suspend (GatewayCheckout) -> SdkOutcome,
    confirm: suspend (gatewayOrderId: String) -> WalletResult<GatewayConfirmResponse>,
    topup: Boolean = false,
    onStep: (GatewayStep) -> Unit = {},
): GatewayPayResult {
    val begun = when (val r = start(phone)) {
        is WalletResult.Approved -> r.value
        is WalletResult.Declined ->
            return if (r.code == "PHONE_REQUIRED" && phone == null) GatewayPayResult.PhoneRequired
            else GatewayPayResult.Failed(WalletMessages.forCode(r.code, r.message))
        is WalletResult.Failure -> return GatewayPayResult.Failed(WalletMessages.forFailure(r.kind))
    }
    val id = when (begun) {
        is PayStart.Checkout -> begun.gatewayOrderId
        is PayStart.Pending -> begun.gatewayOrderId
    }
    pending.remember(id, topup)
    // null: no SDK step (a pending start), so the user may have paid earlier.
    val outcome: SdkOutcome? = if (begun is PayStart.Checkout) {
        onStep(GatewayStep.InCheckout)
        try {
            openSdk(begun.checkout)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SdkOutcome.Failed(e.message ?: "SDK error")
        }
    } else {
        null
    }
    onStep(GatewayStep.Confirming)
    val result = pending.settle(id, confirm(id))
    if (result !is GatewayPayResult.Processing) return result
    return when (outcome) {
        is SdkOutcome.Failed -> {
            pending.unblock(id)
            GatewayPayResult.Failed(PAYMENT_SCREEN_FAILED)
        }
        // The user backed out: they may load again straight away (a second load is credited in full);
        // the old id stays for recovery.
        SdkOutcome.Cancelled -> {
            pending.unblock(id)
            result
        }
        // Returned, or no SDK step: they may really have paid, so a token load stays blocked.
        SdkOutcome.Returned, null -> result
    }
}

/**
 * The server's gateway mode and token-load switch for this session, cached on the device. [mode] is null
 * only before it has ever been known. Drives [PaymentMode.TEST]: true only once the mode is known as dummy,
 * so a pending pass never shows as test-paid while the mode is unknown.
 */
class GatewayConfigStore(private val service: GatewayPayments, private val kv: WalletKv) {
    var mode by mutableStateOf(kv.getString(MODE)?.let { runCatching { GatewayMode.valueOf(it) }.getOrNull() })
        private set

    /** `token_loads_enabled`; null until known. */
    var tokenLoadsEnabled by mutableStateOf(kv.getString(LOADS)?.toBooleanStrictOrNull())
        private set

    init {
        PaymentMode.TEST = SIMULATED_PAYMENTS_ALLOWED && mode == GatewayMode.Dummy
    }

    /** GET /wallet/config; returns the mode, or the last known one when it can't be fetched. */
    suspend fun refresh(): GatewayMode? {
        when (val r = service.gatewayConfig()) {
            is WalletResult.Approved -> {
                val m = GatewayMode.parse(r.value.gatewayMode)
                mode = m
                tokenLoadsEnabled = r.value.tokenLoadsEnabled
                PaymentMode.TEST = SIMULATED_PAYMENTS_ALLOWED && m == GatewayMode.Dummy
                kv.edit(sync = false) {
                    putString(MODE, m.name)
                    putString(LOADS, r.value.tokenLoadsEnabled.toString())
                }
            }
            is WalletResult.Declined, is WalletResult.Failure -> Unit
        }
        return mode
    }

    /** The mode for a pay tap: known (or cached), or fetched now. Null when it can't be known. */
    suspend fun current(): GatewayMode? = mode ?: refresh()

    private companion object {
        const val MODE = "gateway.mode.v1"
        const val LOADS = "gateway.token_loads.v1"
    }
}

/** Load buttons show unless the server said token loads are off (unknown: shown; the server still checks). */
fun tokenLoadsShown(store: GatewayConfigStore): Boolean = store.tokenLoadsEnabled != false

/**
 * Runs [runGatewayPayment] with this session's pending store and gateway, opening the SDK on [activity].
 * Call it from the screen's own scope (never one that outlives the activity): if the screen goes away
 * mid-checkout, recovery on resume confirms the payment instead.
 */
suspend fun com.ravers.app.app.AppSession.payWithGateway(
    activity: androidx.fragment.app.FragmentActivity,
    phone: String?,
    topup: Boolean = false,
    onStep: (GatewayStep) -> Unit = {},
    start: suspend (phone: String?) -> WalletResult<PayStart>,
): GatewayPayResult = runGatewayPayment(
    phone = phone,
    pending = pendingPayments,
    start = start,
    openSdk = { activity.payWithCashfree(it) },
    confirm = { gatewayPayments.confirmPayment(it) },
    topup = topup,
    onStep = onStep,
)
