package com.ravers.app.services

import com.ravers.app.core.model.CommunityGroup
import com.ravers.app.core.model.CommunityPerson
import com.ravers.app.core.model.CommunityPost
import com.ravers.app.core.model.GroupMessage
import com.ravers.app.core.model.GroupSummary
import com.ravers.app.core.model.HiddenPost
import com.ravers.app.core.model.JoinedGroup
import com.ravers.app.core.model.Ride
import com.ravers.app.core.model.RideCreated
import com.ravers.app.core.model.RideMode
import com.ravers.app.core.model.RideRequest
import com.ravers.app.core.model.SquadCreated
import com.ravers.app.core.model.Topic
import com.ravers.app.core.supabase.SupabaseProvider
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

sealed interface CommunityResult<out T> {
    data class Ok<T>(val value: T) : CommunityResult<T>
    data class Failed(val code: String, val message: String) : CommunityResult<Nothing>
}

enum class CommunityOp {
    Feed, Post, Delete, Like, Report, Hide, Hidden, Moderator,
    Rides, OfferRide, RequestSeat, AnswerSeat, CloseRide, RideRequests,
    MyGroups, Group, CreateSquad, Join, Leave, Messages, Send,
    Listings, ListTicket, SetListing, ContactSeller, LostFound,
    Crews, JoinCrew, StartCrew,
}

/** Turns the server's `code` into the app's code. A missing code is [UNKNOWN]; most codes pass through. */
fun failureCode(op: CommunityOp, serverCode: String?): String = when {
    serverCode == null -> "UNKNOWN"
    op == CommunityOp.Join && serverCode == "NOT_FOUND" -> "INVITE_INVALID"
    op == CommunityOp.Join && serverCode == "PARTY_CLOSED" -> "INVITE_EXPIRED"
    op == CommunityOp.Join && serverCode == "FULL" -> "GROUP_FULL"
    op == CommunityOp.JoinCrew && serverCode == "FULL" -> "CREW_FULL"
    op == CommunityOp.AnswerSeat && serverCode == "FULL" -> "RIDE_FULL"
    op == CommunityOp.RequestSeat && serverCode == "CLOSED" -> "RIDE_CLOSED"
    else -> serverCode
}

/** Codes for errors the server raises (SQLSTATE plus hint) instead of returning. */
fun exceptionCode(sqlState: String?, hint: String?): String = when {
    hint == "NOT_ADULT" || hint == "NOT_MEMBER" || hint == "RATE_LIMITED" -> hint
    sqlState == "42501" && hint == null -> "NOT_SIGNED_IN"
    else -> "UNKNOWN"
}

fun communityMessage(code: String): String = when (code) {
    "NOT_SIGNED_IN" -> "Sign in to use Community."
    "NOT_ADULT" -> "Confirm you're 18 or older to use Community."
    "PROFILE_INCOMPLETE" -> "Add your name and photo to post."
    "BAD_REQUEST" -> "Check the details and try again."
    "NOT_FOUND" -> "That's no longer here."
    "PARTY_CLOSED" -> "This party has ended."
    "INVITE_INVALID" -> "That code doesn't match a group."
    "INVITE_EXPIRED" -> "This party is over, so the invite has expired."
    "GROUP_FULL" -> "This group already has 30 people."
    "CREW_FULL" -> "This crew is full."
    "RIDE_FULL" -> "This ride is full."
    "RIDE_CLOSED" -> "This ride has closed."
    "OWN_RIDE" -> "This is your ride."
    "OWN_LISTING" -> "This is your listing."
    "OWN_POST" -> "You can't report your own post."
    "NOT_MEMBER" -> "You're not in this group."
    "NOT_ADMIN" -> "Only this party's organizers can do that."
    "RATE_LIMITED" -> "You're doing that too fast. Try again in a minute."
    "NETWORK" -> "No connection. Try again when you have signal."
    else -> "Something went wrong. Try again."
}

internal fun failed(code: String) = CommunityResult.Failed(code, communityMessage(code))

internal object CommunityJson {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
}

/** Bare-array RPCs. Throws [SerializationException] on an unexpected shape. */
internal inline fun <reified T> decodeList(body: String): List<T> =
    CommunityJson.json.decodeFromString<List<T>>(body)

private fun wrappedFailure(op: CommunityOp, obj: JsonObject): CommunityResult.Failed? {
    if (obj["ok"]?.jsonPrimitive?.booleanOrNull == true) return null
    val code = obj["code"]?.jsonPrimitive?.contentOrNull
    return failed(failureCode(op, code))
}

/**
 * `{ok, ...}` RPCs. On `ok:true` decodes [key] (or the whole object when [key] is null); on `ok:false`
 * returns the mapped failure. Throws [SerializationException] on an unexpected shape.
 */
