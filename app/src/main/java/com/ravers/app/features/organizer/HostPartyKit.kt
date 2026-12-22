package com.ravers.app.features.organizer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvMenuCard
import com.ravers.app.core.components.RvTag
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.pressable
import com.ravers.app.core.model.HostPartyRequest
import com.ravers.app.core.model.HostPartyStatus
import com.ravers.app.core.model.HostPartyTier
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant

/* Pieces shared by Host a Party (the sender), and Party requests, Organizers and Organizer earnings (super admins). */

private val DAY_TIME = DateTimeFormatter.ofPattern("EEE, d MMM, h:mm a", Locale.US)
private val TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

private fun Instant.inZone(zone: ZoneId): ZonedDateTime = java.time.Instant.ofEpochMilli(toEpochMilliseconds()).atZone(zone)

/** "Sun, 27 Dec, 9:00 PM to 3:00 AM (next day)". */
fun hostPartyWhen(start: Instant?, end: Instant?, zone: ZoneId = ZoneId.systemDefault()): String? {
    val from = (start ?: return null).inZone(zone)
    val to = end?.inZone(zone) ?: return DAY_TIME.format(from)
    return "${DAY_TIME.format(from)} to ${TIME.format(to)}" + if (to.toLocalDate() != from.toLocalDate()) " (next day)" else ""
}

/** "2 ticket types, 120 tickets, ₹499 to ₹1,499". */
fun hostTierSummary(tiers: List<HostPartyTier>): String {
    val low = tiers.minOfOrNull { it.price } ?: return "No tickets"
    val high = tiers.maxOf { it.price }
    val price = when {
        high == 0L -> "free"
        low == high -> Fmt.rupees(low)
        low == 0L -> "free to ${Fmt.rupees(high)}"
        else -> "${Fmt.rupees(low)} to ${Fmt.rupees(high)}"
    }
    return "${Fmt.count(tiers.size, "ticket type")}, ${Fmt.count(tiers.sumOf { it.quantity }, "ticket")}, $price"
}

/** What the sender reads under their own request. */
fun hostStatusLine(status: HostPartyStatus): String = when (status) {
    HostPartyStatus.Pending -> "Waiting for the RAVERS.IN team to review it."
    HostPartyStatus.Approved -> "Approved. The team is setting up your party page and tickets."
    HostPartyStatus.Rejected -> "This one wasn't approved."
    HostPartyStatus.Published -> "Live in Party. Add your team by email so they can take Rave Tokens."
}

/** The status as a tag: words carry it. Live parties get the red dot, an approval the tick. */
@Composable
internal fun HostStatusTag(status: HostPartyStatus, modifier: Modifier = Modifier) = RvTag(
    status.label, modifier,
    dot = status == HostPartyStatus.Published,
    status = status == HostPartyStatus.Approved,
    contentDescription = "Status: ${status.label}",
)

/** An icon and a line of detail. With [onClick] it opens the mail or phone app. */
@Composable
internal fun HostInfoLine(symbol: String, text: String, color: Color = Rv.TextMuted, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.pressable(onClick = onClick).padding(vertical = RvSpace.m).semantics { role = Role.Button } else Modifier),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(RvIcons.of(symbol), null, tint = Rv.TextDim, modifier = Modifier.padding(top = 2.dp).size(16.dp))
        Text(text, style = RvType.labelRegular, color = color, modifier = Modifier.weight(1f))
    }
}

/** Ticket types as rows: name, how many, price. */
@Composable
internal fun HostTierTable(tiers: List<HostPartyTier>) {
    RvMenuCard {
        tiers.forEachIndexed { i, tier ->
            if (i > 0) RvDivider()
            Row(
                Modifier.fillMaxWidth().padding(vertical = RvSpace.m).semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
            ) {
                Text(tier.name.ifEmpty { "Ticket ${i + 1}" }, style = RvType.body, color = Rv.Text, modifier = Modifier.weight(1f).alignByBaseline())
                Text("× ${RaveTokens.number(tier.quantity.toLong())}", style = RvType.mono, color = Rv.TextMuted, modifier = Modifier.alignByBaseline())
                Text(if (tier.price == 0L) "Free" else Fmt.rupees(tier.price), style = RvType.price, color = Rv.Text, modifier = Modifier.alignByBaseline())
            }
        }
    }
}

