package com.ravers.app.wallet

import com.ravers.app.features.wallet.OfflineReadiness
import com.ravers.app.features.wallet.tokensEyebrow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The red "Loaded" eyebrow on the Rave Tokens card shows only when the wallet can pay. */
class TokensEyebrowTest {
    private fun readiness(key: Boolean = true, clock: Boolean = true, balance: Long = 500, pending: Long = 0, frozen: Boolean = false) =
        OfflineReadiness(keyRegistered = key, clockSynced = clock, balance = balance, pending = pending, frozen = frozen)

    @Test fun readyWalletShowsLiveLoadedAndSaysTheCardName() {
        val e = tokensEyebrow(readiness().isReady)
        assertEquals("Loaded", e.text)
        assertTrue(e.live)
        assertEquals("Rave Tokens, loaded", e.spoken)
    }

    @Test fun balanceButBlockedShowsTheMutedName() {
        listOf(readiness(key = false), readiness(clock = false), readiness(frozen = true), readiness(pending = 500)).forEach {
            val e = tokensEyebrow(it.isReady)
            assertEquals("Rave Tokens", e.text)
            assertFalse(e.live)
            assertEquals("Rave Tokens", e.spoken)
        }
    }

    @Test fun emptyWalletIsNotLive() {
        assertFalse(tokensEyebrow(readiness(balance = 0).isReady).live)
    }
}
