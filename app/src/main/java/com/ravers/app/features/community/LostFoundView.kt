package com.ravers.app.features.community

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalAuth
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.Route
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvBannerAboveList
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvTag
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.model.CommunityPost
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.services.CommunityResult
import com.ravers.app.services.LostKind
import com.ravers.app.services.MarketService
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import java.util.UUID

private const val GATE_LOST = "Add your name and photo to post."
private const val BODY_MAX = 1000

/** Posts matching [filter] (null shows both kinds). */
internal fun lostFoundShown(posts: List<CommunityPost>, filter: LostKind?): List<CommunityPost> =
    if (filter == null) posts else posts.filter { it.kind == filter.wire }

/**
 * Lost & Found around a party's city: things people lost or found at parties, newest first, with
 * All / Lost / Found chips. Posts are tied to this party, so iOS and Android users see the same board.
 */
@Composable
fun LostFoundView(partyId: String) {
    val nav = LocalNavigator.current
    val profileVm = LocalProfile.current
    val auth = LocalAuth.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()

    val feed by PartyRepository.events.collectAsState()
    val party = remember(feed, partyId) { feed.firstOrNull { it.id == partyId } }

    var posts by remember { mutableStateOf<List<CommunityPost>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var filter by remember { mutableStateOf<LostKind?>(null) }
    var composing by remember { mutableStateOf(false) }
    var gate by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }

    val ready = auth.userID != null && profileReady(profileVm.profile?.displayName, profileVm.profile?.primaryPhotoPath)
    LaunchedEffect(ready) { if (ready) gate = false }

    val city = party?.city
    LaunchedEffect(city, tick) {
        if (city == null) return@LaunchedEffect
        when (val r = MarketService.lostFound(city)) {
            is CommunityResult.Ok -> { posts = r.value; error = null }
            is CommunityResult.Failed -> error = r.message
        }
    }

    val now = remember(posts) { Clock.System.now() }
    val shown = remember(posts, filter) { lostFoundShown(posts.orEmpty(), filter) }
    val gutter = Modifier.padding(horizontal = RvSpace.gutter)

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Lost & Found")
        error?.let { RvBannerAboveList(it, onAction = { tick++ }) }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 560.dp).fillMaxSize(),
                contentPadding = PaddingValues(top = RvSpace.xs, bottom = RvSpace.xxl),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                item(key = "intro", contentType = "intro") {
                    Row(gutter, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                        Text(
                            "Lost something at a party${city?.let { " in $it" } ?: ""}? Or found it?",
                            style = RvType.labelRegular,
                            color = Rv.TextMuted,
                            modifier = Modifier.weight(1f),
                        )
                        RvButton(
                            "Post",
                            onClick = { if (!ready) gate = true else composing = true },
                            size = RvButtonSize.Small,
                            fillWidth = false,
                            leadingSymbol = "plus",
                        )
                    }
                }
                if (gate) {
                    item(key = "gate", contentType = "banner") {
                        RvBanner(GATE_LOST, gutter, symbol = "person", actionTitle = "Open profile", onAction = { nav.push(Route.EditProfile) })
                    }
                }
                item(key = "filters", contentType = "filters") {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap),
                    ) {
                        SelectChip("All", filter == null, role = Role.RadioButton) { filter = null }
                        LostKind.entries.forEach { k ->
                            SelectChip(k.label, filter == k, role = Role.RadioButton) { filter = k }
                        }
                    }
                }
                when {
                    posts == null && error == null -> item(key = "skeleton", contentType = "skeleton") {
                        Column(gutter, verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
                            repeat(3) { Skeleton(Modifier.fillMaxWidth().height(96.dp), RvRadius.shapeCard) }
                        }
                    }
                    posts != null && shown.isEmpty() -> item(key = "empty", contentType = "text") {
                        Text(
                            when (filter) {
                                LostKind.Lost -> "Nothing reported lost."
                                LostKind.Found -> "Nothing reported found."
                                null -> "Nothing here yet. Post if you lost or found something."
                            },
                            style = RvType.labelRegular,
                            color = Rv.TextMuted,
                            modifier = gutter,
                        )
                    }
                }
                items(shown, key = { it.id }, contentType = { "post" }) { post ->
                    RvCard(Modifier.animateItem().then(gutter).fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                            PersonAvatar(post.author.name, post.author.avatarPath, size = 32.dp)
                            Column(Modifier.weight(1f)) {
                                Text(if (post.isMine) "You" else post.author.name, style = RvType.labelStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOfNotNull(relativeTime(post.createdAt, now), post.partyName).joinToString(" · "),
                                    style = RvType.caption,
                                    color = Rv.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            LostKind.fromWire(post.kind)?.let { RvTag(it.label, dot = it == LostKind.Lost) }
                        }
                        Text(post.body, style = RvType.body, color = Rv.Text, modifier = Modifier.padding(top = RvSpace.s))
                        if (post.isMine) {
                            RvButton(
                                "Delete",
                                {
                                    deleting = post.id
                                    scope.launch {
                                        val r = MarketService.deletePost(post.id)
                                        deleting = null
                                        if (r is CommunityResult.Failed) toaster?.show(r.message, RvToastKind.Error) else tick++
                                    }
                                },
                                Modifier.padding(top = RvSpace.s),
                                variant = RvButtonVariant.Ghost,
                                size = RvButtonSize.Small,
                                fillWidth = false,
                                loading = deleting == post.id,
                                enabled = deleting == null,
                            )
                        }
                    }
                }
            }
        }
    }

    if (composing) {
        LostFoundSheet(
            onDismiss = { composing = false },
            onSubmit = { kind, body, done ->
                scope.launch {
                    val r = MarketService.postLostFound(UUID.randomUUID().toString(), partyId, kind, body)
                    done((r as? CommunityResult.Failed)?.message)
                    if (r is CommunityResult.Ok) {
                        composing = false
                        toaster?.show("Posted.")
                        tick++
                    }
                }
            },
        )
    }
}

@Composable
private fun LostFoundSheet(
    onDismiss: () -> Unit,
    onSubmit: (kind: LostKind, body: String, done: (String?) -> Unit) -> Unit,
) {
    var kind by remember { mutableStateOf(LostKind.Lost) }
    var body by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var serverError by remember { mutableStateOf<String?>(null) }

    RvBottomSheet(onDismiss = { if (!busy) onDismiss() }, title = "Lost or found") {
        Column(Modifier.padding(bottom = RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap)) {
                LostKind.entries.forEach { k ->
                    SelectChip(if (k == LostKind.Lost) "I lost something" else "I found something", kind == k, role = Role.RadioButton) { kind = k }
                }
            }
            RvTextField(
                value = body,
                onValueChange = { body = it.take(BODY_MAX) },
                label = "What and where",
                placeholder = if (kind == LostKind.Lost) "Black wallet, near the main bar, around 2 AM" else "Found a phone by the coat check",
                helper = "Don't post card numbers or ID details.",
                singleLine = false,
                minLines = 3,
                maxLines = 6,
                enabled = !busy,
            )
            serverError?.let { RvInlineError(it) }
            RvButton(
                "Post",
                onClick = {
                    serverError = null
                    busy = true
                    onSubmit(kind, body) { err ->
                        busy = false
                        serverError = err
                    }
                },
                enabled = body.isNotBlank(),
                loading = busy,
            )
        }
    }
}
