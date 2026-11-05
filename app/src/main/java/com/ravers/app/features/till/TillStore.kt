package com.ravers.app.features.till

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.wallet.AndroidClockSources
import com.ravers.app.core.wallet.CloseEventResponse
import com.ravers.app.core.wallet.DeviceKeyManager
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.FreezeResponse
import com.ravers.app.core.wallet.MenuItem
import com.ravers.app.core.wallet.QrFormatException
import com.ravers.app.core.wallet.QrPayload
import com.ravers.app.core.wallet.RawSigner
import com.ravers.app.core.wallet.RedeemOutcome
import com.ravers.app.core.wallet.RefundResponse
import com.ravers.app.core.wallet.ServerClock
import com.ravers.app.core.wallet.SettlementResponse
import com.ravers.app.core.wallet.SharedPrefsWalletKv
import com.ravers.app.core.wallet.TillDevice
import com.ravers.app.core.wallet.TillPayment
import com.ravers.app.core.wallet.TillRegisterRequest
import com.ravers.app.core.wallet.TillRegisterResponse
import com.ravers.app.core.wallet.TillSyncResponse
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.services.TillService
import com.ravers.app.services.TillServicing
import com.ravers.app.services.walletLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Base64
import java.util.UUID
import kotlin.coroutines.CoroutineContext

/** Order arithmetic in integer tokens; overflow throws instead of wrapping. */
object OrderMath {
    fun total(menu: List<MenuItem>, quantities: Map<String, Int>): Long {
        val prices = menu.associate { it.id to it.price }
        var total = 0L
        for ((id, qty) in quantities) {
            if (qty <= 0) continue
            val price = prices[id] ?: continue
            total = Math.addExact(total, Math.multiplyExact(price, qty.toLong()))
        }
        return total
    }
}

/** One redeem attempt. A retry re-sends exactly the same QR and order id. */
class RedeemAttempt internal constructor(
    internal val qr: String,
    val orderId: String,
    val total: Long,
    val kid: Long,
    val ctr: Long,
) {
    override fun toString(): String = "RedeemAttempt(orderId=$orderId, total=$total, kid=$kid, ctr=$ctr)"
}

sealed interface RedeemState {
    data object Idle : RedeemState
    data object Processing : RedeemState
    /** [message] is the till's line for [outcome] (CONTRACT decline table). */
    data class Done(val outcome: RedeemOutcome, val message: String) : RedeemState {
        val canRetry: Boolean get() = outcome is RedeemOutcome.NoConnection || outcome is RedeemOutcome.Failure
    }
}

/** Decline messages for the till UI (CONTRACT section 4 + amendment ALREADY_REVERSED). */
object TillMessages {
    const val NO_CONNECTION = "No connection — payment not taken"
    const val REPLAY = "Already paid ✓"

    fun forCode(code: String): String = when (code) {
        "INSUFFICIENT_BALANCE" -> "Not enough tokens for this event"
        "CODE_USED" -> "This code was already used"
        "EXPIRED" -> "Code expired — ask for a new one"
        "AMOUNT_MISMATCH" -> "Amount doesn't match the order"
        "WALLET_FROZEN" -> "Wallet blocked"
        "BAD_SIGNATURE", "BAD_QR" -> "Not a valid RAVERS code"
        "EVENT_CLOSED" -> "Event closed"
        "WRONG_EVENT" -> "Code is for another event"
        "ORDER_ALREADY_PAID" -> "Order already paid"
        "RATE_LIMITED" -> "Too many scans, wait a moment"
        "ALREADY_REVERSED" -> "This payment was refunded"
        "TILL_NOT_AUTHORISED" -> "This till isn't authorised for the event"
        "WALLET_DISABLED" -> "The wallet isn't enabled for you"
        "PIN_INVALID" -> "Wrong supervisor PIN"
        "PIN_LOCKED" -> "Too many wrong PINs. Try again in 15 minutes"
        "REVERSAL_NOT_ALLOWED" -> "This payment can't be refunded"
        "EMPTY_ORDER" -> "Add items to the order first"
        else -> "Payment not taken ($code)"
    }

