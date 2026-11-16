package com.ravers.app.features.profile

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MicExternalOn
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Icon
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
import com.ravers.app.services.DjApplicationService
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.QrImage
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.TabHeader
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.model.Ticket
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.party.scheduledDate
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.wallet.showReceiveTokens
import com.ravers.app.features.wallet.walletVisible
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

@Composable
fun ProfileView() {
    val vault = LocalVault.current
    val matches = LocalMatches.current
    val model = LocalProfile.current
    val auth = LocalAuth.current
    val nav = LocalNavigator.current
    val appNav = LocalAppNavigator.current
    val scope = rememberCoroutineScope()
    var openTicketID by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    // Wallet staff till: the compile flag short-circuits, so with it off flags are never touched.
    val showStaffTill = BuildConfig.WALLET_ENABLED && LocalSession.current.flags.showStaffTill
    // Admin Receive Tokens: the role comes from the server (wallet_role()); the wallet store is only
    // touched when the wallet is visible at all.
    val walletShown = BuildConfig.WALLET_ENABLED && walletVisible()
    val walletStore = if (walletShown) LocalSession.current.wallet else null
    LaunchedEffect(walletStore) { walletStore?.refreshRole() }
    val showReceive = showReceiveTokens(isAdmin = walletStore?.isAdmin == true, walletVisible = walletShown)

    // Silent refresh: the current profile stays on screen until the new one arrives.
    LaunchedEffect(Unit) { model.load(forceRefresh = true) }

    val now = Clock.System.now()
    // Curated events read their date from the catalog, not the ticket's booking-time snapshot.
    val upcoming = vault.tickets.filter { it.isActive && it.event.scheduledDate > now }.sortedBy { it.event.scheduledDate }
    val profile = model.profile
    val parties = vault.tickets.filter { it.grantsEventChat }.map { it.event.id }.distinct().size
    val crew = matches.crewCount

    // statusBarsPadding here consumes the inset (as on Parties), so scrolled content stops below the
    // status bar and TabHeader's own status bar padding resolves to zero.
    Box(Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 560.dp).fillMaxSize(),
            contentPadding = PaddingValues(bottom = RvSpace.xxxl),
        ) {
            item(key = "header") {
                TabHeader("Profile") {
                    CircleIconButton("gearshape", Modifier.offset(x = RvSpace.xs), contentDescription = "Accounts and settings") { nav.push(Route.AccountSettings) }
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
                            actionTitle = "RETRY",
                            onAction = { scope.launch { model.load(forceRefresh = true) } },
                        )
                    }
                    item(key = "identity") {
                        IdentityHeader(
                            name = profile.displayName,
                            handle = profile.handle,
                            city = profile.city,
                            memberSince = profile.memberSince,
                            photo = profile.primaryPhoto,
                            onEdit = { nav.push(Route.EditProfile) },
                        )
                    }
                    item(key = "stats") {
                        if (parties == 0 && vault.count == 0 && crew == 0) {
                            // With passes already booked, "No parties yet" would contradict Upcoming below.
                            if (upcoming.isEmpty()) NoPartiesLine { appNav.selectTab(AppTab.Party) }
                        } else {
                            StatReadouts(parties = parties, pieces = vault.count, crew = crew)
                        }
                    }
                    val email = profile.email.trim()
                    val phone = profile.phone.trim()
                    if (email.isEmpty() || phone.isEmpty()) item(key = "contact") {
                        ContactPrompt(email, phone) { nav.push(Route.EditProfile) }
                    }
                }
            }
            if (upcoming.isNotEmpty()) {
                item(key = "upcoming-title") {
                    SectionHeader(
                        "Upcoming",
                        Modifier.padding(start = RvSpace.gutter, end = RvSpace.gutter - RvSpace.xs, top = RvSpace.xl, bottom = RvSpace.s),
                        action = "All passes",
                        onAction = { appNav.showVault(VaultTab.Passes) },
                    )
                }
                items(upcoming, key = { "ticket-${it.id}" }) { ticket ->
                    UpcomingRow(ticket, Modifier.padding(horizontal = RvSpace.gutter, vertical = RvSpace.xs)) { openTicketID = ticket.id }
                }
            }
            item(key = "host") {
                HostRaveCard(
                    isHosting = profile?.isHostingRave == true,
                    enabled = profile != null,
                    modifier = Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.l),
                ) { nav.push(Route.HostRave) }
            }
            item(key = "dj-apply") {
                DjApplyCard(
                    enabled = profile != null,
                    modifier = Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.l),
                ) { nav.push(Route.DjApply) }
            }
            item(key = "settings") {
                SettingsCard(model, Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.l))
            }
            item(key = "menu") {
                MenuCard(Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.l)) {
                    MenuRow("ticket", "Your Passes", "Event tickets and entry QR codes") { appNav.showVault(VaultTab.Passes) }
                    MenuDivider()
                    if (showStaffTill) {
                        MenuRow("qrcode", "Staff till", "Take token payments at your event", icon = Icons.Outlined.Badge) {
                            nav.push(Route.Till)
                        }
                        MenuDivider()
                    }
                    if (showReceive) {
                        MenuRow("qrcode", "Receive Tokens", "Take Rave Tokens by QR") { nav.push(Route.AdminReceive) }
                        MenuDivider()
                    }
                    MenuRow("questionmark.circle", "Help & Support", "FAQs and how to reach us") { nav.push(Route.HelpSupport) }
                    MenuDivider()
                    MenuRow("gearshape", "Accounts & Settings", "Payments, your data and account") { nav.push(Route.AccountSettings) }
                }
            }
            item(key = "signout") {
                RvButton(
                    "SIGN OUT",
                    onClick = { confirmSignOut = true },
                    modifier = Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.xl),
                    variant = RvButtonVariant.Destructive,
                    loading = auth.isLoading,
                    leadingSymbol = "rectangle.portrait.and.arrow.right",
                    height = 52.dp,
                )
            }
        }
    }

    if (confirmSignOut) {
        RvConfirmDialog(
            title = "Sign out?",
            message = "You'll need a new code from your email to sign back in. Your passes and profile stay saved to your account.",
            confirmTitle = "SIGN OUT",
            // The dialog stays up with its loader until the session ends and this screen goes away.
            onConfirm = { auth.signOut() },
            onDismiss = { if (!auth.isLoading) confirmSignOut = false },
            loading = auth.isLoading,
        )
    }
    RvAlert("Settings not saved", model.errorMessage) { model.errorMessage = null }
    val openTicket = openTicketID?.let { id -> vault.tickets.firstOrNull { it.id == id } }
    if (openTicket != null) {
        RvBottomSheet(onDismiss = { openTicketID = null }) { TicketQRSheet(openTicket) }
    }
}

