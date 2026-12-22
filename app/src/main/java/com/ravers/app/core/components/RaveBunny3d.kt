package com.ravers.app.core.components

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import com.ravers.app.core.theme.Rv
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** One moment of the Rave bunny. Angles in radians, lengths in bunnies (it is about 2.4 tall). */
data class BunnyPose(
    val yaw: Float = REST_YAW,
    val pitch: Float = REST_PITCH,
    /** Head tilt to the side. */
    val roll: Float = 0f,
    /** How far off the ground it is. */
    val hop: Float = 0f,
    /** Stretch (above 0) and squash (below 0) as it bops. */
    val stretch: Float = 0f,
    /** How far each ear leans outwards. Never below 0, so the ears do not cross. */
    val earLeft: Float = REST_EAR,
    val earRight: Float = REST_EAR,
    /** Ears pulled up to listen, 0..1. */
    val perk: Float = 0f,
    /** What the visor shows: sound bars, a moving scan light, happy eyes. With none of them, plain eyes. */
    val bars: Float = 0f,
    val scan: Float = 0f,
    val joy: Float = 0f,
    /** 1 is open, 0 is shut. */
    val eyes: Float = 1f,
    /** Height of the sound bars, 0..1. */
    val level: Float = 0f,
    /** Clock for the bars and the scan light, in seconds. */
    val time: Float = 0f,
    /** Outlines moving outwards: how far along they are (wraps at 1) and how strong. */
    val echo: Float = 0f,
    val echoStrength: Float = 0f,
    /** Red light behind the bunny, 0..1. */
    val glow: Float = 0f,
) {
    companion object {
        /** Slightly turned, so it reads as solid. */
        const val REST_YAW = -0.14f
        const val REST_PITCH = 0.06f
        const val REST_EAR = 0.2f

        /** The canvas is this much larger than the bunny, for the glow, the outlines and the hops. */
        const val ROOM = 1.5f
    }
}

