package com.ravers.app.features.organizer

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.Route
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RaveTokenAmount
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvFeatureRow
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvMenuCard
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvTag
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.HostOrganizer
import com.ravers.app.core.model.HostOrganizerTotals
import com.ravers.app.core.model.HostPartyLimits
import com.ravers.app.core.model.HostPartyRequest
import com.ravers.app.core.model.HostPartyStatus
import com.ravers.app.core.model.HostPartyTotals
import com.ravers.app.core.model.HostReceiver
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.features.profile.LabeledField
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/*
 * Super admins: Party requests (approve into a draft party, or turn down with a reason), Organizers (payment alerts,
 * earnings, party passes, everyone who asked to host with their takings, and hidden posts) and Organizer earnings. The server checks super admin on every call.
 */

private fun Context.openHost(uri: String) {
    try { startActivity(Intent(if (uri.startsWith("tel:")) Intent.ACTION_DIAL else Intent.ACTION_SENDTO, Uri.parse(uri))) } catch (_: ActivityNotFoundException) {}
}

@Composable
private fun ContactLines(email: String, phone: String) {
    val context = LocalContext.current
    if (email.isNotEmpty()) HostInfoLine("envelope", email, Rv.Text) { context.openHost("mailto:${Uri.encode(email)}") }
    if (phone.isNotEmpty()) HostInfoLine("phone", phone, Rv.Text) { context.openHost("tel:${phone.filter { it.isDigit() || it == '+' }}") }
}

/** Loading, failed and empty states shared by the three lists. True when [list] has something to show. */
private fun LazyListScope.hostStates(list: List<*>?, error: String?, retry: () -> Unit, empty: @Composable () -> Unit): Boolean {
    when {
        list == null && error != null -> item(key = "error") { RvErrorState(error, onRetry = retry, title = "Couldn't load", inset = 0.dp) }
        list == null -> item(key = "loading") { SkeletonRows(3) }
        else -> {
            if (error != null) item(key = "stale") { RvBanner("Couldn't refresh. $error", actionTitle = "Retry", onAction = retry) }
            if (list.isEmpty()) item(key = "empty") { empty() } else return true
        }
    }
    return false
}

/** The line under "Party requests". */
fun hostPendingLine(pending: Int?): String = when (pending) {
    null -> "Approve or turn down parties people want to host"
    0 -> "Nothing waiting for review"
    else -> "$pending waiting for review"
}

// ───────────────────────── Party requests ─────────────────────────

