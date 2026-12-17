package com.ravers.app.services

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.ravers.app.core.model.ProfilePreferences
import com.ravers.app.core.model.SwiftDateSerializer
import com.ravers.app.core.model.UserProfile
import com.ravers.app.core.supabase.SupabaseProvider
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.RpcMethod
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * Reads and writes only the signed-in user's profile. User identity always
 * comes from the Supabase session so RLS remains the source of authorization.
 */
class ProfileService {
    private val bucket = "profile-images"

    private fun client(): SupabaseClient = SupabaseProvider.client()

    /** The signed-in account's email (from the auth session, not the editable profile field). */
    fun accountEmail(): String? = runCatching { client().auth.currentUserOrNull()?.email }.getOrNull()

    /** Persist contact data under the session UUID; never look up an account by email. */
    suspend fun prepareProfile(user: UserInfo) {
        val client = client()
        if (client.auth.currentUserOrNull()?.id != user.id || !SupabaseProvider.isVerifiedEmailUser(user)) {
            throw ProfileServiceException.NotAuthenticated()
        }
        val email = user.email ?: ""
        client.from("profiles").upsert(buildJsonObject {
            put("id", user.id)
            put("email", email)
            put("phone", user.phone ?: "")
            put("handle", defaultHandle(user.id))
        }) {
            onConflict = "id"
            ignoreDuplicates = true
        }
        client.from("profile_preferences").upsert(buildJsonObject { put("user_id", user.id) }) {
            onConflict = "user_id"
            ignoreDuplicates = true
        }
        // Older signup triggers create the row without copying the Auth email.
        // Preserve contact details the user has already edited in their profile.
        if (email.isNotEmpty()) {
            client.from("profiles").update(buildJsonObject { put("email", email) }) {
                filter {
                    eq("id", user.id)
                    eq("email", "")
                }
            }
        }
    }

    suspend fun fetchMyProfile(): Pair<UserProfile, ProfilePreferences> = coroutineScope {
        val client = client()
        val user = client.auth.currentUserOrNull() ?: throw ProfileServiceException.NotAuthenticated()
        val userID = user.id
        prepareProfile(user)

        // The three reads don't depend on each other, so they run at the same time.
        val rowJob = async {
            client.from("profiles").select {
                filter { eq("id", userID) }
                limit(1)
            }.decodeList<ProfileRow>().firstOrNull()
        }
        val prefsJob = async {
            client.from("profile_preferences").select {
                filter { eq("user_id", userID) }
                limit(1)
            }.decodeList<PreferencesRow>().firstOrNull()
        }
        val photosJob = async {
            client.from("profile_photos").select {
                filter { eq("user_id", userID) }
            }.decodeList<PhotoRow>()
        }
        val row = rowJob.await()
        val prefs = prefsJob.await()
        val photos = photosJob.await()

        val primaryPath = photos.firstOrNull { it.position == 0 }?.storagePath
        val secondaryPath = photos.firstOrNull { it.position == 1 }?.storagePath
        val primary = async { download(primaryPath, client) }
        val secondary = async { download(secondaryPath, client) }

        val profile = UserProfile(
            id = userID,
            displayName = row?.displayName ?: "",
            handle = row?.handle ?: defaultHandle(userID),
            email = row?.email ?: "",
            phone = row?.phone ?: "",
            city = row?.city ?: "",
            memberSince = memberSince(row?.createdAt),
            avatarName = "",
            primaryPhoto = primary.await(),
            primaryPhotoPath = primaryPath,
            secondaryPhoto = secondary.await(),
            secondaryPhotoPath = secondaryPath,
            isHostingRave = row?.isHostingRave ?: false,
            hostedRaveName = row?.hostedRaveName ?: "",
            hostedRaveDate = row?.hostedRaveDate ?: Clock.System.now(),
            hostedRaveVenue = row?.hostedRaveVenue ?: "",
            hostedRaveDetails = row?.hostedRaveDetails ?: "",
            personality = row?.personality ?: "",
            genres = prefs?.genres ?: emptyList(),
            venues = prefs?.venues ?: emptyList(),
            favoriteArtists = prefs?.favoriteArtists ?: emptyList(),
            partiesCount = 0,
            piecesOwned = 0,
            crewCount = 0,
        )
        val settings = ProfilePreferences(
            ghostMode = !(row?.isDiscoverable ?: false),
            showMyArea = prefs?.showMyArea ?: true,
            shareAttendance = prefs?.shareAttendance ?: true,
            notifyDrops = prefs?.notifyDrops ?: true,
            notifyPartyAlerts = prefs?.notifyPartyAlerts ?: true,
            notifySyncRequests = prefs?.notifySyncRequests ?: true,
        )
        profile to settings
    }

