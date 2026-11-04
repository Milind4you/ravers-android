package com.ravers.app.features.party

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.LineupSlot
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.UserProfile
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/** Id prefix of the signed-in host's own rave, which is shown in the feed but not bookable yet. */
const val HOSTED_RAVE_PREFIX = "hosted-rave-"

/** True for the user's own hosted rave. It has no tiers in the backend, so it must never reach checkout. */
val Event.isHostedRave: Boolean get() = id.startsWith(HOSTED_RAVE_PREFIX)

/**
 * The Party feed's catalog. There is no events table in Supabase yet, so the feed is a
 * curated list. It carries no social proof, held passes or chat previews: those come from
 * the user's real Vault tickets and the event chat.
 */
class PartyViewModel {
    val events: List<Event> = curatedEvents()
    val genres = listOf("All", "Techno", "Melodic Techno", "House", "Drum & Bass", "Minimal", "Psytrance")

    /** "// UPCOMING · BENGALURU · MUMBAI · DELHI", from the cities actually listed. */
    val locationLabel: String
        get() {
            val cities = events.map { it.city }.distinct()
            val place = if (cities.isEmpty() || cities.size > 3) "India" else cities.joinToString(" · ")
            return "// Upcoming · $place"
        }

    fun eventsFor(genre: String): List<Event> =
        if (genre == ALL) events else events.filter { genre in it.genres }

    companion object {
        const val ALL = "All"

        /** The user's own published rave, or null when they aren't hosting one. */
        fun hostedRave(profile: UserProfile?): Event? {
            if (profile == null || !profile.isHostingRave || profile.hostedRaveName.isBlank() || profile.hostedRaveVenue.isBlank()) return null
            return Event(
                id = HOSTED_RAVE_PREFIX + profile.id,
                name = profile.hostedRaveName.uppercase(),
                venue = profile.hostedRaveVenue,
                city = profile.city,
                distanceKm = null,
                date = profile.hostedRaveDate,
                genres = profile.genres,
                // No tiers and no price: EventCard hides "FROM" at 0 and detail shows a non-bookable state.
                fromPrice = 0,
                imageName = "",
                passes = emptyList(),
                about = profile.hostedRaveDetails.ifBlank { null },
                aboutTitle = "HOSTED RAVE",
            )
        }
    }
}

private fun curatedEvents(): List<Event> {
    val zone = TimeZone.currentSystemDefault()
    fun doors(day: Int) = Clock.System.now().toLocalDateTime(zone).date
        .plus(day, DateTimeUnit.DAY).atTime(LocalTime(21, 0)).toInstant(zone)

    return listOf(
        Event(
            "evt-void-frequency", "VOID FREQUENCY", "Warehouse 7, Peenya Industrial Area", "Bengaluru", null,
            doors(8), listOf("Techno", "Industrial"), 799, "party-1",
            listOf(Pass("p1", "Phase 1", "Entry", 799, 42), Pass("p2", "Phase 2", "Entry", 999, 120)),
            "21:00", "04:00",
            lineup = listOf(
                LineupSlot("21:00", "NULLPOINT"),
                LineupSlot("23:00", "Tremor Kaur"),
                LineupSlot("01:00", "ARKA"),
                LineupSlot("03:00", "ARKA b2b NULLPOINT", isHeadline = true),
            ),
            about = "Raw industrial techno inside a working warehouse. One room, one system, zero phones on the floor. " +
                "Strict door, pass and ID only.",
        ),
        Event(
            "evt-bassment-004", "BASSMENT 004", "The Bunker, Lower Parel", "Mumbai", null,
            doors(9), listOf("Drum & Bass", "Bass"), 899, "party-2",
            listOf(Pass("p1", "Phase 1", "Entry", 899, 18)),
            "21:00", "04:00",
        ),
        Event(
            "evt-bassment-005", "BASSMENT 005", "The Cellar, Okhla Phase III", "Delhi", null,
            doors(9), listOf("House"), 899, "party-3",
            listOf(Pass("p1", "Phase 1", "Entry", 899, 18)),
        ),
    )
}
