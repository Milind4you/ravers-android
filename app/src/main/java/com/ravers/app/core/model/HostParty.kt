package com.ravers.app.core.model

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/*
 * Host a Party: anyone signed in sends a party for review, a super admin approves it (which makes a DRAFT party for
 * the party editor) or turns it down with a reason. Publishing from the editor makes the request `published` and the
 * host an admin of the party. The twin of iOS HostPartyService.
 */

/** The server's limits (host_party_request_submit). A party address over 200 can't be published, so the form stops there. */
object HostPartyLimits {
    const val DESCRIPTION = 2000
    const val EXTRA = 1000
    const val NOTE = 1000
    const val PHOTOS = 6
    const val TIERS = 6
    const val MAX_PRICE = 200_000L
    const val MAX_QUANTITY = 10_000
    val categories = listOf("House", "Techno", "Bollywood", "Hip-Hop", "EDM", "Other")
}

enum class HostPartyStatus(val wire: String, val label: String) {
    Pending("pending", "Pending"), Approved("approved", "Approved"), Rejected("rejected", "Rejected"), Published("published", "Published");

    companion object {
        /** A status this app doesn't know reads as pending. */
        fun parse(raw: String?): HostPartyStatus = entries.firstOrNull { it.wire == raw?.lowercase() } ?: Pending
    }
}

data class HostPartyTier(val name: String, val price: Long, val quantity: Int)

data class HostPartyRequest(
    val id: String,
    val userId: String = "",
    val hostName: String = "",
    val email: String = "",
    val phone: String = "",
    val partyName: String = "",
    val description: String = "",
    val category: String = "",
    val city: String = "",
    val venue: String = "",
    val address: String = "",
    val startsAt: Instant? = null,
    val endsAt: Instant? = null,
    val photos: List<String> = emptyList(),
    val tiers: List<HostPartyTier> = emptyList(),
    val extraInfo: String = "",
    val status: HostPartyStatus = HostPartyStatus.Pending,
    val reviewNote: String? = null,
    val partyId: String? = null,
    val createdAt: Instant? = null,
    /** In a super admin's list only: the host's profile name and the status of the party made from this request. */
    val profileName: String? = null,
    val partyStatus: String? = null,
) {
    val ticketCount: Int get() = tiers.sumOf { it.quantity }
    val organizerLabel: String get() = listOf(profileName, hostName, email).firstOrNull { !it.isNullOrBlank() }?.trim() ?: "Organizer"
    /** "The Warehouse, Pune". */
    val place: String get() = listOf(venue, city).filter { it.isNotBlank() }.joinToString(", ")
}

/** Someone who takes Rave Tokens at a party, and what they took. [isOrganizer]: the one who hosted it. */
data class HostReceiver(val userId: String?, val email: String, val name: String, val total: Long, val receipts: Int, val isOrganizer: Boolean) {
    val label: String get() = name.trim().ifEmpty { email.ifEmpty { "Deleted account" } }
}

data class HostPartyTotals(
    val partyId: String,
    val name: String,
    val status: String?,
    val startsAt: Instant?,
    val ticketsSold: Int,
    val bookings: Int,
    val ticketRevenue: Long,
    val tokenCollected: Long,
    val receivers: List<HostReceiver>,
)

/** One host's published parties and what they took. */
data class HostOrganizerTotals(val userId: String, val name: String, val email: String, val parties: List<HostPartyTotals>) {
    val label: String get() = name.trim().ifEmpty { email.ifEmpty { "Organizer" } }
    val ticketRevenue: Long get() = parties.sumOf { it.ticketRevenue }
    val tokenCollected: Long get() = parties.sumOf { it.tokenCollected }
    val ticketsSold: Int get() = parties.sumOf { it.ticketsSold }
}