@Composable
private fun HeaderSkeleton() {
    Column(Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.l), verticalAlignment = Alignment.CenterVertically) {
            Skeleton(Modifier.size(88.dp), CircleShape)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Skeleton(Modifier.fillMaxWidth(0.8f).height(26.dp))
                Skeleton(Modifier.fillMaxWidth(0.5f).height(14.dp))
                Skeleton(Modifier.fillMaxWidth(0.4f).height(14.dp))
            }
        }
        Skeleton(Modifier.fillMaxWidth().height(84.dp), RvRadius.shapeM)
    }
}

@Composable
private fun IdentityHeader(name: String, handle: String, city: String, memberSince: String, photo: ByteArray?, onEdit: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(top = RvSpace.m, bottom = RvSpace.l),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.l), verticalAlignment = Alignment.CenterVertically) {
            ProfileAvatar(name, photo, Modifier.semantics { contentDescription = if (photo != null) "Profile photo" else "Profile monogram" })
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                val cleanHandle = handle.trim().trimStart('@')
                val hasName = name.isNotBlank()
                // No name yet: the @handle takes the headline; never a "not set" placeholder.
                val headline = when {
                    hasName -> name
                    cleanHandle.isNotEmpty() -> "@$cleanHandle"
                    else -> "Raver"
                }
                // A handle is an identifier, not a name: mono, original case, never broken across lines.
                Text(
                    if (hasName) headline.uppercase() else headline,
                    style = if (hasName) RvType.displayM else RvType.readoutM,
                    color = Rv.Text,
                    maxLines = if (hasName) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (hasName && cleanHandle.isNotEmpty()) {
                    Text("@$cleanHandle", style = RvType.mono, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!hasName) {
                    TextAction("Add your name", onEdit, Modifier.offset(x = -RvSpace.xs))
                }
                // Only when there is a city, so an empty row doesn't add a gap.
                if (city.isNotBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of("mappin"), null, tint = Rv.Red, modifier = Modifier.size(14.dp))
                        Text(city, style = RvType.bodyS, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Eyebrow("MEMBER SINCE ${memberSince.uppercase()}", color = Rv.TextDim)
            }
        }
        RvButton("EDIT PROFILE", onClick = onEdit, variant = RvButtonVariant.Secondary, leadingSymbol = "pencil", height = 48.dp)
    }
}

