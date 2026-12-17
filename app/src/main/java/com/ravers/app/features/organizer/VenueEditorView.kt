package com.ravers.app.features.organizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.model.PartyProblem
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.party.Area
import com.ravers.app.features.party.VenuePlan
import com.ravers.app.features.party.VenueZone
import com.ravers.app.features.party.hexColor
import com.ravers.app.features.profile.LabeledField
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

/*
 * The editor's Venue step (Task 7): room size, a top-down floor map with a 1 m grid where zones are dragged and
 * resized, a zone sheet, and a live 3D preview (the party page's renderer). The geometry rules live in
 * VenueEditor.kt; the map shows a gesture locally and commits it to the store when the finger lifts, so the 3D
 * preview redraws once per gesture.
 */

/** "40" or "24.5". */
private fun metres(v: Float): String =
    if (v == round(v)) v.toInt().toString() else String.format(Locale.US, "%.1f", v)

@Composable
private fun VenueError(text: String?) {
    if (text != null) RvInlineError(text)
}

internal fun LazyListScope.venueStep(store: PartyEditorStore) {
    item(key = "venue-title") { RvSectionHeader("Venue", top = 0.dp, bottom = 0.dp) }
    if (store.draft.venuePlan == null) {
        item(key = "venue-builtin") { BuiltInRoomCard(store) }
    } else {
        item(key = "venue-room") { RoomSizeCard(store) }
        item(key = "venue-plan") { PlanEditor(store) }
    }
    store.problems.filter { it.field.startsWith("venue_plan") }.forEachIndexed { k, p ->
        item(key = "venue-problem-$k") { VenueError(problemLine(store, p)) }
    }
}

/** A plan problem, with the zone's name when it is about one zone. */
private fun problemLine(store: PartyEditorStore, p: PartyProblem): String {
    val zone = p.index?.takeIf { p.field.startsWith("venue_plan.zones") }?.let { store.draft.venuePlan?.zones?.getOrNull(it) }
    val text = store.problemMessage(p)
    return if (zone != null) "${zone.name.ifBlank { "Zone ${p.index + 1}" }}: $text" else text
}

@Composable
private fun BuiltInRoomCard(store: PartyEditorStore) {
    RvCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Text("Built-in warehouse room", style = RvType.bodyStrong, color = Rv.Text)
            Text(
                "This party uses the standard 40 × 39 m warehouse: stage, front pit, main floor and a raised VIP deck. " +
                    "Start from it to change the room and its zones.",
                style = RvType.label,
                color = Rv.TextMuted,
            )
            if (!store.readOnly) {
                RvButton(
                    "Start from the standard warehouse room",
                    onClick = store::startCustomPlan,
                    variant = RvButtonVariant.Outline,
                )
            }
        }
    }
}

@Composable
private fun RoomSizeCard(store: PartyEditorStore) {
    val plan = store.draft.venuePlan ?: return
    val enabled = !store.readOnly
    // Re-seeded after every resize (and whenever the room changes), so the fields show the clamped size applied.
    var resizes by rememberSaveable { mutableIntStateOf(0) }
    var width by rememberSaveable(plan.width, resizes) { mutableStateOf(metres(plan.width)) }
    var depth by rememberSaveable(plan.depth, resizes) { mutableStateOf(metres(plan.depth)) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var refusal by remember { mutableStateOf<String?>(null) }
    val wr = roomWidthRange(plan)
    val dr = roomDepthRange(plan)
    RvCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Text("Room · ${metres(plan.width)} × ${metres(plan.depth)} m", style = RvType.bodyStrong.copy(fontFeatureSettings = "tnum"), color = Rv.Text)
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                LabeledField(
                    label = "Width (m)", value = width, placeholder = "40",
                    onChange = { v -> width = v.filter { it.isDigit() || it == '.' }.take(5) },
                    modifier = Modifier.weight(1f), keyboard = KeyboardType.Decimal, enabled = enabled,
                    hint = "${metres(wr.start)} to ${metres(wr.endInclusive)}",
                )
                LabeledField(
                    label = "Depth (m)", value = depth, placeholder = "39",
                    onChange = { v -> depth = v.filter { it.isDigit() || it == '.' }.take(5) },
                    modifier = Modifier.weight(1f), keyboard = KeyboardType.Decimal, enabled = enabled,
                    hint = "${metres(dr.start)} to ${metres(dr.endInclusive)}",
                )
            }
            if (enabled) {
                val w = width.toFloatOrNull()
                val d = depth.toFloatOrNull()
                RvButton(
                    "Resize room",
                    onClick = {
                        if (w != null && d != null) store.setRoomSize(w, d)
                        resizes++
                    },
                    variant = RvButtonVariant.Outline,
                    enabled = w != null && d != null && (w != plan.width || d != plan.depth),
                    size = RvButtonSize.Small,
                    disabledReason = when {
                        w == null || d == null -> "Enter a width and a depth in metres"
                        w == plan.width && d == plan.depth -> "Change the width or depth first"
                        else -> null
                    },
                )
                Text(
                    "The stage stays where it is. Zones outside a smaller room are pulled back in.",
                    style = RvType.caption, color = Rv.TextMuted,
                )
                TextAction("Use the built-in room instead", onClick = { refusal = null; confirm = true })
                VenueError(refusal)
            }
        }
    }
    if (confirm) {
        RvConfirmDialog(
            title = "Use the built-in room?",
            message = "This party's own room and zones are discarded.",
            confirmTitle = "Use built-in room",
            dismissTitle = "Keep this room",
            onConfirm = {
                refusal = store.useBuiltInRoom()
                confirm = false
            },
            onDismiss = { confirm = false },
        )
    }
}

