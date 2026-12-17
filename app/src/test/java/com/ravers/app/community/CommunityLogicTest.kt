package com.ravers.app.community

import com.ravers.app.core.model.CommunityPerson
import com.ravers.app.core.model.CommunityPost
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Ride
import com.ravers.app.core.model.Topic
import com.ravers.app.features.community.RideJoin
import com.ravers.app.features.community.defaultDeparture
import com.ravers.app.features.community.defaultParty
import com.ravers.app.features.community.departureAllowed
import com.ravers.app.features.community.groupInviteFromLink
import com.ravers.app.features.community.groupInviteLink
import com.ravers.app.features.community.groupShareText
import com.ravers.app.features.community.parseInviteCode
import com.ravers.app.features.community.partyChoices
import com.ravers.app.features.community.relativeTime
import com.ravers.app.features.community.profileReady
import com.ravers.app.features.community.rideJoinState
import com.ravers.app.features.community.tileCounts
import com.ravers.app.features.community.visiblePosts
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommunityLogicTest {
    private val now = Instant.parse("2026-12-20T12:00:00Z")

    private fun event(id: String, start: String, ends: String? = null) = Event(
        id = id, name = id, venue = "v", city = "c", date = Instant.parse(start),
        genres = emptyList(), fromPrice = 0, imageName = "", passes = emptyList(),
        endsAt = ends?.let { Instant.parse(it) },
    )

    private val person = CommunityPerson("u1")

    private fun post(id: String, category: String) =
        CommunityPost(id = id, category = category, body = "b", createdAt = now, author = person)

    private fun ride(
        mode: String = "car", seats: Int = 3, taken: Int = 0, status: String = "open",
        departAt: Instant = now + kotlin.time.Duration.parse("2h"), mine: Boolean = false, my: String? = null,
    ) = Ride(
        id = "r", mode = mode, fromArea = "a", departAt = departAt, seats = seats, status = status,
        createdAt = now, isMine = mine, driver = person, taken = taken, myRequest = my,
    )

    // Party
    @Test fun defaultParty_prefersHeldPass() {
        val soon = event("soon", "2026-12-21T20:00:00Z")
        val later = event("later", "2026-12-25T20:00:00Z")
        assertEquals("later", defaultParty(listOf(soon, later), setOf("later"), now)?.id)
    }

    @Test fun defaultParty_fallsBackToNextUpcoming() {
        val soon = event("soon", "2026-12-21T20:00:00Z")
        val later = event("later", "2026-12-25T20:00:00Z")
        assertEquals("soon", defaultParty(listOf(later, soon), emptySet(), now)?.id)
    }

    @Test fun defaultParty_skipsEnded() {
        val ended = event("ended", "2026-12-19T20:00:00Z")
        val live = event("live", "2026-12-20T05:00:00Z") // 7 h in, 12 h default length: still on
        assertEquals("live", defaultParty(listOf(ended, live), setOf("ended"), now)?.id)
    }

    @Test fun partyEnd_usesRealEndWhenKnown() {
        val e = event("a", "2026-12-20T20:00:00Z", "2026-12-21T02:00:00Z")
        assertEquals(Instant.parse("2026-12-21T02:00:00Z"), com.ravers.app.features.community.partyEnd(e))
    }

    @Test fun partyEnd_fallsBackToDefaultLengthWhenUnknown() {
        val e = event("a", "2026-12-20T20:00:00Z")
        assertEquals(e.date + com.ravers.app.features.organizer.DEFAULT_LENGTH, com.ravers.app.features.community.partyEnd(e))
    }

    @Test fun defaultParty_realEndMakesPartyEndedSooner() {
        // Started 8h ago, ended 2h ago; the 12h default would still call it upcoming.
        val done = event("done", "2026-12-20T04:00:00Z", "2026-12-20T10:00:00Z")
        assertNull(defaultParty(listOf(done), emptySet(), now))
        val noEnd = event("noEnd", "2026-12-20T04:00:00Z")
        assertEquals("noEnd", defaultParty(listOf(noEnd), emptySet(), now)?.id)
    }

    @Test fun defaultParty_noneUpcoming_returnsNull() {
        assertNull(defaultParty(listOf(event("old", "2026-12-01T20:00:00Z")), emptySet(), now))
        assertNull(defaultParty(emptyList(), emptySet(), now))
    }

    // Posts
    @Test fun visiblePosts_filtersTopic() {
        val posts = listOf(post("a", "general"), post("b", "venue"))
        assertEquals(listOf("b"), visiblePosts(posts, Topic.Venue).map { it.id })
    }

    @Test fun visiblePosts_allIncludesArtist() {
        val posts = listOf(post("a", "general"), post("b", "artist"), post("c", "travel"))
        assertEquals(listOf("a", "b", "c"), visiblePosts(posts, null).map { it.id })
    }

    // Rides
    @Test fun rideJoinState_full() = assertEquals(RideJoin.Full, rideJoinState(ride(seats = 2, taken = 2), now))

    @Test fun rideJoinState_closedAtDeparture() {
        assertEquals(RideJoin.Closed, rideJoinState(ride(departAt = now), now))
        assertEquals(RideJoin.Ask, rideJoinState(ride(departAt = now + kotlin.time.Duration.parse("1s")), now))
    }

    @Test fun rideJoinState_closedByDriver() = assertEquals(RideJoin.Closed, rideJoinState(ride(status = "closed"), now))

    @Test fun rideJoinState_mine() =
        assertEquals(RideJoin.Mine, rideJoinState(ride(mine = true, status = "closed", my = "accepted"), now))

    @Test fun rideJoinState_pending() = assertEquals(RideJoin.Pending, rideJoinState(ride(my = "pending"), now))

    @Test fun rideJoinState_acceptedBeatsFull() =
        assertEquals(RideJoin.Accepted, rideJoinState(ride(seats = 1, taken = 1, my = "accepted"), now))

    @Test fun tileCounts_splitsByMode() {
        val rides = listOf(
            ride("car"), ride("bike"), ride("train"), ride("flight"), ride("bus"),
            ride("cab", status = "closed"), ride("bus", departAt = now),
            ride("car", seats = 1, taken = 1), // full still counts as open
        )
        assertEquals(3 to 3, tileCounts(rides, now))
    }

    // Invite codes
    @Test fun parseInviteCode_link() = assertEquals("EC80F4", parseInviteCode("raverse://group/EC80F4"))

    @Test fun parseInviteCode_messy() {
        assertEquals("EC80F4", parseInviteCode(" ec 80f4 "))
        assertEquals("EC80F4", parseInviteCode("EC80F4"))
    }

    @Test fun parseInviteCode_rejectsWrongShape() {
        assertNull(parseInviteCode("ABCD2345"))
        assertNull(parseInviteCode("GHIJKL"))
        assertNull(parseInviteCode(""))
    }

    // Profile
    @Test fun profileReady_needsNameAndPhoto() {
        assertTrue(profileReady("Asha", "a/b.jpg"))
        assertFalse(profileReady("Asha", null))
        assertFalse(profileReady(" ", "a/b.jpg"))
        assertFalse(profileReady(null, ""))
    }

    @Test fun partyChoicesPutHeldPassesFirstThenByDate() {
        val a = event("a", "2026-12-22T18:00:00Z")
        val b = event("b", "2026-12-21T18:00:00Z")
        val c = event("c", "2026-12-25T18:00:00Z")
        val past = event("old", "2026-12-01T18:00:00Z")
        assertEquals(listOf("c", "b", "a"), partyChoices(listOf(a, b, c, past), setOf("c"), now).map { it.id })
        assertEquals(listOf("b", "a", "c"), partyChoices(listOf(a, b, c, past), emptySet(), now).map { it.id })
    }

    @Test fun relativeTimeReadsInPlainWords() {
        fun ago(d: String) = relativeTime(now - kotlin.time.Duration.parse(d), now)
        assertEquals("now", ago("20s"))
        assertEquals("5m ago", ago("5m"))
        assertEquals("3h ago", ago("3h"))
        assertEquals("2d ago", ago("48h"))
        assertEquals("now", relativeTime(now + kotlin.time.Duration.parse("1h"), now))
    }

    @Test fun departureDefaultsToTwoHoursBeforeStartAndStaysInRange() {
        val start = now + kotlin.time.Duration.parse("10h")
        val end = start + kotlin.time.Duration.parse("12h")
        assertEquals(start - kotlin.time.Duration.parse("2h"), defaultDeparture(start, end, now))
        // Party starts in 30 min: 2 h before is earlier than now minus 1 h, so it moves up to the edge.
        val soon = now + kotlin.time.Duration.parse("30m")
        assertEquals(now - kotlin.time.Duration.parse("1h"), defaultDeparture(soon, soon + kotlin.time.Duration.parse("12h"), now))
        // Already running party that ends in 20 min.
        val late = defaultDeparture(now - kotlin.time.Duration.parse("5h"), now + kotlin.time.Duration.parse("20m"), now)
        assertEquals(now - kotlin.time.Duration.parse("1h"), late)
    }

    @Test fun departureAllowedFromAnHourAgoThroughPartyEnd() {
        val end = now + kotlin.time.Duration.parse("5h")
        assertTrue(departureAllowed(now - kotlin.time.Duration.parse("59m"), end, now))
        assertTrue(departureAllowed(end, end, now))
        assertFalse(departureAllowed(now - kotlin.time.Duration.parse("61m"), end, now))
        assertFalse(departureAllowed(end + kotlin.time.Duration.parse("1m"), end, now))
    }

    @Test fun groupInviteFromLink_group() = assertEquals("EC80F4", groupInviteFromLink("raverse://group/ec80f4"))
    @Test fun groupInviteFromLink_otherHost() = assertEquals(null, groupInviteFromLink("raverse://auth/EC80F4"))
    @Test fun groupInviteFromLink_otherScheme() = assertEquals(null, groupInviteFromLink("https://group/EC80F4"))
    @Test fun groupInviteFromLink_badCode() = assertEquals(null, groupInviteFromLink("raverse://group/ZZZZZZ"))
    @Test fun groupInviteFromLink_null() = assertEquals(null, groupInviteFromLink(null))
    @Test fun groupInviteLink_roundTrip() = assertEquals("EC80F4", groupInviteFromLink(groupInviteLink("EC80F4")))
    @Test fun groupShareText_words() = assertEquals(
        "Join my RAVERS group for Signal Depth: raverse://group/537598 (or enter code 537598 in Partner, Community)",
        groupShareText("Signal Depth", "537598"),
    )
}
