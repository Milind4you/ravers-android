package com.ravers.app.walletcore

import com.ravers.app.core.wallet.ServerClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerClockTest {
    private val serverMs = 1_793_000_000_000L // a Nov 2026 server time

    @Test fun unsyncedIsNull() {
        val clock = ServerClock(FakeKv(), FakeClockSources())
        assertNull(clock.nowSeconds())
        assertFalse(clock.isSynced)
    }

    @Test fun followsElapsedRealtimeNotTheWallClock() {
        val sources = FakeClockSources(elapsed = 50_000)
        val clock = ServerClock(FakeKv(), sources)
        clock.sync(serverMs)
        assertEquals(serverMs / 1000, clock.nowSeconds())
        // The phone's wall clock is 10 minutes off: irrelevant, it is never read.
        val skewedWall = System.currentTimeMillis() + 10 * 60_000
        assertTrue(skewedWall != 0L)
        sources.elapsed += 90_500
        assertEquals((serverMs + 90_500) / 1000, clock.nowSeconds())
        assertEquals(serverMs + 90_500, clock.nowMs())
    }

    @Test fun rebootInvalidatesTheAnchor() {
        val sources = FakeClockSources(elapsed = 5_000_000, boot = 12)
        val clock = ServerClock(FakeKv(), sources)
        clock.sync(serverMs)
        assertTrue(clock.isSynced)
        sources.boot = 13
        sources.elapsed = 9_000_000 // even if elapsedRealtime happens to be larger
        assertNull(clock.nowSeconds())
        clock.sync(serverMs + 60_000)
        assertEquals((serverMs + 60_000) / 1000, clock.nowSeconds())
    }

    @Test fun rebootWithoutBootCountIsDetectedByElapsedGoingBackwards() {
        val sources = FakeClockSources(elapsed = 5_000_000, boot = null)
        val clock = ServerClock(FakeKv(), sources)
        clock.sync(serverMs)
        sources.elapsed = 4_000
        assertNull(clock.nowSeconds())
    }

    @Test fun progressionIsMonotonic() {
        val sources = FakeClockSources(elapsed = 0)
        val clock = ServerClock(FakeKv(), sources)
        clock.sync(serverMs)
        var last = clock.nowMs()!!
        repeat(100) {
            sources.elapsed += (it * 37L) % 1000
            val now = clock.nowMs()!!
            assertTrue(now >= last)
            last = now
        }
    }

    @Test fun anchorPersistsAcrossInstancesAndPrefixes() {
        val kv = FakeKv()
        val sources = FakeClockSources(elapsed = 1_000)
        ServerClock(kv, sources, prefix = "wallet.clock").sync(serverMs)
        sources.elapsed = 3_000
        assertEquals(serverMs + 2_000, ServerClock(kv, sources, prefix = "wallet.clock").nowMs())
        assertNull(ServerClock(kv, sources, prefix = "till.clock").nowMs())
    }

    @Test fun snapshotRestoreFrozenMonotonicClockInvalidatesTheAnchor() {
        // Emulator snapshot restore: elapsedRealtime resumes where it was, the wall clock moved 5 h.
        val sources = FakeClockSources(elapsed = 1_000_000, boot = 7, wall = 1_793_000_000_000L)
        val clock = ServerClock(FakeKv(), sources)
        clock.sync(serverMs)
        sources.elapsed += 30_000
        sources.wall = sources.wall!! + 5 * 3_600_000L
        assertNull(clock.nowSeconds())
        clock.sync(serverMs + 5 * 3_600_000L)
        assertEquals((serverMs + 5 * 3_600_000L) / 1000, clock.nowSeconds())
    }

    @Test fun wallClockSetWrongBeforeSyncStillWorks() {
        // A phone 10 minutes off: only wall-clock *movement* is compared, never its value.
        val sources = FakeClockSources(elapsed = 1_000_000, boot = 7, wall = 1_793_000_000_000L + 600_000)
        val clock = ServerClock(FakeKv(), sources)
        clock.sync(serverMs)
        sources.elapsed += 60_000
        sources.wall = sources.wall!! + 60_000
        assertEquals((serverMs + 60_000) / 1000, clock.nowSeconds())
    }
}
