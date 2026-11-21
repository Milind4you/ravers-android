package com.ravers.app.features.organizer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.model.PartyProblem
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.features.profile.LabeledField
import com.ravers.app.features.wallet.walletVisible
import com.ravers.app.services.PartyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/*
 * The party editor (super admins only; the server refuses everyone else): Details, Lineup, Passes, Venue
 * (Task 7, the plan is kept as it is) and Review with save / publish / unpublish / cancel.
 */

private enum class EditorStep(val title: String) { Details("Details"), Lineup("Lineup"), Passes("Passes"), Venue("Venue"), Review("Review") }

/** The step a server / app field belongs to. */
private fun stepOf(field: String): EditorStep = when {
    field.startsWith("lineup") -> EditorStep.Lineup
    field.startsWith("passes") -> EditorStep.Passes
    field.startsWith("venue_plan") -> EditorStep.Venue
    field == "status" -> EditorStep.Review
    else -> EditorStep.Details
}

/** Route.PartyEditor: party [id], or a new party when null. */
@Composable
fun PartyEditorView(id: String?) {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val organizer = session.organizer
    val role = organizer.overview?.let(::overviewRole)
    if (!walletVisible() || (organizer.overview != null && role != WalletRole.SuperAdmin)) {
        Locked(onBack = { nav.pop() })
        return
    }
    val list = session.partyList
    LaunchedEffect(organizer) { if (organizer.overview == null) organizer.refresh() }
    LaunchedEffect(id) { if (id != null && list.row(id) == null) list.refresh() }
    if (role == null) {
        Column(Modifier.fillMaxSize().background(Rv.Background)) {
            RvTopBar(onBack = { nav.pop() }, title = "Party")
            if (organizer.error != null) {
                RvEmptyState(symbol = "lock.fill", title = "Organizers only", message = organizer.error ?: "")
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { RvLoader(height = 28.dp, barWidth = 4.dp) }
            }
        }
        return
    }
    val row = id?.let { list.row(it) }
    if (id != null && row == null) {
        Column(Modifier.fillMaxSize().background(Rv.Background)) {
            RvTopBar(onBack = { nav.pop() }, title = "Party")
            if (list.loaded || list.error != null) {
                RvEmptyState(symbol = "party.popper", title = "Party not found", message = list.error ?: PartyEditorStore.NOT_FOUND)
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { RvLoader(height = 28.dp, barWidth = 4.dp) }
            }
        }
        return
    }
    // Keyed on the id only: a list refresh after a save must not reset the draft being edited.
    val store = remember(id) {
        PartyEditorStore(
            session.partyEditing,
            row,
            booked = id?.let { list.booked(it) }.orEmpty(),
            afterChange = {
                PartyRepository.refresh()
                list.refresh()
            },
        )
    }
    PartyEditorScreen(store, onBack = { nav.pop() })
}

