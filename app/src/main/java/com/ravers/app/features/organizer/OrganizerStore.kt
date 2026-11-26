package com.ravers.app.features.organizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.PartyPassRow
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.services.OrganizerService
import com.ravers.app.services.OrganizerServicing

/**
 * The Organizer screens' state: the caller's parties and their admins' totals (`organizer_overview()`), and
 * super admin add / remove of party admins (`party_admin_set`). The server decides who sees and changes what.
 */
class OrganizerStore(private val service: OrganizerServicing) {
    /** The last good overview; kept through a failed refresh (polling), cleared when the server refuses. */
    var overview by mutableStateOf<OrganizerOverview?>(null)
        private set
    /** Why the last refresh failed, or null after a good one. */
    var error by mutableStateOf<String?>(null)
        private set

    suspend fun refresh() {
        when (val r = service.overview()) {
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

    /** Sign-out: the next account starts empty. */
    fun signedOut() {
        overview = null
        error = null
        passes = emptyList()
        passesError = null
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
     * `party_admin_set` refusals: as [forCode], but only a super admin may change a party's admins, and a bad
     * request there means the email (overview refreshes never get the email hint).
     */
    fun forSetCode(code: String, message: String? = null): String = when (code) {
        "NOT_ADMIN" -> "Only RAVERS.IN super admins can change a party's admins."
        "BAD_REQUEST" -> "Check the email and try again."
        else -> forCode(code, message)
    }

    /** `party_pass_set` / `party_passes_list` refusals. */
    fun forPassCode(code: String, message: String? = null): String = when (code) {
        "NOT_ADMIN" -> "Only RAVERS.IN super admins can give party passes."
        "BAD_REQUEST" -> "Check the email. Super admins don't need a pass."
        else -> forCode(code, message)
    }
}