/** Every reply of the host_party functions. Read leniently: a row that can't be read is left out, never the whole list. */
data class HostPartyReply(
    val ok: Boolean,
    val code: String? = null,
    val field: String? = null,
    val id: String? = null,
    val partyId: String? = null,
    val requests: List<HostPartyRequest> = emptyList(),
    val organizers: List<HostOrganizerTotals> = emptyList(),
) {
    companion object {
        fun parse(body: String): HostPartyReply {
            val o = Json.parseToJsonElement(body) as? JsonObject ?: return HostPartyReply(ok = false)
            return HostPartyReply(
                ok = o.flag("ok"),
                code = o.text("code"),
                field = o.text("field"),
                id = o.text("id"),
                partyId = o.text("party_id"),
                requests = o.rows("requests").mapNotNull(::request),
                organizers = o.rows("organizers").mapNotNull(::organizer),
            )
        }

        private fun request(o: JsonObject): HostPartyRequest? {
            fun s(key: String) = o.text(key).orEmpty()
            return HostPartyRequest(
                id = o.text("id")?.lowercase() ?: return null,
                userId = s("user_id").lowercase(),
                hostName = s("host_name"), email = s("email"), phone = s("phone"),
                partyName = s("party_name"), description = s("description"), category = s("category"),
                city = s("city"), venue = s("venue"), address = s("address"),
                startsAt = o.instant("starts_at"), endsAt = o.instant("ends_at"),
                photos = (o["image_paths"] as? JsonArray).orEmpty().mapNotNull(::textOf),
                tiers = o.rows("tiers").map { HostPartyTier(it.text("name").orEmpty(), it.number("price"), it.number("quantity").toInt()) },
                extraInfo = s("extra_info"),
                status = HostPartyStatus.parse(o.text("status")),
                reviewNote = o.text("review_note"),
                partyId = o.text("party_id"),
                createdAt = o.instant("created_at"),
                profileName = o.text("organizer_display_name"),
                partyStatus = o.text("party_status"),
            )
        }

        private fun organizer(o: JsonObject): HostOrganizerTotals? {
            val user = o.text("user_id")?.lowercase() ?: return null
            return HostOrganizerTotals(
                userId = user,
                name = o.text("name").orEmpty(),
                email = o.text("email").orEmpty(),
                parties = o.rows("parties").mapNotNull { p ->
                    val id = p.text("party_id") ?: return@mapNotNull null
                    HostPartyTotals(
                        partyId = id,
                        name = p.text("name") ?: id,
                        status = p.text("status"),
                        startsAt = p.instant("starts_at"),
                        ticketsSold = p.number("tickets_sold").toInt(),
                        bookings = p.number("bookings").toInt(),
                        ticketRevenue = p.number("ticket_revenue"),
                        tokenCollected = p.number("token_collected"),
                        receivers = p.rows("receivers").map { r ->
                            HostReceiver(
                                r.text("user_id")?.lowercase(), r.text("email").orEmpty(), r.text("name").orEmpty(),
                                r.number("total"), r.number("receipts").toInt(), r.flag("is_organizer"),
                            )
                        },
                    )
                },
            )
        }
    }
}

