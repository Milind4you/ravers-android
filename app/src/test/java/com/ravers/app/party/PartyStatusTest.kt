package com.ravers.app.party

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.Ticket
import com.ravers.app.features.party.PartyBookingMessages
import com.ravers.app.features.party.PartyFeedState
import com.ravers.app.features.party.cancelledPartyNote
import com.ravers.app.features.party.heldPassEvent
import com.ravers.app.features.party.isSelectable
import com.ravers.app.features.party.isSoldOut
import com.ravers.app.features.party.partyChip
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.features.wallet.refundHistoryLabel
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyStatusTest {
    private fun event(id: String, name: String = "Party $id") = Event(
        id = id, name = name, venue = "V", city = "C", date = Instant.parse("2026-12-01T10:00:00Z"),
        genres = emptyList(), fromPrice = 500, imageName = "", passes = listOf(Pass("ga", "GA", null, 500)),
    )

    private fun ticket(e: Event, status: String = "Confirmed") = Ticket(
        id = "t1", event = e, tier = Pass("ga", "GA", null, 500), quantity = 1, total = 500,
        paymentStatus = "paid", status = status,
        bookedAt = Instant.parse("2026-11-01T10:00:00Z"),
    )

    @Test fun chipRules() {
        val e = event("a")
        assertNull(partyChip(e, listed = true, cancelled = false))
        assertEquals("Cancelled", partyChip(e, listed = false, cancelled = true))
        assertEquals("Cancelled", partyChip(e, listed = true, cancelled = true))
        assertEquals("No longer listed", partyChip(e, listed = false, cancelled = false))
    }

    @Test fun heldPassOfUnlistedPartyUsesTicketSnapshot() {
        val snapshot = event("gone", "Snapshot name")
        val t = ticket(snapshot)
        assertSame(snapshot, heldPassEvent(t, listOf(event("other"))))
        assertSame(snapshot, heldPassEvent(t, emptyList()))
    }

    @Test fun heldPassOfListedPartyUsesCurrentCopy() {
        val current = event("a", "Renamed")
        assertSame(current, heldPassEvent(ticket(event("a", "Old")), listOf(current)))
    }

    @Test fun aMovedPartyShowsItsNewDateOnTheDoorPass() {
        val moved = event("a").copy(date = Instant.parse("2027-01-23T15:30:00Z"))
        val shown = heldPassEvent(ticket(event("a")), listOf(moved))
        assertEquals(com.ravers.app.core.util.Fmt.pattern(moved.date, "EEE d MMM"), com.ravers.app.features.vault.shortDate(shown))
    }

    @Test fun aPaidPassForACancelledPartySaysSo() {
        val t = ticket(event("a"))
        assertEquals("This party is cancelled. Not valid for entry", cancelledPartyNote(t, setOf("a")))
        assertNull(cancelledPartyNote(t, setOf("other")))
        assertNull("a used pass keeps its own note", cancelledPartyNote(ticket(event("a"), status = "Used"), setOf("a")))
    }

    @Test fun soldOutPassIsLabelledAndNotSelectable() {
        val gone = Pass("p", "P", null, 100, remaining = 0)
        assertTrue(gone.isSoldOut)
        assertFalse(gone.isSelectable)
        assertFalse(Pass("p", "P", null, 100, remaining = 3).isSoldOut)
        assertTrue(Pass("p", "P", null, 100, remaining = 3).isSelectable)
        assertTrue(Pass("p", "P", null, 100, remaining = null).isSelectable)
    }

    @Test fun soldOutAndUnavailableCopy() {
        assertEquals("This pass just sold out.", WalletMessages.forCode("SOLD_OUT"))
        assertEquals("This party isn't taking bookings right now.", WalletMessages.forCode("PARTY_UNAVAILABLE"))
        assertEquals("This pass just sold out.", PartyBookingMessages.forText("SOLD_OUT"))
        assertEquals("This pass just sold out.", PartyBookingMessages.forText("""{"code":"RVR03","message":"SOLD_OUT"}"""))
        assertEquals("This party isn't taking bookings right now.", PartyBookingMessages.forText("PARTY_UNAVAILABLE"))
        assertEquals("This pass just sold out.", PartyBookingMessages.forError("RVR03", "whatever"))
        assertEquals("This party isn't taking bookings right now.", PartyBookingMessages.forError("RVR04", null))
        assertEquals("This pass just sold out.", PartyBookingMessages.forError(null, "SOLD_OUT"))
        assertEquals("This party isn't taking bookings right now.", PartyBookingMessages.forError("P0001", "x", "wrapped PARTY_UNAVAILABLE text"))
        assertNull(PartyBookingMessages.forError("42501", "permission denied"))
        assertNull(PartyBookingMessages.forText("permission denied"))
        assertNull(PartyBookingMessages.forText(null))
    }

    @Test fun refundRowLabel() {
        assertEquals("Party cancelled · 799 tokens refunded", refundHistoryLabel(799))
        assertEquals("Party cancelled · 1,250 tokens refunded", refundHistoryLabel(1250))
        assertEquals("Party cancelled · 1 token refunded", refundHistoryLabel(1))
        assertEquals("Party cancelled · 799 tokens refunded", refundHistoryLabel(-799))
    }

    @Test fun cancelledTicketIsNotValidForEntry() {
        assertTrue(ticket(event("a")).isActive)
        assertFalse(ticket(event("a"), status = "Cancelled").isActive)
    }

    @Test fun feedStateChipIsOnlyShownOnceLoaded() {
        val e = event("a")
        assertNull(PartyFeedState(emptyList(), emptyList(), emptySet(), loaded = false).chipFor(e))
        val loaded = PartyFeedState(listOf(event("b")), listOf(event("b"), e), setOf("a"), loaded = true)
        assertEquals("Cancelled", loaded.chipFor(e))
        assertEquals("No longer listed", loaded.chipFor(event("zzz")))
        assertNull(loaded.chipFor(event("b")))
    }
}
