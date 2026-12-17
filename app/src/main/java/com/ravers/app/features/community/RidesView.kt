package com.ravers.app.features.community

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.LocalTaxi
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material.icons.outlined.TwoWheeler
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalAuth
import com.ravers.app.app.LocalCommunity
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.Route
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvIconTile
import com.ravers.app.core.components.RvSegmented
import com.ravers.app.core.components.RvTag
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.model.CommunityPerson
import com.ravers.app.core.model.Ride
import com.ravers.app.core.model.RideKind
import com.ravers.app.core.model.RideMode
import com.ravers.app.core.model.RideRequest
import com.ravers.app.core.model.RequestStatus
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.services.CommunityResult
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

private const val GATE_RIDE = "Add your name and photo to offer a ride."
private const val GATE_TRIP = "Add your name and photo to post a trip."

/** The two tabs of the rides screen, in [RideKind] order. */
internal val RideTabs = listOf("Carpools", "Travel")

private fun RideMode.icon(): ImageVector = when (this) {
    RideMode.Car -> Icons.Outlined.DirectionsCar
    RideMode.Bike -> Icons.Outlined.TwoWheeler
    RideMode.Cab -> Icons.Outlined.LocalTaxi
    RideMode.Train -> Icons.Outlined.Train
    RideMode.Bus -> Icons.Outlined.DirectionsBus
    RideMode.Flight -> Icons.Outlined.Flight
}

private fun Ride.chatTitle(): String = "${rideMode.displayName} from $fromArea"

/**
 * Rides and travel for one party, as two tabs: Carpools (car, bike, cab) and Travel (train, bus, flight).
 * [initialKind] picks the tab it opens on. Each row has one main action that follows [rideJoinState]; your
 * own rides also list the people asking to join.
 */
