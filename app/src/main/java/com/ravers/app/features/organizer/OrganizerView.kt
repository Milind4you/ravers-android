package com.ravers.app.features.organizer

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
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
import com.ravers.app.core.components.RvFeatureRow
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.LocalToaster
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
import com.ravers.app.core.components.RvMenuCard
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvSwitch
import com.ravers.app.core.components.RvTag
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SkeletonLine
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.AdminTotal
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.PartyTotals
import com.ravers.app.core.wallet.PassState
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.features.profile.LabeledField
import com.ravers.app.features.wallet.walletVisible
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/*
 * Organizer tools: everyone who runs parties sees their parties' takings and takes payments; a super admin sees
 * every party. What is about all of RAVERS.IN (alerts, earnings, passes, people) lives in Organizers, for super
 * admins only (HostAdminViews). The server decides who sees what (organizer_overview) and who may change what
 * (PartyRights.kt); the app only hides controls a caller could not use. Polls every 5 s while the screen is
 * resumed, plus pull to refresh.
 */

/** Font scale from which staff rows stack their trailing amount under the text (as RvOrderCard does). */
private const val STAFF_STACK_SCALE = 1.5f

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

/** The party pages on the caller's board: every page for a super admin, else those of the teams they are on. */
fun ownPartyRows(role: WalletRole, rows: List<PartyRow>, overview: OrganizerOverview): List<PartyRow> {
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
    else -> overview.parties.any { it.eventRef == id && canEditParty(role, it) }
}

/** Every party's takings together (the super admin's grand total). */
fun grandTotal(parties: List<PartyTotals>): Long = parties.sumOf { it.total }

/** Whether [admin] is the signed-in account (user ids compare without case). */
fun isYou(admin: AdminTotal, userID: String): Boolean = admin.userId.equals(userID, ignoreCase = true)

/** The admin's name, or their email when they have none, or "Deleted account" when neither is left. */
fun adminLabel(admin: AdminTotal): String =
    admin.name?.trim()?.takeIf { it.isNotEmpty() }
        ?: admin.email?.trim()?.takeIf { it.isNotEmpty() }
        ?: "Deleted account"

/**
 * Remove is offered only to someone who can manage the team ([manage]), only on a current party admin of the party
 * (others are listed because they took payments there; removing them changes nothing) and only when there is an
 * email to remove by. The organizer can be removed only by a super admin.
 */
