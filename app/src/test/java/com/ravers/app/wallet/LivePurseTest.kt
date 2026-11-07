package com.ravers.app.wallet

import com.ravers.app.core.wallet.Purse
import com.ravers.app.features.wallet.livePurse
import com.ravers.app.features.wallet.nextLiveBoundary
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LivePurseTest {
    private val hour = 3_600_000L
    private val start = Instant.parse("2026-11-07T15:30:00Z").toEpochMilliseconds() // 21:00 IST
    private val end = start + 7 * hour

    private fun iso(ms: Long) = Instant.fromEpochMilliseconds(ms).toString()

    private fun purse(
        eid: Long = 1,
        endsAt: Long = end,
        balance: Long = 1_400,
        status: String = "open",
    ) = Purse(eid = eid, eventRef = "evt-$eid", name = "EVENT $eid", endsAt = iso(endsAt), balance = balance, status = status)

    private val knownStart: (Purse) -> Long? = { start }
    private val unknownStart: (Purse) -> Long? = { null }

    @Test fun windowOpensTwoHoursBeforeStart() {
        val p = purse()
        assertNull(livePurse(listOf(p), start - 2 * hour - 1, knownStart))
        assertEquals(p, livePurse(listOf(p), start - 2 * hour, knownStart))
        assertEquals(p, livePurse(listOf(p), start, knownStart))
    }

    @Test fun windowClosesAtEndsAt() {
        val p = purse()
        assertEquals(p, livePurse(listOf(p), end, knownStart))
        assertNull(livePurse(listOf(p), end + 1, knownStart))
    }

    @Test fun closedPurseIsNeverLive() {
        assertNull(livePurse(listOf(purse(status = "closed")), start, knownStart))
    }

    @Test fun zeroBalanceIsNeverLive() {
        assertNull(livePurse(listOf(purse(balance = 0)), start, knownStart))
    }

    @Test fun unknownStartUsesLast24Hours() {
        val p = purse()
        assertNull(livePurse(listOf(p), end - 24 * hour - 1, unknownStart))
        assertEquals(p, livePurse(listOf(p), end - 24 * hour, unknownStart))
        assertEquals(p, livePurse(listOf(p), end, unknownStart))
        assertNull(livePurse(listOf(p), end + 1, unknownStart))
    }

    @Test fun unparsableEndIsIgnored() {
        val p = purse().copy(endsAt = "not-a-date")
        assertNull(livePurse(listOf(p), start, unknownStart))
    }

    @Test fun severalLivePicksSoonestEnd() {
        val later = purse(eid = 1, endsAt = end + hour)
        val sooner = purse(eid = 2, endsAt = end - hour)
        val notLive = purse(eid = 3, endsAt = start - 3 * hour)
        assertEquals(sooner, livePurse(listOf(later, notLive, sooner), start, knownStart))
    }

    @Test fun mixesKnownAndUnknownStarts() {
        val known = purse(eid = 1, endsAt = end)
        val unknown = purse(eid = 2, endsAt = end + 3 * hour)
        val starts: (Purse) -> Long? = { if (it.eid == 1L) start else null }
        // Before the known event's lead window only the unknown-start purse (ends within 24 h) is live.
        assertEquals(unknown, livePurse(listOf(known, unknown), start - 3 * hour, starts))
        assertEquals(known, livePurse(listOf(known, unknown), start, starts))
    }

    @Test fun emptyListHasNoLivePurse() {
        assertNull(livePurse(emptyList(), start, knownStart))
    }

    @Test fun nextBoundaryWalksTheWindowEdges() {
        val p = listOf(purse())
        assertEquals(start - 2 * hour, nextLiveBoundary(p, start - 5 * hour, knownStart))
        assertEquals(end - hour, nextLiveBoundary(p, start, knownStart))
        assertEquals(end + 1, nextLiveBoundary(p, end - hour, knownStart))
        assertNull(nextLiveBoundary(p, end + 1, knownStart))
    }
}
