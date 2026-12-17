package com.ravers.app.features.organizer

import androidx.compose.ui.graphics.Color
import com.ravers.app.core.model.PartyPass
import com.ravers.app.core.theme.RvVenue
import com.ravers.app.features.party.Area
import com.ravers.app.features.party.VenuePlan
import com.ravers.app.features.party.VenueZone
import com.ravers.app.features.party.VenueZoneColors
import com.ravers.app.features.party.WarehouseRoom
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/*
 * Venue plan geometry for the editor's Venue step (Task 7). Pure functions, so the rules are tested without UI.
 *
 * Every function returns a plan the server accepts (wallet_private.party_problem: zones and landmarks inside the
 * room, room span <= 500 m, coordinates within ±500, 1-20 zones, default_zone a zone id). On top of that the
 * editor keeps zones at least [MIN_ZONE_SIDE] a side and off the stage. The server lets zones overlap each other,
 * so the editor does too.
 */

/** The smallest side of a zone, in metres. */
const val MIN_ZONE_SIDE = 2f
/** The server's zone limit. */
const val MAX_ZONES = 20
/** The server's largest room span and coordinate, in metres. */
const val MAX_ROOM_SPAN = 500f
private const val MAX_COORD = 500f

/** The side of a zone a resize moves. Front is the stage side (z0), Back the far side (z1). */
enum class ZoneEdge { Left, Right, Front, Back }

/** What [removeZone] did. */
sealed interface ZoneRemoval {
    data class Removed(val plan: VenuePlan) : ZoneRemoval
    /** Nothing removed: [reason] says why (shown to the editor). */
    data class Refused(val reason: String) : ZoneRemoval
}

/** The zone colours offered in the editor, saved as `#RRGGBB` (see `hexColor`). The first three are the built-in room's. */
val ZoneColorPresets: List<Pair<String, Color>> = listOf(
    "Red" to VenueZoneColors.Pit,
    "Cyan" to VenueZoneColors.Floor,
    "Amber" to VenueZoneColors.Deck,
    "Violet" to RvVenue.Violet,
    "Green" to RvVenue.Green,
    "Pink" to RvVenue.Pink,
)

/** A party with no plan starts the Venue step from a copy of the built-in warehouse room. */
fun startingPlan(): VenuePlan = WarehouseRoom.copy(passZones = emptyMap())

/**
 * Each pass's zone once the party has its own plan: its `zone_id`, or where the built-in room put it (so a pass
 * named "Pit" keeps standing in the pit after [startingPlan]).
 */
fun startingZoneIds(passes: List<PartyPass>): List<String?> = passes.map { it.zoneId ?: WarehouseRoom.passZones[it.id] }

/** Whether [a] covers part of [stage] (touching edges is fine). */
fun overlapsStage(a: Area, stage: Area): Boolean =
    a.x0 < stage.x1 && a.x1 > stage.x0 && a.z0 < stage.z1 && a.z1 > stage.z0

private fun inside(a: Area, p: VenuePlan) = a.x0 >= p.minX && a.x1 <= p.maxX && a.z0 >= p.minZ && a.z1 <= p.maxZ

/** [a0]..[a1] kept at least [MIN_ZONE_SIDE] long (as the room allows) and moved inside [lo]..[hi]. */
private fun span(a0: Float, a1: Float, lo: Float, hi: Float): Pair<Float, Float> {
    val len = (a1 - a0).coerceAtLeast(MIN_ZONE_SIDE).coerceAtMost(hi - lo)
    var s0 = a0
    var s1 = if (len == a1 - a0) a1 else a0 + len
    if (s0 < lo) { s0 = lo; s1 = lo + len }
    if (s1 > hi) { s1 = hi; s0 = hi - len }
    return s0.coerceAtLeast(lo) to s1.coerceAtMost(hi)
}

/**
 * [a] made legal in [p]: at least 2 m a side, inside the room, and off the stage (moved the shortest way out
 * that stays in the room; if none does, squeezed into the space in front of the stage).
 */
internal fun fitArea(a: Area, p: VenuePlan): Area {
    val (x0, x1) = span(a.x0, a.x1, p.minX, p.maxX)
    val (z0, z1) = span(a.z0, a.z1, p.minZ, p.maxZ)
    val r = Area(x0, z0, x1, z1)
    val st = p.stage
    if (!overlapsStage(r, st)) return r
    val w = x1 - x0
    val d = z1 - z0
    val out = listOf(
        Area(x0, st.z1, x1, st.z1 + d), // in front of the stage
        Area(st.x1, z0, st.x1 + w, z1), // to its right
        Area(st.x0 - w, z0, st.x0, z1), // to its left
        Area(x0, st.z0 - d, x1, st.z0), // behind it
    ).filter { inside(it, p) && !overlapsStage(it, st) }
        .minByOrNull { abs(it.x0 - x0) + abs(it.z0 - z0) }
    if (out != null) return out
    if (p.maxZ <= st.z1) return r // no floor in front of the stage at all; the room bounds rule this out
    val (f0, f1) = span(st.z1, st.z1 + d, st.z1, p.maxZ)
    return Area(x0, f0, x1, f1)
}

