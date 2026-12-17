package com.ravers.app.core.model

import com.ravers.app.features.party.Area
import com.ravers.app.features.party.VenuePlan
import com.ravers.app.features.party.WarehouseRoom
import kotlinx.datetime.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Server parties (public.parties, supabase/migrations/202611210010_parties.sql) mapped to the app's Event /
 * Pass / VenuePlan models, plus the client-side copy of the server's validation (wallet_private.party_problem).
 */

/**
 * The Json for party rows. coerceInputValues turns an explicit `null` into the field's default (perks,
 * is_headline, elevation, includes, crowd_density, view, entry, landmarks).
 */
val PartyJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = true
    explicitNulls = false
}

/** An Int that also accepts a whole-number float such as 799.0 (PostgREST may return one). */
object WholeIntSerializer : KSerializer<Int> {
    override val descriptor = PrimitiveSerialDescriptor("WholeInt", PrimitiveKind.INT)
    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
    override fun deserialize(decoder: Decoder): Int {
        val raw = (decoder as? JsonDecoder)?.decodeJsonElement()?.jsonPrimitive?.content
            ?: return decoder.decodeInt()
        raw.toIntOrNull()?.let { return it }
        val d = raw.toDoubleOrNull()
        if (d != null && d == Math.rint(d) && d in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) return d.toInt()
        throw SerializationException("Not a whole number: $raw")
    }
}

/**
 * Decodes a PostgREST array of party rows, skipping any row that doesn't decode (a bad colour, a wrong type)
 * so one broken party never blanks the feed.
 */
fun decodePartyRows(text: String): List<PartyRow> =
    PartyJson.parseToJsonElement(text).jsonArray.mapNotNull { el: JsonElement ->
        try { PartyJson.decodeFromJsonElement(PartyRow.serializer(), el) } catch (_: SerializationException) { null }
        catch (_: IllegalArgumentException) { null }
    }

/** One lineup slot as stored in `parties.lineup`. */
@Serializable
data class PartyLineup(
    val time: String,
    val artist: String,
    @SerialName("is_headline") val isHeadline: Boolean = false,
)

/** One ticket tier as stored in `parties.passes`. */
@Serializable
data class PartyPass(
    val id: String,
    val name: String,
    @Serializable(with = WholeIntSerializer::class) val price: Int,
    @Serializable(with = WholeIntSerializer::class) val capacity: Int,
    val perks: List<String> = emptyList(),
    @SerialName("zone_id") val zoneId: String? = null,
)

/** A row of `public.parties`. */
@Serializable
data class PartyRow(
    val id: String,
    val name: String,
    val venue: String,
    val city: String,
    val address: String? = null,
    @SerialName("starts_at") @Serializable(with = SwiftDateSerializer::class) val startsAt: Instant,
    @SerialName("ends_at") @Serializable(with = SwiftDateSerializer::class) val endsAt: Instant,
    val genres: List<String> = emptyList(),
    val about: String? = null,
    @SerialName("about_title") val aboutTitle: String? = null,
    /** `bundled:<imageName>` for the seeded parties, else a path in the `party-posters` bucket. */
    @SerialName("poster_path") val posterPath: String? = null,
    val lineup: List<PartyLineup> = emptyList(),
    val passes: List<PartyPass> = emptyList(),
    @SerialName("venue_plan") val venuePlan: VenuePlan? = null,
    val status: String = "draft",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("updated_by") val updatedBy: String? = null,
)

private const val BUNDLED = "bundled:"
private val Ist: ZoneId = ZoneId.of("Asia/Kolkata")
private val TimeText: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH).withZone(Ist)

private fun Instant.istText(): String = TimeText.format(java.time.Instant.ofEpochMilli(toEpochMilliseconds()))

/**
 * The feed's [Event] for a server party. [remaining] is the server's `party_pass_remaining()` entry for this
 * party (pass id → seats left); a pass the server doesn't list gets `remaining = null`. [posterUrl] turns a
 * Storage path into a URL; the result goes in [Event.imageName] (a bundled poster keeps its image name, no poster
 * gives ""). Times are India time, 24-hour ("21:00") like the curated events.
 */
