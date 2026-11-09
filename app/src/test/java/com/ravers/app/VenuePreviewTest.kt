package com.ravers.app

import com.ravers.app.core.model.Pass
import com.ravers.app.features.party.PartyViewModel
import com.ravers.app.features.party.StageCamera
import com.ravers.app.features.party.V3
import com.ravers.app.features.party.venuePlanFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VenuePreviewTest {
    @Test fun everyCatalogTicketHasAZoneOnTheMap() {
        PartyViewModel().events.forEach { event ->
            val plan = assertNotNullReturn(venuePlanFor(event.id))
            val zones = event.passes.map { plan.zoneFor(it).id }.toSet()
            assertEquals("${event.id} sells every zone", plan.zones.map { it.id }.toSet(), zones)
        }
    }

    @Test fun oldPhaseTicketsStandOnTheMainFloor() {
        val plan = venuePlanFor("evt-void-frequency")!!
        assertEquals("floor", plan.zoneFor(Pass("p1", "Phase 1", "Entry", 799)).id)
        assertEquals("floor", plan.zoneFor(Pass("p2", "Phase 2", "Entry", 999)).id)
        assertEquals("floor", plan.zoneFor(Pass("unknown", "?", null, 1)).id)
    }

    @Test fun zonesSitInsideTheRoomAndInFrontOfTheStage() {
        val plan = venuePlanFor("evt-void-frequency")!!
        plan.zones.forEach { z ->
            assertTrue(z.area.x0 >= plan.minX && z.area.x1 <= plan.maxX)
            assertTrue(z.area.z0 > plan.stage.z1 && z.area.z1 <= plan.maxZ)
        }
    }

    @Test fun hostedRavesHaveNoMap() {
        assertNull(venuePlanFor("hosted-rave-123"))
    }

    @Test fun cameraLooksAtItsTargetInTheCentreOfTheFrame() {
        val cam = StageCamera(V3(3f, 1.7f, 15f), V3(0f, 4.2f, -3f), 0f, 1000f, 800f)
        val p = cam.project(V3(0f, 4.2f, -3f))!!
        assertEquals(500f, p.x, 0.5f)
        assertEquals(400f, p.y, 0.5f)
    }

    @Test fun lookingRightMovesTheStageLeft() {
        val ahead = StageCamera(V3(0f, 1.7f, 15f), V3(0f, 4.2f, -3f), 0f, 1000f, 800f).project(V3(0f, 4.2f, -3f))!!
        val right = StageCamera(V3(0f, 1.7f, 15f), V3(0f, 4.2f, -3f), 0.3f, 1000f, 800f).project(V3(0f, 4.2f, -3f))!!
        assertTrue(right.x < ahead.x)
    }

    @Test fun pointsBehindTheCameraAreClippedNotFlipped() {
        val cam = StageCamera(V3(0f, 1.7f, 15f), V3(0f, 4.2f, -3f), 0f, 1000f, 800f)
        assertNull(cam.project(V3(0f, 1.7f, 25f)))
        val seg = assertNotNullReturn(cam.segment(V3(0f, 0f, 25f), V3(0f, 0f, 0f)))
        // The clipped end lands at the near plane, below the frame, never mirrored above it.
        assertTrue(seg.first.y > 400f && seg.second.y > 400f)
        assertTrue(abs(seg.first.depth - StageCamera.NEAR) < 0.01f)
    }

    private fun <T> assertNotNullReturn(v: T?): T { assertNotNull(v); return v!! }
}
