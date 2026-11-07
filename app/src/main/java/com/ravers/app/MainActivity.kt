package com.ravers.app

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import com.ravers.app.app.AppViewModel
import com.ravers.app.app.RootView
import com.ravers.app.core.theme.RaversTheme
import com.ravers.app.features.auth.AuthViewModel
import com.ravers.app.features.wallet.EXTRA_PAY_EID

/**
 * A [FragmentActivity] (still an androidx.activity ComponentActivity underneath, so setContent,
 * viewModels(), enableEdgeToEdge and the splash screen work unchanged) because the wallet's
 * BiometricPrompt needs one (CONTRACT section 6).
 */
class MainActivity : FragmentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        // Hold the splash while the stored session is restored (at most ~1.2 s),
        // so a signed-in raver goes straight from the mark to their Home tab.
        val started = SystemClock.uptimeMillis()
        splash.setKeepOnScreenCondition {
            vm.auth.step == AuthViewModel.Step.Launching && SystemClock.uptimeMillis() - started < 1200
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // A recreated activity (rotation, process restore) has already handled its launch intent.
        if (savedInstanceState == null) handlePayShortcut(intent)
        setContent {
            RaversTheme { RootView(vm) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePayShortcut(intent)
    }

    /** A6: the "Pay · <EVENT>" app shortcut carries the wallet event id; RootView opens Pay once ready. */
    private fun handlePayShortcut(intent: Intent?) {
        if (!BuildConfig.WALLET_ENABLED || intent == null || !intent.hasExtra(EXTRA_PAY_EID)) return
        val eid = intent.getLongExtra(EXTRA_PAY_EID, -1L)
        intent.removeExtra(EXTRA_PAY_EID)
        if (eid >= 0) vm.requestPay(eid)
    }
}
