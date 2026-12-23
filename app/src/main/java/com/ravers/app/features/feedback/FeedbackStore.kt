package com.ravers.app.features.feedback

import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.BuildConfig
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.services.verifiedClient
import com.ravers.app.services.walletRpcResult
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.datetime.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Send feedback and the super admins' inbox (iOS FeedbackStore.swift), through the server's feedback_* functions.
 * The server decides who may read and change what.
 */

enum class FeedbackTopic(val wire: String, val label: String) {
    App("app", "The app"),
    Party("party", "A party"),
    Pass("ticket", "My pass"),
    Order("order", "Shop order"),
    Payment("payment", "Payment"),
    Other("other", "Something else");

    companion object {
        fun label(raw: String): String = (entries.firstOrNull { it.wire == raw } ?: Other).label
    }
}

enum class FeedbackStatus(val wire: String, val label: String) {
    New("new", "New"), InProgress("in_progress", "In progress"), Resolved("resolved", "Resolved")
}

@Serializable
data class FeedbackItem(
    val id: String,
    val category: String,
    val message: String,
    val rating: Int? = null,
    val status: String = "new",
    val reply: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("app_version") val appVersion: String? = null,
    val device: String? = null,
    @SerialName("user_name") val userName: String? = null,
    @SerialName("user_email") val userEmail: String? = null,
    val ticket: Pass? = null,
    val order: Order? = null,
) {
    @Serializable data class Pass(val party: String? = null, val pass: String? = null)
    @Serializable data class Order(val total: Double? = null)

    val state: FeedbackStatus get() = FeedbackStatus.entries.firstOrNull { it.wire == status } ?: FeedbackStatus.New
    /** "22 Dec, 7:42 PM", or null when the server's time can't be read. */
    val time: String? get() = createdAt?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { Fmt.pattern(it, "d MMM, h:mm a") }
    /** "GA, Sunset Party" or "Shop order, ₹1,200": what the feedback is about, when it says so. */
    val about: String?
        get() = when {
            ticket != null -> listOfNotNull(ticket.pass, ticket.party?.let(Fmt::titleCase)).joinToString(", ")
            order != null -> listOfNotNull("Shop order", order.total?.let { Fmt.rupees(it.toLong()) }).joinToString(", ")
            else -> null
        }
}

@Serializable data class FeedbackReply(val ok: Boolean, val code: String? = null, val field: String? = null)
@Serializable data class FeedbackMine(val ok: Boolean, val code: String? = null, val items: List<FeedbackItem> = emptyList())

@Serializable
data class FeedbackInbox(
    val ok: Boolean,
    val code: String? = null,
    val counts: Map<String, Int> = emptyMap(),
    val items: List<FeedbackItem> = emptyList(),
)

/** What goes to `feedback_submit`. */
@Serializable
data class FeedbackDraft(
    @SerialName("p_category") val category: String,
    @SerialName("p_message") val message: String,
    @SerialName("p_rating") val rating: Int?,
    @SerialName("p_app_version") val appVersion: String,
    @SerialName("p_device") val device: String,
)

/** What goes to `feedback_admin_update`. Without a reply the server keeps the old one. */
@Serializable
data class FeedbackChange(
    @SerialName("p_id") val id: String,
    @SerialName("p_status") val status: String,
    @SerialName("p_reply") val reply: String?,
)

@Serializable private data class FeedbackListRequest(@SerialName("p_status") val status: String)

interface FeedbackServicing {
    suspend fun submit(draft: FeedbackDraft): WalletResult<FeedbackReply>
    suspend fun mine(): WalletResult<FeedbackMine>
    /** Super admins only. */
    suspend fun list(status: String): WalletResult<FeedbackInbox>
    /** Super admins only. */
    suspend fun update(change: FeedbackChange): WalletResult<FeedbackReply>
}

class FeedbackService(private val expectedUserID: String?) : FeedbackServicing {
    override suspend fun submit(draft: FeedbackDraft): WalletResult<FeedbackReply> = walletRpcResult(TAG) {
        val body = verifiedClient(expectedUserID).first.postgrest.rpc("feedback_submit", draft).data
        WalletJson.decodeFromString(FeedbackReply.serializer(), body)
    }

    override suspend fun mine(): WalletResult<FeedbackMine> = walletRpcResult(TAG) {
        val body = verifiedClient(expectedUserID).first.postgrest.rpc("feedback_mine").data
        WalletJson.decodeFromString(FeedbackMine.serializer(), body)
    }

    override suspend fun list(status: String): WalletResult<FeedbackInbox> = walletRpcResult(TAG) {
        val body = verifiedClient(expectedUserID).first.postgrest.rpc("feedback_admin_list", FeedbackListRequest(status)).data
        WalletJson.decodeFromString(FeedbackInbox.serializer(), body)
    }

    override suspend fun update(change: FeedbackChange): WalletResult<FeedbackReply> = walletRpcResult(TAG) {
        val body = verifiedClient(expectedUserID).first.postgrest.rpc("feedback_admin_update", change).data
        WalletJson.decodeFromString(FeedbackReply.serializer(), body)
    }

    private companion object { const val TAG = "FeedbackService" }
}