// A bone white bunny head with red inner ears and a glossy black visor whose lights are its face. The shape
// is a distance field walked by one ray a pixel; the edge is softened from how closely the ray passed.
// map() is called from inside loops only, because the phone's compiler copies a function to every call.
private const val BUNNY_AGSL = """
uniform float2 res;
uniform float4 rot;    // cos yaw, sin yaw, cos pitch, sin pitch
uniform float4 body;   // cos roll, sin roll, hop, stretch
uniform float4 ears;   // left, right, perk, eyes open
uniform float4 face;   // bars, scan, joy, level
uniform float4 light;  // glow, echo, echo strength, time

const float3 HEAD = float3(0.0, -0.46, 0.0);
const float3 SIZE = float3(0.74, 0.64, 0.64);
const float VISOR = -0.36;

float3 toObject(float3 v) {
    float3 r = float3(v.x, rot.z * v.y + rot.w * v.z, rot.z * v.z - rot.w * v.y);
    return float3(rot.x * r.x - rot.y * r.z, r.y, rot.y * r.x + rot.x * r.z);
}
float3 toView(float3 v) {
    float3 r = float3(rot.x * v.x + rot.y * v.z, v.y, rot.x * v.z - rot.y * v.x);
    return float3(r.x, rot.z * r.y - rot.w * r.z, rot.w * r.y + rot.z * r.z);
}
float egg(float3 p, float3 r) {
    float a = length(p / r);
    return a * (a - 1.0) / max(length(p / (r * r)), 0.001);
}
// x: distance to the bunny. y: how much closer the visor is than the fur. z: inside the red of an ear.
float3 map(float3 p) {
    float head = egg(p - HEAD, SIZE);

    float a = p.x < 0.0 ? ears.x : ears.y;
    float c = cos(a); float s = sin(a);
    float3 q = float3(abs(p.x), p.y, p.z) - float3(0.29, -0.04, -0.04);
    q.xy = float2(c * q.x - s * q.y, s * q.x + c * q.y);
    q.z += 0.10 * q.y * q.y * (1.0 - ears.z);
    float len = 0.98 + 0.14 * ears.z;
    float h = clamp(q.y, 0.0, len);
    float w = 0.13 + 0.09 * smoothstep(-0.3, 0.7, h / len) - 0.02 * smoothstep(0.5, 1.0, h / len);
    float red = length(float2(q.x, q.y - clamp(q.y, 0.24, len - 0.03))) - w * 0.56;
    red = q.z > 0.0 ? red : 1.0;
    float ear = (length(float3(q.x, q.y - h, q.z * 1.6)) - w) * 0.66;
    ear += 0.035 * smoothstep(0.03, -0.06, red);

    float k = max(0.12 - abs(head - ear), 0.0) / 0.12;
    float fur = min(head, ear) - k * k * 0.03;

    float tall = mix(0.13, 0.215, smoothstep(-0.45, 0.40, p.z));
    float rim = abs(p.y - VISOR) - tall;
    float shell = egg(p - HEAD, SIZE + 0.045);
    float m = max(0.07 - abs(shell - rim), 0.0) / 0.07;
    float visor = max(shell, rim) + m * m * 0.0175;
    return float3(min(fur, visor), fur - visor, red);
}
// A dark club: a soft light above, a thin strip on the left and a red one on the right.
float3 room(float3 d) {
    float top = smoothstep(0.35, 0.85, d.y);
    float strip = smoothstep(0.90, 0.965, dot(d, float3(-0.7317, 0.3049, 0.6097)));
    float side = smoothstep(0.72, 0.98, dot(d, float3(0.9523, -0.0501, 0.3007)));
    return float3(1.0, 0.95, 0.92) * (0.55 * top + 1.3 * strip) + float3(1.0, 0.10, 0.13) * 1.1 * side;
}
float box(float2 p, float2 b, float r) {
    float2 d = abs(p) - b + r;
    return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - r;
}
float lit(float d, float px) { return 1.0 - smoothstep(-px, px, d) + 0.30 * exp(-max(d, 0.0) * 16.0); }

// The lights on the visor.
float screen(float2 p, float px) {
    float2 e = float2(abs(p.x) - 0.27, p.y);
    float eyes = box(e, float2(0.125, 0.018 + 0.095 * ears.w), 0.018 + 0.055 * ears.w);
    float2 u = e + float2(0.0, 0.055);
    float smile = max(abs(length(u) - 0.115) - 0.034, -u.y + 0.02);
    float plain = max(1.0 - face.x - face.y - face.z, 0.0);
    float on = plain * lit(eyes, px) + face.z * lit(smile, px);
    float id = clamp(floor(p.x / 0.115 + 0.5), -4.0, 4.0);
    float high = 0.012 + 0.115 * face.w * abs(sin(light.w * 9.0 + id * 1.3));
    on += face.x * lit(length(float2(p.x - id * 0.115, p.y - clamp(p.y, -high, high))) - 0.032, px);
    on += face.y * lit(box(p - float2(sin(light.w * 5.0) * 0.33, 0.0), float2(0.15, 0.055), 0.05), px);
    return on;
}
// The bunny's flat outline, for the light behind it.
float flat2(float2 p) {
    float head = (length((p - HEAD.xy) / SIZE.xy) - 1.0) * 0.64;
    float a = p.x < 0.0 ? ears.x : ears.y;
    float2 q = float2(abs(p.x) - 0.29, p.y + 0.04);
    float2 dir = float2(sin(a), cos(a)) * (0.98 + 0.14 * ears.z);
    float ear = length(q - dir * clamp(dot(q, dir) / dot(dir, dir), 0.0, 1.0)) - 0.21;
    return min(head, ear);
}

half4 main(float2 frag) {
    float view = 2.5 * 1.5;
    float2 uv = (frag - 0.5 * res) / res.y * view;
    uv.y = -uv.y;
    float px = view / res.y;
    float edge = length(uv) / (0.5 * view);

    // Move the page instead of the bunny: hop, stretch from the chin, tilt from the neck.
    float2 at = uv - float2(0.0, body.z - 0.05);
    float tallness = 1.0 + body.w;
    at = float2(at.x * tallness, (at.y + 1.1) / tallness - 1.1);
    at.y += 0.9;
    at = float2(body.x * at.x - body.y * at.y, body.y * at.x + body.x * at.y);
    at.y -= 0.9;

    float4 back = float4(0.0);
    float fade = 1.0 - smoothstep(0.62, 1.0, edge);
    if (light.x + light.z > 0.001 && fade > 0.0) {
        float d = flat2(at);
        float halo = light.x * 0.42 * exp(-max(d, 0.0) * 3.2) * fade;
        float rings = 0.0;
        if (light.z > 0.001) {
            for (int i = 0; i < 3; i++) {
                float ph = fract(light.y + float(i) / 3.0);
                rings += (1.0 - smoothstep(0.0, 0.010 + px, abs(d - 0.06 - ph * 0.72))) * (1.0 - ph) * (1.0 - ph);
            }
            rings *= 0.85 * light.z * fade;
        }
        float grain = halo > 0.004 ? fract(sin(dot(frag, float2(12.9898, 78.233))) * 43758.5) / 255.0 : 0.0;
        float a = clamp(halo + rings + grain, 0.0, 1.0);
        back = float4(min(float3(0.92, 0.05, 0.11) * halo + float3(1.0, 0.22, 0.27) * rings, float3(a)), a);
    }
    if (dot(at, at) > 2.4) { return half4(back); }

    float3 vd = normalize(float3(at * 0.2, -1.0));
    float3 ro = toObject(float3(0.0, 0.0, 5.0));
    float3 rd = toObject(vd);
    float t = 3.4;
    float near = 100.0; float best = t;
    for (int i = 0; i < 44; i++) {
        float d = map(ro + rd * t).x;
        if (d < near) { near = d; best = t; }
        if (d < 0.002 || t > 6.6) { break; }
        t += d * 0.9;
    }
    float alpha = near < 0.0025 ? 1.0 : clamp(1.25 - near / px, 0.0, 1.0);
    if (alpha <= 0.0) { return half4(back); }

    float3 p = ro + rd * best;
    float3 no = float3(0.0);
    for (int i = 0; i < 4; i++) {
        float3 e = i == 0 ? float3(1.0, -1.0, -1.0) : (i == 1 ? float3(-1.0, -1.0, 1.0) : (i == 2 ? float3(-1.0, 1.0, -1.0) : float3(1.0)));
        no += e * map(p + e * 0.006).x;
    }
    no = normalize(no);
    float3 what = float3(0.0);
    for (int i = 0; i < 1; i++) { what = map(p); }
    float3 n = toView(no);

    float key = max(0.25 + 0.75 * dot(n, float3(-0.4385, 0.6821, 0.5847)), 0.0);
    float side = max(dot(n, float3(0.9350, 0.0500, 0.3512)), 0.0);
    float f = 1.0 - max(dot(n, -vd), 0.0);

    // Fur, the red inside the ears, the nose and the mouth.
    float3 skin = mix(float3(0.95, 0.91, 0.84), float3(0.95, 0.0, 0.01), 1.0 - smoothstep(-px, px, what.z));
    if (no.z > 0.0) {
        float nose = length((p.xy - float2(0.0, -0.69)) * float2(1.0, 1.35)) - 0.068;
        float2 m = float2(abs(p.x) - 0.062, p.y + 0.775);
        float mouth = max(abs(length(m) - 0.062) - 0.013, m.y);
        skin = mix(skin, float3(0.30, 0.12, 0.11), 1.0 - smoothstep(-px, px, mouth));
        skin = mix(skin, float3(0.95, 0.0, 0.01), 1.0 - smoothstep(-px, px, nose));
    }
    // Darker under the visor and where the ears grow out of the head.
    float shade = 1.0 - 0.55 * (1.0 - smoothstep(0.0, 0.11, abs(p.y - VISOR) - 0.21));
    shade *= 1.0 - 0.28 * (1.0 - smoothstep(0.0, 0.30, abs(p.y - 0.10)));
    float3 col = skin * (0.40 + 0.70 * key) * shade + float3(1.0, 0.06, 0.09) * (0.50 * side * side + 0.35 * light.x * f * f * f);

    // The visor: black glass with the lights behind it.
    float glass = smoothstep(-px, px, what.y);
    float3 dark = float3(0.012) + room(reflect(vd, n)) * (0.10 + 0.75 * f * f * f);
    if (no.z > 0.0) { dark += float3(1.0, 0.02, 0.04) * screen(float2(p.x, p.y - VISOR), px); }
    col = mix(col, dark, glass);

    float4 c = float4(clamp(col, 0.0, 1.0) * alpha, alpha);
    return half4(c + back * (1.0 - alpha));
}
"""

