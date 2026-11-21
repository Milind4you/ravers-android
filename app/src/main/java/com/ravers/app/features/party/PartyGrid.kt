package com.ravers.app.features.party

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.EventFallbackBrush
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.components.rvSharedElement
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.DlType
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

/** Dark glass used by the Party screen's chips, tiles and cards. */
private val GlassFill = Brush.verticalGradient(listOf(Color(0xFF1C1B20), Color(0xFF0E0E11)))
private val GlassStroke = Color.White.copy(alpha = 0.10f)
private val RedGlow = Rv.Red.copy(alpha = 0.55f)

// ───────────────────────── Hero header ─────────────────────────

/** Logo, city picker, and the big "PARTIES / FIND · BOOK · RAVE" title over a dimmed crowd photo. */
@Composable
fun PartyHero(modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit) {
    Box(modifier.fillMaxWidth().height(232.dp)) {
        RvImage("party-2", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        // Black on the left for the title, fading into the photo on the right; black at the bottom into the chips.
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black, 0.38f to Color.Black.copy(alpha = 0.85f), 1f to Color.Black.copy(alpha = 0.15f))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Rv.Background)))
        Column(Modifier.fillMaxSize().padding(horizontal = RvSpace.gutter, vertical = RvSpace.m)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // The original RAVERS.IN wordmark (square PNG, cropped to the lettering band).
                RvImage("subscription-logo", Modifier.width(132.dp).height(36.dp), contentScale = ContentScale.Crop, contentDescription = "RAVERS.IN")
                Spacer(Modifier.weight(1f))
                trailing()
            }
            Spacer(Modifier.weight(1f))
            Text(
                "PARTIES",
                style = RvType.displayXL.copy(fontSize = 54.sp, lineHeight = 54.sp, fontStyle = FontStyle.Italic,
                    brush = Brush.verticalGradient(listOf(Color.White, Color(0xFFC9C6C0)))),
                modifier = Modifier.semantics { heading() },
            )
            Text(
                "FIND  •  BOOK  •  RAVE",
                style = RvType.label.copy(letterSpacing = 0.32.em, fontSize = 13.sp),
                color = Rv.TextMuted,
                modifier = Modifier.padding(top = RvSpace.xs, bottom = RvSpace.s),
            )
        }
    }
}

// ───────────────────────── Genre chips ─────────────────────────

private fun genreIcon(genre: String): ImageVector = when (genre) {
    PartyViewModel.ALL -> Icons.Filled.GraphicEq
    "Techno" -> Icons.Outlined.Headphones
    "Melodic Techno" -> Icons.Outlined.Layers
    "House" -> Icons.Outlined.Home
    "Drum & Bass" -> Icons.Outlined.GridView
    "Minimal" -> Icons.Outlined.CropSquare
    else -> Icons.Outlined.AllInclusive
}

/** Genre pill with its icon; the selected one is a glowing red gradient. */
@Composable
fun GenreChip(genre: String, selected: Boolean, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    val tint by animateColorAsState(if (selected) Color.White else Rv.Text, RvMotion.tween(RvMotion.FAST), label = "genreTint")
    Row(
        Modifier
            .then(if (selected) Modifier.shadow(14.dp, CircleShape, ambientColor = RedGlow, spotColor = RedGlow) else Modifier)
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(if (selected) Brush.verticalGradient(listOf(Color(0xFFFF2A3D), Rv.RedDeep)) else GlassFill)
            .border(1.dp, if (selected) Color(0xFFFF5A68) else GlassStroke, CircleShape)
            .semantics { this.selected = selected }
            .pressable(role = Role.Checkbox, pressedScale = 0.95f) { haptics.tick(); onClick() }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(genreIcon(genre), null, tint = tint, modifier = Modifier.size(18.dp))
        Text(genre, style = RvType.label.copy(fontSize = 14.sp), color = tint, maxLines = 1)
    }
}

// ───────────────────────── When filter ─────────────────────────

/** Quick date filter under the DJ circles. */
enum class PartyWhen(val label: String, val lines: List<String>, val icon: ImageVector) {
    TODAY("Today", listOf("TODAY"), Icons.Outlined.Today),
    TOMORROW("Tomorrow", listOf("TOMORROW"), Icons.Outlined.CalendarMonth),
    WEEKEND("This weekend", listOf("THIS", "WEEKEND"), Icons.Outlined.Bolt),
}

/** Days [this] covers, in the phone's zone. The weekend is Fri–Sun; from Friday on it starts today. */
fun PartyWhen.days(today: LocalDate = LocalDate.now()): ClosedRange<LocalDate> = when (this) {
    PartyWhen.TODAY -> today..today
    PartyWhen.TOMORROW -> today.plusDays(1)..today.plusDays(1)
    PartyWhen.WEEKEND -> {
        val dow = today.dayOfWeek.value // Mon = 1 … Sun = 7
        val friday = if (dow >= DayOfWeek.FRIDAY.value) today else today.plusDays((DayOfWeek.FRIDAY.value - dow).toLong())
        val sunday = today.plusDays((DayOfWeek.SUNDAY.value - dow).toLong())
        friday..sunday
    }
}

