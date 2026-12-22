package com.ravers.app.services

import com.ravers.app.core.model.HostPartyDraft
import com.ravers.app.core.model.HostPartyReply
import com.ravers.app.core.model.HostPartyStatus
import com.ravers.app.core.model.hostPartyRefusal
import com.ravers.app.core.wallet.WalletResult
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Host a Party on the server. Anyone signed in sends a party and reads their own requests; the list, the review and
 * the totals are for super admins, which the server checks on every call. Photos go to the private
 * `host-party-requests` bucket, in the sender's own folder.
 */
interface HostPartyServicing {
    suspend fun mine(): WalletResult<HostPartyReply>
    /** Super admins. Null [status] = every request. */
    suspend fun list(status: HostPartyStatus?): WalletResult<HostPartyReply>
    suspend fun submit(draft: HostPartyDraft, photos: List<String>): WalletResult<HostPartyReply>
    suspend fun review(id: String, approve: Boolean, note: String?): WalletResult<HostPartyReply>
    suspend fun totals(): WalletResult<HostPartyReply>
    /** The stored path, or null when it couldn't be sent. */
    suspend fun uploadPhoto(jpeg: ByteArray): String?
    suspend fun removePhotos(paths: List<String>)
    /** A link to a private photo that works for an hour. */
    suspend fun photoUrl(path: String): String?
}

class HostPartyService(private val expectedUserID: String) : HostPartyServicing {
    private val links = ConcurrentHashMap<String, Pair<String, Long>>()

    override suspend fun mine() = call("host_party_requests_mine")

    override suspend fun list(status: HostPartyStatus?) =
        call("host_party_requests_list", buildJsonObject { if (status == null) put("p_status", JsonNull) else put("p_status", status.wire) })

    override suspend fun submit(draft: HostPartyDraft, photos: List<String>) =
        call("host_party_request_submit", buildJsonObject { put("p_request", draft.payload(photos, ZoneId.systemDefault())) })

    override suspend fun review(id: String, approve: Boolean, note: String?) = call(
        "host_party_request_review",
        buildJsonObject {
            put("p_id", id)
            put("p_approve", approve)
            put("p_note", note)
        },
    )

    override suspend fun totals() = call("host_party_organizer_totals")

    override suspend fun uploadPhoto(jpeg: ByteArray): String? = quietly {
        val (client, user) = verifiedClient(expectedUserID)
        val path = "${user.lowercase()}/${UUID.randomUUID()}.jpg"
        client.storage.from(BUCKET).upload(path, jpeg) { upsert = false; contentType = ContentType.Image.JPEG }
        path
    }

    override suspend fun removePhotos(paths: List<String>) {
        if (paths.isNotEmpty()) quietly { verifiedClient(expectedUserID).first.storage.from(BUCKET).delete(paths) }
    }

    override suspend fun photoUrl(path: String): String? {
        links[path]?.let { (url, at) -> if (System.currentTimeMillis() - at < LINK_REUSE_MS) return url }
        return quietly { verifiedClient(expectedUserID).first.storage.from(BUCKET).createSignedUrl(path, 1.hours) }
            ?.also { links[path] = it to System.currentTimeMillis() }
    }

    private suspend fun call(function: String, args: JsonObject = JsonObject(emptyMap())): WalletResult<HostPartyReply> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        try {
            HostPartyReply.parse(client.postgrest.rpc(function, args).data)
        } catch (e: RestException) {
            val code = hostPartyRefusal("${e.error} ${e.description} ${e.message}") ?: throw e
            HostPartyReply(ok = false, code = code)
        }
    }

    private inline fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TAG = "HostPartyService"
        const val BUCKET = "host-party-requests"
        const val LINK_REUSE_MS = 50 * 60_000L
    }
}
