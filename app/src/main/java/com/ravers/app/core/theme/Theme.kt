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
import androidx.compose.foundation.shape.CutCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ravers.app.R

/*
 * RAVERS.IN design system, direction 2b (Dec 2026). See docs/design-system-2b.md.
 * Rounded everywhere except the door pass. Always dark. One red thing per screen. No drop shadows.
 * Bricolage Grotesque (narrow, ExtraBold, uppercase) for the three Display styles, Geist for everything else.
 */

/**
 * Colour tokens. Prefer these over raw `Color(...)` / `Color.White.copy(...)`.
 *
 * Surface naming (the legacy names are off by one from the spec's numbering):
 * - Surface 1 #0C0D10 = [Surface0] = [Surface1]  (bars, sheets, selected rows, inputs, nav)
 * - Surface 2 #121317 = [Surface]                (chips, tiles, image mattes, dialogs)
 * - Surface 3 #1A1B21 = [Surface2] = [Surface3]  (active indicator, secondary buttons, toasts)
 */
object Rv {
    /** Base: page background. */
    val Background = Color(0xFF000000)
    val Base = Background
    /** Surface 1 (#0C0D10): bars, sheets, selected rows, inputs, nav, small cards. */
    val Surface0 = Color(0xFF0C0D10)
    val Surface1 = Surface0
    /** Surface 2 (#121317): chips, tiles, image mattes, dialogs. */
    val Surface = Color(0xFF121317)
    /** Surface 3 (#1A1B21): active indicator, secondary buttons, toasts. */
    val Surface2 = Color(0xFF1A1B21)
    val Surface3 = Surface2
    /** Secondary button pressed fill. */
    val PressedSecondary = Color(0xFF2C2D32)
    /** Translucent fill for ghost controls over imagery. */
    val Overlay = Color.White.copy(alpha = 0.06f)
    /** Bar fill. Direction 2a has no blur: bars are opaque Surface 1. */
    val Glass = Surface0

    /** Hairline steps (white). Separators 7-8%, card rings 8-10%, inputs 12%, chip outline 14%. */
    val Hairline7 = Color.White.copy(alpha = 0.07f)
    val Hairline8 = Color.White.copy(alpha = 0.08f)
    val Hairline9 = Color.White.copy(alpha = 0.09f)
    val Hairline10 = Color.White.copy(alpha = 0.10f)
    val Hairline12 = Color.White.copy(alpha = 0.12f)
    val Hairline14 = Color.White.copy(alpha = 0.14f)
    /** Input ring (12%). */
    val Border = Hairline12
    /** Separator (7%). */
    val Hairline = Hairline7
    /** Outline of unselected controls (checkbox, radio, off switch): Dim, ≥3:1 on every surface. */
    val ControlStroke = Color(0xFF8E897D)
    /** Disabled dashed outline (bone 22%). */
    val BorderStrong = Color(0xFFF5F2EA).copy(alpha = 0.22f)

    /** Signal: primary action fill and LIVE. The label on it is [OnRed] (ink), never bone. */
    val Red = Color(0xFFF2051F)
    /**
     * Lime, from ravers.in. One meaning only: now and soon ("Tonight", "Tomorrow", the set playing
     * now, the selected tab mark). Never a button fill and never a selection fill. 15.6:1 on black.
     */
    val Lime = Color(0xFFD1F621)
    /**
     * Button red #F20002: the fill of every red button (primary, chat send, Partner like) and the text
     * and outline of destructive buttons. Ink label on it, 4.8:1. [Red] stays the signal and data colour
     * (LIVE dots, venue zones, saved zone colours), so stored party data does not change.
     */
    val ButtonRed = Color(0xFFF20002)
    /** Signal text: red text on dark (errors, destructive). ≈6:1 on [Background]. */
    val RedText = Color(0xFFFF4757)
    /** Signal deep: primary pressed (label flips to bone), red bloom core. */
    val RedDeep = Color(0xFFA6050D)
    /** Red at 14%: destructive pressed fill only. Never a selection marker. */
    val RedTint = Color(0xFFF2051F).copy(alpha = 0.14f)
    /** Label on [Red]: Ink #000 (4.8:1). */
    val OnRed = Color(0xFF000000)

    /** Bone: primary text, selected chips, QR ground, ticket. */
    val Text = Color(0xFFF5F2EA)
    val Bone = Text
    /** Muted: secondary text, venue lines, inactive chip labels. */
    val TextMuted = Color(0xFFC4BDAC)
    val Muted = TextMuted
    /** Dim: tertiary text, captions, inactive nav. */
    val TextDim = Color(0xFF8E897D)
    val Dim = TextDim

