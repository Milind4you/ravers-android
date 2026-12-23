package com.ravers.app.features.profile

import androidx.compose.foundation.lazy.rememberLazyListState
import com.ravers.app.features.onboarding.tourSpot
import com.ravers.app.features.onboarding.TourSpot
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.MicExternalOn
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.BuildConfig
import com.ravers.app.app.AppTab
import com.ravers.app.app.LocalAppNavigator
import com.ravers.app.app.LocalAuth
import com.ravers.app.app.LocalMatches
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.LocalTabBarInset
import com.ravers.app.core.components.QrImage
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvEyebrow
import com.ravers.app.core.components.RvFeatureRow
import com.ravers.app.core.components.RvHeaderIconButton
import com.ravers.app.core.components.RvIconTile
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvListRow
import com.ravers.app.core.components.RvMembershipCard
import com.ravers.app.core.components.RvMenuCard
import com.ravers.app.core.components.RvRootTopBar
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvSpinner
import com.ravers.app.core.components.ScanBoost
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.SkeletonLine
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rvEntrance
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.features.feedback.FeedbackStatus
import com.ravers.app.features.feedback.feedbackRowLine
import com.ravers.app.features.organizer.hostPendingLine
import com.ravers.app.features.organizer.organizerMenuVisible
import androidx.compose.runtime.collectAsState
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.features.party.heldPassEvent
import com.ravers.app.features.party.scheduledDate
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.wallet.walletVisible
import com.ravers.app.services.DjApplicationService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