@Composable
private fun StatReadouts(parties: Int, pieces: Int, crew: Int) {
    RvCard(
        Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter),
        contentPadding = PaddingValues(vertical = RvSpace.l),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Readout(parties, "PARTIES", Modifier.weight(1f))
            Box(Modifier.width(1.dp).height(40.dp).background(Rv.Hairline))
            Readout(pieces, "PIECES", Modifier.weight(1f))
            Box(Modifier.width(1.dp).height(40.dp).background(Rv.Hairline))
            Readout(crew, "CREW", Modifier.weight(1f))
        }
    }
}

@Composable
private fun Readout(value: Int, label: String, modifier: Modifier) {
    Column(
        modifier.semantics(mergeDescendants = true) { contentDescription = "$value ${spokenUnit(value, label)}" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
    ) {
        Text(value.toString(), style = RvType.readoutL, color = Rv.Text)
        Eyebrow(label, color = Rv.TextDim)
    }
}

/** Replaces the stats card while every count is zero: "00 / 00 / 00" reads as a placeholder. */
@Composable
private fun NoPartiesLine(onFindOne: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = RvSpace.gutter)
            .heightIn(min = RvSpace.touch)
            .pressable(onClickLabel = "Open Party", pressedScale = 0.985f, onClick = onFindOne)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("No parties yet · ", style = RvType.bodyS, color = Rv.TextMuted)
        Text("Find one →", style = RvType.label, color = Rv.RedText)
    }
}

