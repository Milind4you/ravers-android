package com.ravers.app.features.party

import com.ravers.app.core.model.place
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.ravers.app.core.components.RvPartyCard
import com.ravers.app.core.components.RvSegmented
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.Event
import com.ravers.app.core.util.Fmt
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

// ───────────────────────── Genre chips ─────────────────────────

/** Genre filter chip: bone fill with ink text when selected, a hairline outline otherwise. Never red, no icon. */
@Composable
fun GenreChip(genre: String, selected: Boolean, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    SelectChip(genre, selected, role = Role.RadioButton) {
        haptics.tick()
        onClick()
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
            haptics.tick()
            val w = PartyWhen.entries[i]
            onSelect(if (selected == w) null else w)
        },
        modifier = modifier,
    )
}

// ───────────────────────── Party card ─────────────────────────

/**
 * Full-width poster card for the feed: 196 image (radius 24, hairline ring) with the date pill and
 * save button, then the Display M title in Title case, venue, "genres · DJs" and "from ₹899" (or
 * "Hosted by you").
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
    val details = listOf(event.genres.firstOrNull { it.isNotBlank() }.orEmpty(), artists.take(2).joinToString(", "))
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
        fromPrice = if (hasPrice) event.fromPrice else null,
        priceLabel = if (hasPrice) null else "Hosted by you",
        isSaved = isSaved,
        onToggleSave = onSave,
        sharedElementKey = "event-image-${event.id}",
        onClick = onClick,
    )
}
