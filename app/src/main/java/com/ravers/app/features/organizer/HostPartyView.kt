package com.ravers.app.features.organizer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.LocalSession
import com.ravers.app.app.Route
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RaveTokenAmount
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDatePickerDialog
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvPickerField
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvSegmented
import com.ravers.app.core.components.RvSpinner
import com.ravers.app.core.components.RvTimePickerDialog
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.dashedOutline
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.HostPartyField
import com.ravers.app.core.model.HostPartyLimits
import com.ravers.app.core.model.HostPartyRequest
import com.ravers.app.core.model.HostPartyStatus
import com.ravers.app.core.model.HostTierDraft
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.PartyTotals
import com.ravers.app.features.profile.LabeledField
import com.ravers.app.features.profile.loadDownsampledPhoto
import com.ravers.app.features.wallet.walletVisible
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock

/*
 * Host a Party: send a party for review and follow your requests. The RAVERS.IN team approves it into a draft page,
 * finishes it in the party editor and publishes it; the host then runs it from Organizer. Twin of iOS HostPartyView.
 */

private val DAY = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.US)
private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/** Route.HostRave. */
@Composable
fun HostPartyView() {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val profile = LocalProfile.current
    val store = session.hostParty
    val organizer = if (walletVisible()) session.organizer else null
    var tab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        if (profile.profile == null) profile.load()
        profile.profile?.let { store.prefill(it.displayName, it.email, it.phone, it.city) }
    }
    // Leaving for good, not turning the phone: the store ignores this while a request is on its way.
    DisposableEffect(store) { onDispose { session.scope.launch { store.left() } } }

    suspend fun load() {
        store.loadMine()
        // A published party makes this account its admin: Organizer then knows it, and the card can open it.
        if (organizer != null && store.requests.orEmpty().any { it.status == HostPartyStatus.Published }) organizer.refresh()
    }

    Column(Modifier.fillMaxSize().background(Rv.Background).imePadding()) {
        RvTopBar(onBack = { nav.pop() }, title = "Host a Party")
        val count = store.requests.orEmpty().size
        RvSegmented(
            listOf("New request", if (count == 0) "My requests" else "My requests ($count)"),
            selectedIndex = tab,
            onSelect = { tab = it },
            modifier = Modifier.widthIn(max = 560.dp).padding(horizontal = RvSpace.gutter),
        )
        HostRefresh(store, tab, everyMs = if (tab == 1) 15_000L else 60_000L) { load() }
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = RvSpace.gutter).padding(top = RvSpace.l, bottom = RvSpace.xxxl).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            when {
                tab == 1 -> MyRequests(store, organizer?.overview?.parties.orEmpty(), onNew = { tab = 0 }, onRetry = ::load) { nav.push(Route.OrganizerParty(it)) }
                store.sentName != null -> Sent(store.sentName!!, onMine = { tab = 1; store.sentName = null }, onAnother = { store.sentName = null })
                else -> HostForm(store)
            }
        }
    }
    RvAlert("Couldn't send your request", store.error) { store.error = null }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.HostForm(store: HostPartyStore) {
    val session = LocalSession.current
    val haptics = rememberHaptics()
    val focus = LocalFocusManager.current
    val d = store.draft
    val free = !store.sending
    var picking by remember { mutableStateOf<Picking?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
        Text("Bring Your Party to RAVERS", style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
        Text(
            "Send your party's details. The RAVERS.IN team reviews every request, sets up the page and tickets, then publishes it. You run it from Organizer.",
            style = RvType.labelRegular, color = Rv.TextMuted,
        )
    }
    SavedPlan(store)

    RvSectionHeader("The party", bottom = 0.dp)
    LabeledField(
        "Party name", d.partyName, "e.g. Midnight Frequency", { store.draft = store.draft.copy(partyName = it) },
        capitalization = KeyboardCapitalization.Words, enabled = free, error = store.problem(HostPartyField.PartyName),
    )
    LabeledField(
        "Description", d.description, "The music, the vibe, the dress code", { store.draft = store.draft.copy(description = it) },
        capitalization = KeyboardCapitalization.Sentences, singleLine = false, enabled = free,
        hint = "${RaveTokens.number(d.description.length.toLong())} of 2,000", error = store.problem(HostPartyField.Description),
    )
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
        Text("Category", style = RvType.label, color = Rv.TextMuted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            HostPartyLimits.categories.forEach { c ->
                SelectChip(c, selected = d.category == c, role = androidx.compose.ui.semantics.Role.RadioButton, enabled = free) {
                    store.draft = store.draft.copy(category = c)
                }
            }
        }
        store.problem(HostPartyField.Category)?.let { RvInlineError(it) }
    }

    RvSectionHeader("Where", bottom = 0.dp)
    LabeledField(
        "City", d.city, "Pune", { store.draft = store.draft.copy(city = it) },
        capitalization = KeyboardCapitalization.Words, enabled = free, error = store.problem(HostPartyField.City),
    )
    LabeledField(
        "Venue name", d.venue, "The Warehouse", { store.draft = store.draft.copy(venue = it) },
        capitalization = KeyboardCapitalization.Words, enabled = free, error = store.problem(HostPartyField.Venue),
    )
    LabeledField(
        "Full venue address", d.address, "Building, street, area, PIN code", { store.draft = store.draft.copy(address = it) },
        capitalization = KeyboardCapitalization.Sentences, singleLine = false, enabled = free, error = store.problem(HostPartyField.Address),
    )

    RvSectionHeader("When", bottom = 0.dp)
    RvPickerField(
        DAY.format(d.day), { picking = Picking.Day }, Modifier.semantics { contentDescription = "Date, ${DAY.format(d.day)}. Change date" },
        label = "Date", symbol = "rv.date", enabled = free, error = store.problem(HostPartyField.When),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        RvPickerField(
            TIME.format(d.start), { picking = Picking.Start }, Modifier.weight(1f).semantics { contentDescription = "Starts ${TIME.format(d.start)}. Change time" },
            label = "Starts", symbol = "rv.time", enabled = free,
        )
        RvPickerField(
            TIME.format(d.end), { picking = Picking.End }, Modifier.weight(1f).semantics { contentDescription = "Ends ${TIME.format(d.end)}. Change time" },
            label = "Ends", symbol = "rv.time", enabled = free, helper = if (d.endsNextDay) "The next day" else null,
        )
    }

    RvSectionHeader("Photos", subtitle = "Up to 6 photos of the venue, past nights or your poster. The team picks the official images.", bottom = 0.dp)
    PhotoGrid(store)

    RvSectionHeader("Tickets", subtitle = "1 to 6 ticket types. The team confirms the final prices before publishing.", bottom = 0.dp)
    d.tiers.forEachIndexed { i, tier -> TierRow(store, i, tier) }
    if (d.tiers.size < HostPartyLimits.TIERS) {
        RvButton("Add ticket type", { store.addTier() }, variant = RvButtonVariant.Outline, enabled = free, leadingSymbol = "rv.add")
    }

    RvSectionHeader("Contact", bottom = 0.dp)
    LabeledField(
        "Your name", d.hostName, "Who the team should ask for", { store.draft = store.draft.copy(hostName = it) },
        capitalization = KeyboardCapitalization.Words, enabled = free, error = store.problem(HostPartyField.HostName),
    )
    LabeledField(
        "Contact email", d.email, "you@example.com", { store.draft = store.draft.copy(email = it) },
        keyboard = KeyboardType.Email, enabled = free, error = store.problem(HostPartyField.Email),
    )
    LabeledField(
        "Contact number", d.phone, "+91 98765 43210", { store.draft = store.draft.copy(phone = it) },
        keyboard = KeyboardType.Phone, enabled = free, error = store.problem(HostPartyField.Phone),
    )

    RvSectionHeader("Anything else", bottom = 0.dp)
    LabeledField(
        "Extra details", d.extraInfo, "Lineup ideas, age limit, questions", { store.draft = store.draft.copy(extraInfo = it) },
        capitalization = KeyboardCapitalization.Sentences, singleLine = false, enabled = free, hint = "Optional", error = store.problem(HostPartyField.ExtraInfo),
    )

    RvButton(
        "Send for review",
        onClick = {
            focus.clearFocus()
            // The session scope: the request arrives even if this screen goes away.
            session.scope.launch { if (store.send()) haptics.confirm() else haptics.reject() }
        },
        loading = store.sending,
        loadingTitle = "Sending…",
        leadingSymbol = "rv.send",
        modifier = Modifier.padding(top = RvSpace.s),
    )
    val problems = store.shownProblems
    if (problems.isNotEmpty()) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Text("Before you send", style = RvType.labelStrong, color = Rv.Text)
            problems.forEach { RvInlineError(it.message) }
        }
    }
    Text("Nothing is public until the RAVERS.IN team publishes it.", style = RvType.caption, color = Rv.TextDim)

    when (picking) {
        Picking.Day -> RvDatePickerDialog(
            initial = d.day, onDismiss = { picking = null }, onConfirm = { store.draft = store.draft.copy(day = it); picking = null },
            title = "Pick a date", minDate = LocalDate.now(),
        )
        Picking.Start -> RvTimePickerDialog(
            d.start.hour, d.start.minute, onDismiss = { picking = null },
            onConfirm = { h, m -> store.draft = store.draft.copy(start = LocalTime.of(h, m)); picking = null }, title = "Starts",
        )
        Picking.End -> RvTimePickerDialog(
            d.end.hour, d.end.minute, onDismiss = { picking = null },
            onConfirm = { h, m -> store.draft = store.draft.copy(end = LocalTime.of(h, m)); picking = null }, title = "Ends",
        )
        null -> Unit
    }
}

