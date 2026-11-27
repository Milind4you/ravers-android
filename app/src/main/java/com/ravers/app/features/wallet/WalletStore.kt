package com.ravers.app.features.wallet

import com.ravers.app.core.wallet.HistoryItem

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.wallet.AdminReceipt
import com.ravers.app.core.wallet.AdminReceiveRequest
import com.ravers.app.core.wallet.AndroidClockSources
import com.ravers.app.core.wallet.DeviceKeyManager
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.KeyRegisterRequest
import com.ravers.app.core.wallet.KeyRegisterResponse
import com.ravers.app.core.wallet.LockScreenRequiredException
import com.ravers.app.core.wallet.OpenEvent
import com.ravers.app.core.wallet.PayerAuthMode
import com.ravers.app.core.wallet.PayerKeyStore
import com.ravers.app.core.wallet.PayerSigningSession
import com.ravers.app.core.wallet.PendingPayment
import com.ravers.app.core.wallet.PendingReconciler
import com.ravers.app.core.wallet.QrPayload
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.ServerClock
import com.ravers.app.core.wallet.SharedPrefsWalletKv
import com.ravers.app.core.wallet.TopupCompleteResponse
import com.ravers.app.core.wallet.TopupResponse
import com.ravers.app.core.wallet.WalletKeyInvalidatedException
import com.ravers.app.core.wallet.WalletLocalState
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.core.wallet.WalletSnapshot
import com.ravers.app.features.till.TillMessages
import com.ravers.app.services.CommerceService
import com.ravers.app.services.TokenSpending
import com.ravers.app.services.WalletRoles
import com.ravers.app.services.WalletService
import com.ravers.app.services.WalletServicing
import com.ravers.app.services.walletLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.Signature
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext

/** State of the payer key as far as this device knows. */
enum class WalletKeyState {
    /** No key, or a key the server hasn't confirmed for this user: run the registration prompt. */
    NeedsRegistration,
    Registered,
    /** The old key was invalidated (new biometrics / lock screen change) and deleted: register again. */
    Invalidated,
    /** The device has no secure lock screen. */
    LockScreenRequired,
    /**
     * The device-wide payer key belongs to another account signed in on this phone (the server
     * answered FORBIDDEN). It is never deleted silently; the user may choose to take it over with
     * `prepareKeyRegistration(replaceOtherAccountsKey = true)`, which makes the other account
     * register again.
     */
    InUseByAnotherAccount,
}

/** Why the wallet can't sign a payment QR right now. */
enum class NotReadyReason {
    NoWallet,
    KeyNotRegistered,
    KeyInvalidated,
    LockScreenRequired,
    /** Never synced, or rebooted since: "Connect once to get ready". */
    ClockNotSynced,
    Frozen,
    NoBalance,
    InvalidAmount,
    InsufficientBalance,
    StorageError,
}

/**
 * "Ready to pay offline": key registered + clock synced + available balance > 0 + wallet not frozen.
 * [balance] is the sum of the lots still unexpired by the server-anchored clock.
 */
data class OfflineReadiness(
    val keyRegistered: Boolean,
    val clockSynced: Boolean,
    val balance: Long,
    val pending: Long,
    val frozen: Boolean,
) {
    /** Unexpired lot balance minus QRs signed here that the server hasn't shown yet. */
    val available: Long get() = (balance - pending).coerceAtLeast(0)
    val isReady: Boolean get() = keyRegistered && clockSynced && available > 0 && !frozen

    /** The first blocking reason, or null when ready. */
    val reason: NotReadyReason?
        get() = when {
            frozen -> NotReadyReason.Frozen
            !keyRegistered -> NotReadyReason.KeyNotRegistered
            !clockSynced -> NotReadyReason.ClockNotSynced
            available <= 0 -> NotReadyReason.NoBalance
            else -> null
        }
}

/**
 * Key registration prompt: the UI runs BiometricPrompt per [mode] (CryptoObject = [signature]),
 * then calls [WalletStore.finishKeyRegistration]. The proof-of-possession signs
 * `RVRKEY1|<user_id>|<ts>` with the new key.
 */
class KeyRegistrationPrompt internal constructor(
    val mode: PayerAuthMode,
    val signature: Signature?,
    internal val publicKey: ByteArray,
    internal val ts: Long,
    internal val message: ByteArray,
)

