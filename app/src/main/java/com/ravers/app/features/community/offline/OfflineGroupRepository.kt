package com.ravers.app.features.community.offline

import android.content.Context
import android.os.Build
import com.ravers.app.core.supabase.SupabaseProvider
import com.ravers.mesh.MediaProgress
import com.ravers.mesh.MeshMedia
import com.ravers.mesh.OfflineGroupProtocol
import com.ravers.mesh.RaversMesh
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant

/** Offline chat for the app: [OfflineGroups] with the real files, server and Bluetooth mesh. One per process. */
class OfflineGroupRepository private constructor(context: Context) {
    private val app = context.applicationContext
    private val mesh = RaversMesh.get(context.applicationContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val groups = OfflineGroups(
        files = OfflineVault(context.applicationContext),
        server = SupabaseOfflineServer(),
        scope = scope,
        signedIn = { SupabaseProvider.currentUserId() },
        broadcast = mesh::sendGroupEnvelope,
        deviceName = Build.MODEL ?: "Android phone",
        shrink = { GroupPhoto.fit(it, OfflineGroupProtocol.MAX_MEDIA_BYTES) },
        meshOn = { mesh.running.value },
    )

    val lines: StateFlow<Map<String, List<OfflineLine>>> = groups.lines
    val removed: StateFlow<Boolean> = groups.removed
    val ready: StateFlow<Boolean> = groups.ready
    val arrived: SharedFlow<OfflineArrival> = groups.arrived
    val connectedPhones: StateFlow<Int> = mesh.connectedPhones
    fun known(): List<OfflineGroupRef> = groups.known()
    val myPublicKey: String get() = groups.myPublicKey

    /** Goes up when a photo or voice note moves over Bluetooth. */
    val transfers: StateFlow<Int> = groups.transfers

    init {
        val media = MeshMedia(
            links = mesh::connectedLinks,
            send = { type, ttl, payload, link -> mesh.sendTo(link, type, ttl, payload) },
            file = groups::mediaFor,
            seal = groups::sealPiece,
            open = groups::openPiece,
            onDone = groups::mediaDone,
            onChange = groups::mediaChanged,
        )
        groups.media = media
        mesh.media = media
        scope.launch { mesh.incoming.collect { groups.received(it.payload, it.timestampMs, it.ttl) } }
        scope.launch { mesh.running.collect { if (it) groups.offerMine() } }
        scope.launch { mesh.connectedPhones.collect { if (it > 0) groups.phoneConnected() } }
    }

    fun canChatOffline(groupId: String): Boolean = groups.canChatOffline(groupId)
    fun open(groupId: String) { scope.launch { groups.open(groupId) } }
    fun send(groupId: String, text: String, maxChars: Int): Boolean = groups.send(groupId, text, maxChars)
    suspend fun sendItem(groupId: String, item: OfflineItem): Boolean = withContext(Dispatchers.IO) { groups.sendItem(groupId, item) }
    fun retry(groupId: String, id: String) { scope.launch { groups.retry(groupId, id) } }
    fun transfer(line: OfflineLine): MediaProgress? = groups.transfer(line)
    suspend fun file(groupId: String, id: String, voice: Boolean): ByteArray? = withContext(Dispatchers.IO) { groups.file(groupId, id, voice) }
    suspend fun upload(groupId: String) = withContext(Dispatchers.IO) { groups.upload(groupId) }
    suspend fun refresh(groupId: String): Boolean = withContext(Dispatchers.IO) { groups.refresh(groupId) }
    suspend fun sync() = withContext(Dispatchers.IO) { groups.sync() }
    suspend fun devices(): List<OfflineDevice>? = withContext(Dispatchers.IO) { groups.devices() }
    suspend fun removeDevice(publicKey: String): Boolean = withContext(Dispatchers.IO) { groups.removeDevice(publicKey) }

    /** Signing out: never waits long for the server, and clears this phone first. */
    suspend fun signOut() = withContext(Dispatchers.IO) {
        SharedPhoto.clear(SharedPhoto.dir(app))
        withTimeoutOrNull(SIGN_OUT_WAIT_MS) { groups.signOut() }
        Unit
    }

    companion object {
        private const val SIGN_OUT_WAIT_MS = 4_000L
        @Volatile private var instance: OfflineGroupRepository? = null
        fun get(context: Context): OfflineGroupRepository =
            instance ?: synchronized(this) { instance ?: OfflineGroupRepository(context).also { instance = it } }
    }
}

private class SupabaseOfflineServer : OfflineServer {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Serializable
    private data class Devices(val ok: Boolean = false, val devices: List<OfflineDevice> = emptyList())