@Composable
private fun PartyEditorScreen(store: PartyEditorStore, onBack: () -> Unit) {
    val session = LocalSession.current
    val context = LocalContext.current
    var step by rememberSaveable { mutableStateOf(EditorStep.Details) }
    var notice by remember { mutableStateOf<String?>(null) }
    var posterBytes by remember { mutableStateOf<ByteArray?>(null) }
    var preparing by remember { mutableStateOf(false) }

    fun after(result: SaveResult?, done: String) {
        when (result) {
            is SaveResult.Saved -> notice = done
            is SaveResult.Invalid -> { notice = null; result.problems.firstOrNull()?.let { step = stepOf(it.field) } }
            else -> notice = null
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        preparing = true
        notice = null
        session.scope.launch {
            try {
                val jpeg = withContext(Dispatchers.Default) { preparePoster(context.applicationContext, uri) }
                if (jpeg == null) {
                    notice = "Couldn't read that image. Try another."
                } else if (store.uploadPoster(jpeg) != null) {
                    posterBytes = jpeg
                }
            } finally {
                preparing = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Rv.Background).imePadding()) {
        RvTopBar(onBack = onBack, title = if (store.isNew) "New party" else store.draft.name.ifBlank { "Party" }) {
            Chip(
                partyStatusLabel(store.status),
                background = if (store.status == "published") Rv.Red.copy(alpha = 0.18f) else Rv.Overlay,
                modifier = Modifier.padding(end = RvSpace.s),
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter, vertical = RvSpace.s),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            EditorStep.entries.forEach { s ->
                val count = store.problems.count { stepOf(it.field) == s }
                SelectChip(if (count > 0) "${s.title} · $count" else s.title, selected = step == s) { step = s }
            }
        }
        LazyColumn(
            Modifier.widthIn(max = 560.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxxl),
            verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            if (store.readOnly) item(key = "cancelled") { RvBanner(PartyEditorStore.CANCELLED, symbol = "lock.fill") }
            store.message?.let { m -> item(key = "message") { RvBanner(m) } }
            notice?.let { n ->
                item(key = "notice") {
                    Text(n, style = RvType.bodyS, color = Rv.Success, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
            when (step) {
                EditorStep.Details -> detailsStep(
                    store,
                    posterBytes = posterBytes,
                    preparing = preparing,
                    onPickPoster = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onRemovePoster = { posterBytes = null; store.removePoster() },
                )
                EditorStep.Lineup -> lineupStep(store)
                EditorStep.Passes -> passesStep(store)
                EditorStep.Venue -> venueStep(store)
                EditorStep.Review -> reviewStep(
                    store,
                    onSave = { publish ->
                        session.scope.launch {
                            after(store.save(publish), if (publish) "Published." else "Saved.")
                        }
                    },
                    onUnpublish = {
                        session.scope.launch {
                            if (store.setStatus("draft")) notice = "Unpublished. It's a draft again."
                        }
                    },
                    onGoTo = { step = it },
                )
            }
            if (step != EditorStep.Review) {
                item(key = "next") {
                    RvButton(
                        "NEXT",
                        onClick = { step = EditorStep.entries[step.ordinal + 1] },
                        variant = RvButtonVariant.Secondary,
                        height = 48.dp,
                    )
                }
            }
        }
    }

    store.cancelPrompt?.let { prompt ->
        RvConfirmDialog(
            title = "Cancel ${store.draft.name.ifBlank { "this party" }}?",
            message = prompt,
            confirmTitle = "CANCEL PARTY",
            dismissTitle = "Keep party",
            onConfirm = {
                session.scope.launch { if (store.confirmCancel()) notice = "Party cancelled. Pass holders get Rave Tokens back." }
            },
            onDismiss = { store.dismissCancel() },
            loading = store.busy,
        )
    }
}

/** The field's error text, or null. */
private fun PartyEditorStore.errorFor(field: String, index: Int? = null): String? = problemFor(field, index)?.let(::problemMessage)

@Composable
private fun FieldError(text: String?) {
    if (text != null) Text(text, style = RvType.bodyS, color = Rv.RedText)
}

// ───────────────────────── Details ─────────────────────────

private fun LazyListScope.detailsStep(
    store: PartyEditorStore,
    posterBytes: ByteArray?,
    preparing: Boolean,
    onPickPoster: () -> Unit,
    onRemovePoster: () -> Unit,
) {
    val enabled = !store.readOnly
    item(key = "poster") {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            SectionHeader("Poster")
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.l), verticalAlignment = Alignment.CenterVertically) {
                val path = store.draft.posterPath
                val model = when {
                    path.isEmpty() -> null
                    path.startsWith("bundled:") -> path
                    else -> PartyService.posterUrl(path)
                }
                RvImage(
                    model,
                    modifier = Modifier.width(120.dp).aspectRatio(4f / 5f).clip(RvRadius.shapeS),
                    bytes = posterBytes?.takeIf { path.isNotEmpty() },
                    contentDescription = "Poster",
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    Text("4:5, cropped to the centre. Up to 1600 px.", style = RvType.bodyS, color = Rv.TextMuted)
                    RvButton(
                        if (path.isEmpty()) "CHOOSE POSTER" else "CHANGE",
                        onClick = onPickPoster,
                        variant = RvButtonVariant.Secondary,
                        enabled = enabled && !store.busy,
                        loading = preparing,
                        leadingSymbol = "photo",
                        height = 44.dp,
                    )
                    if (path.isNotEmpty() && enabled) TextAction("Remove poster", onClick = onRemovePoster)
                }
            }
            FieldError(store.errorFor("poster_path"))
        }
    }
    item(key = "name") {
        LabeledField(
            label = "Name", value = store.draft.name, placeholder = "VOID FREQUENCY", onChange = store::setName,
            capitalization = KeyboardCapitalization.Words, enabled = enabled, error = store.errorFor("name"),
        )
    }
    item(key = "id") {
        LabeledField(
            label = "Party ID", value = store.draft.id, placeholder = "void-frequency", onChange = store::setId,
            enabled = store.idEditable,
            hint = if (store.idEditable) "Made from the name. It can't change after the first save." else "Fixed.",
            error = store.errorFor("id"),
        )
    }
    item(key = "venue") {
        LabeledField(
            label = "Venue", value = store.draft.venue, placeholder = "The Warehouse", onChange = store::setVenue,
            capitalization = KeyboardCapitalization.Words, enabled = enabled, error = store.errorFor("venue"),
        )
    }
    item(key = "city") {
        LabeledField(
            label = "City", value = store.draft.city, placeholder = "Pune", onChange = store::setCity,
            capitalization = KeyboardCapitalization.Words, enabled = enabled, error = store.errorFor("city"),
        )
    }
    item(key = "address") {
        LabeledField(
            label = "Address", value = store.draft.address, placeholder = "Street, area", onChange = store::setAddress,
            enabled = enabled, error = store.errorFor("address"),
        )
    }
    item(key = "starts") {
        LabeledField(
            label = "Starts", value = store.startText, placeholder = "2026-12-05 21:00", onChange = store::setStartText,
            keyboard = KeyboardType.Ascii, enabled = enabled, hint = "YYYY-MM-DD HH:MM, India time",
            error = store.errorFor("starts_at"),
        )
    }
    item(key = "ends") {
        LabeledField(
            label = "Ends", value = store.endText, placeholder = "2026-12-06 04:00", onChange = store::setEndText,
            keyboard = KeyboardType.Ascii, enabled = enabled, hint = "YYYY-MM-DD HH:MM, India time",
            error = store.errorFor("ends_at"),
        )
    }
    item(key = "genres") {
        var text by remember { mutableStateOf(store.draft.genres.joinToString(", ")) }
        LabeledField(
            label = "Genres", value = text, placeholder = "Techno, Hard Groove",
            onChange = { text = it; store.setGenres(it) },
            capitalization = KeyboardCapitalization.Words, enabled = enabled, hint = "Separate with commas",
            error = store.errorFor("genres"),
        )
    }
    item(key = "about-title") {
        LabeledField(
            label = "About heading", value = store.draft.aboutTitle, placeholder = "THE ROOM", onChange = store::setAboutTitle,
            enabled = enabled, error = store.errorFor("about_title"),
        )
    }
    item(key = "about") {
        LabeledField(
            label = "About", value = store.draft.about, placeholder = "What the night is about", onChange = store::setAbout,
            capitalization = KeyboardCapitalization.Sentences, singleLine = false, enabled = enabled,
            error = store.errorFor("about"),
        )
    }
}

// ───────────────────────── Lineup ─────────────────────────

private fun LazyListScope.lineupStep(store: PartyEditorStore) {
    val enabled = !store.readOnly
    item(key = "lineup-title") { SectionHeader("Lineup") }
    store.errorFor("lineup")?.let { e -> item(key = "lineup-error") { FieldError(e) } }
    if (store.draft.lineup.isEmpty()) {
        item(key = "lineup-empty") { Text("No slots yet. A lineup is optional.", style = RvType.bodyS, color = Rv.TextMuted) }
    }
    itemsIndexed(store.draft.lineup, key = { i, _ -> "slot-${store.lineupKeys.getOrElse(i) { -i.toLong() }}" }) { i, slot ->
        RvCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    LabeledField(
                        label = "Time", value = slot.time, placeholder = "23:00", onChange = { store.setSlotTime(i, it) },
                        modifier = Modifier.weight(0.38f), keyboard = KeyboardType.Ascii, enabled = enabled,
                    )
                    LabeledField(
                        label = "Artist", value = slot.artist, placeholder = "ARKA", onChange = { store.setSlotArtist(i, it) },
                        modifier = Modifier.weight(0.62f), capitalization = KeyboardCapitalization.Words, enabled = enabled,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    SelectChip("Headline", selected = slot.isHeadline) { if (enabled) store.setSlotHeadline(i, !slot.isHeadline) }
                    Box(Modifier.weight(1f))
                    CircleIconButton("chevron.up", size = 32.dp, iconSize = 16.dp, contentDescription = "Move up",
                        enabled = enabled && i > 0) { store.moveSlot(i, -1) }
                    CircleIconButton("chevron.down", size = 32.dp, iconSize = 16.dp, contentDescription = "Move down",
                        enabled = enabled && i < store.draft.lineup.lastIndex) { store.moveSlot(i, 1) }
                    CircleIconButton("trash", size = 32.dp, iconSize = 16.dp, contentDescription = "Remove ${slot.artist.ifBlank { "slot" }}",
                        enabled = enabled) { store.removeSlot(i) }
                }
                FieldError(store.errorFor("lineup", i))
            }
        }
    }
    if (enabled) item(key = "lineup-add") {
        RvButton("ADD SLOT", onClick = store::addSlot, variant = RvButtonVariant.Ghost, leadingSymbol = "plus", height = 48.dp)
    }
}

