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
import com.ravers.app.features.community.groupInviteFromLink
import com.ravers.app.features.community.offline.EXTRA_OFFLINE_GROUP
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
        // Read before handlePayShortcut removes the extra: the Pay shortcut goes straight to Pay, no intro.
        val fromPayShortcut = launchedFromPayShortcut(intent)
        // A recreated activity (rotation, process restore) has already handled its launch intent.
        if (savedInstanceState == null) { handlePayShortcut(intent); handleGroupLink(intent); handleOfflineMessage(intent) }
        setContent {
            RaversTheme {
                // Recreation (rotation, process restore) never replays or restarts the intro. A Pay-shortcut
                // launch still uses up the once-per-process intro, so a later launch doesn't play it either.
                var showIntro by remember {
                    mutableStateOf(savedInstanceState == null && IntroGate.shouldShow() && !fromPayShortcut)
                }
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
        handleGroupLink(intent)
        handleOfflineMessage(intent)
    }

    private fun launchedFromPayShortcut(intent: Intent?): Boolean =
        BuildConfig.WALLET_ENABLED && intent?.getBooleanExtra(EXTRA_OPEN_PAY, false) == true

    /** A `raverse://group/<code>` friends-group invite opens the join screen once the user is in. */
    private fun handleGroupLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val code = groupInviteFromLink(intent.dataString) ?: return
        intent.data = null
        vm.requestJoinGroup(code)
    }

    /** A tapped "new offline message" notification opens that group's chat. */
    private fun handleOfflineMessage(intent: Intent?) {
        val group = intent?.getStringExtra(EXTRA_OFFLINE_GROUP) ?: return
        intent.removeExtra(EXTRA_OFFLINE_GROUP)
        vm.requestOpenGroup(group)
    }

    /** A6: the "Pay · <EVENT>" app shortcut asks to open Pay; RootView does it once the wallet is ready. */
    private fun handlePayShortcut(intent: Intent?) {
        if (intent == null || !launchedFromPayShortcut(intent)) return
        intent.removeExtra(EXTRA_OPEN_PAY)
        vm.requestPay()
    }
}
