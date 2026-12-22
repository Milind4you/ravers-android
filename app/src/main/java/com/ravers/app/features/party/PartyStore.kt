package com.ravers.app.features.party

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.LineupSlot
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.UserProfile
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Duration.Companion.hours

/** Id prefix of the signed-in host's own rave, which is shown in the feed but not bookable yet. */
const val HOSTED_RAVE_PREFIX = "hosted-rave-"

/** True for the user's own hosted rave. It has no tiers in the backend, so it must never reach checkout. */
val Event.isHostedRave: Boolean get() = id.startsWith(HOSTED_RAVE_PREFIX)

/**
 * The Party feed's catalog: parties from the server through [PartyRepository], with the curated list as the
 * offline fallback. It carries no social proof, held passes or chat previews: those come from
 * the user's real Vault tickets and the event chat.
 */
class PartyViewModel {
    /** Published parties from [PartyRepository] (the curated list until the server has answered). */
    val events: List<Event> get() = PartyRepository.events.value
    val genres = listOf("All", "Techno", "Melodic Techno", "House", "Drum & Bass", "Minimal", "Psytrance")

    /** "Upcoming · Bengaluru · Mumbai · Delhi", from the cities actually listed (sentence case, no "//" kicker). */
    val locationLabel: String
        get() {
            val cities = events.map { it.city }.distinct()
            val place = if (cities.isEmpty() || cities.size > 3) "India" else cities.joinToString(" · ")
            return "Upcoming · $place"
        }

    fun eventsFor(genre: String): List<Event> =
        soonestFirst(if (genre == ALL) events else events.filter { genre in it.genres })

    companion object {
        const val ALL = "All"

        /** The user's own published rave, or null when they aren't hosting one. */
        fun hostedRave(profile: UserProfile?): Event? {
            if (profile == null || !profile.isHostingRave || profile.hostedRaveName.isBlank() || profile.hostedRaveVenue.isBlank()) return null
            return Event(
                id = HOSTED_RAVE_PREFIX + profile.id,
                name = profile.hostedRaveName, // shown as typed (2b Title case, no forced caps)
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
                aboutTitle = "Hosted rave",
            )
        }
    }
}

/** Parties still to come (or on right now), soonest first. Finished ones follow, the latest first. */
internal fun soonestFirst(events: List<Event>, now: Instant = Clock.System.now()): List<Event> {
    val (finished, upcoming) = events.partition { (it.endsAt ?: (it.date + 12.hours)) <= now }
    return upcoming.sortedBy { it.date } + finished.sortedByDescending { it.date }
}

/**
 * The current date for an event: the server party's `starts_at` (a ticket's booking-time snapshot can be
 * stale, e.g. after the organizer moved the night), falling back to [Event.date] for anything the repository
 * doesn't know.
 */
val Event.scheduledDate: Instant get() = PartyRepository.event(id)?.date ?: date

/** Doors of the curated fallback parties, in the venue's zone (IST). */
private val CatalogZone = TimeZone.of("Asia/Kolkata")

internal fun curatedEvents(): List<Event> {
    fun doors(id: String): Instant = when (id) {
        "evt-void-frequency" -> LocalDateTime(2027, 1, 16, 21, 0).toInstant(CatalogZone)
        else -> LocalDateTime(2027, 1, 23, 21, 0).toInstant(CatalogZone)
    }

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
