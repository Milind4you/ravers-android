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

class TokenPayMessagesTest {
    @Test fun `credential results map to messages`() {
        org.junit.Assert.assertNull(com.ravers.app.features.checkout.credentialMessage(com.ravers.app.features.checkout.CredentialResult.Confirmed))
        org.junit.Assert.assertNull(com.ravers.app.features.checkout.credentialMessage(com.ravers.app.features.checkout.CredentialResult.Cancelled))
        assertEquals("Set a screen lock to pay with Rave Tokens.", com.ravers.app.features.checkout.credentialMessage(com.ravers.app.features.checkout.CredentialResult.NoScreenLock))
        assertEquals("Hardware busy", com.ravers.app.features.checkout.credentialMessage(com.ravers.app.features.checkout.CredentialResult.Error("Hardware busy")))
    }

    @Test fun `save failures map network to offline copy`() {
        assertEquals("Connect to pay with Rave Tokens.", com.ravers.app.features.checkout.tokenSaveError(java.io.IOException("x"), "fb"))
        assertEquals(
            "Connect to pay with Rave Tokens.",
            com.ravers.app.features.checkout.tokenSaveError(com.ravers.app.services.CommerceException(com.ravers.app.services.CommerceException.CONNECT_FAILED), "fb"),
        )
        assertEquals("Sold out", com.ravers.app.features.checkout.tokenSaveError(com.ravers.app.services.CommerceException("Sold out"), "fb"))
        assertEquals("fb", com.ravers.app.features.checkout.tokenSaveError(RuntimeException(), "fb"))
    }
}
