package com.ravers.app.core.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ravers.app.R

/*
 * RAVERS.IN design system — "Chrome Noir Signal".
 * Near-black industrial surfaces, one saturated signal red, warm bone text,
 * Syne for display, Hanken Grotesk for reading, Space Mono for readouts.
 * See docs/redesign/DESIGN_SYSTEM.md.
 */

/** Colour tokens. Prefer these over raw `Color(...)` / `Color.White.copy(...)`. */
object Rv {
    /** App background — near-black. */
    val Background = Color(0xFF000000)
    /** Sunken areas: input wells, segmented tracks. */
    val Surface0 = Color(0xFF0C0D10)
    /** Default card / sheet surface. */
    val Surface = Color(0xFF121317)
    /** Raised surface: chips, rows inside cards, pressed states. */
    val Surface2 = Color(0xFF1A1B21)
    /** Translucent fill for ghost controls over imagery. */
    val Overlay = Color.White.copy(alpha = 0.06f)
    /** Glass bar tint (used under Haze blur and as the no-blur fallback). */
    val Glass = Color(0xFF0B0B0E).copy(alpha = 0.78f)

    /** Hairline borders / dividers. */
    val Border = Color.White.copy(alpha = 0.12f)
    val Hairline = Color.White.copy(alpha = 0.07f)
    val BorderStrong = Color.White.copy(alpha = 0.22f)

    /** Primary accent — the signal red. */
    val Red = Color(0xFFF2051F)
    /**
     * Red for TEXT (and thin text-sized glyphs) on dark surfaces: ≈6:1 on [Background].
     * [Red] is for fills, strokes and large marks only (≈4.1:1 fails at 11sp).
     */
    val RedText = Color(0xFFFF4757)
    /** Deep red used in gradients. */
    val RedDeep = Color(0xFFA6050D)
    /** Red tint for selected fills / glows. */
    val RedTint = Color(0xFFF2051F).copy(alpha = 0.14f)
    val OnRed = Color.White

    /** Primary text — warm bone white. */
    val Text = Color(0xFFF5F2EA)
    /** Secondary text. */
    val TextMuted = Color(0xFFC4BDAC)
    /** Tertiary text: captions, placeholders (≥4.5:1 on Background). */
    val TextDim = Color(0xFF8E897D)

    val Success = Color(0xFF3DDC97)
    val Warning = Color(0xFFFFB020)
    /** Modal scrim and image legibility shade. */
    val Scrim = Color.Black.copy(alpha = 0.62f)
}

// Reusable gradients (Gradients.swift).
object RvGradient {
    /** Full-screen dark background wash with a subtle red bleed. */
    val background: Brush = Brush.linearGradient(
        colors = listOf(Color.Black, Color(0xFF40050A), Color.Black),
        start = Offset.Zero,
        end = Offset.Infinite,
    )

    /** The red gradient used on primary buttons. */
    val redCTA: Brush = Brush.horizontalGradient(listOf(Rv.Red, Rv.RedDeep))

    /** Bottom-up legibility shade for text over photography. */
    val imageScrim: Brush = Brush.verticalGradient(
        0.35f to Color.Transparent,
        0.7f to Color.Black.copy(alpha = 0.45f),
        1f to Color.Black.copy(alpha = 0.92f),
    )

    /** Used when an image asset is missing. */
    val fallback: Brush = Brush.linearGradient(
        listOf(Rv.RedDeep, Color.Black),
        start = Offset(Float.POSITIVE_INFINITY, 0f),
        end = Offset(0f, Float.POSITIVE_INFINITY),
    )
}

/** 4-pt spacing scale. [gutter] is the screen edge inset used by every tab. */
object RvSpace {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val xxxl = 48.dp
    val gutter = 18.dp
    /** Minimum touch target. */
    val touch = 48.dp
}

/** Corner radii. Industrial = small radii; pills only for chips and tags. */
object RvRadius {
    val xs = 4.dp
    val s = 10.dp
    val m = 16.dp
    val l = 24.dp
    val shapeXS = RoundedCornerShape(xs)
    val shapeS = RoundedCornerShape(s)
    val shapeM = RoundedCornerShape(m)
    val shapeL = RoundedCornerShape(l)
    val pill = CircleShape
}