private fun textOf(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it.isNotEmpty() }
private fun JsonObject.text(key: String): String? = textOf(this[key])
private fun JsonObject.flag(key: String): Boolean = text(key) == "true"
private fun JsonObject.rows(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
/** A whole number that may come as an integer, a decimal or text. */
private fun JsonObject.number(key: String): Long = text(key)?.toDoubleOrNull()?.let(Math::round) ?: 0
private fun JsonObject.instant(key: String): Instant? = text(key)?.let { runCatching { Instant.parse(it) }.getOrNull() }

/** The code of an error the server raised instead of replying: the 6th request in a day, or a lost sign-in. */
fun hostPartyRefusal(error: String): String? = when {
    "RATE_LIMITED" in error || "54000" in error -> "RATE_LIMITED"
    "42501" in error || "Sign in again" in error -> "NOT_AUTHENTICATED"
    else -> null
}

// ───────────────────────── The form ─────────────────────────

/** A ticket category as typed. [key] tells rows apart while they are added and removed. */
data class HostTierDraft(val key: Int, val name: String = "", val price: String = "", val quantity: String = "")

/** Which part of the form a problem belongs to. */
sealed interface HostPartyField {
    data object PartyName : HostPartyField
    data object Description : HostPartyField
    data object Category : HostPartyField
    data object City : HostPartyField
    data object Venue : HostPartyField
    data object Address : HostPartyField
    data object When : HostPartyField
    data object Photos : HostPartyField
    data object Tiers : HostPartyField
    data class Tier(val index: Int) : HostPartyField
    data object HostName : HostPartyField
    data object Email : HostPartyField
    data object Phone : HostPartyField
    data object ExtraInfo : HostPartyField
}

data class HostPartyProblem(val field: HostPartyField, val message: String)

private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+$")
private val PHONE = Regex("^[0-9+ -]{6,20}$")

data class HostPartyDraft(
    val partyName: String = "",
    val description: String = "",
    val category: String = "",
    val city: String = "",
    val venue: String = "",
    val address: String = "",
    val day: LocalDate = LocalDate.now().plusDays(7),
    val start: LocalTime = LocalTime.of(21, 0),
    val end: LocalTime = LocalTime.of(2, 0),
    val tiers: List<HostTierDraft> = listOf(HostTierDraft(0, "General Admission")),
    val hostName: String = "",
    val email: String = "",
    val phone: String = "",
    val extraInfo: String = "",
) {
    /** An end at or before the start runs past midnight. */
    val endsNextDay: Boolean get() = end <= start

    fun startsAt(zone: ZoneId): Instant = at(day, start, zone)
    fun endsAt(zone: ZoneId): Instant = at(if (endsNextDay) day.plusDays(1) else day, end, zone)

    /** What the server would refuse, in the order the form reads. */
    fun problems(photoCount: Int, now: Instant, zone: ZoneId): List<HostPartyProblem> = buildList {
        fun check(field: HostPartyField, ok: Boolean, message: String) { if (!ok) add(HostPartyProblem(field, message)) }
        fun size(s: String) = s.trim().let { it.codePointCount(0, it.length) }
        check(HostPartyField.PartyName, size(partyName) in 2..80, "Enter the party name, 2 to 80 characters.")
        check(
            HostPartyField.Description, size(description) in 1..HostPartyLimits.DESCRIPTION,
            if (description.isBlank()) "Describe the party." else "Keep the description to 2,000 characters.",
        )
        check(HostPartyField.Category, category in HostPartyLimits.categories, "Pick a category.")
        check(HostPartyField.City, size(city) in 2..60, "Enter the city, 2 to 60 characters.")
        check(HostPartyField.Venue, size(venue) in 2..120, "Enter the venue name, 2 to 120 characters.")
        check(
            HostPartyField.Address, size(address) in 5..200,
            if (size(address) < 5) "Enter the full venue address." else "Keep the address to 200 characters.",
        )
        check(HostPartyField.When, startsAt(zone) > now, "Pick a date and start time in the future.")
        check(HostPartyField.Photos, photoCount <= HostPartyLimits.PHOTOS, "Add up to 6 photos.")
        check(HostPartyField.Tiers, tiers.size in 1..HostPartyLimits.TIERS, "Add 1 to 6 ticket types.")
        if (tiers.size <= HostPartyLimits.TIERS) tiers.forEachIndexed { i, t ->
            val wrong = when {
                size(t.name) !in 1..40 -> "enter a name, up to 40 characters."
                t.price.toLongOrNull()?.let { it in 0..HostPartyLimits.MAX_PRICE } != true -> "enter a price from ₹0 to ₹2,00,000."
                t.quantity.toIntOrNull()?.let { it in 1..HostPartyLimits.MAX_QUANTITY } != true -> "enter how many, 1 to 10,000."
                else -> null
            }
            if (wrong != null) add(HostPartyProblem(HostPartyField.Tier(i), "Ticket ${i + 1}: $wrong"))
        }
        check(HostPartyField.HostName, size(hostName) in 2..80, "Enter your name, 2 to 80 characters.")
        check(HostPartyField.Email, EMAIL.matches(email.trim()) && size(email) <= 254, "Enter a valid email.")
        check(
            HostPartyField.Phone, PHONE.matches(phone.trim()) && phone.count { it in '0'..'9' } >= 6,
            "Enter a contact number, 6 to 20 digits.",
        )
        check(HostPartyField.ExtraInfo, size(extraInfo) <= HostPartyLimits.EXTRA, "Keep this to 1,000 characters.")
    }

    /** The `p_request` object. */
    fun payload(photos: List<String>, zone: ZoneId): JsonObject = buildJsonObject {
        put("host_name", hostName.trim())
        put("email", email.trim())
        put("phone", phone.trim())
        put("party_name", partyName.trim())
        put("description", description.trim())
        put("category", category)
        put("city", city.trim())
        put("venue", venue.trim())
        put("address", address.trim())
        put("starts_at", startsAt(zone).toString())
        put("ends_at", endsAt(zone).toString())
        putJsonArray("image_paths") { photos.forEach { add(it) } }
        putJsonArray("tiers") {
            tiers.forEach {
                add(buildJsonObject {
                    put("name", it.name.trim())
                    put("price", it.price.toLongOrNull() ?: 0)
                    put("quantity", it.quantity.toIntOrNull() ?: 0)
                })
            }
        }
        put("extra_info", extraInfo.trim())
    }

    private fun at(day: LocalDate, time: LocalTime, zone: ZoneId) =
        Instant.fromEpochMilliseconds(day.atTime(time).atZone(zone).toInstant().toEpochMilli())
}

// ───────────────────────── Organizers (super admins) ─────────────────────────

/** Someone who asked to host: their requests, newest first, and the takings of their published parties. */
data class HostOrganizer(val userId: String, val requests: List<HostPartyRequest>, val totals: HostOrganizerTotals?) {
    private val latest get() = requests.firstOrNull()
    val name: String get() = totals?.name?.trim()?.ifEmpty { null } ?: latest?.organizerLabel ?: totals?.label ?: "Organizer"
    val email: String get() = totals?.email?.ifEmpty { null } ?: latest?.email.orEmpty()
    val phone: String get() = latest?.phone.orEmpty()
    val city: String get() = latest?.city.orEmpty()
    val tokens: Long get() = totals?.tokenCollected ?: 0
    fun count(status: HostPartyStatus): Int = requests.count { it.status == status }

    /** The takings of [request]'s party, once it is published. */
    fun party(request: HostPartyRequest): HostPartyTotals? = request.partyId?.let { id -> totals?.parties?.firstOrNull { it.partyId == id } }

    /** Published parties whose request is gone. They still show their takings. */
    val otherParties: List<HostPartyTotals> get() = totals?.parties.orEmpty().filter { p -> requests.none { it.partyId == p.partyId } }

    /** "2 parties, 1 live, 1 pending". */
    val summary: String
        get() {
            val n = requests.size + otherParties.size
            return listOfNotNull(
                if (n == 1) "1 party" else "$n parties",
                (count(HostPartyStatus.Published) + otherParties.size).takeIf { it > 0 }?.let { "$it live" },
                count(HostPartyStatus.Approved).takeIf { it > 0 }?.let { "$it approved" },
                count(HostPartyStatus.Pending).takeIf { it > 0 }?.let { "$it pending" },
                count(HostPartyStatus.Rejected).takeIf { it > 0 }?.let { "$it rejected" },
            ).joinToString(", ")
        }

    fun matches(query: String): Boolean {
        val q = query.trim().lowercase()
        return q.isEmpty() || q in name.lowercase() || q in email.lowercase() || q in phone || requests.any { q in it.partyName.lowercase() }
    }
}

/** Everyone who asked to host or has a published party: most tokens first, then most waiting, then by name. */
fun hostOrganizers(requests: List<HostPartyRequest>, totals: List<HostOrganizerTotals>): List<HostOrganizer> {
    val byUser = requests.groupBy { it.userId }
    val totalsByUser = totals.associateBy { it.userId }
    return (byUser.keys + totalsByUser.keys)
        .map { id -> HostOrganizer(id, byUser[id].orEmpty().sortedByDescending { it.createdAt ?: Instant.DISTANT_PAST }, totalsByUser[id]) }
        .sortedWith(compareByDescending<HostOrganizer> { it.tokens }.thenByDescending { it.count(HostPartyStatus.Pending) }.thenBy { it.name.lowercase() })
}
