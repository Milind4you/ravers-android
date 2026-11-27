package com.ravers.app.core.wallet

import android.content.Context
import android.content.SharedPreferences
import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * Minimal key/value storage so wallet logic is testable without Android.
 * [edit] with `sync = true` must persist before returning (SharedPreferences.commit()) and
 * report whether it did.
 */
interface WalletKv {
    fun getString(key: String): String?
    fun getLong(key: String): Long?
    fun edit(sync: Boolean, block: Editor.() -> Unit): Boolean

    interface Editor {
        fun putString(key: String, value: String?)
        fun putLong(key: String, value: Long?)
    }
}

/** SharedPreferences-backed [WalletKv]. One file per user: `ravers_wallet_<user>`. */
class SharedPrefsWalletKv(private val prefs: SharedPreferences) : WalletKv {
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun getLong(key: String): Long? = if (prefs.contains(key)) prefs.getLong(key, 0L) else null

    override fun edit(sync: Boolean, block: WalletKv.Editor.() -> Unit): Boolean {
        val editor = prefs.edit()
        object : WalletKv.Editor {
            override fun putString(key: String, value: String?) {
                if (value == null) editor.remove(key) else editor.putString(key, value)
            }
            override fun putLong(key: String, value: Long?) {
                if (value == null) editor.remove(key) else editor.putLong(key, value)
            }
        }.block()
        return if (sync) editor.commit() else {
            editor.apply()
            true
        }
    }

    companion object {
        fun fileName(userID: String) = "ravers_wallet_${userID.lowercase()}"

        fun forUser(context: Context, userID: String) =
            SharedPrefsWalletKv(context.applicationContext.getSharedPreferences(fileName(userID), Context.MODE_PRIVATE))
    }
}

/**
 * A payment QR this device signed that the server hasn't shown in GET /wallet history yet.
 * Shown as a pending −amount against the wallet balance.
 */
@Serializable
data class PendingPayment(
    val kid: Long,
    val ctr: Long,
    val amount: Long,
    /** The signed ts (server-corrected unix seconds). */
    val ts: Long,
)

/**
 * Per-user wallet state on the device: wid, kid, the payment counter, the cached wallet JSON and
 * pending local payments.
 *
 * **Counter rule:** [nextCounter] increments and `commit()`s synchronously BEFORE the caller signs,
 * and throws if the write did not persist. A counter value is never handed out twice, even if
 * signing or user authentication then fails or the app is killed.
 */
class WalletLocalState(private val kv: WalletKv) {

    val walletId: String? get() = kv.getString(K_WID)
    val kid: Long? get() = kv.getLong(K_KID)

    /** Base64 of the public key [kid] was registered for (detects a replaced Keystore key). */
    val registeredPublicKey: String? get() = kv.getString(K_KEY_PUB)

    /** Last counter value handed out (0 when none yet and not seeded). */
    val lastCounter: Long get() = kv.getLong(K_CTR) ?: 0L

    fun setRegistration(walletId: String, kid: Long, publicKeyB64: String) {
        check(kv.edit(sync = true) {
            putString(K_WID, walletId)
            putLong(K_KID, kid)
            putString(K_KEY_PUB, publicKeyB64)
        }) { "wallet: registration not persisted" }
    }

    /**
     * Base64 of the payer public key THIS user generated on this device. The Keystore alias is
     * device-wide, so the key present may belong to another account signed in on the same phone;
     * only a key this user generated or registered is ever deleted on this user's behalf.
     */
    val generatedPublicKey: String? get() = kv.getString(K_KEY_GENERATED)

    fun setGeneratedKey(publicKeyB64: String?) {
        kv.edit(sync = true) { putString(K_KEY_GENERATED, publicKeyB64) }
    }

    /** True when [publicKeyB64] is a key this user generated or registered. */
    fun ownsKey(publicKeyB64: String?): Boolean =
        publicKeyB64 != null && (publicKeyB64 == generatedPublicKey || publicKeyB64 == registeredPublicKey)