// ───────────────────────── Passes ─────────────────────────

private fun LazyListScope.passesStep(store: PartyEditorStore) {
    val enabled = !store.readOnly
    item(key = "passes-title") { SectionHeader("Passes") }
    store.errorFor("passes")?.let { e -> item(key = "passes-error") { FieldError(e) } }
    itemsIndexed(store.draft.passes, key = { i, _ -> "pass-${store.passKeys.getOrElse(i) { -i.toLong() }}" }) { i, pass ->
        val locked = store.isPassLocked(i)
        // The row's stable key: a new pass's id follows its name, so typed text is kept by row, not by id.
        val rowKey = store.passKeys.getOrElse(i) { -i.toLong() }
        RvCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    Eyebrow("ID ${pass.id}", modifier = Modifier.weight(1f))
                    if (locked) Chip("${store.bookedFor(i)} booked", background = Rv.Red.copy(alpha = 0.18f))
                    if (store.canDeletePass(i)) {
                        CircleIconButton("trash", size = 32.dp, iconSize = 16.dp,
                            contentDescription = "Remove ${pass.name.ifBlank { "pass" }}") { store.deletePass(i) }
                    }
                }
                if (locked) {
                    Text("This pass has bookings: its price is fixed and it can't be removed.", style = RvType.bodyS, color = Rv.TextMuted)
                }
                LabeledField(
                    label = "Name", value = pass.name, placeholder = "Main Floor · Phase 1", onChange = { store.setPassName(i, it) },
                    capitalization = KeyboardCapitalization.Words, enabled = enabled,
                    error = store.errorFor("passes.name", i) ?: store.errorFor("passes.id", i),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    var price by remember(rowKey) { mutableStateOf(if (pass.price > 0) pass.price.toString() else "") }
                    LabeledField(
                        label = "Price (₹)", value = price, placeholder = "799",
                        onChange = { v -> price = v.filter(Char::isDigit).take(7); store.setPassPrice(i, price.toIntOrNull() ?: 0) },
                        modifier = Modifier.weight(1f), keyboard = KeyboardType.Number, enabled = store.canEditPrice(i),
                        error = store.errorFor("passes.price", i),
                    )
                    var capacity by remember(rowKey) { mutableStateOf(if (pass.capacity > 0) pass.capacity.toString() else "") }
                    LabeledField(
                        label = "Capacity", value = capacity, placeholder = "100",
                        onChange = { v -> capacity = v.filter(Char::isDigit).take(6); store.setPassCapacity(i, capacity.toIntOrNull() ?: 0) },
                        modifier = Modifier.weight(1f), keyboard = KeyboardType.Number, enabled = enabled,
                        hint = store.minCapacity(i).takeIf { it > 0 }?.let { "At least $it" },
                        error = store.errorFor("passes.capacity", i),
                    )
                }
                var perks by remember(rowKey) { mutableStateOf(pass.perks.joinToString(", ")) }
                LabeledField(
                    label = "Perks", value = perks, placeholder = "Entry before 11 PM, Free locker",
                    onChange = { v -> perks = v; store.setPassPerks(i, v.split(',').map { it.trim() }.filter { it.isNotEmpty() }) },
                    capitalization = KeyboardCapitalization.Sentences, enabled = enabled, hint = "Separate with commas",
                    error = store.errorFor("passes.perks", i),
                )
                val zones = store.draft.venuePlan?.zones.orEmpty()
                if (zones.isNotEmpty() || pass.zoneId != null) {
                    Eyebrow("Zone")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                        SelectChip("None", selected = pass.zoneId == null) { if (enabled) store.setPassZone(i, null) }
                        zones.forEach { z ->
                            SelectChip(z.name, selected = pass.zoneId == z.id) { if (enabled) store.setPassZone(i, z.id) }
                        }
                    }
                    FieldError(store.errorFor("passes.zone_id", i))
                }
            }
        }
    }
    if (enabled && store.draft.passes.size < 20) item(key = "passes-add") {
        RvButton("ADD PASS", onClick = store::addPass, variant = RvButtonVariant.Ghost, leadingSymbol = "plus", height = 48.dp)
    }
}

