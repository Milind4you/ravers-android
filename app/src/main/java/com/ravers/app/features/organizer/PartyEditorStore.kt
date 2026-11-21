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
import java.util.UUID

/*
 * The party editor (Task 6, super admins only): details, lineup, passes, poster, and publish / unpublish /
 * cancel through party_save and party_set_status. The app checks the draft with validateParty (the server's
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
private val IstInput: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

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
    // The plan is passed through untouched (the Venue step comes with Task 7).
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

// ───────────────────────── Editor ─────────────────────────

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
    val idEditable: Boolean get() = isNew && draft.posterPath.isEmpty() && !readOnly

    private fun edit(field: String, index: Int? = null, change: (PartyDraft) -> PartyDraft) {
        if (readOnly) return
        draft = change(draft)
        message = null
        problems = problems.filterNot { it.field == field && (index == null || it.index == index) }
    }

    // ── Details ──

    fun setName(v: String) {
        val follow = isNew && !idEdited && draft.posterPath.isEmpty()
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
    fun setGenres(text: String) = edit("genres") { d ->
        d.copy(genres = text.split(',').map { it.trim() }.filter { it.isNotEmpty() })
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

    fun removePoster() = edit("poster_path") { it.copy(posterPath = "") }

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
        if (!reply.ok) return refused(reply)
        status = reply.status ?: s
        problems = emptyList()
        message = null
        return SaveResult.Saved(status)
    }

    /** Shows the cancel confirmation ([CANCEL_CONFIRM]); nothing is sent until [confirmCancel]. */
    fun requestCancel() {
        if (readOnly || isNew) return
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
        return path
    }

    // ── Messages ──

    private fun failed(text: String): SaveResult {
        message = text
        return SaveResult.Failed(text)
    }

    /** Maps an `{ok:false}` reply: field codes become [problems], the rest a [message]. */
    private fun refused(reply: PartyWriteReply): SaveResult {
        val code = reply.code ?: "BAD_REQUEST"
        val field = reply.field
        if (code == "BAD_REQUEST" && field == "status") return failed(CANCELLED)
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
        else -> WalletMessages.forCode(code)
    }

    /** The message under a field for [p]. */
    fun problemMessage(p: PartyProblem): String {
        val sold = soldRefusal?.takeIf { it.field == p.field }
        return when (p.field) {
            "id" -> if (idTaken) ID_TAKEN else "Use 3 to 64 lowercase letters, numbers or dashes."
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
            else -> if (p.field.startsWith("venue_plan")) "The venue plan has a problem." else "Check this and try again."
        }
    }

    /** The problem for [field] (and [index]), if any. */
    fun problemFor(field: String, index: Int? = null): PartyProblem? =
        problems.firstOrNull { it.field == field && it.index == index }

    companion object {
        const val CANCEL_CONFIRM = "Refunds every pass as Rave Tokens. This can't be undone."
        const val ID_TAKEN = "That party ID is taken. Pick another."
        const val NOT_ADMIN = "Only RAVERS.IN super admins can edit parties."
        const val NOT_FOUND = "That party wasn't found. Go back and refresh."
        const val CANCELLED = "This party is cancelled and can't be changed."
        const val FIX_PROBLEMS = "Fix the marked fields and try again."
        const val SAVE_FIRST = "Save the party first."
        const val BUSY = "Still working on the last change."
        const val NEED_ID = "Give the party a name (or ID) before adding a poster."
        const val POSTER_TOO_BIG = "That poster is over 5 MB. Pick a smaller image."
        const val POSTER_FAILED = "Couldn't upload the poster."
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
