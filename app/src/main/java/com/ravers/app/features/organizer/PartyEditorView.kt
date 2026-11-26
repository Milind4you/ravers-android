package com.ravers.app.features.organizer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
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
 * (VenueEditorView.kt) and Review with save / publish / unpublish / cancel.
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
    val overview = organizer.overview
    // Checked on the way in only: an organizer's first save uses their pass (the next overview says
    // has_party_pass = false), and they must stay in the editor to add the poster. The server checks every save.
    var admitted by rememberSaveable(id) { mutableStateOf(false) }
    val allowedNow = overview != null && role != null && canOpenEditor(role, overview, id)
    LaunchedEffect(allowedNow) { if (allowedNow) admitted = true }
    if (!walletVisible() || (overview != null && role != null && !allowedNow && !admitted)) {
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
    // Held by the session (not `remember`), so rotation, theme changes and the photo picker return reach the
    // same draft; a list refresh after a save never resets it. Stores of popped editors are dropped here.
    val key = PartyEditorStores.keyFor(id)
    val store = remember(key) {
        session.partyEditors.retain(session.openPartyEditorKeys() + key)
        session.partyEditors.obtain(key) {
            PartyEditorStore(
                session.partyEditing,
                row,
                booked = id?.let { list.booked(it) }.orEmpty(),
                everPublished = id != null && organizer.overview?.parties?.any { it.eventRef == id } == true,
                isSuperAdmin = role == WalletRole.SuperAdmin,
                afterChange = {
                    PartyRepository.refresh()
                    list.refresh()
                    // A pass holder's first save makes them the party's admin and uses the pass.
                    organizer.refresh()
                },
            )
        }
    }
    PartyEditorScreen(store, onBack = { nav.pop() })
}

