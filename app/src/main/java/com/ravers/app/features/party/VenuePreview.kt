package com.ravers.app.features.party

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.pressable
import com.ravers.app.core.model.Pass
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * "VENUE MAP": a floor plan where each ticket zone is a tile; picking one opens a 3D view of the
 * stage from where that ticket stands, with the zone's fixed facts and a BOOK button.
 */
@Composable
fun VenueSection(
    plan: VenuePlan,
    passes: List<Pass>,
    heldZoneId: String?,
    selectedZoneId: String?,
    onSelect: (String) -> Unit,
    onBook: ((Pass) -> Unit)?,
) {
    // The cheapest open ticket for each zone is the one BOOK opens.
    val offers: Map<String, Pass> = remember(plan, passes) {
        passes.filter { (it.remaining ?: 1) > 0 }
            .groupBy { plan.zoneFor(it).id }
            .mapValues { (_, list) -> list.minBy { it.price } }
    }
    val left: Map<String, Int?> = remember(plan, passes) {
        passes.groupBy { plan.zoneFor(it).id }.mapValues { (_, list) ->
            if (list.any { it.remaining == null }) null else list.sumOf { it.remaining ?: 0 }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        SectionHeader("Venue map")
        Text(
            if (selectedZoneId == null) "Tap a zone to see the stage from there." else "Drag the view to look around.",
            style = RvType.bodyS,
            color = Rv.TextMuted,
        )
        VenueMap(plan, offers, left, selectedZoneId, heldZoneId, onSelect)
        val zone = plan.zone(selectedZoneId)
        AnimatedContent(
            zone,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
            label = "stageView",
        ) { z ->
            if (z != null) {
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    StageView(plan, z)
                    ZoneFacts(z)
                    val offer = offers[z.id]
                    when {
                        z.id == heldZoneId -> RvButton("YOUR SPOT", {}, variant = RvButtonVariant.Secondary, enabled = false, leadingSymbol = "checkmark")
                        onBook == null -> Unit
                        offer == null -> RvButton("${z.name} SOLD OUT", {}, variant = RvButtonVariant.Secondary, enabled = false)
                        else -> RvButton("BOOK ${z.name} · ${Fmt.rupees(offer.price)}", { onBook(offer) }, leadingSymbol = "ticket.fill")
                    }
                }
            }
        }
    }
}

// ───────────────────────── Floor plan ─────────────────────────

