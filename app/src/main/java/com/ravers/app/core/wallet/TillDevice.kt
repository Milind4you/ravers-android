package com.ravers.app.core.wallet

import android.content.Context
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * A till order whose payment outcome is unknown: a redeem was sent (or about to be) and no
 * definitive answer came back. Never holds the QR string.
 */
@Serializable
data class UnresolvedOrder(
    val tillId: String,
    val orderId: String,
    val total: Long,
    /** (kid, ctr) of the attempt whose outcome is unknown: for support / matching only. */
    val kid: Long,
    val ctr: Long,
)

/**
 * Till identity on this device.
 * - [deviceId]: a random UUID created once per install and kept in app-wide storage (`tills.device_id`).
 * - [tillId], [eid], [vendorId]: the registration made by the signed-in staff user (per-user storage).
 * - [unresolvedOrder]: the order a redeem is outstanding for, in app-wide storage. It survives a
 *   process death, a crash or another staff user signing in on this device, so the next attempt for
 *   that customer reuses the order id and the server's (till_id, order_id) guard
 *   (ORDER_ALREADY_PAID) prevents a second charge. The till row is per device, so till_id is the same
 *   for every staff user on this phone.
 */
class TillDevice(
    private val deviceKv: WalletKv,
    private val userKv: WalletKv,
) {
    val deviceId: String
        @Synchronized get() {
            deviceKv.getString(K_DEVICE)?.let { return it }
            val id = UUID.randomUUID().toString()
            check(deviceKv.edit(sync = true) { putString(K_DEVICE, id) }) { "till: device id not persisted" }
            return id
        }

    val tillId: String? get() = userKv.getString(K_TILL)
    val eid: Long? get() = userKv.getLong(K_EID)
    val vendorId: String? get() = userKv.getString(K_VENDOR)
    val isRegistered: Boolean get() = tillId != null

    fun setRegistration(tillId: String, eid: Long, vendorId: String) {
        check(userKv.edit(sync = true) {
            putString(K_TILL, tillId)
            putLong(K_EID, eid)
            putString(K_VENDOR, vendorId)
        }) { "till: registration not persisted" }
    }

    fun clearRegistration() {
        userKv.edit(sync = true) {
            putString(K_TILL, null)
            putLong(K_EID, null)
            putString(K_VENDOR, null)
        }
    }

    val unresolvedOrder: UnresolvedOrder?
        get() = deviceKv.getString(K_UNRESOLVED)?.let {
            runCatching { WalletJson.decodeFromString(UnresolvedOrder.serializer(), it) }.getOrNull()
        }

    /** Commits synchronously; returns false when the write did not persist (the caller must not send). */
    fun saveUnresolvedOrder(order: UnresolvedOrder): Boolean =
        deviceKv.edit(sync = true) { putString(K_UNRESOLVED, WalletJson.encodeToString(UnresolvedOrder.serializer(), order)) }

    fun clearUnresolvedOrder() {
        deviceKv.edit(sync = true) { putString(K_UNRESOLVED, null) }
    }

    companion object {
        private const val K_UNRESOLVED = "till.unresolved_order"
        private const val K_DEVICE = "till.device_id"
        private const val K_TILL = "till.till_id"
        private const val K_EID = "till.eid"
        private const val K_VENDOR = "till.vendor_id"
        const val DEVICE_PREFS = "ravers_till_device"

        fun create(context: Context, userID: String) = TillDevice(
            deviceKv = SharedPrefsWalletKv(context.applicationContext.getSharedPreferences(DEVICE_PREFS, Context.MODE_PRIVATE)),
            userKv = SharedPrefsWalletKv.forUser(context, userID),
        )
    }
}