private fun VenuePlan.withArea(id: String, area: Area): VenuePlan =
    copy(zones = zones.map { if (it.id == id) it.copy(area = area) else it })

/** Moves zone [id] by [dx], [dz] metres, kept inside the room and off the stage. */
fun moveZone(plan: VenuePlan, id: String, dx: Float, dz: Float): VenuePlan {
    val z = plan.zone(id) ?: return plan
    if (!dx.isFinite() || !dz.isFinite()) return plan
    val a = z.area
    val moved = Area(a.x0 + dx, a.z0 + dz, a.x1 + dx, a.z1 + dz)
    return plan.withArea(id, fitArea(moved, plan))
}

/**
 * Moves [edge] of zone [id] by [d] metres (positive = towards +x / away from the stage). The zone keeps at least
 * 2 m a side, stays inside the room, and an edge pulled onto the stage stops at the stage.
 */
fun resizeZone(plan: VenuePlan, id: String, edge: ZoneEdge, d: Float): VenuePlan {
    val z = plan.zone(id) ?: return plan
    if (!d.isFinite()) return plan
    val a = z.area
    val st = plan.stage
    var r = when (edge) {
        ZoneEdge.Left -> a.copy(x0 = minOf(a.x0 + d, a.x1 - MIN_ZONE_SIDE).coerceAtLeast(plan.minX))
        ZoneEdge.Right -> a.copy(x1 = maxOf(a.x1 + d, a.x0 + MIN_ZONE_SIDE).coerceAtMost(plan.maxX))
        ZoneEdge.Front -> a.copy(z0 = minOf(a.z0 + d, a.z1 - MIN_ZONE_SIDE).coerceAtLeast(plan.minZ))
        ZoneEdge.Back -> a.copy(z1 = maxOf(a.z1 + d, a.z0 + MIN_ZONE_SIDE).coerceAtMost(plan.maxZ))
    }
    if (overlapsStage(r, st) && !overlapsStage(a, st)) {
        r = when (edge) {
            ZoneEdge.Left -> r.copy(x0 = st.x1)
            ZoneEdge.Right -> r.copy(x1 = st.x0)
            ZoneEdge.Front -> r.copy(z0 = st.z1)
            ZoneEdge.Back -> r.copy(z1 = st.z0)
        }
    }
    return plan.withArea(id, fitArea(r, plan))
}

private fun uniqueZoneId(base: String, taken: Set<String>): String {
    if (base !in taken) return base
    var n = 2
    while (true) {
        val suffix = "-$n"
        val id = base.take(32 - suffix.length).trimEnd('-') + suffix
        if (id !in taken) return id
        n++
    }
}

/**
 * Adds a 6 × 4 m zone called [name] (upper case; "ZONE n" when blank) in the first free spot in front of the
 * stage, in a colour no zone uses yet. At [MAX_ZONES] the plan is returned unchanged.
 */
fun addZone(plan: VenuePlan, name: String): VenuePlan {
    if (plan.zones.size >= MAX_ZONES) return plan
    val n = plan.zones.size + 1
    val label = name.trim().uppercase().take(40).ifEmpty { "ZONE $n" }
    val taken = plan.zones.map { it.id }.toSet()
    val id = uniqueZoneId(partySlug(name, max = 32).ifEmpty { "zone-$n" }, taken)
    val w = 6f.coerceAtMost(plan.width)
    val d = 4f.coerceAtMost(plan.depth)
    val area = freeSpot(plan, w, d) ?: fitArea(
        Area(plan.stage.cx - w / 2f, plan.stage.z1 + 1f, plan.stage.cx + w / 2f, plan.stage.z1 + 1f + d),
        plan,
    )
    val used = plan.zones.map { it.color }.toSet()
    val color = ZoneColorPresets.map { it.second }.firstOrNull { it !in used }
        ?: ZoneColorPresets[plan.zones.size % ZoneColorPresets.size].second
    val zone = VenueZone(
        id = id, name = label, color = color, area = area,
        capacity = (w * d * 1.5f).toInt().coerceAtLeast(1),
    )
    return plan.copy(zones = plan.zones + zone)
}

/**
 * The first whole-metre spot for a [w] × [d] zone that covers no zone and not the stage: the row nearest the
 * stage (1 m back from its lip first), then the spot nearest the stage's centre line.
 */
