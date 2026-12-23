package com.ravers.app

import com.ravers.app.app.AppTab
import com.ravers.app.app.landingTab
import com.ravers.app.features.onboarding.TourSpot
import com.ravers.app.features.onboarding.TourSteps
import com.ravers.app.features.onboarding.Walkthrough
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app tour: who gets it, and what Next, Back, Skip and Finish do. */
class WalkthroughTest {
    private var saved = 0
    private fun tour(seen: Boolean = false) = Walkthrough(seen) { saved++ }

    @Test fun startsByItselfOnlyOnce() {
        val t = tour()
        assertTrue(t.due)
        t.start()
        assertFalse("already running", t.due)
        t.finish()
        assertFalse(t.due)
        assertEquals(1, saved)
        assertFalse(tour(seen = true).due)
    }

    @Test fun nextAndBackMoveOneStep() {
        val t = tour().apply { start() }
        assertTrue(t.isFirst)
        t.back()
        assertEquals("Back on the first step stays", 0, t.index)
        t.next(); t.next(); t.back()
        assertEquals(1, t.index)
    }

    @Test fun finishIsOnTheLastStepAndCloses() {
        val t = tour().apply { start() }
        repeat(TourSteps.lastIndex) { t.next() }
        assertTrue(t.isLast)
        assertEquals("not saved before the end", 0, saved)
        t.next()
        assertNull(t.index)
        assertEquals(1, saved)
    }

    @Test fun skipClosesAndIsRemembered() {
        val t = tour().apply { start(); next(); finish() }
        assertNull(t.index)
        assertFalse(t.due)
        assertEquals(1, saved)
    }

    @Test fun canBeReplayedFromTheFirstStep() {
        val t = tour(seen = true)
        t.start()
        assertEquals(0, t.index)
    }

    @Test fun coversEveryTabAndThePlanner() {
        assertEquals(AppTab.entries.toSet(), TourSteps.map { it.tab }.toSet())
        assertTrue(TourSteps.any { it.spot == TourSpot.Planner })
        assertEquals("starts on Shop", AppTab.Home, TourSteps.first().tab)
    }

    @Test fun theTextsArePlain() {
        for (s in TourSteps) for (t in listOf(s.title, s.body)) assertFalse(t, t.contains(Regex("[\u2013\u2014]")))
    }

    @Test fun signingInLandsOnShopUnlessAPageWasOpen() {
        assertEquals(AppTab.Home, landingTab(AppTab.Party, pageOpen = false))
        assertEquals("a booking in progress is kept", AppTab.Party, landingTab(AppTab.Party, pageOpen = true))
    }
}
