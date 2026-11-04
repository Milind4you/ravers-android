package com.ravers.app.core.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import android.graphics.BitmapFactory
import coil.compose.AsyncImage
import com.ravers.app.R
import com.ravers.app.core.theme.Rv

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
        "party-1" to R.drawable.img_party_1,
        "party-2" to R.drawable.img_party_2,
        "party-3" to R.drawable.img_party_3,
        "red-img" to R.drawable.img_red_img,
        "red2-img" to R.drawable.img_red2_img,
        "subscription-logo" to R.drawable.img_subscription_logo,
        "t-shirt" to R.drawable.img_t_shirt,
    )

    @DrawableRes
    fun resource(name: String): Int? = map[name]

    fun exists(name: String): Boolean = name in map || isRemote(name)

    fun isRemote(name: String) = name.startsWith("http://") || name.startsWith("https://")
}

/** Default fallback: the themed red-to-black wash used when an asset is missing. */
val RvFallbackBrush = Brush.linearGradient(listOf(Rv.RedDeep, Color.Black))

/**
 * Shows a bundled asset, a remote URL or raw JPEG bytes, falling back to [fallback]
 * (the iOS screens' `UIImage(named:) != nil ? Image : gradient` pattern).
 */
@Composable
fun RvImage(
    name: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    bytes: ByteArray? = null,
    fallback: @Composable (Modifier) -> Unit = { Box(it.background(RvFallbackBrush)) },
) {
    if (bytes != null) {
        val bitmap = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, modifier = modifier, contentScale = contentScale)
            return
        }
    }
    val res = name?.let { AppImages.resource(it) }
    when {
        res != null -> Image(painterResource(res), null, modifier = modifier, contentScale = contentScale)
        name != null && AppImages.isRemote(name) ->
            AsyncImage(model = name, contentDescription = null, modifier = modifier, contentScale = contentScale)
        else -> fallback(modifier)
    }
}
