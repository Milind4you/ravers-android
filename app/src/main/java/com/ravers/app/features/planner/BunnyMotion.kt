package com.ravers.app.features.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.components.BunnyPose
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * How the Rave bunny moves. It bops and blinks all the time, pulls its ears up to listen, scans while it
 * thinks and jumps for joy when the answer is there. [step] advances it towards whatever is going on, so it
 * can change its mind halfway without a jump. Read [pose] in the draw phase only.
 */
internal class BunnyMotion {
    private var frame by mutableIntStateOf(0)
    private var now = BunnyPose()

    private var time = 0f
    private var beat = 0f
    private var tempo = REST_TEMPO
    private var joyLeft = 0f

    val pose: BunnyPose get() { frame; return now }

    /** Back to the still pose, for phones with animations off. */
    fun reset() {
        now = BunnyPose(); time = 0f; beat = 0f; tempo = REST_TEMPO; joyLeft = 0f
        frame++
    }

    /** A happy jump. */
    fun cheer() { joyLeft = JOY_SECONDS }

    fun step(dt: Float, listening: Boolean, level: Float, thinking: Boolean, speaking: Boolean) {
        time += dt
        tempo = near(tempo, if (thinking) 5f else REST_TEMPO, dt * 4f)
        beat = (beat + dt * tempo) % TURN
        joyLeft = (joyLeft - dt).coerceAtLeast(0f)
        val bop = abs(sin(beat))
        // 0 to 1 and back over the jump.
        val jump = sin(joyLeft / JOY_SECONDS * PI.toFloat()).coerceAtLeast(0f)

        // Speech has no level to read, so it gets an uneven beat of its own.
        val talk = 0.5f + 0.5f * sin(time * 9f) * sin(time * 5.3f + 1f)
        val loud = when { listening -> 0.2f + 0.8f * level.coerceIn(0f, 1f); speaking -> talk; else -> 0f }

        // An ear flicks every few seconds at rest.
        val since = time % 4.3f
        val flick = if (!listening && !thinking && since < 0.4f) sin(since / 0.4f * PI.toFloat()) * 0.3f else 0f
        val sway = when { thinking -> 0.2f; listening -> 0.03f; else -> 0.07f }
        val rest = if (listening) 0.1f else if (thinking) 0.26f else BunnyPose.REST_EAR

        val by = dt * 10f
        now = BunnyPose(
            yaw = near(now.yaw, BunnyPose.REST_YAW + sin(time * 0.8f) * if (listening) 0.10f else 0.28f, by),
            pitch = near(now.pitch, BunnyPose.REST_PITCH + sin(time * 0.57f + 1f) * 0.08f + if (thinking) -0.12f else 0f, by),
            roll = near(now.roll, sin(beat) * if (listening) 0.03f else 0.09f, by),
            hop = bop * 0.10f + jump * 0.20f,
            stretch = (bop - 0.6f) * 0.06f + jump * 0.05f,
            earLeft = near(now.earLeft, rest + sin(beat * 2f + 0.6f) * sway, dt * 16f).coerceAtLeast(0f),
            earRight = near(now.earRight, rest - sin(beat * 2f + if (thinking) 0.6f else 3.6f) * sway + flick, dt * 16f).coerceAtLeast(0f),
            perk = near(now.perk, if (listening) 0.6f + 0.4f * loud else jump * 0.8f, by),
            bars = near(now.bars, if (listening || speaking) 1f else 0f, dt * 14f),
            scan = near(now.scan, if (thinking && !listening && !speaking) 1f else 0f, dt * 14f),
            joy = near(now.joy, if (joyLeft > 0f && !listening && !thinking && !speaking) 1f else 0f, dt * 14f),
            eyes = near(now.eyes, if (time % 3.4f < 0.14f) 0f else 1f, dt * 30f),
            level = near(now.level, loud, dt * 14f),
            time = time % LOOP,
            echo = (now.echo + dt * (0.34f + loud * 0.25f)) % 1f,
            echoStrength = near(now.echoStrength, if (listening) 0.45f + loud * 0.55f else 0f, dt * 5f),
            glow = near(now.glow, 0.5f + 0.15f * bop + 0.35f * loud + 0.3f * jump, by),
        )
        frame++
    }

    private fun near(from: Float, to: Float, by: Float) = from + (to - from) * by.coerceAtMost(1f)

    private companion object {
        const val TURN = (2 * PI).toFloat()
        const val REST_TEMPO = 3.2f
        const val JOY_SECONDS = 1.1f

        /** The shader's clock uses 9 and 5 times this, so it starts over where both are at a full turn. */
        const val LOOP = TURN * 10f
    }
}
