package com.ravers.app.services

import com.ravers.app.core.model.CommunityPerson
import com.ravers.app.core.supabase.SupabaseProvider
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** An open crew for a party (`community_crews`): anyone can join until it is full. */
@Serializable
data class OpenCrew(
    val id: String,
    val name: String,
    val members: Int = 0,
    @SerialName("max_members") val maxMembers: Int = 12,
    val joined: Boolean = false,
    val owner: CommunityPerson,
)

/** Open crews, over the community RPCs the website and iOS share. */
object CrewService {
    private suspend fun <T> call(op: CommunityOp, name: String, args: JsonObject, decode: (String) -> CommunityResult<T>): CommunityResult<T> =
        try {
            decode(SupabaseProvider.client().postgrest.rpc(name, args).data)
        } catch (e: Throwable) {
            failureFrom(e, op)
        }

    suspend fun crews(partyId: String): CommunityResult<List<OpenCrew>> =
        call(CommunityOp.Crews, "community_crews", buildJsonObject { put("p_party", partyId) }) {
            CommunityResult.Ok(decodeList<OpenCrew>(it))
        }

    /** Returns the group id. */
    suspend fun join(crewId: String): CommunityResult<String> =
        call(CommunityOp.JoinCrew, "community_join_group", buildJsonObject { put("p_group", crewId) }) {
            decodeWrapped<String>(CommunityOp.JoinCrew, it, "id")
        }

    /** Starts an open crew and returns its group id. */
    suspend fun start(partyId: String, name: String): CommunityResult<String> =
        call(CommunityOp.StartCrew, "community_create_crew", buildJsonObject {
            put("p_party", partyId)
            put("p_name", name.trim())
            put("p_open", true)
        }) { decodeWrapped<String>(CommunityOp.StartCrew, it, "id") }
}
