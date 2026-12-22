package com.ravers.app.features.party

import com.ravers.app.core.model.place
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.pressable
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.ravers.app.core.components.RvPartyCard
import com.ravers.app.core.components.RvSegmented
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.Event
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.withPassGst
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

// ───────────────────────── Genre chips ─────────────────────────

/**
 * Genre filter chip: a dark pill with a hairline ring; selected, a deep red fill with a red ring and
 * white text. 36 tall in a 48 touch target.
 */
@Composable
fun GenreChip(genre: String, selected: Boolean, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Box(
        Modifier
            .heightIn(min = RvSpace.touch)
            .semantics { this.selected = selected }
            .pressable(role = Role.RadioButton, pressedScale = 0.96f, focusShape = CircleShape) {
                haptics.tick()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            genre,
            style = if (selected) RvType.labelStrong else RvType.label,
            color = Rv.Text,
            maxLines = 1,
            modifier = Modifier
                .height(36.dp)
                .clip(CircleShape)
                .background(if (selected) Rv.Red.copy(alpha = 0.22f) else Rv.Surface1)
                .border(1.dp, if (selected) Rv.Red.copy(alpha = 0.85f) else Rv.Hairline14, CircleShape)
                .wrapContentHeight(Alignment.CenterVertically)
                .padding(horizontal = 16.dp),
        )
    }
}

// ───────────────────────── When filter ─────────────────────────

/** Quick date filter on the Party feed. */
enum class PartyWhen(val label: String) {
    TODAY("Today"),
    TOMORROW("Tomorrow"),
    WEEKEND("This weekend"),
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

/**
 * Today / Tomorrow / This weekend as a segmented control. Tapping a segment filters the list;
 * tapping the selected one again clears the filter (nothing selected = any date).
 */
@Composable
fun WhenSegmented(selected: PartyWhen?, onSelect: (PartyWhen?) -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    RvSegmented(
        options = PartyWhen.entries.map { it.label },
        selectedIndex = selected?.ordinal ?: -1,
        onSelect = { i ->
            // The control ticks on a new segment; clearing the selected one ticks here.
            if (i == selected?.ordinal) haptics.tick()
            val w = PartyWhen.entries[i]
            onSelect(if (selected == w) null else w)
        },
        modifier = modifier,
    )
}

// ───────────────────────── Party card ─────────────────────────

/**
 * Full-width poster card for the feed: 196 image (radius 24, hairline ring) with the date pill and
 * save button, then the Display M title in Title case, venue, "genres · DJs" and "from ₹1,061", GST
 * included (or "Hosted by you").
 * [showCity] adds the city to the venue line when the feed is not filtered to one city.
 */
@Composable
fun PartyRowCard(
    event: Event,
    isSaved: Boolean,
    onSave: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showCity: Boolean = true,
) {
    // One genre and the first two names ("Techno · NULLPOINT, Kaal"), so the line ends on a whole name
    // instead of an ellipsis; the full lineup is on the detail page.
    val artists = event.lineup.map { it.artist.trim() }.filter { it.isNotEmpty() }.distinct()
    val details = listOf(event.genres.firstOrNull { it.isNotBlank() }.orEmpty(), artists.take(2).joinToString(" · "))
        .filter { it.isNotBlank() }
        .joinToString(" · ")
        .ifBlank { null }
    val hasPrice = event.fromPrice > 0
    RvPartyCard(
        title = Fmt.displayName(event.name),
        venue = if (showCity) event.place(" · ") else event.venue,
        dateLabel = Fmt.partyDate(event.scheduledDate),
        imageName = event.imageName,
        modifier = modifier,
        details = details,
        fromPrice = if (hasPrice) withPassGst(event.fromPrice) else null,
        priceLabel = if (hasPrice) null else "Hosted by you",
        isSaved = isSaved,
        onToggleSave = onSave,
        sharedElementKey = "event-image-${event.id}",
        onClick = onClick,
    )
}