/**
 * A payment waiting for user authentication. Its counter is already reserved and committed.
 * The UI runs BiometricPrompt per [mode] (CryptoObject = [signature]) and then calls
 * [WalletStore.finishPayment]. Each request signs at most once.
 */
class PaymentAuthRequest internal constructor(
    val amount: Long,
    val mode: PayerAuthMode,
    val signature: Signature?,
    internal val walletId: UUID,
    internal val kid: Long,
    internal val ctr: Long,
) {
    internal val used = AtomicBoolean(false)
}

sealed interface PaymentPreparation {
    data class Ready(val request: PaymentAuthRequest) : PaymentPreparation
    data class NotReady(val reason: NotReadyReason) : PaymentPreparation
}

/** A signed payment QR. [qr] is shown on screen only: never log or persist it. */
class PaymentQr internal constructor(
    val qr: String,
    /** Always 0: the till decides which event the payment belongs to. */
    val eid: Long,
    val amount: Long,
    val kid: Long,
    val ctr: Long,
    /** Signed ts (server-corrected unix seconds). */
    val signedAt: Long,
) {
    /** The pay screen counts down from 120 s after the signed ts. */
    val expiresAt: Long get() = signedAt + QR_DISPLAY_SECONDS

    override fun toString(): String = "PaymentQr(eid=$eid, amount=$amount, kid=$kid, ctr=$ctr, signedAt=$signedAt)"

    companion object {
        const val QR_DISPLAY_SECONDS = 120L
    }
}

/** Outcome of an admin Receive Tokens scan. */
sealed interface ReceiveResult {
    data class Approved(val amount: Long, val replay: Boolean = false) : ReceiveResult
    data class Declined(val message: String) : ReceiveResult
    /**
     * No reply (offline, timeout, 5xx): the receipt may have committed. Never "nothing was taken": the
     * admin retries the same code (same order id, so a committed receipt replays) or checks Received.
     */
    data class Unknown(val message: String) : ReceiveResult
}

/** Where the admin Receive Tokens screen is: amount → scan → checking → result. */
enum class ReceiveStep { Amount, Scan, Working, Done }

sealed interface PaymentSigningResult {
    data class Signed(val qr: PaymentQr) : PaymentSigningResult
    data class Failed(val reason: NotReadyReason?, val message: String) : PaymentSigningResult
}

/**
 * Wallet UI state (CONTRACT section 4): balances per event, history, pending local payments, the
 * "ready to pay offline" status and the pay flow (counter → sign → QR).
 *
 * All Compose state is written on the caller's thread; Keystore and disk work runs on [io].
 */
