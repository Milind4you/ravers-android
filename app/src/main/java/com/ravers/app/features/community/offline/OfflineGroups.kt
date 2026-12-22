package com.ravers.app.features.community.offline

import com.ravers.mesh.Ed25519
import com.ravers.app.core.model.GroupSticker
import com.ravers.app.core.model.groupItemPreview
import com.ravers.mesh.GroupKeys
import com.ravers.mesh.MediaProgress
import com.ravers.mesh.MeshMedia
import com.ravers.mesh.OfflineGroupProtocol
import com.ravers.mesh.OfflineGroupReceiver
import com.ravers.mesh.Verdict
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/** One offline group message as kept on this phone. */
@Serializable
data class OfflineLine(
    val id: String,
    val groupId: String,
    val senderUserId: String,
    val senderName: String,
    val body: String,
    val sentAtMs: Long,
    val mine: Boolean,
    /** False only for my own message that still has to reach the server. */
    val uploaded: Boolean = true,
    /** False only for my own message that no other phone has taken yet. */
    val handedOver: Boolean = true,
    /** The server's word: text, image, voice, sticker or location. [body] is then the caption. */
    val kind: String = "text",
    val sticker: String? = null,
    /** A pin, in millionths of a degree. */
    val latE6: Int? = null,
    val lngE6: Int? = null,
    /** The photo or voice note that belongs to this message. The file itself is kept apart. */
    val sha: String? = null,
    val size: Int = 0,
    val durationMs: Int = 0,
    /** The server said no to my message. */
    val failed: Boolean = false,
) {
    val hasFile: Boolean get() = kind == "image" || kind == "voice"
    val preview: String get() = groupItemPreview(kind, body, sticker)
}

/** Something to send besides text. */
sealed interface OfflineItem {
    class Photo(val jpeg: ByteArray) : OfflineItem
    class Voice(val m4a: ByteArray, val durationMs: Int) : OfflineItem
    data class Sticker(val id: String) : OfflineItem
    data class Location(val lat: Double, val lng: Double, val label: String) : OfflineItem
}

@Serializable
internal data class CachedEpoch(val epoch: Long, val key: String, val retiredAtMs: Long? = null)

@Serializable
internal data class CachedMember(
    val userId: String,
    val name: String,
    /** The one key kept by app versions before each phone had its own. */
    val publicKey: String? = null,
    val publicKeys: List<String> = emptyList(),
) {
    val keys: List<String> get() = publicKeys.ifEmpty { listOfNotNull(publicKey) }
}

@Serializable
internal data class CachedGroup(val groupId: String, val epochs: List<CachedEpoch>, val members: List<CachedMember>)

/** The server's answer to `community_group_key`. */
@Serializable
internal data class GroupKeyReply(
    val ok: Boolean = false,
    val epoch: Long = 0,
    val key: String = "",
    val previous: List<Old> = emptyList(),
    val members: List<Member> = emptyList(),
) {
    @Serializable
    data class Old(val epoch: Long, val key: String, @SerialName("retired_at") val retiredAt: String? = null)

    @Serializable
    data class Member(
        @SerialName("user_id") val userId: String,
        val name: String? = null,
        @SerialName("public_key") val publicKey: String? = null,
        @SerialName("public_keys") val publicKeys: List<String> = emptyList(),
    )
}

/** One phone of mine that uses offline chat. */
@Serializable
data class OfflineDevice(
    @SerialName("public_key") val publicKey: String,
    val name: String? = null,
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
)

/** A group I am in, as listed on this phone. [kind] is the server's word: "squad" for a friends group. */
data class OfflineGroupRef(val id: String, val kind: String = "squad", val name: String = "Your group")

/** A message that just came over Bluetooth, for a notification. */
data class OfflineArrival(val groupId: String, val groupName: String, val sender: String, val preview: String)

/** What came of sending one message to the server. */
enum class UploadResult { Done, Refused, Later }

