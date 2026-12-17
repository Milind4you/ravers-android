package com.ravers.app.app

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * "Waterline": the tab bar's selection is a drop of water, not a sliding pill.
 *
 * - The drop has a head and a tail on two springs. The head is stiff and leads toward the new tab;
 *   the tail is soft and held back for 70 ms, so the drop stretches across the bar.
 * - On a long jump the neck breaks into droplets that chase the head and merge back.
 * - When it settles, a ripple runs along the bar. A touch lifts a meniscus under the finger and
 *   sends its own ripple.
 * - On Android 13+ the water is drawn by [WaterShader] (an AGSL port of a WebGL water shader, toned
 *   to bone on black). Older phones get a plain glass drop with the same motion.
 *
 * All geometry is in dp, measured from the capsule's top-left corner. This is plain mutable state,
 * stepped once per frame by the tab bar, which redraws by reading a frame counter.
 */
internal class Waterline {
    private class Sat(var x: Float, var y: Float, var vx: Float, var vy: Float, var r: Float, val k: Float)
    private class Rip(val x: Float, val y: Float, var age: Float, val amp: Float)

    // Head and tail: position and velocity along x.
    private var ax = 0f; private var av = 0f
    private var bx = 0f; private var bv = 0f
    private var lead = 0
    private var lagUntil = 0L
    // Vertical squash of the drop.
    private var sy = 1f; private var syv = 0f
    private val sats = ArrayList<Sat>()
    private val rips = ArrayList<Rip>()
    private val random = Random(7)

    // Target: centre x, centre y, half-length of the straight part, radius.
    private var tx = 0f; private var tcy = 0f; private var tq = 0f; private var tr = 24f
    private var q = 0f
    private var moving = false
    private var split = false
    private var ready = false

    var width = 0f; private set
    var height = 0f; private set
    var reduced = false
    private var time = 0f

    // Meniscus under the finger, and the ambient swell that follows any touch and fades after a while.
    private var mx = 0f; private var my = 0f; private var ms = 0f
    private var fingerDown = false
    private var amb = 0f
    private var lastTouch = Long.MIN_VALUE / 2

    fun resize(w: Float, h: Float) {
        if (w != width || h != height) {
            width = w; height = h; ready = false
        }
    }

    /** Move the drop to the slot [cx] ± [halfWidth] (radius [r]), centred on [cy]. */
    fun target(cx: Float, cy: Float, halfWidth: Float, r: Float, nowMs: Long) {
        tr = r
        tq = max(0f, halfWidth - r)
        tcy = cy
        if (!ready) {
            ax = cx; bx = cx; av = 0f; bv = 0f; q = tq; ready = true
        } else if (abs(cx - tx) > 0.5f) {
            lead = if (abs(cx - ax) <= abs(cx - bx)) 0 else 1
            lagUntil = nowMs + 70
            moving = true
            split = false
        }
        tx = cx
    }

    /** Ripples belong to the water look, which the bar no longer draws; kept as a no-op. */
    @Suppress("UNUSED_PARAMETER")
    fun ripple(x: Float, y: Float, amp: Float) = Unit

    fun touch(x: Float, y: Float, down: Boolean, nowMs: Long) {
        mx = x; my = y; fingerDown = down; lastTouch = nowMs
    }

    private fun ambientWanted(nowMs: Long) = !reduced && nowMs - lastTouch < AMBIENT_MS

    fun busy(nowMs: Long): Boolean =
        moving || rips.isNotEmpty() || sats.isNotEmpty() || fingerDown || ms > 0.01f || amb > 0.002f || ambientWanted(nowMs)

