package com.ravers.app.party

import androidx.compose.ui.geometry.Offset
import com.ravers.app.features.organizer.MapIntent
import com.ravers.app.features.organizer.dragIntent
import com.ravers.app.features.organizer.mapGeo
import com.ravers.app.features.organizer.startingPlan
import com.ravers.app.features.party.Area
import com.ravers.app.features.party.VenueZone
import com.ravers.app.features.party.VenueZoneColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The floor map's touch rules: which drags move or resize a zone, and which are left to the page scroll. */
class VenueMapTest {

    // 40 m room across 400 px, no padding: 10 px a metre. The room's x runs -20..20, z -7..32.
    private val plan = startingPlan()
    private val geo = mapGeo(plan, widthPx = 400f, padPx = 0f, minHeightPx = 0f)
    private val handle = 26f

    private fun px(x: Float, z: Float) = Offset(geo.x(x), geo.z(z))

    @Test fun `a touch on an unselected zone is left to the page`() {
        assertEquals(MapIntent.None, dragIntent(plan, null, geo, px(0f, 15f), handle))
        assertEquals(MapIntent.None, dragIntent(plan, "pit", geo, px(0f, 15f), handle))
    }

    @Test fun `a touch off every zone is left to the page`() {
        assertEquals(MapIntent.None, dragIntent(plan, "floor", geo, px(-19f, 31f), handle))
    }

    @Test fun `the selected zone's body moves it`() {
        assertEquals(MapIntent.Move("floor"), dragIntent(plan, "floor", geo, px(0f, 15f), handle))
    }

    @Test fun `the selected zone's corner resizes it, also just outside the zone`() {
        // Floor's far corner is (16, 22).
        assertEquals(MapIntent.Resize("floor"), dragIntent(plan, "floor", geo, px(15f, 21f), handle))
        assertEquals(MapIntent.Resize("floor"), dragIntent(plan, "floor", geo, px(17.5f, 23.5f), handle))
        assertEquals(MapIntent.None, dragIntent(plan, "floor", geo, px(19f, 25f), handle))
    }

    @Test fun `on a small zone the handle gives way to the body`() {
        // A 2 x 2 m zone is 20 px a side: inside it the handle reaches 0.4 x 20 = 8 px from the corner.
        val small = plan.copy(zones = plan.zones + VenueZone("s", "S", VenueZoneColors.Floor, Area(10f, 2f, 12f, 4f), capacity = 5))
        assertEquals(MapIntent.Move("s"), dragIntent(small, "s", geo, px(11f, 3f), handle)) // centre: 14 px from the corner
        assertEquals(MapIntent.Move("s"), dragIntent(small, "s", geo, px(11.3f, 3.3f), handle)) // ~9.9 px away
        assertEquals(MapIntent.Resize("s"), dragIntent(small, "s", geo, px(11.6f, 3.6f), handle)) // ~5.7 px away
        // Outside the zone the full handle radius still counts.
        assertEquals(MapIntent.Resize("s"), dragIntent(small, "s", geo, px(13.5f, 5.5f), handle))
    }

    @Test fun `a square room keeps square metres`() {
        assertEquals(geo.scaleX, geo.scaleZ)
        assertEquals(10f, geo.scaleX)
    }

    @Test fun `a wide shallow room still gets a usable height`() {
        val wide = com.ravers.app.features.organizer.resizeRoom(plan, 500f, 9f)
        val g = mapGeo(wide, widthPx = 1000f, padPx = 20f, minHeightPx = 400f)
        // Fits across, and is at least the minimum height down.
        assertEquals(960f, g.x(wide.maxX) - g.x(wide.minX), 0.01f)
        assertTrue(g.z(wide.maxZ) - g.z(wide.minZ) >= 400f - 0.01f)
        assertTrue(g.heightPx >= 440f - 0.01f)
    }
}
