package com.ravers.app.wallet

import com.ravers.app.core.components.Kicks
import com.ravers.app.features.wallet.NotReadyReason
import com.ravers.app.features.wallet.WalletMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Payer wallet copy follows the KICKS rules (AUDIT-2 §B): no "tokens", no "top up", no ₹. */
class WalletCopyTest {
    @Test fun reasonsUseKicksCopy() {
        NotReadyReason.entries.forEach { reason ->
            val msg = WalletMessages.forReason(reason)
            assertFalse(msg, msg.contains("token", ignoreCase = true))
            assertFalse(msg, msg.contains("top up", ignoreCase = true))
            assertFalse(msg, msg.contains("₹"))
        }
        assertEquals("Not enough KICKS left for this event.", WalletMessages.forReason(NotReadyReason.InsufficientBalance))
    }

    @Test fun topUpCodeSaysLoad() {
        assertEquals("That load couldn't be completed.", WalletMessages.forCode("TOPUP_INVALID"))
    }

    @Test fun kicksLabels() {
        assertEquals("1,000 KICKS", Kicks.label(1_000))
        assertEquals("1 KICK", Kicks.label(1))
        assertEquals("1,23,456 KICKS", Kicks.label(123_456))
    }
}
