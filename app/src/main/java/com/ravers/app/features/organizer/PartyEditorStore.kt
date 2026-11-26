package com.ravers.app.features.organizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.PartyDraft
import com.ravers.app.core.model.PartyJson
import com.ravers.app.core.model.PartyLineup
import com.ravers.app.core.model.PartyPass
import com.ravers.app.core.model.PartyProblem
import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.model.toDraft
import com.ravers.app.core.model.validateParty
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.features.party.VenuePlan
import com.ravers.app.features.party.VenueZone
import com.ravers.app.features.party.WarehouseRoom
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.services.PartyAdminList
import com.ravers.app.services.PartyEditing
import com.ravers.app.services.PartyWriteReply
import kotlinx.datetime.Instant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.UUID

/*
 * The party editor (Task 6, super admins only): details, lineup, passes, venue plan (Task 7, see VenueEditor.kt),
 * poster, and publish / unpublish / cancel through party_save and party_set_status. The app checks the draft with validateParty (the server's
 * rules) before saving; the server re-checks everything and its refusals map back onto the same fields.
 */

/** What [PartyEditorStore.save] did. */
sealed interface SaveResult {
    /** Saved; [status] is the party's status now (draft, published). */
    data class Saved(val status: String) : SaveResult
    /** Nothing saved (or saved but not published): fix [problems] (also in [PartyEditorStore.problems]). */
    data class Invalid(val problems: List<PartyProblem>) : SaveResult
    /** Not saved: [message] says why (also in [PartyEditorStore.message]). */
    data class Failed(val message: String) : SaveResult
}

/** Party times are typed as India time, "2026-12-05 21:00". */
private val IstZone: ZoneId = ZoneId.of("Asia/Kolkata")
private val IstInput: DateTimeFormatter =
    DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT)

/** "2026-12-05 21:00" (India time) → the instant, or null when it isn't in that form. */
fun parseIst(text: String): Instant? = try {
    val local = LocalDateTime.parse(text.trim(), IstInput)
    Instant.fromEpochMilliseconds(local.atZone(IstZone).toInstant().toEpochMilli())
} catch (_: DateTimeParseException) {
    null
}

/** The instant as "2026-12-05 21:00" in India time. */
fun formatIst(instant: Instant): String =
    IstInput.format(java.time.Instant.ofEpochMilli(instant.toEpochMilliseconds()).atZone(IstZone))

/** A party / pass id from a name: lowercase letters, digits and single dashes, at most [max] long. */
fun partySlug(name: String, max: Int = 64): String =
    name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(max).trimEnd('-')

/**
 * Seats taken per pass of [row]: capacity − the server's remaining (`party_pass_remaining()`, which counts paid
 * tickets plus pending ones under 30 minutes old). Only passes with seats taken are listed.
 */
fun bookedSeats(row: PartyRow, remaining: Map<String, Map<String, Int>>): Map<String, Int> {
    val left = remaining[row.id] ?: return emptyMap()
    return row.passes.mapNotNull { p -> left[p.id]?.let { p.id to (p.capacity - it) } }.filter { it.second > 0 }.toMap()
}

/** The `party_save` argument. `is_new` is sent only when creating (never on an edit). */
fun partySaveBody(draft: PartyDraft, isNew: Boolean): JsonObject = buildJsonObject {
    put("id", draft.id)
    put("name", draft.name)
    put("venue", draft.venue)
    put("city", draft.city)
    put("address", draft.address)
    put("starts_at", draft.startsAt?.toString())
    put("ends_at", draft.endsAt?.toString())
    put("genres", PartyJson.encodeToJsonElement(ListSerializer(String.serializer()), draft.genres))
    put("about", draft.about)
    put("about_title", draft.aboutTitle)
    put("poster_path", draft.posterPath)
    put("lineup", PartyJson.encodeToJsonElement(ListSerializer(PartyLineup.serializer()), draft.lineup))
    put("passes", PartyJson.encodeToJsonElement(ListSerializer(PartyPass.serializer()), draft.passes))
    // null = the app's built-in warehouse room.
    put("venue_plan", draft.venuePlan?.let { PartyJson.encodeToJsonElement(VenuePlan.serializer(), it) } ?: JsonNull)
    if (isNew) put("is_new", true)
}

// ───────────────────────── Poster ─────────────────────────

/** The longest side of an uploaded poster, in pixels. */
const val POSTER_MAX_SIDE = 1600
/** The Storage bucket's size limit. */
const val POSTER_MAX_BYTES = 5 * 1024 * 1024

/** The centred 4:5 crop of a [w]×[h] image: `[left, top, width, height]`. */
fun posterCrop(w: Int, h: Int): IntArray =
    if (w.toLong() * 5 > h.toLong() * 4) {
        val cw = (h.toLong() * 4 / 5).toInt()
        intArrayOf((w - cw) / 2, 0, cw, h)
    } else {
        val ch = (w.toLong() * 5 / 4).toInt()
        intArrayOf(0, (h - ch) / 2, w, ch)
    }

