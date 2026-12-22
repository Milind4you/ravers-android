package com.ravers.app.features.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalAuth
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.Route
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RvBannerAboveList
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.community.PersonAvatar
import com.ravers.app.features.community.profileReady
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.services.CommunityResult
import com.ravers.app.services.CrewService
import com.ravers.app.services.OpenCrew
import kotlinx.coroutines.launch

private const val NAME_MAX = 60

/** Open crews for one party: join one with a tap, or start your own. Joining opens the crew's chat. */
@Composable
fun CrewsView(partyId: String) {
    val nav = LocalNavigator.current
    val profileVm = LocalProfile.current
    val auth = LocalAuth.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val feed by PartyRepository.events.collectAsState()
    val party = remember(feed, partyId) { feed.firstOrNull { it.id == partyId } }

    var crews by remember { mutableStateOf<List<OpenCrew>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var joining by remember { mutableStateOf<String?>(null) }
    var starting by remember { mutableStateOf(false) }
    var gate by remember { mutableStateOf(false) }
    val ready = auth.userID != null && profileReady(profileVm.profile?.displayName, profileVm.profile?.primaryPhotoPath)
    LaunchedEffect(ready) { if (ready) gate = false }

    LaunchedEffect(partyId, tick) {
        when (val r = CrewService.crews(partyId)) {
            is CommunityResult.Ok -> { crews = r.value; error = null }
            is CommunityResult.Failed -> error = r.message
        }
    }

    fun start() { if (ready) starting = true else gate = true }
    fun join(crew: OpenCrew) {
        if (crew.joined) { nav.push(Route.FriendGroup(crew.id)); return }
        if (!ready) { gate = true; return }
        if (joining != null) return
        joining = crew.id
        scope.launch {
            val r = CrewService.join(crew.id)
            joining = null
            when (r) {
                is CommunityResult.Ok -> { tick++; nav.push(Route.FriendGroup(r.value)) }
                is CommunityResult.Failed -> { tick++; toaster?.show(r.message, RvToastKind.Error) }
            }
        }
    }

    val gutter = Modifier.padding(horizontal = RvSpace.gutter)
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Crews")
        error?.let { RvBannerAboveList(it, onAction = { tick++ }) }
        if (gate) {
            RvBannerAboveList("Add your name and photo to join a crew.", symbol = "person", actionTitle = "Open profile", onAction = { nav.push(Route.EditProfile) })
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 560.dp).fillMaxSize(),
                contentPadding = PaddingValues(top = RvSpace.xs, bottom = RvSpace.xxl),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                val list = crews
                if (!list.isNullOrEmpty()) {
                    item(key = "intro") {
                        Row(gutter, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                            Text(
                                "People going to ${party?.name ?: "this party"} who want company.",
                                style = RvType.labelRegular, color = Rv.TextMuted, modifier = Modifier.weight(1f),
                            )
                            RvButton("Start", ::start, size = RvButtonSize.Small, fillWidth = false, leadingSymbol = "plus")
                        }
                    }
                }
                when {
                    list == null && error == null -> item(key = "skeleton") {
                        Column(gutter, verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
                            repeat(3) { Skeleton(Modifier.fillMaxWidth().height(96.dp), RvRadius.shapeCard) }
                        }
                    }
                    list != null && list.isEmpty() -> item(key = "empty") {
                        RvEmptyState(
                            "person.3",
                            "No crews yet",
                            "Start one for ${party?.name ?: "this party"}. Up to 12 people can join and chat.",
                            actionTitle = "Start a crew",
                            onAction = ::start,
                        )
                    }
                }
                items(list.orEmpty(), key = { it.id }) { crew ->
                    RvCard(Modifier.animateItem().then(gutter).fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                            PersonAvatar(crew.owner.name, crew.owner.avatarPath)
                            Column(Modifier.weight(1f)) {
                                Text(crew.name, style = RvType.bodyStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${crew.owner.name} · ${Fmt.count(crew.members, "person", "people")} of ${crew.maxMembers}",
                                    style = RvType.labelRegular, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val full = !crew.joined && crew.members >= crew.maxMembers
                            RvButton(
                                when { crew.joined -> "Open"; full -> "Full"; else -> "Join" },
                                { join(crew) },
                                variant = RvButtonVariant.Secondary,
                                size = RvButtonSize.Small,
                                fillWidth = false,
                                loading = joining == crew.id,
                                enabled = !full && joining == null,
                            )
                        }
                    }
                }
            }
        }
    }

    if (starting) {
        var name by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf<String?>(null) }
        RvBottomSheet(onDismiss = { if (!busy) starting = false }, title = "Start a crew") {
            Column(Modifier.padding(bottom = RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                RvTextField(
                    name, { name = it.take(NAME_MAX) },
                    label = "Crew name",
                    placeholder = "Front left, all night",
                    helper = "Anyone on RAVERS.IN can find this crew and join.",
                    enabled = !busy,
                )
                problem?.let { RvInlineError(it) }
                RvButton(
                    "Start crew",
                    {
                        busy = true
                        problem = null
                        scope.launch {
                            val r = CrewService.start(partyId, name)
                            busy = false
                            when (r) {
                                is CommunityResult.Ok -> { starting = false; tick++; nav.push(Route.FriendGroup(r.value)) }
                                is CommunityResult.Failed -> problem = r.message
                            }
                        }
                    },
                    enabled = name.isNotBlank(),
                    loading = busy,
                )
            }
        }
    }
}