fun canRemoveAdmin(admin: AdminTotal, manage: Boolean, you: Boolean = false, superAdmin: Boolean = false): Boolean =
    manage && admin.isPartyAdmin && !admin.email.isNullOrBlank() && !you && (superAdmin || !admin.isOrganizer)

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
    startsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { Fmt.partyDate(it) }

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
            }
        }
    }
    if (single != null) {
        PartyScreen(single, store, onBack = { nav.pop() })
        return
    }
    val superAdmin = role == WalletRole.SuperAdmin
    val toaster = LocalToaster.current
    val deletion = remember(session, store) {
        PartyDeletion(session.partyEditing) {
            partyList.refresh()
            store.refresh()
            PartyRepository.refresh()
        }
    }
    OrganizerScaffold("Organizer", store, onBack = { nav.pop() }) {
        if (overview == null || role == null) return@OrganizerScaffold
        val pages = ownPartyRows(role, partyList.rows, overview)
        val now = Clock.System.now()
        val board = organizerBoard(overview.parties, pages, now)
        val create = canCreateParty(role, overview)
        if (create) item(key = "create") {
            RvButton("Create party", onClick = { nav.push(Route.PartyEditor(null)) }, leadingSymbol = "rv.add", variant = RvButtonVariant.Outline)
        }
        partyList.error?.let { error -> item(key = "pages-error") { RvBanner("Couldn't load the party pages. $error") } }
        if (board.isEmpty()) {
            if (!partyList.loaded && partyList.error == null) {
                item(key = "pages-loading") { SkeletonRows(2) }
            } else {
                item(key = "empty") {
                    RvEmptyState(
                        symbol = "party.popper",
                        title = "No parties yet",
                        message = if (overview.hasPartyPass) {
                            "Use Create party to add yours. You can create one party with your pass."
                        } else {
                            "Your parties show here once RAVERS.IN makes you an admin of one, or publishes a party you hosted."
                        },
                    )
                }
            }
            item(key = "host") { HostPartyRow { nav.push(Route.HostRave) } }
            return@OrganizerScaffold
        }
        // Tonight first, so the door is one tap away; then Upcoming, Drafts and Past.
        PartyPhase.entries.forEach { phase ->
            val section = board.filter { it.phase == phase }
            if (section.isEmpty()) return@forEach
            item(key = "title-$phase") { RvSectionHeader(phaseTitle(phase), top = RvSpace.l, bottom = 0.dp) }
            items(section, key = { "party-${it.key}" }) { p ->
                BoardCard(
                    p,
                    onNow = isOnNow(p, now),
                    onOpen = {
                        when {
                            p.eid != null -> nav.push(Route.OrganizerParty(p.eid))
                            p.pageId != null -> nav.push(Route.PartyEditor(p.pageId))
                        }
                    },
                    onEdit = p.pageId?.takeIf { canOpenEditor(role, overview, it) }?.let { id -> { nav.push(Route.PartyEditor(id)) } },
                    onCheckIn = p.eid?.let { eid -> { nav.push(Route.OrganizerCheckIn(eid)) } },
                    onTake = p.eid?.let { eid -> { nav.push(Route.OrganizerTake(eid)) } },
                    onSales = p.totals?.takeIf { canEditParty(role, it) }?.let { t -> { nav.push(Route.OrganizerSales(t.eid)) } },
                    onDelete = p.pageId?.takeIf { superAdmin }?.let { id -> { deletion.ask(id, p.name, hasPaidPasses = (p.totals?.expected ?: 0) > 0) } },
                )
            }
        }
        item(key = "host") { HostPartyRow { nav.push(Route.HostRave) } }
    }
    deletion.prompt?.let { prompt ->
        RvConfirmDialog(
            title = prompt.title,
            message = prompt.message,
            confirmTitle = prompt.confirmTitle,
            dismissTitle = "Keep party",
            // The session scope: a refund that has started finishes even if this screen goes away.
            onConfirm = { session.scope.launch { if (deletion.confirm()) toaster?.show("${prompt.name} was deleted.") } },
            onDismiss = { deletion.dismiss() },
            loading = deletion.busy,
        )
    }
}

/** Everyone in Organizer can send another party for review. */
@Composable
private fun HostPartyRow(onClick: () -> Unit) =
    RvFeatureRow(RvIcons.of("party.popper"), "Host a Party", "Send a new party for review", onClick = onClick, modifier = Modifier.padding(top = RvSpace.s))