@Composable
private fun PartyEditorScreen(store: PartyEditorStore, onBack: () -> Unit) {
    val session = LocalSession.current
    val context = LocalContext.current
    var step by rememberSaveable { mutableStateOf(EditorStep.Details) }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }

    fun after(result: SaveResult?, done: String) {
        when (result) {
            is SaveResult.Saved -> notice = done
            is SaveResult.Invalid -> { notice = null; result.problems.firstOrNull()?.let { step = stepOf(it.field) } }
            else -> notice = null
        }
    }

    // The store is the session's, so a result delivered after the activity was recreated reaches it too.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            store.posterFailed(null)
            return@rememberLauncherForActivityResult
        }
        notice = null
        val appContext = context.applicationContext
        session.scope.launch {
            val jpeg = try {
                withContext(Dispatchers.Default) { preparePoster(appContext, uri) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                store.posterFailed(null)
                throw e
            }
            if (jpeg == null) store.posterFailed("Couldn't read that image. Try another.") else store.uploadPoster(jpeg)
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
                    onPickPoster = {
                        // The id stops following the name from here until the upload ends.
                        if (store.beginPoster()) {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                    },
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

    LaunchedEffect(store.deleted) { if (store.deleted) onBack() }
    if (store.deletePrompt) {
        RvConfirmDialog(
            title = "Delete ${store.draft.name.ifBlank { "this party" }}?",
            message = PartyEditorStore.DELETE_CONFIRM,
            confirmTitle = "DELETE PARTY",
            dismissTitle = "Keep party",
            onConfirm = { session.scope.launch { store.confirmDelete() } },
            onDismiss = { store.dismissDelete() },
            loading = store.busy,
        )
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

private fun LazyListScope.detailsStep(store: PartyEditorStore, onPickPoster: () -> Unit) {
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
                    bytes = store.posterPreview?.takeIf { path.isNotEmpty() },
                    contentDescription = "Poster",
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    Text("4:5, cropped to the centre. Up to 1600 px.", style = RvType.bodyS, color = Rv.TextMuted)
                    RvButton(
                        if (path.isEmpty()) "CHOOSE POSTER" else "CHANGE",
                        onClick = onPickPoster,
                        variant = RvButtonVariant.Secondary,
                        // Tappable while saving: the store answers with "wait for the save" instead of a dead button.
                        enabled = enabled,
                        loading = store.posterWorking,
                        leadingSymbol = "photo",
                        height = 44.dp,
                    )
                    if (path.isNotEmpty() && enabled && !store.posterWorking) TextAction("Remove poster", onClick = store::removePoster)
                }
            }
            FieldError(store.errorFor("poster_path"))
        }
    }
    item(key = "name") {
        LabeledField(
            label = "Name", value = store.draft.name, placeholder = "VOID FREQUENCY", onChange = store::setName,
            // Not while a poster is on its way: its path is fixed to the current id.
            capitalization = KeyboardCapitalization.Words, enabled = enabled && !store.posterWorking, error = store.errorFor("name"),
        )
    }
    item(key = "id") {
        LabeledField(
            label = "Party ID", value = store.draft.id, placeholder = "void-frequency", onChange = store::setId,
            enabled = store.idEditable,
            hint = store.idHint,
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
        LabeledField(
            label = "Genres", value = store.genresText, placeholder = "Techno, Hard Groove",
            onChange = store::setGenres,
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
                    var price by rememberSaveable(rowKey) { mutableStateOf(if (pass.price > 0) pass.price.toString() else "") }
                    LabeledField(
                        label = "Price (₹)", value = price, placeholder = "799",
                        onChange = { v -> price = v.filter(Char::isDigit).take(7); store.setPassPrice(i, price.toIntOrNull() ?: 0) },
                        modifier = Modifier.weight(1f), keyboard = KeyboardType.Number, enabled = store.canEditPrice(i),
                        error = store.errorFor("passes.price", i),
                    )
                    var capacity by rememberSaveable(rowKey) { mutableStateOf(if (pass.capacity > 0) pass.capacity.toString() else "") }
                    LabeledField(
                        label = "Capacity", value = capacity, placeholder = "100",
                        onChange = { v -> capacity = v.filter(Char::isDigit).take(6); store.setPassCapacity(i, capacity.toIntOrNull() ?: 0) },
                        modifier = Modifier.weight(1f), keyboard = KeyboardType.Number, enabled = enabled,
                        hint = store.minCapacity(i).takeIf { it > 0 }?.let { "At least $it" },
                        error = store.errorFor("passes.capacity", i),
                    )
                }
                var perks by rememberSaveable(rowKey) { mutableStateOf(pass.perks.joinToString(", ")) }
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
    if (store.readOnly) {
        // A cancelled party (everyone refunded) can still be deleted by a super admin.
        if (store.canDelete) item(key = "review-delete") {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                RvButton("DELETE PARTY", onClick = store::requestDelete, variant = RvButtonVariant.Destructive, enabled = !store.busy, leadingSymbol = "trash", height = 48.dp)
                Text("This party is cancelled and everyone was refunded. Deleting removes its page for everyone.", style = RvType.bodyS, color = Rv.TextMuted)
            }
        }
        return
    }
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
            if (store.canCancel) {
                RvButton("CANCEL PARTY", onClick = store::requestCancel, variant = RvButtonVariant.Destructive, enabled = !busy, height = 48.dp)
                Text(PartyEditorStore.CANCEL_CONFIRM, style = RvType.bodyS, color = Rv.TextMuted)
            }
            if (store.canDelete) {
                RvButton("DELETE PARTY", onClick = store::requestDelete, variant = RvButtonVariant.Destructive, enabled = !busy, leadingSymbol = "trash", height = 48.dp)
                Text("Removes the page for everyone. Parties with paid passes must be cancelled first.", style = RvType.bodyS, color = Rv.TextMuted)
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
 * Reads the picked image and returns the poster JPEG (85 %, lower if needed to stay under 5 MB), or null when it
 * can't be read. Only the 4:5 crop is decoded (BitmapRegionDecoder, sampled per [posterPlan]); then one
 * scale-and-rotate step makes it upright (EXIF) at most 1600 px tall. If the region can't be decoded, the whole
 * image is decoded at [PosterPlan.fallbackSample] so a huge panorama stays within budget. Runs off the main thread.
 */
internal fun preparePoster(context: Context, uri: Uri): ByteArray? = runCatching {
    val resolver = context.contentResolver
    // A bounds-only decode returns no bitmap by design; readImageBounds keeps only the sizes it writes.
    val (width, height) = readImageBounds({ resolver.openInputStream(uri) }) { stream, size ->
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(stream, null, options)
        size.width = options.outWidth
        size.height = options.outHeight
    } ?: return null
    val rotation = resolver.openInputStream(uri)?.use {
        when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } ?: 0
    val plan = posterPlan(width, height, rotation)
    val (sx, sy, sw, sh) = plan.src.toList()

    // The crop alone, at the plan's sample.
    val region: Bitmap? = runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            val decoder = if (Build.VERSION.SDK_INT >= 31) {
                BitmapRegionDecoder.newInstance(stream)
            } else {
                @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(stream, false)
            }
            try {
                decoder?.decodeRegion(Rect(sx, sy, sx + sw, sy + sh), BitmapFactory.Options().apply { inSampleSize = plan.sample })
            } finally {
                decoder?.recycle()
            }
        }
    }.getOrNull()

    val poster = if (region != null) {
        renderPoster(region, 0, 0, region.width, region.height, rotation, plan)
    } else {
        val s = plan.fallbackSample
        val whole = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
        } ?: return null
        val x = (sx / s).coerceIn(0, whole.width - 1)
        val y = (sy / s).coerceIn(0, whole.height - 1)
        renderPoster(whole, x, y, (sw / s).coerceIn(1, whole.width - x), (sh / s).coerceIn(1, whole.height - y), rotation, plan)
    }
    try {
        for (quality in listOf(85, 75, 65, 55)) {
            val out = ByteArrayOutputStream()
            poster.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= POSTER_MAX_BYTES) return out.toByteArray()
        }
        null
    } finally {
        poster.recycle()
    }
}.getOrNull()

/**
 * One createBitmap: the [w]×[h] crop of [source] at ([x], [y]) scaled to the plan's size and turned upright. Recycles
 * [source] (unless createBitmap handed it back unchanged).
 */
private fun renderPoster(source: Bitmap, x: Int, y: Int, w: Int, h: Int, rotation: Int, plan: PosterPlan): Bitmap {
    val uprightW = if (rotation % 180 == 0) w else h
    val scale = plan.outW.toFloat() / uprightW
    val matrix = Matrix().apply {
        postScale(scale, scale)
        if (rotation != 0) postRotate(rotation.toFloat())
    }
    val out = Bitmap.createBitmap(source, x, y, w, h, matrix, true)
    if (out !== source) source.recycle()
    return out
}
