package com.ravers.app.features

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.HeldPass
import com.ravers.app.core.model.ChatPreview
import com.ravers.app.core.model.LineupSlot
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.PastEvent
import com.ravers.app.core.model.Product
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
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/**
 * Shared wishlist state. Created once per signed-in session so the Home header,
 * the product detail heart, and the Wishlist screen all read the same saved items.
 */
class WishlistStore {
    /** Products the raver has hearted, newest first. */
    var products by mutableStateOf<List<Product>>(emptyList())
        private set

    val count: Int get() = products.size

    fun contains(product: Product) = products.any { it.id == product.id }

    /** Adds the product if it's new, removes it if it's already saved. */
    fun toggle(product: Product) {
        if (contains(product)) remove(product) else products = listOf(product) + products
    }

    fun remove(product: Product) {
        products = products.filterNot { it.id == product.id }
    }
}

data class CategoryOption(val id: String, val title: String, val icon: String)

class HomeViewModel {
    var heroProduct by mutableStateOf<Product?>(null)
    var newDrops by mutableStateOf<List<Product>>(emptyList())
    var catalog by mutableStateOf<List<Product>>(emptyList())
    var selectedCategory by mutableStateOf("ALL")

    // `icon` names the SF Symbol the iOS build uses; see RvIcons for the mapping.
    val categories = listOf(
        CategoryOption("ALL", "ALL", "square.grid.2x2.fill"),
        CategoryOption("HEADWEAR", "HEADWEAR", "hat.cap.fill"),
        CategoryOption("T-SHIRTS", "T-SHIRTS", "tshirt.fill"),
        CategoryOption("HOODIES", "HOODIES", "hanger"),
        CategoryOption("JACKETS", "JACKETS", "coat.fill"),
        CategoryOption("BOTTOMS", "BOTTOMS", "shoe.fill"),
        CategoryOption("ACCESSORIES", "ACCESSORIES", "eyeglasses"),
    )

    val filteredCatalog: List<Product>
        get() = if (selectedCategory == "ALL") catalog else catalog.filter { it.category == selectedCategory }

    fun load() {
        if (heroProduct != null && newDrops.isNotEmpty() && catalog.isNotEmpty()) return
        heroProduct = Product(
            id = "ravers-tee", name = "RAVERS TEE", category = "T-SHIRTS", price = 2499, compareAtPrice = 2999,
            isPartnerKey = false, imageName = "t-shirt",
            description = "Heavyweight cotton, machined seams, gone by sunrise. The flagship drop.",
            sizes = listOf("S", "M", "L", "XL"),
            specs = listOf("240 GSM combed cotton", "Machined flatlock seams", "Screen-printed wordmark", "Pre-shrunk boxy fit"),
        )
        newDrops = listOf(
            Product("drop-a", "RAVERS Zip Hoodie", "HOODIES", 4499, 5499, true, "hoody"),
            Product("drop-b", "Bomber Jacket", "JACKETS", 5499, null, true, "jacket"),
            Product("drop-c", "Signal Chain", "ACCESSORIES", 7199, null, true, "chain"),
        )
        val sizes = listOf("S", "M", "L", "XL")
        catalog = listOf(
            Product("catalog-a", "Signal Cap", "HEADWEAR", 1999, null, true, "cap",
                "Curved-brim cap with a stitched signal mark. One size, hard fit.",
                specs = listOf("Structured 6-panel", "Embroidered wordmark", "Adjustable strap back")),
            Product("catalog-b", "RAVERSIN Tee", "T-SHIRTS", 2499, null, false, "t-shirt",
                "Everyday heavyweight tee cut for the floor.", sizes,
                listOf("240 GSM combed cotton", "Ribbed crew neck", "Left-chest wordmark")),
            Product("catalog-c", "BASSLINE TECH HOODIE", "HOODIES", 3499, 4000, true, "hoody",
                "Matte technical shell with crimson zip pulls. Built for basements that run cold until the floor fills.", sizes,
                listOf("820 GSM brushed fleece", "Crimson zip hardware", "Hidden chest pocket", "Left-chest wordmark")),
            Product("catalog-d", "Bomber Jacket", "JACKETS", 5499, null, true, "jacket",
                "Insulated bomber with a matte crimson lining.", sizes,
                listOf("Water-repellent shell", "Quilted crimson lining", "Ribbed storm cuffs", "Zip stash pocket")),
            Product("catalog-e", "Cargo Pants", "BOTTOMS", 3599, null, false, "jeans",
                "Tapered technical cargos with a raver-ready silhouette.", sizes,
                listOf("Ripstop cotton blend", "Bellowed side pockets", "Adjustable ankle cuffs")),
            Product("catalog-f", "Signal Chain", "ACCESSORIES", 7199, null, true, "chain",
                "Steel signal chain finished in gunmetal.",
                specs = listOf("316L stainless steel", "Gunmetal finish", "Lobster-claw clasp")),
        )
    }
}