    suspend fun save(profile: UserProfile, settings: ProfilePreferences): UserProfile {
        val client = client()
        val userID = client.auth.currentUserOrNull()?.id ?: throw ProfileServiceException.NotAuthenticated()
        val clean = validated(profile, userID)
        val currentPhotos = client.from("profile_photos").select {
            filter { eq("user_id", userID) }
        }.decodeList<PhotoRow>()

        val uploadedPaths = mutableListOf<String>()
        var profileWriteCompleted = false
        try {
            // Same as iOS: any photo bytes present are (re)uploaded and the old file is removed below.
            val newPrimaryPath = upload(clean.primaryPhoto, userID, client)
            newPrimaryPath?.let { uploadedPaths += it }
            val newSecondaryPath = upload(clean.secondaryPhoto, userID, client)
            newSecondaryPath?.let { uploadedPaths += it }
            val primaryPath = newPrimaryPath ?: clean.primaryPhotoPath
            val secondaryPath = newSecondaryPath ?: clean.secondaryPhotoPath

            client.from("profiles").upsert(
                ProfileWriteRow(
                    id = userID,
                    displayName = clean.displayName,
                    handle = clean.handle,
                    email = clean.email,
                    phone = clean.phone,
                    city = clean.city,
                    personality = clean.personality,
                    avatarPath = primaryPath,
                    isDiscoverable = !settings.ghostMode,
                    isProfileComplete = clean.displayName.isNotEmpty() && clean.handle.isNotEmpty(),
                    isHostingRave = clean.isHostingRave,
                    hostedRaveName = clean.hostedRaveName,
                    hostedRaveDate = clean.hostedRaveDate,
                    hostedRaveVenue = clean.hostedRaveVenue,
                    hostedRaveDetails = clean.hostedRaveDetails,
                ),
            )
            profileWriteCompleted = true

            client.from("profile_preferences").upsert(preferencesRow(userID, clean, settings))

            val photoRows = buildList {
                primaryPath?.let { add(PhotoWriteRow(userID, 0, it)) }
                secondaryPath?.let { add(PhotoWriteRow(userID, 1, it)) }
            }
            if (photoRows.isNotEmpty()) client.from("profile_photos").upsert(photoRows)
            if (primaryPath == null) deletePhoto(client, userID, 0)
            if (secondaryPath == null) deletePhoto(client, userID, 1)

            val retained = setOfNotNull(primaryPath, secondaryPath)
            val oldPaths = currentPhotos.filter { it.position < 2 }.map { it.storagePath }.filter { it !in retained }
            if (oldPaths.isNotEmpty()) runCatching { client.storage.from(bucket).delete(oldPaths) }

            return clean.copy(primaryPhotoPath = primaryPath, secondaryPhotoPath = secondaryPath)
        } catch (e: Exception) {
            // A completed profile upsert may already reference a new avatar.
            // In that case an orphaned file is safer than a broken profile image.
            if (!profileWriteCompleted && uploadedPaths.isNotEmpty()) {
                runCatching { client.storage.from(bucket).delete(uploadedPaths) }
            }
            throw e
        }
    }

    suspend fun updateSettings(settings: ProfilePreferences, profile: UserProfile) {
        val client = client()
        val userID = client.auth.currentUserOrNull()?.id ?: throw ProfileServiceException.NotAuthenticated()
        client.from("profiles").update(buildJsonObject { put("is_discoverable", !settings.ghostMode) }) {
            filter { eq("id", userID) }
        }
        client.from("profile_preferences").upsert(preferencesRow(userID, profile, settings))
    }

