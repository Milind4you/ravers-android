package com.ravers.app.features.profile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.PastEvent
import com.ravers.app.core.model.ProfileMenuItem
import com.ravers.app.core.model.ProfilePreferences
import com.ravers.app.core.model.UpcomingPass
import com.ravers.app.core.model.UserProfile
import com.ravers.app.services.ProfileService
import com.ravers.app.services.ProfileServiceException
import io.github.jan.supabase.exceptions.HttpRequestException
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
    var upcomingPasses by mutableStateOf<List<UpcomingPass>>(emptyList())
    var beenThere by mutableStateOf<List<PastEvent>>(emptyList())
    var isLoading by mutableStateOf(false)
    var isSaving by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)

    // Privacy and notification settings
    var ghostMode by mutableStateOf(true)
    var showMyArea by mutableStateOf(true)
    var shareAttendance by mutableStateOf(true)
    var notifyDrops by mutableStateOf(true)
    var notifyPartyAlerts by mutableStateOf(true)
    var notifySyncRequests by mutableStateOf(true)

    private var hasLoaded = false
    private var settingsSaveJob: Job? = null

    val personalityOptions = listOf(
        "Night Owl", "Festival Head", "Underground", "Social Butterfly", "Melody Chaser", "Bass Junkie", "VIP Regular",
    )
    val genreOptions = listOf(
        "Techno", "Melodic Techno", "House", "Deep House", "Tech House", "Progressive", "Trance",
        "Drum & Bass", "Afro House", "Minimal", "Hardgroove", "Disco", "Hip-Hop", "Bollywood",
    )
    val artistOptions = ARTIST_OPTIONS
    val venueOptions = VENUE_OPTIONS
    val menuItems = listOf(
        ProfileMenuItem("ticket", "Your Passes", "Event tickets & entries", null),
        ProfileMenuItem("gift", "Rewards", "Unlock perks & drops", "2 New"),
        ProfileMenuItem("questionmark.circle", "Help & Support", "Commonly asked queries & chat", null),
        ProfileMenuItem("gearshape", "Accounts & Settings", "Payments, permissions & more", null),
    )

    val settings: ProfilePreferences
        get() = ProfilePreferences(ghostMode, showMyArea, shareAttendance, notifyDrops, notifyPartyAlerts, notifySyncRequests)

    suspend fun load(forceRefresh: Boolean = false) {
        if (!(forceRefresh || !hasLoaded) || isLoading) return
        isLoading = true
        errorMessage = null
        if (forceRefresh) profile = null
        try {
            val (loaded, loadedSettings) = service.fetchMyProfile()
            profile = loaded
            apply(loadedSettings)
            hasLoaded = true
        } catch (e: ProfileServiceException.NotAuthenticated) {
            errorMessage = "Your session has ended. Sign in with your email again to sync your profile."
        } catch (e: Exception) {
            errorMessage = message(e)
        } finally {
            isLoading = false
        }
    }

    suspend fun save(draft: UserProfile): Boolean {
        if (isSaving) return false
        isSaving = true
        errorMessage = null
        return try {
            profile = service.save(draft, settings)
            hasLoaded = true
            true
        } catch (e: Exception) {
            errorMessage = message(e)
            false
        } finally {
            isSaving = false
        }
    }

    suspend fun saveHostedRave(draft: UserProfile): Boolean {
        if (isSaving) return false
        isSaving = true
        errorMessage = null
        return try {
            service.saveHostedRave(draft)
            profile = draft
            true
        } catch (e: Exception) {
            errorMessage = message(e)
            false
        } finally {
            isSaving = false
        }
    }

    /** Debounce toggle changes so quick taps result in one write with the latest values. */
    fun scheduleSettingsSave() {
        if (!hasLoaded) return
        settingsSaveJob?.cancel()
        settingsSaveJob = scope.launch {
            delay(350)
            val current = profile ?: return@launch
            try {
                service.updateSettings(settings, current)
            } catch (e: Exception) {
                errorMessage = message(e)
            }
        }
    }

    private fun apply(s: ProfilePreferences) {
        ghostMode = s.ghostMode
        showMyArea = s.showMyArea
        shareAttendance = s.shareAttendance
        notifyDrops = s.notifyDrops
        notifyPartyAlerts = s.notifyPartyAlerts
        notifySyncRequests = s.notifySyncRequests
    }

    private fun message(error: Exception): String {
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