/** Day the party's doors open, in the phone's zone. */
val Event.doorsDay: LocalDate
    get() = java.time.Instant.ofEpochMilli(scheduledDate.toEpochMilliseconds()).atZone(ZoneId.systemDefault()).toLocalDate()

fun Event.isOn(w: PartyWhen, today: LocalDate = LocalDate.now()): Boolean = doorsDay in w.days(today)

/** Three glass tiles. Tapping one filters the list; tapping it again clears it. */
@Composable
fun WhenTiles(selected: PartyWhen?, onSelect: (PartyWhen?) -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    Row(
        modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.s),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PartyWhen.entries.forEach { w ->
            WhenTile(w, selected == w, Modifier.weight(1f)) {
                haptics.tick()
                onSelect(if (selected == w) null else w)
            }
        }
    }
}

@Composable
private fun WhenTile(w: PartyWhen, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RvRadius.shapeM
    val ink by animateColorAsState(if (selected) Rv.RedText else Rv.Text, RvMotion.tween(RvMotion.FAST), label = "whenInk")
    Column(
        modifier
            .then(if (selected) Modifier.shadow(16.dp, shape, ambientColor = RedGlow, spotColor = RedGlow) else Modifier)
            .height(76.dp)
            .clip(shape)
            .background(GlassFill)
            .then(if (selected) Modifier.background(Brush.radialGradient(listOf(Rv.Red.copy(alpha = 0.35f), Color.Transparent))) else Modifier)
            .border(1.dp, if (selected) Rv.Red.copy(alpha = 0.8f) else GlassStroke, shape)
            .semantics { this.selected = selected }
            .pressable(role = Role.Checkbox, onClickLabel = "Show parties ${w.label.lowercase()}", pressedScale = 0.95f, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(w.icon, null, tint = if (selected) Rv.Red else Rv.Text, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(6.dp))
        Text(
            w.lines.joinToString("\n"),
            style = DlType.s.copy(
                fontSize = if (w.lines.size > 1) 15.sp else 17.sp,
                lineHeight = if (w.lines.size > 1) 15.sp else 17.sp,
                textAlign = TextAlign.Center,
            ),
            color = ink,
            maxLines = 2,
        )
    }
}

// ───────────────────────── Party card ─────────────────────────

/** Full-width party card: poster on the left fading into the details, red "Starts at" pill. */
@Composable
fun PartyRowCard(event: Event, isSaved: Boolean, onSave: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RvRadius.shapeL
    Box(
        modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(shape)
            .background(GlassFill)
            .border(1.dp, Brush.linearGradient(listOf(GlassStroke, Rv.Red.copy(alpha = 0.35f))), shape),
    ) {
        // Poster, left 46%, fading into the card.
        Box(Modifier.fillMaxHeight().fillMaxWidth(0.46f)) {
            RvImage(
                event.imageName,
                Modifier.fillMaxSize().rvSharedElement("event-image-${event.id}", shape),
                fallback = { Box(it.background(EventFallbackBrush)) },
            )
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0.6f to Color.Transparent, 1f to Color(0xFF111114))))
        }
        // Thin red diagonal accent in the bottom-right corner.
        Canvas(Modifier.fillMaxSize()) {
            drawLine(
                Brush.linearGradient(listOf(Color.Transparent, Rv.Red.copy(alpha = 0.7f))),
                start = Offset(size.width * 0.88f, size.height),
                end = Offset(size.width, size.height * 0.45f),
                strokeWidth = 1.5.dp.toPx(),
            )
        }
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxWidth(0.54f)
                .padding(start = RvSpace.xs, end = RvSpace.m, top = RvSpace.m, bottom = RvSpace.m),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "${Fmt.dateBadge(event.scheduledDate)}  •  ${event.city.uppercase()}",
                style = RvType.monoS.copy(fontSize = 11.sp, letterSpacing = 0.04.em),
                color = Rv.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 30.dp),
            )
            Text(
                event.name.uppercase(),
                style = RvType.displayM.copy(fontSize = 22.sp, lineHeight = 23.sp),
                color = Rv.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(RvIcons.of("mappin"), null, tint = Rv.TextDim, modifier = Modifier.size(14.dp))
                Text(event.venue, style = RvType.bodyS, color = Rv.TextMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(
                Modifier
                    .padding(top = 2.dp)
                    .shadow(10.dp, CircleShape, ambientColor = RedGlow, spotColor = RedGlow)
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(Color(0xFFFF2A3D), Rv.RedDeep)))
                    .border(1.dp, Color(0xFFFF5A68).copy(alpha = 0.6f), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (event.fromPrice > 0) "Starts at ₹${"%,d".format(event.fromPrice)}" else "Hosted by you",
                    style = RvType.titleS,
                    color = Color.White,
                    maxLines = 1,
                )
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
        CircleIconButton(
            symbol = if (isSaved) "bookmark.fill" else "bookmark",
            modifier = Modifier.align(Alignment.TopEnd).padding(RvSpace.xs),
            size = 36.dp,
            iconSize = 16.dp,
            tint = if (isSaved) Rv.Red else Rv.Text,
            background = Color.Black.copy(alpha = 0.35f),
            contentDescription = if (isSaved) "Remove ${event.name} from saved" else "Save ${event.name}",
            onClick = onSave,
        )
    }
}
