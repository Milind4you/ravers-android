package com.ravers.app.core.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.unit.dp

/**
 * Doorlight tokens, now aliases of direction 2a (docs/design-system-2a.md) so Doorlight screens
 * read as the same product: bone instead of the old UV purple, the 2a surfaces and hairlines,
 * the 16dp screen margin and the seven-size type scale.
 */
object Dl {
    // ---- colour ----
    val Black = Rv.Background
    /** Raised: dock, sheets, skeletons (Surface 1). */
    val Lift = Rv.Surface0
    /** Pressed or selected fill on a raised surface (Surface 2). */
    val Lift2 = Rv.Surface
    /** Primary text and icons. */
    val Bone = Rv.Text
    /** Secondary text. */
    val Bone2 = Rv.TextMuted
    /** Tertiary text and inactive icons. */
    val Ash = Rv.TextDim
    /** Hairline divider, 1dp (10%). */
    val Seam = Rv.Hairline10
    /** Stronger hairline: perforation, field underline, ghost outline (bone 22%). */
    val Seam2 = Rv.BorderStrong
    /** The filled bone button. */
    val Pearl = Rv.Text
    val PearlPressed = Rv.TextMuted
    val OnPearl = Rv.Ink
    /** "Yours, live, countdown" and the entry stamp: bone in 2a (the UV purple is gone). */
    val Uv = Rv.Text
    val UvGlow = Rv.Text.copy(alpha = 0.35f)
    val UvInk = Rv.Text
    /** Warnings and errors, always with an icon and words: the app's one warning amber. */
    val Sodium = Rv.Warning
    /** QR card ground: bone. */
    val Paper = Rv.Text

    // ---- space (4dp grid) ----
    val S1 = 4.dp; val S2 = 8.dp; val S3 = 12.dp; val S4 = 16.dp; val S5 = 24.dp; val S6 = 32.dp; val S7 = 48.dp
    /** Screen side margin (= RvSpace.gutter, 16). */
    val Margin = RvSpace.gutter
    /** Minimum touch target. */
    val Target = 48.dp
    /** Top bar height under the status bar. */
    val TopBar = 56.dp

    // ---- shape ----
    val Pill = CircleShape
    val SheetShape = RvRadius.shapeSheetTop
    val CellShape = RvRadius.shapeThumb

    /** Exposure of anything out of focus. */
    const val DIM = 0.2f
}

private const val TNUM = "tnum"

/** Doorlight type scale, snapped to the 2b sizes (48, 34, 26, 18, 16, 14, 12). */
object DlType {
    /** Display XL (48): poster and product names. */
    val xl = RvType.displayXL
    /** Display XL (48; was 66): pass and order names. */
    val l = RvType.displayXL
    /** Display L (34): screen titles. */
    val m = RvType.displayL
    /** Display M (26) with tabular figures: numerals, prices, lineup. */
    val s = RvType.displayM.copy(fontFeatureSettings = TNUM)

    val title = RvType.title
    val strong = RvType.bodyStrong.copy(fontFeatureSettings = TNUM)
    val body = RvType.body.copy(fontFeatureSettings = TNUM)
    val label = RvType.label.copy(fontFeatureSettings = TNUM)
    val micro = RvType.captionStrong.copy(fontFeatureSettings = TNUM)
    val button = RvType.button
    val input = RvType.body
}

/**
 * Doorlight motion tokens. Ease-out is the 2a curve cubic(0.16, 1, 0.3, 1). A press brightens, nothing scales.
 * Every spec collapses to [snap] (or a 100 ms fade at the call site) under reduced motion.
 */
object DlMotion {
    val EaseOut: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val EaseGate: Easing = CubicBezierEasing(0.7f, 0f, 0.2f, 1f)
    val EaseStamp: Easing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f)

    const val PRESS_IN = RvMotion.MICRO
    const val PRESS_OUT = RvMotion.MICRO
    const val QUICK = RvMotion.MICRO
    /** Focus changes: 20% to 100% exposure. */
    const val EXPOSE = RvMotion.STATE
    /** A photo arriving: opacity 0 to 1, brightness .6 to 1. */
    const val DEVELOP = RvMotion.STATE
    const val ENTER_IN = RvMotion.STATE
    const val ENTER_OUT = RvMotion.MICRO
    const val STAGGER = 40L
    const val STAGGER_ITEM = RvMotion.STATE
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