@Composable
private fun ContactPrompt(email: String, phone: String, onClick: () -> Unit) {
    val missing = when {
        email.isEmpty() && phone.isEmpty() -> "Add your email and phone"
        email.isEmpty() -> "Add your email address"
        else -> "Add your phone number"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = RvSpace.gutter, vertical = RvSpace.s)
            .clip(RvRadius.shapeS)
            .background(Rv.RedTint)
            .border(1.dp, Rv.Red.copy(alpha = 0.35f), RvRadius.shapeS)
            .pressable(pressedScale = 0.985f, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RvIcons.of("envelope.fill"), null, tint = Rv.Red, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(missing, style = RvType.titleS, color = Rv.Text)
            Text("We send pass confirmations and receipts here.", style = RvType.bodyS, color = Rv.TextMuted)
        }
        Icon(RvIcons.of("chevron.right"), null, tint = Rv.TextDim, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun UpcomingRow(ticket: Ticket, modifier: Modifier, onOpen: () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RvRadius.shapeM)
            .background(Rv.Surface)
            .border(1.dp, Rv.Hairline, RvRadius.shapeM)
            .pressable(onClickLabel = "Show entry QR", pressedScale = 0.985f, onClick = onOpen)
            .padding(RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.width(56.dp).clip(RvRadius.shapeS).background(Rv.Surface0).border(1.dp, Rv.Border, RvRadius.shapeS)
                .padding(vertical = RvSpace.s),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(Fmt.pattern(ticket.event.scheduledDate, "d"), style = RvType.readoutM, color = Rv.Text)
            Text(Fmt.pattern(ticket.event.scheduledDate, "MMM").uppercase(), style = RvType.monoS, color = Rv.RedText)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Text(ticket.event.name, style = RvType.titleS, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${Fmt.pattern(ticket.event.scheduledDate, "EEE · HH:mm").uppercase()} · ${ticket.tier.name.uppercase()}" +
                    if (ticket.quantity > 1) " ×${ticket.quantity}" else "",
                style = RvType.monoS,
                color = Rv.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(ticket.event.venue, style = RvType.bodyS, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(RvSpace.touch), contentAlignment = Alignment.Center) {
            Icon(RvIcons.of("qrcode"), null, tint = Rv.Text, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun TicketQRSheet(ticket: Ticket) {
    val code = ticket.code ?: ticket.id
    Column(
        Modifier.fillMaxWidth().padding(bottom = RvSpace.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            Eyebrow("ENTRY PASS", color = Rv.RedText)
            Text(
                ticket.event.name.uppercase(),
                style = RvType.displayS,
                color = Rv.Text,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                "${Fmt.dateBadge(ticket.event.scheduledDate)} · ${Fmt.time(ticket.event.scheduledDate)}",
                style = RvType.mono,
                color = Rv.TextMuted,
            )
            Text(
                ticket.tier.name.uppercase() + if (ticket.quantity > 1) " · ADMITS ${ticket.quantity}" else "",
                style = RvType.monoS,
                color = Rv.Text,
            )
        }
        QrImage(code, size = 220.dp, contentDescription = "Entry QR code for ${ticket.event.name}")
        Text(code, style = RvType.mono.copy(letterSpacing = 2.sp), color = Rv.Text, textAlign = TextAlign.Center)
        Text("Show this at the door to be scanned.", style = RvType.bodyS, color = Rv.TextMuted)
        Box(Modifier.navigationBarsPadding())
    }
}

@Composable
private fun HostRaveCard(isHosting: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RvRadius.shapeM
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.horizontalGradient(listOf(Rv.Surface, Rv.RedTint)))
            .border(1.dp, Rv.Red.copy(alpha = 0.32f), shape)
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .pressable(enabled = enabled, pressedScale = 0.985f, onClick = onClick)
            .padding(RvSpace.l),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp).clip(RvRadius.shapeS).background(Rv.RedTint), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.MicExternalOn, null, tint = Rv.Red, modifier = Modifier.size(26.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            if (isHosting) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Rv.Red))
                    Eyebrow("LIVE IN PARTY", color = Rv.RedText)
                }
            }
            Text("HOST A RAVE", style = RvType.displayS, color = Rv.Text)
            Text(
                if (isHosting) "Edit or unpublish your rave." else "Share a party with the RAVERS.IN community.",
                style = RvType.bodyS,
                color = Rv.TextMuted,
            )
        }
        Icon(RvIcons.of("chevron.right"), null, tint = Rv.TextDim, modifier = Modifier.size(18.dp))
    }
}