private enum class Picking { Day, Start, End }

/**
 * A party saved with the older "Host a rave", which only its owner ever saw. It can go into the form, or away: this
 * screen is the only place left to take it off the owner's Party tab.
 */
@Composable
private fun SavedPlan(store: HostPartyStore) {
    val model = LocalProfile.current
    val session = LocalSession.current
    val toaster = LocalToaster.current
    val plan = model.profile?.takeIf { it.isHostingRave && it.hostedRaveName.isNotBlank() } ?: return
    RvCard(Modifier.fillMaxWidth()) {
        Text("Your saved party", style = RvType.label, color = Rv.TextMuted)
        Text(plan.hostedRaveName, style = RvType.title, color = Rv.Text, modifier = Modifier.padding(top = RvSpace.xxs))
        Text("Only you can see it. Send it for review to get it published.", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.xs))
        Row(Modifier.padding(top = RvSpace.xs), horizontalArrangement = Arrangement.spacedBy(RvSpace.l)) {
            TextAction("Use these details", enabled = !store.sending, onClick = {
                val at = java.time.Instant.ofEpochMilli(plan.hostedRaveDate.toEpochMilliseconds()).atZone(ZoneId.systemDefault())
                val d = store.draft.copy(partyName = plan.hostedRaveName, venue = plan.hostedRaveVenue, description = plan.hostedRaveDetails)
                store.draft = if (plan.hostedRaveDate > Clock.System.now()) d.copy(day = at.toLocalDate(), start = at.toLocalTime().withSecond(0).withNano(0)) else d
            })
            TextAction("Remove", enabled = !model.isSaving, contentDescription = "Remove your saved party", onClick = {
                session.scope.launch {
                    if (model.saveHostedRave(plan.copy(isHostingRave = false))) toaster?.show("Removed from your Party tab.")
                    else toaster?.show(model.errorMessage ?: "Couldn't remove it. Try again.", RvToastKind.Error)
                    model.errorMessage = null
                }
            })
        }
    }
}