@Composable
private fun VenueMap(
    plan: VenuePlan,
    offers: Map<String, Pass>,
    left: Map<String, Int?>,
    selectedZoneId: String?,
    heldZoneId: String?,
    onSelect: (String) -> Unit,
) {
    val shape = RvRadius.shapeM
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .aspectRatio(plan.width / plan.depth)
            .clip(shape)
            .background(Color(0xFF0A0B0E))
            .border(1.dp, Rv.Border, shape),
    ) {
        val w = maxWidth
        val h = maxHeight
        fun px(x: Float): Dp = w * ((x - plan.minX) / plan.width)
        fun pz(z: Float): Dp = h * ((z - plan.minZ) / plan.depth)

        Canvas(Modifier.fillMaxSize()) { drawPlanBackdrop(plan, plan.zone(selectedZoneId)) }

        Text("GRID 5 M", style = RvType.monoS, color = Rv.TextDim, modifier = Modifier.offset(RvSpace.m, RvSpace.m))
        // Stage label, centred on the stage block.
        Box(
            Modifier
                .offset(px(plan.stage.x0), pz(plan.stage.z0))
                .size(px(plan.stage.x1) - px(plan.stage.x0), pz(plan.stage.z1) - pz(plan.stage.z0)),
            contentAlignment = Alignment.Center,
        ) { Text("STAGE", style = RvType.eyebrow, color = Rv.Text) }

        plan.landmarks.forEach { mark ->
            Text(
                "+${mark.label}",
                style = RvType.monoS,
                color = Rv.TextDim,
                maxLines = 1,
                modifier = Modifier
                    .offset(px(mark.x) - 22.dp, pz(mark.z) - 7.dp)
                    .width(44.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }

        plan.zones.forEach { zone ->
            val a = zone.area
            ZoneTile(
                zone = zone,
                offer = offers[zone.id],
                left = left[zone.id],
                selected = zone.id == selectedZoneId,
                dimmed = selectedZoneId != null && zone.id != selectedZoneId,
                held = zone.id == heldZoneId,
                modifier = Modifier
                    .offset(px(a.x0), pz(a.z0))
                    .size(px(a.x1) - px(a.x0), pz(a.z1) - pz(a.z0)),
                onClick = { onSelect(zone.id) },
            )
        }
    }
}

private fun DrawScope.drawPlanBackdrop(plan: VenuePlan, selected: VenueZone?) {
    val sx = size.width / plan.width
    val sz = size.height / plan.depth
    fun x(m: Float) = (m - plan.minX) * sx
    fun z(m: Float) = (m - plan.minZ) * sz

    // 5 m grid.
    val grid = Color.White.copy(alpha = 0.05f)
    var gx = (plan.minX / 5f).toInt() * 5f
    while (gx <= plan.maxX) { drawLine(grid, Offset(x(gx), 0f), Offset(x(gx), size.height), 1f); gx += 5f }
    var gz = (plan.minZ / 5f).toInt() * 5f
    while (gz <= plan.maxZ) { drawLine(grid, Offset(0f, z(gz)), Offset(size.width, z(gz)), 1f); gz += 5f }

    // Stage: red slab with a soft wash spilling onto the floor.
    val st = plan.stage
    drawRect(
        Brush.radialGradient(
            listOf(Rv.Red.copy(alpha = 0.28f), Color.Transparent),
            center = Offset(x(st.cx), z(st.z1)),
            radius = size.width * 0.45f,
        ),
    )
    drawRect(
        Brush.verticalGradient(listOf(Rv.RedDeep, Rv.Red), startY = z(st.z0), endY = z(st.z1)),
        topLeft = Offset(x(st.x0), z(st.z0)),
        size = Size(x(st.x1) - x(st.x0), z(st.z1) - z(st.z0)),
        alpha = 0.85f,
    )

    // Sightline from the chosen zone to the stage lip.
    selected?.let { zone ->
        val from = Offset(x(zone.area.cx), z(zone.area.cz))
        val wash = Path().apply {
            moveTo(from.x, from.y)
            lineTo(x(st.x0), z(st.z1))
            lineTo(x(st.x1), z(st.z1))
            close()
        }
        drawPath(wash, Brush.verticalGradient(listOf(zone.color.copy(alpha = 0.22f), zone.color.copy(alpha = 0.04f)), startY = z(st.z1), endY = from.y))
    }

    // Corner brackets.
    val b = 14.dp.toPx()
    val inset = 6.dp.toPx()
    val c = Rv.BorderStrong
    val stroke = 1.5.dp.toPx()
    listOf(
        Offset(inset, inset) to Offset(1f, 1f),
        Offset(size.width - inset, inset) to Offset(-1f, 1f),
        Offset(inset, size.height - inset) to Offset(1f, -1f),
        Offset(size.width - inset, size.height - inset) to Offset(-1f, -1f),
    ).forEach { (p, d) ->
        drawLine(c, p, Offset(p.x + b * d.x, p.y), stroke)
        drawLine(c, p, Offset(p.x, p.y + b * d.y), stroke)
    }
}

@Composable
private fun ZoneTile(
    zone: VenueZone,
    offer: Pass?,
    left: Int?,
    selected: Boolean,
    dimmed: Boolean,
    held: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val alpha by animateFloatAsState(if (dimmed) 0.45f else 1f, tween(220), label = "zoneAlpha")
    val shape = RoundedCornerShape(3.dp)
    val price = offer?.let { Fmt.rupees(it.price) } ?: "SOLD OUT"
    Box(
        modifier
            .alpha(alpha)
            .semantics {
                role = Role.Button
                this.selected = selected
                contentDescription = "${zone.name.lowercase().replaceFirstChar { it.uppercase() }}, $price" +
                    (if (held) ", your ticket" else "") + ", ${zone.distanceLabel.lowercase()} from the stage"
                stateDescription = if (selected) "Showing view" else "Tap to see the view"
            }
            .clip(shape)
            .background(zone.color.copy(alpha = if (selected) 0.20f else 0.08f))
            .border(if (selected) 2.dp else 1.5.dp, zone.color.copy(alpha = if (selected) 1f else 0.8f), shape)
            .pressable(pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = RvSpace.s, vertical = RvSpace.xs),
    ) {
        Column(Modifier.fillMaxSize().clearAndSetSemantics {}, verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(zone.name, style = RvType.monoS, color = zone.color, maxLines = 1, overflow = TextOverflow.Clip, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(RvSpace.xs))
                Text(price, style = RvType.monoS, color = Rv.Text, maxLines = 1)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                if (held) {
                    Text(
                        "YOU",
                        style = RvType.monoS,
                        color = Rv.Background,
                        modifier = Modifier.background(zone.color, RoundedCornerShape(2.dp)).padding(horizontal = RvSpace.xs),
                    )
                } else {
                    Text(zone.distanceLabel, style = RvType.monoS, color = Rv.TextMuted, maxLines = 1)
                }
                left?.let { Text("$it LEFT", style = RvType.monoS, color = if (it <= 20) Rv.Warning else Rv.TextDim, maxLines = 1) }
            }
        }
    }
}

