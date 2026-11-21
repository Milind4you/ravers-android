package com.ravers.app.wallet

import com.ravers.app.core.components.RaveTokens
import com.ravers.app.features.wallet.NotReadyReason
import com.ravers.app.features.wallet.WalletMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Payer wallet copy follows the Rave Tokens rules (AUDIT-2 §B): says "Rave Tokens", never "top up" or ₹. */
class WalletCopyTest {
    @Test fun reasonsUseRaveTokensCopy() {
        NotReadyReason.entries.forEach { reason ->
            val msg = WalletMessages.forReason(reason)
            assertFalse(msg, msg.contains("top up", ignoreCase = true))
            assertFalse(msg, msg.contains("₹"))
        }
        assertEquals("Not enough Rave Tokens.", WalletMessages.forReason(NotReadyReason.InsufficientBalance))
    }

    @Test fun spendCodes() {
        assertEquals("Not enough Rave Tokens.", WalletMessages.forCode("INSUFFICIENT_FUNDS"))
        assertEquals("Not enough Rave Tokens.", WalletMessages.forCode("INSUFFICIENT_BALANCE"))
        assertEquals("Prices changed. Refresh and try again.", WalletMessages.forCode("PRICE_MISMATCH"))
    }

    @Test fun topUpCodeSaysLoad() {
        assertEquals("That load couldn't be completed.", WalletMessages.forCode("TOPUP_INVALID"))
    }

    @Test fun tokenLabels() {
        assertEquals("1,000 TOKENS", RaveTokens.label(1_000))
        assertEquals("1 TOKEN", RaveTokens.label(1))
        assertEquals("1,23,456 TOKENS", RaveTokens.label(123_456))
    }

    @Test fun `expiry note is 1 year from the last load`() {
        assertEquals("Your Rave Tokens stay valid for 1 year after your last load.", RaveTokens.EXPIRY_NOTE)
        listOf(RaveTokens.EXPIRY_NOTE, RaveTokens.RATE_NOTE, RaveTokens.LOAD_NOTICE, RaveTokens.INTRO_SPEND_COPY).forEach {
            assertFalse(it, it.contains("set ends", ignoreCase = true))
            assertFalse(it, it.contains("when the set", ignoreCase = true))
        }
        assertEquals(
            "Rave Tokens can be used at any RAVERS.IN party and in the store. They stay valid for 1 year after your last load and are not refundable.",
            RaveTokens.LOAD_NOTICE,
        )
    }
}