internal inline fun <reified T> decodeWrapped(op: CommunityOp, body: String, key: String?): CommunityResult<T> {
    val obj = CommunityJson.json.parseToJsonElement(body).jsonObject
    wrappedFailure(op, obj)?.let { return it }
    val element = if (key == null) obj else obj[key] ?: throw SerializationException("Missing $key")
    return CommunityResult.Ok(CommunityJson.json.decodeFromJsonElement<T>(element))
}

/** `{ok}` RPCs that carry no value. */
internal fun decodeOk(op: CommunityOp, body: String): CommunityResult<Unit> {
    val obj = CommunityJson.json.parseToJsonElement(body).jsonObject
    return wrappedFailure(op, obj) ?: CommunityResult.Ok(Unit)
}

/**
 * Maps anything thrown by an RPC call to a [CommunityResult.Failed]; [CancellationException] is rethrown.
 *
 * supabase-kt 3.0.3 builds a [RestException] from PostgREST's `{code, message, details, hint}` with
 * `error = message` and `description = details ?: hint`, and keeps only the HTTP status (no SQLSTATE).
 * The community functions raise with a hint and no details (checked in the live database:
 * `NOT_ADULT`, `NOT_MEMBER`, `RATE_LIMITED`), so `description` carries the hint. As a fallback the
 * message text is matched too. 401 and 403 are how PostgREST reports `42501`.
 */
internal fun failureFrom(e: Throwable, @Suppress("UNUSED_PARAMETER") op: CommunityOp): CommunityResult.Failed {
    if (e is CancellationException) throw e
    return when (e) {
        is RestException -> {
            val sqlState = if (e.statusCode == 401 || e.statusCode == 403) "42501" else null
            val texts = listOfNotNull(e.description, e.error, e.message)
            val hint = e.description?.trim()?.takeIf { it.isNotEmpty() }
            val known = listOf("NOT_ADULT", "NOT_MEMBER", "RATE_LIMITED")
            val code = when {
                hint in known -> exceptionCode(sqlState, hint)
                else -> known.firstOrNull { k -> texts.any { it.contains(k) } }
                    ?: when {
                        texts.any { it.contains("Too many requests", ignoreCase = true) } -> "RATE_LIMITED"
                        texts.any { it.contains("Join this group", ignoreCase = true) } -> "NOT_MEMBER"
                        texts.any { it.contains("18 or older", ignoreCase = true) } -> "NOT_ADULT"
                        else -> exceptionCode(sqlState, hint)
                    }
            }
            failed(code)
        }
        is SerializationException, is IllegalArgumentException -> failed("UNKNOWN")
        else -> failed(if (e.isTransientNetworkError()) "NETWORK" else "UNKNOWN")
    }
}

interface CommunityServicing {
    // Board
    suspend fun feed(partyId: String, topic: Topic?, before: Instant?): CommunityResult<List<CommunityPost>>
    suspend fun post(id: String, partyId: String, topic: Topic, body: String): CommunityResult<String>
    suspend fun deletePost(id: String): CommunityResult<Unit>
    suspend fun toggleLike(postId: String): CommunityResult<Boolean>

    // Moderation
    suspend fun report(postId: String, reason: String): CommunityResult<Boolean>
    suspend fun hide(postId: String, hidden: Boolean): CommunityResult<Boolean>
    suspend fun hiddenPosts(partyId: String?): CommunityResult<List<HiddenPost>>
    suspend fun isModerator(partyId: String): CommunityResult<Boolean>

    // Rides
    suspend fun rides(partyId: String): CommunityResult<List<Ride>>
    suspend fun offerRide(
        partyId: String, mode: RideMode, from: String, departAt: Instant, seats: Int, costShare: Int, note: String,
    ): CommunityResult<RideCreated>
    suspend fun requestSeat(rideId: String, note: String): CommunityResult<Unit>
    suspend fun cancelSeat(rideId: String): CommunityResult<Unit>
    suspend fun answerSeat(rideId: String, riderId: String, accept: Boolean): CommunityResult<Unit>
    suspend fun closeRide(rideId: String, open: Boolean): CommunityResult<Unit>
    suspend fun rideRequests(rideId: String): CommunityResult<List<RideRequest>>

    // Groups
    suspend fun myGroups(): CommunityResult<List<GroupSummary>>
    suspend fun group(groupId: String): CommunityResult<CommunityGroup>
    /** [partyId] is null for a group that is not about one party. */
    suspend fun createSquad(name: String, partyId: String?): CommunityResult<SquadCreated>
    suspend fun joinGroup(code: String): CommunityResult<JoinedGroup>
    suspend fun leaveGroup(groupId: String): CommunityResult<Unit>
    suspend fun messages(groupId: String, before: Instant?): CommunityResult<List<GroupMessage>>
    suspend fun send(groupId: String, id: String, body: String): CommunityResult<Unit>
}