@Composable
fun ProfileView() {
    val vault = LocalVault.current
    val matches = LocalMatches.current
    val model = LocalProfile.current
    val auth = LocalAuth.current
    val tour = LocalSession.current.tour
    val nav = LocalNavigator.current
    val appNav = LocalAppNavigator.current
    val scope = rememberCoroutineScope()
    var openTicketID by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    // Organizer (party admins and super admins): the role comes from the server (wallet_role()); the wallet
    // store is only touched when the wallet is visible at all. The Staff till and Receive Tokens screens stay
    // in the app but have no menu entry.
    val walletShown = BuildConfig.WALLET_ENABLED && walletVisible()
    val walletStore = if (walletShown) LocalSession.current.wallet else null
    LaunchedEffect(walletStore) { walletStore?.refreshRole() }
    val showOrganizer = organizerMenuVisible(walletStore?.role ?: WalletRole.User, walletVisible = walletShown)

    val superAdmin = showOrganizer && walletStore?.role == WalletRole.SuperAdmin
    val hostAdmin = LocalSession.current.hostAdmin
    val feedbackInbox = LocalSession.current.feedbackInbox
    LaunchedEffect(superAdmin) { if (superAdmin) hostAdmin.loadPending() }
    LaunchedEffect(superAdmin) {
        if (superAdmin) {
            // The row counts new messages.
            feedbackInbox.show(FeedbackStatus.New)
            feedbackInbox.refresh()
        }
    }

    // Silent refresh: the current profile stays on screen until the new one arrives.
    LaunchedEffect(Unit) { model.load(forceRefresh = true) }

    val now = Clock.System.now()
    // Curated events read their date from the catalog, not the ticket's booking-time snapshot.
    val upcoming = vault.tickets.filter { it.isActive && it.event.scheduledDate > now }.sortedBy { it.event.scheduledDate }
    val profile = model.profile
    val parties = vault.tickets.filter { it.grantsEventChat }.map { it.event.id }.distinct().size
    val crew = matches.crewCount

    // The sections rise in once, staggered, when the profile first shows (direction 3). The window
    // restarts when the profile lands, so a slow first load still gets its entrance; after it, rows
    // scrolled back into view or a return to the tab show at once.
    var entranceDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(profile != null) {
        delay(ENTRANCE_WINDOW_MS)
        entranceDone = true
    }
    val play = !entranceDone

    // The app tour: Send feedback is at the bottom, so the page goes there.
    val listState = rememberLazyListState()
    LaunchedEffect(tour.step?.spot == TourSpot.Feedback) {
        if (tour.step?.spot != TourSpot.Feedback) return@LaunchedEffect
        delay(400)
        listState.animateScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
    }

    // statusBarsPadding here consumes the inset (as on Party), so scrolled content stops below the
    // status bar and the top bar's own status bar padding resolves to zero.
    Box(Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 560.dp).fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(bottom = RvSpace.xxxl + LocalTabBarInset.current),
        ) {
            item(key = "header") {
                RvRootTopBar("Profile") {
                    RvHeaderIconButton(RvIcons.Settings, "Accounts and settings", onClick = { nav.push(Route.AccountSettings) })
                }
            }
            when {
                profile == null && model.loadError != null && !model.isLoading -> item(key = "error") {
                    RvErrorState(model.loadError ?: "", onRetry = { scope.launch { model.load(forceRefresh = true) } })
                }
                profile == null -> item(key = "skeleton") { HeaderSkeleton() }
                else -> {
                    if (model.loadError != null) item(key = "stale") {
                        RvBanner(
                            "Couldn't refresh your profile. Showing what was last synced.",
                            Modifier.padding(horizontal = RvSpace.gutter, vertical = RvSpace.s),
                            actionTitle = "Retry",
                            onAction = { scope.launch { model.load(forceRefresh = true) } },
                        )
                    }
                    // "0 / 0 / 0" reads as a placeholder, so a fresh member gets no stats row.
                    val stats = profileStats(parties, vault.count, crew)
                    item(key = "identity") {
                        IdentityCard(
                            modifier = Modifier.rvEntrance(0, play = play),
                            name = profile.displayName,
                            handle = profile.handle,
                            city = profile.city,
                            memberSince = profile.memberSince,
                            photo = profile.primaryPhoto,
                            genres = profile.genres,
                            stats = stats,
                            onEdit = { nav.push(Route.EditProfile) },
                        )
                    }
                    if (stats == null && upcoming.isEmpty()) item(key = "no-parties") {
                        // With passes already booked, "No parties yet" would contradict Upcoming below.
                        NoPartiesLine(Modifier.rvEntrance(1, play = play)) { appNav.selectTab(AppTab.Party) }
                    }
                    val missing = contactPromptTitle(profile.email, profile.phone)
                    if (missing != null) item(key = "contact") {
                        ContactPrompt(
                            missing,
                            Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.m).rvEntrance(1, play = play),
                        ) { nav.push(Route.EditProfile) }
                    }
                }
            }
            // Make the night: what you can create on RAVERS.IN, right under who you are and above Upcoming.
            // The icons carry the only red besides an unfinished-profile eyebrow; no red button on this tab.
            item(key = "make") {
                Column(
                    Modifier.padding(horizontal = RvSpace.gutter),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.m),
                ) {
                    RvSectionHeader(
                        "Make the night",
                        Modifier.rvEntrance(2, play = play),
                        subtitle = "Throw your own party or play at ours.",
                        bottom = RvSpace.xs,
                    )
                    HostRaveRow(
                        enabled = profile != null,
                        modifier = Modifier.rvEntrance(3, play = play),
                    ) { nav.push(Route.HostRave) }
                    DjApplyRow(enabled = profile != null, modifier = Modifier.rvEntrance(4, play = play)) { nav.push(Route.DjApply) }
                }
            }
            if (upcoming.isNotEmpty()) {
                item(key = "upcoming-title") {
                    RvSectionHeader(
                        "Upcoming",
                        Modifier.padding(horizontal = RvSpace.gutter).rvEntrance(5, play = play),
                        actionLabel = "All passes",
                        onAction = { appNav.showVault(VaultTab.Passes) },
                    )
                }
                items(upcoming, key = { "ticket-${it.id}" }) { ticket ->
                    UpcomingRow(
                        ticket,
                        Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.m).rvEntrance(6, play = play),
                    ) { openTicketID = ticket.id }
                }
            }
            // The lower group: organizer tools for party admins. Passes live in Upcoming ("All passes") and the Vault tab.
            if (showOrganizer) {
                item(key = "features") {
                    Column(
                        Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.xl).rvEntrance(6, play = play),
                        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
                    ) {
                        RvFeatureRow(
                            Icons.Outlined.Badge, "Organizer tools",
                            if (superAdmin) "Every party, its team and its payments" else "Take payments and see your team's totals",
                            onClick = { nav.push(Route.Organizer) },
                        )
                        if (superAdmin) {
                            RvFeatureRow(
                                RvIcons.of("doc.text"), "Party requests", hostPendingLine(hostAdmin.pending),
                                onClick = { nav.push(Route.HostRequests) },
                            )
                            RvFeatureRow(RvIcons.of("person.2"), "Organizers", "Payment alerts, earnings, party passes and everyone who hosts", onClick = { nav.push(Route.HostOrganizers) })
                            RvFeatureRow(RvIcons.of("tray"), "Feedback inbox", feedbackRowLine(feedbackInbox.newCount), onClick = { nav.push(Route.FeedbackInbox) })
                        }
                    }
                }
            }
            item(key = "settings") {
                Column(Modifier.padding(horizontal = RvSpace.gutter).rvEntrance(6, play = play)) {
                    RvSectionHeader("Settings")
                    SettingsCard(model)
                }
            }
            item(key = "menu") {
                RvMenuCard(Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.m).rvEntrance(6, play = play)) {
                    MenuRow("questionmark.circle", "Help & support", "FAQs and how to reach us") { nav.push(Route.HelpSupport) }
                    MenuDivider()
                    MenuRow("sparkles", "App tour", "Rave Bunny shows you around again") { tour.start(again = true) }
                    MenuDivider()
                    Box(Modifier.tourSpot(TourSpot.Feedback)) {
                        MenuRow("bubble.left.and.bubble.right", "Send feedback", "Tell us what to fix or build") {
                            nav.push(Route.Feedback)
                            tour.pressed(TourSpot.Feedback)
                        }
                    }
                    MenuDivider()
                    RvListRow(
                        title = if (auth.isLoading) "Signing out…" else "Sign out",
                        symbol = "rectangle.portrait.and.arrow.right",
                        showChevron = false,
                        enabled = !auth.isLoading,
                        onClick = { confirmSignOut = true },
                        trailing = if (auth.isLoading) {
                            { RvSpinner() }
                        } else null,
                    )
                }
            }
        }
    }

    if (confirmSignOut) {
        RvConfirmDialog(
            title = "Sign out?",
            message = "You'll need a new code from your email to sign back in. Your passes and profile stay saved to your account.",
            confirmTitle = "Sign out",
            // The dialog stays up with its loader until the session ends and this screen goes away.
            onConfirm = { auth.signOut() },
            onDismiss = { if (!auth.isLoading) confirmSignOut = false },
            loading = auth.isLoading,
        )
    }
    RvAlert("Settings not saved", model.errorMessage) { model.errorMessage = null }
    val openTicket = openTicketID?.let { id -> vault.tickets.firstOrNull { it.id == id } }
    if (openTicket != null) {
        RvBottomSheet(onDismiss = { openTicketID = null }, title = "Entry pass") { TicketQRSheet(openTicket) }
    }
}