    fun step(dt: Float, nowMs: Long) {
        time += dt
        q += (tq - q) * min(1f, dt * 12f)
        var still = true
        if (reduced) {
            ax = tx; bx = tx; av = 0f; bv = 0f; sy = 1f; syv = 0f; sats.clear()
        } else {
            for (i in 0..1) {
                val isLead = i == lead
                val k = if (isLead) 210f else 72f
                val c = if (isLead) 25f else 13f
                val f = if (!isLead && nowMs < lagUntil) 0.08f else 1f
                var x = if (i == 0) ax else bx
                var v = if (i == 0) av else bv
                v += (k * (tx - x) - c * v) * dt * f
                x += v * dt
                val lo = EDGE + q + tr - 3f
                val hi = width - EDGE - q - tr + 3f
                if (x < lo || x > hi) {
                    // Hitting the end of the bar squashes the drop.
                    syv -= min(abs(v), 900f) * 0.0016f
                    x = x.coerceIn(lo, max(lo, hi))
                    v *= -0.25f
                }
                if (abs(tx - x) > 0.3f || abs(v) > 3f) still = false
                if (i == 0) { ax = x; av = v } else { bx = x; bv = v }
            }
            val leadV = if (lead == 0) av else bv
            val syTarget = 1f - 0.2f * min(abs(leadV) / 1500f, 1f)
            syv += (280f * (syTarget - sy) - 9f * syv) * dt
            sy += syv * dt
            if (abs(sy - 1f) > 0.002f || abs(syv) > 0.02f) still = false

            // Break the neck: spawn droplets between head and tail.
            val sep = abs(ax - bx)
            val r = tr * (1f - 0.3f * min(sep / (2f * (tq + tr)), 1f))
            if (!split && moving && sep - 2f * tq - 2f * r > -6f) {
                split = true
                val loX = if (lead == 0) bx else ax
                val hiX = if (lead == 0) ax else bx
                floatArrayOf(0.3f, 0.5f, 0.72f).forEachIndexed { j, t ->
                    sats.add(
                        Sat(
                            x = loX + (hiX - loX) * t + (random.nextFloat() - 0.5f) * 6f,
                            y = tcy + (random.nextFloat() - 0.5f) * 10f,
                            vx = (av + bv) * 0.45f,
                            vy = (random.nextFloat() - 0.5f) * 60f,
                            r = 5f + random.nextFloat() * 3f - j * 0.5f,
                            k = 70f + random.nextFloat() * 90f,
                        ),
                    )
                }
            }
            val it = sats.iterator()
            while (it.hasNext()) {
                val d = it.next()
                d.vx += (d.k * (tx - d.x) - 9f * d.vx) * dt
                d.vy += (90f * (tcy - d.y) - 7f * d.vy) * dt
                d.x += d.vx * dt
                d.y += d.vy * dt
                d.x = d.x.coerceIn(EDGE + d.r, max(EDGE + d.r, width - EDGE - d.r))
                d.y = d.y.coerceIn(tcy - tr + d.r, max(tcy - tr + d.r, tcy + tr - d.r))
                if (abs(tx - d.x) < tq + tr * 0.5f) d.r -= dt * 26f
                if (d.r <= 0.6f) it.remove()
            }
            if (sats.isNotEmpty()) still = false
        }
        if (moving && still) {
            moving = false
            ripple(tx, tcy, if (split) 1.2f else 0.7f)
        }
        rips.forEach { it.age += dt }
        rips.removeAll { it.age >= 2.4f }
        ms += ((if (fingerDown) 1f else 0f) - ms) * min(1f, dt * 7f)
        amb += ((if (ambientWanted(nowMs)) 1f else 0f) - amb) * min(1f, dt * 1.5f)
    }

    // ---- drawing ----

    private val blobs = FloatArray(24)
    private val sys = FloatArray(6)
    private val ripU = FloatArray(24)

    /** Draws the water into the capsule ([shader] on Android 13+, else a glass drop). */
    fun draw(scope: DrawScope, shader: WaterShader?) = with(scope) {
        if (!ready) return@with
        densityForDraw = density
        val sep = abs(ax - bx)
        val thin = min(sep / (2f * (q + tr)).coerceAtLeast(1f), 1f)
        if (shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            blobs.fill(0f); sys.fill(1f); ripU.fill(0f)
            val headX = if (lead == 0) ax else bx
            val tailX = if (lead == 0) bx else ax
            blobs[0] = headX; blobs[1] = tcy; blobs[2] = q * (1f - 0.25f * thin); blobs[3] = tr * (1f - 0.12f * thin)
            blobs[4] = tailX; blobs[5] = tcy; blobs[6] = q * (1f - 0.8f * thin); blobs[7] = tr * (1f - 0.5f * thin)
            sys[0] = sy; sys[1] = sy
            sats.take(4).forEachIndexed { i, d ->
                val o = 8 + i * 4
                blobs[o] = d.x; blobs[o + 1] = d.y; blobs[o + 2] = 0f; blobs[o + 3] = d.r
            }
            rips.takeLast(6).forEachIndexed { i, p ->
                val o = i * 4
                ripU[o] = p.x; ripU[o + 1] = p.y; ripU[o + 2] = p.age; ripU[o + 3] = p.amp
            }
            shader.update(density, time, width, height, blobs, sys, ripU, mx, my, ms, amb)
            drawRect(shader.brush)
        } else {
            // Themed bubble: the stretched span of head and tail. No droplets, ripples or meniscus.
            val r = tr * (1f - 0.3f * thin)
            val left = (min(ax, bx) - q - r).dp()
            val w = (sep + 2f * (q + r)).dp()
            val h = (2f * r * sy).dp()
            val top = tcy.dp() - h / 2f
            val corner = CornerRadius(h / 2f)
            drawRoundRect(BubbleFill, Offset(left, top), Size(w, h), corner)
            drawRoundRect(BubbleRim, Offset(left, top), Size(w, h), corner, style = Stroke(1f.dp()))
        }
    }