    /**
     * Publishes (isHostingRave = true) or unpublishes (false) the user's hosted rave.
     * Unpublishing only flips the flag, so the details stay for a later re-publish.
     */
    suspend fun saveHostedRave(profile: UserProfile) {
        val client = client()
        val userID = client.auth.currentUserOrNull()?.id ?: throw ProfileServiceException.NotAuthenticated()
        if (!profile.isHostingRave) {
            client.from("profiles").update(buildJsonObject { put("is_hosting_rave", false) }) {
                filter { eq("id", userID) }
            }
            return
        }
        val name = profile.hostedRaveName.trim()
        val venue = profile.hostedRaveVenue.trim()
        val details = profile.hostedRaveDetails.trim()
        if (name.length !in 2..80 || venue.length !in 2..120 || details.length > 1000) {
            throw ProfileServiceException.InvalidField("Enter a rave name and venue. Details can be up to 1,000 characters.")
        }
        if (profile.hostedRaveDate <= Clock.System.now()) {
            throw ProfileServiceException.InvalidField("Choose a future date and time for the rave.")
        }
        client.from("profiles").update(
            HostedRaveWriteRow(true, name, profile.hostedRaveDate, venue, details),
        ) { filter { eq("id", userID) } }
    }

    /**
     * Self-service account deletion:
     * 1. confirm the `delete_my_account` RPC is deployed (a read-only probe that cannot delete anything),
     * 2. delete every file in the user's `profile-images` folder (only the owner may, so this must come first),
     * 3. call the RPC, which deletes the auth user and cascades every user-owned row,
     * 4. sign out locally.
     * Throws [ProfileServiceException.AccountDeletionUnavailable] when the RPC isn't deployed yet,
     * before anything has been touched.
     */
    suspend fun deleteAccount() {
        val client = client()
        val userID = client.auth.currentUserOrNull()?.id ?: throw ProfileServiceException.NotAuthenticated()

        // PostgREST runs GET/HEAD RPCs in a read-only transaction, so this only resolves the function.
        try {
            client.postgrest.rpc("delete_my_account") { method = RpcMethod.HEAD }
        } catch (e: Exception) {
            if (isMissingFunction(e)) throw ProfileServiceException.AccountDeletionUnavailable()
            if (e is HttpRequestException) throw e
            // Any other error (e.g. "read-only transaction") means the function exists.
        }

        // Collect the photo paths while the session can still list them, delete the
        // account (the step that must succeed), then remove the files best-effort:
        // the access token stays valid for the storage owner policy until it expires.
        val folder = userID.lowercase()
        val storage = client.storage.from(bucket)
        val paths = runCatching { storage.list(folder) { limit = 100 }.map { "$folder/${it.name}" } }.getOrDefault(emptyList())

        try {
            client.postgrest.rpc("delete_my_account")
        } catch (e: Exception) {
            if (isMissingFunction(e)) throw ProfileServiceException.AccountDeletionUnavailable()
            throw e
        }
        if (paths.isNotEmpty()) runCatching { storage.delete(paths) }
        runCatching { client.auth.signOut(SignOutScope.LOCAL) }
    }

    private fun isMissingFunction(e: Exception): Boolean {
        val text = listOfNotNull(e.message, (e as? RestException)?.error, (e as? RestException)?.description)
            .joinToString(" ").lowercase()
        // PGRST202 is returned with HTTP 404; nothing else on /rpc/delete_my_account is a 404.
        return "pgrst202" in text || "could not find the function" in text || (e as? RestException)?.statusCode == 404
    }

    private suspend fun deletePhoto(client: SupabaseClient, userID: String, position: Int) {
        client.from("profile_photos").delete {
            filter {
                eq("user_id", userID)
                eq("position", position)
            }
        }
    }

    private suspend fun download(path: String?, client: SupabaseClient): ByteArray? {
        path ?: return null
        return runCatching { client.storage.from(bucket).downloadAuthenticated(path) }.getOrNull()
    }