/** A titled part of a card. */
@Composable
internal fun HostPart(title: String, color: Color = Rv.TextMuted, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
        Text(title, style = RvType.label, color = color)
        content()
    }
}

/** The reason a request was turned down. */
@Composable
internal fun HostReason(note: String, title: String) {
    Column(
        Modifier.fillMaxWidth().clip(RvRadius.shapeControl).background(Rv.RedTint).padding(RvSpace.m),
        verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
    ) {
        Text(title, style = RvType.label, color = Rv.RedText)
        Text(note, style = RvType.labelRegular, color = Rv.Text)
    }
}

/** A figure over its label, three or so to a row. */
@Composable
internal fun HostFigure(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
        Text(value, style = RvType.price.copy(fontWeight = FontWeight.SemiBold), color = Rv.Text)
        Text(label, style = RvType.caption, color = Rv.TextDim)
    }
}

/** Photos from the private bucket. [url] gives each one a link that works for an hour. Tap to enlarge. */
@Composable
internal fun HostPhotoStrip(paths: List<String>, url: suspend (String) -> String?) {
    val links = remember(paths) { mutableStateMapOf<String, String?>() }
    var open by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(paths) { for (path in paths) links[path] = url(path) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        paths.forEachIndexed { i, path ->
            val frame = Modifier.size(width = 112.dp, height = 140.dp)
            val link = links[path]
            when {
                link != null -> RvImage(
                    link,
                    frame.pressable(focusShape = RvRadius.shapeThumb) { open = link }.clip(RvRadius.shapeThumb)
                        .semantics { role = Role.Button; contentDescription = "Party photo ${i + 1} of ${paths.size}" },
                )
                path in links -> Box(frame.clip(RvRadius.shapeThumb).background(Rv.Surface2), contentAlignment = Alignment.Center) {
                    Icon(RvIcons.of("photo"), "Photo not available", tint = Rv.TextDim)
                }
                else -> Skeleton(frame, RvRadius.shapeThumb)
            }
        }
    }
    open?.let { link ->
        Dialog(onDismissRequest = { open = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Rv.Background)) {
                RvImage(link, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, contentDescription = "Party photo")
                CircleIconButton("xmark", contentDescription = "Close", modifier = Modifier.align(Alignment.TopEnd).padding(RvSpace.l), onClick = { open = null })
            }
        }
    }
}

/** Loads now and every [everyMs] while the screen is resumed. */
@Composable
internal fun HostRefresh(vararg keys: Any?, everyMs: Long = 15_000L, load: suspend () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, *keys) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                load()
                delay(everyMs)
            }
        }
    }
}

/** A titled page with a list that can be pulled down to refresh. [above] stays put over the list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HostListPage(
    title: String,
    onBack: () -> Unit,
    refresh: suspend () -> Unit,
    above: @Composable ColumnScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = onBack, title = title)
        above()
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; try { refresh() } finally { refreshing = false } } },
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                Modifier.widthIn(max = 560.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxxl),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                content = content,
            )
        }
    }
}

/** What was asked for: when, where, photos, words and tickets. The same block for the reviewer and in an organizer's record. */
@Composable
internal fun HostRequestDetails(r: HostPartyRequest, url: suspend (String) -> String?) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            hostPartyWhen(r.startsAt, r.endsAt)?.let { HostInfoLine("calendar", it, Rv.Text) }
            if (r.place.isNotEmpty()) HostInfoLine("mappin", r.place, Rv.Text)
            if (r.address.isNotEmpty()) HostInfoLine("mappin", r.address)
            if (r.category.isNotEmpty()) HostInfoLine("music.note", r.category)
        }
        if (r.photos.isNotEmpty()) HostPhotoStrip(r.photos, url)
        if (r.description.isNotEmpty()) HostPart("Description") { Text(r.description, style = RvType.labelRegular, color = Rv.Text) }
        if (r.tiers.isNotEmpty()) HostPart(Fmt.count(r.ticketCount, "ticket")) { HostTierTable(r.tiers) }
        if (r.extraInfo.isNotEmpty()) HostPart("Anything else") { Text(r.extraInfo, style = RvType.labelRegular, color = Rv.Text) }
    }
}