    /** Ink: text on bone (ticket, QR, selected chip). */
    val Ink = Color(0xFF000000)
    /** Ink 2: secondary text on bone. */
    val Ink2 = Color(0xFF3D3A33)

    val Success = Color(0xFF3DDC97)
    val Warning = Color(0xFFFFB020)
    /** State layer: bone 12%, the pressed overlay for ghost buttons, chips and rows. */
    val StateLayer = Color(0xFFF5F2EA).copy(alpha = 0.12f)
    /** Scrim behind sheets and dialogs: black 72%. */
    val Scrim = Color.Black.copy(alpha = 0.72f)
}

// Reusable gradients.
object RvGradient {
    /** Full-screen background: plain black in direction 2a (the bloom is [RvBloom] / RedBloomBackground). */
    val background: Brush = SolidColor(Rv.Background)

    /** Primary buttons are flat Signal in 2a. Kept for existing call sites. */
    val redCTA: Brush = SolidColor(Rv.ButtonRed)

    /** Bottom-up legibility shade for text over photography. */
    val imageScrim: Brush = Brush.verticalGradient(
        0.35f to Color.Transparent,
        0.7f to Color.Black.copy(alpha = 0.45f),
        1f to Color.Black.copy(alpha = 0.92f),
    )

    /** Party detail hero: black 60% -> 0 at 35%, 0 at 60% -> black. */
    val heroScrim: Brush = Brush.verticalGradient(
        0f to Color.Black.copy(alpha = 0.6f),
        0.35f to Color.Transparent,
        0.6f to Color.Transparent,
        1f to Color.Black,
    )

    /** Used when an image asset is missing: a Surface 2 matte (no red wash). */
    val fallback: Brush = SolidColor(Rv.Surface)
}

/**
 * 4-pt spacing scale. [gutter] (16) is the screen margin used by every screen.
 * 4 icon→label · 8 chip gaps · 20 card inner · 16 screen margin · 24 section gap · 32 section · 48 block.
 */
object RvSpace {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val xxxl = 48.dp
    /** Screen margin. */
    val gutter = 16.dp
    /** Minimum touch target. */
    val touch = 48.dp
    val iconLabel = xs
    val chipGap = s
    /** Card inner padding (2b): 20. */
    val cardInner = 20.dp
    /** Card inner padding on hero cards (2b): 24. */
    val cardHero = xl
    /** Gap between content sections (2b): 32. */
    val section = xxl
    /** Gap between blocks (2b): 48. */
    val block = xxxl
    /** Space above the sign-off block (2b): 64. */
    val signOffTop = 64.dp
}

/**
 * Corner radii. 8 skeleton lines · 12 thumbs, segments, icon tiles · 16 buttons, inputs, rows, small cards ·
 * 24 cards, dialogs, date picker · 28 sheets (top) · full chips, avatars, pills.
 * Cut corners ([ticketS]/[ticketL]) are for the pass ticket only.
 * Legacy names point at the nearest value: xs 4→8, s 10→12, m 16, l 24 (= dialog).
 */
object RvRadius {
    val skeleton = 8.dp
    val thumb = 12.dp
    val control = 16.dp
    /** Cards (2b): 24. */
    val card = 24.dp
    /** Sheets, top corners (2b): 28. */
    val sheet = 28.dp
    /** Dialogs and date/time pickers (2b): 24. */
    val dialog = 24.dp
    /** Small (44dp) buttons and time-picker boxes. */
    val compact = 14.dp

    val xs = skeleton
    val s = thumb
    val m = control
    val l = dialog
    val shapeXS = RoundedCornerShape(xs)
    val shapeS = RoundedCornerShape(s)
    val shapeM = RoundedCornerShape(m)
    val shapeL = RoundedCornerShape(l)
    val shapeSkeleton = RoundedCornerShape(skeleton)
    val shapeThumb = RoundedCornerShape(thumb)
    val shapeControl = RoundedCornerShape(control)
    val shapeCompact = RoundedCornerShape(compact)
    val shapeCard = RoundedCornerShape(card)
    val shapeSheet = RoundedCornerShape(sheet)
    val shapeDialog = RoundedCornerShape(dialog)
    /** Bottom sheets: top corners only. */
    val shapeSheetTop = RoundedCornerShape(topStart = sheet, topEnd = sheet)
    /** Buttons, chips, pills: full radius (50%). */
    val pill = CircleShape
    val shapePill = CircleShape
    /** Pass ticket in lists (Vault). */
    val ticketS = CutCornerShape(12.dp)
    /** Full-screen door pass. */
    val ticketL = CutCornerShape(16.dp)
}