    private suspend fun call(name: String, params: JsonObject = buildJsonObject {}): String = try {
        SupabaseProvider.client().postgrest.rpc(name, params).data
    } catch (e: RestException) {
        // The hint arrives as the description (see CommunityService.kt).
        if (e.description?.trim() == "DEVICE_REMOVED") throw PhoneRemovedException()
        throw e
    }

    /** Null when the answer is ok, otherwise its code. */
    private fun code(body: String): String? {
        val o = json.parseToJsonElement(body).jsonObject
        return if (o["ok"]?.jsonPrimitive?.contentOrNull == "true") null else o["code"]?.jsonPrimitive?.contentOrNull ?: "FAILED"
    }

    override suspend fun setDeviceKey(publicKey: String, name: String): String? =
        code(call("community_set_device_key", buildJsonObject { put("p_key", publicKey); put("p_name", name) }))

    override suspend fun myGroups(): List<OfflineGroupRef> =
        json.parseToJsonElement(call("community_my_groups")).jsonArray.mapNotNull {
            val g = it.jsonObject
            fun text(key: String) = g[key]?.jsonPrimitive?.contentOrNull
            OfflineGroupRef(text("id") ?: return@mapNotNull null, text("kind") ?: "squad", text("name") ?: "Your group")
        }

    override suspend fun groupKey(groupId: String): GroupKeyReply =
        json.decodeFromString(GroupKeyReply.serializer(), call("community_group_key", buildJsonObject { put("p_group", groupId) }))

    override suspend fun myDevices(): List<OfflineDevice> =
        json.decodeFromString(Devices.serializer(), call("community_my_devices")).devices

    override suspend fun removeDevice(publicKey: String, lost: Boolean): String? =
        code(call("community_remove_device", buildJsonObject { put("p_key", publicKey); put("p_lost", lost) }))

    private fun path(groupId: String, id: String, voice: Boolean) = "$groupId/$id.${if (voice) "m4a" else "jpg"}"
    private fun bucket(voice: Boolean) = if (voice) "group-voice" else "group-media"

    override suspend fun upload(line: OfflineLine, file: ByteArray?): UploadResult = try {
        val voice = line.kind == "voice"
        if (file != null) put(bucket(voice), path(line.groupId, line.id, voice), file, if (voice) ContentType("audio", "mp4") else ContentType.Image.JPEG)
        val sentAt = Instant.ofEpochMilli(line.sentAtMs).toString()
        val reply = if (voice) call("community_send_voice", buildJsonObject {
            put("p_group", line.groupId)
            put("p_id", line.id)
            put("p_duration_ms", line.durationMs)
            put("p_sent_at", sentAt)
        }) else call("community_send_item", buildJsonObject {
            put("p_group", line.groupId)
            put("p_id", line.id)
            put("p_kind", line.kind)
            put("p_body", line.body)
            put("p_media_path", if (line.kind == "image") path(line.groupId, line.id, false) else null)
            put("p_sticker", line.sticker)
            put("p_lat", line.latE6?.let { it / 1e6 })
            put("p_lng", line.lngE6?.let { it / 1e6 })
            put("p_sent_at", sentAt)
            put("p_pk", JsonNull)
            put("p_sig", JsonNull)
        })
        if (code(reply) == null) UploadResult.Done else UploadResult.Refused
    } catch (e: RestException) {
        // Too large or the wrong type will never work. Anything else (over the limit of 30 a minute, a passing
        // server problem) is tried again in the next round.
        if (e.statusCode == 413 || e.statusCode == 415) UploadResult.Refused else UploadResult.Later
    }

    private suspend fun put(bucket: String, path: String, data: ByteArray, type: ContentType) {
        try {
            SupabaseProvider.client().storage.from(bucket).upload(path, data) { upsert = false; contentType = type }
        } catch (e: RestException) {
            // There already, from an earlier try that lost its answer.
            if (e.statusCode != 409 && "exists" !in "${e.error} ${e.description} ${e.message}".lowercase()) throw e
        }
    }

    override suspend fun download(groupId: String, id: String, voice: Boolean): ByteArray =
        SupabaseProvider.client().storage.from(bucket(voice)).downloadAuthenticated(path(groupId, id, voice))
}