@Composable
private fun PlanEditor(store: PartyEditorStore) {
    val plan = store.draft.venuePlan ?: return
    val enabled = !store.readOnly
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var sheetId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = plan.zone(selectedId)?.id
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Text(
            if (enabled) {
                "Tap a zone to select and edit it. Then drag it to move it, or drag its corner handle to resize it. Grid lines are 1 m apart; the stage is at the top."
            } else {
                "Tap a zone to see it. Grid lines are 1 m apart; the stage is at the top."
            },
            style = RvType.label,
            color = Rv.TextMuted,
        )
        ZoneMap(
            plan = plan,
            selected = selected,
            enabled = enabled,
            onTap = { id ->
                selectedId = id
                sheetId = id
            },
            onDragStart = { selectedId = it },
            onCommit = store::commitPlan,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            plan.zones.forEachIndexed { i, z ->
                val bad = store.problems.any { it.field.startsWith("venue_plan.zones.") && it.index == i }
                SelectChip(if (bad) "${z.name.ifBlank { "Zone ${i + 1}" }} · fix" else z.name.ifBlank { "Zone ${i + 1}" }, selected = z.id == selected, role = Role.RadioButton) {
                    selectedId = z.id
                    sheetId = z.id
                }
            }
        }
        if (enabled && plan.zones.size < MAX_ZONES) {
            RvButton(
                "Add zone",
                onClick = {
                    store.addZone()?.let {
                        selectedId = it
                        sheetId = it
                    }
                },
                variant = RvButtonVariant.Outline,
                leadingSymbol = "rv.add",
                size = RvButtonSize.Small,
            )
        }
        Text("Passes with no zone stand in", style = RvType.label, color = Rv.TextMuted)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            plan.zones.forEach { z ->
                SelectChip(z.name.ifBlank { z.id }, selected = (plan.defaultZone ?: plan.zones.first().id) == z.id, role = Role.RadioButton, enabled = enabled) {
                    if (enabled) store.setDefaultZone(z.id)
                }
            }
        }
        // 12 column gap + 20 = the 2b 32 above a section head.
        RvSectionHeader("3D preview", top = RvSpace.cardInner, bottom = 0.dp)
        Text(
            if (selected == null) "How ravers will see your room. Tap a zone to stand in it." else "The stage from ${plan.zone(selected)?.name?.ifBlank { null } ?: "this zone"}. Pick another zone to move the camera.",
            style = RvType.label,
            color = Rv.TextMuted,
        )
        val d = store.draft
        com.ravers.app.features.party.VenueScene(
            plan = plan,
            offers = emptyMap(),
            left = emptyMap(),
            selectedZoneId = selected ?: "",
            heldZoneId = null,
            onSelect = { selectedId = it.ifEmpty { null } },
            theme = com.ravers.app.features.party.venueThemeFor(d.id, d.name, d.lineup.map { it.artist }),
        )
    }
    val sheetZone = plan.zone(sheetId)
    if (sheetZone != null) {
        RvBottomSheet(onDismiss = { sheetId = null }) {
            ZoneSheet(
                store, plan, sheetZone,
                onClose = { sheetId = null },
                onRemoved = {
                    sheetId = null
                    selectedId = null
                },
            )
        }
    }
}