@Composable
private fun PhotoGrid(store: HostPartyStore) {
    val session = LocalSession.current
    val context = LocalContext.current.applicationContext
    val toaster = LocalToaster.current
    var reading by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(HostPartyLimits.PHOTOS)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        session.scope.launch {
            reading = true
            var unreadable = 0
            for (uri in uris) {
                if (store.photos.size >= HostPartyLimits.PHOTOS) break
                val jpeg = runCatching { loadDownsampledPhoto(context, uri) }.getOrNull()
                if (jpeg == null) unreadable++ else store.addPhoto(jpeg)
            }
            reading = false
            if (unreadable > 0) toaster?.show(if (unreadable == 1) "Couldn't read one photo. Try another." else "Couldn't read $unreadable photos. Try others.", RvToastKind.Error)
        }
    }
    val canAdd = store.photos.size < HostPartyLimits.PHOTOS
    val cells = store.photos.size + if (canAdd) 1 else 0
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        for (row in (0 until cells).chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            for (i in row) {
                val cell = Modifier.weight(1f).aspectRatio(1f)
                val photo = store.photos.getOrNull(i)
                if (photo != null) Box(cell) {
                    RvImage(null, Modifier.fillMaxSize().clip(RvRadius.shapeThumb), bytes = photo.jpeg, contentDescription = "Photo ${i + 1}")
                    CircleIconButton(
                        "xmark", Modifier.align(Alignment.TopEnd), size = 28.dp, iconSize = 14.dp, background = Rv.Background,
                        contentDescription = "Remove photo ${i + 1}", enabled = !store.sending,
                    ) { session.scope.launch { store.removePhoto(photo) } }
                } else Column(
                    cell.pressable(enabled = !store.sending && !reading, focusShape = RvRadius.shapeThumb) {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }.dashedOutline(RvRadius.shapeThumb, Rv.BorderStrong).semantics { contentDescription = "Add photos, ${store.photos.size} of 6" },
                    verticalArrangement = Arrangement.spacedBy(RvSpace.xs, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (reading) RvSpinner() else {
                        Icon(RvIcons.Add, null, tint = Rv.Text, modifier = Modifier.size(24.dp))
                        Text("${store.photos.size} of 6", style = RvType.caption, color = Rv.TextDim)
                    }
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun TierRow(store: HostPartyStore, i: Int, tier: HostTierDraft) {
    val free = !store.sending
    RvCard(Modifier.fillMaxWidth(), padding = RvSpace.l) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ticket ${i + 1}", style = RvType.labelStrong, color = Rv.Text, modifier = Modifier.weight(1f))
            if (store.draft.tiers.size > 1) TextAction("Remove", { store.removeTier(tier.key) }, enabled = free, contentDescription = "Remove ticket ${i + 1}")
        }
        Column(Modifier.padding(top = RvSpace.s), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            LabeledField("Name", tier.name, "Early bird, VIP", { store.editTier(tier.copy(name = it)) }, capitalization = KeyboardCapitalization.Words, enabled = free)
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                LabeledField(
                    "Price (₹)", tier.price, "499", { v -> store.editTier(tier.copy(price = v.filter { it in '0'..'9' }.take(6))) },
                    Modifier.weight(1f), keyboard = KeyboardType.Number, enabled = free, hint = "0 is free",
                )
                LabeledField(
                    "How many", tier.quantity, "100", { v -> store.editTier(tier.copy(quantity = v.filter { it in '0'..'9' }.take(5))) },
                    Modifier.weight(1f), keyboard = KeyboardType.Number, enabled = free,
                )
            }
            store.problem(HostPartyField.Tier(i))?.let { RvInlineError(it) }
        }
    }
}

@Composable
private fun Sent(name: String, onMine: () -> Unit, onAnother: () -> Unit) {
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Icon(RvIcons.Done, null, tint = Rv.Success, modifier = Modifier.size(32.dp))
        Text("Request sent", style = RvType.label, color = Rv.Success)
        Text(name, style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
        Text(
            "The RAVERS.IN team will review it. Its status shows in My requests. Once it's published, you run it from Organizer.",
            style = RvType.labelRegular, color = Rv.TextMuted,
        )
    }
    RvButton("See my requests", onMine)
    RvButton("Host another party", onAnother, variant = RvButtonVariant.Outline)
}

@Composable
private fun MyRequests(store: HostPartyStore, parties: List<PartyTotals>, onNew: () -> Unit, onRetry: suspend () -> Unit, onManage: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    val requests = store.requests
    val error = store.requestsError
    when {
        requests == null && error != null -> RvErrorState(error, onRetry = { scope.launch { onRetry() } }, title = "Couldn't load your requests", inset = 0.dp)
        requests == null -> SkeletonRows(2)
        requests.isEmpty() -> RvEmptyState(
            "party.popper", "No requests yet", "Parties you send for review show here with their status.",
            actionTitle = "Host a Party", onAction = onNew, inset = 0.dp,
        )
        else -> {
            if (error != null) RvBanner("Couldn't refresh. $error", actionTitle = "Retry", onAction = { scope.launch { onRetry() } })
            requests.forEach { r ->
                val party = r.partyId?.let { id -> parties.firstOrNull { it.eventRef == id } }
                MyRequestCard(r, party, onManage = party?.let { p -> { onManage(p.eid) } })
            }
        }
    }
}

/** One of the sender's own requests. [party]: its page in Organizer once it is published. */
@Composable
internal fun MyRequestCard(r: HostPartyRequest, party: PartyTotals?, onManage: (() -> Unit)?) {
    RvCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            HostStatusTag(r.status)
            Text(r.partyName, style = RvType.title, color = Rv.Text)
            hostPartyWhen(r.startsAt, r.endsAt)?.let { HostInfoLine("calendar", it) }
            if (r.place.isNotEmpty()) HostInfoLine("mappin", r.place)
            HostInfoLine("ticket", hostTierSummary(r.tiers))
            Text(hostStatusLine(r.status), style = RvType.label, color = Rv.Text, modifier = Modifier.padding(top = RvSpace.xs))
            r.reviewNote?.takeIf { r.status == HostPartyStatus.Rejected }?.let { HostReason(it, "Reason") }
            r.createdAt?.let { Text("Sent ${Fmt.dateTime(it)}", style = RvType.caption, color = Rv.TextDim) }
            if (party != null) {
                RvDivider(Modifier.padding(vertical = RvSpace.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Rave Tokens collected", style = RvType.body, color = Rv.Text)
                        Text("${Fmt.count(party.admins.count { it.isPartyAdmin }, "person", "people")} on the team", style = RvType.caption, color = Rv.TextDim)
                    }
                    RaveTokenAmount(party.total)
                }
            }
            if (onManage != null) RvButton("Manage party and team", onManage, Modifier.padding(top = RvSpace.xs), variant = RvButtonVariant.Secondary, contentDescription = "Manage ${r.partyName}")
        }
    }
}
