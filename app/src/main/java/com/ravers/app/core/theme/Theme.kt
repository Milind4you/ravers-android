package com.ravers.app.core.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

// The "Chrome Noir" palette — one source of truth for brand colors (Color+Theme.swift).
object Rv {
    /** App background — near-black. */
    val Background = Color(0.024f, 0.024f, 0.027f)
    /** Slightly lifted surface (cards, fields). */
    val Surface = Color(0.071f, 0.075f, 0.090f)
    /** Hairline borders / dividers. */
    val Border = Color.White.copy(alpha = 0.12f)
    /** Primary accent — the signature red. */
    val Red = Color(0.95f, 0.02f, 0.12f)
    /** Deep red used in gradients. */
    val RedDeep = Color(0.65f, 0.02f, 0.05f)
    /** Primary text — warm bone white. */
    val Text = Color(0.96f, 0.949f, 0.918f)
    /** Muted secondary text. */
    val TextMuted = Color(0.769f, 0.741f, 0.675f)
}

// Reusable gradients (Gradients.swift).
object RvGradient {
    /** Full-screen dark background wash with a subtle red bleed. */
    val background: Brush = Brush.linearGradient(
        colors = listOf(Color.Black, Color(0.25f, 0.02f, 0.04f), Color.Black),
        start = Offset.Zero,
        end = Offset.Infinite,
    )

    /** The red gradient used on primary buttons. */
    val redCTA: Brush = Brush.horizontalGradient(listOf(Rv.Red, Rv.RedDeep))
}

// Typography helpers (Font+Theme.swift). System fonts until the brand fonts ship.
object RvFont {
    /** Big display headline (Syne ExtraBold later). */
    fun display(size: TextUnit) = TextStyle(fontSize = size, fontWeight = FontWeight.Black)

    /** Body copy (Hanken Grotesk later). */
    fun body(size: TextUnit) = TextStyle(fontSize = size, fontWeight = FontWeight.Normal)

    /** Mono label / eyebrow / ticket text (Space Mono later). */
    fun mono(size: TextUnit, weight: FontWeight = FontWeight.Bold) =
        TextStyle(fontSize = size, fontWeight = weight, fontFamily = FontFamily.Monospace)

    /** Equivalent of SwiftUI's `.system(size:weight:)`. */
    fun system(size: Int, weight: FontWeight = FontWeight.Normal, mono: Boolean = false) =
        TextStyle(
            fontSize = size.sp,
            fontWeight = weight,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        )
}

@Composable
fun RaversTheme(content: @Composable () -> Unit) {
    // The app is dark-only, like the iOS build.
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Rv.Red,
            onPrimary = Color.White,
            background = Rv.Background,
            onBackground = Rv.Text,
            surface = Rv.Surface,
            onSurface = Rv.Text,
            onSurfaceVariant = Rv.TextMuted,
            outline = Rv.Border,
            error = Rv.Red,
        ),
        content = content,
    )
}
