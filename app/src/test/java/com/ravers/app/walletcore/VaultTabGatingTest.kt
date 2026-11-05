package com.ravers.app.walletcore

import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.vault.orVisible
import com.ravers.app.features.vault.visibleVaultTabs
import org.junit.Assert.assertEquals
import org.junit.Test

class VaultTabGatingTest {
    @Test fun walletSegmentOnlyWhenEnabled() {
        assertEquals(listOf(VaultTab.Holding, VaultTab.Passes, VaultTab.Orders), visibleVaultTabs(false))
        assertEquals(VaultTab.entries.toList(), visibleVaultTabs(true))
        // Segment indices of the existing tabs are unchanged with the flag off.
        visibleVaultTabs(false).forEachIndexed { i, tab -> assertEquals(tab.ordinal, i) }
    }

    @Test fun savedWalletTabFallsBackWhenDisabled() {
        assertEquals(VaultTab.Holding, VaultTab.Wallet.orVisible(false))
        assertEquals(VaultTab.Wallet, VaultTab.Wallet.orVisible(true))
        assertEquals(VaultTab.Passes, VaultTab.Passes.orVisible(false))
    }
}
