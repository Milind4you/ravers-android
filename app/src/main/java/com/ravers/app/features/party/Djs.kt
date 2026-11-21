package com.ravers.app.features.party

import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SectionHeader
import com.ravers.app.core.components.pressable
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt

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

// ───────────────────────── Circles row ─────────────────────────

/** DJ circles under the genre chips. Tapping one opens their profile. */
@Composable
fun DjRow(djs: List<Dj>, onOpen: (Dj) -> Unit, modifier: Modifier = Modifier) {
    if (djs.isEmpty()) return
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Box(modifier.fillMaxWidth()) {
        LazyRow(
            state = state,
            contentPadding = PaddingValues(start = RvSpace.gutter, end = 64.dp, top = RvSpace.s, bottom = RvSpace.s),
            horizontalArrangement = Arrangement.spacedBy(RvSpace.l),
        ) {
            items(djs, key = { it.id }) { dj -> DjCircle(dj) { onOpen(dj) } }
        }
        if (state.canScrollForward) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(72.dp)
                    .height(96.dp)
                    .background(Brush.horizontalGradient(listOf(Color.Transparent, Rv.Background))),
            )
            com.ravers.app.core.components.CircleIconButton(
                "chevron.right",
                Modifier.align(Alignment.CenterEnd).padding(end = RvSpace.s).offset(y = (-10).dp),
                size = 40.dp,
                background = Rv.Surface2,
                contentDescription = "More DJs",
            ) {
                scope.launch { state.animateScrollToItem((state.firstVisibleItemIndex + 3).coerceAtMost(djs.lastIndex)) }
            }
        }
    }
}

@Composable
private fun DjCircle(dj: Dj, onClick: () -> Unit) {
    Column(
        Modifier
            .width(76.dp)
            .clearAndSetSemantics { contentDescription = "${dj.name}" + if (dj.headlines) ", headliner" else "" }
            .pressable(onClickLabel = "Open ${dj.name}", pressedScale = 0.94f, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DjAvatar(dj, 68.dp)
        Text(
            dj.name,
            style = RvType.label,
            color = Rv.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = RvSpace.s),
        )
    }
}

/** A monogram disc; headliners get the red ring. */
@Composable
fun DjAvatar(dj: Dj, size: Dp) {
    val ring = if (dj.headlines) Brush.linearGradient(listOf(Rv.Red, Rv.RedDeep)) else Brush.linearGradient(listOf(Rv.BorderStrong, Rv.Border))
    Box(
        Modifier
            .size(size)
            .then(if (dj.headlines) Modifier.shadow(size * 0.22f, CircleShape, ambientColor = Rv.Red, spotColor = Rv.Red) else Modifier)
            .border((size.value / 28f).coerceAtLeast(2f).dp, ring, CircleShape)
            .padding((size.value / 22f).coerceAtLeast(3f).dp)
            .clip(CircleShape)
            .background(Brush.radialGradient(listOf(Rv.Surface2, Rv.Surface0))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            dj.initials,
            style = RvType.displayS.copy(fontSize = (size.value * 0.32f).sp, lineHeight = (size.value * 0.36f).sp),
            color = Rv.Text,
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
                DjAvatar(dj, 128.dp)
                Text(
                    dj.name.uppercase(),
                    style = RvType.displayL,
                    color = Rv.Text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = RvSpace.l).semantics { heading() },
                )
                Text(
                    (dj.genres + dj.cities).joinToString(" · "),
                    style = RvType.bodyS,
                    color = Rv.TextMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = RvSpace.xs),
                )
                if (dj.headlines) {
                    Text(
                        "Headliner",
                        style = RvType.label,
                        color = Rv.RedText,
                        modifier = Modifier.padding(top = RvSpace.s),
                    )
                }
            }
            dj.bio?.let {
                Text(it, style = RvType.body, color = Rv.TextMuted, modifier = Modifier.padding(top = RvSpace.xl))
            }

            SectionHeader(
                if (dj.parties.size == 1) "Playing at 1 party" else "Playing at ${dj.parties.size} parties",
                Modifier.padding(top = RvSpace.xl, bottom = RvSpace.m),
            )
            Column(
                Modifier.fillMaxWidth().clip(RvRadius.shapeM).background(Rv.Surface).border(1.dp, Rv.Hairline, RvRadius.shapeM),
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
    Row(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = "${event.name}, ${event.venue}, $setLine. Open party" }
            .pressable(onClickLabel = "Open ${event.name}", pressedScale = 0.985f, onClick = onClick)
            .padding(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        RvImage(event.imageName, Modifier.size(64.dp).clip(RvRadius.shapeS))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Text(event.name, style = RvType.titleS, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (sets.any { it.isHeadline }) {
                    Text(
                        "Headline",
                        style = RvType.monoS,
                        color = Rv.RedText,
                        modifier = Modifier.background(Rv.RedTint, CircleShape).padding(horizontal = RvSpace.s, vertical = RvSpace.xxs),
                    )
                }
            }
            Text(setLine, style = RvType.bodyS, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${event.venue}, ${event.city}", style = RvType.bodyS, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(RvIcons.of("chevron.right"), null, tint = Rv.TextDim, modifier = Modifier.size(16.dp))
    }
}
