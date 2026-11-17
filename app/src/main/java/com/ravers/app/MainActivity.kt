package com.ravers.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import com.ravers.app.app.AppViewModel
import com.ravers.app.app.IntroGate
import com.ravers.app.app.IntroVideo
import com.ravers.app.app.RootView
import com.ravers.app.core.theme.RaversTheme
import com.ravers.app.features.wallet.EXTRA_OPEN_PAY

/**
 * A [FragmentActivity] (still an androidx.activity ComponentActivity underneath, so setContent,
 * viewModels(), enableEdgeToEdge and the splash screen work unchanged) because the wallet's
 * BiometricPrompt needs one (CONTRACT section 6).
 */
class MainActivity : FragmentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // A recreated activity (rotation, process restore) has already handled its launch intent.
        if (savedInstanceState == null) handlePayShortcut(intent)
        setContent {
            RaversTheme {
                // Recreation (rotation, process restore) never replays or restarts the intro.
                var showIntro by remember { mutableStateOf(savedInstanceState == null && IntroGate.shouldShow()) }
                Box(Modifier.fillMaxSize()) {
                    RootView(vm)
                    if (showIntro) IntroVideo(onDone = { showIntro = false })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePayShortcut(intent)
    }

    /** A6: the "Pay · <EVENT>" app shortcut asks to open Pay; RootView does it once the wallet is ready. */
    private fun handlePayShortcut(intent: Intent?) {
        if (!BuildConfig.WALLET_ENABLED || intent == null || !intent.getBooleanExtra(EXTRA_OPEN_PAY, false)) return
        intent.removeExtra(EXTRA_OPEN_PAY)
        vm.requestPay()
    }
}