    /** Forgets the registered key (invalidated, revoked or replaced). The counter is kept. */
    fun clearRegistration() {
        kv.edit(sync = true) {
            putLong(K_KID, null)
            putString(K_KEY_PUB, null)
        }
    }

    fun setWalletId(walletId: String?) {
        if (walletId != null && walletId != this.walletId) kv.edit(sync = false) { putString(K_WID, walletId) }
    }

    /**
     * Reserves the next counter value: increments and commits synchronously, then returns it.
     * The first value is seeded from [seedMs] (wall-clock milliseconds) rather than 1, so a key that
     * survives a loss of this file (same kid returned on re-registration) never reuses an old ctr.
     * @throws IllegalStateException when the new value could not be persisted (the caller must not sign).
     */
    @Synchronized
    fun nextCounter(seedMs: Long = System.currentTimeMillis()): Long {
        val stored = kv.getLong(K_CTR)
        val base = stored ?: seedMs.coerceIn(0L, MAX_SEED)
        val next = Math.addExact(base, 1L)
        check(next <= Cbor.MAX_SAFE_INT) { "wallet: counter exhausted" }
        check(kv.edit(sync = true) { putLong(K_CTR, next) }) { "wallet: counter not persisted" }
        return next
    }

    // -- cached wallet --------------------------------------------------------------------------

    var cachedWallet: WalletSnapshot?
        get() = kv.getString(K_WALLET)?.let { runCatching { WalletJson.decodeFromString(WalletSnapshot.serializer(), it) }.getOrNull() }
        set(value) {
            kv.edit(sync = false) { putString(K_WALLET, value?.let { WalletJson.encodeToString(WalletSnapshot.serializer(), it) }) }
        }

    /** Last role from `wallet_role()` (rarely changes), so organizer menus show at once on the next launch. */
    var cachedRole: String?
        get() = kv.getString(K_ROLE)
        set(value) { kv.edit(sync = false) { putString(K_ROLE, value) } }

    // -- pending payments -----------------------------------------------------------------------

    val pending: List<PendingPayment>
        get() = kv.getString(K_PENDING)
            ?.let { runCatching { WalletJson.decodeFromString(pendingSerializer, it) }.getOrNull() }
            ?: emptyList()

    fun addPending(payment: PendingPayment) {
        val list = pending.filterNot { it.kid == payment.kid && it.ctr == payment.ctr } + payment
        savePending(list)
    }

    private fun savePending(list: List<PendingPayment>) {
        kv.edit(sync = true) { putString(K_PENDING, if (list.isEmpty()) null else WalletJson.encodeToString(pendingSerializer, list)) }
    }

    /** Sum of pending amounts (the wallet is universal: no event). */
    fun pendingTotal(): Long = pending.fold(0L) { acc, p -> Math.addExact(acc, p.amount) }

    /**
     * Drops pending entries that the server history now shows, or that can no longer be redeemed.
     * Returns the entries removed. See [PendingReconciler] for the matching rule.
     */
    fun reconcile(
        history: List<HistoryItem>,
        serverNowSeconds: Long?,
        window: PendingReconciler.Window = PendingReconciler.Window.DEFAULT,
    ): List<PendingPayment> {
        val current = pending
        if (current.isEmpty()) return emptyList()
        val (keep, removed) = PendingReconciler.reconcile(current, history, serverNowSeconds, window)
        if (removed.isNotEmpty()) savePending(keep)
        return removed
    }

    companion object {
        private const val K_WID = "wid"
        private const val K_KID = "kid"
        private const val K_KEY_PUB = "kid_public_key"
        private const val K_KEY_GENERATED = "generated_public_key"
        private const val K_CTR = "ctr"
        private const val K_WALLET = "wallet_json"
        private const val K_PENDING = "pending"
        private const val K_ROLE = "wallet_role"

        /** Keeps seeded counters far below 2^53 - 1. */
        private const val MAX_SEED = 1L shl 50

        private val pendingSerializer = ListSerializer(PendingPayment.serializer())
    }
}

