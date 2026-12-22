package com.ravers.app.party

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Ticket
import com.ravers.app.features.party.DeckCard
import com.ravers.app.features.party.DeckFeature
import com.ravers.app.features.party.curatedEvents
import com.ravers.app.features.party.partyDeck
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PartyDeckTest {
    private val today = LocalDate.of(2026, 12, 19)

    private fun party(id: String, start: String) =
        curatedEvents().first().copy(id = id, name = id, date = Instant.parse(start), endsAt = null)

    private fun ticket(id: String, e: Event, quantity: Int = 1, status: String = "Confirmed") = Ticket(
        id = id, event = e, tier = e.passes.first(), quantity = quantity, total = 0,
        paymentStatus = "paid", status = status, bookedAt = Instant.parse("2026-12-01T10:00:00Z"),
    )

    private fun passes(cards: List<DeckCard>) = cards.filterIsInstance<DeckCard.Pass>()
    private fun features(cards: List<DeckCard>) = cards.filterIsInstance<DeckCard.Feature>().map { it.feature }

    private val jan = party("january", "2027-01-16T15:30:00Z")
    private val xmas = party("christmas", "2026-12-25T12:30:00Z")
    private val old = party("november", "2026-11-28T15:30:00Z")

    @Test fun passesLeadSoonestFirstThenFeatures() {
        val cards = partyDeck(listOf(ticket("a", jan), ticket("b", xmas)), today, xmas)
        assertEquals(listOf("christmas", "january"), passes(cards).map { it.event.id })
        assertEquals(listOf(true, false), passes(cards).map { it.isNext })
        assertTrue(cards.first() is DeckCard.Pass)
        assertEquals(listOf(DeckFeature.Planner, DeckFeature.Rides, DeckFeature.Partner, DeckFeature.GroupPass), features(cards))
    }

    @Test fun pastUsedAndCancelledPassesStayOut() {
        val cards = partyDeck(listOf(ticket("a", old), ticket("b", xmas, status = "Cancelled"), ticket("c", jan, status = "Used")), today, xmas)
        assertTrue(passes(cards).isEmpty())
    }

    @Test fun twoPassesForOnePartyShareACard() {
        val cards = partyDeck(listOf(ticket("a", xmas, quantity = 2), ticket("b", xmas)), today, xmas)
        assertEquals(listOf(3), passes(cards).map { it.admits })
    }

    @Test fun withoutAPassTheGroupPassLeadsAndRidesNeedAParty() {
        val cards = partyDeck(emptyList(), today, null)
        assertEquals(listOf(DeckFeature.GroupPass, DeckFeature.Planner, DeckFeature.Partner), features(cards))
        assertFalse(DeckFeature.Rides in features(cards))
    }

    @Test fun cardKeysNeverRepeat() {
        val cards = partyDeck(listOf(ticket("a", xmas), ticket("b", xmas), ticket("c", jan)), today, xmas)
        assertEquals(cards.size, cards.map { it.key }.toSet().size)
    }
}
