package com.ravers.app

import com.ravers.app.app.WELCOME
import com.ravers.app.app.rootState
import com.ravers.app.features.auth.AuthViewModel.Step
import com.ravers.app.features.onboarding.WelcomePages
import com.ravers.app.features.onboarding.orbitOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The two welcome pages: who sees them, and when. */
class WelcomeTest {
    @Test fun onlySomeoneSignedOutWhoHasNotSeenThemGetsThem() {
        assertEquals(WELCOME, rootState(Step.Email, null, welcomeSeen = false))
        assertEquals("app:guest", rootState(Step.Email, null, welcomeSeen = true))
        assertEquals("signing in is never interrupted", "app:guest", rootState(Step.Code, null, welcomeSeen = false))
        assertEquals("app:u1", rootState(Step.SignedIn, "u1", welcomeSeen = false))
        assertEquals("launch", rootState(Step.Launching, null, welcomeSeen = false))
    }

    @Test fun theTextsArePlain() {
        assertEquals(listOf("Find your\nnext night.", "Never rave\nalone."), WelcomePages.map { it.title })
        for (p in WelcomePages) for (t in listOf(p.eyebrow, p.title, p.body) + p.points.map { it.second })
            assertFalse(t, t.contains(Regex("[\u2013\u2014]")))
    }

    @Test fun theOrbitStartsAtTheTopAndKeepsItsDistance() {
        val (x, y) = orbitOffset(0, 4, 0f)
        assertEquals(0f, x, 0.01f); assertEquals(-155f, y, 0.01f)
        val (x1, y1) = orbitOffset(1, 4, 0f)
        assertEquals(145f, x1, 0.01f); assertEquals(0f, y1, 0.01f)
    }
}
