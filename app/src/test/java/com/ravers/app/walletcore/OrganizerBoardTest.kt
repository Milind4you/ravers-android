package com.ravers.app.walletcore

import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.wallet.AdminTotal
import com.ravers.app.core.wallet.PartyPassRow
import com.ravers.app.core.wallet.PartyTotals
import com.ravers.app.features.organizer.BoardParty
import com.ravers.app.features.organizer.PartyPhase
import com.ravers.app.features.organizer.boardStatusLabel
import com.ravers.app.features.organizer.isOnNow
import com.ravers.app.features.organizer.organizerBoard
import com.ravers.app.features.organizer.organizerPeople
import com.ravers.app.features.organizer.partyPhase
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/** The Organizer board: one entry per party, the right section, and no "Live" on parties that are over. */
class OrganizerBoardTest {
    private val now = Instant.parse("2026-12-15T12:00:00Z")

    private fun row(id: String, start: Instant, status: String = "published") = PartyRow(
        id = id, name = id.uppercase(), venue = "Warehouse", city = "Bengaluru",
        startsAt = start, endsAt = start + 8.hours, status = status,
    )

    private fun totals(ref: String, eid: Int, start: Instant?, admins: List<AdminTotal> = emptyList()) =
        PartyTotals(eid = eid, eventRef = ref, name = ref.uppercase(), startsAt = start?.toString(), status = "open", admins = admins)

    @Test fun phases() {
        assertEquals(PartyPhase.Past, partyPhase("published", now - 2.days, now - 2.days + 8.hours, now))
        assertEquals(PartyPhase.Tonight, partyPhase("published", now + 9.hours, now + 17.hours, now))
        assertEquals(PartyPhase.Tonight, partyPhase("published", now - 1.hours, now + 5.hours, now))
        assertEquals(PartyPhase.Upcoming, partyPhase("published", now + 3.days, null, now))
        assertEquals(PartyPhase.Draft, partyPhase("draft", now - 3.days, null, now))
        assertEquals(PartyPhase.Past, partyPhase("cancelled", now + 3.days, null, now))
        assertEquals(PartyPhase.Past, partyPhase(null, now - 13.hours, null, now))
    }

    private fun board(start: Instant?, end: Instant?, status: String = "published") =
        BoardParty("k", 1, "p", "Party", start, end, null, status, null, partyPhase(status, start, end, now))

    @Test fun onlyAPartyThatIsOnGetsTheLiveDot() {
        assertTrue(isOnNow(board(now - 1.hours, now + 5.hours), now))
        assertTrue(isOnNow(board(now - 11.hours, null), now)) // no end: 12 hours after the start
        assertFalse(isOnNow(board(now + 3.hours, now + 9.hours), now)) // later tonight
        assertFalse(isOnNow(board(now + 3.days, null), now)) // published, upcoming ("Live" tag)
        assertFalse(isOnNow(board(now - 2.days, now - 2.days + 8.hours), now)) // over
        assertFalse(isOnNow(board(now - 1.hours, now + 5.hours, status = "draft"), now))
        assertFalse(isOnNow(board(now - 1.hours, now + 5.hours, status = "cancelled"), now))
        assertFalse(isOnNow(board(null, null), now))
    }

    @Test fun eachPartyOnceAndSorted() {
        val pages = listOf(
            row("old", now - 20.days),
            row("older", now - 30.days),
            row("next", now + 10.days),
            row("soon", now + 2.days),
            row("tonight", now + 8.hours),
            row("draft", now + 5.days, status = "draft"),
        )
        val t = listOf(totals("old", 1, now - 20.days), totals("tonight", 2, now + 8.hours), totals("wallet-only", 3, now + 4.days))
        val board = organizerBoard(t, pages, now)
        assertEquals(listOf("tonight", "soon", "wallet-only", "next", "draft", "old", "older"), board.map { it.key })
        assertEquals(2, board.first().eid)
        assertEquals("tonight", board.first().pageId)
        assertEquals(null, board.first { it.key == "wallet-only" }.pageId)
        assertEquals("Ended", boardStatusLabel(board.first { it.key == "old" }))
        assertEquals("Tonight", boardStatusLabel(board.first()))
        assertEquals("Live", boardStatusLabel(board.first { it.key == "soon" }))
        assertEquals("Draft", boardStatusLabel(board.first { it.key == "draft" }))
    }

    @Test fun peopleMergeAdminsAndPasses() {
        val a = AdminTotal(userId = "U1", email = "a@x.in", name = "Asha", isPartyAdmin = true)
        val former = AdminTotal(userId = "U9", email = "z@x.in", isPartyAdmin = false)
        val t = listOf(totals("p1", 1, now, listOf(a, former)), totals("p2", 2, now, listOf(a.copy(userId = "u1"))))
        val passes = listOf(
            PartyPassRow(id = "2", userId = "u1", email = "a@x.in", usedAt = "2026-12-01T00:00:00Z", usedPartyName = "P1"),
            PartyPassRow(id = "1", userId = "u1", email = "a@x.in"),
            PartyPassRow(id = "3", userId = "u2", email = "b@x.in"),
        )
        val people = organizerPeople(t, passes)
        assertEquals(listOf("Asha", null), people.map { it.name })
        assertEquals(listOf("P1", "P2"), people[0].adminOf)
        assertEquals("2", people[0].pass?.id)
        assertEquals("b@x.in", people[1].email)
    }
}
