package com.ravers.app.features.profile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.ProfilePreferences
import com.ravers.app.core.model.UserProfile
import com.ravers.app.services.ProfileService
import com.ravers.app.services.ProfileServiceException
import io.github.jan.supabase.exceptions.HttpRequestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val ARTIST_OPTIONS = listOf(
    "Amelie Lens", "Tale Of Us", "ARKA", "Colyn", "Astrix", "Vini Vici", "Peggy Gou", "Ritviz",
    "Nucleya", "Sub Focus", "Nolsie", "NULLPOINT", "Mirage Skin", "Ana Verma", "BPRDJ", "Ricardo Villalobos",
)
val VENUE_OPTIONS = listOf("Warehouse", "Open-Air", "Rooftop", "Forest", "Bunker", "Afterhours")

class ProfileViewModel(
    private val scope: CoroutineScope,
    private val service: ProfileService = ProfileService(),
) {
    var profile by mutableStateOf<UserProfile?>(null)
    var isLoading by mutableStateOf(false)
    var isSaving by mutableStateOf(false)
    /** Save/settings failures, shown as an alert by the screen that triggered them. */
    var errorMessage by mutableStateOf<String?>(null)
    /** The last load failure. Screens show it as an error state (no profile yet) or a banner (stale profile). */
    var loadError by mutableStateOf<String?>(null)
        private set

    // Privacy and notification settings
    var ghostMode by mutableStateOf(true)
    var showMyArea by mutableStateOf(true)
    var shareAttendance by mutableStateOf(true)
    var notifyDrops by mutableStateOf(true)
    var notifyPartyAlerts by mutableStateOf(true)
    var notifySyncRequests by mutableStateOf(true)

    private var hasLoaded by mutableStateOf(false)
    private var settingsSaveJob: Job? = null
    /** The settings last confirmed by the server; toggles revert to these when a save fails. */
    private var savedSettings: ProfilePreferences? = null
    /** Bumped by every write so a refresh that started earlier can't overwrite newer data. */
    private var revision = 0

    /** Toggles are only editable once the real settings have loaded. */
    val settingsReady: Boolean get() = hasLoaded && profile != null

    val personalityOptions = listOf(
        "Night Owl", "Festival Head", "Underground", "Social Butterfly", "Melody Chaser", "Bass Junkie", "VIP Regular",
    )
    val genreOptions = listOf(
        "Techno", "Melodic Techno", "House", "Deep House", "Tech House", "Progressive", "Trance",
        "Drum & Bass", "Afro House", "Minimal", "Hardgroove", "Disco", "Hip-Hop", "Bollywood",
    )
    val artistOptions = ARTIST_OPTIONS
    val venueOptions = VENUE_OPTIONS

    val settings: ProfilePreferences
        get() = ProfilePreferences(ghostMode, showMyArea, shareAttendance, notifyDrops, notifyPartyAlerts, notifySyncRequests)

    /**
     * Loads the profile once, or again with [forceRefresh]. A refresh keeps the current
     * profile on screen and swaps in the new one only when it arrives.
     */
    suspend fun load(forceRefresh: Boolean = false) {
        if (!(forceRefresh || !hasLoaded) || isLoading) return
        isLoading = true
        val startRevision = revision
        try {
            val (loaded, loadedSettings) = service.fetchMyProfile()
            // A save that finished while this fetch was in flight is newer; keep it.
            if (revision == startRevision) {
                profile = loaded
                if (settingsSaveJob?.isActive != true) {
                    apply(loadedSettings)
                    savedSettings = loadedSettings
                }
            }
            hasLoaded = true
            loadError = null
        } catch (e: ProfileServiceException.NotAuthenticated) {
            loadError = "Your session has ended. Sign in with your email again to sync your profile."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = if (e is HttpRequestException) "Couldn't reach RAVERS.IN. Check your connection and try again." else message(e)
        } finally {
            isLoading = false
        }
    }

    suspend fun save(draft: UserProfile): Boolean {
        if (isSaving) return false
        isSaving = true
        errorMessage = null
        return try {
            val current = settings
            profile = service.save(draft, current)
            revision++
            savedSettings = current
            hasLoaded = true
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = message(e)
            false
        } finally {
            isSaving = false
        }
    }

    /** Publishes the draft's hosted rave, or unpublishes it when `draft.isHostingRave` is false. */
    suspend fun saveHostedRave(draft: UserProfile): Boolean {
        if (isSaving) return false
        isSaving = true
        errorMessage = null
        return try {
            service.saveHostedRave(draft)
            profile = draft
            revision++
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = message(e)
            false
        } finally {
            isSaving = false
        }
    }

    /**
     * Debounce toggle changes so quick taps result in one write with the latest values.
     * If the write fails the toggles snap back to the last saved values and [errorMessage] is set.
     */
    fun scheduleSettingsSave() {
        if (!settingsReady) return
        settingsSaveJob?.cancel()
        settingsSaveJob = scope.launch {
            delay(350)
            val current = profile ?: return@launch
            val pending = settings
            try {
                service.updateSettings(pending, current)
                savedSettings = pending
                revision++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                savedSettings?.let { apply(it) }
                errorMessage = "Couldn't save your settings, so they were switched back. ${message(e)}"
            }
        }
    }

    /**
     * Deletes the account (storage files, then the `delete_my_account` RPC) and signs out locally.
     * Throws so the caller can show the right message; see [ProfileService.deleteAccount].
     */
    suspend fun deleteAccount() = service.deleteAccount()

    /** The sign-in email, falling back to the profile's contact email. */
    val accountEmail: String?
        get() = service.accountEmail()?.takeIf { it.isNotBlank() } ?: profile?.email?.takeIf { it.isNotBlank() }

    private fun apply(s: ProfilePreferences) {
        ghostMode = s.ghostMode
        showMyArea = s.showMyArea
        shareAttendance = s.shareAttendance
        notifyDrops = s.notifyDrops
        notifyPartyAlerts = s.notifyPartyAlerts
        notifySyncRequests = s.notifySyncRequests
    }

    fun message(error: Exception): String {
        val text = (error.message ?: "").lowercase()
        return when {
            "duplicate key" in text || "profiles_handle_key" in text || "profiles_handle_unique" in text ->
                "That handle is already taken. Try another one."
            "row-level security" in text || "permission denied" in text || "unauthorized" in text ->
                "Supabase blocked this profile request. Check the profile table policies and sign-in session."
            error is HttpRequestException -> "No internet connection. Your changes are still on this screen; try saving again."
            else -> error.message ?: "Something went wrong."
        }
    }
}