/** Super admin: gives someone a pass to create one party. */
@Composable
internal fun PartyPassForm(store: OrganizerStore) {
    val session = LocalSession.current
    var email by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun give(address: String) {
        if (busy) return
        busy = true
        message = null
        session.scope.launch {
            val problem = try { store.setPass(address, enabled = true) } finally { busy = false }
            messageIsError = problem != null
            message = problem ?: "${address.trim()} can now create one party."
            if (problem == null) email = ""
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            RvSectionHeader(
                "Let someone create a party",
                subtitle = "They get a pass for one party. They can edit and publish it; only you can cancel it.",
                top = RvSpace.l,
                bottom = 0.dp,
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
                "Allow one party",
                onClick = { give(email) },
                enabled = email.isNotBlank(),
                loading = busy,
                leadingSymbol = "ticket",
                disabledReason = if (email.isBlank() && !busy) "Enter the organizer's email first" else null,
            )
            message?.let {
                Text(
                    it,
                    style = RvType.label,
                    color = if (messageIsError) Rv.RedText else Rv.Success,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        store.passesError?.let { RvBanner("Couldn't load the passes. $it") }
    }
}

/**
 * Super admin: everyone who can run parties (party teams and party pass holders) in one list. Adding someone to a
 * party's team stays on that party's screen.
 */
@Composable
internal fun PeopleSection(store: OrganizerStore, parties: List<PartyTotals>) {
    val session = LocalSession.current
    val toaster = LocalToaster.current
    var busy by remember { mutableStateOf(false) }
    val people = organizerPeople(parties, store.passes)
    var removing by remember { mutableStateOf<OrganizerPerson?>(null) }

    fun takeBack(address: String) {
        if (busy) return
        busy = true
        session.scope.launch {
            val problem = try { store.setPass(address, enabled = false) } finally { busy = false }
            if (problem != null) toaster?.show(problem, RvToastKind.Error) else toaster?.show("Took back the pass of ${address.trim()}.")
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        RvSectionHeader("People who run parties", top = RvSpace.l, bottom = 0.dp)
        if (people.isEmpty()) {
            Text("Nobody yet. Give someone a pass above, or add them to a party's team.", style = RvType.label, color = Rv.TextMuted)
        } else {
            Text("To add someone to a party's team, open the party in Organizer tools.", style = RvType.label, color = Rv.TextMuted)
            RvMenuCard {
                people.forEachIndexed { i, person ->
                    if (i > 0) RvDivider()
                    PersonRow(person, onRemove = if (canRemoveOrganizer(organizerAccess(parties, store.passes, person.userId), person.userId, session.userID)) ({ removing = person }) else null, onTakeBack = person.pass?.takeIf { it.state == PassState.Unused }?.email?.let { a -> { takeBack(a) } })
                }
            }
        }
    }
    removing?.let { p -> RemoveOrganizerDialog(store, p.userId, personLabel(p), onDone = { removing = null }) }
}

/** Remove shows only for somebody with access left, and never for the signed-in account itself. */
fun canRemoveOrganizer(access: OrganizerAccess, userId: String, me: String): Boolean =
    !access.isEmpty && !userId.equals(me, ignoreCase = true)

/** Asks, then takes [userId] off every party team ([OrganizerStore.removeOrganizer]). */
@Composable
internal fun RemoveOrganizerDialog(store: OrganizerStore, userId: String, name: String, onDone: () -> Unit) {
    val session = LocalSession.current
    val toaster = LocalToaster.current
    var busy by remember { mutableStateOf(false) }
    val access = organizerAccess(store.overview?.parties.orEmpty(), store.passes, userId)
    // Kept while the change runs, so the text doesn't shrink as the parties drop off.
    val message = remember(userId) { removeOrganizerMessage(name, access) }
    RvConfirmDialog(
        title = "Remove $name?",
        message = message,
        confirmTitle = "Remove organizer",
        loading = busy,
        onDismiss = { if (!busy) onDone() },
        onConfirm = {
            if (!busy) {
                busy = true
                session.scope.launch {
                    val problem = try { store.removeOrganizer(userId) } finally { busy = false }
                    if (problem == null) toaster?.show("$name was removed.") else toaster?.show(problem, RvToastKind.Error)
                    onDone()
                }
            }
        },
    )
}

@Composable
private fun PersonRow(person: OrganizerPerson, onRemove: (() -> Unit)?, onTakeBack: (() -> Unit)?) {
    val label = personLabel(person)
    val passLine = person.pass?.let { pass ->
        when (pass.state) {
            PassState.Unused -> "Party pass not used yet"
            PassState.Used -> "Created ${pass.usedPartyName ?: pass.usedParty ?: "a party"} with a pass"
            PassState.Revoked -> "Party pass taken back"
        }
    }
    val adminLine = if (person.adminOf.isEmpty()) null else "Team of ${person.adminOf.joinToString(", ")}"
    Row(
        Modifier.fillMaxWidth().padding(vertical = RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(label, style = RvType.body, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (person.name != null && person.email != null) {
                Text(person.email, style = RvType.caption, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            listOfNotNull(adminLine, passLine).forEach {
                Text(it, style = RvType.caption, color = Rv.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onTakeBack != null) {
            TextAction("Take back", onClick = onTakeBack, destructive = true, contentDescription = "Take back the pass of $label")
        } else if (onRemove != null) {
            TextAction("Remove", onClick = onRemove, destructive = true, contentDescription = "Remove $label")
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
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun OrganizerScaffold(
    title: String,
    store: OrganizerStore,
    onBack: () -> Unit,
    list: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    fun refresh() {
        if (refreshing) return
        scope.launch {
            refreshing = true
            try {
                store.refresh()
            } finally { refreshing = false }
        }
    }
    val overview = store.overview
    val error = store.error
    Column(Modifier.fillMaxSize().background(Rv.Background).imePadding()) {
        RvTopBar(onBack = onBack, title = title)
        when {
            overview == null && error != null -> RvErrorState(error, onRetry = ::refresh, title = "Couldn't load your parties")
            overview == null -> OrganizerSkeleton()
            else -> {
                // A failed poll keeps the last totals on screen, marked as stale. The mark waits until the keyboard is
                // closed: coming in above the list, it would push the field somebody is typing in under the keyboard.
                if (error != null && !WindowInsets.isImeVisible) StaleNotice("Couldn't refresh. Showing the last totals. $error", Modifier.align(Alignment.CenterHorizontally), onRetry = ::refresh)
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
                        state = list,
                        contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxxl),
                        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

/**
 * "Couldn't refresh", above a list that keeps its last contents. As the list's own first line nobody would see it:
 * a list holds what is on screen in place, so a line added before that sits out of sight until somebody scrolls up.
 */
@Composable
internal fun StaleNotice(message: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    RvBanner(
        message,
        modifier.widthIn(max = 560.dp).padding(horizontal = RvSpace.gutter, vertical = RvSpace.s),
        symbol = "rv.offline",
        actionTitle = if (onRetry != null) "Try again" else null,
        onAction = onRetry,
    )
}

/** The editor's chip for a party status: "Draft", "Live", "Cancelled". */
fun partyStatusLabel(status: String): String = when (status) {
    "published" -> "Live"
    "cancelled" -> "Cancelled"
    else -> "Draft"
}

/** What every party took together (Organizers, super admins). */
@Composable
internal fun GrandTotal(parties: List<PartyTotals>) {
    RvCard(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Text("All parties", style = RvType.body, color = Rv.Text)
                Text(
                    "${parties.size} ${if (parties.size == 1) "party" else "parties"}",
                    style = RvType.caption,
                    color = Rv.TextDim,
                )
            }
            RaveTokenAmount(grandTotal(parties), color = Rv.Text, unitColor = Rv.TextMuted)
        }
    }
}

/**
 * One party on the board. The card opens the party (or its editor when it has no takings yet). Tonight's parties
 * carry Check in and Take payment right on the card; every party with a page has Edit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoardCard(
    p: BoardParty,
    onOpen: () -> Unit,
    onEdit: (() -> Unit)?,
    onCheckIn: (() -> Unit)?,
    onTake: (() -> Unit)?,
    onSales: (() -> Unit)?,
    onNow: Boolean = false,
    onDelete: (() -> Unit)? = null,
) {
    val t = p.totals
    val tonight = p.phase == PartyPhase.Tonight
    // The tag gets the red live dot only while the party is actually on; it is spoken too.
    val tagLabel = boardStatusLabel(p)
    val tagSpoken = if (onNow) "$tagLabel, on now" else tagLabel
    val past = p.phase == PartyPhase.Past
    // At large font sizes the tag and takings move under the name, so the name keeps the card's full width.
    val stack = LocalDensity.current.fontScale >= STAFF_STACK_SCALE
    val showTotal = t != null && p.phase != PartyPhase.Draft
    RvCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Text(p.name, style = RvType.bodyStrong, color = if (past) Rv.TextMuted else Rv.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                p.startsAt?.let { Text(Fmt.partyDate(it), style = RvType.label, color = Rv.TextMuted, maxLines = 2) }
                p.venue?.let { Text(it, style = RvType.caption, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (stack) {
                    FlowRow(
                        Modifier.padding(top = RvSpace.xs),
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                        verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
                    ) {
                        RvTag(tagLabel, Modifier.align(Alignment.CenterVertically), dot = onNow, contentDescription = tagSpoken)
                        if (showTotal) RaveTokenAmount(t!!.total, color = Rv.Text, unitColor = Rv.TextMuted)
                    }
                }
            }
            if (!stack) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                    // Status as a 2b tag (words, not colour). Red here is the live dot while the party is on
                    // and the Check in button.
                    RvTag(tagLabel, dot = onNow, contentDescription = tagSpoken)
                    if (showTotal) RaveTokenAmount(t!!.total, color = Rv.Text, unitColor = Rv.TextMuted)
                }
            }
        }
        if (t != null && p.phase != PartyPhase.Draft) {
            Spacer(Modifier.height(RvSpace.m))
            InsideLine(t.admitted, t.expected)
            val admins = t.admins.count { it.isPartyAdmin }
            Text(
                if (admins == 0) "No team yet" else "${Fmt.count(admins, "person", "people")} on the team",
                style = RvType.caption,
                color = Rv.TextDim,
                modifier = Modifier.padding(top = RvSpace.s),
            )
        }
        if (tonight && onCheckIn != null) {
            Spacer(Modifier.height(RvSpace.m))
            RvButton("Check in guests", onClick = onCheckIn, leadingSymbol = "rv.qr")
            if (onTake != null) {
                val open = t?.status == "open"
                Spacer(Modifier.height(RvSpace.s))
                RvButton(
                    "Take payment",
                    onClick = onTake,
                    enabled = open,
                    leadingSymbol = "rv.shop",
                    variant = RvButtonVariant.Secondary,
                    disabledReason = if (!open) "This party isn't taking payments." else null,
                )
            }
        }
        val showSales = onSales != null && p.phase != PartyPhase.Draft
        if (onEdit != null || showSales) {
            Row(Modifier.fillMaxWidth().padding(top = RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
                if (showSales) TextAction("Sales", onClick = onSales!!, trailingSymbol = "rv.chevron.right", contentDescription = "Sales of ${p.name}")
                if (onDelete != null && !stack) TextAction("Delete", onClick = onDelete, destructive = true, contentDescription = "Delete ${p.name}")
                Spacer(Modifier.weight(1f))
                if (onEdit != null) TextAction(if (p.phase == PartyPhase.Draft) "Edit draft" else "Edit page", onClick = onEdit, trailingSymbol = "rv.chevron.right", contentDescription = "Edit ${p.name}")
            }
        }
        // At large font sizes the row above is full.
        if (onDelete != null && stack) TextAction("Delete", onClick = onDelete, destructive = true, contentDescription = "Delete ${p.name}")
    }
}

/** One party: header, TAKE PAYMENT, party total, the team ranked by takings, and what the caller may change. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun PartyScreen(eid: Int, store: OrganizerStore, onBack: () -> Unit) {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val toaster = LocalToaster.current
    val overview = store.overview
    val party = overview?.parties?.firstOrNull { it.eid == eid }
    val role = overview?.let(::overviewRole) ?: WalletRole.User
    val manage = party != null && canManageTeam(role, party)
    val edits = party != null && canEditParty(role, party)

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
            if (problem != null && !add) {
                // The answers show under "Add admin", which can be a long way down the list from the person's row.
                toaster?.show(problem, RvToastKind.Error)
            } else {
                messageIsError = problem != null
                message = problem ?: if (add) "Added ${address.trim()}." else "Removed ${address.trim()}."
            }
            if (problem == null && add) email = ""
            onDone()
        }
    }

    fun setCanEdit(admin: AdminTotal, on: Boolean) {
        session.scope.launch {
            store.setCanEdit(eid, admin.userId, on)?.let { toaster?.show(it, RvToastKind.Error) }
        }
    }

    // The answer comes in under the button, usually past the bottom edge: scroll to it. The keyboard closing and
    // "Couldn't refresh" coming in above the list move it again, so follow it until somebody scrolls the list.
    val list = rememberLazyListState()
    val answer = remember { BringIntoViewRequester() }
    var follow by remember(message) { mutableStateOf(message != null) }
    LaunchedEffect(message) {
        list.interactionSource.interactions.first { it is DragInteraction.Start }
        follow = false
    }
    val typing = WindowInsets.isImeVisible
    LaunchedEffect(message, typing, store.error) {
        if (!follow || typing) return@LaunchedEffect
        withFrameNanos { } // everything is in its new place from the next frame on
        answer.bringIntoView()
    }

    // The party name is the Display M header below, so the bar says what the screen is, not the name again.
    OrganizerScaffold("Party", store, onBack = onBack, list = list) {
        if (party == null) {
            item(key = "missing") {
                RvEmptyState(symbol = "party.popper", title = "Party not found", message = OrganizerMessages.forCode("NOT_FOUND"))
            }
            return@OrganizerScaffold
        }
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                // Shown as typed (Title case rule): display styles no longer uppercase names.
                Text(party.name, style = RvType.displayM, color = Rv.Text)
                partyDate(party.startsAt)?.let { Text(it, style = RvType.label, color = Rv.TextMuted) }
                if (party.status != "open") RvTag(statusText(party.status), Modifier.padding(top = RvSpace.xs))
            }
        }
        item(key = "take") {
            val open = party.status == "open"
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                RvButton("Check in guests", onClick = { nav.push(Route.OrganizerCheckIn(eid)) }, leadingSymbol = "rv.qr")
                RvButton(
                    "Take payment",
                    onClick = { nav.push(Route.OrganizerTake(eid)) },
                    enabled = open,
                    leadingSymbol = "rv.shop",
                    variant = RvButtonVariant.Secondary,
                    disabledReason = if (!open) "This party isn't taking payments." else null,
                )
            }
        }
        if (edits) item(key = "sales") {
            RvButton(
                "Ticket sales",
                onClick = { nav.push(Route.OrganizerSales(eid)) },
                variant = RvButtonVariant.Outline,
                leadingSymbol = "ticket",
            )
        }
        if (edits && session.partyList.row(party.eventRef) != null) item(key = "edit-page") {
            RvButton(
                "Edit party page",
                onClick = { nav.push(Route.PartyEditor(party.eventRef)) },
                variant = RvButtonVariant.Outline,
                leadingSymbol = "pencil",
            )
        }
        item(key = "total") {
            RvCard(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    Text("Party total", style = RvType.body, color = Rv.Text, modifier = Modifier.weight(1f))
                    RaveTokenAmount(party.total, color = Rv.Text, unitColor = Rv.TextMuted)
                }
            }
        }
        item(key = "entries") {
            RvCard(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                InsideLine(party.admitted, party.expected)
                val throughTeam = party.admins.sumOf { it.checkedIn }
                Text(
                    if (party.expected > 0) "Checked in at the door, of ${party.expected} on paid passes. $throughTeam let in by the team below."
                    else "No paid passes yet.",
                    style = RvType.caption,
                    color = Rv.TextDim,
                    modifier = Modifier.padding(top = RvSpace.s),
                )
            }
        }
        // The hint explains the team rows, so it shows only when there are rows to explain.
        item(key = "team-title") {
            RvSectionHeader("Team", subtitle = if (party.admins.isNotEmpty()) "Payments taken and guests let in by each member." else null, top = RvSpace.l, bottom = 0.dp)
        }
        item(key = "team") {
            if (party.admins.isEmpty()) {
                Text("No admins yet.", style = RvType.label, color = Rv.TextMuted)
            } else {
                RvMenuCard {
                    party.admins.forEachIndexed { i, admin ->
                        if (i > 0) RvDivider()
                        AdminRow(
                            rank = i + 1,
                            admin = admin,
                            you = isYou(admin, session.userID),
                            onRemove = if (canRemoveAdmin(admin, manage, isYou(admin, session.userID), role == WalletRole.SuperAdmin)) ({ removing = admin }) else null,
                            edit = editControl(admin, manage),
                            canEdit = store.canEditShown(eid, admin),
                            savingEdit = store.savingEdit(eid, admin.userId),
                            onCanEdit = { setCanEdit(admin, it) },
                        )
                    }
                }
            }
        }
        if (manage) item(key = "add") {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                RvSectionHeader("Add to team", top = RvSpace.l, bottom = 0.dp)
                LabeledField(
                    label = "Email",
                    value = email,
                    placeholder = "name@example.com",
                    onChange = { email = it; message = null },
                    keyboard = KeyboardType.Email,
                    enabled = !busy,
                    hint = "They need a RAVERS account with this email. They can check in guests and take payments. Turn on Can edit party to let them change it too.",
                )
                RvButton(
                    "Add admin",
                    onClick = { setAdmin(email, add = true) },
                    variant = RvButtonVariant.Secondary,
                    enabled = email.isNotBlank(),
                    loading = busy && removing == null,
                    leadingSymbol = "rv.add",
                    disabledReason = if (email.isBlank() && !busy) "Enter their email first" else null,
                )
                message?.let { text ->
                    Text(
                        text,
                        style = RvType.label,
                        color = if (messageIsError) Rv.RedText else Rv.Success,
                        // Scrolled to together with its padding, so the line doesn't end up right on the bottom edge.
                        modifier = Modifier.bringIntoViewRequester(answer).padding(top = RvSpace.xs, bottom = RvSpace.l)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }

    removing?.let { admin ->
        RvConfirmDialog(
            title = "Remove admin?",
            message = "${adminLabel(admin)} will no longer be able to take payments at ${party?.name ?: "this party"}.",
            confirmTitle = "Remove",
            onConfirm = {
                val address = admin.email
                if (address.isNullOrBlank()) removing = null else setAdmin(address, add = false) { removing = null }
            },
            onDismiss = { if (!busy) removing = null },
            loading = busy,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdminRow(
    rank: Int,
    admin: AdminTotal,
    you: Boolean,
    onRemove: (() -> Unit)?,
    edit: EditControl = EditControl.None,
    canEdit: Boolean = false,
    savingEdit: Boolean = false,
    onCanEdit: (Boolean) -> Unit = {},
) {
    val label = adminLabel(admin)
    val former = showFormerChip(admin, you)
    val last = lastPaymentLabel(admin.lastAt)
    val payments = "${admin.receipts} ${if (admin.receipts == 1L) "payment" else "payments"}"
    val entries = entriesLabel(admin.checkedIn)
    // At large font sizes the takings move under the name, so the name and its tags keep the row's width.
    val stack = LocalDensity.current.fontScale >= STAFF_STACK_SCALE
    Column(Modifier.fillMaxWidth().padding(vertical = RvSpace.m)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Row(
                Modifier.weight(1f).clearAndSetSemantics {
                    contentDescription = listOfNotNull(
                        "Number $rank", label, if (you) "you" else null, if (admin.isOrganizer) "organizer" else null, if (edit == EditControl.Tag) "can edit" else null, if (former) "former admin" else null, RaveTokens.label(admin.total), payments, "let in $entries", last,
                    ).joinToString(", ")
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
            ) {
                Text("$rank", style = RvType.mono, color = Rv.TextDim, modifier = Modifier.widthIn(min = 20.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                    // Flow, not Row: a tag that doesn't fit drops under the name instead of cutting it to a few letters.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                        verticalArrangement = Arrangement.spacedBy(RvSpace.xxs),
                    ) {
                        Text(
                            label,
                            style = RvType.body,
                            color = Rv.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                        if (you) RvTag("You", Modifier.align(Alignment.CenterVertically))
                        if (admin.isOrganizer) RvTag("Organizer", Modifier.align(Alignment.CenterVertically))
                        if (edit == EditControl.Tag) RvTag("Can edit", Modifier.align(Alignment.CenterVertically))
                        if (former) RvTag("Former", Modifier.align(Alignment.CenterVertically))
                    }
                    Text(
                        listOfNotNull(entries, payments, last).joinToString(" · "),
                        style = RvType.caption,
                        color = Rv.TextDim,
                        maxLines = if (stack) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (stack) RaveTokenAmount(admin.total, color = Rv.Text, unitColor = Rv.TextMuted)
                }
                if (!stack) RaveTokenAmount(admin.total, color = Rv.Text, unitColor = Rv.TextMuted)
            }
            if (onRemove != null) {
                CircleIconButton("trash", tint = Rv.RedText, contentDescription = "Remove $label", onClick = onRemove)
            }
        }
        if (edit == EditControl.Switch) Row(
            // Under the name: the rank's width and the gap after it.
            Modifier.fillMaxWidth().padding(start = 20.dp + RvSpace.m),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Text("Can edit party", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.weight(1f).clearAndSetSemantics { })
            RvSwitch(canEdit, onCheckedChange = onCanEdit, enabled = !savingEdit, contentDescription = "$label can edit party")
        }
    }
}

/** "Closed", "Paused": the raw party status in sentence case. */
private fun statusText(status: String): String = status.replace('_', ' ').replaceFirstChar { it.uppercase() }

/** "6 of 8 inside" in plain text over a thin 3dp bar (bone done, bone 20% to go). No stat block. */
@Composable
internal fun InsideLine(admitted: Int, expected: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Text(
            if (expected > 0) "$admitted of $expected inside" else "$admitted inside",
            style = RvType.label.copy(fontFeatureSettings = "tnum"),
            color = Rv.Text,
        )
        if (expected > 0) {
            val fraction = (admitted.toFloat() / expected).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RvRadius.pill).background(Rv.Text.copy(alpha = 0.2f))) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(RvRadius.pill).background(Rv.Text))
            }
        }
    }
}

/** Loading: row-shaped skeletons in the list's own shapes (static under reduced motion, handled by [Skeleton]). */
@Composable
private fun OrganizerSkeleton() {
    Column(
        Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.s),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        SkeletonLine(Modifier.fillMaxWidth(0.4f), height = 18.dp)
        SkeletonRows(4)
    }
}

@Composable
internal fun SkeletonRows(n: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
        repeat(n) { StaffCardSkeleton() }
    }
}
