package com.ravers.app.services

import com.ravers.app.core.model.CommunityPerson
import com.ravers.app.core.model.CommunityPost
import com.ravers.app.core.model.SwiftDateSerializer
import com.ravers.app.core.supabase.SupabaseProvider
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.storage.storage
import kotlinx.datetime.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A spare ticket someone listed for a party (`community_listings`). Shared with the iOS app. */
@Serializable
data class TicketListing(
    val id: String,
    @SerialName("party_id") val partyId: String,
    @SerialName("party_name") val partyName: String = "",
    @SerialName("tier_name") val tierName: String,
    val quantity: Int,
    @SerialName("price_each") val priceEach: Int,
    val note: String = "",
    val status: String = "active",
    @SerialName("created_at") @Serializable(with = SwiftDateSerializer::class) val createdAt: Instant,
    @SerialName("is_mine") val isMine: Boolean = false,
    val seller: CommunityPerson,
)

/** Lost or found: the two post kinds the Lost & Found board holds. */
enum class LostKind(val wire: String, val label: String) {
    Lost("lost", "Lost"),
    Found("found", "Found");

    companion object {
        fun fromWire(wire: String): LostKind? = entries.firstOrNull { it.wire == wire }
    }
}

/** Limits the server enforces on a listing (`community_list_ticket`). */
object ListingLimits {
    const val QUANTITY_MAX = 10
    const val PRICE_MAX = 200_000
    const val TIER_MAX = 40
    const val NOTE_MAX = 300
}

/**
 * The checks the sell form runs before it sends, matching the server's. Returns the field that's wrong
 * ("tier", "quantity", "price") with a message, or null when the listing can go.
 */
fun listingProblem(tier: String, quantity: Int?, priceEach: Int?): Pair<String, String>? = when {
    tier.isBlank() -> "tier" to "Pick the pass type."
    tier.trim().length > ListingLimits.TIER_MAX -> "tier" to "Keep it to ${ListingLimits.TIER_MAX} characters."
    quantity == null || quantity < 1 -> "quantity" to "List at least 1 ticket."
    quantity > ListingLimits.QUANTITY_MAX -> "quantity" to "List up to ${ListingLimits.QUANTITY_MAX} at a time."
    priceEach == null -> "price" to "Enter a price."
    priceEach > ListingLimits.PRICE_MAX -> "price" to "Keep it to 2,00,000 or less."
    else -> null
}

/** Extra Tickets and Lost & Found, over the same community RPCs the iOS app uses. */
object MarketService {

    private fun CommunityPerson.url(path: (String) -> String) =
        if (avatarPath.isNullOrEmpty() || avatarPath.startsWith("http")) this else copy(avatarPath = path(avatarPath))

    private suspend fun <T> call(
        op: CommunityOp,
        name: String,
        args: JsonObject,
        decode: (body: String, avatar: (String) -> String) -> CommunityResult<T>,
    ): CommunityResult<T> = try {
        val client = SupabaseProvider.client()
        val body = client.postgrest.rpc(name, args).data
        val bucket = client.storage.from("profile-images")
        decode(body) { bucket.publicUrl(it) }
    } catch (e: Throwable) {
        failureFrom(e, op)
    }

    // Extra Tickets

    suspend fun listings(partyId: String): CommunityResult<List<TicketListing>> =
        call(CommunityOp.Listings, "community_listings", buildJsonObject {
            put("p_party", partyId)
            put("p_sort", "newest")
        }) { body, avatar ->
            CommunityResult.Ok(decodeList<TicketListing>(body).map { it.copy(seller = it.seller.url(avatar)) })
        }

    suspend fun listTicket(partyId: String, tier: String, quantity: Int, priceEach: Int, note: String): CommunityResult<String> =
        call(CommunityOp.ListTicket, "community_list_ticket", buildJsonObject {
            put("p_party", partyId)
            put("p_tier", tier.trim())
            put("p_quantity", quantity)
            put("p_price_each", priceEach)
            put("p_note", note.trim().ifEmpty { null })
        }) { body, _ -> decodeWrapped<String>(CommunityOp.ListTicket, body, "id") }

    /** [status] is "active", "sold" or "withdrawn". */
    suspend fun setListing(id: String, status: String): CommunityResult<Unit> =
        call(CommunityOp.SetListing, "community_set_listing", buildJsonObject {
            put("p_id", id)
            put("p_status", status)
        }) { body, _ -> decodeOk(CommunityOp.SetListing, body) }

    /** Opens (or reuses) the two-person chat with the seller; returns its group id. */
    suspend fun contactSeller(listingId: String): CommunityResult<String> =
        call(CommunityOp.ContactSeller, "community_contact_seller", buildJsonObject {
            put("p_listing", listingId)
        }) { body, _ -> decodeWrapped<String>(CommunityOp.ContactSeller, body, "id") }

    // Lost & Found

    /** Lost and found posts in [city] (the party's city), newest first. */
    suspend fun lostFound(city: String): CommunityResult<List<CommunityPost>> =
        call(CommunityOp.LostFound, "community_feed", buildJsonObject {
            put("p_kind", "lostfound")
            put("p_city", city)
            put("p_limit", 50)
        }) { body, avatar ->
            CommunityResult.Ok(decodeList<CommunityPost>(body).map { it.copy(author = it.author.url(avatar)) })
        }

    /** Posts a lost or found note at [partyId]; the server fills in the party's city. */
    suspend fun postLostFound(id: String, partyId: String, kind: LostKind, body: String): CommunityResult<String> =
        call(CommunityOp.Post, "community_post", buildJsonObject {
            put("p_id", id)
            put("p_kind", kind.wire)
            put("p_party", partyId)
            put("p_city", null as String?)
            put("p_category", "general")
            put("p_body", body.trim())
        }) { reply, _ -> decodeWrapped<String>(CommunityOp.Post, reply, "id") }

    suspend fun deletePost(id: String): CommunityResult<Unit> =
        call(CommunityOp.Delete, "community_delete_post", buildJsonObject { put("p_id", id) }) { body, _ ->
            decodeOk(CommunityOp.Delete, body)
        }
}