/** "Apply as a DJ": showcase on RAVERS.IN and get considered for sets. Shows the application's status once sent. */
@Composable
private fun DjApplyCard(enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    LaunchedEffect(Unit) { runCatching { DjApplicationService.mine() } }
    val app = DjApplicationService.current
    val shape = RvRadius.shapeM
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            // Same treatment as Host a rave, so the two creator cards read as a pair.
            .background(Brush.horizontalGradient(listOf(Rv.Surface, Rv.RedTint)))
            .border(1.dp, Rv.Red.copy(alpha = 0.32f), shape)
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .pressable(enabled = enabled, pressedScale = 0.985f, onClick = onClick)
            .padding(RvSpace.l),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp).clip(RvRadius.shapeS).background(Rv.RedTint), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Headphones, null, tint = Rv.Red, modifier = Modifier.size(26.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            if (app != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (app.status == "declined") Rv.TextDim else Rv.Red))
                    Eyebrow(app.status.uppercase(), color = Rv.RedText)
                }
            }
            Text(if (app == null) "APPLY AS A DJ" else "YOUR DJ APPLICATION", style = RvType.displayS, color = Rv.Text)
            Text(
                app?.let { djStatusLine(it.status) } ?: "Showcase your sound on RAVERS.IN and get booked for parties.",
                style = RvType.bodyS,
                color = Rv.TextMuted,
            )
        }
        Icon(RvIcons.of("chevron.right"), null, tint = Rv.TextDim, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun SettingsCard(model: ProfileViewModel, modifier: Modifier) {
    var privacyOpen by rememberSaveable { mutableStateOf(false) }
    var notificationsOpen by rememberSaveable { mutableStateOf(false) }
    val ready = model.settingsReady
    // Every toggle schedules one debounced save; failures revert the toggles in the store.
    fun set(update: () -> Unit) {
        update()
        model.scheduleSettingsSave()
    }
    MenuCard(modifier) {
        Disclosure(Icons.Outlined.Security, "Privacy", "Ghost mode, visibility and attendance", privacyOpen, { privacyOpen = !privacyOpen }) {
            ToggleRow("Ghost mode", "Hide your profile from Partner discovery", model.ghostMode, ready) { set { model.ghostMode = it } }
            ToggleRow("Show my area", "Partners see your neighbourhood, never your address", model.showMyArea, ready) { set { model.showMyArea = it } }
            ToggleRow("Share attendance", "Crew can see which parties you hold passes for", model.shareAttendance, ready) { set { model.shareAttendance = it } }
            if (model.ghostMode) Eyebrow("You are invisible on Partner right now", color = Rv.RedText, modifier = Modifier.padding(top = RvSpace.xs))
        }
        MenuDivider(inset = false)
        Disclosure(RvIcons.of("bell"), "Notifications", "Drops, party alerts and sync requests", notificationsOpen, { notificationsOpen = !notificationsOpen }) {
            ToggleRow("Drops", "New hardware and apparel releases", model.notifyDrops, ready) { set { model.notifyDrops = it } }
            ToggleRow("Party alerts", "New parties near you and lineup changes", model.notifyPartyAlerts, ready) { set { model.notifyPartyAlerts = it } }
            ToggleRow("Sync requests", "When someone wants you in their crew", model.notifySyncRequests, ready) { set { model.notifySyncRequests = it } }
        }
        if (!ready) {
            Text(
                "Settings unlock once your profile has loaded.",
                style = RvType.bodyS,
                color = Rv.TextDim,
                modifier = Modifier.padding(horizontal = RvSpace.l).padding(bottom = RvSpace.m),
            )
        }
    }
}

@Composable
private fun Disclosure(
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
                .heightIn(min = 56.dp)
                .semantics { stateDescription = if (isOpen) "Expanded" else "Collapsed" }
                .pressable(pressedScale = 1f, onClickLabel = if (isOpen) "Collapse" else "Expand", onClick = onToggle)
                .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Rv.Text, modifier = Modifier.size(20.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Text(title, style = RvType.titleS, color = Rv.Text)
                Text(subtitle, style = RvType.bodyS, color = Rv.TextMuted)
            }
            Icon(RvIcons.of("chevron.down"), null, tint = Rv.TextDim, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation })
        }
        AnimatedVisibility(
            isOpen,
            enter = expandVertically(RvMotion.tween()) + fadeIn(RvMotion.tween()),
            exit = shrinkVertically(RvMotion.tween()) + fadeOut(RvMotion.tween(RvMotion.FAST)),
        ) {
            Column(Modifier.padding(horizontal = RvSpace.l).padding(bottom = RvSpace.l), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) { content() }
        }
    }
}

/** "1 piece", "2 pieces", "1 party" — the readout labels are plural uppercase. */
private fun spokenUnit(value: Int, label: String): String {
    val plural = label.lowercase()
    if (value != 1) return plural
    return when {
        plural.endsWith("ies") -> plural.dropLast(3) + "y"
        plural.endsWith("s") -> plural.dropLast(1)
        else -> plural
    }
}