private fun freeSpot(plan: VenuePlan, w: Float, d: Float): Area? {
    val st = plan.stage
    val blocked = plan.zones.map { it.area } + st
    fun free(a: Area) = inside(a, plan) && blocked.none { b -> a.x0 < b.x1 && a.x1 > b.x0 && a.z0 < b.z1 && a.z1 > b.z0 }
    val xs = ceil(plan.minX).toInt()..floor(plan.maxX - w).toInt()
    if (xs.isEmpty()) return null
    val starts = listOf(ceil(st.z1 + 1f).toInt(), ceil(plan.minZ).toInt())
    for (start in starts) {
        var z = start
        while (z + d <= plan.maxZ) {
            val best = xs.map { x -> Area(x.toFloat(), z.toFloat(), x + w, z + d) }
                .filter(::free)
                .minByOrNull { abs(it.cx - st.cx) }
            if (best != null) return best
            z++
        }
    }
    return null
}

/**
 * Removes zone [id] unless one of [passes] stands in it (the reason names them) or it is the last zone (the
 * server needs one). A removed default zone hands over to the first zone left.
 */
fun removeZone(plan: VenuePlan, id: String, passes: List<PartyPass>): ZoneRemoval {
    val zone = plan.zone(id) ?: return ZoneRemoval.Refused("That zone is already gone.")
    val users = passes.filter { it.zoneId == id }.map { it.name.ifBlank { it.id } }
    if (users.isNotEmpty()) {
        val who = if (users.size == 1) "${users[0]} uses" else "${users.dropLast(1).joinToString(", ")} and ${users.last()} use"
        return ZoneRemoval.Refused("$who ${zone.name}. Pick another zone for it on the Passes step first.")
    }
    if (plan.zones.size <= 1) return ZoneRemoval.Refused("A room needs at least one zone.")
    val left = plan.zones.filterNot { it.id == id }
    val default = if (plan.defaultZone == id) left.first().id else plan.defaultZone
    return ZoneRemoval.Removed(plan.copy(zones = left, defaultZone = default))
}

private val VenuePlan.centreX: Float get() = (minX + maxX) / 2f

/** The smallest and largest room width: wide enough for the stage (the room stays centred), at most 500 m. */
private fun widthBounds(plan: VenuePlan): Pair<Float, Float> {
    val cx = plan.centreX
    val st = plan.stage
    val min = maxOf(2f * maxOf(cx - st.x0, st.x1 - cx), MIN_ZONE_SIDE)
    return min to minOf(MAX_ROOM_SPAN, 2f * (MAX_COORD - abs(cx)))
}

/** The smallest and largest room depth: the stage plus 2 m of floor in front of it, at most 500 m. */
private fun depthBounds(plan: VenuePlan): Pair<Float, Float> =
    (plan.stage.z1 + MIN_ZONE_SIDE - plan.minZ) to minOf(MAX_ROOM_SPAN, MAX_COORD - plan.minZ)

/**
 * The widths the room may take (for the hint). An imported plan where no width fits both rules gets just its
 * own width, which [resizeRoom] keeps.
 */
fun roomWidthRange(plan: VenuePlan): ClosedFloatingPointRange<Float> {
    val (min, max) = widthBounds(plan)
    return if (min > max) plan.width..plan.width else min..max
}

/** The depths the room may take (for the hint); as [roomWidthRange]. */
fun roomDepthRange(plan: VenuePlan): ClosedFloatingPointRange<Float> {
    val (min, max) = depthBounds(plan)
    return if (min > max) plan.depth..plan.depth else min..max
}

/**
 * The room resized to [width] × [depth] metres (clamped to [roomWidthRange] / [roomDepthRange]). It stays centred
 * across and keeps its front wall; zones and landmarks are pulled back inside (zones also stay off the stage).
 * The result's spans never pass 500 m.
 */
fun resizeRoom(plan: VenuePlan, width: Float, depth: Float): VenuePlan {
    if (!width.isFinite() || !depth.isFinite()) return plan
    val cx = plan.centreX
    val st = plan.stage
    // A dimension no size can satisfy (an odd imported plan) is left as it is, never pushed past 500 m.
    val (wMin, wMax) = widthBounds(plan)
    val (dMin, dMax) = depthBounds(plan)
    val (minX, maxX) = if (wMin > wMax) {
        plan.minX to plan.maxX
    } else {
        val w = width.coerceIn(wMin, wMax)
        minOf(cx - w / 2f, st.x0).coerceAtLeast(-MAX_COORD) to maxOf(cx + w / 2f, st.x1).coerceAtMost(MAX_COORD)
    }
    val maxZ = if (dMin > dMax) plan.maxZ else maxOf(plan.minZ + depth.coerceIn(dMin, dMax), st.z1).coerceAtMost(MAX_COORD)
    val room = plan.copy(minX = minX, maxX = maxX, maxZ = maxZ)
    return room.copy(
        zones = room.zones.map { it.copy(area = fitArea(it.area, room)) },
        landmarks = room.landmarks.map { it.copy(x = it.x.coerceIn(room.minX, room.maxX), z = it.z.coerceIn(room.minZ, room.maxZ)) },
    )
}