/**
 * Motion tokens: micro 150 ms, state 300 ms, ease-out cubic(0.16, 1, 0.3, 1).
 * Always go through [RvMotion.tween]/[RvMotion.spring] so reduced motion is honoured (instant changes).
 */
object RvMotion {
    const val MICRO = 150
    const val STATE = 300
    /** Legacy names, snapped: FAST = micro, BASE = SLOW = state. */
    const val FAST = MICRO
    const val BASE = STATE
    const val SLOW = STATE
    /** The one ease-out curve. */
    val EaseOut: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val Emphasized: Easing = EaseOut
    val EmphasizedDecelerate: Easing = EaseOut
    /** Exits only. */
    val EmphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    @Composable
    @ReadOnlyComposable
    fun <T> tween(duration: Int = BASE, easing: Easing = EaseOut): FiniteAnimationSpec<T> =
        if (LocalReducedMotion.current) snap() else androidx.compose.animation.core.tween(duration, easing = easing)

    @Composable
    @ReadOnlyComposable
    fun <T> spring(
        dampingRatio: Float = Spring.DampingRatioNoBouncy,
        stiffness: Float = Spring.StiffnessMediumLow,
    ): FiniteAnimationSpec<T> = if (LocalReducedMotion.current) snap() else androidx.compose.animation.core.spring(dampingRatio, stiffness)

    /** Non-composable variants for use inside `Animatable.animateTo` calls. */
    fun <T> tweenSpec(reduced: Boolean, duration: Int = BASE, easing: Easing = EaseOut): FiniteAnimationSpec<T> =
        if (reduced) snap() else androidx.compose.animation.core.tween(duration, easing = easing)

    fun <T> springSpec(reduced: Boolean, dampingRatio: Float = Spring.DampingRatioNoBouncy, stiffness: Float = Spring.StiffnessMediumLow): FiniteAnimationSpec<T> =
        if (reduced) snap() else androidx.compose.animation.core.spring(dampingRatio, stiffness)
}

/** True when the system animator scale is 0 (Settings ▸ Accessibility ▸ Remove animations). */
val LocalReducedMotion = compositionLocalOf { false }

// Brand fonts: Bricolage Grotesque for display, Geist for everything else. Both are variable fonts;
// each weight pins the wght axis. Member names are historical (no Syne/Hanken/Space Mono are bundled).
@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, vararg weights: Int) = FontFamily(
    weights.map { w ->
        Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    },
)

@OptIn(ExperimentalTextApi::class)
object RvFonts {
    /** Bricolage Grotesque at normal width (200–800). Prefer [Narrow] for display. */
    val Syne = variable(R.font.bricolage, 400, 500, 600, 700, 800)
    /** Geist (100–900): all text. */
    val Hanken = variable(R.font.geist, 300, 400, 500, 600, 700, 800, 900)
    val Geist = Hanken
    /** Numbers: Geist with tabular figures. Codes and IDs use [GeistMono]. */
    val SpaceMono = Hanken
    /** Geist Mono (100–900): codes, IDs and countdowns only ([RvType.code], [RvType.codeS]). */
    val GeistMono = variable(R.font.geist_mono, 400, 500, 600)
    /** Display face: Bricolage Grotesque at width 75, ExtraBold. Display text is uppercase. */
    val Narrow = FontFamily(
        listOf(800, 700).map { w ->
            Font(
                R.font.bricolage, FontWeight(w),
                variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.width(75f), FontVariation.Setting("opsz", 96f)),
            )
        },
    )
}

private const val TNUM = "tnum"

/**
 * The 2b type scale (48, 34, 26, 18, 16, 14, 12; plus sign-off 40 and ticket 40/30). Display styles are narrow Bricolage
 * ExtraBold and are written in UPPERCASE by the caller (`text.uppercase()`); everything else is
 * Geist in sentence case. Every number uses tabular figures ([mono], [monoS], [price]).
 *
 * Legacy members are aliases snapped to the nearest scale size.
 */