/** Route.HostRequests. */
@Composable
fun HostRequestsView() {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val toaster = LocalToaster.current
    val haptics = rememberHaptics()
    val store = session.hostAdmin
    val scope = rememberCoroutineScope()
    var busyId by remember { mutableStateOf<String?>(null) }
    var approving by remember { mutableStateOf<HostPartyRequest?>(null) }
    var rejecting by remember { mutableStateOf<HostPartyRequest?>(null) }
    var rejectError by remember { mutableStateOf<String?>(null) }
    HostRefresh(store, store.filter) { store.loadRequests() }

    fun openEditor(id: String) {
        scope.launch {
            if (session.partyList.row(id) == null) session.partyList.refresh()
            nav.push(Route.PartyEditor(id))
        }
    }

    fun review(r: HostPartyRequest, approve: Boolean, note: String?, done: (String?) -> Unit) {
        if (busyId != null) return
        busyId = r.id
        // The session scope: a review isn't cut off by leaving the screen.
        session.scope.launch {
            val problem = try { store.review(r.id, approve, note) } finally { busyId = null }
            if (problem == null) haptics.confirm() else haptics.reject()
            done(problem)
        }
    }

    HostListPage(
        "Party requests", onBack = { nav.pop() }, refresh = { store.loadRequests() },
        above = {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                for (f in listOf(HostPartyStatus.Pending, HostPartyStatus.Approved, HostPartyStatus.Published, HostPartyStatus.Rejected, null)) {
                    SelectChip(f?.label ?: "All", selected = store.filter == f, role = Role.RadioButton) { store.pick(f) }
                }
            }
        },
    ) {
        val list = store.requests
        val shown = hostStates(list, store.requestsError, retry = { scope.launch { store.loadRequests() } }) {
            if (store.filter == HostPartyStatus.Pending) RvEmptyState("tray", "Nothing to review", "New requests show here as they arrive.", inset = 0.dp)
            else RvEmptyState("tray", "No requests", "Nothing here yet.", inset = 0.dp)
        }
        if (shown) items(list.orEmpty(), key = { it.id }) { r ->
            HostRequestCard(
                r, busy = busyId == r.id, url = store::photoUrl,
                onApprove = { approving = r }, onReject = { rejectError = null; rejecting = r }, onOpen = ::openEditor,
            )
        }
    }

    approving?.let { r ->
        RvConfirmDialog(
            title = "Approve ${r.partyName}?",
            message = "This makes a draft party page from these details. It stays hidden until you add the official images, check the tickets and publish it.",
            confirmTitle = "Approve", destructive = false, loading = busyId != null,
            onConfirm = { review(r, approve = true, note = null) { problem -> approving = null; problem?.let { toaster?.show(it, RvToastKind.Error) } } },
            onDismiss = { if (busyId == null) approving = null },
        )
    }
    store.approvedPartyId?.let { id ->
        RvConfirmDialog(
            title = "Approved", message = "The draft party is ready. Open it to add the official images, check the tickets and publish.",
            confirmTitle = "Open party editor", dismissTitle = "Later", destructive = false,
            onConfirm = { store.approvedPartyId = null; openEditor(id) }, onDismiss = { store.approvedPartyId = null },
        )
    }
    rejecting?.let { r ->
        RvBottomSheet(onDismiss = { if (busyId == null) rejecting = null }, title = "Turn down ${r.partyName}?") {
            RejectForm(r, busy = busyId != null, error = rejectError, onCancel = { rejecting = null }) { note ->
                review(r, approve = false, note = note) { problem -> if (problem == null) rejecting = null else rejectError = problem }
            }
        }
    }
}

@Composable
private fun RejectForm(r: HostPartyRequest, busy: Boolean, error: String?, onCancel: () -> Unit, onSend: (String) -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    val size = reason.trim().length
    Column(Modifier.imePadding().padding(bottom = RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Text("${r.organizerLabel} reads this reason with the request.", style = RvType.label, color = Rv.TextMuted)
        LabeledField(
            "Reason", reason, "e.g. The venue has no licence for events after 11 PM", { reason = it },
            capitalization = KeyboardCapitalization.Sentences, singleLine = false, enabled = !busy, hint = "$size of 1,000", error = error,
        )
        RvButton("Turn down request", { onSend(reason) }, variant = RvButtonVariant.Destructive, enabled = size in 3..HostPartyLimits.NOTE, loading = busy)
        RvButton("Cancel", onCancel, variant = RvButtonVariant.Ghost, enabled = !busy)
    }
}

@Composable
internal fun HostRequestCard(
    r: HostPartyRequest, busy: Boolean, url: suspend (String) -> String?,
    onApprove: () -> Unit, onReject: () -> Unit, onOpen: (String) -> Unit,
) {
    RvCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                HostStatusTag(r.status)
                Text(r.partyName, style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
                r.createdAt?.let { Text("Sent ${Fmt.dateTime(it)}", style = RvType.caption, color = Rv.TextDim) }
            }
            HostPart("Organizer") {
                Text(r.organizerLabel, style = RvType.bodyStrong, color = Rv.Text)
                if (r.hostName.isNotEmpty() && r.hostName != r.organizerLabel) HostInfoLine("person", "Ask for ${r.hostName}")
                ContactLines(r.email, r.phone)
            }
            HostRequestDetails(r, url)
            r.reviewNote?.let { note ->
                if (r.status == HostPartyStatus.Rejected) HostReason(note, "Reason given")
                else HostPart("Review note") { Text(note, style = RvType.labelRegular, color = Rv.Text) }
            }
            val partyId = r.partyId
            when {
                r.status == HostPartyStatus.Pending -> Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    RvButton("Turn down", onReject, Modifier.weight(1f), variant = RvButtonVariant.Destructive, enabled = !busy, contentDescription = "Turn down ${r.partyName}")
                    RvButton("Approve", onApprove, Modifier.weight(1f), loading = busy, contentDescription = "Approve ${r.partyName}")
                }
                partyId != null && r.status != HostPartyStatus.Rejected -> Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    if (r.status == HostPartyStatus.Approved) Text(
                        "This party is a draft. Add the official images, check the tickets and publish. Publishing makes the organizer its admin.",
                        style = RvType.label, color = Rv.TextMuted,
                    )
                    RvButton(
                        "Open party editor", { onOpen(partyId) }, leadingSymbol = "pencil",
                        variant = if (r.status == HostPartyStatus.Approved) RvButtonVariant.Primary else RvButtonVariant.Outline,
                        contentDescription = "Open ${r.partyName} in the party editor",
                    )
                }
            }
        }
    }
}