/** [w]×[h] scaled so the long side is at most [POSTER_MAX_SIDE] (never scaled up). */
fun posterSize(w: Int, h: Int): Pair<Int, Int> {
    val long = maxOf(w, h)
    if (long <= POSTER_MAX_SIDE) return w to h
    val scale = POSTER_MAX_SIDE.toDouble() / long
    return maxOf(1, Math.round(w * scale).toInt()) to maxOf(1, Math.round(h * scale).toInt())
}

/** An image's stored size, filled in by a bounds-only decode. */
class ImageBounds(var width: Int = 0, var height: Int = 0)

/**
 * The stored size of the image [open] reads, or null only when there is no stream or the size isn't positive.
 * [decodeBounds] is a bounds-only decode (`BitmapFactory.decodeStream` with `inJustDecodeBounds`): it returns
 * no bitmap by design, so only what it writes into the [ImageBounds] counts, never its result. The stream is closed.
 */
fun readImageBounds(open: () -> java.io.InputStream?, decodeBounds: (java.io.InputStream, ImageBounds) -> Unit): Pair<Int, Int>? {
    val bounds = ImageBounds()
    (open() ?: return null).use { decodeBounds(it, bounds) }
    return if (bounds.width > 0 && bounds.height > 0) bounds.width to bounds.height else null
}

/**
 * How to turn a [width]×[height] image (as stored, before its EXIF [rotation] of 0/90/180/270) into the poster:
 * decode [src] (full-resolution, stored orientation: `[left, top, width, height]`, the centred 4:5 crop once
 * upright) at [sample], then scale and rotate it in one step to [outW]×[outH]. When only the whole image can be
 * decoded, [fallbackSample] keeps that decode under [POSTER_DECODE_BUDGET] pixels (wide panoramas).
 */
class PosterPlan(val sample: Int, val src: IntArray, val outW: Int, val outH: Int, val fallbackSample: Int)

/** The most pixels a whole-image poster decode may hold (~64 MB as ARGB_8888). */
const val POSTER_DECODE_BUDGET = 16_000_000L

fun posterPlan(width: Int, height: Int, rotation: Int): PosterPlan {
    val rot = ((rotation % 360) + 360) % 360
    val turned = rot == 90 || rot == 270
    val (uw, uh) = if (turned) height to width else width to height
    val c = posterCrop(uw, uh)
    val (l, t, cw, ch) = listOf(c[0], c[1], c[2], c[3])
    // The upright crop mapped back onto the stored image.
    val src = when (rot) {
        90 -> intArrayOf(t, height - l - cw, ch, cw)
        180 -> intArrayOf(width - l - cw, height - t - ch, cw, ch)
        270 -> intArrayOf(width - t - ch, l, ch, cw)
        else -> intArrayOf(l, t, cw, ch)
    }
    // The largest power-of-two sample that keeps the crop's long side at or above the poster size.
    val cropLong = maxOf(cw, ch)
    var sample = 1
    while (cropLong / (sample * 2) >= POSTER_MAX_SIDE) sample *= 2
    var fallback = sample
    while ((width.toLong() / fallback) * (height.toLong() / fallback) > POSTER_DECODE_BUDGET) fallback *= 2
    val (outW, outH) = posterSize(cw, ch)
    return PosterPlan(sample, src, outW, outH, fallback)
}

// ───────────────────────── Editor ─────────────────────────

/**
 * Editor stores held by the session, one per open editor route (party id, or [NEW]), so a store survives
 * rotation, theme changes and the photo picker. [retain] drops the stores of routes no longer on any stack.
 */
class PartyEditorStores {
    private val stores = mutableMapOf<String, PartyEditorStore>()

    @Synchronized
    fun obtain(key: String, create: () -> PartyEditorStore): PartyEditorStore = stores.getOrPut(key, create)

    /** Keeps only the stores whose keys are in [open]. */
    @Synchronized
    fun retain(open: Set<String>) {
        stores.keys.retainAll(open)
    }

    @Synchronized
    fun clear() = stores.clear()

    companion object {
        /** The key of the "Create party" editor. */
        const val NEW = "<new>"

        fun keyFor(id: String?): String = id ?: NEW
    }
}

private val PartyIdRule = Regex("^[a-z0-9-]{3,64}$")

/**
 * One party being edited. [existing] is null for a new party. [booked] is seats taken per pass id (see
 * [bookedSeats]): a pass with seats taken is locked (no price change, no delete, capacity not below it), as
 * the server's sold-pass lock. [afterChange] runs after every successful save or status change (the feed
 * refresh); [newFileId] names uploaded posters.
 */
