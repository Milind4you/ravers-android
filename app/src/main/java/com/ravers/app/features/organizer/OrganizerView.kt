package com.ravers.app.features.organizer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.Route
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.RaveTokenAmount
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.AdminTotal
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.PassState
import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.wallet.PartyTotals
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.features.profile.LabeledField
import com.ravers.app.features.wallet.walletVisible
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant

/*
 * Organizer (Task 5): party admins and super admins see their parties' takings and take payments. The server
 * decides who sees what (organizer_overview) and who may change admins (party_admin_set); the app only hides
 * controls a caller could not use. Polls every 5 s while the screen is resumed, plus pull to refresh.
 */

/** How often the overview refreshes while an Organizer screen is resumed. */
private const val POLL_MS = 5_000L

/** The Profile "Organizer" row: admins and super admins, and only while the wallet is visible. */
fun organizerMenuVisible(role: WalletRole, walletVisible: Boolean): Boolean = role.isOrganizer && walletVisible

/** The caller's role in an ok overview. Never a super admin unless the server says so. */
fun overviewRole(overview: OrganizerOverview): WalletRole =
    WalletRole.parse(overview.role ?: "").takeIf { it.isOrganizer } ?: WalletRole.Admin

/** An admin with exactly one party opens straight into it; super admins always see the list. */
fun autoOpenParty(role: WalletRole, parties: List<PartyTotals>, hasPartyPass: Boolean = false): Int? =
    if (role != WalletRole.SuperAdmin && !hasPartyPass && parties.size == 1) parties[0].eid else null

/** The party pages the caller may edit: every page for a super admin, else the parties they are admin of. */
fun editablePartyRows(role: WalletRole, rows: List<PartyRow>, overview: OrganizerOverview): List<PartyRow> {
    if (role == WalletRole.SuperAdmin) return rows
    val mine = overview.parties.map { it.eventRef }.toSet()
    return rows.filter { it.id in mine }
}

/** Whether "Create party" shows: super admins always, organizers while they hold an unused party pass. */
fun canCreateParty(role: WalletRole, overview: OrganizerOverview): Boolean =
    role == WalletRole.SuperAdmin || overview.hasPartyPass

/** Whether the editor opens for party [id] (null = a new party). The server re-checks every save. */
fun canOpenEditor(role: WalletRole, overview: OrganizerOverview, id: String?): Boolean = when {
    role == WalletRole.SuperAdmin -> true
    id == null -> overview.hasPartyPass
    else -> overview.parties.any { it.eventRef == id }
}

/** Every party's takings together (the super admin's grand total). */
fun grandTotal(parties: List<PartyTotals>): Long = parties.sumOf { it.total }

/** Add / remove admins: super admins only (the server re-checks). */
fun canManageAdmins(role: WalletRole): Boolean = role.isOrganizer

/** Whether [admin] is the signed-in account (user ids compare without case). */
fun isYou(admin: AdminTotal, userID: String): Boolean = admin.userId.equals(userID, ignoreCase = true)

/** The admin's name, or their email when they have none, or "Deleted account" when neither is left. */
fun adminLabel(admin: AdminTotal): String =
    admin.name?.trim()?.takeIf { it.isNotEmpty() }
        ?: admin.email?.trim()?.takeIf { it.isNotEmpty() }
        ?: "Deleted account"

/**
 * Remove is offered only to a super admin ([manage]), only on a current party admin of the party (others are
 * listed because they took payments there; removing them changes nothing) and only when there is an email to
 * remove by.
 */
fun canRemoveAdmin(admin: AdminTotal, manage: Boolean, you: Boolean = false): Boolean =
    manage && admin.isPartyAdmin && !admin.email.isNullOrBlank() && !you

/** "3 entries" for the people an admin let in at the door. */
fun entriesLabel(n: Int): String = if (n == 1) "1 entry" else "$n entries"

/**
 * "Former" marks a row that is no longer a party admin of the party (listed for the payments they took). The
 * signed-in account's own row shows only "You" (e.g. a super admin who took payments there).
 */
fun showFormerChip(admin: AdminTotal, you: Boolean): Boolean = !admin.isPartyAdmin && !you

/** "last 9:42 PM" for the admin's latest payment, or null when there is none (or it can't be read). */
fun lastPaymentLabel(lastAt: String?): String? =
    lastAt?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { "last ${Fmt.time(it)}" }

