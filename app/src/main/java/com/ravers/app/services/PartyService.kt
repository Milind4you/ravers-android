package com.ravers.app.services

import com.ravers.app.BuildConfig
import com.ravers.app.core.supabase.SupabaseProvider
import com.ravers.app.features.party.PartyFeed
import com.ravers.app.features.party.PartyServing
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc

/**
 * Reads the public party feed as the anon (or signed-in) role: `public.parties` (RLS shows published and
 * cancelled rows) and `public.party_pass_remaining()`. Returns the raw JSON text; the repository decodes it
 * row by row with `PartyJson`, so one bad party never blanks the feed.
 */
class PartyService : PartyServing {
    override suspend fun fetch(): PartyFeed {
        val client = SupabaseProvider.client()
        val parties = client.postgrest.from("parties").select().data
        val remaining = runCatching { client.postgrest.rpc("party_pass_remaining").data }.getOrDefault("{}")
        return PartyFeed(parties, remaining)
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
