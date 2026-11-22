package com.ravers.app.features.checkout

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.PaymentMode
import com.ravers.app.core.wallet.FailureKind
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
    /** Simulated payments: today's test-mode flow and copy. */
    Dummy,
    /** Cashfree sandbox or production: real checkout, no test-mode copy. */
    Cashfree,
    /** No gateway configured on the server: card and UPI can't be paid. */
    Unavailable;

    companion object {
        fun parse(raw: String?): GatewayMode = when {
            raw == "dummy" -> Dummy
            raw == "cashfree_sandbox" || raw == "cashfree_production" -> Cashfree
            else -> Unavailable
        }
    }
}

/** The "Test mode: payments are simulated" copy shows only for the dummy gateway (null: not known yet). */
fun showsTestModeCopy(mode: GatewayMode?): Boolean = mode == GatewayMode.Dummy

const val PAYMENT_PROCESSING = "Payment processing. We'll update it shortly."
const val PAYMENT_PROCESSING_TITLE = "Payment processing"
const val PAYMENT_FAILED = "Payment didn't go through. Try again."
const val PAYMENT_FAILED_TITLE = "Payment failed"
const val PAYMENTS_UNAVAILABLE = "Card and UPI payments aren't available right now. Try again later."

/** What the pay flow tells the screen. */
sealed interface GatewayPayResult {
    /** Confirmed paid by the server. [balance]: the wallet balance after a token load, when sent. */
    data class Paid(val balance: Long?) : GatewayPayResult
    /** Not settled yet (or the confirm call was lost): [PAYMENT_PROCESSING]; recovery confirms it later. */
    data object Processing : GatewayPayResult
    /** Not paid; the order or pass stays pending so it can be paid again. */
    data class Failed(val message: String) : GatewayPayResult
    /** The server needs a mobile number: show [PhonePrompt] and run again with it. */
    data object PhoneRequired : GatewayPayResult
}

/**
 * Gateway orders opened on this device whose outcome isn't known yet. Each id is remembered before the
 * SDK opens and confirmed with the server on app start, resume and when Vault or Wallet opens; it is
 * forgotten once the server says paid or failed. Only ids are stored (no amounts, no personal data).
 */
class PendingPayments(private val kv: WalletKv) {
    private val lock = Any()
    private val running = Mutex()

    val ids: List<String>
        get() = synchronized(lock) { read() }

    /** Remembers [gatewayOrderId], committed to disk before returning. Invalid ids are ignored. */
    fun remember(gatewayOrderId: String) {
        if (!isGatewayOrderId(gatewayOrderId)) return
        synchronized(lock) {
            val current = read()
            if (gatewayOrderId in current) return
            write((current + gatewayOrderId).takeLast(MAX_IDS))
        }
    }

    fun forget(gatewayOrderId: String) {
        synchronized(lock) {
            val current = read()
            if (gatewayOrderId in current) write(current - gatewayOrderId)
        }
    }

    data class Summary(val paid: Int = 0, val failed: Int = 0, val kept: Int = 0)

    /**
     * Confirms every remembered order with the server. Paid and failed (or unknown) orders are forgotten;
     * pending ones and any that couldn't be checked (no connection, server error) are kept. A call while
     * another is running returns an empty summary.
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

    /** Maps one confirm answer, forgetting [id] when the answer is final. */
    internal fun settle(id: String, result: WalletResult<GatewayConfirmResponse>): GatewayPayResult = when (result) {
        is WalletResult.Approved -> when (result.value.status) {
            "paid" -> GatewayPayResult.Paid(result.value.balance).also { forget(id) }
            "failed" -> GatewayPayResult.Failed(result.value.code?.let { WalletMessages.forCode(it) } ?: PAYMENT_FAILED)
                .also { forget(id) }
            else -> GatewayPayResult.Processing
        }
        // Transient: try again later.
        is WalletResult.Declined -> if (result.code == "RATE_LIMITED") GatewayPayResult.Processing
        // NOT_FOUND / BAD_REQUEST: the server will never know this order (for this account).
        else GatewayPayResult.Failed(PAYMENT_FAILED).also { forget(id) }
        is WalletResult.Failure -> GatewayPayResult.Processing
    }

