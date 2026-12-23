package com.ravers.app.features.organizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.services.PartyWriteReply
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.services.PartyEditing

/** The question asked before a party is deleted from the Organizer list. */
data class PartyDeletePrompt(
    val id: String,
    val name: String,
    /** People hold paid passes: the party is cancelled first, which refunds them. */
    val refund: Boolean,
    /** Why the last try failed. */
    val problem: String? = null,
) {
    val title: String get() = if (refund) "Refund everyone and delete $name?" else "Delete $name?"
    val confirmTitle: String get() = if (refund) "Refund and delete" else "Delete party"
    val message: String
        get() = listOfNotNull(problem, if (refund) REFUND_FIRST else PartyEditorStore.DELETE_CONFIRM).joinToString("\n\n")

    companion object {
        const val REFUND_FIRST = "This party has paid passes. Deleting it cancels the party and refunds every pass as Rave Tokens, " +
            "used passes too. The party page is then removed for everyone. Takings stay in the records. This can't be undone."
    }
}

/**
 * Deleting a party from the Organizer list (super admins). The server refuses while a party has paid passes, so
 * those are cancelled first, and only after a question that says so. [afterChange] runs after anything changed.
 */
class PartyDeletion(private val service: PartyEditing, private val afterChange: suspend () -> Unit) {
    var prompt by mutableStateOf<PartyDeletePrompt?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    fun ask(id: String, name: String, hasPaidPasses: Boolean) {
        if (!busy) prompt = PartyDeletePrompt(id, name, refund = hasPaidPasses)
    }

    fun dismiss() {
        if (!busy) prompt = null
    }

    /** Deletes the party asked about. True when it is gone; else the question stays, saying what went wrong. */
    suspend fun confirm(): Boolean {
        val asked = prompt ?: return false
        if (busy) return false
        busy = true
        try {
            if (asked.refund) {
                refusal(service.setStatus(asked.id, "cancelled"))?.let { prompt = asked.copy(problem = it.text); return false }
            }
            val refused = refusal(service.delete(asked.id))
            if (refused != null) {
                prompt = when {
                    // Somebody bought a pass since the list loaded: ask again, now about the refunds.
                    refused.code == "HAS_SALES" -> asked.copy(refund = true, problem = null)
                    asked.refund -> asked.copy(refund = false, problem = "$REFUNDED ${refused.text}")
                    else -> asked.copy(problem = refused.text)
                }
                if (asked.refund) afterChange()
                return false
            }
            prompt = null
            afterChange()
            return true
        } finally {
            busy = false
        }
    }

    private class Refusal(val code: String?, val text: String)

    private fun refusal(r: WalletResult<PartyWriteReply>): Refusal? = when (r) {
        is WalletResult.Approved -> if (r.value.ok) null else (r.value.code ?: "BAD_REQUEST").let { Refusal(it, OrganizerMessages.forDeleteCode(it)) }
        is WalletResult.Declined -> Refusal(r.code, OrganizerMessages.forDeleteCode(r.code, r.message))
        is WalletResult.Failure -> Refusal(null, WalletMessages.forFailure(r.kind))
    }

    companion object {
        const val REFUNDED = "The party is cancelled and everyone was refunded, but its page is still there."
    }
}
