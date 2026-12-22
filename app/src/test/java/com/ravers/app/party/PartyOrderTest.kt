package com.ravers.app.party

import com.ravers.app.features.party.curatedEvents
import com.ravers.app.features.party.soonestFirst
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class PartyOrderTest {
    private val now = Instant.parse("2026-12-19T18:00:00Z")

    private fun party(id: String, start: String, end: String? = null) =
        curatedEvents().first().copy(id = id, date = Instant.parse(start), endsAt = end?.let(Instant::parse))

    @Test fun soonestComesFirstAndFinishedGoLast() {
        val list = listOf(
            party("january", "2027-01-16T15:30:00Z"),
            party("november", "2026-11-28T15:30:00Z"),
            party("christmas", "2026-12-25T12:30:00Z"),
            party("lastNight", "2026-12-18T15:30:00Z", "2026-12-18T20:30:00Z"),
            party("onNow", "2026-12-19T15:30:00Z", "2026-12-19T22:30:00Z"),
        )
        assertEquals(listOf("onNow", "christmas", "january", "lastNight", "november"), soonestFirst(list, now).map { it.id })
    }
}
