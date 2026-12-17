package com.ravers.app.features.partner

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.Ticket
import com.ravers.app.features.community.RideTabs
import com.ravers.app.features.community.ridesBody
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PartnerSectionTest {
    private val now = Instant.parse("2026-12-20T12:00:00Z")

    private fun event(start: String, ends: String? = null) = Event(
        id = "e", name = "e", venue = "v", city = "c", date = Instant.parse(start),
        genres = emptyList(), fromPrice = 0, imageName = "", passes = emptyList(),
        endsAt = ends?.let { Instant.parse(it) },
    )

    private fun ticket(e: Event, status: String = "Confirmed") = Ticket(
        id = "t1", event = e, tier = Pass("ga", "GA", null, 500), quantity = 1, total = 500,
        paymentStatus = "paid", status = status,
        bookedAt = Instant.parse("2026-11-01T10:00:00Z"),
    )

    @Test fun switchIsSwipeThenCommunity() {
        assertEquals(listOf("Swipe", "Community"), PartnerSection.labels)
        assertEquals(0, PartnerSection.Swipe)
        assertEquals(1, PartnerSection.Community)
        assertEquals("Swipe", PartnerSection.labels[PartnerSection.Swipe])
        assertEquals("Community", PartnerSection.labels[PartnerSection.Community])
    }

    @Test fun defaultFollowsUpcomingPass() {
        assertEquals(PartnerSection.Community, PartnerSection.default(hasUpcomingPass = true))
        assertEquals(PartnerSection.Swipe, PartnerSection.default(hasUpcomingPass = false))
    }

    @Test fun upcomingPass_activeAndNotEnded() {
        assertTrue(hasUpcomingPass(listOf(ticket(event("2026-12-21T20:00:00Z"))), now))
        // Started but not yet over still counts.
        assertTrue(hasUpcomingPass(listOf(ticket(event("2026-12-20T08:00:00Z", ends = "2026-12-20T18:00:00Z"))), now))
    }

    @Test fun upcomingPass_noneWhenEndedCancelledOrEmpty() {
        assertFalse(hasUpcomingPass(emptyList(), now))
        assertFalse(hasUpcomingPass(listOf(ticket(event("2026-12-10T20:00:00Z", ends = "2026-12-11T04:00:00Z"))), now))
        assertFalse(hasUpcomingPass(listOf(ticket(event("2026-12-21T20:00:00Z"), status = "Cancelled")), now))
    }

    @Test fun ridesBody_countsOrPlain() {
        assertEquals("Share a car or plan a trip.", ridesBody(0))
        assertEquals("Share a car or plan a trip. 1 open.", ridesBody(1))
        assertEquals("Share a car or plan a trip. 3 open.", ridesBody(3))
    }

    @Test fun ridesScreenOffersBothTabs() = assertEquals(listOf("Carpools", "Travel"), RideTabs)
}