/** Motion tokens. Always go through [RvMotion.tween]/[RvMotion.spring] so reduced motion is honoured. */
object RvMotion {
    const val FAST = 120
    const val BASE = 220
    const val SLOW = 360
    /** M3 emphasized easing — fast out, long settle. */
    val Emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    @Composable
    @ReadOnlyComposable
    fun <T> tween(duration: Int = BASE, easing: Easing = Emphasized): FiniteAnimationSpec<T> =
        if (LocalReducedMotion.current) snap() else androidx.compose.animation.core.tween(duration, easing = easing)

    @Composable
    @ReadOnlyComposable
    fun <T> spring(
        dampingRatio: Float = Spring.DampingRatioLowBouncy,
        stiffness: Float = Spring.StiffnessMediumLow,
    ): FiniteAnimationSpec<T> = if (LocalReducedMotion.current) snap() else androidx.compose.animation.core.spring(dampingRatio, stiffness)

    /** Non-composable variants for use inside `Animatable.animateTo` calls. */
    fun <T> tweenSpec(reduced: Boolean, duration: Int = BASE, easing: Easing = Emphasized): FiniteAnimationSpec<T> =
        if (reduced) snap() else androidx.compose.animation.core.tween(duration, easing = easing)

    fun <T> springSpec(reduced: Boolean, dampingRatio: Float = Spring.DampingRatioLowBouncy, stiffness: Float = Spring.StiffnessMediumLow): FiniteAnimationSpec<T> =
        if (reduced) snap() else androidx.compose.animation.core.spring(dampingRatio, stiffness)
}

/** True when the system animator scale is 0 (Settings ▸ Accessibility ▸ Remove animations). */
val LocalReducedMotion = compositionLocalOf { false }

// Brand font families. Syne and Hanken Grotesk are variable fonts; each weight pins the wght axis.
@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, vararg weights: Int) = FontFamily(
    weights.map { w ->
        Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    },
)

object RvFonts {
    /** Display: Bricolage Grotesque (200–800). Name kept so existing styles follow. */
    val Syne = variable(R.font.bricolage, 400, 500, 600, 700, 800)
    /** Body / UI: Geist (100–900). */
    val Hanken = variable(R.font.geist, 300, 400, 500, 600, 700, 800, 900)
    /** Numbers: Geist with tabular figures (no monospace in Liquid Night). */
    val SpaceMono = Hanken
    /** Accent: Instrument Serif italic, for one accent word in a title. */
    val Serif = FontFamily(Font(R.font.instrument_serif_italic, FontWeight.Normal, FontStyle.Italic))
}

private const val TNUM = "tnum"

/**
 * The named type scale (Liquid Night). Sentence case everywhere: display styles are Bricolage
 * Grotesque, text is Geist, numbers are Geist with tabular figures. The old "eyebrow"/mono roles
 * keep their names but are now quiet Geist labels with no tracking.
 */
object RvType {
    val displayXL = TextStyle(fontFamily = RvFonts.Syne, fontWeight = FontWeight.ExtraBold, fontSize = 44.sp, lineHeight = 44.sp, letterSpacing = (-0.045).em)
    val displayL = TextStyle(fontFamily = RvFonts.Syne, fontWeight = FontWeight.ExtraBold, fontSize = 36.sp, lineHeight = 37.sp, letterSpacing = (-0.04).em)
    val displayM = TextStyle(fontFamily = RvFonts.Syne, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 28.sp, letterSpacing = (-0.03).em)
    val displayS = TextStyle(fontFamily = RvFonts.Syne, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 24.sp, letterSpacing = (-0.02).em)

