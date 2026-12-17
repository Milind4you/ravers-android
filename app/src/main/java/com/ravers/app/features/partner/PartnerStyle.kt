package com.ravers.app.features.partner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvOutlinedPill
import com.ravers.app.core.components.pressable
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

/** Partner tab look (direction 2b): outlined cards, hairline rings, no glow or streaks. */
internal object PartnerLook {
    /** Card name on the swipe deck: Display M, shown as typed (Title case, no uppercase). */
    val name = RvType.displayM
}

/**
 * Profile nudge row: icon, message, and a trailing action with a chevron.
 * Outlined like a 2b card (black, Hairline 12 ring, radius 24), 64dp+ tall.
 */
@Composable
internal fun GlassNudge(message: String, symbol: String, actionTitle: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .heightIn(min = 64.dp)
            .semantics(mergeDescendants = true) {}
            .pressable(onClickLabel = actionTitle, focusShape = RvRadius.shapeCard, onClick = onAction)
            .clip(RvRadius.shapeCard)
            .background(Rv.Background)
            .border(1.dp, Rv.Hairline12, RvRadius.shapeCard)
            .padding(horizontal = RvSpace.cardInner, vertical = RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Icon(RvIcons.of(symbol), null, tint = Rv.TextMuted, modifier = Modifier.size(20.dp))
        Text(message, style = RvType.labelRegular, color = Rv.Text, modifier = Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            Text(actionTitle, style = RvType.labelStrong, color = Rv.Text)
            Icon(RvIcons.ChevronRight, null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
        }
    }
}

/** Small pill over the profile photo (distance, sample). Black 60%, Caption, sentence case. */
@Composable
internal fun OutlineTag(text: String, modifier: Modifier = Modifier, leadingSymbol: String? = null) {
    Row(
        modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(Rv.Background.copy(alpha = 0.6f))
            .padding(horizontal = RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
    ) {
        leadingSymbol?.let { Icon(RvIcons.of(it), null, tint = Rv.Text, modifier = Modifier.size(14.dp)) }
        Text(text, style = RvType.caption, color = Rv.Text, maxLines = 1)
    }
}

/** Top-bar action: people icon and match count, as a 2b outlined pill (48 touch). */
@Composable
internal fun CrewPill(count: Int, onClick: () -> Unit) {
    RvOutlinedPill(
        text = "$count",
        onClick = onClick,
        leading = RvIcons.of("person.2.fill"),
        contentDescription = "View matches, $count",
    )
}

/**
 * Card edge peeking under the deck: an outlined card (black, Hairline 12 ring, radius 24), so the
 * stack reads as rings below the top card.
 */
@Composable
internal fun DeckEdge(modifier: Modifier) {
    Box(
        modifier
            .clip(RvRadius.shapeCard)
            .background(Rv.Background)
            .border(1.dp, Rv.Hairline12, RvRadius.shapeCard),
    )
}