private fun partyDate(startsAt: String?): String? =
    startsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { "${Fmt.dateBadge(it)} · ${Fmt.time(it)}" }

/** Refreshes [store] now and every [POLL_MS] while this screen is resumed (stops in the background). */
@Composable
private fun PollOverview(store: OrganizerStore) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(store, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                store.refresh()
                delay(POLL_MS)
            }
        }
    }
}

/** Route.Organizer: the party list, or straight into an admin's only party. */
@Composable
fun OrganizerView() {
    val nav = LocalNavigator.current
    if (!walletVisible()) {
        Locked(onBack = { nav.pop() })
        return
    }
    val store = LocalSession.current.organizer
    PollOverview(store)
    val overview = store.overview
    val role = overview?.let(::overviewRole)
    val single = if (overview != null && role != null) autoOpenParty(role, overview.parties, overview.hasPartyPass) else null
    val session = LocalSession.current
    val partyList = session.partyList
    // Party pages (drafts too) for every organizer: all of them for a super admin, else their own (the server's
    // RLS shows drafts only to those who can edit them). Refreshed whenever this screen resumes.
    if (role != null) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(partyList, lifecycle, role) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // Back from an editor: drop the stores of editors that were closed.
                session.partyEditors.retain(session.openPartyEditorKeys())
                partyList.refresh()
                if (role == WalletRole.SuperAdmin) store.refreshPasses()
            }
        }
    }
    if (single != null) {
        PartyScreen(single, store, onBack = { nav.pop() })
        return
    }
    OrganizerScaffold("Organizer", store, onBack = { nav.pop() }) {
        if (overview == null || role == null) return@OrganizerScaffold
        val pages = editablePartyRows(role, partyList.rows, overview)
        val create = canCreateParty(role, overview)
        if (role == WalletRole.SuperAdmin || create || pages.isNotEmpty()) {
            partyPages(
                partyList,
                rows = pages,
                showCreate = create,
                onCreate = { nav.push(Route.PartyEditor(null)) },
                onEdit = { nav.push(Route.PartyEditor(it)) },
            )
        }
        if (role == WalletRole.SuperAdmin) {
            item(key = "passes") { PartyPassesSection(store) }
            item(key = "grand") { GrandTotal(overview.parties) }
        }
        if (overview.parties.isEmpty()) {
            item(key = "empty") {
                RvEmptyState(
                    symbol = "party.popper",
                    title = "No parties yet",
                    message = if (overview.hasPartyPass) {
                        "Use Create party to add yours. You can create one party with your pass."
                    } else {
                        "Your parties show here once RAVERS.IN makes you an admin of one."
                    },
                )
            }
        } else {
            item(key = "parties-title") { SectionHeader("Parties") }
            items(overview.parties, key = { "party-${it.eid}" }) { party ->
                PartyCard(party) { nav.push(Route.OrganizerParty(party.eid)) }
            }
        }
    }
}

/** Super admin: give an organizer a one-time pass to create one party, and see every pass. */
@Composable
private fun PartyPassesSection(store: OrganizerStore) {
    val session = LocalSession.current
    var email by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun setPass(address: String, enabled: Boolean) {
        if (busy) return
        busy = true
        message = null
        session.scope.launch {
            val problem = try { store.setPass(address, enabled) } finally { busy = false }
            messageIsError = problem != null
            message = problem ?: if (enabled) "${address.trim()} can now create one party." else "Took back the pass of ${address.trim()}."
            if (problem == null && enabled) email = ""
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        SectionHeader("Party passes")
        Text(
            "Let an organizer create one party themselves. They can then edit and publish it; only you can cancel it.",
            style = RvType.bodyS,
            color = Rv.TextMuted,
        )
        LabeledField(
            label = "Organizer email",
            value = email,
            placeholder = "name@example.com",
            onChange = { email = it; message = null },
            keyboard = KeyboardType.Email,
            enabled = !busy,
            hint = "They need a RAVERS account with this email.",
        )
        RvButton(
            "ALLOW ONE PARTY",
            onClick = { setPass(email, enabled = true) },
            enabled = email.isNotBlank(),
            loading = busy,
            leadingSymbol = "ticket",
            height = 48.dp,
        )
        message?.let {
            Text(
                it,
                style = RvType.bodyS,
                color = if (messageIsError) Rv.RedText else Rv.Success,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        store.passesError?.let { RvBanner("Couldn't load the passes. $it") }
        if (store.passes.isNotEmpty()) {
            RvCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = RvSpace.l, vertical = RvSpace.xs)) {
                store.passes.forEachIndexed { i, pass ->
                    if (i > 0) RvDivider()
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = RvSpace.m),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                            Text(pass.name ?: pass.email ?: "Deleted account", style = RvType.titleS, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                when (pass.state) {
                                    PassState.Unused -> "Not used yet"
                                    PassState.Used -> "Created ${pass.usedPartyName ?: pass.usedParty ?: "a party"}"
                                    PassState.Revoked -> "Taken back"
                                },
                                style = RvType.bodyS,
                                color = Rv.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val address = pass.email
                        if (pass.state == PassState.Unused && address != null) {
                            TextAction("Take back", onClick = { setPass(address, enabled = false) })
                        }
                    }
                }
            }
        }
    }
}