// ───────────────────────── 3D view ─────────────────────────

private const val STAGE_HEIGHT = 1.2f
private val ScreenColorTop = Color(0xFFFF2D55)
private val ScreenColorBottom = Color(0xFF3A0610)

/** A seeded crowd, so the room looks the same every time it opens. */
private class CrowdDot(val x: Float, val y: Float, val z: Float, val phase: Float, val heat: Float)

private fun crowdFor(plan: VenuePlan): List<CrowdDot> {
    val rnd = Random(7)
    val dots = ArrayList<CrowdDot>(1100)
    fun fill(count: Int, x0: Float, x1: Float, z0: Float, z1: Float, floorY: Float) {
        repeat(count) {
            val x = x0 + rnd.nextFloat() * (x1 - x0)
            val z = z0 + rnd.nextFloat() * (z1 - z0)
            val heat = ((13f - z) / 12f).coerceIn(0f, 1f) * (1f - kotlin.math.abs(x) / 30f)
            dots += CrowdDot(x, floorY + 1.45f + rnd.nextFloat() * 0.25f, z, rnd.nextFloat() * 6.28f, heat.coerceIn(0f, 1f))
        }
    }
    plan.zones.forEach { zone ->
        val a = zone.area
        val count = ((a.x1 - a.x0) * (a.z1 - a.z0) * zone.crowdDensity).toInt().coerceAtMost(700)
        fill(count, a.x0 + 0.4f, a.x1 - 0.4f, a.z0 + 0.3f, a.z1 - 0.3f, zone.elevation)
    }
    // Stragglers between zones, 8-24 m out; in a shallower room, spread over the floor in front of the stage.
    val front = plan.stage.z1.coerceAtMost(plan.maxZ)
    var near = 8f.coerceIn(front, plan.maxZ)
    val far = 24f.coerceIn(front, plan.maxZ)
    if (far - near < 4f) near = maxOf(front, far - 4f)
    fill(60, plan.minX + 2f, plan.maxX - 2f, near, far, 0f)
    return dots
}

