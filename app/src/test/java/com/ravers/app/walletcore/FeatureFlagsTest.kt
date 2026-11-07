package com.ravers.app.walletcore

import com.ravers.app.core.config.FeatureFlags
import com.ravers.app.core.config.WalletFlagsSource
import com.ravers.app.core.wallet.StaffAssignment
import com.ravers.app.core.wallet.WalletFlags
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureFlagsTest {
    private val on = WalletFlags(walletEnabled = true, staff = listOf(StaffAssignment(2, "evt-bassment-004", "staff", null)), isAdmin = true)

    @Test fun compileFlagOffMakesNoCallAtAll() = runBlocking {
        var factoryCalls = 0
        var fetches = 0
        val flags = FeatureFlags(compileEnabled = false, source = {
            factoryCalls++
            WalletFlagsSource { fetches++; on }
        })
        flags.refresh()
        flags.refresh()
        assertEquals(0, factoryCalls)
        assertEquals(0, fetches)
        assertFalse(flags.walletEnabled)
        assertTrue(flags.staff.isEmpty())
        assertFalse(flags.isAdmin)
        assertFalse(flags.showStaffTill)
    }

    @Test fun bothFlagsMustBeOn() = runBlocking {
        val flags = FeatureFlags(compileEnabled = true, source = { WalletFlagsSource { on } })
        assertFalse(flags.walletEnabled)
        flags.refresh()
        assertTrue(flags.walletEnabled)
        assertTrue(flags.showStaffTill)
        assertTrue(flags.isAdmin)
        val serverOff = FeatureFlags(compileEnabled = true, source = { WalletFlagsSource { on.copy(walletEnabled = false) } })
        serverOff.refresh()
        assertFalse(serverOff.walletEnabled)
        assertFalse(serverOff.showStaffTill)
        assertEquals(1, serverOff.staff.size)
    }

    @Test fun failuresNeverThrowAndKeepTheLastFlags() = runBlocking {
        var fail = false
        val flags = FeatureFlags(compileEnabled = true, source = {
            WalletFlagsSource { if (fail) throw IllegalStateException("offline") else on }
        })
        flags.refresh()
        fail = true
        flags.refresh()
        assertTrue(flags.walletEnabled)
        assertNotNull(flags.lastError)
        assertTrue(flags.hasLoaded)
    }

    @Test fun savedFlagsShowTheWalletOfflineAndClearOnSignOut() = runBlocking {
        var saved: WalletFlags? = null
        val first = FeatureFlags(compileEnabled = true, source = { WalletFlagsSource { on } }, persist = { saved = it })
        first.refresh()
        assertEquals(on, saved)
        // Cold start with no network: the saved flags keep the wallet visible.
        val offline = FeatureFlags(compileEnabled = true, source = { WalletFlagsSource { throw IllegalStateException("offline") } }, initial = saved)
        assertTrue(offline.walletEnabled)
        offline.refresh()
        assertTrue(offline.walletEnabled)
        first.reset()
        assertEquals(null, saved)
        // Compile flag off ignores anything saved.
        assertFalse(FeatureFlags(compileEnabled = false, initial = on).walletEnabled)
    }
}