/** Route.OrganizerParty: one party's takings (from the list). */
@Composable
fun OrganizerPartyView(eid: Int) {
    val nav = LocalNavigator.current
    if (!walletVisible()) {
        Locked(onBack = { nav.pop() })
        return
    }
    val store = LocalSession.current.organizer
    PollOverview(store)
    PartyScreen(eid, store, onBack = { nav.pop() })
}

@Composable
internal fun Locked(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = onBack, title = "Organizer")
        RvEmptyState(symbol = "lock.fill", title = "Organizers only", message = OrganizerMessages.forCode("NOT_ADMIN"))
    }
}

/**
 * Top bar, pull to refresh and the shared loading / error states around an Organizer list. [content] runs only
 * once there is an overview to show.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrganizerScaffold(
    title: String,
    store: OrganizerStore,
    onBack: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    fun refresh() {
        if (refreshing) return
        scope.launch {
            refreshing = true
            try { store.refresh() } finally { refreshing = false }
        }
    }
    val overview = store.overview
    val error = store.error
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = onBack, title = title)
        when {
            overview == null && error != null -> RvErrorState(error, onRetry = ::refresh, title = "Couldn't load")
            overview == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                RvLoader(height = 28.dp, barWidth = 4.dp)
            }
            else -> {
                val pullState = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = ::refresh,
                    state = pullState,
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                    indicator = {
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = RvSpace.m)
                                .graphicsLayer {
                                    val f = if (refreshing) 1f else pullState.distanceFraction.coerceIn(0f, 1f)
                                    alpha = f
                                    translationY = (f - 1f) * 48.dp.toPx()
                                }
                                .size(44.dp)
                                .clip(RvRadius.pill)
                                .background(Rv.Surface2)
                                .border(1.dp, Rv.Border, RvRadius.pill),
                            contentAlignment = Alignment.Center,
                        ) { RvLoader(barWidth = 3.dp, height = 16.dp) }
                    },
                ) {
                    LazyColumn(
                        Modifier.widthIn(max = 560.dp).fillMaxSize(),
                        contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxxl),
                        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                    ) {
                        // A failed poll keeps the last totals on screen, marked as stale.
                        if (error != null) item(key = "stale") {
                            RvBanner("Couldn't refresh. Showing the last totals. $error", actionTitle = "RETRY", onAction = ::refresh)
                        }
                        content()
                    }
                }
            }
        }
    }
}

/** The editor's chip for a party status: "Draft", "Live", "Cancelled". */
fun partyStatusLabel(status: String): String = when (status) {
    "published" -> "Live"
    "cancelled" -> "Cancelled"
    else -> "Draft"
}

/** Super admins: "Create party" and every party page (drafts included) with its status and Edit. */
private fun LazyListScope.partyPages(
    list: PartyAdminListStore,
    rows: List<PartyRow>,
    showCreate: Boolean,
    onCreate: () -> Unit,
    onEdit: (String) -> Unit,
) {
    item(key = "pages-title") { SectionHeader("Party pages") }
    if (showCreate) item(key = "pages-create") { RvButton("CREATE PARTY", onClick = onCreate, leadingSymbol = "plus", height = 48.dp) }
    list.error?.let { error -> item(key = "pages-error") { RvBanner("Couldn't load the party pages. $error") } }
    if (!list.loaded && list.error == null) {
        item(key = "pages-loading") {
            Box(Modifier.fillMaxWidth().padding(RvSpace.l), contentAlignment = Alignment.Center) { RvLoader(height = 20.dp, barWidth = 3.dp) }
        }
    }
    items(rows, key = { "page-${it.id}" }) { row ->
        RvCard(Modifier.fillMaxWidth(), onClick = { onEdit(row.id) }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                    Eyebrow("${Fmt.dateBadge(row.startsAt)} · ${Fmt.time(row.startsAt)}")
                    Text(row.name, style = RvType.titleM, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${row.venue}, ${row.city}", style = RvType.bodyS, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    Chip(
                        partyStatusLabel(row.status),
                        background = if (row.status == "published") Rv.Red.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.10f),
                        color = if (row.status == "cancelled") Rv.TextMuted else Rv.Text,
                    )
                    TextAction("Edit", onClick = { onEdit(row.id) })
                }
            }
        }
    }
}

