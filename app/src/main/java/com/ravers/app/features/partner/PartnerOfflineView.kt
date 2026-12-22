package com.ravers.app.features.partner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.app.LocalNavigator
import com.ravers.app.core.components.LocalTabBarInset
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvHeaderIconButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvRootTopBar
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.community.OfflineGroupsRow
import com.ravers.app.features.community.offline.rememberOnline
import com.ravers.app.features.community.rememberOfflineGroupCount
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val RETRY_MS = 4_000L

/**
 * Partner with no internet, for someone whose pass is saved on this phone: only Offline Groups opens.
 * The rest comes back by itself when the server answers. Twin of the offline part of iOS PartnerView.
 */
@Composable
fun PartnerOfflineView(goToProfile: () -> Unit = {}) {
    val nav = LocalNavigator.current
    val vault = LocalVault.current
    val scope = rememberCoroutineScope()
    val online by rememberOnline()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // One try is not enough: a request from before the signal came back can still be waiting, and load() skips then.
    LaunchedEffect(online, lifecycle) {
        if (online) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                vault.load()
                delay(RETRY_MS)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize()) {
            RvRootTopBar("Partner", logo = true) {
                RvHeaderIconButton(RvIcons.Profile, "Your profile", onClick = goToProfile)
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter)
                    .padding(top = RvSpace.s, bottom = RvSpace.xxl + LocalTabBarInset.current),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    Text("No Connection Right Now", style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
                    Text(
                        "Your groups still open with no signal. The rest of Partner comes back when you're online.",
                        style = RvType.body, color = Rv.TextMuted,
                    )
                }
                OfflineGroupsRow(rememberOfflineGroupCount(), Modifier) { nav.push(Route.OfflineGroups) }
                RvButton("Try again", { scope.launch { vault.load() } }, variant = RvButtonVariant.Secondary, loading = vault.isLoading)
            }
        }
    }
}
