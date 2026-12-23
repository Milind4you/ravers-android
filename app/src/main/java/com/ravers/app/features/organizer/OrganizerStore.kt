package com.ravers.app.features.organizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.wallet.AdminTotal
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.PartyPassRow
import com.ravers.app.core.wallet.PaymentAlert
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.services.OrganizerService
import com.ravers.app.services.OrganizerServicing

/**
 * The Organizer screens' state: the caller's parties and their admins' totals (`organizer_overview()`), and
 * changes to a party's team (`party_admin_set`, `party_member_edit_set`). The server decides who sees and changes what.
 */
class OrganizerStore(private val service: OrganizerServicing) {
    /** The last good overview; kept through a failed refresh (polling), cleared when the server refuses. */
    var overview by mutableStateOf<OrganizerOverview?>(null)
        private set
    /** Why the last refresh failed, or null after a good one. */
    var error by mutableStateOf<String?>(null)
        private set

    /** Counts saved switches: an overview asked for before the latest one is out of date. */
    private var editsSaved = 0

    suspend fun refresh() {
        val asked = editsSaved
        val r = service.overview()
        if (asked != editsSaved) return
        when (r) {
            is WalletResult.Approved -> if (r.value.ok) {
                overview = r.value
                error = null
            } else {
                overview = null
                error = OrganizerMessages.forCode(r.value.code ?: "BAD_REQUEST")
            }
            is WalletResult.Declined -> error = OrganizerMessages.forCode(r.code, r.message)
            is WalletResult.Failure -> error = WalletMessages.forFailure(r.kind)
        }
    }

    /**
     * Adds ([add]) or removes the account with [email] as an admin of party [eid]. Returns null when done (the
     * overview is then refreshed), else the message to show.
     */
    suspend fun setAdmin(eid: Int, email: String, add: Boolean): String? {
        val address = email.trim()
        if (address.isEmpty()) return OrganizerMessages.ENTER_EMAIL
        return when (val r = service.setPartyAdmin(eid, address, add)) {
            is WalletResult.Approved -> if (r.value.ok) {
                refresh()
                null
            } else {
                OrganizerMessages.forSetCode(r.value.code ?: "BAD_REQUEST")
            }
            is WalletResult.Declined -> OrganizerMessages.forSetCode(r.code, r.message)
            is WalletResult.Failure -> WalletMessages.forFailure(r.kind)
        }
    }

    /** Switches being saved, by [editKey]: the new value shows until the server answers, whatever a refresh brings. */
    private val editsSaving = mutableStateMapOf<String, Boolean>()

    private fun editKey(eid: Int, userId: String) = "$eid:${userId.lowercase()}"

    /** Whether the switch of [admin] at party [eid] shows as on. */
    fun canEditShown(eid: Int, admin: AdminTotal): Boolean = editsSaving[editKey(eid, admin.userId)] ?: admin.canEdit

    fun savingEdit(eid: Int, userId: String): Boolean = editKey(eid, userId) in editsSaving

    /**
     * Lets team member [userId] edit party [eid], or stops them. Returns null when done, else the message to show;
     * the switch is then back where it was. A tap while the same switch is saving does nothing.
     */
    suspend fun setCanEdit(eid: Int, userId: String, on: Boolean): String? {
        val key = editKey(eid, userId)
        if (key in editsSaving) return null
        editsSaving[key] = on
        try {
            val problem = when (val r = service.setMemberCanEdit(eid, userId, on)) {
                is WalletResult.Approved -> if (r.value.ok) null else OrganizerMessages.forEditCode(r.value.code ?: "BAD_REQUEST")
                is WalletResult.Declined -> OrganizerMessages.forEditCode(r.code, r.message)
                is WalletResult.Failure -> WalletMessages.forFailure(r.kind)
            }
            if (problem == null) {
                editsSaved++
                overview = overview?.withCanEdit(eid, userId, on)
            }
            // Signed out in the meantime: nothing to load for.
            if (key in editsSaving) refresh()
            return problem
        } finally {
            editsSaving.remove(key)
        }
    }

    private fun OrganizerOverview.withCanEdit(eid: Int, userId: String, on: Boolean) = copy(
        parties = parties.map { p ->
            if (p.eid != eid) p else p.copy(admins = p.admins.map { if (it.userId.equals(userId, ignoreCase = true)) it.copy(canEdit = on) else it })
        },
    )

    /** Every party pass (super admins only; empty for everyone else). */
    var passes by mutableStateOf<List<PartyPassRow>>(emptyList())
        private set
    /** Why the last passes refresh failed, or null. */
    var passesError by mutableStateOf<String?>(null)
        private set

    suspend fun refreshPasses() {
        when (val r = service.passes()) {
            is WalletResult.Approved -> if (r.value.ok) {
                passes = r.value.passes
                passesError = null
            } else {
                passesError = OrganizerMessages.forPassCode(r.value.code ?: "BAD_REQUEST")
            }
            is WalletResult.Declined -> passesError = OrganizerMessages.forPassCode(r.code, r.message)
            is WalletResult.Failure -> passesError = WalletMessages.forFailure(r.kind)
        }
    }

    /**
     * Gives ([enabled]) or takes back the one-time party pass of the account with [email]. Returns null when
     * done (the passes are then refreshed), else the message to show.
     */
    suspend fun setPass(email: String, enabled: Boolean): String? {
        val address = email.trim()
        if (address.isEmpty()) return OrganizerMessages.ENTER_EMAIL
        return when (val r = service.setPass(address, enabled)) {
            is WalletResult.Approved -> if (r.value.ok) {
                refreshPasses()
                null
            } else {
                OrganizerMessages.forPassCode(r.value.code ?: "BAD_REQUEST")
            }
            is WalletResult.Declined -> OrganizerMessages.forPassCode(r.code, r.message)
            is WalletResult.Failure -> WalletMessages.forFailure(r.kind)
        }
    }

