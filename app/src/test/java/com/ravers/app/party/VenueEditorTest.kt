package com.ravers.app.party

import com.ravers.app.core.model.PartyDraft
import com.ravers.app.core.model.PartyPass
import com.ravers.app.core.model.validateParty
import com.ravers.app.features.organizer.MAX_ZONES
import com.ravers.app.features.organizer.MIN_ZONE_SIDE
import com.ravers.app.features.organizer.ZoneColorPresets
import com.ravers.app.features.organizer.ZoneEdge
import com.ravers.app.features.organizer.ZoneRemoval
import com.ravers.app.features.organizer.addZone
import com.ravers.app.features.organizer.moveZone
import com.ravers.app.features.organizer.overlapsStage
import com.ravers.app.features.organizer.removeZone
import com.ravers.app.features.organizer.resizeRoom
import com.ravers.app.features.organizer.resizeZone
import com.ravers.app.features.organizer.roomDepthRange
import com.ravers.app.features.organizer.roomWidthRange
import com.ravers.app.features.organizer.startingPlan
import com.ravers.app.features.organizer.startingZoneIds
import com.ravers.app.features.party.Area
import com.ravers.app.features.party.VenuePlan
import com.ravers.app.features.party.VenueZone
import com.ravers.app.features.party.VenueZoneColors
import com.ravers.app.features.party.WarehouseRoom
import com.ravers.app.features.party.hexColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VenueEditorTest {

    private val room = startingPlan()

    private fun VenuePlan.area(id: String): Area = zone(id)!!.area

    private fun inside(a: Area, p: VenuePlan) = a.x0 >= p.minX && a.x1 <= p.maxX && a.z0 >= p.minZ && a.z1 <= p.maxZ

    /** The plan passes the server's rules (wallet_private.party_problem, mirrored by validateParty). */
    private fun assertServerOk(p: VenuePlan) {
        val problems = validateParty(PartyDraft(venuePlan = p)).filter { it.field.startsWith("venue_plan") }
        assertEquals(emptyList<Any>(), problems)
    }

    /** Every zone is inside the room, at least 2 m a side and clear of the stage. */
    private fun assertGeometry(p: VenuePlan) {
        p.zones.forEach { z ->
            assertTrue("${z.id} inside", inside(z.area, p))
            assertTrue("${z.id} width", z.area.x1 - z.area.x0 >= MIN_ZONE_SIDE - 1e-4f)
            assertTrue("${z.id} depth", z.area.z1 - z.area.z0 >= MIN_ZONE_SIDE - 1e-4f)
            assertFalse("${z.id} on stage", overlapsStage(z.area, p.stage))
        }
        assertServerOk(p)
    }

    // ── Starting plan ──

    @Test fun `starting plan is a copy of the warehouse room without derived pass zones`() {
        assertEquals(WarehouseRoom.zones, room.zones)
        assertEquals(WarehouseRoom.stage, room.stage)
        assertTrue(room.passZones.isEmpty())
        assertGeometry(room)
    }

    @Test fun `starting zone ids keep the warehouse mapping for passes with no zone`() {
        val passes = listOf(
            PartyPass("pit", "Pit", 999, 50),
            PartyPass("deck", "Deck", 2999, 20, zoneId = "floor"),
            PartyPass("vip-x", "VIP", 1999, 20),
        )
        assertEquals(listOf("pit", "floor", null), startingZoneIds(passes))
    }

    // ── Move ──

    @Test fun `move clamps inside the room`() {
        val p = moveZone(room, "pit", 100f, 0f)
        assertEquals(room.maxX, p.area("pit").x1)
        assertEquals(18f, p.area("pit").x1 - p.area("pit").x0)
        val back = moveZone(room, "floor", 0f, 100f)
        assertEquals(room.maxZ, back.area("floor").z1)
        assertEquals(12f, back.area("floor").z1 - back.area("floor").z0)
        assertGeometry(p)
        assertGeometry(back)
    }

    @Test fun `move never overlaps the stage`() {
        // The pit straight back onto the stage.
        val p = moveZone(room, "pit", 0f, -5f)
        assertFalse(overlapsStage(p.area("pit"), p.stage))
        assertEquals(0f, p.area("pit").z0)
        assertGeometry(p)
        // A small zone dragged into the middle of the stage is pushed out the nearest side.
        val small = room.copy(zones = room.zones + zone("x", Area(12f, 1f, 16f, 4f)))
        val q = moveZone(small, "x", -4f, -4f)
        assertFalse(overlapsStage(q.area("x"), q.stage))
        assertGeometry(q)
    }

    @Test fun `move keeps the size and other zones`() {
        val p = moveZone(room, "deck", 2f, -1f)
        assertEquals(Area(-6f, 23.5f, 10f, 29.5f), p.area("deck"))
        assertEquals(room.zone("pit"), p.zone("pit"))
        assertEquals(room.zone("floor"), p.zone("floor"))
    }

    @Test fun `move of an unknown zone changes nothing`() {
        assertSame(room, moveZone(room, "nope", 3f, 3f))
    }

    // ── Resize ──

    @Test fun `resize keeps at least 2 m a side`() {
        val narrow = resizeZone(room, "pit", ZoneEdge.Right, -100f)
        assertEquals(MIN_ZONE_SIDE, narrow.area("pit").x1 - narrow.area("pit").x0)
        assertEquals(-9f, narrow.area("pit").x0)
        val shallow = resizeZone(room, "floor", ZoneEdge.Front, 100f)
        assertEquals(MIN_ZONE_SIDE, shallow.area("floor").z1 - shallow.area("floor").z0)
        assertEquals(22f, shallow.area("floor").z1)
        assertGeometry(narrow)
        assertGeometry(shallow)
    }

    @Test fun `resize clamps inside the room`() {
        val wide = resizeZone(room, "floor", ZoneEdge.Left, -100f)
        assertEquals(room.minX, wide.area("floor").x0)
        val deep = resizeZone(room, "deck", ZoneEdge.Back, 100f)
        assertEquals(room.maxZ, deep.area("deck").z1)
        assertGeometry(wide)
        assertGeometry(deep)
    }

    @Test fun `resize stops at the stage`() {
        // The pit's front edge pulled onto the stage stops at the stage lip.
        val p = resizeZone(room, "pit", ZoneEdge.Front, -5f)
        assertEquals(room.stage.z1, p.area("pit").z0)
        assertGeometry(p)
        // A zone beside the stage grows sideways into it and stops at the stage's side.
        val side = room.copy(zones = room.zones + zone("side", Area(12f, -6f, 16f, -2f)))
        val q = resizeZone(side, "side", ZoneEdge.Left, -10f)
        assertEquals(room.stage.x1, q.area("side").x0)
        assertGeometry(q)
        // Beside the stage, the front edge may go past the lip (down to the room's front wall).
        val r = resizeZone(room.copy(zones = room.zones + zone("wing", Area(12f, 10f, 16f, 14f))), "wing", ZoneEdge.Front, -50f)
        assertEquals(room.minZ, r.area("wing").z0)
        assertGeometry(r)
    }

    // ── Add ──

    @Test fun `add places a valid zone clear of the stage`() {
        val p = addZone(room, "Bar Terrace")
        assertEquals(4, p.zones.size)
        val z = p.zones.last()
        assertEquals("bar-terrace", z.id)
        assertEquals("BAR TERRACE", z.name)
        assertTrue(z.capacity >= 1)
        // A colour no other zone uses yet.
        assertFalse(z.color in room.zones.map { it.color })
        assertGeometry(p)
    }

    @Test fun `add gives unique ids and a name for a blank one`() {
        val p = addZone(addZone(room, "Pit"), "")
        assertEquals(listOf("pit", "floor", "deck", "pit-2", "zone-5"), p.zones.map { it.id })
        assertEquals("ZONE 5", p.zones.last().name)
        assertGeometry(p)
    }

    @Test fun `add refuses past 20 zones`() {
        var p = room
        repeat(30) { p = addZone(p, "z") }
        assertEquals(MAX_ZONES, p.zones.size)
        assertSame(p, addZone(p, "one more"))
        assertGeometry(p)
    }

    // ── Remove ──

    @Test fun `remove refuses a zone a pass uses`() {
        val passes = listOf(PartyPass("vip", "VIP Deck", 2999, 20, zoneId = "deck"))
        val r = removeZone(room, "deck", passes)
        assertTrue(r is ZoneRemoval.Refused)
        assertTrue((r as ZoneRemoval.Refused).reason.contains("VIP Deck"))
    }

    @Test fun `remove refuses the last zone`() {
        val one = room.copy(zones = room.zones.take(1), defaultZone = "pit")
        assertTrue(removeZone(one, "pit", emptyList()) is ZoneRemoval.Refused)
    }

    @Test fun `remove drops the zone and moves the default zone`() {
        val r = removeZone(room, "floor", listOf(PartyPass("ga", "GA", 499, 100)))
        val p = (r as ZoneRemoval.Removed).plan
        assertEquals(listOf("pit", "deck"), p.zones.map { it.id })
        assertEquals("pit", p.defaultZone)
        assertServerOk(p)
        val kept = (removeZone(room, "deck", emptyList()) as ZoneRemoval.Removed).plan
        assertEquals("floor", kept.defaultZone)
    }

    // ── Room size ──

    @Test fun `room bounds keep the stage and stay within the server's span`() {
        assertEquals(18f, roomWidthRange(room).start)
        assertEquals(500f, roomWidthRange(room).endInclusive)
        assertEquals(9f, roomDepthRange(room).start) // stage lip at 0, room front at -7, 2 m for a zone
        assertEquals(500f, roomDepthRange(room).endInclusive)
    }

    @Test fun `shrinking the room re-clamps zones and landmarks`() {
        val p = resizeRoom(room, 24f, 20f)
        assertEquals(-12f, p.minX)
        assertEquals(12f, p.maxX)
        assertEquals(-7f, p.minZ)
        assertEquals(13f, p.maxZ)
        assertEquals(room.stage, p.stage)
        p.landmarks.forEach { assertTrue(it.label, it.x in p.minX..p.maxX && it.z in p.minZ..p.maxZ) }
        assertGeometry(p)
    }

    @Test fun `room size is clamped to its bounds`() {
        val tiny = resizeRoom(room, 1f, 1f)
        assertEquals(18f, tiny.width)
        assertEquals(9f, tiny.depth)
        assertGeometry(tiny)
        val huge = resizeRoom(room, 9999f, 9999f)
        assertEquals(500f, huge.width)
        assertEquals(500f, huge.depth)
        assertGeometry(huge)
    }

    // ── Colours ──

    @Test fun `an imported plan with no legal depth keeps its depth`() {
        // The stage reaches 1 m from the back wall of a 500 m deep room: no depth both fits it and stays <= 500 m.
        val odd = room.copy(
            minZ = -250f, maxZ = 250f,
            stage = Area(-9f, -250f, 9f, 249f),
            zones = listOf(zone("z", Area(10f, 0f, 14f, 4f))),
            landmarks = emptyList(), defaultZone = null,
        )
        val p = resizeRoom(odd, 30f, 600f)
        assertEquals(-250f, p.minZ)
        assertEquals(250f, p.maxZ)
        assertEquals(30f, p.width)
        assertTrue(p.depth <= 500f)
        assertServerOk(p)
    }

    @Test fun `six colour presets include pit floor and deck and save as hex`() {
        assertEquals(6, ZoneColorPresets.size)
        val colors = ZoneColorPresets.map { it.second }
        assertTrue(VenueZoneColors.Pit in colors)
        assertTrue(VenueZoneColors.Floor in colors)
        assertTrue(VenueZoneColors.Deck in colors)
        assertEquals(6, colors.distinct().size)
        assertEquals("#5CE1E6", hexColor(VenueZoneColors.Floor))
        colors.forEach { assertTrue(Regex("#[0-9A-F]{6}").matches(hexColor(it))) }
    }

    @Test fun `stage overlap ignores touching edges`() {
        val st = room.stage
        assertFalse(overlapsStage(Area(st.x0, st.z1, st.x1, st.z1 + 2f), st))
        assertTrue(overlapsStage(Area(st.x0, st.z1 - 0.5f, st.x1, st.z1 + 2f), st))
        assertNull(room.zones.firstOrNull { overlapsStage(it.area, st) })
        assertNotEquals(0, room.zones.size)
    }

    private fun zone(id: String, a: Area) = VenueZone(id, id.uppercase(), VenueZoneColors.Floor, a, capacity = 10)
}
