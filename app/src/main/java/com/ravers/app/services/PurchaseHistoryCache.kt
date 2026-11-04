package com.ravers.app.services

import android.content.Context
import com.ravers.app.core.model.Order
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.supabase.SupabaseProvider
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class PurchaseHistory(val userID: String, val orders: List<Order>, val tickets: List<Ticket>)

interface PurchaseHistoryCaching {
    fun load(userID: String): PurchaseHistory?
    fun save(history: PurchaseHistory)
}

/**
 * A display cache of server-confirmed history. It never creates purchases or
 * grants access; Supabase remains authoritative for payment and ticket status.
 * Lives in app-private no-backup storage.
 */
class FilePurchaseHistoryCache(context: Context) : PurchaseHistoryCaching {
    private val directory = File(context.noBackupFilesDir, "Raverse/PurchaseHistory")

    override fun load(userID: String): PurchaseHistory? {
        val file = file(userID)
        if (!file.exists()) return null
        val history = SupabaseProvider.json.decodeFromString(PurchaseHistory.serializer(), file.readText())
        return history.takeIf { it.userID.equals(userID, ignoreCase = true) }
    }

    override fun save(history: PurchaseHistory) {
        directory.mkdirs()
        val target = file(history.userID)
        val temp = File(directory, target.name + ".tmp")
        temp.writeText(SupabaseProvider.json.encodeToString(PurchaseHistory.serializer(), history))
        temp.renameTo(target)
    }

    /** Removes the cached history, e.g. after the account is deleted. */
    fun delete(userID: String) {
        file(userID).delete()
    }

    private fun file(userID: String) = File(directory, "${userID.lowercase()}.json")
}