/** How long after the profile shows its sections may still rise in; later rows show at once. */
private const val ENTRANCE_WINDOW_MS = 1_500L

/** Skeleton in the shape of the membership card and the Edit profile pill. */
@Composable
private fun HeaderSkeleton() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = RvSpace.gutter, vertical = RvSpace.s)
            .semantics { contentDescription = "Loading your profile" },
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Column(
            Modifier.fillMaxWidth().clip(RvRadius.shapeCard).background(Rv.Surface1).border(1.dp, Rv.Hairline10, RvRadius.shapeCard).padding(RvSpace.cardInner),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            SkeletonLine(Modifier.width(96.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Skeleton(Modifier.size(56.dp), androidx.compose.foundation.shape.CircleShape)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    SkeletonLine(Modifier.fillMaxWidth(0.8f), height = 28.dp)
                    SkeletonLine(Modifier.fillMaxWidth(0.55f))
                }
            }
            SkeletonLine(Modifier.fillMaxWidth(0.6f))
        }
        Skeleton(Modifier.fillMaxWidth().height(40.dp), RvRadius.shapePill)
    }
}

/**
 * The membership card leads the tab (filled, the one filled card here): wordmark, @handle in mono,
 * avatar, Display M name as typed, city · member since, genres. Then the [stats] row (when any count
 * is above zero) and the Edit profile pill.
 */
