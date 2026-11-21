package com.ravers.app.features.partner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.pressable
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFonts
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/** Partner tab look: thin wide-tracked display type, dark glass, and red light streaks. */
internal object PartnerLook {
    /** "FIND YOUR / CREW": light weight, tracked out (caps always get letterspacing). */
    val hero = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Light, fontSize = 36.sp, lineHeight = 42.sp, letterSpacing = 0.12.em)
    /** Card name: same voice, smaller. */
    val name = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Normal, fontSize = 32.sp, lineHeight = 36.sp, letterSpacing = 0.02.em)
    /** Tracked caps for taglines and the footer note. */
    val tracked = TextStyle(fontFamily = RvFonts.Hanken, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 20.sp, letterSpacing = 0.28.em)

    val glass = Brush.verticalGradient(listOf(Color(0xFF1A191E), Color(0xFF0C0C0F)))
    val glassStroke = Color.White.copy(alpha = 0.12f)
    val glassStrokeBrush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.05f)))
}

/**
 * A curved red light streak: a bright core line with a soft glow, sweeping from [from] to [to]
 * (fractions of the box) and bending through [bend]. Draw-only, so it never recomposes.
 */
@Composable
internal fun LightStreak(modifier: Modifier, from: Offset, bend: Offset, to: Offset, strength: Float = 1f) {
    Canvas(modifier) {
        val p = Path().apply {
            moveTo(size.width * from.x, size.height * from.y)
            quadraticTo(size.width * bend.x, size.height * bend.y, size.width * to.x, size.height * to.y)
        }
        val line = Brush.linearGradient(
            listOf(Color.Transparent, Rv.Red.copy(alpha = 0.9f * strength), Color(0xFFFF6B78).copy(alpha = strength), Rv.Red.copy(alpha = 0.6f * strength), Color.Transparent),
            start = Offset(size.width * from.x, size.height * from.y),
            end = Offset(size.width * to.x, size.height * to.y),
        )
        // Glow passes, widest and faintest first.
        listOf(28.dp to 0.06f, 14.dp to 0.12f, 6.dp to 0.25f).forEach { (w, a) ->
            drawPath(p, line, alpha = a, style = Stroke(width = w.toPx()))
        }
        drawPath(p, line, style = Stroke(width = 1.6.dp.toPx()))
    }
}

/** Glass pill nudge: icon, message, and a trailing "Update ↗" action. */
@Composable
internal fun GlassNudge(message: String, symbol: String, actionTitle: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .heightIn(min = 64.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(22.dp))
            .background(PartnerLook.glass)
            .border(1.dp, PartnerLook.glassStrokeBrush, androidx.compose.foundation.shape.RoundedCornerShape(22.dp))
            .semantics(mergeDescendants = true) {}
            .pressable(onClickLabel = actionTitle, onClick = onAction)
            .padding(horizontal = RvSpace.l, vertical = RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Icon(RvIcons.of(symbol), null, tint = Rv.Text, modifier = Modifier.size(22.dp))
        Text(message, style = RvType.bodyS.copy(fontSize = 14.sp, lineHeight = 19.sp), color = Rv.Text, modifier = Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(actionTitle, style = RvType.label.copy(fontSize = 14.sp), color = Rv.Text)
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = Rv.Text, modifier = Modifier.size(14.dp).rotate(-45f))
        }
    }
}

/** Outlined capsule tag used on the profile card (distance, genres). */
@Composable
internal fun OutlineTag(text: String, modifier: Modifier = Modifier, leadingSymbol: String? = null) {
    Row(
        modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.35f))
            .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leadingSymbol?.let { Icon(RvIcons.of(it), null, tint = Rv.Text, modifier = Modifier.size(14.dp)) }
        Text(text.uppercase(), style = RvType.label.copy(fontSize = 13.sp, letterSpacing = 0.06.em), color = Rv.Text, maxLines = 1)
    }
}

/** Header pill: crew icon and match count. */
@Composable
internal fun CrewPill(count: Int, onClick: () -> Unit) {
    Row(
        Modifier
            .heightIn(min = RvSpace.touch)
            .clip(CircleShape)
            .background(PartnerLook.glass)
            .border(1.dp, PartnerLook.glassStroke, CircleShape)
            .semantics(mergeDescendants = true) { contentDescription = "View matches, $count" }
            .pressable(onClickLabel = "View matches", onClick = onClick)
            .padding(horizontal = RvSpace.l),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RvIcons.of("person.2.fill"), null, tint = Rv.Text, modifier = Modifier.size(20.dp))
        Text("$count", style = RvType.price, color = Rv.Text)
    }
}

/** Empty box kept tiny so callers can stack a glass "deck edge" under the card. */
@Composable
internal fun DeckEdge(modifier: Modifier) {
    Box(
        modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(28.dp))
            .background(Color(0xFF0E0E11))
            .border(1.dp, PartnerLook.glassStroke, androidx.compose.foundation.shape.RoundedCornerShape(28.dp)),
    )
}