// ───────────────────────── Venue (Task 7) ─────────────────────────

private fun LazyListScope.venueStep(store: PartyEditorStore) {
    item(key = "venue-title") { SectionHeader("Venue") }
    item(key = "venue-card") {
        val plan = store.draft.venuePlan
        RvCard(Modifier.fillMaxWidth()) {
            Eyebrow(if (plan == null) "Built-in warehouse room" else "Custom room · ${plan.zones.size} zones")
            Text(
                "Drawing zones on the floor map is coming next. Saving keeps this party's current room plan.",
                style = RvType.body,
                color = Rv.TextMuted,
                modifier = Modifier.padding(top = RvSpace.s),
            )
        }
    }
    store.problems.filter { it.field.startsWith("venue_plan") }.forEachIndexed { k, p ->
        item(key = "venue-problem-$k") { FieldError(store.problemMessage(p)) }
    }
}

// ───────────────────────── Review ─────────────────────────

private fun LazyListScope.reviewStep(
    store: PartyEditorStore,
    onSave: (publish: Boolean) -> Unit,
    onUnpublish: () -> Unit,
    onGoTo: (EditorStep) -> Unit,
) {
    val d = store.draft
    item(key = "review-summary") {
        RvCard(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                d.startsAt?.let { Eyebrow("${Fmt.dateBadge(it)} · ${Fmt.time(it)}") }
                Text(d.name.ifBlank { "Untitled party" }, style = RvType.titleM, color = Rv.Text)
                Text(
                    listOf(d.venue, d.city).filter { it.isNotBlank() }.joinToString(", ").ifEmpty { "No venue yet" },
                    style = RvType.bodyS, color = Rv.TextMuted,
                )
                val passes = d.passes.size
                Text(
                    "$passes ${if (passes == 1) "pass" else "passes"} · ${d.lineup.size} lineup ${if (d.lineup.size == 1) "slot" else "slots"}" +
                        (d.passes.minOfOrNull { it.price }?.takeIf { it > 0 }?.let { " · from ${Fmt.rupees(it)}" } ?: ""),
                    style = RvType.bodyS, color = Rv.TextMuted,
                )
            }
        }
    }
    if (store.problems.isNotEmpty()) {
        item(key = "review-problems") {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                SectionHeader("To fix")
                store.problems.forEach { p -> ProblemRow(store, p, onGoTo) }
            }
        }
    }
    if (store.readOnly) return
    item(key = "review-actions") {
        val busy = store.busy
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            when (store.status) {
                "published" -> {
                    RvButton("SAVE CHANGES", onClick = { onSave(false) }, loading = busy)
                    RvButton("UNPUBLISH", onClick = onUnpublish, variant = RvButtonVariant.Secondary, enabled = !busy, height = 48.dp)
                }
                else -> {
                    RvButton("PUBLISH", onClick = { onSave(true) }, loading = busy)
                    RvButton(
                        if (store.isNew) "SAVE AS DRAFT" else "SAVE DRAFT",
                        onClick = { onSave(false) }, variant = RvButtonVariant.Secondary, enabled = !busy, height = 48.dp,
                    )
                }
            }
            if (!store.isNew) {
                RvButton("CANCEL PARTY", onClick = store::requestCancel, variant = RvButtonVariant.Destructive, enabled = !busy, height = 48.dp)
                Text(PartyEditorStore.CANCEL_CONFIRM, style = RvType.bodyS, color = Rv.TextMuted)
            }
        }
    }
}

