package com.ravers.app.features.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.ravers.app.BuildConfig
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.theme.Rv

/*
 * Wallet entry points (placeholders). The real screens (WalletView, top-up sheet, pay flow) are
 * built on top of WalletStore by the UI phase; these only exist so the flag-gated routes compile
 * and render something harmless.
 */

/** True only when the compile flag AND the server flag are on. Never touches flags otherwise. */
@Composable
internal fun walletVisible(): Boolean = BuildConfig.WALLET_ENABLED && LocalSession.current.flags.walletEnabled

/** The Vault "WALLET" segment body. */
@Composable
fun WalletVaultSection(modifier: Modifier = Modifier) {
    if (!walletVisible()) return
    RvEmptyState(
        symbol = "creditcard",
        title = "Wallet",
        message = "Event tokens are coming soon.",
        modifier = modifier.fillMaxWidth(),
    )
}

/** Route.WalletPay(eid): the pay flow for one event. */
@Composable
fun WalletPayEntry(eid: Long) {
    val nav = LocalNavigator.current
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Pay")
        if (walletVisible()) {
            RvEmptyState(symbol = "qrcode", title = "Pay with tokens", message = "Paying at event #$eid is coming soon.")
        }
    }
}