class PartyViewModel {
    var events by mutableStateOf<List<Event>>(emptyList())
    val genres = listOf("All", "Techno", "Melodic Techno", "House", "Drum & Bass", "Minimal", "Psytrance")
    var selectedGenre by mutableStateOf("All")
    var locationLabel by mutableStateOf("Near HSR Layout, Bengaluru")

    /** Events matching the selected genre chip. */
    val filteredEvents: List<Event>
        get() = if (selectedGenre == "All") events else events.filter { selectedGenre in it.genres }

    fun load() {
        if (events.isEmpty()) events = sampleEvents()
    }

    // Sample data (until Supabase events are wired), same as iOS.
    private fun sampleEvents(): List<Event> {
        val zone = TimeZone.currentSystemDefault()
        fun date(day: Int) = Clock.System.now().toLocalDateTime(zone).date
            .plus(day, DateTimeUnit.DAY).atTime(LocalTime(22, 0)).toInstant(zone)

        val lineup = listOf(
            LineupSlot("21:00", "NULLPOINT"),
            LineupSlot("23:00", "Tremor Kaur"),
            LineupSlot("01:00", "ARKA"),
            LineupSlot("03:00", "ARKA b2b NULLPOINT", isHeadline = true),
        )
        val about = "Raw industrial techno inside a working warehouse. One room, one system, zero phones on the floor. " +
            "Strict door, pass and ID only."
        val chat = ChatPreview(true, "Aarav", "Earplugs at the bar are free this time. Take them.")
        val held = HeldPass("Phase 1", 1, "RV70CS02XR5H2V")
        return listOf(
            Event(
                "evt-void-frequency", "VOID FREQUENCY", "Warehouse 7, Peenya Industrial Area", "Bengaluru", 14.2,
                date(8), listOf("Techno", "Industrial"), 799, "party-1",
                listOf(Pass("p1", "Phase 1", "Entry", 799, 42), Pass("p2", "Phase 2", "Entry", 999, 120)),
                "21:00", "04:00", lineup, about, goingCount = 412, heldPass = held, chatPreview = chat,
            ),
            Event(
                "evt-bassment-004", "BASSMENT 004", "The Bunker, Lower Parel", "Mumbai", null,
                date(9), listOf("Drum & Bass", "Bass"), 899, "party-2",
                listOf(Pass("p1", "Phase 1", "Entry", 899, 18)),
                "21:00", "04:00", lineup, about, goingCount = 412, heldPass = held, chatPreview = chat,
            ),
            Event(
                "evt-bassment-005", "BASSMENT 005", "The Bunker, Lower Parel", "Delhi", 20.4,
                date(9), listOf("House"), 899, "party-3",
                listOf(Pass("p1", "Phase 1", "Entry", 899, 18)),
            ),
        )
    }
}

class PartnerViewModel {
    /** Partner features unlock once the user owns any Partner Key product. */
    var isUnlocked by mutableStateOf(false)
    var nearbyCount by mutableStateOf(0)
    var photo1 by mutableStateOf<ByteArray?>(null)
    var photo2 by mutableStateOf<ByteArray?>(null)
    var genres by mutableStateOf<Set<String>>(emptySet())
    var artists by mutableStateOf<Set<String>>(emptySet())
    var partyStyles by mutableStateOf<Set<String>>(emptySet())

    val genreOptions = listOf(
        "Techno", "Melodic Techno", "Psytrance", "House", "Deep House", "Bollywood", "Bollytech",
        "Drum & Bass", "Trance", "Minimal", "Industrial", "Progressive",
    )
    val artistOptions = ARTIST_OPTIONS
    val partyStyleOptions = VENUE_OPTIONS

    /** The four things a raver tunes before discovery opens ("X OF 4 TUNED"). */
    val tunedCount: Int
        get() = listOf(photo1 != null, photo2 != null, genres.isNotEmpty(), artists.isNotEmpty()).count { it }
    val totalSteps = 4
    val bothPhotosAdded: Boolean get() = photo1 != null && photo2 != null
}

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