    /** Centre of the bubble along the bar, in dp, or NaN before the first layout. */
    val centerX: Float get() = if (ready) (ax + bx) / 2f else Float.NaN

    /** dp → px for the glass-drop fallback. */
    private fun Float.dp(): Float = this * densityForDraw
    private var densityForDraw = 1f

    companion object {
        /** The capsule's inner gap: the drop never comes closer than this to the ends. */
        const val EDGE = 8f
        /** How long the water keeps swelling after the last touch. */
        const val AMBIENT_MS = 0L
        /** App surface (Surface 2) with a faint light from the top, like the app's cards and chips. */
        private val BubbleFill = Brush.verticalGradient(0f to Color(0xFF24252C), 1f to Color(0xFF1A1B21))
        /** Hairline rim, brighter on top. */
        private val BubbleRim = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.16f), 1f to Color.White.copy(alpha = 0.06f))
    }
}

/**
 * The water, on Android 13+: signed-distance drops merged with a smooth minimum, a lens height field
 * with ripples and the finger's meniscus, then specular highlights, fresnel and soft caustics.
 * Toned for the brand: bone body, white highlights, a faint iridescence, black shadow.
 */
internal class WaterShader private constructor(private val shader: RuntimeShader) {
    val brush = ShaderBrush(shader)

    fun update(
        density: Float, time: Float, w: Float, h: Float,
        blobs: FloatArray, sy: FloatArray, rips: FloatArray,
        mx: Float, my: Float, ms: Float, amb: Float,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        shader.setFloatUniform("uDensity", density)
        shader.setFloatUniform("uTime", time)
        shader.setFloatUniform("uPill", 0f, 0f, w, h)
        shader.setFloatUniform("uBlob", blobs)
        shader.setFloatUniform("uSy", sy)
        shader.setFloatUniform("uRip", rips)
        shader.setFloatUniform("uMouse", mx, my, ms)
        shader.setFloatUniform("uAmb", amb)
    }

    companion object {
        /** Null below Android 13, or if the shader fails to compile (the glass drop is used then). */
        fun createOrNull(): WaterShader? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { WaterShader(RuntimeShader(SRC)) }.getOrNull()
            } else {
                null
            }

