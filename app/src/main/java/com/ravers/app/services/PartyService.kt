package com.ravers.app.services

import com.ravers.app.BuildConfig
import com.ravers.app.core.supabase.SupabaseProvider
import com.ravers.app.features.party.PartyFeed
import com.ravers.app.features.party.PartyServing
import com.ravers.app.core.model.PartyJson
import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.model.decodePartyRows
import com.ravers.app.core.wallet.WalletResult
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.storage.storage
import io.ktor.http.ContentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Reads the public party feed as the anon (or signed-in) role: `public.parties` (RLS shows published and
 * cancelled rows) and `public.party_pass_remaining()`. Returns the raw JSON text; the repository decodes it
 * row by row with `PartyJson`, so one bad party never blanks the feed.
 */
class PartyService : PartyServing {
    override suspend fun fetch(): PartyFeed {
        val client = SupabaseProvider.client()
        // Parties and seats left load at the same time.
        return coroutineScope {
            val remaining = async { runCatching { client.postgrest.rpc("party_pass_remaining").data }.getOrDefault("{}") }
            val parties = client.postgrest.from("parties").select().data
            PartyFeed(parties, remaining.await())
        }
    }

    companion object {
        /** Public URL of a poster in the `party-posters` bucket. */
        fun posterUrl(path: String): String? {
            val base = BuildConfig.SUPABASE_URL.trimEnd('/')
            if (base.isBlank()) return null
            return "$base/storage/v1/object/public/party-posters/$path"
        }
    }
}

// ───────────────────────── Editor (super admins) ─────────────────────────

/** Every party the caller may read (a super admin's RLS includes drafts) and the remaining seats per pass. */
data class PartyAdminList(val rows: List<PartyRow>, val remaining: Map<String, Map<String, Int>>)

/**
 * A `party_save` / `party_set_status` reply: `{ok:true, id, status}` or `{ok:false, code, field?, index?,
 * pass_id?, sold?}` (supabase/migrations/202611210010_parties.sql).
 */
@Serializable
data class PartyWriteReply(
    val ok: Boolean,
    val code: String? = null,
    val field: String? = null,
    val index: Int? = null,
    @SerialName("pass_id") val passId: String? = null,
    val sold: Int? = null,
    val id: String? = null,
    val status: String? = null,
)

/** The party editor's server calls, made as the signed-in user; the server decides who may write. */
interface PartyEditing {
    /** `public.parties` (drafts included for a super admin) and `party_pass_remaining()`. */
    suspend fun list(): WalletResult<PartyAdminList>

    /** `public.party_save(p)`; [body] carries `is_new: true` only when creating. */
    suspend fun save(body: JsonObject): WalletResult<PartyWriteReply>

    /** `public.party_set_status(p_id, p_status)`: draft, published or cancelled. */
    suspend fun setStatus(id: String, status: String): WalletResult<PartyWriteReply>

    /** Uploads a JPEG poster to `party-posters/<path>` (super admins only, by Storage policy). */
    suspend fun uploadPoster(path: String, jpeg: ByteArray): WalletResult<Unit>

    /** `public.party_delete(p_id)` (super admins only): removes the party page. */
    suspend fun delete(id: String): WalletResult<PartyWriteReply> =
        WalletResult.Approved(PartyWriteReply(ok = false, code = "NOT_ADMIN"))
}

class PartyEditorService(private val expectedUserID: String? = null) : PartyEditing {

    override suspend fun list(): WalletResult<PartyAdminList> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        // Seats left load alongside the parties.
        val (rows, remainingText) = coroutineScope {
            val r = async { runCatching { client.postgrest.rpc("party_pass_remaining").data } }
            decodePartyRows(client.postgrest.from("parties").select().data) to r.await()
        }
        // Seats left are optional (the list still shows without them), but a cancelled scope is never swallowed.
        val remaining = try {
            PartyJson.decodeFromString(
                MapSerializer(String.serializer(), MapSerializer(String.serializer(), Int.serializer())),
                remainingText.getOrThrow(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
        PartyAdminList(rows, remaining)
    }

    override suspend fun save(body: JsonObject): WalletResult<PartyWriteReply> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val reply = client.postgrest.rpc("party_save", buildJsonObject { put("p", body) }).data
        PartyJson.decodeFromString(PartyWriteReply.serializer(), reply)
    }

    override suspend fun setStatus(id: String, status: String): WalletResult<PartyWriteReply> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val reply = client.postgrest.rpc(
            "party_set_status",
            buildJsonObject { put("p_id", id); put("p_status", status) },
        ).data
        PartyJson.decodeFromString(PartyWriteReply.serializer(), reply)
    }

    override suspend fun delete(id: String): WalletResult<PartyWriteReply> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        val reply = client.postgrest.rpc("party_delete", buildJsonObject { put("p_id", id) }).data
        PartyJson.decodeFromString(PartyWriteReply.serializer(), reply)
    }

    override suspend fun uploadPoster(path: String, jpeg: ByteArray): WalletResult<Unit> = walletRpcResult(TAG) {
        val (client, _) = verifiedClient(expectedUserID)
        client.storage.from(POSTER_BUCKET).upload(path, jpeg) {
            upsert = false
            contentType = ContentType.Image.JPEG
        }
        Unit
    }

    private companion object {
        const val TAG = "PartyEditorService"
        const val POSTER_BUCKET = "party-posters"
    }
}
