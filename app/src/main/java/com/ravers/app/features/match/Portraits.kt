package com.ravers.app.features.match

import android.graphics.Bitmap
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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
 * Fallback portrait (2a, kept in 2b): initials in the display face on a flat Surface 2 matte with a faint
 * grain, no red wash. The initials snap to the nearest type size for the tile. Static, so it is
 * safe everywhere (lists, the swipe deck, the match moment).
 */
@Composable
fun MonogramPortrait(name: String, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier.drawWithCache {
            val grain = ShaderBrush(ImageShader(GrainTile, TileMode.Repeated, TileMode.Repeated))
            onDrawBehind {
                drawRect(Rv.Surface)
                drawRect(grain, alpha = 0.25f)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        val side = minOf(maxWidth, maxHeight)
        val style = when {
            side >= 160.dp -> RvType.displayXL
            side >= 110.dp -> RvType.displayL
            side >= 72.dp -> RvType.displayM
            side >= 44.dp -> RvType.title
            else -> RvType.labelStrong
        }
        Text(
            initials(name),
            style = style,
            color = Rv.TextMuted,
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