/** The server calls offline chat needs. They throw when there is no answer. */
internal interface OfflineServer {
    /** Null when it worked, otherwise the server's code (DEVICE_REMOVED for a phone marked as lost). */
    suspend fun setDeviceKey(publicKey: String, name: String): String?
    suspend fun myGroups(): List<OfflineGroupRef>
    /** Throws [PhoneRemovedException] for a phone marked as lost. */
    suspend fun groupKey(groupId: String): GroupKeyReply
    suspend fun myDevices(): List<OfflineDevice>
    suspend fun removeDevice(publicKey: String, lost: Boolean): String?
    /** [file] is the photo or voice note of a message that has one. */
    suspend fun upload(line: OfflineLine, file: ByteArray?): UploadResult
    suspend fun download(groupId: String, id: String, voice: Boolean): ByteArray
}

internal class PhoneRemovedException : Exception()

/** Small named files, encrypted on the phone. */
internal interface OfflineFiles {
    fun read(name: String): ByteArray?
    fun write(name: String, data: ByteArray)
    fun delete(name: String)
    fun exists(name: String): Boolean
    /** Deletes the oldest files whose name starts with [prefix], keeping [count]. */
    fun keepNewest(prefix: String, count: Int)
    fun wipe()
}

/**
 * Offline friends group chat with no Android in it: this phone's own signing key, each group's key, the messages
 * that came or went over Bluetooth, and sending mine to the server once there is internet.
 * Wire format: docs/offline-groups-protocol.md. Twin of iOS OfflineGroups.swift.
 */
