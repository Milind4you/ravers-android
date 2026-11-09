package com.ravers.app.features.party

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A point in room metres (see [VenuePlan]). */
data class V3(val x: Float, val y: Float, val z: Float)

/** A projected point: screen position plus camera depth (metres) for sizing and draw order. */
data class Projected(val x: Float, val y: Float, val depth: Float)

/**
 * A pinhole camera standing at [eye], facing the stage at [target], turned by [yawOffset] radians
 * (the "drag to look around"). Pure maths, so it is unit tested without a device.
 */
class StageCamera(
    eye: V3,
    target: V3,
    yawOffset: Float,
    private val width: Float,
    private val height: Float,
    fovDegrees: Float = 68f,
) {
    private val ex = eye.x
    private val ey = eye.y
    private val ez = eye.z
    private val yaw: Float
    private val pitch: Float
    private val focal: Float = (width / 2f) / tan(Math.toRadians(fovDegrees / 2.0)).toFloat()

    init {
        val dx = target.x - eye.x
        val dy = target.y - eye.y
        val dz = target.z - eye.z
        val flat = sqrt(dx * dx + dz * dz)
        // Facing -z is yaw 0; positive yaw turns right.
        yaw = atan2(dx, -dz) + yawOffset
        pitch = atan2(dy, flat)
    }

    private val cy = cos(yaw)
    private val sy = sin(yaw)
    private val cp = cos(pitch)
    private val sp = sin(pitch)

    /** Camera-space (right, up, forward). */
    fun toCamera(p: V3): V3 {
        val dx = p.x - ex
        val dy = p.y - ey
        val dz = p.z - ez
        val right = dx * cy + dz * sy
        val fwdFlat = dx * sy - dz * cy
        val forward = fwdFlat * cp + dy * sp
        val up = dy * cp - fwdFlat * sp
        return V3(right, up, forward)
    }

    fun projectCamera(c: V3): Projected? {
        if (c.z < NEAR) return null
        return Projected(width / 2f + focal * c.x / c.z, height / 2f - focal * c.y / c.z, c.z)
    }

    fun project(p: V3): Projected? = projectCamera(toCamera(p))

    /** Projects a segment, clipped at the near plane; null when it is wholly behind the camera. */
    fun segment(a: V3, b: V3): Pair<Projected, Projected>? {
        var ca = toCamera(a)
        var cb = toCamera(b)
        if (ca.z < NEAR && cb.z < NEAR) return null
        if (ca.z < NEAR) ca = clip(cb, ca)
        if (cb.z < NEAR) cb = clip(ca, cb)
        val pa = projectCamera(ca) ?: return null
        val pb = projectCamera(cb) ?: return null
        return pa to pb
    }

    /** World-space size of [metres] at [depth], in pixels. */
    fun scale(metres: Float, depth: Float): Float = focal * metres / depth

    private fun clip(inside: V3, outside: V3): V3 {
        val t = (inside.z - NEAR) / (inside.z - outside.z)
        return V3(
            inside.x + (outside.x - inside.x) * t,
            inside.y + (outside.y - inside.y) * t,
            NEAR,
        )
    }

    companion object {
        const val NEAR = 0.3f
        /** How far a raver can turn either way, in radians. */
        const val MAX_LOOK = 0.75f
    }
}