fun PartyRow.toEvent(posterUrl: (String) -> String?, remaining: Map<String, Int>): Event {
    val poster = posterPath.orEmpty()
    val image = when {
        poster.isEmpty() -> ""
        poster.startsWith(BUNDLED) -> poster.removePrefix(BUNDLED)
        else -> posterUrl(poster).orEmpty()
    }
    return Event(
        id = id,
        name = name,
        venue = venue,
        city = city,
        distanceKm = null,
        date = startsAt,
        genres = genres,
        fromPrice = passes.minOfOrNull { it.price } ?: 0,
        imageName = image,
        passes = passes.map {
            Pass(
                id = it.id,
                name = it.name,
                detail = it.perks.takeIf { p -> p.isNotEmpty() }?.joinToString(" · "),
                price = it.price,
                remaining = remaining[it.id],
            )
        },
        startTimeText = startsAt.istText(),
        endTimeText = endsAt.istText(),
        endsAt = endsAt,
        lineup = lineup.map { LineupSlot(it.time, it.artist, it.isHeadline) },
        about = about?.takeIf { it.isNotBlank() },
        aboutTitle = aboutTitle?.takeIf { it.isNotBlank() } ?: "The room",
    )
}

/**
 * The party's room plan with `passZones` derived from each pass's `zone_id`. A row with no plan uses the
 * built-in warehouse room (its own pass ids stay mapped; a pass's `zone_id` wins).
 */
fun PartyRow.venuePlan(): VenuePlan {
    val derived = passes.mapNotNull { p -> p.zoneId?.let { p.id to it } }.toMap()
    val own = venuePlan
    return if (own != null) own.copy(passZones = derived) else WarehouseRoom.copy(passZones = WarehouseRoom.passZones + derived)
}

// ───────────────────────── Editing ─────────────────────────

/** The editable copy of a party. A null time is "not chosen yet". */
data class PartyDraft(
    val id: String = "",
    val name: String = "",
    val venue: String = "",
    val city: String = "",
    val address: String = "",
    val startsAt: Instant? = null,
    val endsAt: Instant? = null,
    val genres: List<String> = emptyList(),
    val about: String = "",
    val aboutTitle: String = "",
    val posterPath: String = "",
    val lineup: List<PartyLineup> = emptyList(),
    val passes: List<PartyPass> = emptyList(),
    val venuePlan: VenuePlan? = null,
)

fun PartyRow.toDraft(): PartyDraft = PartyDraft(
    id = id, name = name, venue = venue, city = city, address = address.orEmpty(),
    startsAt = startsAt, endsAt = endsAt, genres = genres, about = about.orEmpty(),
    aboutTitle = aboutTitle.orEmpty(), posterPath = posterPath.orEmpty(), lineup = lineup,
    passes = passes, venuePlan = venuePlan,
)

/** A rule the draft breaks. [field] is the server's field name; [index] the 0-based position in a list. */
data class PartyProblem(val field: String, val index: Int? = null)

private val IdRule = Regex("^[a-z0-9-]{3,64}$")
private val SubIdRule = Regex("^[a-z0-9-]{1,32}$")
private val BundledPoster = Regex("^bundled:[a-z0-9_-]{1,64}$")
private val UploadedPoster = Regex("^[a-z0-9-]{3,64}/[A-Za-z0-9._-]{1,128}$")

private fun len(s: String) = s.codePointCount(0, s.length)

/** Trimmed length >= lo and raw length <= hi (the server's `party_str`). */
private fun strOk(s: String, lo: Int, hi: Int) = s.trim().let { len(it) >= lo } && len(s) <= hi

private fun Float.finite() = !isNaN() && !isInfinite()

private fun areaOk(a: Area, p: VenuePlan): Boolean =
    listOf(a.x0, a.z0, a.x1, a.z1).all { it.finite() } &&
        a.x0 < a.x1 && a.z0 < a.z1 &&
        a.x0 >= p.minX && a.x1 <= p.maxX && a.z0 >= p.minZ && a.z1 <= p.maxZ

