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
import com.ravers.app.core.wallet.UnresolvedOrder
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
    const val TILL_CLOCK = "Till clock is out of sync — check the phone's date and time, then retry"
    const val TILL_SIGNATURE = "This till needs to be registered again"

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
        TillStore.ORDER_UNRESOLVED -> "The last payment isn't confirmed yet. Check recent payments first"
        TillStore.STORAGE_ERROR -> "Couldn't save on this phone — payment not taken"
        else -> "Payment not taken ($code)"
    }

    fun forOutcome(outcome: RedeemOutcome): String = when (outcome) {
        is RedeemOutcome.Approved -> if (outcome.replay) REPLAY else "Paid ✓"
        is RedeemOutcome.Declined -> forCode(outcome.code)
        RedeemOutcome.NoConnection -> NO_CONNECTION
        is RedeemOutcome.Failure -> when (outcome.kind) {
            FailureKind.Network -> NO_CONNECTION
            FailureKind.Auth -> when (outcome.detail) {
                TillService.DETAIL_TILL_CLOCK -> TILL_CLOCK
                TillService.DETAIL_TILL_SIGNATURE -> TILL_SIGNATURE
                else -> "Sign in again to use the till"
            }
            FailureKind.Server -> "Server error — payment not confirmed. Retry"
        }
    }
}

/** Result of [TillStore.checkUnresolvedOrder]. */
sealed interface OrderCheck {
    data object NothingUnresolved : OrderCheck
    /** The server has the order as paid: it is settled and the till moved on to a new order. */
    data class Paid(val payment: TillPayment) : OrderCheck
    /** The order was paid and then refunded: settled, a new order id is needed. */
    data class Refunded(val payment: TillPayment) : OrderCheck
    /** Not among the recent payments. Still unresolved: only the cashier can abandon it. */
    data object NotFound : OrderCheck
    data class Failed(val message: String) : OrderCheck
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
 *
 * **Unresolved orders:** before a redeem is sent, the order (till id, order id, total, kid, ctr;
 * never the QR) is committed to device storage ([TillDevice.unresolvedOrder]). It is cleared only by
 * a definitive answer (approved, ORDER_ALREADY_PAID, ALREADY_REVERSED, INSUFFICIENT_BALANCE, or any
 * decline when no earlier attempt was in doubt). While it exists — including after a process death,
 * a crash or a re-login — the order id is reused, and [newOrder] and [register] refuse to drop it
 * unless the cashier explicitly abandons it ([abandonUnresolvedOrder], ideally after
 * [checkUnresolvedOrder]).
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

    /** The order whose payment outcome is unknown (also restored after a restart), or null. */
    var unresolvedOrder by mutableStateOf<UnresolvedOrder?>(null)
        private set
    val hasUnresolvedOrder: Boolean get() = unresolvedOrder != null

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

    init {
        restoreUnresolvedOrder()
    }

    /** Re-adopts the device's unresolved order when it belongs to the till registered here. */
    private fun restoreUnresolvedOrder() {
        val till = tillId ?: return
        val order = runCatching { device.unresolvedOrder }.getOrNull()?.takeIf { it.tillId == till } ?: return
        currentOrderId = order.orderId
        unresolvedOrder = order
        walletLog("till unresolved order restored order=${order.orderId} kid=${order.kid} ctr=${order.ctr} till=$till")
    }

    // -- registration ---------------------------------------------------------------------------