    private fun read(): List<String> =
        kv.getString(KEY)?.split(SEP)?.filter { it.isNotEmpty() && isGatewayOrderId(it) }.orEmpty()

    private fun write(values: List<String>) {
        kv.edit(sync = true) { putString(KEY, values.joinToString(SEP).ifEmpty { null }) }
    }

    private companion object {
        const val KEY = "gateway.pending.v1"
        const val SEP = ","
        /** A bound so a server that never settles can't grow this forever. */
        const val MAX_IDS = 20
    }
}

/**
 * One card / UPI payment: [start] (a pay route, with [phone] when the user just typed one), then the SDK for
 * a checkout, then always the server's confirm, whatever the SDK said. A pending start skips the SDK.
 * PHONE_REQUIRED becomes [GatewayPayResult.PhoneRequired] only when no phone was sent, so the prompt
 * appears at most once per attempt.
 */
suspend fun runGatewayPayment(
    phone: String?,
    pending: PendingPayments,
    start: suspend (phone: String?) -> WalletResult<PayStart>,
    openSdk: suspend (GatewayCheckout) -> SdkOutcome,
    confirm: suspend (gatewayOrderId: String) -> WalletResult<GatewayConfirmResponse>,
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
    pending.remember(id)
    if (begun is PayStart.Checkout) {
        try {
            openSdk(begun.checkout)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Whatever happened in the SDK, the server decides below.
        }
    }
    return pending.settle(id, confirm(id))
}

/**
 * The server's gateway mode for this session ([mode] is null until known), cached on the device so a
 * restart in Cashfree mode never shows pending rows as test-paid. Also drives [PaymentMode.TEST].
 */
class GatewayConfigStore(private val service: GatewayPayments, private val kv: WalletKv) {
    var mode by mutableStateOf<GatewayMode?>(kv.getString(KEY)?.let { runCatching { GatewayMode.valueOf(it) }.getOrNull() })
        private set

    init {
        mode?.let(::applyTestMode)
    }

    /** GET /wallet/config; returns the mode, or the last known one when it can't be fetched. */
    suspend fun refresh(): GatewayMode? {
        when (val r = service.gatewayConfig()) {
            is WalletResult.Approved -> {
                val m = GatewayMode.parse(r.value.gatewayMode)
                mode = m
                applyTestMode(m)
                kv.edit(sync = false) { putString(KEY, m.name) }
            }
            is WalletResult.Declined, is WalletResult.Failure -> Unit
        }
        return mode
    }

    /** The mode for a pay tap: known, or fetched now. Null when it can't be fetched. */
    suspend fun current(): GatewayMode? = mode ?: refresh()

    private fun applyTestMode(m: GatewayMode) {
        PaymentMode.TEST = m != GatewayMode.Cashfree
    }

    private companion object {
        const val KEY = "gateway.mode.v1"
    }
}

/** User-facing message for a failed config fetch on a pay tap. */
internal fun gatewayModeUnknownMessage(): String = WalletMessages.forFailure(FailureKind.Network)

/**
 * Runs [runGatewayPayment] with this session's pending store and gateway, opening the SDK on [activity].
 * Call it from the screen's own scope (never one that outlives the activity): if the screen goes away
 * mid-checkout, recovery on resume confirms the payment instead.
 */
suspend fun com.ravers.app.app.AppSession.payWithGateway(
    activity: androidx.fragment.app.FragmentActivity,
    phone: String?,
    start: suspend (phone: String?) -> WalletResult<PayStart>,
): GatewayPayResult = runGatewayPayment(
    phone = phone,
    pending = pendingPayments,
    start = start,
    openSdk = { activity.payWithCashfree(it) },
    confirm = { gatewayPayments.confirmPayment(it) },
)
