package com.ravers.app.features.party

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.PartyJson
import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.model.decodePartyRows
import com.ravers.app.core.model.toEvent
import com.ravers.app.core.model.venuePlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonArray
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

/** Raw PostgREST replies: the `parties` rows and the `party_pass_remaining()` map. */
data class PartyFeed(val partiesJson: String, val remainingJson: String)

/** One consistent view of the parties. [loaded] is true once they came from the server (or its disk cache). */
data class PartyFeedState(
    val events: List<Event>,
    val all: List<Event>,
    val cancelledIds: Set<String>,
    val loaded: Boolean,
) {
    /** The chip for [event] against this feed, or null (not loaded yet, hosted, or on sale). */
    fun chipFor(event: Event): String? =
        if (!loaded || event.isHostedRave) null
        else partyChip(event, listed = events.any { it.id == event.id }, cancelled = event.id in cancelledIds)
}

fun interface PartyServing {
    /** Throws when the server can't be reached. */
    suspend fun fetch(): PartyFeed
}

/**
 * The app's parties. Starts with the curated three (offline fallback), switches to the disk cache of the last
 * server answer on a cold start, and replaces both with each successful [refresh]. A failed refresh keeps
 * what is showing. The feed ([events]) lists published parties; cancelled ones stay in [allEvents] for pass
 * holders and are named by [cancelledIds].
 */
object PartyRepository {
    private val curated = curatedEvents()
    private val _events = MutableStateFlow(curated)
    private val _all = MutableStateFlow(curated)
    private val _cancelled = MutableStateFlow<Set<String>>(emptySet())
    @Volatile private var rows: List<PartyRow> = emptyList()
    @Volatile private var cacheFile: File? = null
    @Volatile private var service: PartyServing? = null
    @Volatile private var posterUrl: (String) -> String? = { null }

    val events: StateFlow<List<Event>> = _events.asStateFlow()
    val allEvents: StateFlow<List<Event>> = _all.asStateFlow()
    val cancelledIds: StateFlow<Set<String>> = _cancelled.asStateFlow()

    private val _state = MutableStateFlow(PartyFeedState(curated, curated, emptySet(), loaded = false))
    /**
     * The feed, every event and the cancelled ids as one value, replaced in a single write, so a reader never sees
     * `loaded = true` beside a stale feed. UI that judges "not in the feed" reads this.
     */
    val state: StateFlow<PartyFeedState> = _state.asStateFlow()

    /** Wires the repository and loads the disk cache (if any). Safe to call again: it starts from scratch. */
    @Synchronized
    fun install(cache: File?, source: PartyServing, poster: (String) -> String?) {
        cacheFile = cache
        service = source
        posterUrl = poster
        rows = emptyList()
        publish(emptyList(), emptyMap(), fallback = true)
        val cached = cache?.takeIf { it.isFile }?.let { runCatching { decodePartyRows(it.readText()) }.getOrNull() }
        if (!cached.isNullOrEmpty()) publish(cached, emptyMap(), fallback = false)
    }

    /** Fetches from the server; on success replaces the parties and the cache. Never throws (except cancellation). */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        val source = service ?: return@withContext
        val feed = try { source.fetch() } catch (e: CancellationException) { throw e } catch (_: Exception) { return@withContext }
        val (parsed, rawCount) = try {
            decodePartyRows(feed.partiesJson) to PartyJson.parseToJsonElement(feed.partiesJson).jsonArray.size
        } catch (e: CancellationException) { throw e } catch (_: Exception) { return@withContext }
        // A non-empty reply where no row decodes is a bad reply, not an empty feed: keep what we have.
        if (rawCount > 0 && parsed.isEmpty()) return@withContext
        val remaining = try {
            PartyJson.decodeFromString(MapSerializer(String.serializer(), MapSerializer(String.serializer(), Int.serializer())), feed.remainingJson)
        } catch (_: Exception) { emptyMap() }
        synchronized(this@PartyRepository) {
            publish(parsed, remaining, fallback = false)
            cacheFile?.let { f ->
                runCatching {
                    f.parentFile?.mkdirs()
                    val tmp = File(f.parentFile, f.name + ".tmp")
                    tmp.writeText(PartyJson.encodeToString(ListSerializer(PartyRow.serializer()), parsed))
                    if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                }
            }
        }
    }

    /** The room plan for [eventId]: the party's own, else the built-in warehouse room. */
    fun plan(eventId: String): VenuePlan = rows.firstOrNull { it.id == eventId }?.venuePlan() ?: WarehouseRoom

    /** The current copy of an event (cancelled included), or null. */
    fun event(id: String): Event? = _all.value.firstOrNull { it.id == id }

    private fun publish(list: List<PartyRow>, remaining: Map<String, Map<String, Int>>, fallback: Boolean) {
        if (fallback) {
            rows = emptyList()
            _all.value = curated; _events.value = curated; _cancelled.value = emptySet()
            _state.value = PartyFeedState(curated, curated, emptySet(), loaded = false)
            return
        }
        rows = list
        // An admin's RLS can also expose drafts; only published and cancelled parties belong in the app.
        val shown = list.filter { it.status == "published" || it.status == "cancelled" }
        val mapped = shown.map { it to it.toEvent(posterUrl, remaining[it.id].orEmpty()) }
        _all.value = mapped.map { it.second }
        _events.value = mapped.filter { it.first.status == "published" }.map { it.second }
        _cancelled.value = shown.filter { it.status == "cancelled" }.map { it.id }.toSet()
        _state.value = PartyFeedState(_events.value, _all.value, _cancelled.value, loaded = true)
    }
}

/** The map for an event's detail page: none for the user's own hosted rave, else the party's plan. */
fun planFor(event: Event): VenuePlan? = if (event.isHostedRave) null else PartyRepository.plan(event.id)