// ───────────────────────── Organizers ─────────────────────────

/** Route.HostOrganizers. */
@Composable
fun HostOrganizersView() {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val store = session.hostAdmin
    val teams = session.organizer
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    // Each on its own, so a slow one doesn't hold back the others.
    suspend fun load() = coroutineScope {
        launch { teams.refresh() }
        launch { teams.refreshPasses() }
        launch { teams.refreshAlerts() }
        launch { store.loadOrganizers() }
        Unit
    }
    HostRefresh(store, teams, everyMs = 30_000L) { load() }
    HostListPage("Organizers", onBack = { nav.pop() }, refresh = { load() }) {
        // Only once the server has said so.
        val overview = teams.overview?.takeIf { overviewRole(it) == WalletRole.SuperAdmin }
        if (overview != null) {
            item(key = "alerts") { PaymentAlertsCard(teams.alerts, teams.alertsError, onClick = { nav.push(Route.OrganizerAlerts) }) }
            item(key = "earnings") {
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
                    RvFeatureRow(RvIcons.of("indianrupeesign.circle"), "Organizer earnings", "Tickets and Rave Tokens per organizer", onClick = { nav.push(Route.HostEarnings) })
                    GrandTotal(overview.parties)
                }
            }
            item(key = "passes") { PartyPassForm(teams) }
        } else teams.error?.let { problem ->
            item(key = "tools-error") { RvBanner("Couldn't load payment alerts and party passes. $problem", actionTitle = "Retry", onAction = { scope.launch { load() } }) }
        }
        val all = store.organizers
        val shown = hostStates(all, store.organizersError, retry = { scope.launch { store.loadOrganizers() } }) {
            RvEmptyState("person.2", "No organizers yet", "Anyone who asks to host a party shows here.", inset = 0.dp)
        }
        if (shown) {
            val list = all.orEmpty()
            item(key = "all") {
                RvCard(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    Text("All organizers", style = RvType.label, color = Rv.TextMuted)
                    RaveTokenAmount(list.sumOf { it.tokens }, Modifier.padding(top = RvSpace.xs), numberStyle = RvType.displayM)
                    Text(
                        "${Fmt.count(list.size, "organizer")}, ${list.sumOf { it.count(HostPartyStatus.Published) + it.otherParties.size }} live, ${list.sumOf { it.count(HostPartyStatus.Pending) }} waiting for review",
                        style = RvType.label, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.xs),
                    )
                }
            }
            item(key = "search") { RvTextField(query, { query = it }, label = "Search", placeholder = "Name, email, phone or party", leadingSymbol = "rv.search") }
            val found = list.filter { it.matches(query) }
            if (found.isEmpty()) item(key = "none") { Text("No organizer matches \"${query.trim()}\".", style = RvType.label, color = Rv.TextMuted) }
            items(found, key = { it.userId }) { o -> OrganizerCard(o) { nav.push(Route.HostOrganizer(o.userId)) } }
        }
        if (overview != null) {
            item(key = "people") { PeopleSection(teams, overview.parties) }
            item(key = "hidden-posts") { com.ravers.app.features.community.HiddenPostsSection() }
        }
    }
}