/** The 3D view of [plan]'s stage from [zone] (also the party editor's live preview). */
@Composable
internal fun StageView(plan: VenuePlan, zone: VenueZone) {
    val reduced = LocalReducedMotion.current
    val scope = rememberCoroutineScope()
    val look = remember(zone.id) { Animatable(0f) }
    // Rebuilt only when what the crowd stands on changes (not on a zone's name or capacity being typed).
    val crowdKey = listOf(plan.minX, plan.maxX, plan.minZ, plan.maxZ, plan.stage) +
        plan.zones.map { Triple(it.area, it.crowdDensity, it.elevation) }
    val crowd = remember(crowdKey) { crowdFor(plan) }
    // Only animate while some of the view is on screen: offscreen, the rig holds still and costs nothing.
    var onScreen by remember { mutableStateOf(false) }
    val time: State<Float> = if (reduced || !onScreen) {
        remember { mutableFloatStateOf(1.3f) }
    } else {
        rememberInfiniteTransition(label = "stage").animateFloat(
            0f, (2 * PI).toFloat() * 4f,
            infiniteRepeatable(tween(24_000, easing = LinearEasing), RepeatMode.Restart),
            label = "stageTime",
        )
    }
    val shape = RvRadius.shapeM

    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.86f)
                .onGloballyPositioned { onScreen = it.boundsInWindow().height > 1f }
                .clip(shape)
                .background(Color(0xFF07070A))
                .border(1.5.dp, zone.color.copy(alpha = 0.85f), shape)
                .semantics {
                    contentDescription = "3D view of the stage from ${zone.name.lowercase()}: ${zone.view.lowercase()}, ${zone.distanceLabel.lowercase()} from the stage"
                }
                .pointerInput(zone.id) {
                    detectHorizontalDragGestures { change, drag ->
                        change.consume()
                        val next = (look.value - drag / size.width * 1.4f).coerceIn(-StageCamera.MAX_LOOK, StageCamera.MAX_LOOK)
                        scope.launch { look.snapTo(next) }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) { drawStage(plan, zone, look.value, time.value, crowd) }
            Text(
                "VIEW FROM ${zone.name}",
                style = RvType.monoS,
                color = zone.color,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(RvSpace.m)
                    .background(Rv.Background.copy(alpha = 0.7f), RoundedCornerShape(3.dp))
                    .padding(horizontal = RvSpace.s, vertical = RvSpace.xxs),
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            CircleIconButton("chevron.left", contentDescription = "Look left", background = Rv.Surface2) {
                scope.launch { look.animateTo((look.value - 0.3f).coerceAtLeast(-StageCamera.MAX_LOOK), tween(if (reduced) 0 else 320)) }
            }
            LookTrack(look.value, Modifier.weight(1f))
            CircleIconButton("chevron.right", contentDescription = "Look right", background = Rv.Surface2) {
                scope.launch { look.animateTo((look.value + 0.3f).coerceAtMost(StageCamera.MAX_LOOK), tween(if (reduced) 0 else 320)) }
            }
        }
    }
}