object RvType {
    // ---- the scale ----
    /** Display XL 48/1.0 (2b, Title case): party title on detail, big moments. */
    val displayXL = TextStyle(fontFamily = RvFonts.Narrow, fontWeight = FontWeight.ExtraBold, fontSize = 48.sp, lineHeight = 48.sp, letterSpacing = (-0.025).em)
    /** Display L 34/1.05 (2b, Title case): tab root titles, card hero titles. */
    val displayL = TextStyle(fontFamily = RvFonts.Narrow, fontWeight = FontWeight.ExtraBold, fontSize = 34.sp, lineHeight = 35.7.sp, letterSpacing = (-0.025).em)
    /** Display M 26/1.1 (2b, Title case): card headlines, empty-state titles. */
    val displayM = TextStyle(fontFamily = RvFonts.Narrow, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 28.6.sp, letterSpacing = (-0.02).em)
    /** Display Sign-off 40/1.02: the sign-off headline only. */
    val displaySignOff = TextStyle(fontFamily = RvFonts.Narrow, fontWeight = FontWeight.ExtraBold, fontSize = 40.sp, lineHeight = 40.8.sp, letterSpacing = (-0.025).em)
    /** Door ticket title 40/1.05, uppercase applied by the caller. Pinned to the 2a Display L so the pass does not change. */
    val ticketTitle = TextStyle(fontFamily = RvFonts.Narrow, fontWeight = FontWeight.ExtraBold, fontSize = 40.sp, lineHeight = 42.sp, letterSpacing = (-0.025).em)
    /** Door ticket "Admits 3" line 30/1.05, uppercase by the caller. Pinned to the 2a Display M. */
    /** Pass ticket card title: unchanged from before 2b (30/31.5, -0.02em). */
    val ticketCardTitle get() = ticketAdmits
    val ticketAdmits = TextStyle(fontFamily = RvFonts.Narrow, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 31.5.sp, letterSpacing = (-0.02).em)
    /** Title 18/1.3 Geist 600: section heads, sheet and dialog titles, pushed top bar title. */
    val title = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 23.4.sp)
    /** Body 16/1.5 Geist 400: rows, body copy. */
    val body = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp)
    /** Label 14/1.4 Geist 500: chips, metadata, secondary lines. */
    val label = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 19.6.sp)
    /** Caption 12/1.35 Geist 400: nav labels, helper text, "from", "40 left". */
    val caption = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.2.sp)
    /** Numbers (label size): Geist with tabular figures. Codes and IDs use [code]. */
    val mono = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 19.6.sp, fontFeatureSettings = TNUM)
    /** Numbers (caption size). */
    val monoS = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.2.sp, fontFeatureSettings = TNUM)
    /** Geist Mono (label size): codes, IDs and countdowns only, e.g. a pass ID or "Chat opens in 1:02:03". */
    val code = TextStyle(fontFamily = RvFonts.GeistMono, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 19.6.sp)
    /** Geist Mono (caption size). */
    val codeS = TextStyle(fontFamily = RvFonts.GeistMono, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.2.sp)

    // ---- weight variants (same sizes) ----
    /** Body 600: buttons, row titles, "Playing this weekend". */
    val bodyStrong = body.copy(fontWeight = FontWeight.SemiBold)
    /** Label 600: selected chips, product names, tier names. */
    val labelStrong = label.copy(fontWeight = FontWeight.SemiBold)
    /** Label 400: secondary paragraphs. */
    val labelRegular = label.copy(fontWeight = FontWeight.Normal)
    /** Caption 600: date pills, nav label (active). */
    val captionStrong = caption.copy(fontWeight = FontWeight.SemiBold)
    val monoCaption = monoS

    // ---- legacy aliases, snapped to the scale ----
    /** = [title] (was 20sp Bricolage). */
    val displayS = title
    /** = [title] (was 22sp). */
    val titleL = title
    /** = [title] (was 17sp). */
    val titleM = title
    /** = [bodyStrong] (was 15sp 600). */
    val titleS = bodyStrong
    /** = [labelRegular] (was 13sp). */
    val bodyS = labelRegular
    /** = Body 600, 16sp, tight line for 52dp buttons. */
    val button = bodyStrong.copy(lineHeight = 20.sp)
    /** Eyebrow (2b): Geist 600, 12sp, +18% letter spacing. Caller writes the text in uppercase. */
    val eyebrow = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.2.sp, letterSpacing = 0.18.em)
    /** = Body 600 with tabular figures. */
    val price = bodyStrong.copy(fontFeatureSettings = TNUM)
    /** = [displayL]. Screen title at the top of a tab, uppercase. */
    val screenTitle = displayL
    /** = [displayM] with tabular figures (was 30sp). */
    val readoutL = displayM.copy(fontFeatureSettings = TNUM)
    /** = [title] with tabular figures (was 22sp). */
    val readoutM = title.copy(fontFeatureSettings = TNUM)

    /** Accent word inside a display title (span style; size comes from the parent). */
    val accent = TextStyle(fontFamily = RvFonts.Narrow, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.01).em)
}

