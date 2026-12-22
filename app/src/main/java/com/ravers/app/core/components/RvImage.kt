package com.ravers.app.core.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BrushPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import com.ravers.app.R
import com.ravers.app.core.theme.Rv

/** Product clips by image name → res/raw videos (played by [LoopVideo]; the image stays the poster). */
object AppVideos {
    private val map = mapOf("sin1" to R.raw.sin1_loop)
    fun resource(name: String?): Int? = name?.let { map[it] }
}

/** iOS asset-catalog names → Android drawables. */
object AppImages {
    private val map = mapOf(
        "bg-img" to R.drawable.img_bg_img,
        "cap" to R.drawable.img_cap,
        "chain" to R.drawable.img_chain,
        "d1-img" to R.drawable.img_d1_img,
        "d2-img" to R.drawable.img_d2_img,
        "hoody" to R.drawable.img_hoody,
        "jacket" to R.drawable.img_jacket,
        "jeans" to R.drawable.img_jeans,
        "logo" to R.drawable.img_logo,
        "new-img" to R.drawable.img_new_img,
        "party-1" to R.drawable.img_night_floor,
        "party-2" to R.drawable.img_night_club,
        "party-3" to R.drawable.img_party_3,
        "party-confetti" to R.drawable.img_night_coast,
        "party-neon-hands" to R.drawable.img_night_rooftop,
        "party-fairy-lights" to R.drawable.img_night_booth,
        "party-warehouse" to R.drawable.img_night_warehouse,
        "party-mixer" to R.drawable.img_night_mixer,
        "red-img" to R.drawable.img_red_img,
        "red2-img" to R.drawable.img_red2_img,
        "subscription-logo" to R.drawable.img_subscription_logo,
        "t-shirt" to R.drawable.img_t_shirt,
        "sin1" to R.drawable.img_sin1,
    )

    @DrawableRes
    fun resource(name: String): Int? = map[name]

    fun exists(name: String): Boolean = name in map || isRemote(name)

    fun isRemote(name: String) = name.startsWith("http://") || name.startsWith("https://")
}

/** Default fallback when an asset is missing or fails: a Surface 2 matte (2a: no red wash). */
val RvFallbackBrush: Brush = androidx.compose.ui.graphics.SolidColor(Rv.Surface)

/**
 * Shows a bundled asset, a remote URL or raw JPEG bytes, falling back to [fallback]
 * (the iOS screens' `UIImage(named:) != nil ? Image : gradient` pattern).
 * Everything goes through Coil so images decode off the main thread at the size they're drawn.
 */
@Composable
fun RvImage(
    name: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    bytes: ByteArray? = null,
    contentDescription: String? = null,
    fallback: @Composable (Modifier) -> Unit = { Box(it.background(RvFallbackBrush)) },
) {
    // `fallback` only covers "no image at all"; a failed load shows the same matte.
    // A server poster is `bundled:<name>` (a drawable) or a Storage URL.
    val key = name?.removePrefix("bundled:")
    val res = key?.let { AppImages.resource(it) }
    val model: Any? = when {
        bytes != null -> bytes
        res != null -> res
        key != null && (AppImages.isRemote(key) || key.startsWith("file:")) -> key
        else -> null
    }
    if (model == null) {
        fallback(modifier)
        return
    }
    AsyncImage(
        model = model,
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale,
        placeholder = remember { ColorPainter(Rv.Surface) },
        error = remember { BrushPainter(RvFallbackBrush) },
    )
}
