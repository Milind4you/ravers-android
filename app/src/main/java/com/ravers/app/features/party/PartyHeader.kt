package com.ravers.app.features.party

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxWidth as fillW
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/**
 * A feature card in the Party tab's deck: a photo fading in from the right behind a red eyebrow, the
 * headline, one [line] of detail, and a red ringed arrow. Tapping it runs [onClick].
 */
@Composable
internal fun FeatureCard(feature: DeckFeature, modifier: Modifier = Modifier, line: String = feature.line, onClick: (() -> Unit)? = null) {
    val shape = RvRadius.shapeCard
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Rv.Surface1)
            .then(if (onClick != null) Modifier.pressable(onClickLabel = feature.action, pressedScale = 0.985f, focusShape = shape, onClick = onClick) else Modifier)
            .clearAndSetSemantics {
                contentDescription = "${feature.eyebrow}. ${feature.headline.removeSuffix(".")}. ${line.replace(" · ", ", ")}."
                if (onClick != null) role = Role.Button
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // The photo fills the right 60%, faded into the card on its left edge.
        Box(Modifier.matchParentSize()) {
            // Decoded off the main thread at the size it is drawn, so the deck slides without a stall.
            AsyncImage(
                feature.photo,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillW(0.62f),
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        0f to Rv.Surface1,
                        0.42f to Rv.Surface1,
                        0.75f to Rv.Surface1.copy(alpha = 0.55f),
                        1f to Rv.Surface1.copy(alpha = 0.15f),
                    ),
                ),
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(RvSpace.cardHero),
            verticalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            Text(feature.eyebrow.uppercase(), style = RvType.eyebrow, color = Rv.RedText, maxLines = 1)
            Text(feature.headline, style = RvType.displayM, color = Rv.Text, maxLines = 2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    line,
                    style = RvType.label,
                    color = Rv.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = RvSpace.m),
                )
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Rv.Background.copy(alpha = 0.5f)).border(1.5.dp, Rv.Red, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Rv.Red, modifier = Modifier.size(20.dp))
                }
            }
        }
        // Hairline ring drawn over the photo so its edge stays crisp.
        Box(Modifier.matchParentSize().border(1.dp, Rv.Hairline12, shape))
    }
}

/**
 * Today / Tomorrow / This weekend as underline tabs: an icon and label each, the selected one in
 * full white over a 3dp red bar, the rest muted over a hairline. Tapping the selected tab again clears
 * the filter (nothing selected = any date).
 */
@Composable
internal fun WhenTabs(selected: PartyWhen?, onSelect: (PartyWhen?) -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    Row(modifier.fillMaxWidth()) {
        PartyWhen.entries.forEach { w ->
            val on = w == selected
            val icon: ImageVector = when (w) {
                PartyWhen.TODAY -> Icons.Outlined.CalendarMonth
                PartyWhen.TOMORROW -> Icons.Outlined.Schedule
                PartyWhen.WEEKEND -> Icons.Outlined.DateRange
            }
            Column(
                Modifier
                    .weight(1f)
                    .pressable(role = Role.Tab, pressedScale = 0.97f, focusShape = RvRadius.shapeThumb) {
                        haptics.tick()
                        onSelect(if (on) null else w)
                    }
                    .clearAndSetSemantics {
                        contentDescription = w.label
                        role = Role.Tab
                        this.selected = on
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier.heightIn(min = 44.dp).padding(horizontal = RvSpace.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(icon, null, tint = if (on) Rv.Text else Rv.TextMuted, modifier = Modifier.size(18.dp))
                    Text(
                        w.label,
                        style = if (on) RvType.labelStrong else RvType.label,
                        color = if (on) Rv.Text else Rv.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(if (on) 3.dp else 1.dp)
                        .clip(RvRadius.shapePill)
                        .background(if (on) Rv.Red else Rv.Hairline12),
                )
            }
        }
    }
}