@Composable
private fun GrandTotal(parties: List<PartyTotals>) {
    RvCard(Modifier.fillMaxWidth()) {
        Eyebrow("All parties")
        RaveTokenAmount(grandTotal(parties), numberStyle = RvType.displayL, unitStyle = RvType.monoS, modifier = Modifier.padding(top = RvSpace.s))
        Text(
            "${parties.size} ${if (parties.size == 1) "party" else "parties"}",
            style = RvType.bodyS,
            color = Rv.TextMuted,
            modifier = Modifier.padding(top = RvSpace.xs),
        )
    }
}

@Composable
private fun PartyCard(party: PartyTotals, onClick: () -> Unit) {
    RvCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                partyDate(party.startsAt)?.let { Eyebrow(it) }
                Text(party.name, style = RvType.titleM, color = Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val admins = party.admins.count { it.isPartyAdmin }
                Text(
                    "$admins ${if (admins == 1) "admin" else "admins"} · ${party.admitted}" +
                        (if (party.expected > 0) " / ${party.expected}" else "") + " inside",
                    style = RvType.bodyS,
                    color = Rv.TextMuted,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                RaveTokenAmount(party.total, color = Rv.Text, unitColor = Rv.TextMuted)
                if (party.status != "open") Chip(party.status)
            }
        }
    }
}

