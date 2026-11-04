package com.ravers.app.core.components

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.lerp
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv

// A slow red bloom drifting through smoke, with scanlines, film grain and a
// half-hertz pulse. Cheap: no loops, no textures — one pass per pixel.
private const val SIGNAL_AGSL = """
uniform float2 resolution;
uniform float time;
uniform float intensity;

half4 main(float2 fragCoord) {
    float2 p = (fragCoord - 0.5 * resolution) / resolution.y;
    float2 c1 = float2(0.22 * sin(time * 0.17), 0.42 + 0.07 * cos(time * 0.23));
    float2 c2 = float2(-0.30 + 0.18 * cos(time * 0.11), -0.38 + 0.08 * sin(time * 0.19));
    float g1 = exp(-dot(p - c1, p - c1) * 5.0);
    float g2 = exp(-dot(p - c2, p - c2) * 10.0);
    float pulse = 0.82 + 0.18 * sin(time * 3.14159);
    float3 red = float3(0.95, 0.02, 0.12);
    float3 col = float3(0.024, 0.024, 0.027) + red * intensity * (0.62 * g1 * pulse + 0.22 * g2);
    col *= 0.95 + 0.05 * sin(fragCoord.y * 1.4);
    float n = fract(sin(dot(fragCoord + floor(time * 24.0) * 17.0, float2(12.9898, 78.233))) * 43758.5453);
    col += (n - 0.5) * 0.04;
    col *= smoothstep(1.3, 0.2, length(p));
    return half4(half3(col), 1.0);
}
"""

/**
 * The brand's living background (login, loading, match). AGSL shader on Android 13+;
 * an animated red-to-black gradient (the iOS AnimatedGradientBackground) below that.
 * Frozen when reduced motion is on. Time is read in the draw phase only, so this
 * never recomposes.
 */
@Composable
fun SignalBackground(modifier: Modifier = Modifier, intensity: Float = 1f, content: @Composable BoxScope.() -> Unit = {}) {
    val reduced = LocalReducedMotion.current
    val transition = rememberInfiniteTransition(label = "signal")
    val clock = if (reduced) null else transition.animateFloat(
        0f, 600f, infiniteRepeatable(tween(600_000, easing = LinearEasing), RepeatMode.Restart), label = "t",
    )
    val drawing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        shaderModifier({ clock?.value ?: 4f }, intensity)
    } else {
        gradientModifier { clock?.value ?: 0f }
    }
    Box(modifier.then(drawing), content = content)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun shaderModifier(time: () -> Float, intensity: Float): Modifier {
    val shader = remember { RuntimeShader(SIGNAL_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }
    return Modifier.drawWithCache {
        shader.setFloatUniform("resolution", size.width, size.height)
        shader.setFloatUniform("intensity", intensity)
        onDrawBehind {
            shader.setFloatUniform("time", time())
            drawRect(brush)
        }
    }
}

private val GradientStops = listOf(Color.Black, Color(0xFF2E0005), Color(0xFF73030A), Color.Black, Color(0xFF330005))

private fun gradientModifier(time: () -> Float): Modifier = Modifier.drawWithCache {
    onDrawBehind {
        // 5 s ease-in-out ping-pong between the two diagonals, like the iOS version.
        val phase = (time() % 10f) / 5f
        val t = if (phase <= 1f) phase else 2f - phase
        val eased = t * t * (3 - 2 * t)
        val start = Offset(lerp(0f, size.width, eased), 0f)
        val end = Offset(lerp(size.width, 0f, eased), size.height)
        drawRect(Brush.linearGradient(GradientStops.map { lerp(it, Rv.Background, 0.15f) }, start, end))
    }
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