/**
 * Matches pending local payments against GET /wallet history.
 *
 * - **Exact:** a `payment` row that carries (kid, ctr) (CONTRACT section 6) matches only the pending
 *   entry with the same (kid, ctr). A payment from another of the wallet's keys, or another QR from
 *   this key, never clears this device's entry.
 * - **Fallback heuristic**, only for `payment` rows without (kid, ctr) (servers before section 6):
 *   amount equal and `at` within `[ts - maxFuture, ts + maxAge + SLACK_S]`, the only
 *   window in which the till can accept that QR; each row matches at most one entry (oldest ctr
 *   first, earliest row first). It can only err towards removing a pending entry early.
 * - **Expiry:** an unmatched entry is dropped once server time is past `ts + maxAge + SLACK_S`: the
 *   QR can no longer be redeemed, so it was never charged.
 *
 * The server balance is always authoritative; pending entries only adjust what is displayed.
 */
object PendingReconciler {
    /** app_config defaults qr_max_age_s / qr_max_future_s. */
    const val QR_MAX_AGE_S = 180L
    const val QR_MAX_FUTURE_S = 60L
    const val SLACK_S = 60L

    /**
     * The QR acceptance window. Values the server reports are only ever used to widen the
     * defaults: a longer window keeps an unredeemed entry pending longer, the safe direction.
     */
    data class Window(val maxAgeS: Long = QR_MAX_AGE_S, val maxFutureS: Long = QR_MAX_FUTURE_S) {
        companion object {
            val DEFAULT = Window()

            fun from(maxAgeS: Long?, maxFutureS: Long?) = Window(
                maxAgeS = maxOf(QR_MAX_AGE_S, maxAgeS?.takeIf { it in 0..MAX_WINDOW_S } ?: 0L),
                maxFutureS = maxOf(QR_MAX_FUTURE_S, maxFutureS?.takeIf { it in 0..MAX_WINDOW_S } ?: 0L),
            )

            fun of(snapshot: WalletSnapshot) = from(snapshot.qrMaxAgeS, snapshot.qrMaxFutureS)

            /** Ignore absurd config values (one day). */
            private const val MAX_WINDOW_S = 86_400L
        }
    }

    fun reconcile(
        pending: List<PendingPayment>,
        history: List<HistoryItem>,
        serverNowSeconds: Long?,
        window: Window = Window.DEFAULT,
    ): Pair<List<PendingPayment>, List<PendingPayment>> {
        // Till payments and admin receipts both charge a Pay QR; admin receipts always carry (kid, ctr).
        val payments = history.filter { it.isQrCharge }
        val exact = payments.mapNotNull { h -> if (h.kid != null && h.ctr != null) h.kid to h.ctr else null }.toSet()
        // Heuristic candidates: only rows without (kid, ctr).
        val legacy = payments
            .filter { it.kid == null || it.ctr == null }
            .mapNotNull { h -> parseEpochSeconds(h.at)?.let { h to it } }
            .sortedBy { it.second }
        val used = mutableSetOf<String>()
        val keep = mutableListOf<PendingPayment>()
        val removed = mutableListOf<PendingPayment>()
        for (p in pending.sortedWith(compareBy({ it.kid }, { it.ctr }))) {
            if ((p.kid to p.ctr) in exact) {
                removed += p
                continue
            }
            val lo = p.ts - window.maxFutureS
            val hi = p.ts + window.maxAgeS + SLACK_S
            val match = legacy.firstOrNull { (h, at) ->
                h.id !in used && h.amount == p.amount && at in lo..hi
            }
            when {
                match != null -> {
                    used += match.first.id
                    removed += p
                }
                serverNowSeconds != null && serverNowSeconds > hi -> removed += p
                else -> keep += p
            }
        }
        return keep to removed
    }

    fun parseEpochSeconds(iso: String): Long? = runCatching { Instant.parse(iso).epochSeconds }.getOrNull()
        ?: runCatching { Instant.parse(iso.replace(' ', 'T')).epochSeconds }.getOrNull()
}
