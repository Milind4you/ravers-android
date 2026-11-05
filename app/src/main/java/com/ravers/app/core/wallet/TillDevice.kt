package com.ravers.app.core.wallet

import android.content.Context
import java.util.UUID

/**
 * Till identity on this device.
 * - [deviceId]: a random UUID created once per install and kept in app-wide storage (`tills.device_id`).
 * - [tillId], [eid], [vendorId]: the registration made by the signed-in staff user (per-user storage).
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

    companion object {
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