// ───────────────────────── Zone sheet ─────────────────────────

@Composable
private fun ZoneSheet(store: PartyEditorStore, plan: VenuePlan, zone: VenueZone, onClose: () -> Unit, onRemoved: () -> Unit) {
    val enabled = !store.readOnly
    val id = zone.id
    val index = plan.zones.indexOfFirst { it.id == id }
    fun err(field: String) = store.problemFor(field, index)?.let(store::problemMessage)
    var refusal by remember(id) { mutableStateOf<String?>(null) }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Column(Modifier.weight(1f)) {
                Text(zone.name.ifBlank { "Zone ${index + 1}" }, style = RvType.title, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("ID $id", style = RvType.codeS, color = Rv.TextDim)
            }
            CircleIconButton("rv.close", contentDescription = "Close zone", onClick = onClose)
        }
        LabeledField(
            label = "Name", value = zone.name, placeholder = "Main floor", onChange = { store.setZoneName(id, it) },
            capitalization = KeyboardCapitalization.Words, enabled = enabled, error = err("venue_plan.zones.name"),
        )
        Text("Colour", style = RvType.label, color = Rv.TextMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            ZoneColorPresets.forEach { (label, color) ->
                Swatch(color, label, selected = zone.color == color, enabled = enabled) { store.setZoneColor(id, color) }
            }
        }
        VenueError(err("venue_plan.zones.color"))
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            var capacity by rememberSaveable(id) { mutableStateOf(zone.capacity.takeIf { it > 0 }?.toString().orEmpty()) }
            LabeledField(
                label = "Capacity", value = capacity, placeholder = "150",
                onChange = { v -> capacity = v.filter(Char::isDigit).take(6); store.setZoneCapacity(id, capacity.toIntOrNull() ?: 0) },
                modifier = Modifier.weight(1f), keyboard = KeyboardType.Number, enabled = enabled,
                error = err("venue_plan.zones.capacity"),
            )
            var height by rememberSaveable(id) { mutableStateOf(metres(zone.elevation)) }
            LabeledField(
                label = "Height (m)", value = height, placeholder = "0",
                onChange = { v -> height = v.filter { it.isDigit() || it == '.' }.take(5); store.setZoneElevation(id, height.toFloatOrNull() ?: 0f) },
                modifier = Modifier.weight(1f), keyboard = KeyboardType.Decimal, enabled = enabled,
                hint = "0 is the floor; a deck is raised",
                error = err("venue_plan.zones.elevation"),
            )
        }
        LabeledField(
            label = "View", value = zone.view, placeholder = "Front centre", onChange = { store.setZoneView(id, it) },
            capitalization = KeyboardCapitalization.Sentences, enabled = enabled, error = err("venue_plan.zones.view"),
        )
        LabeledField(
            label = "Entry", value = zone.entry, placeholder = "Gate A", onChange = { store.setZoneEntry(id, it) },
            capitalization = KeyboardCapitalization.Words, enabled = enabled, error = err("venue_plan.zones.entry"),
        )
        var includes by rememberSaveable(id) { mutableStateOf(zone.includes.joinToString(", ")) }
        LabeledField(
            label = "Includes", value = includes, placeholder = "Private bar, Seating",
            onChange = { v -> includes = v; store.setZoneIncludes(id, v.split(',').map { it.trim() }.filter { it.isNotEmpty() }) },
            capitalization = KeyboardCapitalization.Sentences, enabled = enabled, hint = "Separate with commas",
            error = err("venue_plan.zones.includes"),
        )
        val a = zone.area
        Text(
            "Place · ${metres(a.x1 - a.x0)} × ${metres(a.z1 - a.z0)} m, ${zone.distanceLabel.lowercase()} from the stage",
            style = RvType.label.copy(fontFeatureSettings = "tnum"),
            color = Rv.TextMuted,
        )
        if (enabled) {
            // One-metre steps: the same rules as dragging, and reachable without it.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Text("Move", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.width(48.dp))
                CircleIconButton("chevron.left", contentDescription = "Move left 1 m") { store.moveZoneBy(id, -1f, 0f) }
                CircleIconButton("rv.collapse", contentDescription = "Move 1 m towards the stage") { store.moveZoneBy(id, 0f, -1f) }
                CircleIconButton("rv.expand", contentDescription = "Move 1 m away from the stage") { store.moveZoneBy(id, 0f, 1f) }
                CircleIconButton("chevron.right", contentDescription = "Move right 1 m") { store.moveZoneBy(id, 1f, 0f) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Text("Size", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.width(48.dp))
                CircleIconButton("rv.remove", size = 36.dp, iconSize = 16.dp, contentDescription = "1 m narrower") { store.resizeZoneBy(id, ZoneEdge.Right, -1f) }
                CircleIconButton("rv.add", size = 36.dp, iconSize = 16.dp, contentDescription = "1 m wider") { store.resizeZoneBy(id, ZoneEdge.Right, 1f) }
                Text("Width", style = RvType.caption, color = Rv.TextDim)
                Box(Modifier.width(RvSpace.s))
                CircleIconButton("rv.remove", size = 36.dp, iconSize = 16.dp, contentDescription = "1 m shallower") { store.resizeZoneBy(id, ZoneEdge.Back, -1f) }
                CircleIconButton("rv.add", size = 36.dp, iconSize = 16.dp, contentDescription = "1 m deeper") { store.resizeZoneBy(id, ZoneEdge.Back, 1f) }
                Text("Depth", style = RvType.caption, color = Rv.TextDim)
            }
        }
        VenueError(err("venue_plan.zones.area"))
        if (enabled) {
            VenueError(refusal)
            RvButton(
                "Remove zone",
                onClick = {
                    refusal = store.removeZone(id)
                    if (refusal == null) onRemoved()
                },
                variant = RvButtonVariant.Destructive,
                leadingSymbol = "trash",
            )
        }
        Box(Modifier.height(RvSpace.l))
    }
}