/** The same rules as `party_save` (wallet_private.party_problem), in the same order and with the same field names. */
fun validateParty(p: PartyDraft): List<PartyProblem> {
    val out = mutableListOf<PartyProblem>()
    fun bad(field: String, index: Int? = null) { out += PartyProblem(field, index) }

    if (!IdRule.matches(p.id)) bad("id")
    if (!strOk(p.name, 1, 80)) bad("name")
    if (!strOk(p.venue, 1, 120)) bad("venue")
    if (!strOk(p.city, 1, 60)) bad("city")
    if (!strOk(p.address, 0, 200)) bad("address")
    if (!strOk(p.about, 0, 2000)) bad("about")
    if (!strOk(p.aboutTitle, 0, 40)) bad("about_title")

    val start = p.startsAt
    val end = p.endsAt
    if (start == null) bad("starts_at")
    if (end == null || (start != null && end <= start)) bad("ends_at")

    if (p.genres.size > 10 || p.genres.any { !strOk(it, 1, 40) }) bad("genres")

    if (!strOk(p.posterPath, 0, 300)) {
        bad("poster_path")
    } else if (p.posterPath.isNotEmpty() &&
        !(BundledPoster.matches(p.posterPath) ||
            (UploadedPoster.matches(p.posterPath) && p.posterPath.substringBefore('/') == p.id))
    ) {
        bad("poster_path")
    }

    if (p.lineup.size > 40) {
        bad("lineup")
    } else {
        p.lineup.forEachIndexed { i, s -> if (!strOk(s.time, 1, 16) || !strOk(s.artist, 1, 80)) bad("lineup", i) }
    }

    val plan = p.venuePlan
    val zoneIds = mutableListOf<String>()
    if (plan != null) {
        val roomOk = listOf(plan.minX, plan.maxX, plan.minZ, plan.maxZ).all { it.finite() && it in -500f..500f } &&
            plan.minX < plan.maxX && plan.minZ < plan.maxZ &&
            plan.maxX - plan.minX <= 500f && plan.maxZ - plan.minZ <= 500f
        if (!roomOk) {
            bad("venue_plan")
        } else {
            if (!areaOk(plan.stage, plan)) bad("venue_plan.stage")
            if (plan.zones.size !in 1..20) bad("venue_plan.zones")
            plan.zones.forEachIndexed { i, z ->
                if (!SubIdRule.matches(z.id) || z.id in zoneIds) bad("venue_plan.zones.id", i)
                zoneIds += z.id
                if (!strOk(z.name, 1, 40)) bad("venue_plan.zones.name", i)
                if (!areaOk(z.area, plan)) bad("venue_plan.zones.area", i)
                if (!(z.elevation.finite() && z.elevation in 0f..20f)) bad("venue_plan.zones.elevation", i)
                if (z.capacity !in 1..100_000) bad("venue_plan.zones.capacity", i)
                if (!strOk(z.view, 0, 60)) bad("venue_plan.zones.view", i)
                if (!strOk(z.entry, 0, 60)) bad("venue_plan.zones.entry", i)
                if (z.includes.size > 10 || z.includes.any { !strOk(it, 1, 60) }) bad("venue_plan.zones.includes", i)
                if (!(z.crowdDensity.finite() && z.crowdDensity > 0f && z.crowdDensity <= 10f)) {
                    bad("venue_plan.zones.crowd_density", i)
                }
            }
            if (plan.landmarks.size > 20) {
                bad("venue_plan.landmarks")
            } else {
                plan.landmarks.forEachIndexed { i, l ->
                    val inside = l.x.finite() && l.z.finite() &&
                        l.x in plan.minX..plan.maxX && l.z in plan.minZ..plan.maxZ
                    if (!strOk(l.label, 1, 20) || !inside) bad("venue_plan.landmarks", i)
                }
            }
            if (plan.defaultZone != null && plan.defaultZone !in zoneIds) bad("venue_plan.default_zone")
        }
    }

    if (p.passes.size !in 1..20) {
        bad("passes")
    } else {
        val ids = mutableListOf<String>()
        p.passes.forEachIndexed { i, x ->
            if (!SubIdRule.matches(x.id) || x.id in ids) bad("passes.id", i)
            ids += x.id
            if (!strOk(x.name, 1, 60)) bad("passes.name", i)
            if (x.price !in 1..1_000_000) bad("passes.price", i)
            if (x.capacity !in 1..100_000) bad("passes.capacity", i)
            if (x.perks.size > 10 || x.perks.any { !strOk(it, 1, 80) }) bad("passes.perks", i)
            if (x.zoneId != null && x.zoneId !in zoneIds) bad("passes.zone_id", i)
        }
    }
    return out
}
