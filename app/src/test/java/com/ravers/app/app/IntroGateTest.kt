package com.ravers.app.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class IntroGateTest {
    @Before fun reset() = IntroGate.resetForTest()

    @Test fun intro_shows_once_per_process() {
        assertTrue(IntroGate.shouldShow())
        assertFalse(IntroGate.shouldShow())
        assertFalse(IntroGate.shouldShow())
    }
}