@Composable
private fun Swatch(color: Color, label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(RvSpace.touch)
            .semantics {
                contentDescription = "$label (${hexColor(color)})"
                this.selected = selected
                role = Role.RadioButton
            }
            .pressable(enabled = enabled, role = null, pressedScale = 0.9f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(color)
                .border(if (selected) 3.dp else 1.dp, if (selected) Rv.Text else Rv.Border, CircleShape),
        )
    }
}

// ───────────────────────── Floor map ─────────────────────────

/**
 * Room metres ↔ canvas pixels (x across, z down the canvas; the stage is at the top). Metres are square unless
 * the room is so wide and shallow that the map needs stretching down to stay usable (see [mapGeo]).
 */
internal class MapGeo(
    private val minX: Float,
    private val minZ: Float,
    val scaleX: Float,
    val scaleZ: Float,
    private val left: Float,
    private val top: Float,
    /** The canvas height, padding included. */
    val heightPx: Float,
) {
    fun x(m: Float) = left + (m - minX) * scaleX
    fun z(m: Float) = top + (m - minZ) * scaleZ
    fun rect(a: Area) = Rect(x(a.x0), z(a.z0), x(a.x1), z(a.z1))
    fun corner(a: Area) = Offset(x(a.x1), z(a.z1))
}

/**
 * The map for [plan] in a canvas [widthPx] wide with [padPx] all round: the room fits across (and at most 1.3 ×
 * the width down) with square metres, but is never drawn less than [minHeightPx] deep (a wide shallow room is
 * stretched down so its zones stay big enough to grab).
 */
internal fun mapGeo(plan: VenuePlan, widthPx: Float, padPx: Float, minHeightPx: Float): MapGeo {
    val inner = (widthPx - 2 * padPx).coerceAtLeast(1f)
    val scale = minOf(inner / plan.width, inner * 1.3f / plan.depth)
    val scaleZ = maxOf(scale, minHeightPx / plan.depth)
    return MapGeo(
        plan.minX, plan.minZ, scale, scaleZ,
        left = padPx + (inner - plan.width * scale) / 2f,
        top = padPx,
        heightPx = plan.depth * scaleZ + 2 * padPx,
    )
}

