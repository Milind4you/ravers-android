package com.ravers.app.wallet

import com.ravers.app.core.wallet.OpenEvent
import com.ravers.app.features.wallet.liveEvent
import com.ravers.app.features.wallet.nextLiveBoundary
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

class LiveEventTest {
    private val start = Instant.parse("2026-11-07T15:30:00Z") // 21:00 IST
    private val end = start + 7.hours

    private fun event(eid: Long = 1, ref: String = "evt-$eid", starts: Instant = start, ends: Instant = end) =
        OpenEvent(eid, ref, "EVENT $eid", starts.toString(), ends.toString())

    private val held = setOf("evt-1")

    @Test fun `live only for held pass inside window`() {
        val e = event()
        // Window opens at start - 2 h (inclusive).
        assertNull(liveEvent(held, listOf(e), start - 2.hours - 1.milliseconds))
        assertEquals(e, liveEvent(held, listOf(e), start - 2.hours))
        assertEquals(e, liveEvent(held, listOf(e), start))
        // endsAt is exclusive.
        assertEquals(e, liveEvent(held, listOf(e), end - 1.milliseconds))
        assertNull(liveEvent(held, listOf(e), end))
        // Not held: never live.
        assertNull(liveEvent(emptySet(), listOf(e), start))
        assertNull(liveEvent(setOf("evt-other"), listOf(e), start))
    }

    @Test fun unparsableTimesAreIgnored() {
        val bad = OpenEvent(1, "evt-1", "X", "nope", "nope")
        assertNull(liveEvent(held, listOf(bad), start))
    }

    @Test fun severalLivePicksSoonestEnd() {
        val later = event(eid = 1, ends = end + 1.hours)
        val sooner = event(eid = 2, ref = "evt-1", ends = end - 1.hours)
        val notLive = event(eid = 3, ref = "evt-1", starts = start - 10.hours, ends = start - 3.hours)
        assertEquals(sooner, liveEvent(held, listOf(later, notLive, sooner), start))
    }

    @Test fun emptyListHasNoLiveEvent() {
        assertNull(liveEvent(held, emptyList(), start))
    }

    @Test fun nextBoundaryWalksTheWindowEdges() {
        val e = listOf(event())
        assertEquals(start - 2.hours, nextLiveBoundary(held, e, start - 5.hours))
        assertEquals(end, nextLiveBoundary(held, e, start))
        assertNull(nextLiveBoundary(held, e, end))
        assertNull(nextLiveBoundary(emptySet(), e, start - 5.hours))
    }
}
