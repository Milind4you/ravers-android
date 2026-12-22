package com.ravers.app.services

import com.ravers.app.core.model.ChatMessage
import com.ravers.app.core.model.EventChatMessage
import com.ravers.app.core.model.EventChatRoom
import com.ravers.app.core.model.PartnerMatch
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.model.SampleSocialHistory
import com.ravers.app.core.model.SampleSocialSnapshot
import com.ravers.app.core.model.SwiftDateSerializer
import com.ravers.app.core.model.sameUuid
import com.ravers.app.core.supabase.SupabaseProvider
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.storage.storage
import kotlinx.datetime.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

interface SocialServicing {
    suspend fun candidates(): List<RaverProfile>
    suspend fun matches(): List<PartnerMatch>
    suspend fun swipe(raverID: String, action: String)
    /** This phone's Nearby key, so other phones can check it is really me. */
    suspend fun registerNearbyKey(publicKey: String)
    /** The Nearby keys of up to 100 people, by lower-case id. Someone with none is left out. */
    suspend fun nearbyKeys(users: List<String>): Map<String, List<String>>
    suspend fun unmatch(matchID: String)
    /** Reports and blocks someone on the server (`report_partner`); also ends any open match. */
    suspend fun report(raverID: String, reason: String, details: String?)
    suspend fun messages(match: PartnerMatch): List<ChatMessage>
    suspend fun send(text: String, id: String, match: PartnerMatch): ChatMessage
    suspend fun eventRoom(eventID: String): EventChatRoom
    suspend fun eventMessages(eventID: String): List<EventChatMessage>
    suspend fun sendEvent(text: String, id: String, eventID: String): EventChatMessage
    suspend fun sampleHistory(): SampleSocialSnapshot?
    suspend fun saveSampleHistory(history: SampleSocialHistory, revision: Int): SampleSocialSnapshot
}

class SocialException(message: String) : Exception(message) {
    companion object {
        fun notAuthenticated() = SocialException("Sign in again to connect with other ravers.")
        fun chatLocked() = SocialException("Chat opens three hours after you both match.")
        fun unavailable() = SocialException("Live connections are temporarily unavailable. Please try again.")
        fun invalidMessage() = SocialException("Write a message between 1 and 2,000 characters.")
    }
}

/**
 * Real matches and chat access are controlled by server functions. Sample
 * history is private account data and never grants access to another person.
 */
class SocialService(private val expectedUserID: String? = null) : SocialServicing {

    private suspend fun client(): Pair<SupabaseClient, String> {
        val client = SupabaseProvider.client()
        val user = client.auth.currentSessionOrNull()?.user ?: client.auth.retrieveUserForCurrentSession()
        if (!SupabaseProvider.isVerifiedEmailUser(user) ||
            (expectedUserID != null && !sameUuid(user.id, expectedUserID))
        ) throw SocialException.notAuthenticated()
        return client to user.id
    }

    private fun checkOwner(userID: String, client: SupabaseClient) {
        if (client.auth.currentUserOrNull()?.id != userID) throw SocialException.notAuthenticated()
    }

    private fun photo(raver: RaverProfile, client: SupabaseClient): RaverProfile =
        if (raver.imageName.isEmpty()) raver
        else raver.copy(imageName = client.storage.from("profile-images").publicUrl(raver.imageName))

    override suspend fun sampleHistory(): SampleSocialSnapshot? {
        val (client, userID) = client()
        val rows = client.from("partner_sample_history").select(Columns.list("history", "revision")) {
            filter { eq("user_id", userID) }
            limit(1)
        }.decodeList<SampleSocialSnapshot>()
        checkOwner(userID, client)
        return rows.firstOrNull()
    }

    override suspend fun saveSampleHistory(history: SampleSocialHistory, revision: Int): SampleSocialSnapshot {
        val (client, userID) = client()
        val saved = client.postgrest.rpc("save_partner_sample_history", SampleHistoryWrite(history, revision))
            .decodeList<SampleSocialSnapshot>().firstOrNull() ?: throw SocialException.unavailable()
        checkOwner(userID, client)
        return saved
    }

    override suspend fun candidates(): List<RaverProfile> {
        val (client, userID) = client()
        val rows = client.postgrest.rpc("get_partner_candidates").decodeList<RaverProfile>()
        checkOwner(userID, client)
        return rows.map { photo(it, client) }
    }

    override suspend fun matches(): List<PartnerMatch> {
        val (client, userID) = client()
        val rows = client.postgrest.rpc("get_partner_matches").decodeList<PartnerMatch>()
        checkOwner(userID, client)
        return rows.map { it.copy(raver = photo(it.raver, client)) }
    }

    override suspend fun swipe(raverID: String, action: String) {
        val (client, userID) = client()
        client.postgrest.rpc("record_partner_swipe", buildJsonObject {
            put("p_target", raverID)
            put("p_action", action)
        })
        checkOwner(userID, client)
    }

