package com.ravers.app.wallet

import com.ravers.app.core.wallet.OpenEvent
import com.ravers.app.core.wallet.Purse
import com.ravers.app.features.wallet.isLiveWindow
import com.ravers.app.features.wallet.kicksFor
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KicksSurfacesTest {
    private val open = OpenEvent(7, "evt-void-frequency", "VOID FREQUENCY", "2026-11-14T15:30:00Z", "2026-11-14T22:30:00Z")
    private fun purse(balance: Long, status: String = "open", forfeited: Long = 0) =
        Purse(7, "evt-void-frequency", "VOID FREQUENCY", "2026-11-14T22:30:00Z", balance, status, forfeited)

    @Test fun matchesByEventRef() {
        assertNull(kicksFor("evt-other", listOf(purse(100)), listOf(open)))
        val onlyOpen = kicksFor("evt-void-frequency", emptyList(), listOf(open))!!
        assertEquals(7L, onlyOpen.eid)
        assertTrue(onlyOpen.isOpen)
        assertFalse(onlyOpen.canPay)
    }

    @Test fun purseDecidesPayAndClose() {
        assertTrue(kicksFor("evt-void-frequency", listOf(purse(100)), listOf(open))!!.canPay)
        assertFalse(kicksFor("evt-void-frequency", listOf(purse(0)), listOf(open))!!.canPay)
        val closed = kicksFor("evt-void-frequency", listOf(purse(0, "closed", 300)), emptyList())!!
        assertFalse(closed.isOpen)
        assertFalse(closed.canPay)
    }

    @Test fun liveWindowStartsTwoHoursEarly() {
        val start = Instant.parse("2026-11-14T15:30:00Z")
        val end = Instant.parse("2026-11-14T22:30:00Z")
        assertFalse(isLiveWindow(Instant.parse("2026-11-14T13:29:00Z"), start, end))
        assertTrue(isLiveWindow(Instant.parse("2026-11-14T13:30:00Z"), start, end))
        assertTrue(isLiveWindow(Instant.parse("2026-11-14T22:29:00Z"), start, end))
        assertFalse(isLiveWindow(end, start, end))
    }
}
