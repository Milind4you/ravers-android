package com.ravers.app.walletcore

import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.vault.orVisible
import com.ravers.app.features.vault.visibleVaultTabs
import org.junit.Assert.assertEquals
import org.junit.Test

class VaultTabGatingTest {
    @Test fun segmentOrderPutsPassesFirst() {
        assertEquals(listOf(VaultTab.Passes, VaultTab.Wallet, VaultTab.Holding, VaultTab.Orders), VaultTab.entries.toList())
        assertEquals("Tokens", VaultTab.Wallet.title)
    }

    @Test fun walletSegmentOnlyWhenEnabled() {
        assertEquals(listOf(VaultTab.Passes, VaultTab.Holding, VaultTab.Orders), visibleVaultTabs(false))
        assertEquals(listOf(VaultTab.Passes, VaultTab.Wallet, VaultTab.Holding, VaultTab.Orders), visibleVaultTabs(true))
    }

    @Test fun savedWalletTabFallsBackToPassesWhenDisabled() {
        assertEquals(VaultTab.Passes, VaultTab.Wallet.orVisible(false))
        assertEquals(VaultTab.Wallet, VaultTab.Wallet.orVisible(true))
        assertEquals(VaultTab.Holding, VaultTab.Holding.orVisible(false))
        assertEquals(VaultTab.Passes, VaultTab.Passes.orVisible(false))
    }
}