class PartyEditorStore(
    private val service: PartyEditing,
    existing: PartyRow? = null,
    private val booked: Map<String, Int> = emptyMap(),
    /** The party has a wallet.events row (it was published before), so a draft of it can be cancelled. */
    everPublished: Boolean = false,
    /** Super admins may cancel and add a poster before the first save; organizers save first. */
    private val isSuperAdmin: Boolean = true,
    private val afterChange: suspend () -> Unit = { PartyRepository.refresh() },
    private val newFileId: () -> String = { UUID.randomUUID().toString() },
) {
    var draft by mutableStateOf(existing?.toDraft() ?: PartyDraft())
        private set
    /** True until the first successful save (that save sends `is_new`). */
    var isNew by mutableStateOf(existing == null)
        private set
    var status by mutableStateOf(existing?.status ?: "draft")
        private set
    /** Field problems from the app's check or the server's refusal. */
    var problems by mutableStateOf<List<PartyProblem>>(emptyList())
        private set
    /** A message for the whole party (refusal, network), or null. */
    var message by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    /** The cancel confirmation while it is showing, else null. */
    var cancelPrompt by mutableStateOf<String?>(null)
        private set
    /** Published at some point (before, or in this session): a draft of it may have passes sold, so it can be cancelled. */
    var everPublished by mutableStateOf(everPublished)
        private set
    /** True from [beginPoster] until the upload ends: the id is frozen (the poster path starts with it). */
    var posterWorking by mutableStateOf(false)
        private set
    /** The JPEG just uploaded, for the preview before the public URL is fetched. */
    var posterPreview by mutableStateOf<ByteArray?>(null)
        private set
    /** The genres as typed ("Techno, "), kept so a trailing comma survives. */
    var genresText by mutableStateOf(existing?.genres?.joinToString(", ").orEmpty())
        private set
    private var startInput by mutableStateOf(existing?.startsAt?.let(::formatIst).orEmpty())
    private var endInput by mutableStateOf(existing?.endsAt?.let(::formatIst).orEmpty())
    /** The start / end as typed ("2026-12-05 21:00", India time). */
    val startText: String get() = startInput
    val endText: String get() = endInput

    /** Stable row keys for the lineup and pass lists (for UI state across reorders). */
    var lineupKeys by mutableStateOf(List(draft.lineup.size) { it.toLong() })
        private set
    var passKeys by mutableStateOf(List(draft.passes.size) { it.toLong() })
        private set
    private var nextKey = 1_000L

    /** Pass ids the server already has: they never change (tickets refer to them). */
    private var savedPassIds: Set<String> = existing?.passes?.map { it.id }?.toSet().orEmpty()
    private var idEdited = false
    /** The PASS_SOLD detail of the last refusal (for its message). */
    private var soldRefusal: PartyWriteReply? = null
    private var idTaken = false

    /** A cancelled party is final. */
    val readOnly: Boolean get() = status == "cancelled"

    /** The id can be typed only for a new party with no poster yet (the poster path starts with it). */
    val idEditable: Boolean get() = isNew && draft.posterPath.isEmpty() && !posterWorking && !readOnly

    /** The hint under the Party ID field. */
    val idHint: String
        get() = when {
            idEditable -> "Made from the name. It can't change after the first save."
            isNew && posterWorking -> "Wait for the poster to finish."
            isNew && draft.posterPath.isNotEmpty() -> ID_LOCKED_HINT
            else -> "Fixed."
        }

    /** CANCEL is offered for a published party, or a draft that was published before (it may have passes sold). */
    val canCancel: Boolean get() = isSuperAdmin && !readOnly && !isNew && (status == "published" || everPublished)

    private fun edit(field: String, index: Int? = null, change: (PartyDraft) -> PartyDraft) {
        if (readOnly) return
        draft = change(draft)
        message = null
        problems = problems.filterNot { it.field == field && (index == null || it.index == index) }
    }

    // ── Details ──

    fun setName(v: String) {
        val follow = isNew && !idEdited && draft.posterPath.isEmpty() && !posterWorking
        edit("name") { d -> if (follow) d.copy(name = v, id = partySlug(v)) else d.copy(name = v) }
        if (follow && !readOnly) {
            idTaken = false
            problems = problems.filterNot { it.field == "id" }
        }
    }

    fun setId(v: String) {
        if (!idEditable) return
        idEdited = true
        idTaken = false
        edit("id") { it.copy(id = v.trim().lowercase()) }
    }

    fun setVenue(v: String) = edit("venue") { it.copy(venue = v) }
    fun setCity(v: String) = edit("city") { it.copy(city = v) }
    fun setAddress(v: String) = edit("address") { it.copy(address = v) }
    fun setAboutTitle(v: String) = edit("about_title") { it.copy(aboutTitle = v) }
    fun setAbout(v: String) = edit("about") { it.copy(about = v) }

    /** Comma-separated genres; blanks are dropped. */
    fun setGenres(text: String) {
        if (readOnly) return
        genresText = text
        edit("genres") { d -> d.copy(genres = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }) }
    }

    fun setStartText(v: String) {
        if (readOnly) return
        startInput = v
        edit("starts_at") { it.copy(startsAt = parseIst(v)) }
    }

    fun setEndText(v: String) {
        if (readOnly) return
        endInput = v
        edit("ends_at") { it.copy(endsAt = parseIst(v)) }
    }

    fun removePoster() {
        if (readOnly || posterWorking) return
        posterPreview = null
        edit("poster_path") { it.copy(posterPath = "") }
    }

    // ── Lineup ──

    fun addSlot() {
        if (readOnly) return
        edit("lineup") { it.copy(lineup = it.lineup + PartyLineup("", "")) }
        lineupKeys = lineupKeys + nextKey++
    }

    private fun slot(i: Int, change: (PartyLineup) -> PartyLineup) = edit("lineup", i) { d ->
        if (i !in d.lineup.indices) d else d.copy(lineup = d.lineup.toMutableList().also { it[i] = change(it[i]) })
    }

    fun setSlotTime(i: Int, v: String) = slot(i) { it.copy(time = v) }
    fun setSlotArtist(i: Int, v: String) = slot(i) { it.copy(artist = v) }
    fun setSlotHeadline(i: Int, v: Boolean) = slot(i) { it.copy(isHeadline = v) }

    /** Moves slot [i] by [delta] (−1 up, +1 down). */
    fun moveSlot(i: Int, delta: Int) {
        val j = i + delta
        if (readOnly || i !in draft.lineup.indices || j !in draft.lineup.indices) return
        edit("lineup") { d -> d.copy(lineup = d.lineup.toMutableList().also { java.util.Collections.swap(it, i, j) }) }
        lineupKeys = lineupKeys.toMutableList().also { java.util.Collections.swap(it, i, j) }
    }

    fun removeSlot(i: Int) {
        if (readOnly || i !in draft.lineup.indices) return
        edit("lineup") { d -> d.copy(lineup = d.lineup.filterIndexed { k, _ -> k != i }) }
        lineupKeys = lineupKeys.filterIndexed { k, _ -> k != i }
    }

    // ── Passes ──

    /** Seats taken on pass [i] (0 when none). */
    fun bookedFor(i: Int): Int = draft.passes.getOrNull(i)?.let { booked[it.id] } ?: 0

    /** A pass with seats taken keeps its price and can't be removed. */
    fun isPassLocked(i: Int): Boolean = bookedFor(i) > 0
    fun canEditPrice(i: Int): Boolean = !readOnly && !isPassLocked(i)
    fun canDeletePass(i: Int): Boolean = !readOnly && !isPassLocked(i)
    /** The lowest capacity pass [i] may have (its seats taken). */
    fun minCapacity(i: Int): Int = bookedFor(i)

    private fun uniquePassId(base: String, except: Int): String {
        val root = base.ifEmpty { "pass" }
        val taken = draft.passes.filterIndexed { k, _ -> k != except }.map { it.id }.toSet()
        if (root !in taken) return root
        var n = 2
        while (true) {
            val suffix = "-$n"
            val id = root.take(32 - suffix.length).trimEnd('-') + suffix
            if (id !in taken) return id
            n++
        }
    }

    fun addPass() {
        if (readOnly) return
        val id = uniquePassId("pass", except = -1)
        edit("passes") { it.copy(passes = it.passes + PartyPass(id = id, name = "", price = 0, capacity = 0)) }
        passKeys = passKeys + nextKey++
    }

    private fun pass(i: Int, field: String, change: (PartyPass) -> PartyPass) = edit(field, i) { d ->
        if (i !in d.passes.indices) d else d.copy(passes = d.passes.toMutableList().also { it[i] = change(it[i]) })
    }

    /** Renames pass [i]; a pass the server doesn't have yet takes its id from the name. */
    fun setPassName(i: Int, v: String) {
        val current = draft.passes.getOrNull(i) ?: return
        val id = if (current.id in savedPassIds) current.id else uniquePassId(partySlug(v, max = 32), except = i)
        pass(i, "passes.name") { it.copy(name = v, id = id) }
        problems = problems.filterNot { it.field == "passes.id" && it.index == i }
    }

    fun setPassPrice(i: Int, v: Int) {
        if (!canEditPrice(i)) return
        pass(i, "passes.price") { it.copy(price = v) }
    }

    fun setPassCapacity(i: Int, v: Int) = pass(i, "passes.capacity") { it.copy(capacity = v) }
    fun setPassPerks(i: Int, perks: List<String>) = pass(i, "passes.perks") { it.copy(perks = perks) }
    fun setPassZone(i: Int, zoneId: String?) = pass(i, "passes.zone_id") { it.copy(zoneId = zoneId) }

    fun deletePass(i: Int) {
        if (!canDeletePass(i) || i !in draft.passes.indices) return
        edit("passes") { d -> d.copy(passes = d.passes.filterIndexed { k, _ -> k != i }) }
        passKeys = passKeys.filterIndexed { k, _ -> k != i }
        // Row problems point at positions that just moved.
        problems = problems.filterNot { it.field.startsWith("passes.") }
    }

    // ── Venue ──

    /** Problems a geometry change (room size, a zone's place or size) may have fixed. */
    private fun isGeometryProblem(p: PartyProblem) = p.field == "venue_plan" || p.field == "venue_plan.stage" ||
        p.field == "venue_plan.zones.area" || p.field == "venue_plan.landmarks"

    private fun editPlan(clear: (PartyProblem) -> Boolean, change: (VenuePlan) -> VenuePlan) {
        if (readOnly) return
        val plan = draft.venuePlan ?: return
        draft = draft.copy(venuePlan = change(plan))
        message = null
        problems = problems.filterNot(clear)
    }

    private fun editZone(id: String, field: String, change: (VenueZone) -> VenueZone) {
        val i = draft.venuePlan?.zones?.indexOfFirst { it.id == id } ?: return
        if (i < 0) return
        editPlan({ it.field == field && it.index == i }) { p -> p.copy(zones = p.zones.map { if (it.id == id) change(it) else it }) }
    }

    /**
     * Gives the party its own plan, a copy of the built-in warehouse room. Passes with no zone keep the zone the
     * built-in room gave them (their `zone_id` is set), so nobody's spot moves.
     */
    fun startCustomPlan() {
        if (readOnly || draft.venuePlan != null) return
        val ids = startingZoneIds(draft.passes)
        draft = draft.copy(
            venuePlan = startingPlan(),
            passes = draft.passes.mapIndexed { i, p -> p.copy(zoneId = ids[i]) },
        )
        message = null
        problems = problems.filterNot { it.field.startsWith("venue_plan") || it.field == "passes.zone_id" }
    }

    /**
     * Drops the party's own plan for the built-in room. Refused (the reason is returned) while a pass stands in a
     * zone the built-in room wouldn't put it in; a pass the built-in room places the same way loses its `zone_id`.
     */
    fun useBuiltInRoom(): String? {
        if (readOnly || draft.venuePlan == null) return null
        val stuck = draft.passes.filter { it.zoneId != null && it.zoneId != WarehouseRoom.passZones[it.id] }
        if (stuck.isNotEmpty()) {
            return "${stuck.joinToString(", ") { it.name.ifBlank { it.id } }}: set the zone to None on the Passes step first."
        }
        draft = draft.copy(venuePlan = null, passes = draft.passes.map { it.copy(zoneId = null) })
        message = null
        problems = problems.filterNot { it.field.startsWith("venue_plan") || it.field == "passes.zone_id" }
        return null
    }

    /** The room resized (whole metres), zones and landmarks pulled back inside. See [resizeRoom]. */
    fun setRoomSize(width: Float, depth: Float) = editPlan(::isGeometryProblem) { resizeRoom(it, width, depth) }

    /** A plan made by a map gesture ([moveZone] / [resizeZone] on the current plan). */
    fun commitPlan(plan: VenuePlan) = editPlan(::isGeometryProblem) { plan }

    fun moveZoneBy(id: String, dx: Float, dz: Float) = editPlan(::isGeometryProblem) { moveZone(it, id, dx, dz) }
    fun resizeZoneBy(id: String, edge: ZoneEdge, d: Float) = editPlan(::isGeometryProblem) { resizeZone(it, id, edge, d) }

    /**
     * Adds a new zone to the plan (placed and coloured by the top-level `addZone(plan, name)` in VenueEditor.kt)
     * and returns its id, or null at the 20-zone limit. Clears the "1 to 20 zones" problem.
     */
    fun addZone(): String? {
        val plan = draft.venuePlan ?: return null
        if (readOnly || plan.zones.size >= MAX_ZONES) return null
        val next = addZone(plan, "")
        editPlan({ it.field == "venue_plan.zones" }) { next }
        return next.zones.last().id
    }

    /** Removes zone [id]; returns why not when a pass uses it or it's the last one. */
    fun removeZone(id: String): String? {
        val plan = draft.venuePlan ?: return null
        if (readOnly) return null
        return when (val r = removeZone(plan, id, draft.passes)) {
            is ZoneRemoval.Refused -> r.reason
            is ZoneRemoval.Removed -> {
                // Zone problems point at positions that just moved.
                editPlan({ it.field.startsWith("venue_plan.zones") || it.field == "venue_plan.default_zone" }) { r.plan }
                null
            }
        }
    }

    fun setZoneName(id: String, v: String) = editZone(id, "venue_plan.zones.name") { it.copy(name = v) }
    fun setZoneColor(id: String, c: androidx.compose.ui.graphics.Color) = editZone(id, "venue_plan.zones.color") { it.copy(color = c) }
    fun setZoneCapacity(id: String, v: Int) = editZone(id, "venue_plan.zones.capacity") { it.copy(capacity = v) }
    fun setZoneElevation(id: String, v: Float) = editZone(id, "venue_plan.zones.elevation") { it.copy(elevation = v) }
    fun setZoneView(id: String, v: String) = editZone(id, "venue_plan.zones.view") { it.copy(view = v) }
    fun setZoneEntry(id: String, v: String) = editZone(id, "venue_plan.zones.entry") { it.copy(entry = v) }
    fun setZoneIncludes(id: String, v: List<String>) = editZone(id, "venue_plan.zones.includes") { it.copy(includes = v) }

    /** Where passes with no zone stand. */
    fun setDefaultZone(id: String) = editPlan({ it.field == "venue_plan.default_zone" }) { p ->
        if (p.zone(id) == null) p else p.copy(defaultZone = id)
    }

    // ── Save and status ──

    /** Checks and saves the draft; with [publish], publishes it after the save. Refreshes the feed on success. */
    suspend fun save(publish: Boolean): SaveResult {
        if (readOnly) return failed(CANCELLED)
        if (busy) return failed(BUSY)
        val found = validateParty(draft)
        if (found.isNotEmpty()) {
            soldRefusal = null
            problems = found
            message = FIX_PROBLEMS
            return SaveResult.Invalid(found)
        }
        busy = true
        try {
            val reply = when (val r = service.save(partySaveBody(draft, isNew))) {
                is WalletResult.Approved -> r.value
                is WalletResult.Declined -> return failed(forCode(r.code))
                is WalletResult.Failure -> return failed(WalletMessages.forFailure(r.kind))
            }
            if (!reply.ok) return refused(reply)
            isNew = false
            idTaken = false
            savedPassIds = draft.passes.map { it.id }.toSet()
            reply.status?.let { status = it }
            problems = emptyList()
            message = null
            val result = if (publish && status != "published") changeStatus("published") else SaveResult.Saved(status)
            afterChange()
            return result
        } finally {
            busy = false
        }
    }

    /** Sets the status (draft = unpublish, published, cancelled). True when done; the feed is then refreshed. */
    suspend fun setStatus(s: String): Boolean {
        if (readOnly) { message = CANCELLED; return false }
        if (isNew) { message = SAVE_FIRST; return false }
        if (busy) return false
        busy = true
        try {
            val r = changeStatus(s)
            if (r is SaveResult.Saved) afterChange()
            return r is SaveResult.Saved
        } finally {
            busy = false
        }
    }

    private suspend fun changeStatus(s: String): SaveResult {
        val reply = when (val r = service.setStatus(draft.id, s)) {
            is WalletResult.Approved -> r.value
            is WalletResult.Declined -> return failed(forCode(r.code))
            is WalletResult.Failure -> return failed(WalletMessages.forFailure(r.kind))
        }
        if (!reply.ok) return refused(reply, cancelling = s == "cancelled")
        status = reply.status ?: s
        if (status == "published") everPublished = true
        problems = emptyList()
        message = null
        return SaveResult.Saved(status)
    }

    // ── Delete (super admins) ──

    /** Super admins may delete a saved party page (the server refuses while it has unrefunded sales). */
    val canDelete: Boolean get() = isSuperAdmin && !isNew
    var deletePrompt by mutableStateOf(false)
        private set
    /** True once the party has been deleted: the editor closes. */
    var deleted by mutableStateOf(false)
        private set

    fun requestDelete() {
        if (canDelete && !busy) deletePrompt = true
    }

    fun dismissDelete() {
        if (!busy) deletePrompt = false
    }

    /** Deletes the party after [requestDelete]. True when done (the lists are then refreshed). */
    suspend fun confirmDelete(): Boolean {
        if (!deletePrompt || busy) return false
        busy = true
        try {
            val reply = when (val r = service.delete(draft.id)) {
                is WalletResult.Approved -> r.value
                is WalletResult.Declined -> { failed(forCode(r.code)); return false }
                is WalletResult.Failure -> { failed(WalletMessages.forFailure(r.kind)); return false }
            }
            if (!reply.ok) {
                failed(if (reply.code == "HAS_SALES") DELETE_HAS_SALES else forCode(reply.code ?: "BAD_REQUEST"))
                return false
            }
            deleted = true
            afterChange()
            return true
        } finally {
            busy = false
            deletePrompt = false
        }
    }

    /** Shows the cancel confirmation ([CANCEL_CONFIRM]); nothing is sent until [confirmCancel]. */
    fun requestCancel() {
        if (!canCancel) return
        cancelPrompt = CANCEL_CONFIRM
    }

    fun dismissCancel() {
        if (!busy) cancelPrompt = null
    }

    /** Cancels the party after [requestCancel]. True when done. */
    suspend fun confirmCancel(): Boolean {
        if (cancelPrompt == null) return false
        val ok = setStatus("cancelled")
        cancelPrompt = null
        return ok
    }

    // ── Poster ──

    /**
     * Uploads a prepared poster (4:5 JPEG, long side ≤ 1600 px) to `party-posters/<party id>/<uuid>.jpg` and sets
     * it as the poster. Returns the path, or null (with [message] / [problems] saying why).
     */
    suspend fun uploadPoster(jpeg: ByteArray): String? {
        try {
            if (readOnly || busy) return null
            if (!PartyIdRule.matches(draft.id)) {
                problems = (problems + PartyProblem("id")).distinct()
                message = NEED_ID
                return null
            }
            if (jpeg.size > POSTER_MAX_BYTES) {
                message = POSTER_TOO_BIG
                return null
            }
            val path = "${draft.id}/${newFileId()}.jpg"
            busy = true
            try {
                when (val r = service.uploadPoster(path, jpeg)) {
                    is WalletResult.Approved -> Unit
                    is WalletResult.Declined -> { message = POSTER_FAILED; return null }
                    is WalletResult.Failure -> { message = "$POSTER_FAILED ${WalletMessages.forFailure(r.kind)}"; return null }
                }
            } finally {
                busy = false
            }
            edit("poster_path") { it.copy(posterPath = path) }
            posterPreview = jpeg
            return path
        } finally {
            posterWorking = false
        }
    }

    /**
     * Starts choosing a poster: the id stops following the name until the upload ends ([uploadPoster] or
     * [posterFailed]). False when a poster can't be added now.
     */
    fun beginPoster(): Boolean {
        if (readOnly) return false
        // An organizer's poster folder exists only once the party does (the storage policy checks it).
        if (isNew && !isSuperAdmin) { message = SAVE_FIRST_POSTER; return false }
        if (busy) { message = POSTER_WAIT_SAVE; return false }
        if (posterWorking) { message = POSTER_WAIT_UPLOAD; return false }
        posterWorking = true
        message = null
        return true
    }

    /** The picked image couldn't be used, or none was picked ([text] null): nothing uploaded. */
    fun posterFailed(text: String?) {
        posterWorking = false
        if (text != null) message = text
    }

    // ── Messages ──

    private fun failed(text: String): SaveResult {
        message = text
        return SaveResult.Failed(text)
    }

    /** Maps an `{ok:false}` reply: field codes become [problems], the rest a [message]. */
    private fun refused(reply: PartyWriteReply, cancelling: Boolean = false): SaveResult {
        val code = reply.code ?: "BAD_REQUEST"
        val field = reply.field
        if (code == "BAD_REQUEST" && field == "status") {
            // Cancelling a draft that was never published (no wallet.events row) is refused on `status`.
            if (cancelling && status == "draft") return failed(NEVER_PUBLISHED)
            // Otherwise the server already has it cancelled (final): show that and stop editing.
            status = "cancelled"
            cancelPrompt = null
            return failed(CANCELLED)
        }
        if (code == "BAD_REQUEST" && field == "id" && !isNew) return failed(NOT_FOUND)
        if ((code == "BAD_REQUEST" || code == "PASS_SOLD") && field != null) {
            soldRefusal = reply.takeIf { code == "PASS_SOLD" }
            idTaken = code == "BAD_REQUEST" && field == "id"
            val index = if (code == "PASS_SOLD") {
                reply.passId?.let { id -> draft.passes.indexOfFirst { it.id == id } }?.takeIf { it >= 0 && field != "passes" }
            } else {
                reply.index
            }
            val p = listOf(PartyProblem(field, index))
            problems = p
            message = if (index == null) problemMessage(p[0]) else FIX_PROBLEMS
            return SaveResult.Invalid(p)
        }
        return failed(forCode(code))
    }

    private fun forCode(code: String): String = when (code) {
        "NOT_ADMIN" -> NOT_ADMIN
        "NOT_FOUND" -> NOT_FOUND
        "NO_PASS" -> NO_PASS
        else -> WalletMessages.forCode(code)
    }

    /** The message under a field for [p]. */
    fun problemMessage(p: PartyProblem): String {
        val sold = soldRefusal?.takeIf { it.field == p.field }
        return when (p.field) {
            "id" -> if (idTaken) (if (isNew && draft.posterPath.isNotEmpty()) ID_TAKEN_POSTER else ID_TAKEN) else "Use 3 to 64 lowercase letters, numbers or dashes."
            "name" -> "Add a name (up to 80 characters)."
            "venue" -> "Add a venue (up to 120 characters)."
            "city" -> "Add a city (up to 60 characters)."
            "address" -> "Keep the address under 200 characters."
            "about" -> "Keep the about text under 2,000 characters."
            "about_title" -> "Keep the heading under 40 characters."
            "starts_at" -> "Enter the start as YYYY-MM-DD HH:MM, India time."
            "ends_at" -> "Enter an end after the start, as YYYY-MM-DD HH:MM."
            "genres" -> "Up to 10 genres, each up to 40 characters."
            "poster_path" -> "Upload the poster again."
            "lineup" -> if (p.index == null) "Up to 40 lineup slots." else "Add a time and an artist."
            "passes" -> if (sold != null) "A pass with sales can't be removed." else "Add 1 to 20 passes."
            "passes.id" -> "Give each pass a different name."
            "passes.name" -> "Name this pass (up to 60 characters)."
            "passes.price" -> if (sold != null) "This pass has sales, so its price can't change." else "Price is whole rupees, 1 to 10,00,000."
            "passes.capacity" -> if (sold != null) "Capacity can't go below the ${sold.sold ?: "seats"} already sold." else "Capacity is 1 to 1,00,000."
            "passes.perks" -> "Up to 10 perks, each up to 80 characters."
            "passes.zone_id" -> "Pick a zone from the venue plan."
            "venue_plan" -> "The room is 1 to 500 m each way."
            "venue_plan.stage" -> "The stage must sit inside the room."
            "venue_plan.zones" -> "Add 1 to 20 zones."
            "venue_plan.zones.id" -> "Each zone needs its own ID."
            "venue_plan.zones.name" -> "Name this zone (up to 40 characters)."
            "venue_plan.zones.color" -> "Pick a colour."
            "venue_plan.zones.area" -> "Keep this zone inside the room."
            "venue_plan.zones.elevation" -> "Height is 0 to 20 m."
            "venue_plan.zones.capacity" -> "Capacity is 1 to 1,00,000."
            "venue_plan.zones.view" -> "Keep the view under 60 characters."
            "venue_plan.zones.entry" -> "Keep the entry under 60 characters."
            "venue_plan.zones.includes" -> "Up to 10 items, each up to 60 characters."
            "venue_plan.zones.crowd_density" -> "Crowd density is above 0 and at most 10 per m²."
            "venue_plan.landmarks" -> "Landmarks need a label (up to 20 characters) and must sit inside the room."
            "venue_plan.default_zone" -> "Pick where passes with no zone stand."
            else -> if (p.field.startsWith("venue_plan")) "The venue plan has a problem." else "Check this and try again."
        }
    }

    /** The problem for [field] (and [index]), if any. */
    fun problemFor(field: String, index: Int? = null): PartyProblem? =
        problems.firstOrNull { it.field == field && it.index == index }

    companion object {
        const val CANCEL_CONFIRM = "Refunds every pass as Rave Tokens. This can't be undone."
        const val DELETE_CONFIRM = "Removes the party page from the app for everyone. Takings stay in the records. This can't be undone."
        const val DELETE_HAS_SALES = "This party has paid passes. Cancel it first (that refunds everyone), then delete it."
        const val ID_TAKEN = "That party ID is taken. Pick another."
        const val ID_TAKEN_POSTER = "That party ID is taken. Remove the poster to change the ID."
        const val ID_LOCKED_HINT = "Remove the poster to change the ID."
        const val NEVER_PUBLISHED = "This draft was never published, so there's nothing to cancel."
        const val NOT_ADMIN = "You can't edit this party. Ask the RAVERS.IN team to make you its admin."
        const val NOT_FOUND = "That party wasn't found. Go back and refresh."
        const val CANCELLED = "This party is cancelled and can't be changed."
        const val FIX_PROBLEMS = "Fix the marked fields and try again."
        const val SAVE_FIRST = "Save the party first."
        const val SAVE_FIRST_POSTER = "Save the party first, then add the poster."
        const val NO_PASS = "Your party pass was taken back. Ask the RAVERS.IN team for a new one."
        const val BUSY = "Still working on the last change."
        const val NEED_ID = "Give the party a name (or ID) before adding a poster."
        const val POSTER_TOO_BIG = "That poster is over 5 MB. Pick a smaller image."
        const val POSTER_FAILED = "Couldn't upload the poster."
        const val POSTER_WAIT_SAVE = "Wait for the save to finish, then add the poster."
        const val POSTER_WAIT_UPLOAD = "A poster is still uploading."
    }
}

