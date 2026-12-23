package com.ravers.app.features.community

import com.ravers.app.features.onboarding.tourSpot
import com.ravers.app.features.onboarding.TourSpot
import com.ravers.app.features.onboarding.LocalTour
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import android.content.Intent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalAuth
import com.ravers.app.app.LocalCommunity
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.ContextLine
import com.ravers.app.core.components.LocalTabBarInset
import com.ravers.app.core.components.RvContextLine
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvBannerAboveList
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvIconButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvListRow
import com.ravers.app.core.components.RvSpinner
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvFeatureRow
import com.ravers.app.core.components.RvFeatureTag
import com.ravers.app.core.components.RvPromiseCard
import com.ravers.app.core.components.RvTag
import com.ravers.app.core.components.rvEntrance
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvShareCard
import com.ravers.app.core.components.RvSignOff
import com.ravers.app.core.components.ShareCopy
import com.ravers.app.core.components.SignOffCopy
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.CommunityPost
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.RideKind
import com.ravers.app.core.model.Topic
import com.ravers.app.core.model.place
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.community.offline.OfflineGroupRepository
import com.ravers.app.features.community.offline.rememberOnline
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.features.profile.monogram
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.services.CommunityResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

private const val GATE_POST = "Add your name and photo to post."
private const val GATE_GROUP = "Add your name and photo to create a group."

/**
 * The Community tab of Partner: a promise card holding the party picker, then Rides, the
 * friends group and the board. The store holds the state for one party at a time; this
 * screen only picks the party and draws what the store has. Sits in Partner's column, so a
 * problem can be shown above the list; [modifier] is the list's.
 */