/**
 * Typography helpers. Every requested size SNAPS to the nearest scale size, so ad-hoc sizes can no
 * longer leave the scale:
 * - [display]: 26 / 34 / 40 / 48 (Display M / L / Sign-off / XL)
 * - [body], [mono], [system] text: 12 / 14 / 16 / 18 (Caption / Label / Body / Title)
 * New code should use [RvType] directly.
 */
object RvFont {
    private val displaySizes = listOf(26f, 34f, 40f, 48f)
    private val textSizes = listOf(12f, 14f, 16f, 18f)
    private fun nearest(v: Float, steps: List<Float>) = steps.minBy { kotlin.math.abs(it - v) }

    fun displayStyle(size: Float): TextStyle = when (nearest(size, displaySizes)) {
        26f -> RvType.displayM
        34f -> RvType.displayL
        40f -> RvType.displaySignOff
        else -> RvType.displayXL
    }

    fun textStyle(size: Float): TextStyle = when (nearest(size, textSizes)) {
        12f -> RvType.caption
        14f -> RvType.label.copy(fontWeight = FontWeight.Normal)
        16f -> RvType.body
        else -> RvType.title.copy(fontWeight = FontWeight.Normal)
    }

    /** Display style snapped to 26/34/40/48. */
    fun display(size: TextUnit) = displayStyle(size.value)

    /** Geist text snapped to 12/14/16/18, regular weight. */
    fun body(size: TextUnit) = textStyle(size.value).copy(fontWeight = FontWeight.Normal)

    /** Geist with tabular figures snapped to 12/14/16/18. */
    fun mono(size: TextUnit, weight: FontWeight = FontWeight.Bold) =
        textStyle(size.value).copy(fontWeight = if (weight >= FontWeight.Bold) FontWeight.SemiBold else FontWeight.Medium, fontFeatureSettings = TNUM)

    /**
     * SwiftUI `.system(size:weight:)` mapped onto the scale: ExtraBold/Black at 20sp+ → Display
     * (snapped 26/34/40/48); everything else → Geist snapped 12/14/16/18 at [weight] (tabular when [mono]).
     */
    fun system(size: Int, weight: FontWeight = FontWeight.Normal, mono: Boolean = false): TextStyle = when {
        !mono && weight >= FontWeight.ExtraBold && size >= 20 -> displayStyle(size.toFloat())
        mono -> textStyle(size.toFloat()).copy(fontWeight = if (weight >= FontWeight.SemiBold) FontWeight.SemiBold else FontWeight.Medium, fontFeatureSettings = TNUM)
        else -> textStyle(size.toFloat()).copy(fontWeight = weight)
    }
}

private val MaterialType = run {
    // Material components snap to the same scale.
    Typography(
        displayLarge = RvType.displayXL, displayMedium = RvType.displayL, displaySmall = RvType.displayM,
        headlineLarge = RvType.displayM, headlineMedium = RvType.title, headlineSmall = RvType.title,
        titleLarge = RvType.title, titleMedium = RvType.bodyStrong, titleSmall = RvType.labelStrong,
        bodyLarge = RvType.body, bodyMedium = RvType.labelRegular, bodySmall = RvType.caption,
        labelLarge = RvType.labelStrong, labelMedium = RvType.label, labelSmall = RvType.caption,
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
                primary = Rv.ButtonRed,
                onPrimary = Rv.OnRed,
                background = Rv.Background,
                onBackground = Rv.Text,
                surface = Rv.Surface0,
                onSurface = Rv.Text,
                surfaceContainerLowest = Rv.Background,
                surfaceContainerLow = Rv.Surface0,
                surfaceContainer = Rv.Surface,
                surfaceContainerHigh = Rv.Surface2,
                surfaceContainerHighest = Rv.Surface2,
                onSurfaceVariant = Rv.TextMuted,
                secondaryContainer = Rv.Surface2,
                onSecondaryContainer = Rv.Text,
                outline = Rv.TextDim,
                outlineVariant = Rv.Hairline,
                error = Rv.RedText,
                onError = Rv.Ink,
                scrim = Color.Black,
            ),
            typography = MaterialType,
            content = content,
        )
    }
}
