package com.ravers.app.features.party

import com.ravers.app.core.model.place
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvMonogram
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.trailingFade
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.launch

/** One set on one night: which party, when the set starts, headline or not, and any b2b partner. */
data class DjSet(val event: Event, val time: String, val isHeadline: Boolean, val b2bWith: String?)

/** An artist on the catalog's lineups, with the nights they play (soonest first). */
data class Dj(val name: String, val bio: String?, val sets: List<DjSet>) {
    val id: String get() = name.lowercase()
    val genres: List<String> get() = sets.flatMap { it.event.genres }.distinct()
    val cities: List<String> get() = sets.map { it.event.city }.distinct()
    val headlines: Boolean get() = sets.any { it.isHeadline }
    /** One entry per party (an artist can play twice in a night), in date order. */
    val parties: List<List<DjSet>> get() = sets.groupBy { it.event.id }.values.toList()

    /** "NP" for NULLPOINT, "TK" for Tremor Kaur. */
    val initials: String
        get() {
            val words = name.split(' ').filter { it.isNotBlank() }
            return if (words.size >= 2) "${words[0].first()}${words[1].first()}".uppercase()
            else name.take(2).uppercase()
        }
}

/** Short artist notes for the curated catalog. Artists without one simply show their nights. */
private val DjBios = mapOf(
    "nullpoint" to "Bengaluru warehouse resident. Hypnotic, stripped-back techno that builds for hours.",
    "tremor kaur" to "Peak-time techno with industrial edges. Known for long, relentless sets.",
    "arka" to "Driving, percussive techno. Closes the night, usually back to back.",
    "kaali hertz" to "Rolling drum & bass from Mumbai's basement scene.",
    "subtxt" to "Heavy, minimal bass pressure. Headlines Bassment nights.",
    "mira sol" to "Warm, deep house warm-ups that set the room's pace.",
    "deep kavya" to "Late-night house and garage selector from Delhi.",
)

/**
 * Every artist on the given events' lineups. "ARKA b2b NULLPOINT" counts for both artists.
 * Headliners come first, then by their next set.
 */
fun djsFrom(events: List<Event>): List<Dj> {
    val sets = linkedMapOf<String, MutableList<DjSet>>()
    val names = mutableMapOf<String, String>()
    events.sortedBy { it.scheduledDate }.forEach { event ->
        event.lineup.forEach { slot ->
            val artists = slot.artist.split(Regex("\\s+b2b\\s+", RegexOption.IGNORE_CASE)).map { it.trim() }.filter { it.isNotEmpty() }
            artists.forEach { artist ->
                val key = artist.lowercase()
                names.putIfAbsent(key, artist)
                val partner = artists.filter { it != artist }.joinToString(" & ").ifBlank { null }
                sets.getOrPut(key) { mutableListOf() } += DjSet(event, slot.time, slot.isHeadline, partner)
            }
        }
    }
    return sets.map { (key, list) -> Dj(names.getValue(key), DjBios[key], list) }
        .sortedWith(compareByDescending<Dj> { it.headlines }.thenBy { it.sets.first().event.scheduledDate })
}

// ───────────────────────── DJ rail ─────────────────────────

/**
 * Section head and a rail of 60dp monogram circles under the genre chips. Tapping a circle opens
 * the DJ's profile; "See more" pages the rail forward while there is more to show.
 */
@Composable
fun DjRow(djs: List<Dj>, onOpen: (Dj) -> Unit, modifier: Modifier = Modifier) {
    if (djs.isEmpty()) return
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val reduced = LocalReducedMotion.current
    Column(modifier.fillMaxWidth()) {
        RvSectionHeader(
            "On the lineups",
            Modifier.padding(horizontal = RvSpace.gutter),
            actionLabel = if (state.canScrollForward) "See more" else null,
            onAction = {
                val target = (state.firstVisibleItemIndex + 3).coerceAtMost(djs.lastIndex)
                scope.launch { if (reduced) state.scrollToItem(target) else state.animateScrollToItem(target) }
            },
        )
        LazyRow(
            Modifier.fillMaxWidth().trailingFade(),
            state = state,
            // The section head already leaves about 16 under its title.
            contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            items(djs, key = { it.id }) { dj -> DjCircle(dj) { onOpen(dj) } }
        }
    }
}

@Composable
private fun DjCircle(dj: Dj, onClick: () -> Unit) {
    Column(
        Modifier
            .width(68.dp)
            .pressable(onClickLabel = "Open ${dj.name}", pressedScale = 0.94f, onClick = onClick)
            .clearAndSetSemantics { contentDescription = dj.name + if (dj.headlines) ", headliner" else "" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RvMonogram(dj.initials, size = 60.dp)
        Text(
            dj.name,
            style = RvType.caption,
            color = Rv.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = RvSpace.xs),
        )
    }
}

// ───────────────────────── Profile ─────────────────────────

/** A DJ's profile: who they are, their sound, and every night they play. Tapping a night opens it. */
@Composable
fun DjProfile(dj: Dj, onClose: () -> Unit, onOpenEvent: (Event) -> Unit) {
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = onClose, title = "DJ")
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = RvSpace.gutter),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(RvSpace.l))
                RvMonogram(dj.initials, size = 128.dp, textStyle = RvType.displayL)
                Text(
                    dj.name,
                    style = RvType.displayL,
                    color = Rv.Text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = RvSpace.l).semantics { heading() },
                )
                Text(
                    (dj.genres + dj.cities).joinToString(" · "),
                    style = RvType.label,
                    color = Rv.TextMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = RvSpace.xs),
                )
                if (dj.headlines) {
                    Chip("Headliner", Modifier.padding(top = RvSpace.s))
                }
            }
            dj.bio?.let {
                Text(it, style = RvType.body, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.xl))
            }

            RvSectionHeader(
                if (dj.parties.size == 1) "Playing at 1 party" else "Playing at ${dj.parties.size} parties",
                Modifier.padding(top = RvSpace.s),
            )
            // An outlined card list on the page (2b): Base fill, Hairline 12 ring, radius 24.
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RvRadius.shapeCard)
                    .border(1.dp, Rv.Hairline12, RvRadius.shapeCard),
            ) {
                dj.parties.forEachIndexed { i, sets ->
                    if (i > 0) RvDivider()
                    PartyRow(sets) { onOpenEvent(sets.first().event) }
                }
            }
            Spacer(Modifier.height(RvSpace.xxl))
        }
    }
}

@Composable
private fun PartyRow(sets: List<DjSet>, onClick: () -> Unit) {
    val event = sets.first().event
    val date = Fmt.dateBadge(event.scheduledDate)
    val times = sets.joinToString(", ") { set -> set.time + (set.b2bWith?.let { " b2b $it" } ?: "") }
    val setLine = "$date · ${if (sets.size == 1) "Set" else "Sets"} $times"
    val headline = sets.any { it.isHeadline }
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(onClickLabel = "Open ${event.name}", pressedScale = 0.985f, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = "${event.name}${if (headline) ", headliner" else ""}, ${event.venue}, $setLine. Open party"
            }
            .padding(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        RvImage(event.imageName, Modifier.size(64.dp).clip(RvRadius.shapeThumb))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Text(Fmt.displayName(event.name), style = RvType.bodyStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (headline) Chip("Headliner")
            }
            Text(setLine, style = RvType.label, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(event.place(), style = RvType.label, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(RvIcons.ChevronRight, null, tint = Rv.TextDim, modifier = Modifier.size(20.dp))
    }
}