    /** Compress on device before upload (max 1600 px, JPEG ~0.82). */
    private suspend fun upload(data: ByteArray?, userID: String, client: SupabaseClient): String? {
        data ?: return null
        if (data.size > 15_000_000) throw ProfileServiceException.InvalidImage()
        val image = BitmapFactory.decodeByteArray(data, 0, data.size)
        if (image == null || image.width <= 0 || image.height <= 0) throw ProfileServiceException.InvalidImage()
        val scale = min(1f, 1600f / max(image.width, image.height))
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(image, (image.width * scale).toInt(), (image.height * scale).toInt(), true)
        } else image
        val jpeg = ByteArrayOutputStream().use {
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, it)
            it.toByteArray()
        }
        // Storage policies compare this folder with auth.uid()::text (lowercase).
        val path = "${userID.lowercase()}/${UUID.randomUUID().toString().uppercase()}.jpg"
        client.storage.from(bucket).upload(path, jpeg) {
            upsert = false
            contentType = ContentType.Image.JPEG
        }
        return path
    }

    companion object {
        fun validated(profile: UserProfile, userID: String): UserProfile {
            val displayName = profile.displayName.trim()
            val handle = profile.handle.trim().trim('@').lowercase()
            val email = profile.email.trim().lowercase()
            val phone = profile.phone.trim()
            val city = profile.city.trim()

            if (displayName.isEmpty() || displayName.length > 80) {
                throw ProfileServiceException.InvalidField("Display name is required and must be 80 characters or fewer.")
            }
            if (handle.length !in 3..24 || !Regex("^[a-z0-9._]+$").matches(handle)) {
                throw ProfileServiceException.InvalidField("Handle must be 3–24 characters using letters, numbers, dots, or underscores.")
            }
            val emailRegex = Regex("^[A-Z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Z0-9.-]+\\.[A-Z]{2,}$", RegexOption.IGNORE_CASE)
            if (email.isNotEmpty() && (email.length > 254 || !emailRegex.matches(email))) {
                throw ProfileServiceException.InvalidField("Enter a valid email address or leave it blank.")
            }
            val phoneDigits = phone.count { it.isDigit() }
            val phoneCharsValid = phone.all { it.isDigit() || it in "+- ()" }
            if (!(phone.isEmpty() || (phoneDigits in 7..15 && phoneCharsValid)) || city.length > 100) {
                throw ProfileServiceException.InvalidField("Check the phone number and city fields.")
            }
            return profile.copy(
                id = userID,
                displayName = displayName,
                handle = handle,
                email = email,
                phone = phone,
                city = city,
                genres = cleanList(profile.genres),
                venues = cleanList(profile.venues),
                favoriteArtists = cleanList(profile.favoriteArtists),
            )
        }

        private fun cleanList(values: List<String>) =
            values.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 60 }.toSet().sorted()

        fun defaultHandle(id: String) = "raver_" + id.replace("-", "").take(8).lowercase()

        private fun memberSince(date: Instant?): String {
            date ?: return "New member"
            val local = date.toLocalDateTime(TimeZone.currentSystemDefault())
            val month = java.time.Month.of(local.monthNumber).getDisplayName(TextStyle.SHORT, Locale.getDefault())
            return "$month ${local.year}"
        }

        private fun preferencesRow(userID: String, profile: UserProfile, s: ProfilePreferences) = PreferencesWriteRow(
            userID = userID,
            genres = profile.genres,
            venues = profile.venues,
            partyStyles = profile.venues,
            favoriteArtists = profile.favoriteArtists,
            showMyArea = s.showMyArea,
            shareAttendance = s.shareAttendance,
            notifyDrops = s.notifyDrops,
            notifyPartyAlerts = s.notifyPartyAlerts,
            notifySyncRequests = s.notifySyncRequests,
        )
    }
}