/** What a finger that goes down on the map will do if it drags. */
internal sealed interface MapIntent {
    /** Not the map's: the page scrolls (a tap still selects, see the tap detector). */
    data object None : MapIntent
    data class Move(val id: String) : MapIntent
    data class Resize(val id: String) : MapIntent
}

/**
 * The drag a touch at [pos] starts. Only the already [selected] zone can be dragged, so a page scroll that starts
 * on another zone never moves it. Its far-corner handle reaches [handlePx] (outside the zone too), but inside
 * the zone no further than 0.4 × the zone's shorter side, so the body of a small zone still moves it.
 */
internal fun dragIntent(plan: VenuePlan, selected: String?, geo: MapGeo, pos: Offset, handlePx: Float): MapIntent {
    val zone = plan.zone(selected) ?: return MapIntent.None
    val r = geo.rect(zone.area)
    val toCorner = (pos - geo.corner(zone.area)).getDistance()
    val inside = r.contains(pos)
    val reach = if (inside) minOf(handlePx, 0.4f * minOf(r.width, r.height)) else handlePx
    return when {
        toCorner <= reach -> MapIntent.Resize(zone.id)
        inside -> MapIntent.Move(zone.id)
        else -> MapIntent.None
    }
}

/** The zone under [pos]: the selected one first, then the top-most (last drawn). */
private fun hitZone(plan: VenuePlan, selected: String?, geo: MapGeo, pos: Offset): VenueZone? {
    val order = listOfNotNull(plan.zone(selected)) + plan.zones.asReversed().filter { it.id != selected }
    return order.firstOrNull { geo.rect(it.area).contains(pos) }
}

@Composable
private fun ZoneMap(
    plan: VenuePlan,
    selected: String?,
    enabled: Boolean,
    onTap: (String?) -> Unit,
    onDragStart: (String) -> Unit,
    onCommit: (VenuePlan) -> Unit,
) {
    // The plan while a finger is down; committed (and the 3D preview redrawn) when it lifts.
    var live by remember { mutableStateOf<VenuePlan?>(null) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val pad = with(density) { 14.dp.toPx() }
    val handleR = with(density) { 10.dp.toPx() }
    val handleHit = with(density) { 26.dp.toPx() }
    val minHeight = with(density) { 160.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val geo = mapGeo(plan, constraints.maxWidth.toFloat(), pad, minHeight)
        val heightPx = geo.heightPx
        val currentPlan by rememberUpdatedState(plan)
        val currentSelected by rememberUpdatedState(selected)
        val currentGeo by rememberUpdatedState(geo)
        val tap by rememberUpdatedState(onTap)
        val dragStart by rememberUpdatedState(onDragStart)
        val commit by rememberUpdatedState(onCommit)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(with(density) { heightPx.toDp() })
                .semantics {
                    contentDescription = "Floor map, ${metres(plan.width)} by ${metres(plan.depth)} metres, " +
                        "${plan.zones.size} zones: ${plan.zones.joinToString { it.name }}. Use the zone buttons below to edit."
                }
                .pointerInput(Unit) {
                    detectTapGestures { pos -> tap(hitZone(currentPlan, currentSelected, currentGeo, pos)?.id) }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = currentPlan
                        val g = currentGeo
                        // Only the selected zone drags; anywhere else the touch is the list's (it scrolls).
                        val (targetId, resizing) = when (val intent = dragIntent(start, currentSelected, g, down.position, handleHit)) {
                            MapIntent.None -> return@awaitEachGesture
                            is MapIntent.Move -> intent.id to false
                            is MapIntent.Resize -> intent.id to true
                        }
                        val target = start.zone(targetId) ?: return@awaitEachGesture
                        val a = target.area
                        fun planFor(total: Offset): VenuePlan {
                            val dx = total.x / g.scaleX
                            val dz = total.y / g.scaleZ
                            // Snap the dragged edges to the 1 m grid.
                            return if (resizing) {
                                val p = resizeZone(start, target.id, ZoneEdge.Right, round(a.x1 + dx) - a.x1)
                                resizeZone(p, target.id, ZoneEdge.Back, round(a.z1 + dz) - a.z1)
                            } else {
                                moveZone(start, target.id, round(a.x0 + dx) - a.x0, round(a.z0 + dz) - a.z0)
                            }
                        }
                        val first = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                            ?: return@awaitEachGesture
                        dragStart(target.id)
                        live = planFor(first.position - down.position)
                        val finished = drag(first.id) { change ->
                            change.consume()
                            live = planFor(change.position - down.position)
                        }
                        val result = live
                        live = null
                        if (finished && result != null && result != start) commit(result)
                    }
                },
        ) {
            drawPlan(live ?: plan, selected, geo, measurer, if (enabled) handleR else 0f)
        }
    }
}