    /**
     * POST /tills/register for (eid, vendor), then syncs the menu. Refused (ORDER_UNRESOLVED) while
     * this till has an unresolved order: re-registering would start a new order.
     */
    suspend fun register(eid: Long, vendorId: String): WalletResult<TillRegisterResponse> {
        if (unresolvedOrder != null) {
            errorMessage = TillMessages.forCode(ORDER_UNRESOLVED)
            return WalletResult.Declined(ORDER_UNRESOLVED, null)
        }
        isBusy = true
        try {
            val wasSynced = clock.isSynced
            var result = service.register(registerRequest(eid, vendorId))
            if (result is WalletResult.Declined && result.code == "BAD_REQUEST" && !wasSynced && clock.isSynced) {
                // The proof's ts came from a wrong wall clock; the reply's Date header just synced the
                // till clock, so sign a fresh proof once.
                result = service.register(registerRequest(eid, vendorId))
            }
            when (result) {
                is WalletResult.Approved -> {
                    withContext(io) { device.setRegistration(result.value.tillId, eid, vendorId) }
                    result.value.serverTimeMs?.let { clock.sync(it) }
                    tillId = result.value.tillId
                    info = null
                    resetOrder()
                    // Another staff user's unresolved order on this device (same till row) carries on.
                    restoreUnresolvedOrder()
                    walletLog("till registered till=${result.value.tillId} eid=$eid")
                    sync()
                }
                is WalletResult.Declined -> errorMessage = TillMessages.forCode(result.code)
                is WalletResult.Failure -> errorMessage = TillMessages.forOutcome(RedeemOutcome.Failure(result.kind, result.detail))
            }
            return result
        } finally {
            isBusy = false
        }
    }

    private suspend fun registerRequest(eid: Long, vendorId: String): TillRegisterRequest {
        val ts = clock.nowSeconds() ?: Math.floorDiv(wallClockMs(), 1000L)
        return withContext(io) {
            val deviceId = device.deviceId
            val pub = signer.publicKeyRaw()
            val pop = signer.signRaw("RVRTILL1|${userID.lowercase()}|$deviceId|$ts".encodeToByteArray())
            TillRegisterRequest(eid = eid, vendorId = vendorId, deviceId = deviceId, publicKey = b64(pub), ts = ts, popSig = b64(pop))
        }
    }

