package com.ravers.app

import com.ravers.app.core.theme.RvMotion
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {
    @Test fun reducedMotionSnaps() {
        assertTrue(RvMotion.tweenSpec<Float>(reduced = true) is SnapSpec)
        assertTrue(RvMotion.springSpec<Float>(reduced = true) is SnapSpec)
        assertTrue(RvMotion.tweenSpec<Float>(reduced = false) is TweenSpec)
    }
}