private val GridMinor = Color.White.copy(alpha = 0.05f)
private val GridMajor = Color.White.copy(alpha = 0.11f)
private val StageFill = Rv.Surface3

private fun DrawScope.drawPlan(plan: VenuePlan, selected: String?, g: MapGeo, measurer: TextMeasurer, handleR: Float) {
    val room = Rect(g.x(plan.minX), g.z(plan.minZ), g.x(plan.maxX), g.z(plan.maxZ))
    drawRect(Rv.Surface, room.topLeft, room.size)

    // The grid: every metre when the squares are big enough to see, else every 5 or 10 m.
    val px = 5.dp.toPx()
    fun step(scale: Float) = when {
        scale >= px -> 1
        scale * 5 >= px -> 5
        else -> 10
    }
    val stepX = step(g.scaleX)
    val stepZ = step(g.scaleZ)
    for (m in ceil(plan.minX).toInt()..floor(plan.maxX).toInt()) {
        if (m % stepX != 0) continue
        val x = g.x(m.toFloat())
        drawLine(if (m % 5 == 0) GridMajor else GridMinor, Offset(x, room.top), Offset(x, room.bottom), 1f)
    }
    for (m in ceil(plan.minZ).toInt()..floor(plan.maxZ).toInt()) {
        if (m % stepZ != 0) continue
        val z = g.z(m.toFloat())
        drawLine(if (m % 5 == 0) GridMajor else GridMinor, Offset(room.left, z), Offset(room.right, z), 1f)
    }

    // The stage, its lip in bone (red is kept for the one primary action).
    val st = g.rect(plan.stage)
    drawRect(StageFill, st.topLeft, st.size)
    drawLine(Rv.Text, Offset(st.left, st.bottom), Offset(st.right, st.bottom), 2.dp.toPx())
    label(measurer, "Stage", st, Rv.TextMuted, centred = true)

    plan.landmarks.forEach { l ->
        val c = Offset(g.x(l.x), g.z(l.z))
        drawCircle(Rv.TextDim, 2.5.dp.toPx(), c)
    }

    // Zones, the selected one on top with its resize handle.
    val ordered = plan.zones.filter { it.id != selected } + listOfNotNull(plan.zone(selected))
    ordered.forEach { z ->
        val r = g.rect(z.area)
        val isSelected = z.id == selected
        drawRect(z.color.copy(alpha = if (isSelected) 0.34f else 0.2f), r.topLeft, r.size)
        drawRect(z.color, r.topLeft, r.size, style = Stroke(if (isSelected) 2.5.dp.toPx() else 1.dp.toPx()))
        label(measurer, z.name, r, Rv.Text, centred = false)
        if (isSelected && handleR > 0f) {
            val c = g.corner(z.area)
            drawCircle(Rv.Text, handleR, c)
            drawCircle(z.color, handleR - 3.dp.toPx(), c)
        }
    }
    drawRect(Rv.BorderStrong, room.topLeft, room.size, style = Stroke(1.dp.toPx()))
}

/** [text] inside [r] (top-left or centred), one line, cut short with an ellipsis; skipped when [r] is too small. */
private fun DrawScope.label(measurer: TextMeasurer, text: String, r: Rect, color: Color, centred: Boolean) {
    val inset = 4.dp.toPx()
    val maxW = (r.width - 2 * inset).toInt()
    if (text.isBlank() || maxW < 16.dp.toPx() || r.height < 16.dp.toPx()) return
    val layout = measurer.measure(
        text,
        style = RvType.monoS.copy(color = color),
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        constraints = Constraints(maxWidth = maxW),
    )
    val topLeft = if (centred) {
        Offset(r.center.x - layout.size.width / 2f, r.center.y - layout.size.height / 2f)
    } else {
        Offset(r.left + inset, r.top + inset)
    }
    drawText(layout, topLeft = topLeft)
}
