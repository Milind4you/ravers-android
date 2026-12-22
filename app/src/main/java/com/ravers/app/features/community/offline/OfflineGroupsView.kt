package com.ravers.app.features.community.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.app.LocalAuth
import com.ravers.app.app.LocalCommunity
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.Route
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvListRow
import com.ravers.app.core.components.RvMenuCard
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvTag
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.model.GroupSummary
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.community.GROUP_NAME_MAX
import com.ravers.app.features.community.profileReady
import com.ravers.app.services.CommunityResult
import kotlinx.coroutines.launch

/** One row of "Your groups". */
internal data class OfflineGroupLine(val id: String, val name: String, val detail: String?)

/** The server's list once it has answered, else the groups this phone remembers, so they open with no internet. */
internal fun offlineGroupLines(server: List<GroupSummary>?, saved: List<OfflineGroupRef>): List<OfflineGroupLine> =
    server?.map { g ->
        OfflineGroupLine(g.id, g.name, g.lastMessage ?: listOfNotNull(Fmt.count(g.members, "person", "people"), g.partyName).joinToString(" · "))
    } ?: saved.filter { it.kind == "squad" }.map { OfflineGroupLine(it.id, it.name, null) }

/** Offline Groups: my friends groups, making one, joining one, and how it works. Twin of iOS SquadsHomeView. */
@Composable
fun OfflineGroupsView() {
    val context = LocalContext.current
    val nav = LocalNavigator.current
    val store = LocalCommunity.current
    val auth = LocalAuth.current
    val profile = LocalProfile.current.profile
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val offline = remember { OfflineGroupRepository.get(context) }
    val offlineReady by offline.ready.collectAsState()
    val online by rememberOnline()
    var creating by rememberSaveable { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val saved = remember(offlineReady, store.friendGroups) { offline.known() }
    val lines = offlineGroupLines(store.friendGroups, saved)
    val profileDone = auth.userID != null && profileReady(profile?.displayName, profile?.primaryPhotoPath)

    // Again on every return, so a chat you just left shows its last message. The keys come along for offline use.
    LaunchedEffect(online) {
        if (online) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            problem = store.loadFriendGroups()
            offline.sync()
        }
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Offline Groups") { RvTag("Beta", Modifier.padding(end = RvSpace.m)) }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = RvSpace.gutter).padding(top = RvSpace.s, bottom = RvSpace.xxl).navigationBarsPadding(),
            ) {
                Hero()
                RvButton("Create a group", { creating = true }, Modifier.padding(top = RvSpace.xl), leadingSymbol = "plus")
                RvButton("Join with a code", { nav.push(Route.JoinGroup(null)) }, Modifier.padding(top = RvSpace.s), RvButtonVariant.Secondary)

                RvSectionHeader("Your groups")
                if (lines.isEmpty()) {
                    Text(
                        when {
                            problem != null && online -> problem.orEmpty()
                            store.friendGroups == null && online -> "Loading your groups"
                            store.friendGroups == null -> "Connect to the internet once to load your groups."
                            else -> "No groups yet. Make one and share the code with your crew before you go."
                        },
                        style = RvType.body, color = Rv.TextMuted,
                    )
                } else {
                    RvMenuCard {
                        lines.forEachIndexed { i, g ->
                            RvListRow(
                                g.name, subtitle = g.detail, symbol = "person.3", showDivider = i < lines.lastIndex,
                                onClick = { nav.push(Route.FriendGroup(g.id)) },
                            )
                        }
                    }
                }

                RvSectionHeader("How it works")
                RvCard(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                        Step(1, "Make a group and share its code with your crew while you still have signal. Friends on iPhone or Android can join.")
                        Step(2, "Chat, send photos, stickers and your location. Online or off, it's the same chat.")
                        Step(3, "No signal? Messages hop phone to phone over Bluetooth between members nearby, and go online the moment someone gets internet.")
                    }
                }

                RvMenuCard(Modifier.padding(top = RvSpace.xl)) {
                    RvListRow(
                        "Offline chat settings", subtitle = "Keep it on in the background, battery and your phones",
                        symbol = "gearshape", showDivider = false, onClick = { nav.push(Route.OfflineChat) },
                    )
                }
            }
        }
    }

    if (creating) CreateSheet(
        ready = profileDone,
        onOpenProfile = { creating = false; nav.push(Route.EditProfile) },
        onDismiss = { creating = false },
        create = { name ->
            when (val r = store.createGroup(name)) {
                is CommunityResult.Ok -> { creating = false; nav.push(Route.FriendGroup(r.value.id)); null }
                is CommunityResult.Failed -> r.message
            }
        },
    )
}

@Composable
private fun Hero() {
    Box(Modifier.fillMaxWidth().clip(RvRadius.shapeCard).semantics(mergeDescendants = true) {}, contentAlignment = Alignment.BottomStart) {
        RvImage("party-2", Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.6f)))
        Column(Modifier.heightIn(min = 220.dp).padding(RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.s, Alignment.Bottom)) {
            Text("NO SIGNAL? NO PROBLEM", style = RvType.eyebrow, color = Rv.RedText)
            Text("Your crew,\neven offline", style = RvType.displayL, color = Rv.Text)
            Text("Works over Bluetooth, with no internet", style = RvType.labelRegular, color = Rv.Text)
        }
    }
}

@Composable
private fun Step(n: Int, text: String) {
    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Box(Modifier.size(28.dp).border(1.dp, Rv.Hairline14, CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", style = RvType.caption, color = Rv.Text)
        }
        Text(text, style = RvType.body, color = Rv.Text, modifier = Modifier.weight(1f))
    }
}

/** Name the group. [create] makes it and opens it, or answers with a plain-words problem. */
@Composable
private fun CreateSheet(ready: Boolean, onOpenProfile: () -> Unit, onDismiss: () -> Unit, create: suspend (String) -> String?) {
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    RvBottomSheet(onDismiss = { if (!busy) onDismiss() }, title = "Create a group") {
        Column(Modifier.padding(bottom = RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            if (!ready) RvBanner("Add your name and photo to create a group.", symbol = "person", actionTitle = "Open profile", onAction = onOpenProfile)
            RvTextField(
                name, { name = it.take(GROUP_NAME_MAX) },
                label = "Group name", placeholder = "Front left speaker", enabled = !busy,
            )
            problem?.let { RvInlineError(it) }
            RvButton(
                "Create group",
                {
                    busy = true
                    problem = null
                    scope.launch {
                        problem = create(name)
                        busy = false
                    }
                },
                enabled = ready && name.isNotBlank(),
                loading = busy,
            )
        }
    }
}