/**
 * The Rave bunny, the face of the AI planner. It fills the middle 1/[BunnyPose.ROOM] of the canvas. [pose] is read
 * while drawing, so moving it never recomposes. Below Android 13 a flat drawing of it moves the same way.
 * Decorative: the caller names it.
 */
@Composable
fun RaveBunny3d(pose: () -> BunnyPose, modifier: Modifier = Modifier) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Box(modifier.bunnyShader(pose)) else Canvas(modifier) { flatBunny(pose()) }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.bunnyShader(pose: () -> BunnyPose): Modifier {
    val shader = remember { RuntimeShader(BUNNY_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }
    return drawWithCache {
        shader.setFloatUniform("res", size.width, size.height)
        onDrawBehind {
            val p = pose()
            shader.setFloatUniform("rot", cos(p.yaw), sin(p.yaw), cos(p.pitch), sin(p.pitch))
            shader.setFloatUniform("body", cos(p.roll), sin(p.roll), p.hop, p.stretch)
            shader.setFloatUniform("ears", p.earLeft, p.earRight, p.perk, p.eyes)
            shader.setFloatUniform("face", p.bars, p.scan, p.joy, p.level)
            shader.setFloatUniform("light", p.glow, p.echo, p.echoStrength, p.time)
            drawRect(brush)
        }
    }
}

/** The same bunny without depth, for phones that cannot run the shader. */
internal fun DrawScope.flatBunny(p: BunnyPose) {
    // One bunny unit in pixels; y grows downwards here.
    val u = size.height / (2.5f * BunnyPose.ROOM)
    withTransform({
        translate(size.width / 2, size.height / 2 - (p.hop - 0.05f) * u)
        rotate(Math.toDegrees(p.roll.toDouble()).toFloat(), Offset(0f, 0.9f * u))
    }) {
        val len = (1.0f + 0.14f * p.perk) * u
        for (side in listOf(-1f, 1f)) {
            val lean = if (side < 0) p.earLeft else p.earRight
            withTransform({
                translate(side * 0.29f * u, 0.04f * u)
                rotate(Math.toDegrees((side * lean).toDouble()).toFloat(), Offset.Zero)
            }) {
                drawRoundRect(Rv.Bone, Offset(-0.22f * u, -len - 0.2f * u), Size(0.44f * u, len + 0.4f * u), CornerRadius(0.22f * u))
                drawRoundRect(Rv.ButtonRed, Offset(-0.11f * u, -len - 0.06f * u), Size(0.22f * u, len - 0.12f * u), CornerRadius(0.11f * u))
            }
        }
        drawOval(Rv.Bone, Offset(-0.74f * u, -0.18f * u), Size(1.48f * u, 1.28f * u))
        drawRoundRect(Color(0xFF0B0B0D), Offset(-0.76f * u, 0.14f * u), Size(1.52f * u, 0.44f * u), CornerRadius(0.2f * u))
        val y = 0.36f * u
        when {
            p.bars > 0.5f -> for (i in -4..4) {
                val h = (0.05f + 0.22f * p.level * abs(sin(p.time * 9f + i * 1.3f))) * u
                drawRoundRect(Rv.ButtonRed, Offset((i * 0.115f - 0.032f) * u, y - h / 2), Size(0.064f * u, h), CornerRadius(0.032f * u))
            }
            p.scan > 0.5f -> drawRoundRect(Rv.ButtonRed, Offset((sin(p.time * 5f) * 0.33f - 0.15f) * u, y - 0.055f * u), Size(0.3f * u, 0.11f * u), CornerRadius(0.05f * u))
            else -> for (side in listOf(-1f, 1f)) {
                val h = (0.04f + 0.19f * p.eyes) * u
                drawRoundRect(Rv.ButtonRed, Offset((side * 0.27f - 0.125f) * u, y - h / 2), Size(0.25f * u, h), CornerRadius(0.07f * u))
            }
        }
        drawOval(Rv.ButtonRed, Offset(-0.068f * u, 0.64f * u), Size(0.136f * u, 0.1f * u))
    }
}