/** Calls the community RPCs as the signed-in user. The server decides who may read and write. */
class CommunityService : CommunityServicing {

    private fun CommunityPerson.url(path: (String) -> String) =
        if (avatarPath.isNullOrEmpty() || avatarPath.startsWith("http")) this else copy(avatarPath = path(avatarPath))

    private suspend fun <T> call(
        op: CommunityOp,
        name: String,
        args: JsonObject = buildJsonObject {},
        decode: (body: String, avatar: (String) -> String) -> CommunityResult<T>,
    ): CommunityResult<T> = try {
        val client = SupabaseProvider.client()
        val body = client.postgrest.rpc(name, args).data
        val bucket = client.storage.from("profile-images")
        decode(body) { bucket.publicUrl(it) }
    } catch (e: Throwable) {
        failureFrom(e, op)
    }

    // Board

    override suspend fun feed(partyId: String, topic: Topic?, before: Instant?) =
        call(CommunityOp.Feed, "community_feed", buildJsonObject {
            put("p_kind", "discussion")
            put("p_party", partyId)
            put("p_category", topic?.wire)
            put("p_before", before?.toString())
            put("p_limit", 20)
        }) { body, avatar ->
            CommunityResult.Ok(decodeList<CommunityPost>(body).map { it.copy(author = it.author.url(avatar)) })
        }

    override suspend fun post(id: String, partyId: String, topic: Topic, body: String) =
        call(CommunityOp.Post, "community_post", buildJsonObject {
            put("p_id", id)
            put("p_kind", "discussion")
            put("p_party", partyId)
            put("p_city", null as String?)
            put("p_category", topic.wire)
            put("p_body", body)
        }) { reply, _ -> decodeWrapped<String>(CommunityOp.Post, reply, "id") }

    override suspend fun deletePost(id: String) =
        call(CommunityOp.Delete, "community_delete_post", buildJsonObject { put("p_id", id) }) { body, _ ->
            decodeOk(CommunityOp.Delete, body)
        }

    override suspend fun toggleLike(postId: String) =
        call(CommunityOp.Like, "community_toggle_like", buildJsonObject { put("p_post", postId) }) { body, _ ->
            decodeWrapped<Boolean>(CommunityOp.Like, body, "liked")
        }

    // Moderation

    override suspend fun report(postId: String, reason: String) =
        call(CommunityOp.Report, "community_report", buildJsonObject {
            put("p_post", postId)
            put("p_reason", reason)
        }) { body, _ -> decodeWrapped<Boolean>(CommunityOp.Report, body, "hidden") }

    override suspend fun hide(postId: String, hidden: Boolean) =
        call(CommunityOp.Hide, "community_hide", buildJsonObject {
            put("p_post", postId)
            put("p_hidden", hidden)
        }) { body, _ -> decodeWrapped<Boolean>(CommunityOp.Hide, body, "hidden") }

    override suspend fun hiddenPosts(partyId: String?) =
        call(CommunityOp.Hidden, "community_hidden", buildJsonObject { put("p_party", partyId) }) { body, avatar ->
            when (val r = decodeWrapped<List<HiddenPost>>(CommunityOp.Hidden, body, "items")) {
                is CommunityResult.Ok -> CommunityResult.Ok(r.value.map { it.copy(author = it.author.url(avatar)) })
                is CommunityResult.Failed -> r
            }
        }

    override suspend fun isModerator(partyId: String) =
        call(CommunityOp.Moderator, "community_moderator", buildJsonObject { put("p_party", partyId) }) { body, _ ->
            decodeWrapped<Boolean>(CommunityOp.Moderator, body, "moderator")
        }

    // Rides

    override suspend fun rides(partyId: String) =
        call(CommunityOp.Rides, "community_rides", buildJsonObject { put("p_party", partyId) }) { body, avatar ->
            CommunityResult.Ok(decodeList<Ride>(body).map { it.copy(driver = it.driver.url(avatar)) })
        }

    override suspend fun offerRide(
        partyId: String, mode: RideMode, from: String, departAt: Instant, seats: Int, costShare: Int, note: String,
    ) = call(CommunityOp.OfferRide, "community_offer_ride", buildJsonObject {
        put("p_party", partyId)
        put("p_mode", mode.wire)
        put("p_from", from)
        put("p_depart_at", departAt.toString())
        put("p_seats", seats)
        put("p_cost_share", costShare)
        put("p_note", note)
    }) { body, _ -> decodeWrapped<RideCreated>(CommunityOp.OfferRide, body, null) }