    /**
     * Takes [userId] off the team of every party and takes back a party pass they haven't used. Their parties and
     * takings stay. Returns null when done, else the message to show (whatever was already removed stays removed).
     */
    suspend fun removeOrganizer(userId: String): String? {
        val access = organizerAccess(overview?.parties.orEmpty(), passes, userId)
        var problem: String? = null
        for ((eid, email) in access.teams) {
            problem = when (val r = service.setPartyAdmin(eid, email, false)) {
                is WalletResult.Approved -> if (r.value.ok) null else OrganizerMessages.forSetCode(r.value.code ?: "BAD_REQUEST")
                is WalletResult.Declined -> OrganizerMessages.forSetCode(r.code, r.message)
                is WalletResult.Failure -> WalletMessages.forFailure(r.kind)
            }
            if (problem != null) break
        }
        if (problem == null) access.passEmail?.let { problem = setPass(it, enabled = false) }
        refresh()
        return problem
    }

    /** Payments something went wrong with (super admins only). Null until loaded; kept through a failed refresh. */
    var alerts by mutableStateOf<List<PaymentAlert>?>(null)
        private set
    /** Why the last alerts refresh failed, or null. */
    var alertsError by mutableStateOf<String?>(null)
        private set
    private var alertsAsked = 0

    suspend fun refreshAlerts() {
        val asked = ++alertsAsked
        val r = service.paymentAlerts()
        // Something newer was asked for in the meantime (after marking one): this answer is out of date.
        if (asked != alertsAsked) return
        when (r) {
            is WalletResult.Approved -> if (r.value.ok) {
                alerts = r.value.alerts
                alertsError = null
            } else {
                alerts = null
                alertsError = OrganizerMessages.forAlertCode(r.value.code ?: "BAD_REQUEST")
            }
            is WalletResult.Declined -> alertsError = OrganizerMessages.forAlertCode(r.code, r.message)
            is WalletResult.Failure -> alertsError = WalletMessages.forFailure(r.kind)
        }
    }

    /**
     * Marks the payment of alert [id] as [sorted], or undoes that. Returns null when done, else the message to
     * show. The list is loaded again after every answer from the server: a refusal means it changed.
     */
    suspend fun setAlertSorted(id: Long, sorted: Boolean): String? = when (val r = service.setPaymentAlert(id, sorted)) {
        is WalletResult.Approved -> {
            refreshAlerts()
            if (r.value.ok) null else OrganizerMessages.forAlertCode(r.value.code ?: "BAD_REQUEST")
        }
        is WalletResult.Declined -> OrganizerMessages.forAlertCode(r.code, r.message)
        is WalletResult.Failure -> WalletMessages.forFailure(r.kind)
    }

    /** Sign-out: the next account starts empty. */
    fun signedOut() {
        overview = null
        error = null
        passes = emptyList()
        passesError = null
        alertsAsked++
        alerts = null
        alertsError = null
        editsSaved++
        editsSaving.clear()
    }

    companion object {
        fun create(userID: String): OrganizerStore = OrganizerStore(OrganizerService(userID))
    }
}

/** User-facing organizer messages. */
object OrganizerMessages {
    const val ENTER_EMAIL = "Enter an email."
    const val NO_SUCH_USER = "No RAVERS account uses that email yet. Ask them to sign up first."

    fun forCode(code: String, message: String? = null): String = when (code) {
        "NO_SUCH_USER" -> NO_SUCH_USER
        "NOT_ADMIN" -> "Only RAVERS.IN organizers can see this."
        "NOT_FOUND" -> "That party wasn't found."
        else -> WalletMessages.forCode(code, message)
    }

    /**
     * `party_admin_set` refusals: as [forCode], but only a super admin or the organizer may change a team, and a bad
     * request there means the email (overview refreshes never get the email hint).
     */
    fun forSetCode(code: String, message: String? = null): String = when (code) {
        "NOT_ADMIN" -> "Only the organizer or a RAVERS.IN super admin can change this team."
        "BAD_REQUEST" -> "Check the email and try again."
        "TOO_MANY_RECEIVERS" -> "A party can have up to 4 people taking payments. Remove one first."
        else -> forCode(code, message)
    }

    /** `party_member_edit_set` refusals. */
    fun forEditCode(code: String, message: String? = null): String = when (code) {
        "NOT_ADMIN" -> "Only the organizer or a RAVERS.IN super admin can choose who edits this party."
        "NOT_FOUND" -> "That person isn't on the team any more."
        "BAD_REQUEST" -> "The organizer can always edit their party."
        else -> forCode(code, message)
    }

    /** `party_delete` refusals. */
    fun forDeleteCode(code: String, message: String? = null): String = when (code) {
        "NOT_ADMIN" -> "Only RAVERS.IN super admins can delete a party."
        else -> forCode(code, message)
    }

    /** `payment_alerts` / `payment_alert_set` refusals. */
    fun forAlertCode(code: String, message: String? = null): String = when (code) {
        "NOT_ADMIN" -> "Only RAVERS.IN super admins can see payment alerts."
        "NOT_FOUND" -> "That payment wasn't found."
        "REFUND_ON_ITS_WAY" -> "This money is already going back to the buyer. Don't send it again."
        else -> forCode(code, message)
    }

    /** `party_pass_set` / `party_passes_list` refusals. */
    fun forPassCode(code: String, message: String? = null): String = when (code) {
        "NOT_ADMIN" -> "Only RAVERS.IN super admins can give party passes."
        "BAD_REQUEST" -> "Check the email. Super admins don't need a pass."
        else -> forCode(code, message)
    }
}