    /**
     * Forgets this device's till registration for the user. Returns false (and does nothing) while
     * an order is unresolved.
     */
    fun unregister(): Boolean {
        if (unresolvedOrder != null) {
            errorMessage = TillMessages.forCode(ORDER_UNRESOLVED)
            return false
        }
        device.clearRegistration()
        tillId = null
        info = null
        resetOrder()
        return true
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
            is WalletResult.Failure -> errorMessage = TillMessages.forOutcome(RedeemOutcome.Failure(result.kind, result.detail))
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
     * Starts a new order: clears the basket and issues a new order id. Returns false (and keeps the
     * order) while a redeem is in flight or the order is unresolved (no connection / server error):
     * its id must be reused so a lost-but-committed payment can't be charged twice. Use
     * [checkUnresolvedOrder], or [abandonUnresolvedOrder] after the cashier confirms.
     */
    fun newOrder(): Boolean {
        if (redeemState == RedeemState.Processing) return false
        if (unresolvedOrder != null) return false
        resetOrder()
        return true
    }

    /**
     * Drops the unresolved order and starts a new one. Only on an explicit cashier decision (the
     * customer confirms they weren't charged, e.g. after [checkUnresolvedOrder] found nothing).
     */
    suspend fun abandonUnresolvedOrder() {
        if (redeemState == RedeemState.Processing) return
        val order = unresolvedOrder ?: return
        walletLog("till unresolved order abandoned order=${order.orderId} kid=${order.kid} ctr=${order.ctr}")
        withContext(io) { device.clearUnresolvedOrder() }
        unresolvedOrder = null
        resetOrder()
    }

    /**
     * Looks the unresolved order up in GET /tills/payments. Paid or refunded settles it (and starts
     * a new order); not found leaves it unresolved.
     */
    suspend fun checkUnresolvedOrder(limit: Int = UNRESOLVED_CHECK_LIMIT): OrderCheck {
        val order = unresolvedOrder ?: return OrderCheck.NothingUnresolved
        return when (val r = loadPayments(limit)) {
            is WalletResult.Approved -> {
                val payment = r.value.firstOrNull { it.orderId == order.orderId }
                when {
                    payment == null -> OrderCheck.NotFound
                    unresolvedOrder?.orderId != order.orderId -> OrderCheck.NothingUnresolved
                    else -> {
                        withContext(io) { device.clearUnresolvedOrder() }
                        unresolvedOrder = null
                        resetOrder()
                        walletLog("till unresolved order settled order=${order.orderId} payment=${payment.paymentId} status=${payment.status}")
                        if (payment.status == "reversed") OrderCheck.Refunded(payment) else OrderCheck.Paid(payment)
                    }
                }
            }
            is WalletResult.Declined -> OrderCheck.Failed(TillMessages.forCode(r.code))
            is WalletResult.Failure -> OrderCheck.Failed(TillMessages.forOutcome(RedeemOutcome.Failure(r.kind, r.detail)))
        }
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
        val till = tillId ?: return finish(attempt, RedeemOutcome.Failure(FailureKind.Auth, "till not registered"))
        redeemState = RedeemState.Processing
        // An earlier attempt for this order whose outcome is still unknown.
        val prior = unresolvedOrder?.takeIf { it.tillId == till && it.orderId == attempt.orderId }
        val marker = UnresolvedOrder(till, attempt.orderId, attempt.total, attempt.kid, attempt.ctr)
        val saved = withContext(io) { runCatching { device.saveUnresolvedOrder(marker) }.getOrDefault(false) }
        if (!saved) return finish(attempt, RedeemOutcome.Declined(STORAGE_ERROR, null))
        unresolvedOrder = marker
        val outcome = try {
            service.redeem(attempt.qr, attempt.total, attempt.orderId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Outcome unknown: the order stays unresolved.
            redeemState = RedeemState.Done(RedeemOutcome.NoConnection, TillMessages.NO_CONNECTION)
            throw e
        } catch (e: Exception) {
            RedeemOutcome.Failure(FailureKind.Server, e.javaClass.simpleName)
        }
        settleUnresolved(outcome, prior)
        return finish(attempt, outcome)
    }

    /** Clears or keeps the unresolved marker after a redeem reply (see the class doc). */
    private suspend fun settleUnresolved(outcome: RedeemOutcome, prior: UnresolvedOrder?) {
        val uncertain = outcome is RedeemOutcome.NoConnection ||
            (outcome is RedeemOutcome.Failure && outcome.kind != FailureKind.Auth) // 401s never reach the ledger
        val resolved = outcome is RedeemOutcome.Approved ||
            (outcome is RedeemOutcome.Declined && outcome.code in RESOLVING_DECLINES)
        when {
            uncertain -> Unit
            resolved || prior == null -> {
                withContext(io) { device.clearUnresolvedOrder() }
                unresolvedOrder = null
            }
            else -> {
                // This attempt was declined before the ledger, but an earlier one is still in doubt.
                withContext(io) { device.saveUnresolvedOrder(prior) }
                unresolvedOrder = prior
            }
        }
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
        const val ORDER_UNRESOLVED = "ORDER_UNRESOLVED"
        const val STORAGE_ERROR = "STORAGE_ERROR"
        const val UNRESOLVED_CHECK_LIMIT = 100

        /**
         * Declines that settle the order: it was paid (ORDER_ALREADY_PAID), paid and refunded
         * (ALREADY_REVERSED), or redeem reached the balance step after the order check
         * (INSUFFICIENT_BALANCE, CONTRACT section 2 steps 7–8), so no earlier attempt was charged.
         */
        val RESOLVING_DECLINES = setOf("ORDER_ALREADY_PAID", "ALREADY_REVERSED", "INSUFFICIENT_BALANCE")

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
                // The HTTP Date header syncs the till clock when it has no anchor (after a reboot) or
                // when the server rejected our x-till-ts as out of sync.
                onServerTime = { serverMs, outOfSync -> if (outOfSync || !clock.isSynced) clock.sync(serverMs) },
            )
            return TillStore(userID, service, keys.till, device, clock)
        }
    }
}