@Composable
private fun ProblemRow(store: PartyEditorStore, p: PartyProblem, onGoTo: (EditorStep) -> Unit) {
    val step = stepOf(p.field)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Text(
            buildString {
                append(step.title)
                if (p.index != null) append(" ${p.index + 1}")
                append(": ")
                append(store.problemMessage(p))
            },
            style = RvType.bodyS,
            color = Rv.RedText,
            modifier = Modifier.weight(1f),
        )
        if (step != EditorStep.Review) TextAction("Go", onClick = { onGoTo(step) })
    }
}

// ───────────────────────── Poster image ─────────────────────────

/**
 * Reads the picked image, turns it upright (EXIF), crops it to 4:5 around the centre, scales the long side to at
 * most 1600 px and encodes a JPEG (85 %, lower if needed to stay under 5 MB). Null when it can't be read.
 * Runs off the main thread.
 */
internal fun preparePoster(context: Context, uri: Uri): ByteArray? = runCatching {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val rotation = resolver.openInputStream(uri)?.use {
        when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } ?: 0
    // Decode at a power-of-two sample that keeps the crop's long side at or above 1600 px.
    val (uw, uh) = if (rotation % 180 == 0) bounds.outWidth to bounds.outHeight else bounds.outHeight to bounds.outWidth
    val cropLong = posterCrop(uw, uh).let { maxOf(it[2], it[3]) }
    var sample = 1
    while (cropLong / (sample * 2) >= POSTER_MAX_SIDE) sample *= 2
    val decoded = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val upright = if (rotation == 0) decoded else {
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
            .also { if (it !== decoded) decoded.recycle() }
    }
    val (l, t, cw, ch) = posterCrop(upright.width, upright.height).let { listOf(it[0], it[1], it[2], it[3]) }
    val (tw, th) = posterSize(cw, ch)
    val cropped = Bitmap.createBitmap(upright, l, t, cw, ch)
    val scaled = if (tw == cw && th == ch) cropped else Bitmap.createScaledBitmap(cropped, tw, th, true)
    listOf(upright, cropped).filter { it !== scaled }.distinct().forEach { it.recycle() }
    try {
        for (quality in listOf(85, 75, 65, 55)) {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= POSTER_MAX_BYTES) return out.toByteArray()
        }
        null
    } finally {
        scaled.recycle()
    }
}.getOrNull()