internal class OfflineGroups(
    private val files: OfflineFiles,
    private val server: OfflineServer,
    private val scope: CoroutineScope,
    private val signedIn: () -> String?,
    private val broadcast: (ByteArray) -> Boolean,
    private val deviceName: String = "Android phone",
    /** A photo made to fit [OfflineGroupProtocol.MAX_MEDIA_BYTES], or null when it can't be. */
    private val shrink: (ByteArray) -> ByteArray? = { null },
    private val meshOn: () -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val saving = Mutex()
    private val syncing = Mutex()
    private val groups = ConcurrentHashMap<String, CachedGroup>()
    private val fetchedAt = ConcurrentHashMap<String, Long>()
    private var receiver = newReceiver()
    private var owner: String? = files.read(OWNER_FILE)?.decodeToString()
    private var registered = false
    /** While signing out nothing may write keys back; the sign-in itself goes a moment later. */
    private var leavingUntil = 0L

    private val _lines = MutableStateFlow<Map<String, List<OfflineLine>>>(emptyMap())
    /** Offline messages by group id, oldest first. */
    val lines: StateFlow<Map<String, List<OfflineLine>>> = _lines

    /** Fetches and hands out photos and voice notes over Bluetooth. Set once, with [mediaFile] and the functions next to it. */
    var media: MeshMedia? = null
    private val _transfers = MutableStateFlow(0)
    /** Goes up when a photo or voice note moves, so the chat reads [transfer] again. */
    val transfers: StateFlow<Int> = _transfers

    private val _removed = MutableStateFlow(false)
    /** True when the owner marked this phone as lost: it holds no keys until they sign in again. */
    val removed: StateFlow<Boolean> = _removed

    private val _ready = MutableStateFlow(savedGroups().any { cached(it.id)?.epochs?.isNotEmpty() == true })
    /** True once this phone holds a key for some group, so Bluetooth is worth running. */
    val ready: StateFlow<Boolean> = _ready

    private val _arrived = MutableSharedFlow<OfflineArrival>(extraBufferCapacity = 64)
    /** Other people's messages, as they come in over Bluetooth. */
    val arrived: SharedFlow<OfflineArrival> = _arrived

    /** My groups as last seen with internet. */
    fun known(): List<OfflineGroupRef> = if (account() == null) emptyList() else savedGroups()

    /**
     * The account whose keys are on this phone. Another account signing in starts from nothing. With no internet
     * after a restart the sign-in may not be loaded yet, so the saved owner counts.
     */
    @Synchronized
    private fun account(): String? {
        if (clock() < leavingUntil) return null
        val now = signedIn()?.lowercase() ?: return owner
        if (owner != null && owner != now) clear()
        if (owner != now) {
            owner = now
            files.write(OWNER_FILE, now.encodeToByteArray())
        }
        return now
    }

    /** True when this phone holds a key for the group, so it can chat offline. */
    fun canChatOffline(groupId: String): Boolean = account() != null && cached(groupId)?.epochs?.isNotEmpty() == true

    /** Loads the group's saved offline messages into [lines]. */
    fun open(groupId: String) {
        account() ?: return
        load(groupId)
    }

    @Synchronized
    private fun load(groupId: String): List<OfflineLine> {
        _lines.value[groupId]?.let { return it }
        val saved = files.read(messagesFile(groupId))?.let {
            runCatching { json.decodeFromString(ListSerializer(OfflineLine.serializer()), it.decodeToString()) }.getOrNull()
        }.orEmpty().sortedBy { it.sentAtMs }
        saved.forEach { receiver.markSeen(UUID.fromString(it.id), clock()) }
        _lines.value = _lines.value + (groupId to saved)
        return saved
    }

    // ---- with internet ----

    /**
     * Registers this phone's key and fetches one group's key and members. Called whenever the chat opens with
     * internet, so a new key after someone left is picked up.
     */
    suspend fun refresh(groupId: String): Boolean {
        account() ?: return false
        return try {
            if (!register()) return false
            val reply = server.groupKey(groupId)
            if (!reply.ok) return false
            store(merge(groupId, reply))
            fetchedAt[groupId] = clock()
            true
        } catch (e: PhoneRemovedException) {
            lost(); false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /** Every group of mine, so any of them works if the signal drops, then my messages the server doesn't have yet. */
    suspend fun sync() = syncing.withLock {
        account() ?: return@withLock
        val mine = runCatching { server.myGroups() }.getOrNull()?.map { it.copy(id = it.id.lowercase()) } ?: return@withLock
        val ids = mine.map { it.id }
        savedGroups().map { it.id }.filter { it !in ids }.forEach(::forget)
        writeIndex(mine)
        for (id in ids) {
            val g = cached(id)
            val wait = if (g == null || g.members.any { it.keys.isEmpty() }) MINUTE_MS else 5 * MINUTE_MS
            if (clock() - (fetchedAt[id] ?: Long.MIN_VALUE / 2) >= wait) refresh(id)
            if (_removed.value) return@withLock
        }
        uploadMine(ids)
    }

    private suspend fun register(): Boolean {
        if (registered) return true
        val key = Base64.getEncoder().encodeToString(Ed25519.publicKey(seed()))
        return when (server.setDeviceKey(key, deviceName)) {
            null -> { registered = true; _removed.value = false; true }
            "DEVICE_REMOVED" -> { lost(); false }
            else -> false
        }
    }

    private suspend fun uploadMine(ids: List<String>) {
        for (id in ids) for (line in load(id)) {
            if (line.uploaded || !line.mine || line.failed) continue
            val file = if (line.hasFile) files.read(mediaFile(id, line.id)) else null
            val result = if (line.hasFile && file == null) UploadResult.Refused
            else try { server.upload(line, file) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { UploadResult.Later }
            when (result) {
                // A photo that keeps failing must not hold back the messages after it.
                UploadResult.Later -> if (!line.hasFile) return
                UploadResult.Done -> change(line) { it.copy(uploaded = true) }
                UploadResult.Refused -> change(line) { it.copy(failed = true) }
            }
        }
    }

    /** Sends what is waiting in one group now. */
    suspend fun upload(groupId: String) = syncing.withLock { if (account() != null) uploadMine(listOf(groupId)) }

    /** "Not sent · tap to retry". */
    fun retry(groupId: String, id: String) {
        val line = _lines.value[groupId]?.firstOrNull { it.id == id } ?: return
        if (line.failed) {
            change(line) { it.copy(failed = false) }
            scope.launch { upload(groupId) }
        } else media?.retry(UUID.fromString(id))
    }

    // ---- my phones ----

    val myPublicKey: String get() = Base64.getEncoder().encodeToString(Ed25519.publicKey(seed()))

    suspend fun devices(): List<OfflineDevice>? = runCatching { server.myDevices() }.getOrNull()

    /** Marks another phone of mine as lost. Every group gets a new key, which this phone then fetches. */
    suspend fun removeDevice(publicKey: String): Boolean {
        val code = try { server.removeDevice(publicKey, lost = true) } catch (e: Exception) { return false }
        if (code != null && code != "NOT_FOUND") return false
        fetchedAt.clear()
        sync()
        return true
    }

    /** Before signing out: forgets everything here, then takes this phone off the list if the server can be reached. */
    suspend fun signOut() {
        val key = if (owner != null) myPublicKey else null
        leaveNow()
        if (key != null) runCatching { server.removeDevice(key, lost = false) }
    }

    private fun leaveNow() {
        leavingUntil = clock() + LEAVING_MS
        clear()
    }

    private fun lost() {
        clear()
        _removed.value = true
    }

    @Synchronized
    private fun clear() {
        files.wipe()
        media?.clear()
        groups.clear()
        fetchedAt.clear()
        receiver = newReceiver()
        owner = null
        registered = false
        _lines.value = emptyMap()
        _removed.value = false
        _ready.value = false
    }

    fun forget(groupId: String) {
        groups.remove(groupId)
        fetchedAt.remove(groupId)
        load(groupId).forEach(::dropFile)
        files.delete(groupFile(groupId))
        files.delete(messagesFile(groupId))
        _lines.value = _lines.value - groupId
        _ready.value = groups.values.any { it.epochs.isNotEmpty() }
    }

    // ---- over Bluetooth ----

    /** Seals and broadcasts [text] to the group. False when there is no key or the text is too long. */
    fun send(groupId: String, text: String, maxChars: Int): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > maxChars) return false
        val me = account() ?: return false
        val current = cached(groupId)?.epochs?.maxByOrNull { it.epoch } ?: return false
        val id = UUID.randomUUID()
        val now = clock()
        val envelope = OfflineGroupProtocol.seal(
            UUID.fromString(groupId), current.epoch, b64(current.key), id, UUID.fromString(me), now, clean, seed(),
        )
        load(groupId)
        receiver.markSeen(id, now)
        val reached = broadcast(envelope)
        offered += id.toString()
        append(OfflineLine(id.toString(), groupId, me, "You", clean, now, mine = true, uploaded = false, handedOver = reached))
        return true
    }

    /** Already with the mesh since the app started. The mesh forgets when the app is closed; saved messages don't. */
    private val offered: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Bluetooth just started: hands over my messages the server doesn't have yet, once each. */
    fun offerMine() {
        account() ?: return
        val oldest = clock() - OfflineGroupProtocol.MAX_AGE_MS
        for (ref in savedGroups()) for (line in load(ref.id)) {
            if (line.sentAtMs <= oldest) continue
            if (line.mine && !line.uploaded && !line.failed) offer(line)
            // Photos and voice notes that were still on their way when the app closed.
            fetch(line)
        }
    }

    private fun offer(line: OfflineLine) {
        val me = account() ?: return
        val key = cached(line.groupId)?.epochs?.maxByOrNull { it.epoch } ?: return
        if (line.id in offered) return
        val content = contentOf(line) ?: return
        if (!offered.add(line.id)) return
        val reached = broadcast(
            OfflineGroupProtocol.seal(
                UUID.fromString(line.groupId), key.epoch, b64(key.key), UUID.fromString(line.id), UUID.fromString(me), line.sentAtMs, line.body, seed(),
                content = content,
            ),
        )
        if (reached && !line.hasFile) change(line) { it.copy(handedOver = true) }
    }

    /** What the message carries. A photo sent with internet may be larger than Bluetooth takes, so it is shrunk here. */
    private fun contentOf(line: OfflineLine): OfflineGroupProtocol.Content? = when (line.kind) {
        "text" -> OfflineGroupProtocol.Content.Text
        "sticker" -> line.sticker?.let { OfflineGroupProtocol.Content.Sticker(it) }
        "location" -> if (line.latE6 != null && line.lngE6 != null) OfflineGroupProtocol.Content.Location(line.latE6, line.lngE6) else null
        else -> {
            val name = mediaFile(line.groupId, line.id)
            var data = files.read(name)
            if (data != null && data.size > OfflineGroupProtocol.MAX_MEDIA_BYTES) {
                data = if (line.kind == "image") shrink(data)?.takeIf { it.size <= OfflineGroupProtocol.MAX_MEDIA_BYTES } else null
                if (data != null) files.write(name, data)
            }
            data?.let { d ->
                val sha = MessageDigest.getInstance("SHA-256").digest(d)
                change(line) { it.copy(sha = Base64.getEncoder().encodeToString(sha), size = d.size) }
                OfflineGroupProtocol.Content.File(sha, d.size, line.durationMs)
            }
        }
    }

    // ---- photos, voice notes, stickers and pins ----

    /**
     * Keeps the item, shows it at once and sends it both ways: to the server as soon as there is internet, and to
     * phones nearby while Bluetooth runs. False when it can't be sent.
     */
    fun sendItem(groupId: String, item: OfflineItem): Boolean {
        val me = account() ?: return false
        val id = UUID.randomUUID().toString()
        val base = OfflineLine(id, groupId, me, "You", "", clock(), mine = true, uploaded = false, handedOver = false)
        val line = when (item) {
            is OfflineItem.Photo -> if (item.jpeg.isEmpty()) return false else base.copy(kind = "image", size = item.jpeg.size)
            is OfflineItem.Voice -> {
                if (item.m4a.size !in 1..OfflineGroupProtocol.MAX_MEDIA_BYTES || item.durationMs !in 1..OfflineGroupProtocol.MAX_VOICE_MS) return false
                base.copy(kind = "voice", size = item.m4a.size, durationMs = item.durationMs)
            }
            is OfflineItem.Sticker -> if (GroupSticker.find(item.id) == null) return false else base.copy(kind = "sticker", sticker = item.id)
            is OfflineItem.Location -> {
                if (item.lat !in -90.0..90.0 || item.lng !in -180.0..180.0) return false
                base.copy(kind = "location", body = item.label.take(120), latE6 = (item.lat * 1e6).roundToInt(), lngE6 = (item.lng * 1e6).roundToInt())
            }
        }
        load(groupId)
        when (item) {
            is OfflineItem.Photo -> files.write(mediaFile(groupId, id), item.jpeg)
            is OfflineItem.Voice -> files.write(mediaFile(groupId, id), item.m4a)
            else -> Unit
        }
        receiver.markSeen(UUID.fromString(id), base.sentAtMs)
        append(line)
        if (meshOn()) offer(line)
        scope.launch { upload(groupId) }
        return true
    }

    /** How a photo or voice note is moving over Bluetooth, or null when it isn't. */
    fun transfer(line: OfflineLine): MediaProgress? {
        if (!line.hasFile) return null
        val id = UUID.fromString(line.id)
        return media?.receiving(id) ?: if (line.mine && !line.uploaded && !line.handedOver) media?.sending(id, line.size) else null
    }

    /** The photo or voice note of a message: from this phone, or from the server when there is internet. */
    suspend fun file(groupId: String, id: String, voice: Boolean): ByteArray? {
        val name = mediaFile(groupId, id)
        files.read(name)?.let { return it }
        account() ?: return null
        val data = try { server.download(groupId, id, voice) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { return null }
        if (account() == null) return null
        files.write(name, data)
        files.keepNewest(MEDIA, MAX_MEDIA)
        media?.cancel(UUID.fromString(id))
        return data
    }

    /** For [MeshMedia]. The group is part of the name, so a file can only leave under its own group's key. */
    fun mediaFor(group: UUID, id: UUID): ByteArray? = files.read(mediaFile(group.toString(), id.toString()))

    fun sealPiece(group: UUID, id: UUID, index: Int, total: Int, plain: ByteArray): ByteArray? {
        account() ?: return null
        val key = cached(group.toString())?.epochs?.maxByOrNull { it.epoch } ?: return null
        return OfflineGroupProtocol.sealChunk(group, key.epoch, b64(key.key), id, index, total, plain)
    }

    fun openPiece(c: OfflineGroupProtocol.Chunk): ByteArray? =
        groupKeys(c.groupId)?.keysByEpoch?.get(c.epoch)?.let { OfflineGroupProtocol.openChunk(c, it) }

    fun mediaDone(group: UUID, id: UUID, data: ByteArray) {
        val known = _lines.value[group.toString()]?.any { it.id == id.toString() } == true
        if (known) files.write(mediaFile(group.toString(), id.toString()), data)
    }

    /** Something moved. A file of mine that another phone has whole counts as handed over. */
    fun mediaChanged() {
        for (line in _lines.value.values.flatten()) {
            if (!line.mine || line.handedOver || !line.hasFile) continue
            val p = media?.sending(UUID.fromString(line.id), line.size) ?: continue
            if (p.done == p.total) change(line) { it.copy(handedOver = true) }
        }
        _transfers.value++
    }

    private fun fetch(line: OfflineLine) {
        if (line.sha == null || files.exists(mediaFile(line.groupId, line.id))) return
        media?.want(UUID.fromString(line.groupId), UUID.fromString(line.id), b64(line.sha), line.size)
    }

    private fun dropFile(line: OfflineLine) {
        if (!line.hasFile) return
        media?.cancel(UUID.fromString(line.id))
        files.delete(mediaFile(line.groupId, line.id))
    }

    /** With a phone connected, everything the mesh holds has been handed over. */
    fun phoneConnected() {
        _lines.value.values.flatten().filter { it.mine && !it.handedOver && !it.hasFile && it.id in offered }.forEach { replace(it.copy(handedOver = true)) }
    }

    fun received(payload: ByteArray, packetMs: Long, ttl: Int) {
        val me = account() ?: return
        // Loaded first, so a message already saved here is known.
        OfflineGroupProtocol.decodeEnvelope(payload)?.groupId?.toString()?.let { if (cached(it) != null) load(it) }
        val v = receiver.accept(payload, packetMs, ttl, clock()) as? Verdict.Accepted ?: return
        val m = v.value.message
        val gid = v.value.groupId.toString()
        val sender = m.senderUserId.toString()
        val name = cached(gid)?.members?.firstOrNull { it.userId == sender }?.name ?: "Raver"
        // From my other phone: mine, and that phone sends it to the server.
        val plain = OfflineLine(m.id.toString(), gid, sender, if (sender == me) "You" else name, m.body, m.sentAtMs, mine = sender == me)
        val line = when (val c = m.content) {
            OfflineGroupProtocol.Content.Text -> plain
            is OfflineGroupProtocol.Content.File -> plain.copy(
                kind = if (c.durationMs > 0) "voice" else "image", sha = Base64.getEncoder().encodeToString(c.sha256), size = c.size, durationMs = c.durationMs,
            )
            is OfflineGroupProtocol.Content.Sticker -> plain.copy(kind = "sticker", sticker = c.id)
            is OfflineGroupProtocol.Content.Location -> plain.copy(kind = "location", latE6 = c.latE6, lngE6 = c.lngE6)
        }
        append(line)
        fetch(line)
        if (sender != me) _arrived.tryEmit(OfflineArrival(gid, savedGroups().firstOrNull { it.id == gid }?.name ?: "Your group", name, line.preview))
    }

    @Synchronized
    private fun append(line: OfflineLine) {
        val all = (_lines.value[line.groupId].orEmpty() + line).distinctBy { it.id }.sortedBy { it.sentAtMs }
        val list = all.takeLast(MAX_SAVED)
        all.dropLast(list.size).forEach(::dropFile)
        _lines.value = _lines.value + (line.groupId to list)
        save(line.groupId)
    }

    @Synchronized
    private fun replace(line: OfflineLine) {
        val list = _lines.value[line.groupId]?.map { if (it.id == line.id) line else it } ?: return
        _lines.value = _lines.value + (line.groupId to list)
        save(line.groupId)
    }

    /** Changes a message as it is now, which may be newer than [line]. */
    @Synchronized
    private fun change(line: OfflineLine, edit: (OfflineLine) -> OfflineLine) {
        val now = _lines.value[line.groupId]?.firstOrNull { it.id == line.id } ?: return
        val next = edit(now)
        if (next != now) replace(next)
    }

    private fun save(groupId: String) {
        scope.launch {
            saving.withLock {
                val list = _lines.value[groupId] ?: return@withLock
                files.write(messagesFile(groupId), json.encodeToString(ListSerializer(OfflineLine.serializer()), list).encodeToByteArray())
            }
        }
    }

    // ---- keys ----

    private fun newReceiver() = OfflineGroupReceiver { id -> groupKeys(id) }

    private fun merge(groupId: String, r: GroupKeyReply): CachedGroup {
        val now = clock()
        val fresh = listOf(CachedEpoch(r.epoch, r.key)) + r.previous.map { p ->
            CachedEpoch(p.epoch, p.key, p.retiredAt?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: now)
        }
        return CachedGroup(groupId, fresh, r.members.map { CachedMember(it.userId.lowercase(), it.name ?: "Raver", it.publicKey, it.publicKeys) })
    }

    private fun store(g: CachedGroup) {
        groups[g.groupId] = g
        _ready.value = true
        files.write(groupFile(g.groupId), json.encodeToString(CachedGroup.serializer(), g).encodeToByteArray())
    }

    private fun cached(groupId: String): CachedGroup? {
        groups[groupId]?.let { return it }
        val g = files.read(groupFile(groupId))?.let { runCatching { json.decodeFromString(CachedGroup.serializer(), it.decodeToString()) }.getOrNull() }
        if (g != null) groups[groupId] = g
        return g
    }

    private fun groupKeys(id: UUID): GroupKeys? {
        val g = cached(id.toString()) ?: return null
        val oldest = clock() - OfflineGroupProtocol.MAX_AGE_MS
        return GroupKeys(
            groupId = id,
            keysByEpoch = g.epochs.filter { it.retiredAtMs == null || it.retiredAtMs > oldest }.associate { it.epoch to b64(it.key) },
            memberKeys = g.members.associate { m -> UUID.fromString(m.userId) to m.keys.map(::b64) },
            memberNames = g.members.associate { UUID.fromString(it.userId) to it.name },
        )
    }

    /** This phone's signing key, made once for each sign-in and never sent anywhere. */
    @Synchronized
    private fun seed(): ByteArray {
        files.read(SEED_FILE)?.takeIf { it.size == 32 }?.let { return it }
        return Ed25519.newSeed().also { files.write(SEED_FILE, it) }
    }

    /** One group a line: id, kind, name. Older app versions saved the id alone. */
    private fun savedGroups(): List<OfflineGroupRef> =
        files.read(INDEX_FILE)?.decodeToString()?.split('\n')?.filter { it.isNotEmpty() }?.map {
            val p = it.split('\t', limit = 3)
            if (p.size == 3) OfflineGroupRef(p[0], p[1], p[2]) else OfflineGroupRef(p[0])
        }.orEmpty()

    private fun writeIndex(list: List<OfflineGroupRef>) = files.write(
        INDEX_FILE, list.joinToString("\n") { "${it.id}\t${it.kind}\t${it.name.replace(Regex("[\\t\\n]"), " ")}" }.encodeToByteArray(),
    )

    private fun b64(s: String) = Base64.getDecoder().decode(s)
    private fun groupFile(id: String) = "group_$id"
    private fun messagesFile(id: String) = "messages_$id"
    private fun mediaFile(groupId: String, id: String) = "$MEDIA${groupId}_$id"

    private companion object {
        const val OWNER_FILE = "owner"
        const val INDEX_FILE = "groups"
        const val SEED_FILE = "account_seed"
        const val MEDIA = "media_"
        const val MAX_SAVED = 500
        const val MAX_MEDIA = 200
        const val LEAVING_MS = 10_000L
        const val MINUTE_MS = 60_000L
    }
}