@Composable
fun RidesView(partyId: String, initialKind: RideKind) {
    val store = LocalCommunity.current
    val nav = LocalNavigator.current
    val profileVm = LocalProfile.current
    val auth = LocalAuth.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    var kind by rememberSaveable { mutableStateOf(initialKind) }
    val carpool = kind == RideKind.Carpool

    val feed by PartyRepository.events.collectAsState()
    val party = remember(feed, partyId) { feed.firstOrNull { it.id == partyId } }

    LaunchedEffect(partyId) {
        store.error = null
        store.load(partyId)
    }

    val ready = auth.userID != null && profileReady(profileVm.profile?.displayName, profileVm.profile?.primaryPhotoPath)
    var gate by remember { mutableStateOf(false) }
    LaunchedEffect(ready) { if (ready) gate = false }
    var offering by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    // The ride whose button is waiting on the server, so it cannot be tapped twice.
    var busy by remember { mutableStateOf<String?>(null) }
    var openRequests by rememberSaveable { mutableStateOf<String?>(null) }

    val now = remember(store.rides) { Clock.System.now() }
    val rides = remember(store.rides, kind) { store.rides.filter { it.rideMode.kind == kind } }
    val gutter = Modifier.padding(horizontal = RvSpace.gutter)

    // A failed ride action shows as a toast, so it appears where the user tapped.
    val fail: (String) -> Unit = { toaster?.show(it, RvToastKind.Error) }

    fun run(key: String, job: kotlinx.coroutines.Job?) {
        if (job == null) return
        busy = key
        scope.launch { try { job.join() } finally { if (busy == key) busy = null } }
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Rides and travel")
        RvSegmented(
            RideTabs,
            selectedIndex = if (carpool) 0 else 1,
            onSelect = { index ->
                val next = if (index == 0) RideKind.Carpool else RideKind.Travel
                if (next != kind) {
                    kind = next
                    gate = false
                    openRequests = null
                }
            },
            modifier = Modifier.widthIn(max = 560.dp).align(Alignment.CenterHorizontally)
                .padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s),
        )
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 560.dp).fillMaxSize(),
                contentPadding = PaddingValues(top = RvSpace.xs, bottom = RvSpace.xxl),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                store.error?.let { message ->
                    item(key = "error", contentType = "banner") {
                        RvBanner(message, gutter, actionTitle = "Retry", onAction = { scope.launch { store.refresh() } })
                    }
                }
                item(key = "intro", contentType = "intro") {
                    Row(gutter, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                        Text(
                            if (carpool) "Share the way to ${party?.name ?: "the party"}." else "Find people travelling to ${party?.name ?: "the party"}.",
                            style = RvType.labelRegular,
                            color = Rv.TextMuted,
                            modifier = Modifier.weight(1f),
                        )
                        RvButton(
                            if (carpool) "Offer a ride" else "Post a trip",
                            onClick = { if (!ready) gate = true else offering = true },
                            size = RvButtonSize.Small,
                            fillWidth = false,
                            leadingSymbol = "plus",
                        )
                    }
                }
                if (gate) {
                    item(key = "gate", contentType = "banner") {
                        RvBanner(
                            if (carpool) GATE_RIDE else GATE_TRIP,
                            gutter,
                            symbol = "person",
                            actionTitle = "Open profile",
                            onAction = { nav.push(Route.EditProfile) },
                        )
                    }
                }
                when {
                    rides.isEmpty() && store.loading -> item(key = "skeleton", contentType = "skeleton") {
                        Column(gutter, verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
                            repeat(3) { Skeleton(Modifier.fillMaxWidth().height(132.dp), RvRadius.shapeCard) }
                        }
                    }
                    rides.isEmpty() && store.error == null -> item(key = "empty", contentType = "text") {
                        Text(
                            if (carpool) "No carpools yet. Offer a ride and fill your seats."
                            else "No trips yet. Post one to find people leaving from your city.",
                            style = RvType.labelRegular,
                            color = Rv.TextMuted,
                            modifier = gutter.widthIn(max = 320.dp),
                        )
                    }
                }
                items(rides, key = { it.id }, contentType = { "ride" }) { ride ->
                    RideCard(
                        ride = ride,
                        now = now,
                        busyKey = busy,
                        requestsOpen = openRequests == ride.id,
                        modifier = Modifier.animateItem().then(gutter),
                        onAsk = { run(ride.id, store.askToJoin(ride.id, onFailure = fail)) },
                        onCancel = { run(ride.id, store.cancelRequest(ride.id, onFailure = fail)) },
                        onOpenChat = {
                            ride.groupId?.let { nav.push(Route.GroupChat(it, ride.chatTitle())) }
                        },
                        onToggleRequests = { openRequests = if (openRequests == ride.id) null else ride.id },
                        onClose = { open -> run(ride.id, store.closeRide(ride.id, open, fail)) },
                        onAnswer = { riderId, accept -> run("${ride.id}:$riderId", store.answer(ride.id, riderId, accept, fail)) },
                    )
                }
            }
        }
    }

    if (offering) {
        RideFormSheet(
            kind = kind,
            partyName = party?.name ?: "this party",
            partyStart = party?.date ?: Clock.System.now(),
            partyEnd = party?.let { partyEnd(it) } ?: Clock.System.now(),
            error = formError,
            onDismiss = { offering = false; formError = null },
            onSubmit = { mode, from, departAt, seats, cost, note, done ->
                formError = null
                scope.launch {
                    val r = store.offerRide(mode, from, departAt, seats, cost, note)
                    if (r is CommunityResult.Ok) {
                        offering = false
                        toaster?.show(if (carpool) "Your ride is up." else "Your trip is up.")
                    } else if (r is CommunityResult.Failed) formError = r.message
                    done(r is CommunityResult.Ok)
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RideCard(
    ride: Ride,
    now: Instant,
    busyKey: String?,
    requestsOpen: Boolean,
    modifier: Modifier,
    onAsk: () -> Unit,
    onCancel: () -> Unit,
    onOpenChat: () -> Unit,
    onToggleRequests: () -> Unit,
    onClose: (open: Boolean) -> Unit,
    onAnswer: (riderId: String, accept: Boolean) -> Unit,
) {
    val state = rideJoinState(ride, now)
    val carpool = ride.rideMode.kind == RideKind.Carpool
    val busy = busyKey == ride.id
    val anyBusy = busyKey != null
    val closed = ride.status == "closed" || now >= ride.departAt

    // Outlined 2b card. Its actions are bone or outline pills: the one red action here is "Offer a ride".
    RvCard(modifier.fillMaxWidth().animateContentSize()) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            RvIconTile(ride.rideMode.icon())
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Text(
                    if (carpool) ride.chatTitle() else "From ${ride.fromArea}",
                    style = RvType.bodyStrong,
                    color = Rv.Text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (carpool) Fmt.partyDate(ride.departAt) else "${Fmt.pattern(ride.departAt, "EEE d MMM")} · ${Fmt.time(ride.departAt)}",
                    style = RvType.labelRegular,
                    color = Rv.TextMuted,
                )
            }
            if (state == RideJoin.Mine && closed) RvTag("Closed")
            else if (!carpool) RvTag(ride.rideMode.displayName)
        }
        Row(
            Modifier.padding(top = RvSpace.s),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(seatsLine(ride, carpool), style = RvType.labelStrong, color = Rv.Text)
            if (ride.costShare > 0) Text("${Fmt.rupees(ride.costShare)} each", style = RvType.label, color = Rv.TextMuted)
        }
        Row(
            Modifier.padding(top = RvSpace.s),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PersonAvatar(ride.driver.name, ride.driver.avatarPath, size = 24.dp)
            Text(
                if (ride.isMine) "You" else ride.driver.name,
                style = RvType.caption,
                color = Rv.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (ride.note.isNotBlank()) {
            Text(ride.note, style = RvType.labelRegular, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.s), maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        FlowRow(
            Modifier.padding(top = RvSpace.m),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
            verticalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            when (state) {
                RideJoin.Ask -> RvButton("Ask to join", onAsk, variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false, loading = busy, enabled = !anyBusy)
                RideJoin.Pending -> {
                    RvButton("Asked", {}, variant = RvButtonVariant.Secondary, size = RvButtonSize.Small, fillWidth = false, enabled = false)
                    RvButton("Cancel", onCancel, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, fillWidth = false, loading = busy, enabled = !anyBusy)
                }
                RideJoin.Accepted -> if (ride.groupId != null) {
                    RvButton("Open chat", onOpenChat, variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false)
                }
                RideJoin.Full -> RvButton("Full", {}, variant = RvButtonVariant.Secondary, size = RvButtonSize.Small, fillWidth = false, enabled = false)
                RideJoin.Closed -> RvButton("Closed", {}, variant = RvButtonVariant.Secondary, size = RvButtonSize.Small, fillWidth = false, enabled = false)
                RideJoin.Mine -> {
                    RvButton("Requests (${ride.pending})", onToggleRequests, variant = RvButtonVariant.Secondary, size = RvButtonSize.Small, fillWidth = false)
                    if (ride.groupId != null) {
                        RvButton("Open chat", onOpenChat, variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false)
                    }
                    val isClosed = ride.status == "closed"
                    RvButton(
                        if (isClosed) "Reopen" else "Close ride",
                        { onClose(isClosed) },
                        variant = RvButtonVariant.Ghost,
                        size = RvButtonSize.Small,
                        fillWidth = false,
                        loading = busy,
                        enabled = !anyBusy,
                    )
                }
            }
        }
        if (state == RideJoin.Mine && requestsOpen) {
            RvDivider(Modifier.padding(top = RvSpace.m))
            RequestsPanel(ride, busyKey, onAnswer)
        }
    }
}

private fun seatsLine(ride: Ride, carpool: Boolean): String = when {
    carpool && ride.seatsLeft == 0 -> "No seats left"
    carpool -> "${ride.seatsLeft} of ${ride.seats} ${if (ride.seats == 1) "seat" else "seats"} left"
    ride.taken > 0 -> "${ride.taken} of ${ride.seats} joined"
    else -> "${Fmt.count(ride.seats, "person", "people")} wanted"
}

/** The people who asked to join one of my rides, with Accept and Decline. Reloads when the ride's counts move. */
@Composable
private fun RequestsPanel(ride: Ride, busyKey: String?, onAnswer: (riderId: String, accept: Boolean) -> Unit) {
    val store = LocalCommunity.current
    var requests by remember(ride.id) { mutableStateOf<List<RideRequest>?>(null) }
    var failed by remember(ride.id) { mutableStateOf(false) }
    var tick by remember(ride.id) { mutableIntStateOf(0) }

    LaunchedEffect(ride.id, ride.pending, ride.taken, tick) {
        when (val r = store.rideRequests(ride.id)) {
            is CommunityResult.Ok -> { requests = r.value; failed = false }
            is CommunityResult.Failed -> failed = true
        }
    }

    Column(Modifier.padding(top = RvSpace.m), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        val list = requests
        when {
            list == null && failed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Text("Couldn't load the requests.", style = RvType.labelRegular, color = Rv.TextMuted, modifier = Modifier.weight(1f, fill = false))
                RvButton("Retry", { tick++ }, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, fillWidth = false)
            }
            list == null -> Skeleton(Modifier.fillMaxWidth().height(48.dp), RvRadius.shapeControl)
            list.isEmpty() -> Text("No requests yet.", style = RvType.labelRegular, color = Rv.TextMuted)
            else -> list.forEach { req ->
                RequestRow(req, busyKey == "${ride.id}:${req.riderId}", busyKey != null) { accept ->
                    onAnswer(req.riderId, accept)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RequestRow(req: RideRequest, busy: Boolean, anyBusy: Boolean, onAnswer: (accept: Boolean) -> Unit) {
    val person: CommunityPerson = req.rider
    val accepted = req.status == RequestStatus.Accepted.wire
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            PersonAvatar(person.name, person.avatarPath, size = 32.dp)
            Column(Modifier.weight(1f)) {
                Text(person.name, style = RvType.labelStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (req.note.isNotBlank()) Text(req.note, style = RvType.caption, color = Rv.TextMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (accepted) RvTag("Joined")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            if (!accepted) {
                RvButton("Accept", { onAnswer(true) }, variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false, loading = busy, enabled = !anyBusy)
                RvButton("Decline", { onAnswer(false) }, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, fillWidth = false, enabled = !anyBusy)
            } else {
                RvButton("Remove", { onAnswer(false) }, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, fillWidth = false, loading = busy, enabled = !anyBusy)
            }
        }
    }
}