@Composable
private fun OrganizerCard(o: HostOrganizer, onOpen: () -> Unit) {
    RvCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Text(o.name, style = RvType.title, color = Rv.Text)
        if (o.email.isNotEmpty() && o.email != o.name) Text(o.email, style = RvType.label, color = Rv.TextMuted)
        Text(o.summary, style = RvType.label, color = if (o.count(HostPartyStatus.Pending) > 0) Rv.Warning else Rv.TextDim, modifier = Modifier.padding(top = RvSpace.xs))
        RaveTokenAmount(o.tokens, Modifier.padding(top = RvSpace.s))
    }
}

/** Route.HostOrganizer: one organizer, how to reach them, and their parties. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HostOrganizerView(userId: String) {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val store = session.hostAdmin
    val teams = session.organizer
    var removing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(userId) {
        teams.refresh()
        teams.refreshPasses()
    }
    val scope = rememberCoroutineScope()
    HostRefresh(store, everyMs = 30_000L) { store.loadOrganizers() }
    HostListPage("Organizer", onBack = { nav.pop() }, refresh = { store.loadOrganizers() }) {
        val o = store.organizers?.firstOrNull { it.userId == userId }
        if (!hostStates(store.organizers?.let { listOfNotNull(o) }, store.organizersError, { scope.launch { store.loadOrganizers() } }) {
                RvEmptyState("person", "Organizer not found", "Go back and refresh the list.", inset = 0.dp)
            } || o == null
        ) return@HostListPage
        item(key = "who") {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Text(o.name, style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
                Text(o.summary, style = RvType.label, color = Rv.TextMuted)
                ContactLines(o.email, o.phone)
                if (o.city.isNotEmpty()) HostInfoLine("mappin", o.city)
            }
        }
        item(key = "took") {
            RvCard(Modifier.fillMaxWidth()) {
                Text("Rave Tokens collected", style = RvType.label, color = Rv.TextMuted)
                RaveTokenAmount(o.tokens, Modifier.padding(top = RvSpace.xs), numberStyle = RvType.displayM)
                FlowRow(Modifier.padding(top = RvSpace.m), horizontalArrangement = Arrangement.spacedBy(RvSpace.xl), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    HostFigure("Tickets sold", "${o.totals?.ticketsSold ?: 0}")
                    HostFigure("Ticket sales", Fmt.rupees(o.totals?.ticketRevenue ?: 0))
                }
            }
        }
        item(key = "parties") { RvSectionHeader("Parties", top = RvSpace.l, bottom = 0.dp) }
        items(o.requests, key = { it.id }) { r -> OrganizerPartyCard(r.partyName, hostPartyWhen(r.startsAt, r.endsAt), r.place, r.status, o.party(r)) { nav.push(Route.HostPartyReport(userId, r.id, r.partyId)) } }
        items(o.otherParties, key = { it.partyId }) { p -> OrganizerPartyCard(p.name, hostPartyWhen(p.startsAt, null), "", HostPartyStatus.Published, p) { nav.push(Route.HostPartyReport(userId, null, p.partyId)) } }
        val overview = teams.overview
        if (overview == null) {
            teams.error?.let { item(key = "teams-error") { RvBanner("Couldn't load their teams. $it", actionTitle = "Retry", onAction = { scope.launch { teams.refresh() } }) } }
        } else if (canRemoveOrganizer(organizerAccess(overview.parties, teams.passes, userId), userId, session.userID)) {
            item(key = "remove") {
                RvButton("Remove organizer", onClick = { removing = true }, variant = RvButtonVariant.Destructive, leadingSymbol = "trash", modifier = Modifier.padding(top = RvSpace.l))
            }
        } else {
            item(key = "removed") { Text("They aren't on any party's team now.", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.l)) }
        }
    }
    val name = store.organizers?.firstOrNull { it.userId == userId }?.name
    if (removing && name != null) RemoveOrganizerDialog(teams, userId, name, onDone = { removing = false })
}

@Composable
private fun OrganizerPartyCard(name: String, at: String?, place: String, status: HostPartyStatus, party: HostPartyTotals?, onOpen: () -> Unit) {
    RvCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            HostStatusTag(status)
            Text(name, style = RvType.title, color = Rv.Text)
            at?.let { Text(it, style = RvType.label, color = Rv.TextMuted) }
            if (place.isNotEmpty()) Text(place, style = RvType.label, color = Rv.TextMuted)
            if (party != null) {
                Text("${Fmt.count(party.ticketsSold, "ticket")} sold, ${Fmt.count(party.receivers.size, "person takes", "people take")} payments", style = RvType.caption, color = Rv.TextDim)
                RaveTokenAmount(party.tokenCollected, Modifier.padding(top = RvSpace.xs))
            }
        }
    }
}

/** Route.HostPartyReport: one party of an organizer: what it took, who took it, and what was asked for. */
@Composable
fun HostPartyReportView(userId: String, requestId: String?, partyId: String?) {
    val nav = LocalNavigator.current
    val store = LocalSession.current.hostAdmin
    val scope = rememberCoroutineScope()
    HostRefresh(store, everyMs = 30_000L) { store.loadOrganizers() }
    HostListPage("Party", onBack = { nav.pop() }, refresh = { store.loadOrganizers() }) {
        val o = store.organizers?.firstOrNull { it.userId == userId }
        val r = o?.requests?.firstOrNull { it.id == requestId }
        val id = r?.partyId ?: partyId
        val p = o?.totals?.parties?.firstOrNull { it.partyId == id }
        if (!hostStates(store.organizers?.let { listOfNotNull(r ?: p) }, store.organizersError, { scope.launch { store.loadOrganizers() } }) {
                RvEmptyState("party.popper", "Party not found", "Go back and refresh the list.", inset = 0.dp)
            }
        ) return@HostListPage
        item(key = "head") {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                HostStatusTag(r?.status ?: HostPartyStatus.Published)
                Text(r?.partyName ?: p?.name ?: "Party", style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
                p?.status?.takeIf { it != "published" }?.let { RvTag(partyStatusLabel(it)) }
            }
        }
        if (p != null) {
            item(key = "took") { PartyTook(p) }
            item(key = "who-title") { RvSectionHeader("Who took payments", subtitle = "Each person who takes Rave Tokens at this party.", top = RvSpace.l, bottom = 0.dp) }
            item(key = "who") { Receivers(p.receivers) }
        } else if (r != null) item(key = "waiting") {
            Text(
                when (r.status) {
                    HostPartyStatus.Pending -> "Waiting for review in Party requests. Takings show here once it's published."
                    HostPartyStatus.Approved -> "Approved as a draft. Takings show here once it's published."
                    HostPartyStatus.Rejected -> "This request was turned down."
                    HostPartyStatus.Published -> "No takings yet."
                },
                style = RvType.label, color = Rv.TextMuted,
            )
        }
        if (r != null) {
            item(key = "asked-title") { RvSectionHeader("What they asked for", top = RvSpace.l, bottom = 0.dp) }
            item(key = "asked") {
                RvCard(Modifier.fillMaxWidth()) {
                    HostRequestDetails(r, store::photoUrl)
                    r.reviewNote?.takeIf { r.status == HostPartyStatus.Rejected }?.let { Column(Modifier.padding(top = RvSpace.l)) { HostReason(it, "Reason given") } }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PartyTook(p: HostPartyTotals) {
    RvCard(Modifier.fillMaxWidth()) {
        Text("Rave Tokens collected", style = RvType.label, color = Rv.TextMuted)
        RaveTokenAmount(p.tokenCollected, Modifier.padding(top = RvSpace.xs), numberStyle = RvType.displayM)
        FlowRow(Modifier.padding(top = RvSpace.m), horizontalArrangement = Arrangement.spacedBy(RvSpace.xl), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            HostFigure("Tickets sold", "${p.ticketsSold}")
            HostFigure("Bookings", "${p.bookings}")
            HostFigure("Ticket sales", Fmt.rupees(p.ticketRevenue))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Receivers(list: List<HostReceiver>) {
    if (list.isEmpty()) {
        Text("Nobody takes payments here yet.", style = RvType.label, color = Rv.TextMuted)
        return
    }
    RvMenuCard {
        list.forEachIndexed { i, r ->
            if (i > 0) RvDivider()
            Row(
                Modifier.fillMaxWidth().padding(vertical = RvSpace.m).semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(RvSpace.m), verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                        Text(r.label, style = RvType.body, color = Rv.Text)
                        if (r.isOrganizer) RvTag("Organizer", Modifier.align(Alignment.CenterVertically))
                    }
                    if (r.email.isNotEmpty() && r.email != r.label) Text(r.email, style = RvType.caption, color = Rv.TextDim)
                    Text(Fmt.count(r.receipts, "payment"), style = RvType.caption, color = Rv.TextDim)
                }
                RaveTokenAmount(r.total)
            }
        }
    }
}

// ───────────────────────── Organizer earnings ─────────────────────────

/** Route.HostEarnings. One Rave Token is worth ₹1, so token money reads in rupees next to ticket sales. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HostEarningsView() {
    val nav = LocalNavigator.current
    val store = LocalSession.current.hostAdmin
    val scope = rememberCoroutineScope()
    HostRefresh(store, everyMs = 30_000L) { store.loadTotals() }
    HostListPage("Organizer earnings", onBack = { nav.pop() }, refresh = { store.loadTotals() }) {
        val list = store.totals.orEmpty()
        val shown = hostStates(store.totals, store.totalsError, retry = { scope.launch { store.loadTotals() } }) {
            RvEmptyState("indianrupeesign.circle", "No earnings yet", "Organizers show here once their first party is published.", inset = 0.dp)
        }
        if (!shown) return@HostListPage
        item(key = "all") {
            RvCard(Modifier.fillMaxWidth()) {
                Text("All organizers", style = RvType.label, color = Rv.TextMuted)
                FlowRow(Modifier.padding(top = RvSpace.s), horizontalArrangement = Arrangement.spacedBy(RvSpace.xl), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    HostFigure("Ticket sales", Fmt.rupees(list.sumOf { it.ticketRevenue }))
                    HostFigure("Rave Token payments", Fmt.rupees(list.sumOf { it.tokenCollected }))
                }
                Text(
                    "${Fmt.count(list.size, "organizer")}, ${Fmt.count(list.sumOf { it.parties.size }, "party", "parties")}",
                    style = RvType.label, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.m),
                )
            }
        }
        items(list, key = { it.userId }) { EarningsCard(it) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EarningsCard(o: HostOrganizerTotals) {
    var open by rememberSaveable(o.userId) { mutableStateOf(true) }
    RvCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(o.label, style = RvType.title, color = Rv.Text)
                if (o.email.isNotEmpty() && o.email != o.label) Text(o.email, style = RvType.label, color = Rv.TextMuted)
            }
            TextAction(if (open) "Hide" else "Show", { open = !open }, contentDescription = "${if (open) "Hide" else "Show"} the parties of ${o.label}")
        }
        FlowRow(Modifier.padding(top = RvSpace.m), horizontalArrangement = Arrangement.spacedBy(RvSpace.xl), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            HostFigure("Tickets sold", "${o.ticketsSold}")
            HostFigure("Ticket sales", Fmt.rupees(o.ticketRevenue))
            HostFigure("Rave Token payments", Fmt.rupees(o.tokenCollected))
        }
        if (open) o.parties.forEach { p ->
            RvDivider(Modifier.padding(vertical = RvSpace.l))
            Text(p.name, style = RvType.bodyStrong, color = Rv.Text)
            hostPartyWhen(p.startsAt, null)?.let { Text(it, style = RvType.label, color = Rv.TextMuted) }
            FlowRow(Modifier.padding(top = RvSpace.s), horizontalArrangement = Arrangement.spacedBy(RvSpace.xl), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                HostFigure("Sold", "${p.ticketsSold}")
                HostFigure("Bookings", "${p.bookings}")
                HostFigure("Tickets", Fmt.rupees(p.ticketRevenue))
                HostFigure("Tokens", Fmt.rupees(p.tokenCollected))
            }
            Column(Modifier.padding(top = RvSpace.m)) { Receivers(p.receivers) }
        }
    }
}