sealed class ProfileServiceException(message: String) : Exception(message) {
    class NotAuthenticated : ProfileServiceException("Your Supabase session is unavailable. Sign in again, then retry.")
    class InvalidImage : ProfileServiceException("One of the selected photos could not be read. Choose a different image.")
    class InvalidField(message: String) : ProfileServiceException(message)
    class AccountDeletionUnavailable : ProfileServiceException(
        "Account deletion isn't available yet. Email support@theravers.app and we'll delete it within 30 days.",
    )
}

@Serializable
private data class ProfileRow(
    @SerialName("display_name") val displayName: String? = null,
    val handle: String? = null,
    val email: String? = null,
    val phone: String? = null,
    val city: String? = null,
    val personality: String? = null,
    @SerialName("created_at") @Serializable(with = SwiftDateSerializer::class) val createdAt: Instant? = null,
    @SerialName("is_discoverable") val isDiscoverable: Boolean? = null,
    @SerialName("is_hosting_rave") val isHostingRave: Boolean? = null,
    @SerialName("hosted_rave_name") val hostedRaveName: String? = null,
    @SerialName("hosted_rave_date") @Serializable(with = SwiftDateSerializer::class) val hostedRaveDate: Instant? = null,
    @SerialName("hosted_rave_venue") val hostedRaveVenue: String? = null,
    @SerialName("hosted_rave_details") val hostedRaveDetails: String? = null,
)

@Serializable
private data class ProfileWriteRow(
    val id: String,
    @SerialName("display_name") val displayName: String,
    val handle: String,
    val email: String,
    val phone: String,
    val city: String,
    val personality: String,
    @SerialName("avatar_path") val avatarPath: String?,
    @SerialName("is_discoverable") val isDiscoverable: Boolean,
    @SerialName("is_profile_complete") val isProfileComplete: Boolean,
    @SerialName("is_hosting_rave") val isHostingRave: Boolean,
    @SerialName("hosted_rave_name") val hostedRaveName: String,
    @SerialName("hosted_rave_date") @Serializable(with = SwiftDateSerializer::class) val hostedRaveDate: Instant,
    @SerialName("hosted_rave_venue") val hostedRaveVenue: String,
    @SerialName("hosted_rave_details") val hostedRaveDetails: String,
)

@Serializable
private data class HostedRaveWriteRow(
    @SerialName("is_hosting_rave") val isHostingRave: Boolean,
    @SerialName("hosted_rave_name") val name: String,
    @SerialName("hosted_rave_date") @Serializable(with = SwiftDateSerializer::class) val date: Instant,
    @SerialName("hosted_rave_venue") val venue: String,
    @SerialName("hosted_rave_details") val details: String,
)

@Serializable
private data class PreferencesRow(
    val genres: List<String>? = null,
    val venues: List<String>? = null,
    @SerialName("favorite_artists") val favoriteArtists: List<String>? = null,
    @SerialName("show_my_area") val showMyArea: Boolean? = null,
    @SerialName("share_attendance") val shareAttendance: Boolean? = null,
    @SerialName("notify_drops") val notifyDrops: Boolean? = null,
    @SerialName("notify_party_alerts") val notifyPartyAlerts: Boolean? = null,
    @SerialName("notify_sync_requests") val notifySyncRequests: Boolean? = null,
)

@Serializable
private data class PreferencesWriteRow(
    @SerialName("user_id") val userID: String,
    val genres: List<String>,
    val venues: List<String>,
    @SerialName("party_styles") val partyStyles: List<String>,
    @SerialName("favorite_artists") val favoriteArtists: List<String>,
    @SerialName("show_my_area") val showMyArea: Boolean,
    @SerialName("share_attendance") val shareAttendance: Boolean,
    @SerialName("notify_drops") val notifyDrops: Boolean,
    @SerialName("notify_party_alerts") val notifyPartyAlerts: Boolean,
    @SerialName("notify_sync_requests") val notifySyncRequests: Boolean,
)

@Serializable
private data class PhotoRow(val position: Int, @SerialName("storage_path") val storagePath: String)

@Serializable
private data class PhotoWriteRow(
    @SerialName("user_id") val userID: String,
    val position: Int,
    @SerialName("storage_path") val storagePath: String,
)