@Composable
fun ColumnScope.CommunityView(modifier: Modifier = Modifier) {
    val store = LocalCommunity.current
    val nav = LocalNavigator.current
    val vault = LocalVault.current
    val profileVm = LocalProfile.current
    val auth = LocalAuth.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val barInset = LocalTabBarInset.current

    val feed by PartyRepository.events.collectAsState()
    val tickets = vault.tickets
    val held = remember(tickets) { tickets.filter { it.isActive }.mapTo(HashSet()) { it.event.id } }
    val now = remember(feed) { Clock.System.now() }
    val choices = remember(feed, held, now) { partyChoices(feed, held, now) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val party = choices.firstOrNull { it.id == chosen } ?: defaultParty(feed, held, now)

    // Loads when the screen opens and whenever another party is picked. The store drops late answers for a party
    // that is no longer on screen.
    LaunchedEffect(party?.id) { party?.let { store.load(it.id) } }

    // The signal came back: load again by itself. A few tries, since the first can still go out on the dead connection.
    val online by rememberOnline()
    var lostSignal by remember { mutableStateOf(false) }
    LaunchedEffect(online) {
        if (!online) { lostSignal = true; return@LaunchedEffect }
        if (!lostSignal) return@LaunchedEffect
        for (attempt in 1..3) {
            store.refresh()
            if (store.error == null) break
            delay(4_000)
        }
        lostSignal = false
    }

    val signedIn = auth.userID != null
    val ready = signedIn && profileReady(profileVm.profile?.displayName, profileVm.profile?.primaryPhotoPath)
    var gate by remember { mutableStateOf<String?>(null) }
    if (ready && gate != null) gate = null

    val appContext = LocalContext.current
    var picker by remember { mutableStateOf(false) }
    var composing by remember { mutableStateOf(false) }
    var groupSheet by remember { mutableStateOf(false) }
    var composeError by remember { mutableStateOf<String?>(null) }
    var groupSheetError by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<CommunityPost?>(null) }
    var reportFor by remember { mutableStateOf<CommunityPost?>(null) }
    var deleteFor by remember { mutableStateOf<CommunityPost?>(null) }

    val posts = remember(store.posts, store.topic) { visiblePosts(store.posts, store.topic) }
    val clock = remember(store.posts) { Clock.System.now() }
    val counts = remember(store.rides, store.posts) { tileCounts(store.rides, Clock.System.now()) }
    val groupCount = rememberOfflineGroupCount()
    LaunchedEffect(auth.userID) { if (auth.userID != null) store.loadFriendGroups() }
    var loadingMore by remember { mutableStateOf(false) }
    val gutter = Modifier.padding(horizontal = RvSpace.gutter)
    val compose: () -> Unit = { if (!ready) gate = GATE_POST else composing = true }

    // The first blocks rise in once, staggered, when Community first shows. Rows the list composes
    // again later (scrolling back up) read [entered] as true and appear in place.
    var entered by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }

    val share = {
        val text = crewShareText(party?.name, store.squad?.inviteCode, ShareCopy.message)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching { appContext.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        Unit
    }

    store.error?.let { RvBannerAboveList(it, onAction = { scope.launch { store.refresh() } }) }
    // No list spacing: each item sets its own top gap, and the section head brings its own
    // (about 32 above, 16 below). The sign-off adds its 48 bottom gap above the bar's inset.
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(top = RvSpace.xs, bottom = barInset),
    ) {
        item(key = "promise", contentType = "promise") {
            val play = remember { !entered }
            CommunityPromise(
                party = party,
                held = party != null && party.id in held,
                play = play,
                modifier = gutter,
                onChoose = { picker = true },
            )
        }
        item(key = "offline", contentType = "offline") {
            val play = remember { !entered }
            val tour = LocalTour.current
            OfflineGroupsRow(groupCount, gutter.padding(top = RvSpace.m).rvEntrance(1, play).tourSpot(TourSpot.Offline)) {
                nav.push(Route.OfflineGroups)
                tour?.pressed(TourSpot.Offline)
            }
        }
        if (party != null) {
            item(key = "features", contentType = "features") {
                val play = remember { !entered }
                CommunityFeatureGrid(
                    modifier = gutter.padding(top = RvSpace.m).rvEntrance(2, play),
                    onTickets = { nav.push(Route.CommunityTickets(party.id)) },
                    onCarpools = { nav.push(Route.CommunityRides(party.id, RideKind.Carpool)) },
                    onLostFound = { nav.push(Route.CommunityLostFound(party.id)) },
                )
            }
            item(key = "header", contentType = "header") {
                RvSectionHeader(
                    "The board",
                    gutter,
                    actionLabel = "Post",
                    onAction = compose,
                    actionButton = true,
                )
            }
            gate?.let { message ->
                item(key = "gate", contentType = "banner") {
                    RvBanner(
                        message,
                        gutter.padding(bottom = RvSpace.m),
                        symbol = "person",
                        actionTitle = "Open profile",
                        onAction = { nav.push(Route.EditProfile) },
                    )
                }
            }
            item(key = "topics", contentType = "topics") {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap),
                ) {
                    SelectChip("All", store.topic == null, role = Role.RadioButton) { store.selectTopic(null) }
                    Topic.chips.forEach { t ->
                        SelectChip(t.label, store.topic == t, role = Role.RadioButton) { store.selectTopic(t) }
                    }
                }
            }
            when {
                posts.isEmpty() && store.loading -> item(key = "skeleton", contentType = "skeleton") {
                    Column(gutter.padding(top = RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                        repeat(3) { Skeleton(Modifier.fillMaxWidth().height(112.dp), RvRadius.shapeCard) }
                    }
                }
                posts.isEmpty() && store.error == null -> item(key = "empty", contentType = "empty") {
                    val topic = store.topic
                    RvEmptyState(
                        "bubble.left.and.bubble.right",
                        "Start the chat for this party",
                        if (topic == null) {
                            "Ask about the venue, pricing or meeting up. Everyone going to ${party.name} can see it."
                        } else {
                            "No posts in ${topic.label} yet. Ask the first question."
                        },
                        actionTitle = "Write a post",
                        onAction = compose,
                    )
                }
            }
            itemsIndexed(posts, key = { _, post -> post.id }, contentType = { _, _ -> "post" }) { index, post ->
                PostCard(
                    post = post,
                    now = clock,
                    modifier = Modifier.animateItem().then(gutter).padding(top = if (index == 0) RvSpace.l else RvSpace.m),
                    onLike = {
                        if (!signedIn) gate = GATE_POST else store.toggleLike(post.id)
                    },
                    onMenu = { menuFor = post },
                )
            }
            if (posts.isNotEmpty() && store.hasMore) {
                item(key = "more", contentType = "more") {
                    // Asks for the next page as soon as this row appears. If that fails the row turns into a button.
                    LaunchedEffect(posts.size) {
                        loadingMore = true
                        try { store.loadMore() } finally { loadingMore = false }
                    }
                    Box(Modifier.fillMaxWidth().padding(top = RvSpace.m), contentAlignment = Alignment.Center) {
                        if (loadingMore) {
                            RvSpinner(Modifier.padding(RvSpace.m), color = Rv.TextMuted)
                        } else {
                            TextAction("Show more", onClick = {
                                scope.launch {
                                    loadingMore = true
                                    try { store.loadMore() } finally { loadingMore = false }
                                }
                            }, color = Rv.TextMuted)
                        }
                    }
                }
            }
        }
        item(key = "share", contentType = "share") {
            RvShareCard(
                ShareCopy.eyebrow, ShareCopy.headline, ShareCopy.body, ShareCopy.prompt,
                onShare = share,
                modifier = gutter.padding(top = RvSpace.section),
            )
        }
        item(key = "sign-off", contentType = "sign-off") {
            CommunitySignOff()
        }
    }

    if (picker && party != null) {
        PartyPickerSheet(
            choices = choices,
            held = held,
            selectedId = party.id,
            onPick = { chosen = it.id; picker = false },
            onDismiss = { picker = false },
        )
    }

    if (composing && party != null) {
        ComposePostSheet(
            partyName = party.name,
            initialTopic = store.topic?.takeIf { it in Topic.chips } ?: Topic.General,
            error = composeError,
            onDismiss = { composing = false; composeError = null },
            onSubmit = { topic, body, done ->
                composeError = null
                scope.launch {
                    val r = store.post(topic, body)
                    if (r is CommunityResult.Ok) {
                        composing = false
                        toaster?.show("Posted to the board.")
                    } else if (r is CommunityResult.Failed) composeError = r.message
                    done(r is CommunityResult.Ok)
                }
            },
        )
    }

    if (groupSheet && party != null) {
        FriendGroupSheet(
            partyName = party.name,
            ready = ready,
            gateMessage = GATE_GROUP,
            error = groupSheetError,
            onOpenProfile = { groupSheet = false; groupSheetError = null; nav.push(Route.EditProfile) },
            onDismiss = { groupSheet = false; groupSheetError = null },
            onCreate = { name, done ->
                groupSheetError = null
                scope.launch {
                    val r = store.createSquad(name)
                    if (r is CommunityResult.Ok) {
                        groupSheet = false
                        nav.push(Route.FriendGroup(r.value.id))
                    } else if (r is CommunityResult.Failed) groupSheetError = r.message
                    done(r is CommunityResult.Ok)
                }
            },
            onHaveCode = { groupSheet = false; nav.push(Route.JoinGroup(null)) },
        )
    }

    menuFor?.let { post ->
        PostMenuSheet(
            post = post,
            moderator = store.moderator,
            onDismiss = { menuFor = null },
            onReport = { menuFor = null; reportFor = post },
            onDelete = { menuFor = null; deleteFor = post },
            onHide = {
                menuFor = null
                scope.launch {
                    val problem = store.hide(post.id, true)
                    if (problem == null) toaster?.show("Hidden from the board.")
                    else toaster?.show(problem, RvToastKind.Error)
                }
            },
        )
    }

    reportFor?.let { post ->
        ReportSheet(
            onDismiss = { reportFor = null },
            onSend = { reason ->
                reportFor = null
                scope.launch {
                    val problem = store.report(post.id, reason)
                    if (problem == null) toaster?.show("Thanks. We'll take a look.")
                    else toaster?.show(problem, RvToastKind.Error)
                }
            },
        )
    }

    deleteFor?.let { post ->
        RvConfirmDialog(
            title = "Delete this post?",
            message = "It comes off the board for everyone.",
            confirmTitle = "Delete post",
            onConfirm = { deleteFor = null; store.delete(post.id) },
            onDismiss = { deleteFor = null },
        )
    }
}

