package com.ravers.app.features.party

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.LineupSlot
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.UserProfile
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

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

/**
 * Fixed schedule for the curated catalog, by event id, in the venue's zone (IST).
 *
 * These used to be "today + N days" computed on every launch, so the same event drifted:
 * the feed showed today+8, a ticket kept the today+8 of the day it was booked (its `tickets.event`
 * jsonb snapshot), and the wallet kept the today+8 of the day `wallet_sandbox.sql` ran
 * (`wallet.events.starts_at`). Doors now match the seeded `wallet.events.starts_at`.
 */
private val CatalogZone = TimeZone.of("Asia/Kolkata")
private val CatalogDoors: Map<String, Instant> = mapOf(
    "evt-void-frequency" to LocalDateTime(2026, 11, 28, 21, 0).toInstant(CatalogZone),
    "evt-bassment-004" to LocalDateTime(2026, 11, 29, 21, 0).toInstant(CatalogZone),
    "evt-bassment-005" to LocalDateTime(2026, 11, 29, 21, 0).toInstant(CatalogZone),
)

/**
 * The catalog's current date for a curated event, falling back to [Event.date] (e.g. a ticket's
 * booking-time snapshot, which can be stale) for anything not in the catalog.
 */
val Event.scheduledDate: Instant get() = CatalogDoors[id] ?: date

internal fun curatedEvents(): List<Event> {
    fun doors(id: String) = CatalogDoors.getValue(id)

    return listOf(
        Event(
            "evt-void-frequency", "VOID FREQUENCY", "Warehouse 7, Peenya Industrial Area", "Bengaluru", null,
            doors("evt-void-frequency"), listOf("Techno", "Industrial"), 799, "party-1",
            listOf(
                Pass("p1", "Main Floor · Phase 1", "Centre floor, all bars", 799, 42),
                Pass("p2", "Main Floor · Phase 2", "Centre floor, all bars", 999, 120),
                Pass("pit", "Front Pit", "First 8 m from the stage, barrier access", 1_299, 30),
                Pass("deck", "VIP Deck", "Raised deck, private bar and seating", 2_499, 12),
            ),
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
            doors("evt-bassment-004"), listOf("Drum & Bass", "Bass"), 899, "party-2",
            listOf(
                Pass("p1", "Main Floor · Phase 1", "Centre floor, all bars", 899, 18),
                Pass("pit", "Front Pit", "First 8 m from the stage, barrier access", 1_399, 24),
                Pass("deck", "VIP Deck", "Raised deck, private bar and seating", 2_799, 10),
            ),
            "21:00", "04:00",
            lineup = listOf(
                LineupSlot("22:00", "Kaali Hertz"),
                LineupSlot("00:30", "SUBTXT", isHeadline = true),
            ),
        ),
        Event(
            "evt-bassment-005", "BASSMENT 005", "The Cellar, Okhla Phase III", "Delhi", null,
            doors("evt-bassment-005"), listOf("House"), 899, "party-3",
            listOf(
                Pass("p1", "Main Floor · Phase 1", "Centre floor, all bars", 899, 18),
                Pass("pit", "Front Pit", "First 8 m from the stage, barrier access", 1_399, 24),
                Pass("deck", "VIP Deck", "Raised deck, private bar and seating", 2_799, 10),
            ),
            "21:00", "04:00",
            lineup = listOf(
                LineupSlot("21:30", "Mira Sol"),
                LineupSlot("00:00", "Deep Kavya", isHeadline = true),
            ),
        ),
    )
}
