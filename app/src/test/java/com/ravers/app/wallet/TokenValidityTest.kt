package com.ravers.app.wallet

import com.ravers.app.core.wallet.TokenLot
import com.ravers.app.features.wallet.expiryGroups
import com.ravers.app.features.wallet.validityLine
import org.junit.Assert.assertEquals
import org.junit.Test

/** Tokens stay valid 1 year after the last load, so the card shows one date for the whole balance. */
class TokenValidityTest {
    private fun lot(id: String, remaining: Long, at: String) = TokenLot(id, remaining, remaining, at)

    @Test fun `lots sharing a day show as one balance`() {
        val groups = expiryGroups(
            listOf(lot("a", 1_400, "2027-11-16T12:00:00Z"), lot("b", 10_000, "2027-11-16T12:00:05Z")),
        )
        assertEquals(1, groups.size)
        assertEquals(11_400L, groups.first().remaining)
        assertEquals("All 11,400 tokens are valid until 16 Nov 2027", validityLine(groups))
    }

    @Test fun `different days list the soonest first`() {
        val groups = expiryGroups(
            listOf(lot("a", 500, "2027-02-14T12:00:00Z"), lot("b", 300, "2027-11-16T12:00:00Z")),
        )
        assertEquals(listOf(500L, 300L), groups.map { it.remaining })
        assertEquals("500 tokens expire 14 Feb 2027", validityLine(groups))
    }
}
