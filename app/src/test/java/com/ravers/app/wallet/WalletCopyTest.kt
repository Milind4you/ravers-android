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
        assertEquals("Not enough Rave Tokens left for this event.", WalletMessages.forReason(NotReadyReason.InsufficientBalance))
    }

    @Test fun topUpCodeSaysLoad() {
        assertEquals("That load couldn't be completed.", WalletMessages.forCode("TOPUP_INVALID"))
    }

    @Test fun tokenLabels() {
        assertEquals("1,000 TOKENS", RaveTokens.label(1_000))
        assertEquals("1 TOKEN", RaveTokens.label(1))
        assertEquals("1,23,456 TOKENS", RaveTokens.label(123_456))
    }
}
