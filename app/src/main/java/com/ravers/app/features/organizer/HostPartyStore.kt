package com.ravers.app.features.organizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.HostOrganizer
import com.ravers.app.core.model.HostPartyDraft
import com.ravers.app.core.model.HostPartyField
import com.ravers.app.core.model.HostPartyLimits
import com.ravers.app.core.model.HostPartyProblem
import com.ravers.app.core.model.HostPartyReply
import com.ravers.app.core.model.HostPartyRequest
import com.ravers.app.core.model.HostPartyStatus
import com.ravers.app.core.model.HostOrganizerTotals
import com.ravers.app.core.model.HostTierDraft
import com.ravers.app.core.model.hostOrganizers
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.services.HostPartyServicing
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/** The reply when it went well, else [refused] with the text to show. */
private inline fun WalletResult<HostPartyReply>.orRefuse(refused: (String) -> Nothing): HostPartyReply = when (this) {
    is WalletResult.Approved -> if (value.ok) value else refused(HostPartyMessages.forCode(value.code, value.field))
    is WalletResult.Declined -> refused(HostPartyMessages.forCode(code))
    is WalletResult.Failure -> refused(WalletMessages.forFailure(kind))
}

/** A photo in the form. [path] is where it is stored once it has been sent up. */
class HostPhoto(val key: Int, val jpeg: ByteArray) {
    internal var path: String? = null
}

/**
 * The Host a Party form and the sender's own requests. Kept by the session, so turning the phone or picking a photo
 * never loses what was typed.
 */
class HostPartyStore(
    private val service: HostPartyServicing,
    private val now: () -> Instant = { Clock.System.now() },
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    var draft by mutableStateOf(HostPartyDraft())
    val photos = mutableStateListOf<HostPhoto>()
    var sending by mutableStateOf(false)
        private set
    /** Why the last send failed. */
    var error by mutableStateOf<String?>(null)
    /** The party just sent, while its confirmation shows. */
    var sentName by mutableStateOf<String?>(null)
    /** My requests, newest first. Null until loaded; kept through a failed refresh. */
    var requests by mutableStateOf<List<HostPartyRequest>?>(null)
        private set
    var requestsError by mutableStateOf<String?>(null)
        private set

    private var tried by mutableStateOf(false)
    private var nextKey = 1
    private val problems: List<HostPartyProblem> get() = draft.problems(photos.size, now(), zone)

    /** Shown once somebody tried to send, so an empty form isn't covered in red. */
    val shownProblems: List<HostPartyProblem> get() = if (tried) problems else emptyList()
    fun problem(field: HostPartyField): String? = shownProblems.firstOrNull { it.field == field }?.message

    /** Fills in who the sender is, without touching what they already typed. */
    fun prefill(name: String, email: String, phone: String, city: String) {
        draft = draft.copy(
            hostName = draft.hostName.ifBlank { name }, email = draft.email.ifBlank { email },
            phone = draft.phone.ifBlank { phone }, city = draft.city.ifBlank { city },
        )
    }

    fun addTier() {
        if (draft.tiers.size < HostPartyLimits.TIERS) draft = draft.copy(tiers = draft.tiers + HostTierDraft(nextKey++))
    }
    fun removeTier(key: Int) { draft = draft.copy(tiers = draft.tiers.filterNot { it.key == key }) }
    fun editTier(tier: HostTierDraft) { draft = draft.copy(tiers = draft.tiers.map { if (it.key == tier.key) tier else it }) }

    fun addPhoto(jpeg: ByteArray) {
        if (photos.size < HostPartyLimits.PHOTOS) photos += HostPhoto(nextKey++, jpeg)
    }
    suspend fun removePhoto(photo: HostPhoto) {
        photos.remove(photo)
        photo.path?.let { service.removePhotos(listOf(it)) }
    }

    /** Sends the form for review. True when it arrived. */
    suspend fun send(): Boolean {
        if (sending) return false
        tried = true
        if (problems.isNotEmpty()) return false
        sending = true
        error = null
        try {
            val sent = draft
            val pictures = photos.toList()
            for (photo in pictures) if (photo.path == null) {
                photo.path = service.uploadPhoto(photo.jpeg) ?: run {
                    error = HostPartyMessages.PHOTOS_FAILED
                    return false
                }
            }
            val asked = now()
            val result = service.submit(sent, pictures.mapNotNull { it.path })
            // With no answer it may still have arrived. Asking for my requests tells, so it isn't sent a second time.
            if (!(result is WalletResult.Failure && arrived(sent, asked))) result.orRefuse { error = it; return false }
            photos.clear()
            tried = false
            sentName = sent.partyName.trim()
            draft = HostPartyDraft(hostName = sent.hostName, email = sent.email, phone = sent.phone, city = sent.city)
            loadMine()
            return true
        } finally {
            sending = false
        }
    }

    private suspend fun arrived(sent: HostPartyDraft, asked: Instant): Boolean {
        val mine = (service.mine() as? WalletResult.Approved)?.value?.takeIf { it.ok }?.requests.orEmpty()
        return mine.any {
            it.partyName == sent.partyName.trim() && it.startsAt == sent.startsAt(zone) && (it.createdAt ?: return@any false) > asked - 5.minutes
        }
    }

    suspend fun loadMine() {
        requests = service.mine().orRefuse { requestsError = it; return }.requests
        requestsError = null
    }

    /** Leaving the form: photos of a request that was never sent come down again. They go up anew on the next try. */
    suspend fun left() {
        if (sending) return
        val unsent = photos.mapNotNull { it.path }
        photos.forEach { it.path = null }
        if (unsent.isNotEmpty()) service.removePhotos(unsent)
    }

    suspend fun photoUrl(path: String): String? = service.photoUrl(path)
}

