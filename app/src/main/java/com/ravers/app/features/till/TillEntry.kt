package com.ravers.app.features.till

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.ravers.app.BuildConfig
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.theme.Rv

/**
 * Route.Till (placeholder). The real till screens (register, menu grid, scanner, result, refunds,
 * organizer tools) are built on top of TillStore by the UI phase.
 */
@Composable
fun TillEntry() {
    val nav = LocalNavigator.current
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Staff till")
        if (BuildConfig.WALLET_ENABLED && LocalSession.current.flags.showStaffTill) {
            RvEmptyState(symbol = "qrcode", title = "Staff till", message = "Taking token payments is coming soon.")
        }
    }
}
