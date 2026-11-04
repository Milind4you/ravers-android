package com.ravers.app.features.party

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.HeldPass
import com.ravers.app.core.model.ChatPreview
import com.ravers.app.core.model.LineupSlot
import com.ravers.app.core.model.Pass
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

class PartyViewModel {
    var events by mutableStateOf<List<Event>>(emptyList())
    val genres = listOf("All", "Techno", "Melodic Techno", "House", "Drum & Bass", "Minimal", "Psytrance")
    var selectedGenre by mutableStateOf("All")
    var locationLabel by mutableStateOf("Near HSR Layout, Bengaluru")

    /** Events matching the selected genre chip. */
    val filteredEvents: List<Event>
        get() = if (selectedGenre == "All") events else events.filter { selectedGenre in it.genres }

    fun load() {
        if (events.isEmpty()) events = sampleEvents()
    }

    // Sample data (until Supabase events are wired), same as iOS.
    private fun sampleEvents(): List<Event> {
        val zone = TimeZone.currentSystemDefault()
        fun date(day: Int) = Clock.System.now().toLocalDateTime(zone).date
            .plus(day, DateTimeUnit.DAY).atTime(LocalTime(22, 0)).toInstant(zone)

        val lineup = listOf(
            LineupSlot("21:00", "NULLPOINT"),
            LineupSlot("23:00", "Tremor Kaur"),
            LineupSlot("01:00", "ARKA"),
            LineupSlot("03:00", "ARKA b2b NULLPOINT", isHeadline = true),
        )
        val about = "Raw industrial techno inside a working warehouse. One room, one system, zero phones on the floor. " +
            "Strict door, pass and ID only."
        val chat = ChatPreview(true, "Aarav", "Earplugs at the bar are free this time. Take them.")
        val held = HeldPass("Phase 1", 1, "RV70CS02XR5H2V")
        return listOf(
            Event(
                "evt-void-frequency", "VOID FREQUENCY", "Warehouse 7, Peenya Industrial Area", "Bengaluru", 14.2,
                date(8), listOf("Techno", "Industrial"), 799, "party-1",
                listOf(Pass("p1", "Phase 1", "Entry", 799, 42), Pass("p2", "Phase 2", "Entry", 999, 120)),
                "21:00", "04:00", lineup, about, goingCount = 412, heldPass = held, chatPreview = chat,
            ),
            Event(
                "evt-bassment-004", "BASSMENT 004", "The Bunker, Lower Parel", "Mumbai", null,
                date(9), listOf("Drum & Bass", "Bass"), 899, "party-2",
                listOf(Pass("p1", "Phase 1", "Entry", 899, 18)),
                "21:00", "04:00", lineup, about, goingCount = 412, heldPass = held, chatPreview = chat,
            ),
            Event(
                "evt-bassment-005", "BASSMENT 005", "The Bunker, Lower Parel", "Delhi", 20.4,
                date(9), listOf("House"), 899, "party-3",
                listOf(Pass("p1", "Phase 1", "Entry", 899, 18)),
            ),
        )
    }
}
