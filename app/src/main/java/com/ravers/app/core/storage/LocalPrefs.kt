package com.ravers.app.core.storage

import android.content.Context
import android.content.SharedPreferences
import com.ravers.app.core.supabase.SupabaseProvider
import kotlinx.serialization.KSerializer

/**
 * Small on-device key/value store for state that should survive restarts but
 * doesn't live in Supabase yet (wishlist, bookmarks, last shipping address).
 * Keys are scoped per signed-in user so accounts never see each other's saves.
 */
class LocalPrefs(context: Context, private val userID: String) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("raverse_local", Context.MODE_PRIVATE)

    private fun scoped(key: String) = "$userID:$key"

    fun stringList(key: String): List<String> =
        prefs.getString(scoped(key), null)?.split('\u001F')?.filter { it.isNotEmpty() } ?: emptyList()

    fun putStringList(key: String, values: List<String>) {
        prefs.edit().putString(scoped(key), values.joinToString("\u001F")).apply()
    }

    /** Forgets everything stored for this user (account deletion). */
    fun clearUser() {
        prefs.edit().apply { prefs.all.keys.filter { it.startsWith("$userID:") }.forEach { remove(it) } }.apply()
    }

    fun <T> json(key: String, serializer: KSerializer<T>): T? =
        prefs.getString(scoped(key), null)?.let { runCatching { SupabaseProvider.json.decodeFromString(serializer, it) }.getOrNull() }

    fun <T> putJson(key: String, serializer: KSerializer<T>, value: T?) {
        prefs.edit().apply {
            if (value == null) remove(scoped(key)) else putString(scoped(key), SupabaseProvider.json.encodeToString(serializer, value))
        }.apply()
    }
}