        private const val SRC = """
uniform float uDensity;
uniform float uTime;
uniform float4 uPill;
uniform float4 uBlob[6];
uniform float uSy[6];
uniform float4 uRip[6];
uniform float3 uMouse;
uniform float uAmb;

float sdRB(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}
float sdCap(float2 p, float4 B, float sy) {
    p -= B.xy;
    p.y /= sy;
    p.x = max(abs(p.x) - B.z, 0.0);
    return (length(p) - B.w) * min(1.0, sy);
}
float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}
float dropD(float2 p) {
    float d = 10000.0;
    for (int i = 0; i < 6; i++) {
        if (uBlob[i].w > 0.5) { d = smin(d, sdCap(p, uBlob[i], uSy[i]), 13.0); }
    }
    return d;
}
float pillD(float2 p) {
    float2 h = uPill.zw * 0.5;
    return sdRB(p - uPill.xy - h, h, h.y);
}
float lens(float d, float w) {
    float t = clamp(-d / w, 0.0, 1.0);
    return sqrt(1.0 - (1.0 - t) * (1.0 - t));
}
float waves(float2 p) {
    float w = 0.0;
    for (int i = 0; i < 6; i++) {
        float4 R = uRip[i];
        if (R.w > 0.0) {
            float x = length(p - R.xy) - R.z * 240.0;
            w += R.w * exp(-R.z * 1.7) * sin(x * 0.3) * exp(-x * x / 700.0);
        }
    }
    float2 m = p - uMouse.xy;
    w += uMouse.z * 3.6 * exp(-dot(m, m) / 1000.0);
    w += uAmb * (sin(p.x * 0.05 + uTime * 1.2) * 0.45 + sin(p.x * 0.13 - uTime * 0.85 + p.y * 0.2) * 0.25);
    return w;
}
float H(float2 p) {
    float dp = pillD(p);
    return lens(dp, uPill.w * 0.36) * 2.4 + lens(dropD(p), 11.0) * 7.5 + waves(p) * smoothstep(0.0, 7.0, -dp);
}
float caus(float2 p, float t) {
    float2 q = p;
    float c = 0.0;
    for (int i = 0; i < 3; i++) {
        q += float2(sin(q.y * 1.1 + t), cos(q.x * 1.3 - t * 0.7)) * 0.6;
        c += 1.0 / (1.0 + 16.0 * abs(sin(q.x) * sin(q.y)));
    }
    return c / 3.0;
}
half4 main(float2 fc) {
    float2 p = fc / uDensity;
    float dp = pillD(p);
    float dd = dropD(p);
    float h0 = H(p);
    float3 n = normalize(float3(h0 - H(p + float2(1.0, 0.0)), h0 - H(p + float2(0.0, 1.0)), 1.0));
    float3 V = float3(0.0, 0.0, 1.0);
    float spec = pow(max(dot(reflect(-normalize(float3(-0.45, -0.8, 0.85)), n), V), 0.0), 70.0);
    float spec2 = pow(max(dot(reflect(-normalize(float3(0.6, 0.75, 0.7)), n), V), 0.0), 22.0) * 0.3;
    float fres = clamp((1.0 - n.z) * 4.0, 0.0, 1.0);
    float3 irid = 0.5 + 0.5 * cos(6.2831 * (float3(0.0, 0.33, 0.67) + fres * 0.85 + p.x * 0.0028 + uTime * 0.035));
    float pm = smoothstep(1.0, -1.0, dp);
    float dm = smoothstep(1.0, -1.0, dd) * smoothstep(1.0, -2.0, dp);
    // Soft black shadow under the drop.
    float sh = smoothstep(9.0, -9.0, dropD(p - float2(0.0, 5.0))) * (1.0 - dm) * pm * 0.18;
    float3 c = float3(0.0);
    float a = sh;
    // The capsule's own water surface: fresnel and glints that move with ripples.
    float pa = clamp(pm * (fres * 0.5 + spec * 0.9 + spec2), 0.0, 1.0) * 0.6;
    c = mix(float3(1.0), irid, 0.25 * fres) * pa + c * (1.0 - pa);
    a = pa + a * (1.0 - pa);
    // The drop.
    float th = lens(dd, 11.0);
    float cs = caus((p + n.xy * th * 18.0) * 0.085, uTime * 0.9);
    float3 tint = float3(0.93, 0.91, 0.87);
    float rim = dm * (1.0 - smoothstep(0.0, 8.0, -dd));
    float cres = dm * smoothstep(0.12, 0.55, dot(n.xy, normalize(float2(0.55, 0.85)))) * smoothstep(0.0, 3.0, -dd);
    float body = 0.5 + 0.5 * clamp(-n.y * 3.0, -1.0, 1.0);
    float da = dm * (0.26 + 0.14 * body) * 0.65;
    float3 dc = mix(tint, float3(1.0), body * 0.6);
    float la = rim * 0.22;
    float3 lc = float3(0.72, 0.72, 0.74);
    dc = lc * la + dc * da * (1.0 - la);
    da = la + da * (1.0 - la);
    la = clamp(cres * 0.7 + smoothstep(0.6, 1.0, cs) * 0.28 * th * dm, 0.0, 1.0);
    dc = float3(1.0) * la + dc * (1.0 - la);
    da = la + da * (1.0 - la);
    la = clamp(dm * (spec * 1.2 + spec2 * 0.5), 0.0, 1.0);
    dc = float3(1.0) * la + dc * (1.0 - la);
    da = la + da * (1.0 - la);
    la = dm * smoothstep(-2.0, 0.0, dd) * 0.4;
    dc = mix(float3(1.0), irid, 0.2) * la + dc * (1.0 - la);
    da = la + da * (1.0 - la);
    c = dc + c * (1.0 - da);
    a = da + a * (1.0 - da);
    return half4(half3(c), half(a));
}
"""
    }
}
