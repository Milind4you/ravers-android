package com.ravers.app.features.community.offline

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.Route
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvListRow
import com.ravers.app.core.components.RvMenuCard
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvSwitchRow
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant

/** Offline chat settings: the switch, battery help, groups that work offline, limits and my phones. Twin of iOS OfflineChatView. */
@Composable
fun OfflineChatView() {
    val context = LocalContext.current
    val nav = LocalNavigator.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val control = remember { OfflineChatControl.get(context) }
    val offline = remember { OfflineGroupRepository.get(context) }
    val keepOn by control.keepOn.collectAsState()
    val removed by offline.removed.collectAsState()
    val ready by offline.ready.collectAsState()
    val online by rememberOnline()
    var unrestricted by remember { mutableStateOf(control.batteryUnrestricted()) }
    var denied by remember { mutableStateOf(false) }
    var phones by remember { mutableStateOf<List<OfflineDevice>?>(null) }
    var removing by remember { mutableStateOf<OfflineDevice?>(null) }
    var busy by remember { mutableStateOf(false) }
    val groups = remember(ready) { offline.known().filter { offline.canChatOffline(it.id) } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        denied = !BluetoothAccess.granted(context)
        if (!denied) control.setKeepOn(true)
    }

    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { unrestricted = control.batteryUnrestricted() } }
    LaunchedEffect(online, removed) { if (online) phones = offline.devices() ?: phones }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Offline chat")
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = RvSpace.gutter).padding(top = RvSpace.s, bottom = RvSpace.xxl).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(RvSpace.m),
            ) {
                Text(
                    "When there is no internet, your group chats go from phone to phone over Bluetooth.",
                    style = RvType.body, color = Rv.TextMuted,
                )
                if (removed) RvBanner(OfflineCopy.REMOVED)
                RvMenuCard {
                    RvSwitchRow(
                        OfflineCopy.SWITCH,
                        checked = keepOn,
                        onCheckedChange = { on ->
                            when {
                                !on -> control.setKeepOn(false)
                                // Asks again for notifications too, so the user sees that it is running.
                                BluetoothAccess.missing(context).isNotEmpty() && !denied -> ask.launch(BluetoothAccess.toAsk)
                                BluetoothAccess.granted(context) -> control.setKeepOn(true)
                                else -> ask.launch(BluetoothAccess.toAsk)
                            }
                        },
                        subtitle = "Works in the background or with the screen off, for up to 12 hours. A notification shows while it is on.",
                        enabled = !removed,
                    )
                }
                if (denied) RvBanner(OfflineCopy.ALLOW, actionTitle = "Settings", onAction = { control.openAppSettings(context) })
                if (keepOn && !ready && !removed) RvBanner("Open RAVERS once with internet so your groups are ready offline.", symbol = "info.circle")
                if (!unrestricted) {
                    RvBanner(
                        "Your phone may stop RAVERS to save battery. Tap Open and set background usage to Unrestricted.",
                        actionTitle = "Open", onAction = { control.openBatterySettings(context) },
                    )
                }

                if (groups.isNotEmpty()) {
                    RvSectionHeader("Ready offline")
                    RvMenuCard {
                        groups.forEachIndexed { i, g ->
                            RvListRow(g.name, symbol = "person.3", showDivider = i < groups.lastIndex, onClick = {
                                nav.push(if (g.kind == "squad") Route.FriendGroup(g.id) else Route.GroupChat(g.id, g.name, g.kind))
                            })
                        }
                    }
                }

                RvSectionHeader("Limits")
                Text(OfflineCopy.LIMITS, style = RvType.body, color = Rv.TextMuted)

                RvSectionHeader("My phones")
                val mine = phones
                when {
                    mine == null -> Text(
                        if (online) "Loading your phones" else "Connect to the internet to see your phones.",
                        style = RvType.body, color = Rv.TextMuted,
                    )
                    mine.isEmpty() -> Text("No phones yet. Join a group to set this one up.", style = RvType.body, color = Rv.TextMuted)
                    else -> RvMenuCard {
                        mine.forEachIndexed { i, d ->
                            val here = d.publicKey == offline.myPublicKey
                            RvListRow(
                                d.name ?: "Phone",
                                subtitle = if (here) "This phone" else lastUsed(d.lastSeenAt),
                                symbol = "iphone",
                                showChevron = false,
                                showDivider = i < mine.lastIndex,
                                trailing = if (here) null else { { TextAction("Remove", { removing = d }) } },
                            )
                        }
                    }
                }
                Text("Up to 5 phones. Remove one you have lost.", style = RvType.caption, color = Rv.TextDim)
            }
        }
    }

    removing?.let { d ->
        RvConfirmDialog(
            title = OfflineCopy.REMOVE_TITLE,
            message = OfflineCopy.REMOVE_BODY,
            confirmTitle = "Remove",
            loading = busy,
            onDismiss = { if (!busy) removing = null },
            onConfirm = {
                busy = true
                scope.launch {
                    val ok = offline.removeDevice(d.publicKey)
                    phones = offline.devices() ?: phones
                    busy = false
                    removing = null
                    if (!ok) toaster?.show("Couldn't remove that phone. Check your internet and try again.", RvToastKind.Error)
                }
            },
        )
    }
}

private fun lastUsed(at: String?): String? =
    at?.let { runCatching { "Last used ${Fmt.date(Instant.parse(it))}" }.getOrNull() }