    val titleL = TextStyle(fontFamily = RvFonts.Syne, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = (-0.025).em)
    val titleM = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.01).em)
    val titleS = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)

    val body = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp)
    val bodyS = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp)
    val label = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp)
    val button = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp, letterSpacing = (-0.01).em)

    /** Quiet section label (was the tracked mono eyebrow). Pass sentence-case text. */
    val eyebrow = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp)
    val mono = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = TNUM)
    val monoS = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 15.sp, fontFeatureSettings = TNUM)
    val price = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 18.sp, fontFeatureSettings = TNUM)

    /** Large numeric readout: stats, big counts. */
    val readoutL = TextStyle(fontFamily = RvFonts.Syne, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 32.sp, letterSpacing = (-0.03).em, fontFeatureSettings = TNUM)
    /** Medium numeric readout: day numbers, compact counts. */
    val readoutM = TextStyle(fontFamily = RvFonts.Syne, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 24.sp, letterSpacing = (-0.02).em, fontFeatureSettings = TNUM)

    /** Italic serif accent word inside a title: `buildAnnotatedString { append("Just "); withStyle(RvType.accent.toSpanStyle()) { append("dropped") } }`. */
    val accent = TextStyle(fontFamily = RvFonts.Syne, fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em)
}

// Typography helpers (Font+Theme.swift), now backed by the brand fonts.
object RvFont {
    fun display(size: TextUnit) = RvType.displayM.copy(fontSize = size, lineHeight = size * 1.05f)

    fun body(size: TextUnit) = RvType.body.copy(fontSize = size, lineHeight = size * 1.45f)

    fun mono(size: TextUnit, weight: FontWeight = FontWeight.Bold) =
        TextStyle(fontSize = size, fontWeight = if (weight >= FontWeight.Bold) FontWeight.SemiBold else FontWeight.Medium, fontFamily = RvFonts.Hanken, fontFeatureSettings = TNUM)

    /**
     * Equivalent of SwiftUI's `.system(size:weight:)`, mapped onto the brand:
     * mono → Space Mono, Black/ExtraBold at 20sp+ → Syne display, everything else → Hanken Grotesk.
     * New code should use [RvType] directly.
     */
    fun system(size: Int, weight: FontWeight = FontWeight.Normal, mono: Boolean = false): TextStyle {
        val family = when {
            mono -> RvFonts.SpaceMono
            weight >= FontWeight.ExtraBold && size >= 20 -> RvFonts.Syne
            else -> RvFonts.Hanken
        }
        val w = when {
            mono -> if (weight >= FontWeight.SemiBold) FontWeight.SemiBold else FontWeight.Medium
            family == RvFonts.Syne -> FontWeight.ExtraBold
            else -> weight
        }
        return TextStyle(
            fontSize = size.sp,
            fontWeight = w,
            fontFamily = family,
            letterSpacing = if (family == RvFonts.Syne) (-0.03).em else TextUnit.Unspecified,
            fontFeatureSettings = if (mono) TNUM else null,
        )
    }
}

private val MaterialType = Typography().let { t ->
    fun TextStyle.brand() = copy(fontFamily = RvFonts.Hanken)
    Typography(
        displayLarge = t.displayLarge.brand(), displayMedium = t.displayMedium.brand(), displaySmall = t.displaySmall.brand(),
        headlineLarge = t.headlineLarge.brand(), headlineMedium = t.headlineMedium.brand(), headlineSmall = RvType.titleL,
        titleLarge = RvType.titleL, titleMedium = RvType.titleM, titleSmall = RvType.titleS,
        bodyLarge = RvType.body, bodyMedium = RvType.body, bodySmall = RvType.bodyS,
        labelLarge = RvType.label, labelMedium = RvType.label, labelSmall = t.labelSmall.brand(),
    )
}

@Composable
fun RaversTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    fun readReduced() = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    var reduced by remember { mutableStateOf(readReduced()) }
    // Follow the "Remove animations" switch live, without needing an activity restart.
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = readReduced()
            }
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    // The app is dark-only, like the iOS build.
    CompositionLocalProvider(LocalReducedMotion provides reduced) {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = Rv.Red,
                onPrimary = Rv.OnRed,
                background = Rv.Background,
                onBackground = Rv.Text,
                surface = Rv.Surface,
                onSurface = Rv.Text,
                surfaceContainer = Rv.Surface,
                surfaceContainerHigh = Rv.Surface2,
                surfaceContainerHighest = Rv.Surface2,
                onSurfaceVariant = Rv.TextMuted,
                outline = Rv.Border,
                outlineVariant = Rv.Hairline,
                error = Rv.Red,
                scrim = Color.Black,
            ),
            typography = MaterialType,
            content = content,
        )
    }
}
