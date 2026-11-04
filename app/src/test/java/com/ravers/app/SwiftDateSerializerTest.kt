package com.ravers.app

import com.ravers.app.core.model.SwiftDateSerializer
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class SwiftDateSerializerTest {
    private fun decode(raw: String) = Json.decodeFromString(SwiftDateSerializer, "\"$raw\"")

    @Test fun readsSwiftOffsetlessUtc() =
        assertEquals(Instant.parse("2026-11-08T16:30:00Z"), decode("2026-11-08T16:30:00.000"))

    @Test fun readsPostgresTimestamptz() =
        assertEquals(Instant.parse("2026-11-02T07:09:25.123456Z"), decode("2026-11-02 07:09:25.123456+00"))

    @Test fun readsIsoWithOffset() =
        assertEquals(Instant.parse("2026-11-02T01:39:25Z"), decode("2026-11-02T07:09:25+05:30"))

    @Test fun writesSwiftFormat() =
        assertEquals("\"2026-11-08T16:30:00.000\"", Json.encodeToString(SwiftDateSerializer, Instant.parse("2026-11-08T16:30:00Z")))

    @Test fun roundTrips() {
        val now = Instant.fromEpochMilliseconds(1_793_000_123_456)
        assertEquals(now, decode(Json.encodeToString(SwiftDateSerializer, now).trim('"')))
    }
}
