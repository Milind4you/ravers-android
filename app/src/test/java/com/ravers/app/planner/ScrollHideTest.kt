package com.ravers.app.planner

import com.ravers.app.features.planner.ScrollHide
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollHideTest {
    private fun at(vararg moves: Pair<Int, Int>, hidden: Boolean = false) =
        ScrollHide(slopPx = 30, hidden = hidden).apply { moves.forEach { (i, o) -> moveTo(i, o) } }.hidden

    @Test fun `shown at the top`() = assertFalse(at(0 to 0))

    @Test fun `leaves on the way down`() = assertTrue(at(0 to 0, 0 to 40))

    @Test fun `slow scrolling still counts`() = assertTrue(at(0 to 0, 0 to 20, 0 to 35, 0 to 50, 0 to 66))

    @Test fun `a small wobble changes nothing`() {
        assertTrue(at(0 to 0, 1 to 100, 1 to 80))
        assertFalse(at(2 to 0, 1 to 100, 1 to 120))
    }

    @Test fun `comes back on the way up, measured from the lowest point`() {
        assertTrue(at(0 to 0, 1 to 100, 1 to 500, 1 to 480))
        assertFalse(at(0 to 0, 1 to 100, 1 to 500, 1 to 460))
        assertFalse(at(0 to 0, 3 to 10, 2 to 400))
    }

    @Test fun `a jump to the top brings it back`() = assertFalse(at(0 to 0, 5 to 10, 0 to 0))

    @Test fun `coming back to a scrolled page keeps it as it was`() {
        assertTrue(at(4 to 200, hidden = true))
        assertFalse(at(4 to 200, hidden = false))
    }
}