@Composable
internal fun IdentityCard(
    name: String,
    handle: String,
    city: String,
    memberSince: String,
    photo: ByteArray?,
    genres: List<String>,
    stats: List<ProfileStat>?,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cleanHandle = handle.trim().trimStart('@')
    val hasName = name.isNotBlank()
    // No name yet: the @handle carries the identity; never a "not set" placeholder.
    val headline = if (hasName) name else "Raver"
    val initials = monogram(if (hasName) name else cleanHandle).ifEmpty { "R" }
    val subtitle = listOfNotNull(
        city.trim().takeIf { it.isNotEmpty() },
        // ProfileService gives "New member" when there is no join date; never "member since New member".
        memberSince.trim().takeIf { it.isNotEmpty() }?.let { if (it == "New member") "new member" else "member since $it" },
    ).joinToString(" · ").ifEmpty { null }
    Column(
        modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(top = RvSpace.s, bottom = RvSpace.s),
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        RvMembershipCard(
            name = headline,
            initials = initials,
            memberNumber = cleanHandle.takeIf { it.isNotEmpty() }?.let { "@$it" },
            subtitle = subtitle,
            genres = genres.take(6),
            avatar = if (photo != null) {
                { ProfileAvatar(name, photo, Modifier.semantics { contentDescription = "Profile photo" }, size = 56.dp) }
            } else null,
        )
        stats?.let { ProfileStatsRow(it) }
        if (!hasName) TextAction("Add your name", onEdit)
        RvButton(
            "Edit profile",
            onClick = onEdit,
            variant = RvButtonVariant.Outline,
            size = RvButtonSize.Small,
            leadingSymbol = "pencil",
            fillWidth = false,
        )
    }
}

/** Shown instead of a stats line while every count is zero. */
@Composable
private fun NoPartiesLine(modifier: Modifier = Modifier, onFindOne: () -> Unit) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).heightIn(min = RvSpace.touch),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
    ) {
        Text("No parties yet", style = RvType.label, color = Rv.TextMuted)
        TextAction("Find one", onFindOne, trailingSymbol = "rv.chevron.right", contentDescription = "Find a party")
    }
}

/** One count under the membership card: the [value] big, the [label] ("parties") small. */
internal data class ProfileStat(val value: Int, val label: String)

/** Parties, items and crew for the stats row, or null while every count is zero. */
internal fun profileStats(parties: Int, items: Int, crew: Int): List<ProfileStat>? {
    if (parties == 0 && items == 0 && crew == 0) return null
    return listOf(
        ProfileStat(parties, if (parties == 1) "party" else "parties"),
        ProfileStat(items, if (items == 1) "item" else "items"),
        ProfileStat(crew, "crew"),
    )
}

/** What the contact prompt asks for, or null when email and phone are both set. */
internal fun contactPromptTitle(email: String, phone: String): String? {
    val noEmail = email.isBlank()
    val noPhone = phone.isBlank()
    return when {
        noEmail && noPhone -> "Add your email and phone"
        noEmail -> "Add your email address"
        noPhone -> "Add your phone number"
        else -> null
    }
}

/** Eyebrow on the contact prompt. */
internal const val CONTACT_PROMPT_EYEBROW = "Finish your profile"
internal const val CONTACT_PROMPT_BODY = "We send pass confirmations and receipts here."

/**
 * Stats row: three equal cells on the page (no card, so the tab gains no box), each a Display M
 * number with tabular figures over a Label Muted word, so the value reads before its label. Each
 * cell is one TalkBack stop ("3 parties").
 */