    override suspend fun requestSeat(rideId: String, note: String) =
        call(CommunityOp.RequestSeat, "community_request_seat", buildJsonObject {
            put("p_ride", rideId)
            put("p_note", note)
        }) { body, _ -> decodeOk(CommunityOp.RequestSeat, body) }

    override suspend fun cancelSeat(rideId: String) =
        call(CommunityOp.RequestSeat, "community_request_seat", buildJsonObject {
            put("p_ride", rideId)
            put("p_cancel", true)
        }) { body, _ -> decodeOk(CommunityOp.RequestSeat, body) }

    override suspend fun answerSeat(rideId: String, riderId: String, accept: Boolean) =
        call(CommunityOp.AnswerSeat, "community_answer_seat", buildJsonObject {
            put("p_ride", rideId)
            put("p_rider", riderId)
            put("p_accept", accept)
        }) { body, _ -> decodeOk(CommunityOp.AnswerSeat, body) }

    override suspend fun closeRide(rideId: String, open: Boolean) =
        call(CommunityOp.CloseRide, "community_close_ride", buildJsonObject {
            put("p_ride", rideId)
            put("p_open", open)
        }) { body, _ -> decodeOk(CommunityOp.CloseRide, body) }

    override suspend fun rideRequests(rideId: String) =
        call(CommunityOp.RideRequests, "community_ride_requests", buildJsonObject { put("p_ride", rideId) }) { body, avatar ->
            CommunityResult.Ok(decodeList<RideRequest>(body).map { it.copy(rider = it.rider.url(avatar)) })
        }

    // Groups

    override suspend fun myGroups() =
        call(CommunityOp.MyGroups, "community_my_groups") { body, _ -> CommunityResult.Ok(decodeList<GroupSummary>(body)) }

    override suspend fun group(groupId: String) =
        call(CommunityOp.Group, "community_group", buildJsonObject { put("p_group", groupId) }) { body, avatar ->
            when (val r = decodeWrapped<CommunityGroup>(CommunityOp.Group, body, "group")) {
                is CommunityResult.Ok -> CommunityResult.Ok(
                    r.value.copy(members = r.value.members.map { m ->
                        if (m.avatarPath.isNullOrEmpty() || m.avatarPath.startsWith("http")) m
                        else m.copy(avatarPath = avatar(m.avatarPath))
                    }),
                )
                is CommunityResult.Failed -> r
            }
        }

    override suspend fun createSquad(name: String, partyId: String?) =
        call(CommunityOp.CreateSquad, "community_create_squad", buildJsonObject {
            put("p_name", name)
            put("p_party", partyId)
        }) { body, _ -> decodeWrapped<SquadCreated>(CommunityOp.CreateSquad, body, null) }

    override suspend fun joinGroup(code: String) =
        call(CommunityOp.Join, "community_join_group", buildJsonObject {
            put("p_code", code.filterNot { it.isWhitespace() }.uppercase())
        }) { body, _ -> decodeWrapped<JoinedGroup>(CommunityOp.Join, body, null) }

    override suspend fun leaveGroup(groupId: String) =
        call(CommunityOp.Leave, "community_leave_group", buildJsonObject { put("p_group", groupId) }) { body, _ ->
            decodeOk(CommunityOp.Leave, body)
        }

    override suspend fun messages(groupId: String, before: Instant?) =
        call(CommunityOp.Messages, "community_group_messages", buildJsonObject {
            put("p_group", groupId)
            put("p_before", before?.toString())
        }) { body, avatar ->
            CommunityResult.Ok(decodeList<GroupMessage>(body).map { it.copy(sender = it.sender.url(avatar)) })
        }.withVoice(groupId, before)

    /** Voice notes live in their own list, so older apps never meet a kind they don't know. Without them the chat still opens. */
    private suspend fun CommunityResult<List<GroupMessage>>.withVoice(groupId: String, before: Instant?): CommunityResult<List<GroupMessage>> {
        if (this !is CommunityResult.Ok) return this
        val voice = call(CommunityOp.Messages, "community_group_voice", buildJsonObject {
            put("p_group", groupId)
            put("p_before", before?.toString())
        }) { body, avatar ->
            CommunityResult.Ok(decodeList<GroupMessage>(body).map { it.copy(sender = it.sender.url(avatar)) })
        }
        return if (voice is CommunityResult.Ok) CommunityResult.Ok(value + voice.value) else this
    }

    override suspend fun send(groupId: String, id: String, body: String) =
        call(CommunityOp.Send, "community_send", buildJsonObject {
            put("p_group", groupId)
            put("p_id", id)
            put("p_body", body)
        }) { reply, _ -> decodeOk(CommunityOp.Send, reply) }
}
