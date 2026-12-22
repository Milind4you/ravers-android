package com.ravers.mesh

import java.security.MessageDigest
import java.util.UUID

/** How far a photo or voice note has come. */
data class MediaProgress(val done: Int, val total: Int, val stalled: Boolean = false)

/**
 * Photos and voice notes over the mesh, with no Android in it. The twin of iOS OfflineMeshMedia.swift, specified in
 * docs/offline-groups-protocol.md section 9; change both together.
 *
 * The message itself says which file belongs to it. Phones that want the file ask one neighbour at a time for a few
 * missing pieces ("want" packets), so a lost piece is asked for again and nothing is sent twice for no reason. A phone
 * that doesn't have the file asks its own neighbours and passes the pieces on without being able to read them.
 */
class MeshMedia(
    private val links: () -> Collection<String>,
    /** Packet type, hops, payload, link. */
    private val send: (Int, Int, ByteArray, String) -> Unit,
    /** The whole file when this phone has it. */
    private val file: (group: UUID, id: UUID) -> ByteArray?,
    /** One sealed piece, or null when this phone isn't in the group. */
    private val seal: (group: UUID, id: UUID, index: Int, total: Int, plain: ByteArray) -> ByteArray?,
    private val open: (OfflineGroupProtocol.Chunk) -> ByteArray?,
    private val onDone: (group: UUID, id: UUID, data: ByteArray) -> Unit,
    private val onChange: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Waiter(val mask: Long, val ttl: Int, val at: Long)

    private class Item(val group: UUID, val id: UUID, val total: Int, now: Long) {
        /** Set when this phone wants the file for itself. */
        var sha: ByteArray? = null
        var size = 0
        val sealed = HashMap<Int, ByteArray>()
        val plain = HashMap<Int, ByteArray>()
        /** Phones that asked me for pieces I don't have yet. */
        val waiters = LinkedHashMap<String, Waiter>()
        val from = HashSet<String>()
        val bad = HashSet<String>()
        var link: String? = null
        var asked = 0L
        var everAsked = 0L
        var askedAt = 0L
        var progressAt = now
        /** Asks in a row that brought nothing. */
        var quiet = 0
        var touched = now
        val wanted get() = sha != null
        val missing get() = all(total) and (if (wanted) plain.keys else sealed.keys).fold(0L) { m, i -> m or bit(i) }.inv()
    }

    private val lock = Any()
    private val items = LinkedHashMap<UUID, Item>()
    /** Pieces handed out: when (so a repeated ask isn't answered twice at once) and which (my progress). */
    private val handed = HashMap<Triple<String, UUID, Int>, Long>()
    private class Served(val mask: Long, val total: Int, val at: Long) { val done get() = java.lang.Long.bitCount(mask) }
    private val served = HashMap<UUID, Served>()
    private var loaded: Pair<UUID, ByteArray>? = null
    private val outgoing = ArrayDeque<() -> Unit>()
    private var flushing = false

    // ---- from the app ----

    /** Starts fetching a file named by a message that was checked. */
    fun want(group: UUID, id: UUID, sha: ByteArray, size: Int) = run {
        if (size !in 1..OfflineGroupProtocol.MAX_MEDIA_BYTES) return@run
        val total = chunks(size)
        var item = items[id]
        if (item?.wanted == true) return@run
        if (item == null || item.total != total || item.group != group) item = Item(group, id, total, clock()).also { items[id] = it }
        item.sha = sha
        item.size = size
        item.progressAt = clock()
        // Pieces passed on for others before the message itself got here.
        for ((i, bytes) in item.sealed.toMap()) {
            val plain = OfflineGroupProtocol.decodeChunk(bytes)?.let(open)
            if (plain != null && plain.size == length(size, i)) item.plain[i] = plain else item.sealed.remove(i)
        }
        if (item.missing == 0L) finish(item) else ask(item)
    }

    /** Starts again after it stopped: every phone in range is asked afresh. */
    fun retry(id: UUID) = run {
        val item = items[id] ?: return@run
        item.bad.clear(); item.quiet = 0; item.link = null; item.progressAt = clock()
        ask(item)
    }

    fun cancel(id: UUID) = run { items.remove(id); served.remove(id) }

    fun clear() = run { items.clear(); handed.clear(); served.clear(); loaded = null }

    /** A file this phone is fetching, or null. */
    fun receiving(id: UUID): MediaProgress? = synchronized(lock) {
        val i = items[id]?.takeIf { it.wanted } ?: return null
        MediaProgress(i.plain.size, i.total, stalled = clock() - i.progressAt >= STALLED_MS)
    }

    /** How much of my file other phones have taken, or null when nobody has asked for it. */
    fun sending(id: UUID, size: Int): MediaProgress? = synchronized(lock) {
        served[id]?.takeIf { it.total == chunks(size) }?.let { MediaProgress(it.done, it.total, it.done < it.total && clock() - it.at >= STALLED_MS) }
    }

    // ---- from the mesh ----

    fun connected() = run {
        for (i in items.values) if (active(i) && (i.link == null || i.quiet > 0)) { i.quiet = 0; ask(i) }
    }

    fun disconnected(link: String) = run {
        for (i in items.values) {
            i.waiters.remove(link)
            if (i.link == link) { i.link = null; ask(i) }
        }
    }

    /** Call about once a second while the mesh runs. */
    fun tick() = run {
        val now = clock()
        handed.values.removeAll { now - it >= RESEND_MS }
        items.values.removeAll { now - it.touched > OfflineGroupProtocol.MAX_AGE_MS }
        if (served.values.any { it.done < it.total && now - it.at in STALLED_MS until STALLED_MS + 2_000 }) later(onChange)
        for (i in items.values) {
            i.waiters.values.removeAll { now - it.at > WAITER_MS }
            if (!active(i)) continue
            val patience = if (i.quiet < 6) ASK_AGAIN_MS else SLOW_ASK_MS
            if (i.link == null || i.asked == 0L) { if (now - i.askedAt >= ASK_AGAIN_MS) ask(i) }
            else if (now - maxOf(i.askedAt, i.progressAt) >= patience) { i.quiet++; ask(i, next = true) }
            if (i.wanted && now - i.progressAt in STALLED_MS until STALLED_MS + 2_000) later(onChange)
        }
    }

    fun received(type: Int, payload: ByteArray, ttl: Int, link: String) = run {
        if (ttl !in 1..OfflineGroupProtocol.MAX_TTL) return@run
        when (type) {
            OfflineGroupProtocol.WANT_TYPE -> OfflineGroupProtocol.decodeWant(payload)?.let { asked(it, ttl, link) }
            OfflineGroupProtocol.CHUNK_TYPE -> OfflineGroupProtocol.decodeChunk(payload)?.let { arrived(it, payload, link) }
        }
    }

    private fun asked(w: OfflineGroupProtocol.Want, ttl: Int, link: String) {
        val whole = whole(w.groupId, w.id)?.takeIf { chunks(it.size) == w.total }
        if (whole != null) {
            var any = false
            for (i in bits(w.mask)) {
                if (recently(link, w.id, i)) continue
                val from = i * OfflineGroupProtocol.CHUNK_BYTES
                val piece = seal(w.groupId, w.id, i, w.total, whole.copyOfRange(from, from + length(whole.size, i))) ?: return
                hand(piece, link, w.id, i, w.total)
                any = true
            }
            if (any) later(onChange)
            return
        }
        var item = items[w.id]
        if (item == null) {
            if (ttl < 2 || items.values.count { !it.wanted } >= MAX_RELAYED && !dropOldest()) return
            item = Item(w.groupId, w.id, w.total, clock()).also { items[w.id] = it }
        }
        if (item.total != w.total || item.group != w.groupId) return
        item.touched = clock()
        var rest = 0L
        for (i in bits(w.mask)) {
            val have = item.sealed[i]
            if (have == null) rest = rest or bit(i) else if (!recently(link, w.id, i)) hand(have, link, w.id, i, w.total)
        }
        if (rest == 0L || ttl < 2) return
        item.waiters[link] = Waiter(rest, ttl, clock())
        if (item.asked and item.missing == 0L) ask(item)
    }

    private fun arrived(c: OfflineGroupProtocol.Chunk, payload: ByteArray, link: String) {
        val item = items[c.id] ?: return
        val b = bit(c.index)
        if (item.total != c.total || item.group != c.groupId || item.everAsked and b == 0L || item.missing and b == 0L) return
        if (item.wanted) {
            val plain = open(c)
            if (plain == null || plain.size != length(item.size, c.index)) { item.bad += link; return }
            item.plain[c.index] = plain
        }
        item.sealed[c.index] = payload
        item.from += link
        item.quiet = 0
        item.progressAt = clock()
        item.touched = item.progressAt
        for ((to, w) in item.waiters) if (w.mask and b != 0L && to != link && !recently(to, c.id, c.index)) hand(payload, to, c.id, c.index, c.total)
        if (item.wanted) later(onChange) else while (relayedBytes() > MAX_RELAYED_BYTES && dropOldest(except = item)) Unit
        if (item.wanted && item.missing == 0L) finish(item) else if (item.asked and item.missing == 0L) ask(item)
    }

    // ---- inside, always with the lock ----

    private fun finish(item: Item) {
        val data = ByteArray(item.size)
        for ((i, p) in item.plain) p.copyInto(data, i * OfflineGroupProtocol.CHUNK_BYTES)
        if (MessageDigest.getInstance("SHA-256").digest(data).contentEquals(item.sha)) {
            items.remove(item.id)
            later { onDone(item.group, item.id, data); onChange() }
            return
        }
        // Someone in the group sent wrong pieces: start over with other phones.
        item.plain.clear(); item.sealed.clear()
        item.bad += item.from
        item.from.clear()
        ask(item, next = true)
    }

    private fun active(i: Item) = i.wanted || i.waiters.isNotEmpty()

    private fun ask(item: Item, next: Boolean = false) {
        item.asked = 0
        val goal = item.missing and if (item.wanted) -1L else item.waiters.values.fold(0L) { m, w -> m or w.mask }
        if (goal == 0L) return
        val hops = if (item.wanted) OfflineGroupProtocol.MAX_TTL else item.waiters.values.maxOf { it.ttl } - 1
        val able = links().filter { it !in item.bad && (item.wanted || it !in item.waiters) }.sorted()
        if (hops < 1 || able.isEmpty()) { item.link = null; return }
        val now = item.link
        val link = if (now != null && now in able && !next) now else able.firstOrNull { now != null && it > now } ?: able.first()
        val mask = bits(goal).take(BATCH).fold(0L) { m, i -> m or bit(i) }
        item.link = link
        item.asked = mask
        item.everAsked = item.everAsked or mask
        item.askedAt = clock()
        val payload = OfflineGroupProtocol.encodeWant(OfflineGroupProtocol.Want(item.group, item.id, item.total, mask))
        later { send(OfflineGroupProtocol.WANT_TYPE, hops, payload, link) }
    }

    private fun recently(link: String, id: UUID, index: Int) = handed[Triple(link, id, index)]?.let { clock() - it < RESEND_MS } == true

    private fun hand(piece: ByteArray, link: String, id: UUID, index: Int, total: Int) {
        handed[Triple(link, id, index)] = clock()
        served[id] = Served((served[id]?.takeIf { it.total == total }?.mask ?: 0L) or bit(index), total, clock())
        later { send(OfflineGroupProtocol.CHUNK_TYPE, 1, piece, link) }
    }

    private fun whole(group: UUID, id: UUID): ByteArray? {
        loaded?.let { if (it.first == id) return it.second }
        return file(group, id)?.takeIf { it.size in 1..OfflineGroupProtocol.MAX_MEDIA_BYTES }?.also { loaded = id to it }
    }

    private fun relayedBytes() = items.values.filter { !it.wanted }.sumOf { i -> i.sealed.values.sumOf { it.size } }

    private fun dropOldest(except: Item? = null): Boolean {
        val old = items.values.filter { !it.wanted && it !== except }.minByOrNull { it.touched } ?: return false
        items.remove(old.id)
        return true
    }

    private fun later(action: () -> Unit) { outgoing.addLast(action) }

    /** Changes state under the lock, then sends and calls back without it, in order. */
    private fun run(change: () -> Unit) {
        synchronized(lock) {
            change()
            if (flushing) return
            flushing = true
        }
        while (true) {
            val next = synchronized(lock) { outgoing.removeFirstOrNull().also { if (it == null) flushing = false } } ?: return
            runCatching(next)
        }
    }

    companion object {
        /** Pieces asked for at once. */
        const val BATCH = 8
        const val ASK_AGAIN_MS = 6_000L
        const val SLOW_ASK_MS = 30_000L
        const val RESEND_MS = 5_000L
        const val STALLED_MS = 60_000L
        private const val WAITER_MS = 60_000L
        private const val MAX_RELAYED = 32
        private const val MAX_RELAYED_BYTES = 4_000_000

        fun chunks(size: Int) = (size + OfflineGroupProtocol.CHUNK_BYTES - 1) / OfflineGroupProtocol.CHUNK_BYTES
        private fun length(size: Int, index: Int) = minOf(OfflineGroupProtocol.CHUNK_BYTES, size - index * OfflineGroupProtocol.CHUNK_BYTES)
        private fun bit(i: Int) = 1L shl i
        private fun all(total: Int) = if (total >= 64) -1L else (1L shl total) - 1
        private fun bits(mask: Long) = (0 until 64).filter { mask and bit(it) != 0L }
    }
}