@Composable
internal fun ProfileStatsRow(stats: List<ProfileStat>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = RvSpace.s)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            stats.forEach { stat ->
                Column(
                    Modifier
                        .weight(1f)
                        .clearAndSetSemantics { contentDescription = "${stat.value} ${stat.label}" },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(RvSpace.xxs),
                ) {
                    Text("${stat.value}", style = RvType.readoutL, color = Rv.Text, maxLines = 1)
                    Text(stat.label, style = RvType.label, color = Rv.TextMuted, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/**
 * Contact prompt (2b): an outlined card with an eyebrow, the missing detail as a Title headline
 * and a Label Muted reason, plus a chevron. The whole card opens Edit profile.
 */
@Composable
internal fun ContactPrompt(missing: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    RvCard(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Column(Modifier.weight(1f)) {
                RvEyebrow(CONTACT_PROMPT_EYEBROW)
                Spacer(Modifier.height(RvSpace.m))
                Text(missing, style = RvType.title, color = Rv.Text)
                Spacer(Modifier.height(RvSpace.xs))
                Text(CONTACT_PROMPT_BODY, style = RvType.label, color = Rv.TextMuted)
            }
            Icon(RvIcons.ChevronRight, null, tint = Rv.TextDim, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun UpcomingRow(ticket: Ticket, modifier: Modifier, onOpen: () -> Unit) {
    val feed by PartyRepository.allEvents.collectAsState()
    // The party as it is now, not the copy saved when the pass was booked.
    val event = heldPassEvent(ticket, feed)
    val date = event.date
    // Outlined 2b card: Base fill, Hairline 12 ring, radius 24.
    val shape = RvRadius.shapeCard
    Row(
        modifier
            .fillMaxWidth()
            .pressable(onClickLabel = "Show pass", pressedScale = 0.98f, focusShape = shape, onClick = onOpen)
            .clip(shape)
            .background(Rv.Background)
            .border(1.dp, Rv.Hairline12, shape)
            .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.width(56.dp).clip(RvRadius.shapeThumb).background(Rv.Surface).padding(vertical = RvSpace.s),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(Fmt.pattern(date, "d"), style = RvType.readoutM, color = Rv.Text)
            Text(Fmt.pattern(date, "MMM"), style = RvType.caption, color = Rv.TextMuted)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(Fmt.displayName(event.name), style = RvType.bodyStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${Fmt.partyDate(date)} · ${ticket.tier.name}" + if (ticket.quantity > 1) " · admits ${ticket.quantity}" else "",
                style = RvType.label,
                color = Rv.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(event.venue, style = RvType.caption, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(RvSpace.touch), contentAlignment = Alignment.Center) {
            Icon(RvIcons.Qr, null, tint = Rv.Text, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun TicketQRSheet(ticket: Ticket) {
    // Full brightness and screen kept on while the entry QR is up.
    ScanBoost()
    val code = ticket.qr ?: return
    val feed by PartyRepository.allEvents.collectAsState()
    val event = heldPassEvent(ticket, feed)
    Column(
        Modifier.fillMaxWidth().padding(bottom = RvSpace.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            Text(
                event.name,
                style = RvType.displayM,
                color = Rv.Text,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(Fmt.partyDate(event.date), style = RvType.label, color = Rv.TextMuted)
            Text(
                ticket.tier.name + if (ticket.quantity > 1) " · admits ${ticket.quantity}" else "",
                style = RvType.labelStrong,
                color = Rv.Text,
            )
        }
        QrImage(code, size = 220.dp, contentDescription = "Entry QR code for ${event.name}")
        Text(code, style = RvType.code, color = Rv.Text, textAlign = TextAlign.Center)
        Text("Show this at the door to be scanned.", style = RvType.label, color = Rv.TextMuted)
        Box(Modifier.navigationBarsPadding())
    }
}

/** "Host a rave" feature row (Make the night): opens Host a Party. Static until the profile loads. */
@Composable
internal fun HostRaveRow(enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    RvFeatureRow(
        icon = Icons.Outlined.MicExternalOn,
        title = "Host a rave",
        body = if (enabled) "Send your party for review. RAVERS.IN sets it up, then you run it." else "Available once your profile has loaded",
        onClick = if (enabled) onClick else null,
        modifier = modifier.loadingDim(enabled),
    )
}

/** Reads as disabled, not static, while the profile loads. */
private fun Modifier.loadingDim(enabled: Boolean): Modifier =
    if (enabled) this else this.alpha(0.5f).semantics { disabled() }

/** "Apply as a DJ": showcase on RAVERS.IN and get considered for sets. Shows the application's status once sent. */
@Composable
private fun DjApplyRow(enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    LaunchedEffect(Unit) { runCatching { DjApplicationService.mine() } }
    DjApplyFeatureRow(DjApplicationService.current?.status, enabled, modifier, onClick)
}

/** The DJ feature row for an application [status] ("pending", "approved"), or null before applying. */
@Composable
internal fun DjApplyFeatureRow(status: String?, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    RvFeatureRow(
        icon = Icons.Outlined.Headphones,
        title = if (status == null) "Apply as a DJ" else "Your DJ application",
        body = when {
            !enabled -> "Available once your profile has loaded"
            status != null -> djStatusLine(status)
            else -> "Send us a mix. Get showcased on RAVERS.IN and considered for sets at our parties."
        },
        onClick = if (enabled) onClick else null,
        modifier = modifier.loadingDim(enabled),
        // The status ("Pending", "Approved") as a tag; the body says what it means.
        tag = status?.replaceFirstChar { it.uppercase() },
    )
}

@Composable
private fun SettingsCard(model: ProfileViewModel, modifier: Modifier = Modifier) {
    var privacyOpen by rememberSaveable { mutableStateOf(false) }
    var notificationsOpen by rememberSaveable { mutableStateOf(false) }
    val ready = model.settingsReady
    // Every toggle schedules one debounced save; failures revert the toggles in the store.
    fun set(update: () -> Unit) {
        update()
        model.scheduleSettingsSave()
    }
    RvMenuCard(modifier) {
        Disclosure(Icons.Outlined.Security, "Privacy", "Ghost mode, visibility and attendance", privacyOpen, { privacyOpen = !privacyOpen }) {
            ToggleRow("Ghost mode", "Hide your profile from Partner discovery", model.ghostMode, ready) { set { model.ghostMode = it } }
            ToggleRow("Show my area", "Partners see your neighbourhood, never your address", model.showMyArea, ready) { set { model.showMyArea = it } }
            ToggleRow("Share attendance", "Crew can see which parties you hold passes for", model.shareAttendance, ready) { set { model.shareAttendance = it } }
            if (model.ghostMode) {
                Row(
                    Modifier.padding(vertical = RvSpace.xs),
                    horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(RvIcons.Info, null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
                    Text("You are invisible on Partner right now", style = RvType.caption, color = Rv.TextMuted)
                }
            }
        }
        MenuDivider()
        Disclosure(RvIcons.of("bell"), "Notifications", "Drops, party alerts and sync requests", notificationsOpen, { notificationsOpen = !notificationsOpen }) {
            ToggleRow("Drops", "New hardware and apparel releases", model.notifyDrops, ready) { set { model.notifyDrops = it } }
            ToggleRow("Party alerts", "New parties near you and lineup changes", model.notifyPartyAlerts, ready) { set { model.notifyPartyAlerts = it } }
            ToggleRow("Sync requests", "When someone wants you in their crew", model.notifySyncRequests, ready) { set { model.notifySyncRequests = it } }
        }
        if (!ready) {
            Text(
                "Settings unlock once your profile has loaded.",
                style = RvType.caption,
                color = Rv.TextMuted,
                modifier = Modifier.padding(bottom = RvSpace.m),
            )
        }
    }
}

@Composable
internal fun Disclosure(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isOpen: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val rotation by animateFloatAsState(if (isOpen) 180f else 0f, RvMotion.tween(), label = "chevron")
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .semantics { stateDescription = if (isOpen) "Expanded" else "Collapsed" }
                .pressable(pressedScale = 1f, onClickLabel = if (isOpen) "Collapse" else "Expand", onClick = onToggle)
                .padding(vertical = RvSpace.s),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RvIconTile(icon)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Text(title, style = RvType.body, color = Rv.Text)
                Text(subtitle, style = RvType.caption, color = Rv.TextDim)
            }
            Icon(RvIcons.Expand, null, tint = Rv.TextDim, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation })
        }
        AnimatedVisibility(
            isOpen,
            enter = expandVertically(RvMotion.tween()) + fadeIn(RvMotion.tween()),
            exit = shrinkVertically(RvMotion.tween()) + fadeOut(RvMotion.tween(RvMotion.FAST)),
        ) {
            Column(Modifier.padding(start = 54.dp).padding(bottom = RvSpace.s)) { content() }
        }
    }
}
