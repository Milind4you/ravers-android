package com.ravers.app.checkout

import com.ravers.app.features.checkout.TokenOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenOptionTest {
    @Test fun `enabled only when balance covers total`() {
        val short = TokenOption(balance = 600, total = 4999)
        assertFalse(short.enabled)
        assertEquals("You have 600 tokens; this costs 4,999", short.hint)

        val over = TokenOption(balance = 5000, total = 4999)
        assertTrue(over.enabled)
        assertEquals("Pay 4,999 tokens", over.hint)

        val equal = TokenOption(balance = 4999, total = 4999)
        assertTrue(equal.enabled)
        assertEquals("Pay 4,999 tokens", equal.hint)
    }
}