@Composable
private fun LookTrack(look: Float, modifier: Modifier) {
    val shape = RvRadius.shapeS
    Box(
        modifier
            .height(40.dp)
            .clip(shape)
            .background(Rv.Surface)
            .border(1.dp, Rv.Hairline, shape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text("DRAG TO LOOK AROUND", style = RvType.monoS, color = Rv.TextDim, modifier = Modifier.align(Alignment.TopCenter).padding(top = RvSpace.xs))
        Canvas(Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = RvSpace.m)) {
            val y = size.height - 8.dp.toPx()
            for (i in 0..24) {
                val x = size.width * i / 24f
                drawLine(Rv.Border, Offset(x, y), Offset(x, y - if (i % 6 == 0) 6.dp.toPx() else 3.dp.toPx()), 1f)
            }
            val t = (look / StageCamera.MAX_LOOK + 1f) / 2f
            val mx = size.width * t
            drawLine(Rv.Red, Offset(mx, y + 2.dp.toPx()), Offset(mx, y - 12.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawStage(plan: VenuePlan, zone: VenueZone, look: Float, t: Float, crowd: List<CrowdDot>) {
    val (ex, ey, ez) = zone.eye
    val cam = StageCamera(V3(ex, ey, ez), V3(0f, 3.4f, -2f), look, size.width, size.height)
    val st = plan.stage

    // Haze behind the rig.
    drawRect(Brush.verticalGradient(listOf(Color(0xFF1A0408), Color(0xFF07070A)), endY = size.height * 0.75f))

    // Floor grid.
    val grid = Color.White.copy(alpha = 0.06f)
    var gx = plan.minX
    while (gx <= plan.maxX) { line(cam, V3(gx, 0f, st.z1), V3(gx, 0f, plan.maxZ), grid, 1f); gx += 2.5f }
    var gz = 0f
    while (gz <= plan.maxZ) { line(cam, V3(plan.minX, 0f, gz), V3(plan.maxX, 0f, gz), grid, 1f); gz += 2.5f }

    // Stage deck.
    quad(cam, V3(st.x0, STAGE_HEIGHT, st.z0), V3(st.x1, STAGE_HEIGHT, st.z0), V3(st.x1, STAGE_HEIGHT, st.z1), V3(st.x0, STAGE_HEIGHT, st.z1), Brush.linearGradient(listOf(Color(0xFF1B1B22), Color(0xFF101015))))
    quad(cam, V3(st.x0, 0f, st.z1), V3(st.x1, 0f, st.z1), V3(st.x1, STAGE_HEIGHT, st.z1), V3(st.x0, STAGE_HEIGHT, st.z1), Brush.verticalGradient(listOf(Color(0xFF17171C), Color(0xFF060608))))
    line(cam, V3(st.x0, STAGE_HEIGHT, st.z1), V3(st.x1, STAGE_HEIGHT, st.z1), Rv.Red, 2f)

    // LED wall with moving equaliser bars.
    val sx0 = -7f
    val sx1 = 7f
    val sy0 = 2.4f
    val sy1 = 8.2f
    val sz = st.z0 + 0.6f
    quad(cam, V3(sx0, sy1, sz), V3(sx1, sy1, sz), V3(sx1, sy0, sz), V3(sx0, sy0, sz), Brush.verticalGradient(listOf(ScreenColorTop.copy(alpha = 0.55f), ScreenColorBottom)))
    val bars = 22
    for (i in 0 until bars) {
        val bx0 = sx0 + (sx1 - sx0) * i / bars + 0.08f
        val bx1 = sx0 + (sx1 - sx0) * (i + 1) / bars - 0.08f
        val level = 0.25f + 0.6f * ((sin(t * 1.7f + i * 0.55f) + 1f) / 2f) * ((cos(t * 0.9f - i * 0.3f) + 1.4f) / 2.4f)
        val top = sy0 + (sy1 - sy0) * level.coerceIn(0.1f, 0.95f)
        quad(cam, V3(bx0, top, sz - 0.01f), V3(bx1, top, sz - 0.01f), V3(bx1, sy0 + 0.1f, sz - 0.01f), V3(bx0, sy0 + 0.1f, sz - 0.01f), Brush.verticalGradient(listOf(Color(0xFFFFD1D8), Rv.Red)), alpha = 0.55f)
    }
    // Scanlines.
    var ly = sy0
    while (ly <= sy1) { line(cam, V3(sx0, ly, sz - 0.02f), V3(sx1, ly, sz - 0.02f), Color.Black.copy(alpha = 0.35f), 1f); ly += 0.35f }
    // Wall frame.
    line(cam, V3(sx0, sy0, sz), V3(sx1, sy0, sz), Rv.BorderStrong, 1.5f)
    line(cam, V3(sx0, sy1, sz), V3(sx1, sy1, sz), Rv.BorderStrong, 1.5f)

    // Truss: two towers and a header, drawn as lattice.
    val trussColor = Color(0xFFB9B4C2).copy(alpha = 0.75f)
    val tz0 = st.z1 - 0.8f
    val tz1 = st.z1 - 0.2f
    val top = 10f
    for (tx in listOf(-9.5f, 9.5f)) {
        for (dx in listOf(-0.3f, 0.3f)) for (dz in listOf(tz0, tz1)) line(cam, V3(tx + dx, 0f, dz), V3(tx + dx, top, dz), trussColor, 1.5f)
        var y = 0f
        while (y < top) { line(cam, V3(tx - 0.3f, y, tz1), V3(tx + 0.3f, y + 0.6f, tz1), trussColor, 1f); y += 0.6f }
    }
    for (dy in listOf(top - 0.6f, top)) for (dz in listOf(tz0, tz1)) line(cam, V3(-9.8f, dy, dz), V3(9.8f, dy, dz), trussColor, 1.5f)
    var hx = -9.5f
    while (hx < 9.5f) { line(cam, V3(hx, top - 0.6f, tz1), V3(hx + 0.6f, top, tz1), trussColor, 1f); hx += 0.6f }

    // Moving heads: beams from the header into the crowd.
    val heads = 6
    for (i in 0 until heads) {
        val lx = -8f + 16f * i / (heads - 1)
        val src = V3(lx, top - 0.8f, tz1)
        val sweep = sin(t * 0.8f + i * 1.3f)
        val tgt = V3(lx * 0.6f + sweep * 7f, 0f, 9f + cos(t * 0.6f + i) * 6f)
        val p0 = cam.project(src) ?: continue
        val pa = cam.project(V3(tgt.x - 1.4f, tgt.y, tgt.z)) ?: continue
        val pb = cam.project(V3(tgt.x + 1.4f, tgt.y, tgt.z)) ?: continue
        val beamColor = if (i % 2 == 0) Rv.Red else Color(0xFFFF8FA3)
        val path = Path().apply { moveTo(p0.x, p0.y); lineTo(pa.x, pa.y); lineTo(pb.x, pb.y); close() }
        drawPath(path, Brush.linearGradient(listOf(beamColor.copy(alpha = 0.42f), beamColor.copy(alpha = 0f)), start = Offset(p0.x, p0.y), end = Offset((pa.x + pb.x) / 2f, (pa.y + pb.y) / 2f)))
        drawCircle(Color.White, radius = 3.dp.toPx(), center = Offset(p0.x, p0.y))
    }

    // Raised deck platform.
    plan.zones.filter { it.elevation > 0f }.forEach { z ->
        val a = z.area
        quad(cam, V3(a.x0, z.elevation, a.z0), V3(a.x1, z.elevation, a.z0), V3(a.x1, z.elevation, a.z1), V3(a.x0, z.elevation, a.z1), Brush.linearGradient(listOf(Color(0xFF15151B), Color(0xFF0E0E13))))
        line(cam, V3(a.x0, z.elevation, a.z0), V3(a.x1, z.elevation, a.z0), z.color.copy(alpha = 0.7f), 2f)
        line(cam, V3(a.x0, z.elevation + 1.1f, a.z0), V3(a.x1, z.elevation + 1.1f, a.z0), z.color.copy(alpha = 0.4f), 1.5f)
    }

    // Crowd: far first so near heads cover far ones.
    val pts = ArrayList<Pair<Projected, CrowdDot>>(crowd.size)
    for (d in crowd) {
        val dx = d.x - ex
        val dz = d.z - ez
        if (dx * dx + dz * dz < 2.2f) continue // the raver's own spot
        val bob = sin(t * 3.2f + d.phase) * 0.07f
        val p = cam.project(V3(d.x, d.y + bob, d.z)) ?: continue
        if (p.x < -20f || p.x > size.width + 20f || p.y < -20f || p.y > size.height + 20f) continue
        pts += p to d
    }
    pts.sortByDescending { it.first.depth }
    val cool = Color(0xFF4A57C9)
    val warm = Color(0xFFFF5A6E)
    for ((p, d) in pts) {
        val r = cam.scale(0.2f, p.depth).coerceIn(1.2f, 11f)
        val fog = (1f - (p.depth / 45f)).coerceIn(0.35f, 1f)
        drawCircle(lerp(cool, warm, d.heat).copy(alpha = fog), radius = r, center = Offset(p.x, p.y))
    }

    // Vignette.
    drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)), center = center, radius = size.maxDimension * 0.75f))
}

private fun DrawScope.quad(cam: StageCamera, a: V3, b: V3, c: V3, d: V3, brush: Brush, alpha: Float = 1f) {
    val pa = cam.project(a) ?: return
    val pb = cam.project(b) ?: return
    val pc = cam.project(c) ?: return
    val pd = cam.project(d) ?: return
    val path = Path().apply { moveTo(pa.x, pa.y); lineTo(pb.x, pb.y); lineTo(pc.x, pc.y); lineTo(pd.x, pd.y); close() }
    drawPath(path, brush, alpha = alpha)
}

private fun DrawScope.line(cam: StageCamera, a: V3, b: V3, color: Color, width: Float) {
    val (pa, pb) = cam.segment(a, b) ?: return
    drawLine(color, Offset(pa.x, pa.y), Offset(pb.x, pb.y), width)
}

// ───────────────────────── Facts ─────────────────────────

@Composable
private fun ZoneFacts(zone: VenueZone) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            FactTile("To stage", zone.distanceLabel, Modifier.weight(1f), accent = zone.color)
            FactTile("View", zone.view.uppercase(), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            FactTile("Capacity", "${zone.capacity}", Modifier.weight(1f))
            FactTile("Entry", zone.entry.uppercase(), Modifier.weight(1f))
        }
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(width = 3.dp, height = 16.dp).background(zone.color))
            Text("Includes: " + zone.includes.joinToString(" · "), style = RvType.bodyS, color = Rv.TextMuted)
        }
    }
}

@Composable
private fun FactTile(label: String, value: String, modifier: Modifier, accent: Color = Rv.Text) {
    val shape = RvRadius.shapeS
    Column(
        modifier
            .clip(shape)
            .background(Rv.Surface)
            .border(1.dp, Rv.Hairline, shape)
            .semantics(mergeDescendants = true) {}
            .padding(RvSpace.m),
        verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
    ) {
        Eyebrow(label)
        Text(value, style = RvType.readoutM, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