class WalletStore(
    private val userID: String,
    private val service: WalletServicing,
    private val keys: PayerKeyStore,
    private val local: WalletLocalState,
    private val clock: ServerClock,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val io: CoroutineContext = Dispatchers.IO,
    private val spender: TokenSpending = CommerceService(userID),
    /** `public.wallet_role()`; [WalletRoles.None] (always a user) unless one is given. */
    private val roles: WalletRoles = WalletRoles.None,
) {
    var snapshot by mutableStateOf(local.cachedWallet)
        private set
    /** True when [snapshot] came from this session's GET /wallet (not only the cache). */
    var isCurrent by mutableStateOf(false)
        private set
    var events by mutableStateOf<List<OpenEvent>>(emptyList())
        private set
    var pending by mutableStateOf(local.pending)
        private set
    var keyState by mutableStateOf(WalletKeyState.NeedsRegistration)
        private set
    var clockSynced by mutableStateOf(clock.isSynced)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var isWorking by mutableStateOf(false)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    /** The QR currently on screen, if any. */
    var activeQr by mutableStateOf<PaymentQr?>(null)
        private set
    /**
     * This account's role from the server (`wallet_role()`), refreshed on every wallet load; [WalletRole.User]
     * until then, on any error and after sign-out. Only gates organizer UI: the server re-checks every admin call.
     */
    var role by mutableStateOf(local.cachedRole?.let(WalletRole::parse) ?: WalletRole.User)
        private set

    // Admin Receive Tokens flow. Kept here (the session outlives screen recreation) rather than in the
    // composable, so rotation / theme changes never lose an in-flight or unconfirmed receive. Memory only:
    // the scanned code is never saved or logged, and a process restart forgets it (restoreReceive).
    var receiveStep by mutableStateOf(ReceiveStep.Amount)
        private set
    var receiveAmountText by mutableStateOf("")
        private set
    /** The last receive's outcome; null on the Done step means it is unknown (lost to a restart). */
    var receiveResult by mutableStateOf<ReceiveResult?>(null)
        private set
    /** The scanned code, kept only while its outcome is unconfirmed (for RETRY). */
    private var receiveQr: String? = null
    /** The party of [receiveQr]'s receive, so RETRY charges the same party. */
    private var receiveEid: Int = 0
    var hasReceiveQr by mutableStateOf(false)
        private set
    /** This admin's recent receipts (GET /wallet/admin/receipts), newest first. */
    var receipts by mutableStateOf<List<AdminReceipt>>(emptyList())
        private set

    private val gate = Mutex()

    init {
        runCatching { refreshKeyState() }
    }

    // -- loading ---------------------------------------------------------------------------------

    /**
     * GET /wallet: balances, history, clock sync, pending reconciliation and freeze handling, then the
     * role ([role]) unless [refreshRole] is false (the pay screen's charge polling).
     */
    suspend fun load(refreshRole: Boolean = true): WalletResult<WalletSnapshot> {
        isLoading = true
        try {
            val result = gate.withLock { service.wallet() }
            when (result) {
                is WalletResult.Approved -> apply(result.value)
                is WalletResult.Declined -> loadError = WalletMessages.forCode(result.code, result.message)
                is WalletResult.Failure -> loadError = WalletMessages.forFailure(result.kind)
            }
            clockSynced = clock.isSynced
            if (refreshRole) refreshRole()
            return result
        } finally {
            isLoading = false
        }
    }

    /** `public.wallet_role()` into [role]; any error reads as [WalletRole.User]. */
    suspend fun refreshRole() {
        role = when (val r = roles.walletRole()) {
            is WalletResult.Approved -> WalletRole.parse(r.value).also { local.cachedRole = r.value }
            // A refusal means "not an organizer"; a network failure keeps the saved role.
            is WalletResult.Declined -> WalletRole.User.also { local.cachedRole = null }
            else -> local.cachedRole?.let(WalletRole::parse) ?: WalletRole.User
        }
    }

    /** Sign-out: forget the role (the next account starts as a user until its own load). */
    fun signedOut() {
        role = WalletRole.User
        local.cachedRole = null
        receipts = emptyList()
        resetReceive()
    }

    private suspend fun apply(w: WalletSnapshot) {
        w.serverTimeMs?.let { clock.sync(it) }
        snapshot = w
        isCurrent = true
        loadError = null
        withContext(io) {
            local.cachedWallet = w
            local.setWalletId(w.walletId)
            local.reconcile(w.history, clock.nowSeconds(), PendingReconciler.Window.of(w))
        }
        pending = local.pending
        if (w.isFrozen) {
            // Freezing revokes every key and unfreezing never restores them: drop ours now. The
            // Keystore alias is device-wide, so the key is deleted only when THIS user owns it; a
            // key another account registered on this phone stays.
            withContext(io) {
                val pub = keys.publicKeyRaw()
                val owns = pub != null && local.ownsKey(b64(pub))
                if (owns || local.kid != null) walletLog("wallet frozen: dropping local key kid=${local.kid} owned=$owns")
                if (owns) {
                    keys.delete()
                    local.setGeneratedKey(null)
                }
                if (local.kid != null) local.clearRegistration()
            }
        }
        refreshKeyState()
    }

    /** GET /wallet/events (events open for top-up). */
    suspend fun loadEvents(): WalletResult<List<OpenEvent>> {
        val result = service.events()
        return when (result) {
            is WalletResult.Approved -> {
                events = result.value.events
                WalletResult.Approved(result.value.events)
            }
            is WalletResult.Declined -> result
            is WalletResult.Failure -> result
        }
    }

    /** Wallet + events. */
    suspend fun refresh() {
        load()
        loadEvents()
    }

    // -- key registration ------------------------------------------------------------------------

    /** Recomputes [keyState] from the Keystore and local registration. */
    fun refreshKeyState() {
        val pub = keys.publicKeyRaw()
        val kid = local.kid
        keyState = when {
            keyState == WalletKeyState.InUseByAnotherAccount && pub != null && !local.ownsKey(b64(pub)) ->
                WalletKeyState.InUseByAnotherAccount
            keyState == WalletKeyState.Invalidated && (pub == null || kid == null) -> WalletKeyState.Invalidated
            keyState == WalletKeyState.LockScreenRequired && pub == null -> WalletKeyState.LockScreenRequired
            pub == null || kid == null -> WalletKeyState.NeedsRegistration
            local.registeredPublicKey != b64(pub) -> WalletKeyState.NeedsRegistration
            else -> WalletKeyState.Registered
        }
    }

    /**
     * Creates the payer key if needed and prepares the proof-of-possession signature.
     * Returns null (and updates [keyState]) when no lock screen is set, or when the device key is
     * known to belong to another account ([WalletKeyState.InUseByAnotherAccount]) and
     * [replaceOtherAccountsKey] is false. Pass true only after the user confirmed taking this phone
     * over for their account: the other account's key is then replaced.
     */
    suspend fun prepareKeyRegistration(replaceOtherAccountsKey: Boolean = false): KeyRegistrationPrompt? {
        val ts = clock.nowSeconds() ?: Math.floorDiv(wallClockMs(), 1000L)
        return try {
            withContext(io) {
                var pub = keys.publicKeyRaw()
                if (pub == null || (local.kid != null && local.registeredPublicKey != b64(pub))) {
                    local.clearRegistration()
                }
                if (pub != null && !local.ownsKey(b64(pub))) {
                    if (replaceOtherAccountsKey) {
                        walletLog("payer key: replacing another account's device key")
                        pub = null // generate() deletes the old key
                    } else if (keyState == WalletKeyState.InUseByAnotherAccount) {
                        return@withContext null
                    }
                }
                if (pub == null) pub = generateOwnedKey()
                val session = try {
                    keys.beginSigning()
                } catch (e: WalletKeyInvalidatedException) {
                    // A permanently invalidated key is useless to every account: replace it.
                    keys.delete()
                    local.clearRegistration()
                    pub = generateOwnedKey()
                    keys.beginSigning()
                }
                val message = "RVRKEY1|${userID.lowercase()}|$ts".encodeToByteArray()
                KeyRegistrationPrompt(session.mode, session.signature, pub, ts, message)
            }
        } catch (e: LockScreenRequiredException) {
            keyState = WalletKeyState.LockScreenRequired
            null
        }
    }

    /** Signs the proof after authentication and registers the key (POST /wallet/keys). */
    suspend fun finishKeyRegistration(
        prompt: KeyRegistrationPrompt,
        signature: Signature? = prompt.signature,
    ): WalletResult<KeyRegisterResponse> {
        isWorking = true
        try {
            val pop = try {
                withContext(io) { keys.signRaw(signature, prompt.message) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: WalletKeyInvalidatedException) {
                invalidateKey()
                return WalletResult.Declined("KEY_INVALIDATED", WalletMessages.KEY_INVALIDATED)
            } catch (e: Exception) {
                return WalletResult.Declined("AUTH_REQUIRED", WalletMessages.AUTH_REQUIRED)
            }
            val request = KeyRegisterRequest(publicKey = b64(prompt.publicKey), platform = "android", ts = prompt.ts, popSig = b64(pop))
            val result = service.registerKey(request)
            when (result) {
                is WalletResult.Approved -> {
                    val r = result.value
                    withContext(io) { local.setRegistration(r.walletId, r.kid, b64(prompt.publicKey)) }
                    r.serverTimeMs?.let { clock.sync(it) }
                    clockSynced = clock.isSynced
                    keyState = WalletKeyState.Registered
                    walletLog("key registered kid=${r.kid}")
                }
                is WalletResult.Declined -> {
                    walletLog("key registration declined code=${result.code}")
                    if (result.code == "FORBIDDEN") {
                        val pubB64 = b64(prompt.publicKey)
                        if (withContext(io) { local.ownsKey(pubB64) }) {
                            // Our own key, revoked on the server: replace it.
                            withContext(io) {
                                if (keys.publicKeyRaw()?.let { b64(it) } == pubB64) keys.delete()
                                local.setGeneratedKey(null)
                                local.clearRegistration()
                            }
                            keyState = WalletKeyState.NeedsRegistration
                        } else {
                            // Registered by another account on this phone: never delete it silently.
                            keyState = WalletKeyState.InUseByAnotherAccount
                        }
                    }
                }
                is WalletResult.Failure -> Unit
            }
            return result
        } finally {
            isWorking = false
        }
    }

    private suspend fun invalidateKey() {
        walletLog("payer key invalidated kid=${local.kid}")
        withContext(io) {
            keys.delete()
            local.setGeneratedKey(null)
            local.clearRegistration()
        }
        keyState = WalletKeyState.Invalidated
    }

    /** Generates a new device key (replacing any old one) and records that this user owns it. */
    private fun generateOwnedKey(): ByteArray = keys.generate().also { local.setGeneratedKey(b64(it)) }

    // -- readiness ------------------------------------------------------------------------------

    fun readiness(): OfflineReadiness {
        val w = snapshot
        val nowMs = clock.nowMs()
        // Lots the server-anchored clock says have expired are no longer spendable; with no
        // anchor the clock isn't synced and readiness is false anyway.
        val spendable = if (w == null || nowMs == null) 0L else w.lots
            .filter { lot -> PendingReconciler.parseEpochSeconds(lot.expiresAt)?.let { it * 1000 > nowMs } == true }
            .fold(0L) { acc, lot -> Math.addExact(acc, lot.remaining) }
        return OfflineReadiness(
            keyRegistered = keyState == WalletKeyState.Registered && local.kid != null,
            clockSynced = clock.isSynced,
            balance = spendable,
            pending = pending.fold(0L) { acc, p -> Math.addExact(acc, p.amount) },
            frozen = w?.isFrozen == true,
        )
    }

    /**
     * Milliseconds (on the server-anchored clock) until the next lot that still has tokens left
     * expires, or null with no anchor / nothing left to expire. Screens use it to re-evaluate
     * [readiness] at that instant so an expiring lot stops showing as spendable.
     */
    fun msUntilNextExpiry(): Long? {
        val nowMs = clock.nowMs() ?: return null
        return snapshot?.lots.orEmpty()
            .filter { it.remaining > 0 }
            .mapNotNull { PendingReconciler.parseEpochSeconds(it.expiresAt) }
            .map { it * 1000 - nowMs }
            .filter { it > 0 }
            .minOrNull()
    }

    // -- top-up ---------------------------------------------------------------------------------

    suspend fun createTopup(amount: Long): WalletResult<TopupResponse> {
        if (amount <= 0) return WalletResult.Declined("BAD_REQUEST", "Enter an amount")
        return service.createTopup(amount)
    }

    /** Dummy gateway: completes the top-up and reloads the wallet. */
    suspend fun completeTopup(topupId: String): WalletResult<TopupCompleteResponse> {
        val result = service.completeTopup(topupId)
        if (result is WalletResult.Approved) load()
        return result
    }

    /** Create + complete in one go (the dummy gateway sheet's "Pay"). */
    suspend fun topUp(amount: Long): WalletResult<TopupCompleteResponse> {
        isWorking = true
        try {
            return when (val created = createTopup(amount)) {
                is WalletResult.Approved -> completeTopup(created.value.topupId)
                is WalletResult.Declined -> created
                is WalletResult.Failure -> created
            }
        } finally {
            isWorking = false
        }
    }

    // -- pay ------------------------------------------------------------------------------------

    /**
     * Step 1 of paying: checks readiness, starts a signing session and reserves the counter
     * (incremented and committed to disk before anything is signed).
     */
    suspend fun preparePayment(amount: Long): PaymentPreparation {
        if (amount <= 0) return PaymentPreparation.NotReady(NotReadyReason.InvalidAmount)
        if (keyState == WalletKeyState.Invalidated) return PaymentPreparation.NotReady(NotReadyReason.KeyInvalidated)
        if (keyState == WalletKeyState.LockScreenRequired) return PaymentPreparation.NotReady(NotReadyReason.LockScreenRequired)
        val w = snapshot ?: return PaymentPreparation.NotReady(NotReadyReason.NoWallet)
        val wid = w.walletId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: local.walletId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return PaymentPreparation.NotReady(NotReadyReason.NoWallet)
        val ready = readiness()
        ready.reason?.let { return PaymentPreparation.NotReady(it) }
        if (amount > ready.available) return PaymentPreparation.NotReady(NotReadyReason.InsufficientBalance)
        val kid = local.kid ?: return PaymentPreparation.NotReady(NotReadyReason.KeyNotRegistered)

        val session: PayerSigningSession = try {
            withContext(io) { keys.beginSigning() }
        } catch (e: WalletKeyInvalidatedException) {
            invalidateKey()
            return PaymentPreparation.NotReady(NotReadyReason.KeyInvalidated)
        }
        val ctr = try {
            withContext(io) { local.nextCounter(wallClockMs()) }
        } catch (e: IllegalStateException) {
            return PaymentPreparation.NotReady(NotReadyReason.StorageError)
        }
        return PaymentPreparation.Ready(PaymentAuthRequest(amount, session.mode, session.signature, wid, kid, ctr))
    }

    /**
     * Step 2, after the user authenticated: builds the payload with the current server-corrected
     * time, signs it (low-S), records a pending −amount and returns the QR. The counter is never
     * reused, whatever happens here.
     */
    suspend fun finishPayment(request: PaymentAuthRequest, signature: Signature? = request.signature): PaymentSigningResult {
        if (!request.used.compareAndSet(false, true)) {
            return PaymentSigningResult.Failed(null, "This payment was already signed. Start a new one.")
        }
        val ts = clock.nowSeconds()
            ?: return PaymentSigningResult.Failed(NotReadyReason.ClockNotSynced, WalletMessages.CLOCK)
        val payload = QrPayload(eid = PAYER_QR_EID, wid = request.walletId, kid = request.kid, ctr = request.ctr, amt = request.amount, ts = ts)
        val sig = try {
            withContext(io) { keys.signRaw(signature, payload.signedBytes()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: WalletKeyInvalidatedException) {
            invalidateKey()
            return PaymentSigningResult.Failed(NotReadyReason.KeyInvalidated, WalletMessages.KEY_INVALIDATED)
        } catch (e: Exception) {
            return PaymentSigningResult.Failed(null, WalletMessages.AUTH_REQUIRED)
        }
        val qr = payload.toQr(sig)
        val entry = PendingPayment(kid = request.kid, ctr = request.ctr, amount = request.amount, ts = ts)
        withContext(io) { local.addPending(entry) }
        pending = local.pending
        walletLog("payment qr signed kid=${request.kid} ctr=${request.ctr}")
        return PaymentSigningResult.Signed(PaymentQr(qr, PAYER_QR_EID, request.amount, request.kid, request.ctr, ts)).also {
            activeQr = it.qr
        }
    }

    /** Seconds the on-screen QR has left (0 when expired), or null when the clock isn't synced. */
    fun secondsLeft(qr: PaymentQr): Long? = clock.nowSeconds()?.let { (qr.expiresAt - it).coerceAtLeast(0) }

    /** The pay screen's Done: hides the QR (it stays pending until GET /wallet settles it). */
    /**
     * Asks the server (GET /wallet) whether the till has charged [qr]: returns its history row,
     * matched exactly by (kid, ctr), or null when not yet charged or the phone is offline.
     */
    suspend fun findCharge(qr: PaymentQr): HistoryItem? {
        val r = load(refreshRole = false)
        if (r !is WalletResult.Approved) return null
        return r.value.history.firstOrNull { it.isQrCharge && it.kid == qr.kid && it.ctr == qr.ctr }
    }

    fun dismissQr() {
        activeQr = null
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    // -- pay with tokens (orders and tickets) -----------------------------------------------------

    /** Pays an order with Rave Tokens. A `{ok:false, code}` reply is [WalletResult.Declined]. */
    suspend fun payOrderWithTokens(orderId: String): WalletResult<SpendResult> =
        spend { spender.spendTokensForOrder(orderId) }

    /** Pays a ticket with Rave Tokens. A `{ok:false, code}` reply is [WalletResult.Declined]. */
    suspend fun payTicketWithTokens(ticketId: String): WalletResult<SpendResult> =
        spend { spender.spendTokensForTicket(ticketId) }

    private suspend fun spend(call: suspend () -> WalletResult<SpendResult>): WalletResult<SpendResult> {
        isWorking = true
        try {
            val result = call()
            if (result is WalletResult.Approved) {
                val r = result.value
                if (!r.ok) {
                    val code = r.code ?: "BAD_REQUEST"
                    return WalletResult.Declined(code, WalletMessages.forCode(code))
                }
                load() // the server balance changed
            }
            return result
        } finally {
            isWorking = false
        }
    }

    // -- admin Receive Tokens ----------------------------------------------------------------------

    /**
     * Organizers only: charges the payer's Pay QR [qr] (scanned, never logged) for [amount] tokens to
     * RAVERS.IN at party [eid] (the server refuses a party the caller does not admin, or one not open; a
     * non-positive [eid] is refused here without a call). The order id comes from the QR itself, so re-scanning
     * the same code after a lost reply replays the first result instead of reading as used. The admin's own
     * balance never changes.
     */
    suspend fun receive(qr: String, amount: Long, eid: Int): ReceiveResult {
        if (amount <= 0) return ReceiveResult.Declined("Enter an amount")
        if (eid <= 0) return ReceiveResult.Declined(WalletMessages.RECEIVE_NO_PARTY)
        isWorking = true
        try {
            val result = service.adminReceive(AdminReceiveRequest(qr = qr, amount = amount, orderId = receiveOrderId(qr), eid = eid))
            return when (result) {
                is WalletResult.Approved -> {
                    val r = result.value
                    if (r.status == "APPROVED") {
                        walletLog("admin receive approved receipt=${r.receiptId} replay=${r.replay}")
                        ReceiveResult.Approved(r.amount ?: amount, r.replay)
                    } else {
                        val code = r.code ?: "BAD_REQUEST"
                        walletLog("admin receive declined code=$code")
                        ReceiveResult.Declined(WalletMessages.forReceiveCode(code, r.message))
                    }
                }
                is WalletResult.Declined -> {
                    // Not an admin of this party, or revoked meanwhile: let the server decide the role again.
                    if (result.code == "NOT_ADMIN") refreshRole()
                    ReceiveResult.Declined(WalletMessages.forReceiveCode(result.code, result.message))
                }
                is WalletResult.Failure -> when (result.kind) {
                    // The request never got past auth: nothing can have been taken.
                    FailureKind.Auth -> ReceiveResult.Declined(WalletMessages.forFailure(result.kind))
                    FailureKind.Network, FailureKind.Server -> {
                        walletLog("admin receive unconfirmed kind=${result.kind}")
                        ReceiveResult.Unknown(WalletMessages.RECEIVE_UNCONFIRMED)
                    }
                }
            }
        } finally {
            isWorking = false
        }
    }

    fun setReceiveAmount(text: String) {
        receiveAmountText = text
    }

    fun showReceiveStep(step: ReceiveStep) {
        receiveStep = step
    }

    /** Back to the amount step; forgets the last result and code. */
    fun resetReceive() {
        receiveStep = ReceiveStep.Amount
        receiveResult = null
        keepReceiveQr(null)
    }

    private fun keepReceiveQr(qr: String?) {
        receiveQr = qr
        hasReceiveQr = qr != null
    }

    /**
     * Charges the scanned [qr] for [receiveAmountText] at party [eid] and records the outcome in the store (the
     * caller runs this in the session scope, so a recreated screen still sees it). The code (and its party) is
     * kept only while the outcome is unknown.
     */
    suspend fun submitReceive(qr: String, eid: Int) {
        val amount = receiveAmountText.toLongOrNull() ?: 0L
        keepReceiveQr(qr)
        receiveEid = eid
        receiveResult = null
        receiveStep = ReceiveStep.Working
        val r = receive(qr, amount, eid)
        receiveResult = r
        when (r) {
            is ReceiveResult.Approved -> { receiveAmountText = ""; keepReceiveQr(null) }
            is ReceiveResult.Declined -> keepReceiveQr(null)
            is ReceiveResult.Unknown -> Unit
        }
        receiveStep = ReceiveStep.Done
        loadReceipts()
    }

    /** RETRY after an unconfirmed outcome: the same code (so the same order id), amount and party. */
    suspend fun retryReceive() {
        val qr = receiveQr ?: return
        submitReceive(qr, receiveEid)
    }

    /**
     * After a process restart the store is fresh: if the screen had already scanned ([savedStep] Working or
     * Done), the outcome is unknown, so show it as not confirmed (check Received), never as "nothing taken".
     */
    fun restoreReceive(savedStep: ReceiveStep) {
        if (receiveStep == ReceiveStep.Amount && (savedStep == ReceiveStep.Working || savedStep == ReceiveStep.Done)) {
            receiveResult = null
            keepReceiveQr(null)
            receiveStep = ReceiveStep.Done
        }
    }

    /** GET /wallet/admin/receipts into [receipts]. */
    suspend fun loadReceipts(): WalletResult<List<AdminReceipt>> = when (val r = service.adminReceipts()) {
        is WalletResult.Approved -> {
            receipts = r.value.receipts
            WalletResult.Approved(r.value.receipts)
        }
        is WalletResult.Declined -> {
            if (r.code == "NOT_ADMIN") refreshRole()
            r
        }
        is WalletResult.Failure -> r
    }

    companion object {
        /** The payer QR always signs eid 0: the till decides which event the payment belongs to. */
        const val PAYER_QR_EID = 0L

        fun create(context: Context, userID: String): WalletStore {
            val kv = SharedPrefsWalletKv.forUser(context, userID)
            return WalletStore(
                userID = userID,
                service = WalletService(),
                keys = DeviceKeyManager(context),
                local = WalletLocalState(kv),
                clock = ServerClock(kv, AndroidClockSources(context), prefix = "wallet.clock"),
                roles = CommerceService(userID),
            )
        }
    }
}

/** User-facing wallet messages. */
object WalletMessages {
    const val CLOCK = "Connect once to get ready to pay offline."
    const val KEY_INVALIDATED = "Your screen lock or fingerprints changed. Set up paying on this phone again."
    const val AUTH_REQUIRED = "Confirm it's you to continue."
    const val KEY_IN_USE = "Paying on this phone is set up for another account. Use it for this account instead?"
    const val NETWORK = "No connection. Check your internet and try again."
    const val RECEIVE_CHECK_RECEIVED =
        "Not confirmed. Check Received for this payment before asking for a new code."
    const val RECEIVE_UNCONFIRMED =
        "Not confirmed. It may have gone through: retry with the same code, or check Received before asking for a new one."
    /** A receive with no party chosen (never sent). */
    const val RECEIVE_NO_PARTY = "Choose a party first."

    fun forFailure(kind: FailureKind): String = when (kind) {
        FailureKind.Network -> NETWORK
        FailureKind.Auth -> "Your session expired. Sign in again."
        FailureKind.Server -> "Something went wrong on our side. Try again in a moment."
    }

    fun forCode(code: String, message: String? = null): String = when (code) {
        "WALLET_DISABLED" -> "The wallet isn't available yet."
        "WALLET_FROZEN" -> "Your wallet is blocked. Contact support."
        "EVENT_CLOSED" -> "This event is closed."
        "TOPUP_INVALID" -> "That load couldn't be completed."
        "RATE_LIMITED" -> "Too many attempts, wait a moment."
        "NOT_FOUND" -> "Not found."
        "PRICE_MISMATCH" -> "Prices changed. Refresh and try again."
        "TOKEN_LOADS_OFF" -> "Loading Rave Tokens isn't available right now."
        "PHONE_REQUIRED" -> "Add your mobile number to pay."
        "INSUFFICIENT_FUNDS", "INSUFFICIENT_BALANCE" -> "Not enough Rave Tokens."
        "FROZEN" -> "Your wallet is blocked. Contact support."
        "NOT_ADMIN" -> "Only RAVERS.IN admins can receive tokens."
        "NOT_ELIGIBLE" -> "That account can't be made an admin."
        "PARTY_CLOSED" -> "This party isn't taking payments."
        "SOLD_OUT" -> com.ravers.app.features.party.PartyBookingMessages.SOLD_OUT
        "PARTY_UNAVAILABLE" -> com.ravers.app.features.party.PartyBookingMessages.UNAVAILABLE
        // Pay QR declines (admin Receive Tokens): the till's wording.
        "CODE_USED", "EXPIRED", "AMOUNT_MISMATCH", "BAD_QR", "BAD_SIGNATURE", "WRONG_EVENT", "ORDER_ALREADY_PAID" ->
            TillMessages.forCode(code)
        "BAD_REQUEST" -> message ?: "Check the details and try again."
        else -> message ?: "Something went wrong ($code)."
    }

    /** Admin Receive Tokens declines: as [forCode], but a blocked wallet is the payer's, not the admin's. */
    fun forReceiveCode(code: String, message: String? = null): String = when (code) {
        "WALLET_FROZEN" -> "This wallet is blocked."
        else -> forCode(code, message)
    }

    fun forReason(reason: NotReadyReason): String = when (reason) {
        NotReadyReason.NoWallet -> "Load Rave Tokens to get started."
        NotReadyReason.KeyNotRegistered -> "Set up paying on this phone first."
        NotReadyReason.KeyInvalidated -> KEY_INVALIDATED
        NotReadyReason.LockScreenRequired -> "Set a screen lock (PIN, pattern or password) to pay with this phone."
        NotReadyReason.ClockNotSynced -> CLOCK
        NotReadyReason.Frozen -> "Your wallet is blocked. Contact support."
        NotReadyReason.NoBalance -> "No Rave Tokens left for this event. Load some first."
        NotReadyReason.InvalidAmount -> "Enter an amount."
        NotReadyReason.InsufficientBalance -> "Not enough Rave Tokens."
        NotReadyReason.StorageError -> "Couldn't save on this phone. Free some space and try again."
    }
}