    override suspend fun registerNearbyKey(publicKey: String) {
        val (client, userID) = client()
        client.postgrest.rpc("nearby_key_register", buildJsonObject { put("p_public_key", publicKey) })
        checkOwner(userID, client)
    }

    override suspend fun nearbyKeys(users: List<String>): Map<String, List<String>> {
        if (users.isEmpty()) return emptyMap()
        val (client, userID) = client()
        val rows = client.postgrest.rpc("nearby_keys", buildJsonObject {
            put("p_users", JsonArray(users.take(100).map(::JsonPrimitive)))
        }).decodeList<NearbyKeyRow>()
        checkOwner(userID, client)
        return rows.groupBy({ it.userID.lowercase() }, { it.publicKey })
    }

    override suspend fun unmatch(matchID: String) {
        val (client, userID) = client()
        client.postgrest.rpc("end_partner_match", buildJsonObject { put("p_match", matchID) })
        checkOwner(userID, client)
    }

    override suspend fun report(raverID: String, reason: String, details: String?) {
        val (client, userID) = client()
        val result = client.postgrest.rpc("report_partner", buildJsonObject {
            put("p_target", raverID)
            put("p_reason", reason)
            put("p_details", details)
        }).decodeAs<ReportResult>()
        checkOwner(userID, client)
        if (!result.ok) throw SocialException.unavailable()
    }

    override suspend fun messages(match: PartnerMatch): List<ChatMessage> {
        val (client, userID) = client()
        val rows = client.from("partner_messages").select {
            filter { eq("match_id", match.id) }
            order("created_at", Order.DESCENDING)
            order("id", Order.DESCENDING)
            limit(100)
        }.decodeList<MessageRow>()
        checkOwner(userID, client)
        return rows.reversed().map { it.direct(match.raver.id, userID) }
    }

    override suspend fun send(text: String, id: String, match: PartnerMatch): ChatMessage {
        val (client, userID) = client()
        val row = client.postgrest.rpc("send_partner_message", buildJsonObject {
            put("p_id", id)
            put("p_match", match.id)
            put("p_body", text)
        }).decodeList<MessageRow>().firstOrNull() ?: throw SocialException.unavailable()
        checkOwner(userID, client)
        return row.direct(match.raver.id, userID)
    }

    override suspend fun eventRoom(eventID: String): EventChatRoom {
        val (client, userID) = client()
        val room = client.postgrest.rpc("join_event_chat", buildJsonObject { put("p_event", eventID) })
            .decodeList<EventChatRoom>().firstOrNull() ?: throw SocialException.unavailable()
        checkOwner(userID, client)
        return room
    }

    override suspend fun eventMessages(eventID: String): List<EventChatMessage> {
        val (client, userID) = client()
        val rows = client.postgrest.rpc("get_event_chat_messages", buildJsonObject { put("p_event", eventID) })
            .decodeList<MessageRow>()
        checkOwner(userID, client)
        return rows.reversed().map {
            EventChatMessage(it.id, it.senderName ?: "Raver", it.body, sameUuid(it.senderID, userID), it.createdAt)
        }
    }

    override suspend fun sendEvent(text: String, id: String, eventID: String): EventChatMessage {
        val (client, userID) = client()
        val row = client.postgrest.rpc("send_event_chat_message", buildJsonObject {
            put("p_id", id)
            put("p_event", eventID)
            put("p_body", text)
        }).decodeList<MessageRow>().firstOrNull() ?: throw SocialException.unavailable()
        checkOwner(userID, client)
        return EventChatMessage(row.id, row.senderName ?: "You", row.body, true, row.createdAt)
    }
}

/**
 * True for failures that say nothing about access: no connection, timeouts, dropped sockets.
 * A response from the server ([RestException]) or a [SocialException] means the request was
 * actually refused (signed out, refunded ticket, ended match), so callers should not keep
 * showing stale data for those.
 */
fun Throwable.isTransientNetworkError(): Boolean = this !is RestException && this !is SocialException

@Serializable
private data class NearbyKeyRow(
    @SerialName("user_id") val userID: String,
    @SerialName("public_key") val publicKey: String,
)

@Serializable
private data class SampleHistoryWrite(
    @SerialName("p_history") val history: SampleSocialHistory,
    @SerialName("p_revision") val revision: Int,
)

@Serializable
private data class MessageRow(
    val id: String,
    @SerialName("sender_id") val senderID: String,
    @SerialName("sender_name") val senderName: String? = null,
    val body: String,
    @SerialName("created_at") @Serializable(with = SwiftDateSerializer::class) val createdAt: Instant,
) {
    fun direct(raverID: String, userID: String) =
        ChatMessage(id = id, raverID = raverID, text = body, isMine = sameUuid(senderID, userID), sentAt = createdAt)
}

@Serializable
private data class ReportResult(val ok: Boolean = false, val code: String? = null)