/** The super admin's side: requests by status, the review, and what every host's parties took. */
class HostAdminStore(private val service: HostPartyServicing) {
    /** Null = every status. */
    var filter by mutableStateOf<HostPartyStatus?>(HostPartyStatus.Pending)
        private set
    /** Null until loaded for the current [filter]. */
    var requests by mutableStateOf<List<HostPartyRequest>?>(null)
        private set
    var requestsError by mutableStateOf<String?>(null)
        private set
    /** How many wait for a review. Null until known. */
    var pending by mutableStateOf<Int?>(null)
        private set
    /** The draft party a request just became, while the app offers to open it. */
    var approvedPartyId by mutableStateOf<String?>(null)
    var totals by mutableStateOf<List<HostOrganizerTotals>?>(null)
        private set
    var totalsError by mutableStateOf<String?>(null)
        private set
    var organizers by mutableStateOf<List<HostOrganizer>?>(null)
        private set
    var organizersError by mutableStateOf<String?>(null)
        private set

    fun pick(status: HostPartyStatus?) {
        if (status == filter) return
        filter = status
        requests = null
        requestsError = null
    }

    suspend fun loadRequests() {
        val asked = filter
        val list = service.list(asked).orRefuse { if (asked == filter) requestsError = it; return }.requests
        if (asked == HostPartyStatus.Pending) pending = list.size
        if (asked != filter) return
        requests = list
        requestsError = null
    }

    suspend fun loadPending() {
        pending = service.list(HostPartyStatus.Pending).orRefuse { return }.requests.size
    }

    /** Approves the request (it becomes a draft party) or turns it down with [note]. Null when done, else why not. */
    suspend fun review(id: String, approve: Boolean, note: String?): String? {
        val reply = service.review(id, approve, note?.trim()?.ifEmpty { null }).orRefuse { loadRequests(); return it }
        loadRequests()
        if (approve) approvedPartyId = reply.partyId
        return null
    }

    suspend fun loadTotals() {
        totals = service.totals().orRefuse { totalsError = it; return }.organizers.sortedByDescending { it.ticketRevenue + it.tokenCollected }
        totalsError = null
    }

    suspend fun loadOrganizers() {
        val asked = service.list(null).orRefuse { organizersError = it; return }.requests
        val took = service.totals().orRefuse { organizersError = it; return }.organizers
        organizers = hostOrganizers(asked, took)
        organizersError = null
    }

    suspend fun photoUrl(path: String): String? = service.photoUrl(path)
}

object HostPartyMessages {
    const val PHOTOS_FAILED = "Couldn't send your photos. Check your connection and try again."

    fun forCode(code: String?, field: String? = null): String = when (code) {
        "NOT_ADMIN" -> "Only RAVERS.IN super admins can do this."
        "NOT_FOUND" -> "This request is gone. Refresh the list."
        "ALREADY_REVIEWED" -> "Someone already reviewed this request."
        "NOT_AUTHENTICATED" -> "Sign in again to continue."
        "RATE_LIMITED" -> "You've sent 5 requests today. Try again tomorrow."
        "BAD_REQUEST" -> "Check ${fieldLabel(field)} and try again."
        else -> "Something went wrong. Please try again."
    }

    private fun fieldLabel(field: String?): String = when (field?.substringBefore('.')) {
        "party_name" -> "the party name"
        "description" -> "the description"
        "category" -> "the category"
        "city" -> "the city"
        "venue" -> "the venue name"
        "address" -> "the venue address"
        "starts_at" -> "the date and start time"
        "ends_at" -> "the end time"
        "image_paths" -> "the photos"
        "tiers" -> "the tickets"
        "email" -> "the contact email"
        "phone" -> "the contact number"
        "host_name" -> "your name"
        "extra_info" -> "the extra details"
        "note" -> "the reason"
        else -> "the party details"
    }
}
