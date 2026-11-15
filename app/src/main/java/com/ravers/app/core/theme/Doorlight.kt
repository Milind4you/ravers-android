package com.ravers.app.core.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ravers.app.R

/**
 * Doorlight design tokens (approved Phase 3 canvas, Nov 2026).
 * "The room is black and the photographs are the only light." No cards, no glass, no blur.
 * Structure comes from type, space and 1dp seams. One display element and one pearl button
 * per screen. UV only for "yours, live, countdown" and the entry stamp; sodium only for
 * warnings and errors, always with an icon and words. No red anywhere in the UI.
 * Mirrors phase3-design/project/doorlight.css one to one.
 */
object Dl {
    // ---- colour ----
    val Black = Color(0xFF000000)
    /** Raised: dock, sheets, skeletons. */
    val Lift = Color(0xFF0C0C0C)
    /** Pressed or selected fill on a raised surface. */
    val Lift2 = Color(0xFF171717)
    /** Primary text and icons, 17.5:1 on black. */
    val Bone = Color(0xFFEFEAE0)
    /** Secondary text, 10.2:1. */
    val Bone2 = Color(0xFFB9B4A9)
    /** Tertiary text and inactive icons, 7.0:1. */
    val Ash = Color(0xFF9A958B)
    /** Hairline divider, 1dp. */
    val Seam = Color(0xFFEFEAE0).copy(alpha = 0.20f)
    /** Stronger hairline: perforation, field underline, ghost outline. */
    val Seam2 = Color(0xFFEFEAE0).copy(alpha = 0.34f)
    /** The one filled button per screen. */
    val Pearl = Color(0xFFF4F1FF)
    val PearlPressed = Color(0xFFD9D6E6)
    val OnPearl = Color(0xFF111111)
    /** Signal: yours, live, countdown, the entry stamp. 10:1. */
    val Uv = Color(0xFFB9A6FF)
    val UvGlow = Color(0xFF8C6EFF).copy(alpha = 0.75f)
    val UvInk = Color(0xFFD6CBFF)
    /** Warnings and errors, always with an icon and words. 12.5:1. */
    val Sodium = Color(0xFFF2C14E)
    /** QR card only. */
    val Paper = Color(0xFFFFFFFF)

    // ---- space (4dp grid) ----
    val S1 = 4.dp; val S2 = 8.dp; val S3 = 12.dp; val S4 = 16.dp; val S5 = 24.dp; val S6 = 32.dp; val S7 = 48.dp
    /** Screen side margin. */
    val Margin = 24.dp
    /** Minimum touch target. */
    val Target = 48.dp
    /** Top bar height under the status bar. */
    val TopBar = 56.dp

    // ---- shape ----
    val Pill = CircleShape
    val SheetShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val CellShape = RoundedCornerShape(4.dp)

    /** Exposure of anything out of focus. */
    const val DIM = 0.2f
}

@OptIn(ExperimentalTextApi::class)
private val BricolageNarrow = FontFamily(
    listOf(800, 700).map { w ->
        Font(
            R.font.bricolage, FontWeight(w),
            variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.width(75f), FontVariation.Setting("opsz", 96f)),
        )
    },
)

private const val TNUM = "tnum"

/** Doorlight type scale. Display = Bricolage at width 75 and weight 800; text = Geist. */
object DlType {
    /** One per screen: poster and product names. */
    val xl = TextStyle(fontFamily = BricolageNarrow, fontWeight = FontWeight.ExtraBold, fontSize = 84.sp, lineHeight = 71.sp, letterSpacing = (-0.02).em, fontFeatureSettings = TNUM)
    /** Pass and order names. */
    val l = TextStyle(fontFamily = BricolageNarrow, fontWeight = FontWeight.ExtraBold, fontSize = 66.sp, lineHeight = 57.sp, letterSpacing = (-0.02).em, fontFeatureSettings = TNUM)
    /** Screen titles. */
    val m = TextStyle(fontFamily = BricolageNarrow, fontWeight = FontWeight.ExtraBold, fontSize = 46.sp, lineHeight = 46.sp, letterSpacing = (-0.02).em, fontFeatureSettings = TNUM)
    /** Numerals, prices, lineup. */
    val s = TextStyle(fontFamily = BricolageNarrow, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 30.sp, letterSpacing = (-0.01).em, fontFeatureSettings = TNUM)

    val title = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp)
    val strong = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp, fontFeatureSettings = TNUM)
    val body = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp, fontFeatureSettings = TNUM)
    val label = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = TNUM)
    val micro = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 12.sp, fontFeatureSettings = TNUM)
    val button = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp)
    val input = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 26.sp)
}

/**
 * Doorlight motion tokens (System-motion board). A press brightens, nothing scales.
 * Every spec collapses to [snap] (or a 100 ms fade at the call site) under reduced motion.
 */
object DlMotion {
    val EaseOut: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val EaseGate: Easing = CubicBezierEasing(0.7f, 0f, 0.2f, 1f)
    val EaseStamp: Easing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f)

    const val PRESS_IN = 120
    const val PRESS_OUT = 220
    const val QUICK = 200
    /** Focus changes: 20% to 100% exposure. */
    const val EXPOSE = 320
    /** A photo arriving: opacity 0 to 1, brightness .6 to 1. */
    const val DEVELOP = 420
    const val ENTER_IN = 280
    const val ENTER_OUT = 120
    const val STAGGER = 40L
    const val STAGGER_ITEM = 240
    const val STAGGER_MAX = 6
    const val BREATH = 1400
    const val REDUCED = 100

    fun <T> tween(reduced: Boolean, ms: Int, easing: Easing = EaseOut): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(ms, easing = easing)

    /** Tab underline and dock tick. */
    fun <T> seam(reduced: Boolean): FiniteAnimationSpec<T> = if (reduced) snap() else spring(0.8f, 700f)

    /** Bottom sheets. */
    fun <T> sheet(reduced: Boolean): FiniteAnimationSpec<T> = if (reduced) snap() else spring(0.9f, 400f)
}
