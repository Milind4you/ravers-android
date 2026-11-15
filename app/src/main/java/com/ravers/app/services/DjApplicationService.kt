package com.ravers.app.services

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.supabase.SupabaseProvider
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A DJ's application to be showcased and booked (table `dj_applications`, one per user). */
@Serializable
data class DjApplication(
    @SerialName("artist_name") val artistName: String,
    val city: String,
    val genres: List<String>,
    @SerialName("years_playing") val yearsPlaying: Int? = null,
    @SerialName("mix_url") val mixUrl: String,
    val instagram: String? = null,
    val bio: String? = null,
    val status: String = STATUS_PENDING,
) {
    val isPending: Boolean get() = status == STATUS_PENDING

    companion object {
        const val STATUS_PENDING = "pending"
    }
}

@Serializable
private data class DjApplicationWrite(
    @SerialName("user_id") val userId: String,
    @SerialName("artist_name") val artistName: String,
    val city: String,
    val genres: List<String>,
    @SerialName("years_playing") val yearsPlaying: Int?,
    @SerialName("mix_url") val mixUrl: String,
    val instagram: String?,
    val bio: String?,
)

class DjApplicationException(message: String) : Exception(message)

/** Reads and writes the signed-in user's own DJ application. RLS keeps it to their own row. */
object DjApplicationService {
    /** Last known application for the Profile card; null with [known] = true means "not applied". */
    var current by mutableStateOf<DjApplication?>(null)
        private set
    var known by mutableStateOf(false)
        private set

    /** Clears the cache (sign-out / account switch). */
    fun reset() { current = null; known = false }

    private suspend fun userId(): String {
        val client = SupabaseProvider.client()
        val user = client.auth.currentSessionOrNull()?.user ?: client.auth.retrieveUserForCurrentSession()
        if (!SupabaseProvider.isVerifiedEmailUser(user)) throw DjApplicationException("Sign in again to apply.")
        return user.id
    }

    /** The user's application, or null when they haven't applied. */
    suspend fun mine(): DjApplication? {
        val uid = userId()
        val app = SupabaseProvider.client().from("dj_applications").select {
            filter { eq("user_id", uid) }
        }.decodeList<DjApplication>().firstOrNull()
        current = app
        known = true
        return app
    }

    /** Creates the application, or updates it while it is still pending. */
    suspend fun submit(app: DjApplication): DjApplication {
        val uid = userId()
        val row = DjApplicationWrite(uid, app.artistName, app.city, app.genres, app.yearsPlaying, app.mixUrl, app.instagram, app.bio)
        SupabaseProvider.client().from("dj_applications").upsert(row) { onConflict = "user_id" }
        return mine() ?: throw DjApplicationException("We couldn't save your application. Please try again.")
    }

    /** Withdraws a pending application. */
    suspend fun withdraw() {
        val uid = userId()
        SupabaseProvider.client().from("dj_applications").delete { filter { eq("user_id", uid) } }
        current = null
        known = true
    }
}
