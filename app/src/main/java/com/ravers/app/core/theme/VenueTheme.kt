package com.ravers.app.core.theme

import androidx.compose.ui.graphics.Color

/**
 * Colours of the venue map and its 3D room: zone colours (saved per zone as `#RRGGBB`) and the lit
 * scene behind them. These are illustration and data colours, not UI roles, so they live here and
 * not in [Rv]. The UI around the map still uses [Rv] only.
 */
object RvVenue {
    // Zone colours. The built-in room uses Pit (Rv.Red), Floor and Deck; the editor offers the rest.
    val Floor = Color(0xFF5CE1E6)
    val Deck = Color(0xFFFFC34D)
    val Violet = Color(0xFFA78BFA)
    val Green = Color(0xFF4ADE80)
    val Pink = Color(0xFFF472B6)

    // The 3D room.
    val ScreenTop = Color(0xFFFF2D55)
    val ScreenBottom = Color(0xFF3A0610)
    val BackdropTop = Color(0xFF1A0408)
    val BackdropBottom = Color(0xFF07070A)
    val StageTop = Color(0xFF1B1B22)
    val StageTopFar = Color(0xFF101015)
    val StageFront = Color(0xFF17171C)
    val StageFrontBottom = Color(0xFF060608)
    val ScreenGlow = Color(0xFFFFD1D8)
    val Truss = Color(0xFFB9B4C2)
    val BeamAlt = Color(0xFFFF8FA3)
    val ZoneTop = Color(0xFF15151B)
    val ZoneTopFar = Color(0xFF0E0E13)
    val CrowdCool = Color(0xFF4A57C9)
    val CrowdWarm = Color(0xFFFF5A6E)
}
