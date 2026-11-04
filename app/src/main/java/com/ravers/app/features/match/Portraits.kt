package com.ravers.app.features.match

import android.graphics.Bitmap
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvType

/**
 * A raver's photo. Remote and bundled images load through [RvImage]; anything else
 * (including the sample ravers' unbundled `raver-*` names) gets the designed monogram.
 */
@Composable
fun RaverPortrait(raver: RaverProfile, modifier: Modifier = Modifier) {
    RvImage(
        raver.imageName.takeIf { it.isNotEmpty() },
        modifier,
        contentDescription = "${raver.name}'s profile photo",
        fallback = { m -> MonogramPortrait(raver.name, m.semantics { contentDescription = "${raver.name}'s profile photo" }) },
    )
}

/**
 * Fallback portrait: initials in Syne on a deep-red gradient with film grain and faint
 * scanlines, the same industrial texture as the signal background. Static, so it is safe
 * everywhere (lists, the swipe deck, the match moment).
 */
@Composable
fun MonogramPortrait(name: String, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier.drawWithCache {
            val base = Brush.linearGradient(
                listOf(Rv.RedDeep, Rv.Surface0, Rv.Background),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            )
            val bloom = Brush.radialGradient(
                listOf(Rv.Red.copy(alpha = 0.45f), Color.Transparent),
                center = Offset(size.width * 0.2f, size.height * 0.15f),
                radius = maxOf(size.width, size.height) * 0.75f,
            )
            val grain = ShaderBrush(ImageShader(GrainTile, TileMode.Repeated, TileMode.Repeated))
            val lineGap = 3.dp.toPx()
            val lineColor = Color.Black.copy(alpha = 0.14f)
            onDrawBehind {
                drawRect(base)
                drawRect(bloom)
                drawRect(grain, alpha = 0.55f)
                if (size.width > 120.dp.toPx()) {
                    var y = 0f
                    while (y < size.height) {
                        drawLine(lineColor, Offset(0f, y), Offset(size.width, y), 1f)
                        y += lineGap
                    }
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        // Display type scaled to the tile: the hero card gets a poster-sized monogram.
        val size = (minOf(maxWidth, maxHeight).value * 0.36f).coerceIn(18f, 120f)
        Text(
            initials(name),
            style = RvType.displayXL.copy(fontSize = size.sp, lineHeight = size.sp),
            color = Rv.Text,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

internal fun initials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val letters = parts.take(2).mapNotNull { part -> part.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar() }
    return if (letters.isEmpty()) "R" else letters.joinToString("")
}

/** A small tile of monochrome noise, generated once and repeated as a shader. */
private val GrainTile: ImageBitmap by lazy {
    val side = 96
    val random = java.util.Random(0x5EED)
    val pixels = IntArray(side * side) {
        val v = random.nextInt(256)
        val a = 10 + random.nextInt(34)
        (a shl 24) or (v shl 16) or (v shl 8) or v
    }
    Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888).asImageBitmap()
}
