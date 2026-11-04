package com.ravers.app.core.model

import kotlinx.datetime.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.format.DateTimeFormatter
import java.time.ZoneOffset

/**
 * Reads Postgres `timestamptz` and the strings supabase-swift writes into jsonb
 * snapshots, and writes the same format supabase-swift's encoder produces —
 * `yyyy-MM-dd'T'HH:mm:ss.SSS` in UTC with no offset — so iOS reads our rows unchanged.
 */
object SwiftDateSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("SwiftDate", PrimitiveKind.STRING)

    private val writer = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS").withZone(ZoneOffset.UTC)
    private val hasOffset = Regex("(Z|[+-]\\d{2}(:?\\d{2})?)$")

    override fun serialize(encoder: Encoder, value: Instant) {
        encoder.encodeString(writer.format(java.time.Instant.ofEpochMilli(value.toEpochMilliseconds())))
    }

    override fun deserialize(decoder: Decoder): Instant {
        val raw = decoder.decodeString().trim()
        // Postgres can return "2026-11-02 07:09:25.123456+00"; Swift writes UTC with no offset.
        val normalized = raw.replace(' ', 'T').let {
            when {
                Regex("[+-]\\d{2}$").containsMatchIn(it) -> "$it:00"
                !hasOffset.containsMatchIn(it) -> it + "Z"
                else -> it
            }
        }
        return Instant.parse(normalized)
    }
}