// ───────────────────────── Pieces ─────────────────────────

/**
 * Community's opening card (direction 3): what it is for, then the party it is showing. The party
 * line (red pin, Label Muted, Expand) opens the list; with no party listed yet the card says so.
 * Rises in once when [play] is true.
 */
@Composable
internal fun CommunityPromise(
    party: Event?,
    held: Boolean,
    play: Boolean,
    modifier: Modifier,
    onChoose: () -> Unit,
) {
    // A list row composed again later must not replay the rise.
    RvPromiseCard(
        eyebrow = "Your party's Community",
        headline = "Meet your crew before the night.",
        modifier = modifier,
        playEntrance = play,
    ) {
        if (party != null) {
            PartyPicker(party, held, Modifier, onChoose)
        } else {
            Text(
                "No upcoming parties yet. Community opens for a party once it is listed.",
                style = RvType.labelRegular,
                color = Rv.TextMuted,
            )
        }
    }
}

/**
 * The party on screen, as the 2b context line (red pin, Label Muted, Expand) that opens the list.
 * It sits inside the Community promise card; it is not a second top bar. A "Your pass" tag sits on
 * its own line under it when you hold a pass for this party, so the party name and date get the full width.
 */
@Composable
private fun PartyPicker(event: Event, held: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        RvContextLine(
            ContextLine("${event.name} · ${Fmt.partyDate(event.date)}", onClick = onClick, clickLabel = "Choose a party"),
        )
        if (held) RvTag("Your pass", status = true)
    }
}