// ───────────────────────── Admin list ─────────────────────────

/** Every party for the Organizer list (drafts included for a super admin), with seats taken per pass. */
class PartyAdminListStore(private val service: PartyEditing) {
    var rows by mutableStateOf<List<PartyRow>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    /** Why the last refresh failed (the last good list stays), or null. */
    var error by mutableStateOf<String?>(null)
        private set
    private var remaining: Map<String, Map<String, Int>> = emptyMap()

    suspend fun refresh() {
        when (val r = service.list()) {
            is WalletResult.Approved -> apply(r.value)
            is WalletResult.Declined -> error = WalletMessages.forCode(r.code, r.message)
            is WalletResult.Failure -> error = WalletMessages.forFailure(r.kind)
        }
    }

    private fun apply(list: PartyAdminList) {
        rows = list.rows.sortedWith(compareBy<PartyRow> { statusOrder(it.status) }.thenBy { it.startsAt })
        remaining = list.remaining
        loaded = true
        error = null
    }

    fun row(id: String): PartyRow? = rows.firstOrNull { it.id == id }

    /** Seats taken per pass of party [id]. */
    fun booked(id: String): Map<String, Int> = row(id)?.let { bookedSeats(it, remaining) }.orEmpty()

    fun signedOut() {
        rows = emptyList()
        remaining = emptyMap()
        loaded = false
        error = null
    }

    private fun statusOrder(s: String) = when (s) { "draft" -> 0; "published" -> 1; else -> 2 }
}
