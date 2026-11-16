package com.ravers.app.wallet

import com.ravers.app.core.wallet.OpenEvent
import com.ravers.app.core.wallet.TokenLot
import com.ravers.app.core.wallet.WalletSnapshot
import com.ravers.app.features.wallet.isLiveWindow
import com.ravers.app.features.wallet.kicksFor
import com.ravers.app.features.wallet.pillTokens
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenSurfacesTest {
    private val open = OpenEvent(7, "evt-void-frequency", "VOID FREQUENCY", "2026-11-14T15:30:00Z", "2026-11-14T22:30:00Z")

    @Test fun `balance pill sums universal balance`() {
        assertEquals(0L, pillTokens(null))
        val w = WalletSnapshot(
            balance = 1_300,
            lots = listOf(
                TokenLot("a", 500, 500, "2027-02-14T00:00:00Z"),
                TokenLot("b", 1_000, 800, "2027-03-01T00:00:00Z"),
            ),
        )
        assertEquals(1_300L, pillTokens(w))
    }

    @Test fun matchesByEventRef() {
        assertNull(kicksFor("evt-other", 100, true, listOf(open)))
        val k = kicksFor("evt-void-frequency", 0, true, listOf(open))!!
        assertTrue(k.holdsPass)
        assertFalse(k.canPay)
    }

    @Test fun balanceDecidesPay() {
        assertTrue(kicksFor("evt-void-frequency", 100, true, listOf(open))!!.canPay)
        assertFalse(kicksFor("evt-void-frequency", 0, true, listOf(open))!!.canPay)
        assertFalse(kicksFor("evt-void-frequency", 100, false, listOf(open))!!.holdsPass)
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