@Composable
private fun PartyPickerSheet(
    choices: List<Event>,
    held: Set<String>,
    selectedId: String,
    onPick: (Event) -> Unit,
    onDismiss: () -> Unit,
) {
    RvBottomSheet(onDismiss, title = "Choose a party") {
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
            choices.forEach { event ->
                val isSelected = event.id == selectedId
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .semantics { selected = isSelected }
                        .pressable(role = Role.RadioButton, pressedScale = 1f, focusShape = RvRadius.shapeThumb) { onPick(event) }
                        .padding(vertical = RvSpace.s),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            event.name,
                            style = if (isSelected) RvType.bodyStrong else RvType.body,
                            color = if (isSelected) Rv.Text else Rv.TextMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${Fmt.partyDate(event.date)} · ${event.place()}",
                            style = RvType.caption,
                            color = Rv.TextDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (event.id in held) RvTag("Your pass", status = true)
                    if (isSelected) Icon(RvIcons.Done, null, tint = Rv.Text, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** My friends groups: the server's count, or the groups this phone remembers until it answers. */
@Composable
internal fun rememberOfflineGroupCount(): Int {
    val context = LocalContext.current
    val saved = remember { OfflineGroupRepository.get(context) }
    val ready by saved.ready.collectAsState()
    return LocalCommunity.current.friendGroups?.size ?: remember(ready) { saved.known().count { it.kind == "squad" } }
}

/** Opens Offline Groups, as on iPhone. */
@Composable
internal fun OfflineGroupsRow(groups: Int, modifier: Modifier, onClick: () -> Unit) {
    RvFeatureRow(icon = Icons.Outlined.Sensors, title = "Offline Groups", body = offlineGroupsLine(groups), onClick = onClick, modifier = modifier)
}

internal fun offlineGroupsLine(groups: Int): String =
    if (groups == 0) "Group chat with your crew, with or without signal."
    else "${Fmt.count(groups, "group")} · works with or without signal"

/**
 * Extra Tickets, Carpools and Lost & Found as three square tiles: a red filled icon over a bold
 * label, on an outlined dark card. Each opens its screen for the party on show. A tile grows taller
 * when its label needs the room (a small phone or large text), and the three keep one height.
 */
@Composable
internal fun CommunityFeatureGrid(
    modifier: Modifier,
    onTickets: () -> Unit,
    onCarpools: () -> Unit,
    onLostFound: () -> Unit,
) {
    val tickets = "Extra Tickets"
    val carpools = "Carpools"
    val lostFound = "Lost & Found"
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val side = (maxWidth - RvSpace.s * 2) / 3
        // The width a label gets inside a tile, a pixel spare for rounding.
        val room = with(LocalDensity.current) { (side - RvSpace.s * 2).toPx().toInt() - 1 }
        val labelStyle = remember(measurer, room) { wholeWords(measurer, listOf(tickets, carpools, lostFound), RvType.bodyStrong, room) }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            FeatureTile(tickets, labelStyle, Modifier.weight(1f).heightIn(min = side), onTickets) {
                Icon(Icons.Filled.ConfirmationNumber, null, tint = Rv.Red, modifier = Modifier.size(40.dp))
            }
            FeatureTile(carpools, labelStyle, Modifier.weight(1f).heightIn(min = side), onCarpools) {
                Icon(Icons.Filled.DirectionsCar, null, tint = Rv.Red, modifier = Modifier.size(40.dp))
            }
            FeatureTile(lostFound, labelStyle, Modifier.weight(1f).heightIn(min = side), onLostFound) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(Rv.Red), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Search, null, tint = Rv.Background, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/**
 * [style], made smaller in small steps only while a word of [labels] is wider than [room] or a label
 * needs more than two lines (the largest text sizes), so no word is split or cut off.
 */
internal fun wholeWords(measurer: TextMeasurer, labels: List<String>, style: TextStyle, room: Int): TextStyle {
    var fitted = style
    repeat(12) {
        val fits = labels.all { label ->
            label.split(' ').all { measurer.measure(it, fitted, softWrap = false, maxLines = 1).size.width <= room } &&
                measurer.measure(label, fitted, constraints = Constraints(maxWidth = room)).lineCount <= 2
        }
        if (fits) return fitted
        fitted = fitted.copy(fontSize = fitted.fontSize * 0.92f, lineHeight = fitted.lineHeight * 0.92f)
    }
    return fitted
}

@Composable
private fun FeatureTile(label: String, labelStyle: TextStyle, modifier: Modifier, onClick: () -> Unit, icon: @Composable () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .fillMaxHeight()
            .clip(shape)
            .background(Rv.Surface1)
            .border(1.dp, Rv.Hairline10, shape)
            .pressable(onClickLabel = "Open $label", pressedScale = 0.96f, focusShape = shape, onClick = onClick)
            .clearAndSetSemantics { contentDescription = label; role = Role.Button }
            .padding(RvSpace.s),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) { icon() }
        Text(
            label,
            style = labelStyle,
            color = Rv.Text,
            textAlign = TextAlign.Center,
            maxLines = 2,
            modifier = Modifier.padding(top = RvSpace.s),
        )
    }
}

/**
 * The friends group entry, as a 2b feature row: outlined, the crew icon in a ring, title, body and
 * a chevron. Opens your group, or the sheet to make one.
 */
@Composable
internal fun FriendsRow(title: String, body: String, modifier: Modifier, onClick: () -> Unit) {
    RvFeatureRow(icon = RvIcons.Partner, title = title, body = body, onClick = onClick, modifier = modifier)
}

/**
 * Rides, the first thing under the promise card: a full-width feature row that opens this party's
 * rides (carpools and trips in one list). The body counts open rides.
 */
@Composable
internal fun RidesRow(open: Int, modifier: Modifier, onClick: () -> Unit) {
    RvFeatureRow(
        icon = Icons.Outlined.DirectionsCar,
        title = "Rides",
        body = ridesBody(open),
        onClick = onClick,
        modifier = modifier,
    )
}

/** "Share a car or plan a trip.", plus "N open." when any carpools or trips are open. */
internal fun ridesBody(open: Int): String =
    if (open > 0) "Share a car or plan a trip. $open open." else "Share a car or plan a trip."

/** The Partner sign-off at the end of Community (Partner's only scrolling root page). */
@Composable
internal fun CommunitySignOff() {
    RvSignOff(SignOffCopy.lines, SignOffCopy.tagline, Modifier.padding(horizontal = RvSpace.gutter))
}

/**
 * What the "Bring your crew" share card sends: your group's invite for this party when you have a
 * code (the app's existing invite text), otherwise [fallback].
 */
internal fun crewShareText(partyName: String?, inviteCode: String?, fallback: String): String {
    val code = inviteCode?.takeIf { it.isNotBlank() } ?: return fallback
    return if (partyName != null) groupShareText(partyName, code) else fallback
}

/** One board post: who and when, its topic, the text, a like button and the menu. */
@Composable
internal fun PostCard(
    post: CommunityPost,
    now: kotlinx.datetime.Instant,
    modifier: Modifier,
    onLike: () -> Unit,
    onMenu: () -> Unit,
) {
    RvCard(
        modifier.fillMaxWidth(),
        // 20 on the text side; the trailing menu and the like button carry their own 48 touch boxes.
        contentPadding = PaddingValues(start = RvSpace.cardInner, top = RvSpace.m, end = RvSpace.xs, bottom = RvSpace.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            PersonAvatar(post.author.name, post.author.avatarPath)
            Column(Modifier.weight(1f)) {
                Text(post.author.name, style = RvType.labelStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(relativeTime(post.createdAt, now), style = RvType.caption, color = Rv.TextMuted, maxLines = 1)
            }
            PostTopicTag(post.topic)
            RvIconButton(
                "ellipsis",
                "More options for the post by ${post.author.name}",
                onMenu,
                tint = Rv.TextMuted,
                iconSize = 20.dp,
            )
        }
        Text(
            post.body,
            style = RvType.body,
            color = Rv.Text,
            modifier = Modifier.padding(end = RvSpace.s, bottom = RvSpace.xs),
        )
        LikeButton(post.liked, post.likes, onLike)
    }
}

/**
 * The post's topic as an outlined tag. Travel posts (getting to the party) carry a feature tag with
 * the pin instead, so they stand out in the feed next to the Rides row.
 */
@Composable
private fun PostTopicTag(topic: Topic) {
    if (topic == Topic.Travel) {
        RvFeatureTag(RvIcons.Venue, topic.label)
    } else {
        RvTag(topic.label)
    }
}

@Composable
private fun LikeButton(liked: Boolean, count: Int, onClick: () -> Unit) {
    // Liked is Bone with the filled heart; red is kept for the one main action and live or alert dots.
    val tint by animateColorAsState(if (liked) Rv.Text else Rv.TextMuted, RvMotion.tween(RvMotion.MICRO), label = "like")
    val haptics = rememberHaptics()
    Row(
        Modifier
            .heightIn(min = RvSpace.touch)
            .widthIn(min = RvSpace.touch)
            .semantics {
                contentDescription = when (count) {
                    0 -> "Like"
                    1 -> "Like, 1 like"
                    else -> "Like, $count likes"
                }
                stateDescription = if (liked) "Liked" else "Not liked"
            }
            .pressable(role = Role.Checkbox, pressedScale = 0.94f, focusShape = RvRadius.shapeThumb) {
                haptics.tick()
                onClick()
            }
            .padding(end = RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(if (liked) RvIcons.SaveFilled else RvIcons.Save, null, tint = tint, modifier = Modifier.size(20.dp))
        if (count > 0) Text(count.toString(), style = RvType.mono, color = tint)
    }
}

/** Round author photo, or their initials on a flat matte when they have none. */
@Composable
internal fun PersonAvatar(name: String, url: String?, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Rv.Surface3)
            .border(1.dp, Rv.Hairline10, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        RvImage(
            url,
            Modifier.matchParentSize(),
            fallback = {
                // The initials belong to the fixed circle, so they do not grow with the font scale
                // (at 200% they would spill out of it). The name beside the avatar still scales.
                val scale = LocalDensity.current.fontScale
                Text(
                    monogram(name),
                    style = RvType.labelStrong.copy(fontSize = RvType.labelStrong.fontSize / scale),
                    color = Rv.TextMuted,
                    maxLines = 1,
                )
            },
        )
    }
}

@Composable
private fun PostMenuSheet(
    post: CommunityPost,
    moderator: Boolean,
    onDismiss: () -> Unit,
    onReport: () -> Unit,
    onDelete: () -> Unit,
    onHide: () -> Unit,
) {
    RvBottomSheet(onDismiss) {
        if (!post.isMine) {
            RvListRow("Report", symbol = "exclamationmark.triangle", showChevron = false, onClick = onReport)
        }
        if (post.isMine) {
            RvListRow("Delete", symbol = "trash", destructive = true, showChevron = false, onClick = onDelete)
        }
        if (moderator) {
            RvListRow("Hide from the board", symbol = "eye.slash", showChevron = false, onClick = onHide)
        }
    }
}