/** One party: header, TAKE PAYMENT, party total, the team ranked by takings, and super admin controls. */
@Composable
private fun PartyScreen(eid: Int, store: OrganizerStore, onBack: () -> Unit) {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val overview = store.overview
    val party = overview?.parties?.firstOrNull { it.eid == eid }
    val manage = overview != null && canManageAdmins(overviewRole(overview))

    var email by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<AdminTotal?>(null) }

    fun setAdmin(address: String, add: Boolean, onDone: () -> Unit = {}) {
        if (busy) return
        busy = true
        message = null
        // The session scope: the change finishes even if this screen goes away.
        session.scope.launch {
            val problem = try { store.setAdmin(eid, address, add) } finally { busy = false }
            messageIsError = problem != null
            message = problem ?: if (add) "Added ${address.trim()}." else "Removed ${address.trim()}."
            if (problem == null && add) email = ""
            onDone()
        }
    }

    OrganizerScaffold(party?.name ?: "Party", store, onBack = onBack) {
        if (party == null) {
            item(key = "missing") {
                RvEmptyState(symbol = "party.popper", title = "Party not found", message = OrganizerMessages.forCode("NOT_FOUND"))
            }
            return@OrganizerScaffold
        }
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                partyDate(party.startsAt)?.let { Eyebrow(it) }
                Text(party.name, style = RvType.displayM, color = Rv.Text)
                if (party.status != "open") Chip(party.status, Modifier.padding(top = RvSpace.xs))
            }
        }
        item(key = "take") {
            val open = party.status == "open"
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                RvButton("CHECK IN GUESTS", onClick = { nav.push(Route.OrganizerCheckIn(eid)) }, leadingSymbol = "person.badge.plus")
                RvButton("TAKE PAYMENT", onClick = { nav.push(Route.OrganizerTake(eid)) }, enabled = open, leadingSymbol = "qrcode", variant = RvButtonVariant.Secondary)
                if (!open) Text("This party isn't taking payments.", style = RvType.bodyS, color = Rv.TextMuted)
            }
        }
        if (session.partyList.row(party.eventRef) != null) item(key = "edit-page") {
            RvButton(
                "EDIT PARTY PAGE",
                onClick = { nav.push(Route.PartyEditor(party.eventRef)) },
                leadingSymbol = "pencil",
                height = 48.dp,
            )
        }
        item(key = "total") {
            RvCard(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Eyebrow("Party total")
                RaveTokenAmount(party.total, numberStyle = RvType.displayL, unitStyle = RvType.monoS, modifier = Modifier.padding(top = RvSpace.s))
            }
        }
        item(key = "entries") {
            RvCard(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Eyebrow("People inside")
                Text(
                    "${party.admitted}" + (if (party.expected > 0) " / ${party.expected}" else ""),
                    style = RvType.displayL,
                    color = Rv.Text,
                    modifier = Modifier.padding(top = RvSpace.s),
                )
                val throughTeam = party.admins.sumOf { it.checkedIn }
                Text(
                    if (party.expected > 0) "Checked in at the door, of ${party.expected} on paid passes. $throughTeam let in by the team below."
                    else "No paid passes yet.",
                    style = RvType.bodyS,
                    color = Rv.TextMuted,
                )
            }
        }
        item(key = "team-title") { SectionHeader("Team") }
        item(key = "team-hint") {
            Text("Payments taken and guests let in by each member.", style = RvType.bodyS, color = Rv.TextMuted)
        }
        item(key = "team") {
            if (party.admins.isEmpty()) {
                Text("No admins yet.", style = RvType.bodyS, color = Rv.TextMuted)
            } else {
                RvCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = RvSpace.l, vertical = RvSpace.xs)) {
                    party.admins.forEachIndexed { i, admin ->
                        if (i > 0) RvDivider()
                        AdminRow(
                            rank = i + 1,
                            admin = admin,
                            you = isYou(admin, session.userID),
                            onRemove = if (canRemoveAdmin(admin, manage, isYou(admin, session.userID))) ({ removing = admin }) else null,
                        )
                    }
                }
            }
        }
        if (manage) item(key = "add") {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                SectionHeader("Add to team")
                LabeledField(
                    label = "Email",
                    value = email,
                    placeholder = "name@example.com",
                    onChange = { email = it; message = null },
                    keyboard = KeyboardType.Email,
                    enabled = !busy,
                    hint = "They need a RAVERS account with this email.",
                )
                RvButton(
                    "ADD ADMIN",
                    onClick = { setAdmin(email, add = true) },
                    enabled = email.isNotBlank(),
                    loading = busy && removing == null,
                    leadingSymbol = "person.badge.plus",
                    height = 48.dp,
                )
            }
        }
        message?.let { text ->
            item(key = "message") {
                Text(
                    text,
                    style = RvType.bodyS,
                    color = if (messageIsError) Rv.RedText else Rv.Success,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }

    removing?.let { admin ->
        RvConfirmDialog(
            title = "Remove admin?",
            message = "${adminLabel(admin)} will no longer be able to take payments at ${party?.name ?: "this party"}.",
            confirmTitle = "REMOVE",
            onConfirm = {
                val address = admin.email
                if (address.isNullOrBlank()) removing = null else setAdmin(address, add = false) { removing = null }
            },
            onDismiss = { if (!busy) removing = null },
            loading = busy,
        )
    }
}

@Composable
private fun AdminRow(rank: Int, admin: AdminTotal, you: Boolean, onRemove: (() -> Unit)?) {
    val label = adminLabel(admin)
    val former = showFormerChip(admin, you)
    val last = lastPaymentLabel(admin.lastAt)
    val payments = "${admin.receipts} ${if (admin.receipts == 1L) "payment" else "payments"}"
    val entries = entriesLabel(admin.checkedIn)
    Row(
        Modifier.fillMaxWidth().padding(vertical = RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Row(
            Modifier.weight(1f).clearAndSetSemantics {
                contentDescription = listOfNotNull(
                    "Number $rank", label, if (you) "you" else null, if (former) "former admin" else null, RaveTokens.label(admin.total), payments, "let in $entries", last,
                ).joinToString(", ")
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Text("%02d".format(rank), style = RvType.mono, color = Rv.TextDim)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    Text(
                        label,
                        style = RvType.titleS,
                        color = Rv.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (you) Chip("You", background = Rv.Red.copy(alpha = 0.18f))
                    if (former) Chip("Former", color = Rv.TextMuted)
                }
                Text(
                    listOfNotNull(entries, payments, last).joinToString(" · "),
                    style = RvType.bodyS,
                    color = Rv.TextMuted,
                    maxLines = 1,
                )
            }
            RaveTokenAmount(admin.total, color = Rv.Text, unitColor = Rv.TextMuted)
        }
        if (onRemove != null) {
            CircleIconButton("trash", size = 32.dp, iconSize = 16.dp, contentDescription = "Remove $label", onClick = onRemove)
        }
    }
}