    fun forOutcome(outcome: RedeemOutcome): String = when (outcome) {
        is RedeemOutcome.Approved -> if (outcome.replay) REPLAY else "Paid ✓"
        is RedeemOutcome.Declined -> forCode(outcome.code)
        RedeemOutcome.NoConnection -> NO_CONNECTION
        is RedeemOutcome.Failure -> when (outcome.kind) {
            FailureKind.Network -> NO_CONNECTION
            FailureKind.Auth -> "Sign in again to use the till"
            FailureKind.Server -> "Server error — payment not confirmed. Retry"
        }
    }
}

/**
 * Staff till state (CONTRACT section 4): registration, menu sync, order building, redeem with
 * retry-safe semantics, recent payments, refunds, organizer tools.
 *
 * **Order ids:** one id per order, generated lazily and kept until the order is approved (or the
 * cashier starts a new order). Every attempt for the order (a retry of the same QR, or a fresh QR
 * after a decline / lost connection) sends the same id, so an attempt whose response was lost can
 * never be charged twice: the server answers `replay` for the same QR or ORDER_ALREADY_PAID for a
 * new one.
 */
class TillStore(
    private val userID: String,
    private val service: TillServicing,
    private val signer: RawSigner,
    private val device: TillDevice,
    private val clock: ServerClock,
    private val newOrderId: () -> String = { "o_" + UUID.randomUUID().toString().replace("-", "") },
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val io: CoroutineContext = Dispatchers.IO,
) {
    var tillId by mutableStateOf(device.tillId)
        private set
    var info by mutableStateOf<TillSyncResponse?>(null)
        private set
    val menu: List<MenuItem> get() = info?.menu ?: emptyList()
    val role: String? get() = info?.role
    val isSupervisor: Boolean get() = role == "supervisor" || role == "organizer"
    val isOrganizer: Boolean get() = role == "organizer"

    var quantities by mutableStateOf<Map<String, Int>>(emptyMap())
        private set
    val total: Long get() = OrderMath.total(menu, quantities)

    private var currentOrderId by mutableStateOf<String?>(null)

    /** The current order's id (created on first use, stable until the order completes). */
    val orderId: String
        get() = currentOrderId ?: newOrderId().also {
            require(TillService.isValidOrderId(it)) { "till: invalid order id" }
            currentOrderId = it
        }

    var redeemState by mutableStateOf<RedeemState>(RedeemState.Idle)
        private set
    var lastAttempt by mutableStateOf<RedeemAttempt?>(null)
        private set
    var payments by mutableStateOf<List<TillPayment>>(emptyList())
        private set
    var settlement by mutableStateOf<SettlementResponse?>(null)
        private set
    var isBusy by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)

    val isRegistered: Boolean get() = tillId != null

    // -- registration ---------------------------------------------------------------------------

    /** POST /tills/register for (eid, vendor), then syncs the menu. */
    suspend fun register(eid: Long, vendorId: String): WalletResult<TillRegisterResponse> {
        isBusy = true
        try {
            val ts = clock.nowSeconds() ?: Math.floorDiv(wallClockMs(), 1000L)
            val request = withContext(io) {
                val deviceId = device.deviceId
                val pub = signer.publicKeyRaw()
                val pop = signer.signRaw("RVRTILL1|${userID.lowercase()}|$deviceId|$ts".encodeToByteArray())
                TillRegisterRequest(eid = eid, vendorId = vendorId, deviceId = deviceId, publicKey = b64(pub), ts = ts, popSig = b64(pop))
            }
            val result = service.register(request)
            when (result) {
                is WalletResult.Approved -> {
                    withContext(io) { device.setRegistration(result.value.tillId, eid, vendorId) }
                    result.value.serverTimeMs?.let { clock.sync(it) }
                    tillId = result.value.tillId
                    info = null
                    resetOrder()
                    walletLog("till registered till=${result.value.tillId} eid=$eid")
                    sync()
                }
                is WalletResult.Declined -> errorMessage = TillMessages.forCode(result.code)
                is WalletResult.Failure -> errorMessage = TillMessages.forOutcome(RedeemOutcome.Failure(result.kind))
            }
            return result
        } finally {
            isBusy = false
        }
    }

    /** Forgets this device's till registration for the user. */
    fun unregister() {
        device.clearRegistration()
        tillId = null
        info = null
        resetOrder()
    }

    /** GET /tills/sync: till, event, menu, role, clock. */
    suspend fun sync(): WalletResult<TillSyncResponse> {
        val result = service.sync()
        when (result) {
            is WalletResult.Approved -> {
                val s = result.value
                s.serverTimeMs?.let { clock.sync(it) }
                info = s
                val ids = s.menu.map { it.id }.toSet()
                quantities = quantities.filterKeys { it in ids }
                errorMessage = null
            }
            is WalletResult.Declined -> errorMessage = TillMessages.forCode(result.code)
            is WalletResult.Failure -> errorMessage = TillMessages.forOutcome(RedeemOutcome.Failure(result.kind))
        }
        return result
    }

    /** Unix seconds for till request signatures: server-corrected when synced. */
    fun nowSeconds(): Long = clock.nowSeconds() ?: Math.floorDiv(wallClockMs(), 1000L)

    // -- order ----------------------------------------------------------------------------------

    fun add(item: MenuItem) = setQuantity(item.id, (quantities[item.id] ?: 0) + 1)

    fun remove(item: MenuItem) = setQuantity(item.id, (quantities[item.id] ?: 0) - 1)

    fun setQuantity(itemId: String, quantity: Int) {
        if (redeemState == RedeemState.Processing) return
        if (menu.none { it.id == itemId }) return
        val q = quantity.coerceIn(0, MAX_QUANTITY)
        val next = if (q == 0) quantities - itemId else quantities + (itemId to q)
        // Reject a basket whose total would overflow.
        runCatching { OrderMath.total(menu, next) }.onSuccess { quantities = next }
    }

    /**
     * Starts a new order: clears the basket and issues a new order id. Only call this when the
     * previous order is settled; while an attempt is unresolved (no connection) keep the order so
     * its id is reused.
     */
    fun newOrder() {
        if (redeemState == RedeemState.Processing) return
        resetOrder()
    }

    private fun resetOrder() {
        quantities = emptyMap()
        currentOrderId = null
        lastAttempt = null
        redeemState = RedeemState.Idle
    }

    fun dismissResult() {
        if (redeemState is RedeemState.Done) redeemState = RedeemState.Idle
    }

    // -- redeem ---------------------------------------------------------------------------------

    /**
     * Charges [qr] for the current order. Format, amount and event are checked locally first (the
     * server repeats every check); network failures become [RedeemOutcome.NoConnection].
     */
    suspend fun redeem(qr: String): RedeemOutcome {
        if (redeemState == RedeemState.Processing) return RedeemOutcome.Declined("BUSY", null)
        val total = total
        if (total <= 0) return finish(null, RedeemOutcome.Declined("EMPTY_ORDER", null))
        val parsed = try {
            QrPayload.parse(qr.trim())
        } catch (e: QrFormatException) {
            return finish(null, RedeemOutcome.Declined("BAD_QR", null))
        } catch (e: IllegalArgumentException) {
            return finish(null, RedeemOutcome.Declined("BAD_QR", null))
        }
        val p = parsed.payload
        if (p.amt != total) return finish(null, RedeemOutcome.Declined("AMOUNT_MISMATCH", null))
        info?.till?.eid?.let { if (p.eid != it) return finish(null, RedeemOutcome.Declined("WRONG_EVENT", null)) }
        val attempt = RedeemAttempt(qr.trim(), orderId, total, p.kid, p.ctr)
        lastAttempt = attempt
        return perform(attempt)
    }

    /** Re-sends the last attempt unchanged: same QR, same order id, same total. */
    suspend fun retry(): RedeemOutcome? {
        if (redeemState == RedeemState.Processing) return null
        val attempt = lastAttempt ?: return null
        return perform(attempt)
    }

    private suspend fun perform(attempt: RedeemAttempt): RedeemOutcome {
        redeemState = RedeemState.Processing
        val outcome = try {
            service.redeem(attempt.qr, attempt.total, attempt.orderId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            redeemState = RedeemState.Done(RedeemOutcome.NoConnection, TillMessages.NO_CONNECTION)
            throw e
        } catch (e: Exception) {
            RedeemOutcome.Failure(FailureKind.Server, e.javaClass.simpleName)
        }
        return finish(attempt, outcome)
    }

    private fun finish(attempt: RedeemAttempt?, outcome: RedeemOutcome): RedeemOutcome {
        redeemState = RedeemState.Done(outcome, TillMessages.forOutcome(outcome))
        if (outcome is RedeemOutcome.Approved && attempt != null) {
            // The order is paid: the next order gets a new id.
            quantities = emptyMap()
            currentOrderId = null
        }
        return outcome
    }

    // -- payments, refunds, organizer tools -----------------------------------------------------

    suspend fun loadPayments(limit: Int = 20): WalletResult<List<TillPayment>> =
        when (val r = service.payments(limit)) {
            is WalletResult.Approved -> {
                payments = r.value.payments
                WalletResult.Approved(r.value.payments)
            }
            is WalletResult.Declined -> r.also { errorMessage = TillMessages.forCode(it.code) }
            is WalletResult.Failure -> r.also { errorMessage = TillMessages.forOutcome(RedeemOutcome.Failure(it.kind)) }
        }

    /** Refund (reversal) approved by a supervisor PIN; reloads recent payments on success. */
    suspend fun refund(paymentId: String, supervisorPin: String, reason: String): WalletResult<RefundResponse> {
        if (supervisorPin.isBlank()) return WalletResult.Declined("PIN_INVALID", null)
        isBusy = true
        try {
            val r = service.refund(paymentId, supervisorPin.trim(), reason.trim().ifEmpty { "refund" })
            if (r is WalletResult.Approved) {
                walletLog("refund ok payment=${r.value.paymentId}")
                loadPayments()
            }
            return r
        } finally {
            isBusy = false
        }
    }

    suspend fun freeze(walletId: String, reason: String): WalletResult<FreezeResponse> = service.freeze(walletId, reason)

    suspend fun unfreeze(walletId: String, reason: String): WalletResult<FreezeResponse> = service.unfreeze(walletId, reason)

    suspend fun loadSettlement(eid: Long): WalletResult<SettlementResponse> =
        service.settlement(eid).also { if (it is WalletResult.Approved) settlement = it.value }

    suspend fun closeEvent(eid: Long, force: Boolean = false): WalletResult<CloseEventResponse> = service.closeEvent(eid, force)

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    companion object {
        const val MAX_QUANTITY = 99

        /** The payer's wallet id from a scanned QR (organizer freeze), or null for a malformed code. */
        fun walletIdFromQr(qr: String): String? = runCatching { QrPayload.parse(qr.trim()).payload.wid.toString() }.getOrNull()

        fun create(context: Context, userID: String): TillStore {
            val keys = DeviceKeyManager(context)
            val device = TillDevice.create(context, userID)
            val clock = ServerClock(SharedPrefsWalletKv.forUser(context, userID), AndroidClockSources(context), prefix = "till.clock")
            val service = TillService(
                signer = keys.till,
                tillId = { device.tillId },
                nowSeconds = { clock.nowSeconds() ?: Math.floorDiv(System.currentTimeMillis(), 1000L) },
            )
            return TillStore(userID, service, keys.till, device, clock)
        }
    }
}
