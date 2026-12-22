package com.ravers.app.planner

import com.ravers.app.core.components.BunnyPose
import com.ravers.app.features.planner.BunnyMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BunnyMotionTest {
    private fun BunnyMotion.run(seconds: Float, dt: Float = 1 / 60f, listening: Boolean = false, level: Float = 0f, thinking: Boolean = false, speaking: Boolean = false, each: (BunnyPose) -> Unit = {}) =
        repeat((seconds / dt).toInt()) { step(dt, listening, level, thinking, speaking); each(pose) }

    @Test fun keepsMovingAtRestAndBlinks() {
        val hops = mutableListOf<Float>()
        val eyes = mutableListOf<Float>()
        BunnyMotion().run(10f) { hops += it.hop; eyes += it.eyes }
        // Never still for a whole second.
        hops.windowed(60, 60).forEach { assertTrue(it.max() - it.min() > 0.05f) }
        assertTrue(eyes.min() < 0.1f && eyes.max() > 0.95f)
    }

    @Test fun listensWithItsEarsUpAndFollowsTheVoice() {
        val rest = BunnyMotion().apply { run(2f) }.pose
        val quiet = BunnyMotion().apply { run(2f, listening = true) }.pose
        val loud = BunnyMotion().apply { run(2f, listening = true, level = 1f) }.pose
        assertTrue(rest.perk < 0.05f && rest.bars < 0.01f)
        assertTrue(quiet.perk > 0.5f && quiet.bars > 0.95f)
        assertTrue(loud.level > quiet.level && loud.perk > quiet.perk)
    }

    @Test fun showsOneFaceAtATimeAndGoesBackToItsEyes() {
        val m = BunnyMotion()
        m.run(1f, thinking = true)
        assertTrue(m.pose.scan > 0.95f && m.pose.bars < 0.05f)
        m.cheer()
        m.run(0.5f) { assertTrue(it.scan + it.bars + it.joy < 1.2f) }
        assertTrue(m.pose.joy > 0.9f)
        m.run(3f)
        assertEquals(0f, m.pose.scan + m.pose.bars + m.pose.joy, 0.01f)
    }

    @Test fun staysInTheFrameOnSlowPhones() {
        for (thinking in listOf(true, false)) BunnyMotion().run(20f, dt = 0.05f, listening = !thinking, level = 1f, thinking = thinking) {
            assertTrue(it.earLeft in 0f..0.8f && it.earRight in 0f..0.8f)
            assertTrue(it.hop in 0f..0.35f && it.perk in 0f..1f && it.level in 0f..1f)
        }
    }

    @Test fun resetIsTheStillPose() {
        val m = BunnyMotion().apply { run(3f, thinking = true); reset() }
        assertEquals(BunnyPose(), m.pose)
    }
}