fun feedbackMessage(code: String?, field: String? = null): String = when (code) {
    "NOT_SIGNED_IN" -> "Sign in first, then send it again."
    "RATE_LIMITED" -> "You've sent 10 messages today. Try again tomorrow."
    "NOT_ADMIN" -> "Only super admins can use the feedback inbox."
    "NOT_FOUND" -> "That message is gone. Refresh the list."
    "BAD_REQUEST" -> if (field == "message") "Write between 5 and 2,000 characters." else "Check what you wrote and try again."
    else -> "Something went wrong. Please try again."
}

/** The line on the super admin's Profile row. */
fun feedbackRowLine(new: Int?): String = when (new) {
    null -> "What people told us"
    0 -> "Nothing new"
    1 -> "1 new message"
    else -> "$new new messages"
}

private const val SHORTEST = 5
private const val LONGEST = 2000
/** The server counts characters the way Postgres does. */
private fun String.letters(): Int = codePointCount(0, length)

/** Send feedback: the form and what this person sent before. Kept in the session, so turning the phone loses nothing. */
class FeedbackStore(
    private val service: FeedbackServicing,
    private val appVersion: String = "Android ${BuildConfig.VERSION_NAME}".take(40),
    private val device: String = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}".take(80),
) {
    var topic by mutableStateOf<FeedbackTopic?>(null)
    var rating by mutableStateOf<Int?>(null)
    var message by mutableStateOf("")
    var sending by mutableStateOf(false)
        private set
    /** Why it was not sent. */
    var problem by mutableStateOf<String?>(null)
        private set
    /** Newest first. Null until loaded; kept through a failed refresh. */
    var mine by mutableStateOf<List<FeedbackItem>?>(null)
        private set
    var loadProblem by mutableStateOf<String?>(null)
        private set

    /** True once the server has it. The form keeps its words when it could not be sent. */
    suspend fun submit(): Boolean {
        if (sending) return false
        val words = message.trim()
        val about = topic
        problem = when {
            about == null -> "Pick a topic first."
            words.letters() < SHORTEST -> "Write at least 5 characters."
            words.letters() > LONGEST -> "Keep it under 2,000 characters."
            else -> null
        }
        if (about == null || problem != null) return false
        sending = true
        try {
            problem = when (val r = service.submit(FeedbackDraft(about.wire, words, rating, appVersion, device))) {
                is WalletResult.Approved -> if (r.value.ok) null else feedbackMessage(r.value.code, r.value.field)
                is WalletResult.Declined -> feedbackMessage(r.code)
                is WalletResult.Failure -> "Couldn't send it. Check your connection and try again."
            }
        } finally {
            sending = false
        }
        if (problem != null) return false
        topic = null
        rating = null
        message = ""
        return true
    }

    suspend fun loadMine() {
        when (val r = service.mine()) {
            is WalletResult.Approved -> if (r.value.ok) {
                mine = r.value.items
                loadProblem = null
            } else loadProblem = feedbackMessage(r.value.code)
            else -> loadProblem = "Couldn't load your past feedback."
        }
    }
}

/** The super admins' inbox: one list at a time. */
class FeedbackInboxStore(private val service: FeedbackServicing) {
    var status by mutableStateOf(FeedbackStatus.New)
        private set
    /** Null until loaded; kept through a failed refresh. */
    var items by mutableStateOf<List<FeedbackItem>?>(null)
        private set
    var counts by mutableStateOf<Map<String, Int>>(emptyMap())
        private set
    var newCount by mutableStateOf<Int?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var asked = 0

    /** Changes the list, clears the old one and drops an answer still on its way. */
    fun show(status: FeedbackStatus) {
        if (status == this.status) return
        asked++
        this.status = status
        items = null
        error = null
    }

    suspend fun refresh() {
        val mine = ++asked
        val r = service.list(status.wire)
        if (mine != asked) return
        when (r) {
            is WalletResult.Approved -> if (r.value.ok) {
                items = r.value.items
                counts = r.value.counts
                newCount = r.value.counts["new"] ?: 0
                error = null
            } else {
                items = null
                error = feedbackMessage(r.value.code)
            }
            is WalletResult.Declined -> error = feedbackMessage(r.code)
            is WalletResult.Failure -> error = "Check your connection and try again."
        }
    }

    /** Null when it worked, else why not. A new message counts as in progress once it has a reply. */
    suspend fun reply(item: FeedbackItem, text: String): String? {
        val words = text.trim()
        if (words.isEmpty()) return "Write a reply first."
        if (words.letters() > LONGEST) return "Keep it under 2,000 characters."
        return change(item, if (item.state == FeedbackStatus.New) FeedbackStatus.InProgress else item.state, words)
    }

    suspend fun move(item: FeedbackItem, to: FeedbackStatus): String? = change(item, to, null)

    private suspend fun change(item: FeedbackItem, to: FeedbackStatus, reply: String?): String? {
        val problem = when (val r = service.update(FeedbackChange(item.id, to.wire, reply))) {
            is WalletResult.Approved -> if (r.value.ok) null else feedbackMessage(r.value.code)
            is WalletResult.Declined -> feedbackMessage(r.code)
            is WalletResult.Failure -> "Couldn't save it. Check your connection and try again."
        }
        if (problem == null) refresh()
        return problem
    }
}
