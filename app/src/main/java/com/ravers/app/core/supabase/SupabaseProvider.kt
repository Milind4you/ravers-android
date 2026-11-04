package com.ravers.app.core.supabase

import com.ravers.app.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.github.jan.supabase.storage.Storage
import kotlinx.serialization.json.Json
import java.net.URI

/** The single shared entry point to Supabase for the whole app (SupabaseManager.swift). */
object SupabaseProvider {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        // Swift's synthesized Codable omits nil optionals; do the same.
        explicitNulls = false
    }

    @Volatile private var cached: SupabaseClient? = null

    /**
     * Returns the shared client, creating it on first use, so bad or missing
     * config can be shown by the calling screen instead of crashing the app.
     */
    @Synchronized
    fun client(): SupabaseClient {
        cached?.let { return it }
        val url = BuildConfig.SUPABASE_URL
        val key = BuildConfig.SUPABASE_ANON_KEY
        val uri = runCatching { URI(url) }.getOrNull()
        if (url.isBlank() || uri?.scheme != "https" || uri.host.isNullOrBlank() || key.isBlank()) {
            throw SupabaseConfigurationException()
        }
        // The SDK persists the session (encrypted SharedPreferences) and refreshes tokens itself.
        return createSupabaseClient(supabaseUrl = url, supabaseKey = key) {
            defaultSerializer = KotlinXSerializer(json)
            install(Auth)
            install(Postgrest)
            install(Storage)
        }.also { cached = it }
    }

    /** True for a signed-in, non-anonymous user whose email is confirmed. */
    fun isVerifiedEmailUser(user: UserInfo?): Boolean =
        user != null && user.emailConfirmedAt != null && !user.email.isNullOrEmpty()

    fun currentUserId(): String? = runCatching { client().auth.currentUserOrNull()?.id }.getOrNull()
}

class SupabaseConfigurationException :
    IllegalStateException("Supabase URL or publishable key is missing or invalid in local.properties.")
