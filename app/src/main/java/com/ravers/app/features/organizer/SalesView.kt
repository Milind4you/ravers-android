package com.ravers.app.features.organizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvMenuCard
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvTag
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.PartySales
import com.ravers.app.core.wallet.SalesDay
import com.ravers.app.core.wallet.SalesOrder
import com.ravers.app.core.wallet.SalesTier
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.features.wallet.walletVisible
import com.ravers.app.services.OrganizerService
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.delay
import kotlinx.datetime.Clock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

/*
 * Sales (2026-12-15): one party's ticket sales for its organizers, from `party_sales(p_eid)`. Revenue up top, sales
 * by day as one red bar series, every pass type against its capacity, and the latest orders (never named).
 * Refreshes every 15 s while open.
 */

private const val SALES_POLL_MS = 15_000L

/** How many days the chart shows. */
const val SALES_CHART_DAYS = 14

private val INDIA = TimeZone.of("Asia/Kolkata")

/** One bar of the chart: a day and what sold that day (zero on days with no sales). */
data class SalesBar(val day: LocalDate, val tickets: Int, val revenue: Long)

/**
 * The chart's bars: [count] days ending on [end], with days that sold nothing filled in as zero. Days outside the
 * window are left out.
 */
fun salesBars(days: List<SalesDay>, end: LocalDate, count: Int = SALES_CHART_DAYS): List<SalesBar> {
    val byDay = days.mapNotNull { d -> runCatching { LocalDate.parse(d.day) }.getOrNull()?.let { it to d } }.toMap()
    return (count - 1 downTo 0).map { back ->
        val day = end.minus(DatePeriod(days = back))
        val d = byDay[day]
        SalesBar(day, d?.tickets ?: 0, d?.revenue ?: 0)
    }
}

/**
 * The last day the chart shows: today while sales can still happen, else the last day anything sold (so a past
 * party's chart ends where its sales ended).
 */
fun salesChartEnd(days: List<SalesDay>, today: LocalDate, partyStart: Instant?): LocalDate {
    val partyDay = partyStart?.toLocalDateTime(INDIA)?.date
    if (partyDay == null || partyDay >= today) return today
    val lastSale = days.mapNotNull { runCatching { LocalDate.parse(it.day) }.getOrNull() }.maxOrNull()
    return listOfNotNull(lastSale, partyDay).max()
}

/** Seats of all pass types with a known capacity, and how many of those are sold. */
fun capacityTotals(tiers: List<SalesTier>): Pair<Int, Int> {
    val capped = tiers.filter { it.capacity != null }
    return capped.sumOf { it.sold } to capped.sumOf { it.capacity ?: 0 }
}

/** "12 left", "Sold out", or null when the pass has no capacity on the page. */
fun tierLeftLabel(t: SalesTier): String? {
    val cap = t.capacity ?: return null
    val left = cap - t.sold
    return if (left <= 0) "Sold out" else "$left left"
}

/** "2 min ago", "3 h ago", "Yesterday", else the date. */
fun orderAgo(at: Instant, now: Instant): String {
    val d = now - at
    return when {
        d < 1.minutes -> "Just now"
        d.inWholeMinutes < 60 -> "${d.inWholeMinutes} min ago"
        d.inWholeHours < 24 -> "${d.inWholeHours} h ago"
        d.inWholeHours < 48 -> "Yesterday"
        else -> Fmt.partyDate(at).substringBefore(" ·")
    }
}

@Composable
fun SalesView(eid: Int) {
    val nav = LocalNavigator.current
    if (!walletVisible()) {
        Locked(onBack = { nav.pop() })
        return
    }
    val session = LocalSession.current
    val service = remember(session.userID) { OrganizerService(session.userID) }
    val party = session.organizer.overview?.parties?.firstOrNull { it.eid == eid }
    var sales by remember { mutableStateOf<PartySales?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(eid, lifecycle, attempt) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                when (val r = service.partySales(eid)) {
                    is WalletResult.Approved -> if (r.value.ok) {
                        sales = r.value
                        error = null
                    } else {
                        error = OrganizerMessages.forCode(r.value.code ?: "BAD_REQUEST")
                    }
                    is WalletResult.Declined -> error = OrganizerMessages.forCode(r.code, r.message)
                    is WalletResult.Failure -> error = WalletMessages.forFailure(r.kind)
                }
                delay(SALES_POLL_MS)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = { nav.pop() }, title = "Sales")
        val s = sales
        when {
            s == null && error != null -> RvErrorState(error!!, onRetry = { attempt++ }, title = "Couldn't load sales")
            s == null -> Column(Modifier.padding(horizontal = RvSpace.gutter)) { SkeletonRows(3) }
            else -> {
                val now = Clock.System.now()
                val start = party?.startsAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
                LazyColumn(
                    Modifier.widthIn(max = 560.dp).fillMaxSize(),
                    contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxxl),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                ) {
                    if (error != null) item(key = "stale") {
                        RvBanner("Couldn't refresh. Showing the last numbers. $error", symbol = "rv.offline")
                    }
                    item(key = "head") {
                        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                            Text(party?.name ?: "Party", style = RvType.displayM, color = Rv.Text)
                            start?.let { Text(Fmt.partyDate(it), style = RvType.label, color = Rv.TextMuted) }
                        }
                    }
                    item(key = "hero") { SalesHero(s) }
                    item(key = "chart") {
                        val today = now.toLocalDateTime(INDIA).date
                        SalesChart(salesBars(s.days, salesChartEnd(s.days, today, start)))
                    }
                    item(key = "tiers-title") { RvSectionHeader("By pass", top = RvSpace.l, bottom = 0.dp) }
                    item(key = "tiers") { TierList(s.tiers) }
                    item(key = "recent-title") { RvSectionHeader("Latest orders", top = RvSpace.l, bottom = 0.dp) }
                    item(key = "recent") { RecentOrders(s.recent, now) }
                }
            }
        }
    }
}

/** The headline: revenue, then tickets, orders, how full the party is, and anything held or refunded. */
@Composable
internal fun SalesHero(s: PartySales) {
    val (soldCapped, capacity) = capacityTotals(s.tiers)
    RvCard(Modifier.fillMaxWidth()) {
        Text("Ticket sales", style = RvType.label, color = Rv.TextMuted)
        Text(Fmt.rupees(s.revenue), style = RvType.displayM.copy(fontFeatureSettings = "tnum"), color = Rv.Text, modifier = Modifier.padding(top = RvSpace.xxs))
        Text(
            "${Fmt.count(s.tickets, "ticket")} · ${Fmt.count(s.orders, "order")} · ${s.checkedIn} checked in",
            style = RvType.label.copy(fontFeatureSettings = "tnum"),
            color = Rv.TextMuted,
            modifier = Modifier.padding(top = RvSpace.xs),
        )
        if (capacity > 0) {
            val pct = (soldCapped * 100f / capacity).toInt()
            Text(
                "$soldCapped of $capacity sold · $pct% full",
                style = RvType.label.copy(fontFeatureSettings = "tnum"),
                color = Rv.Text,
                modifier = Modifier.padding(top = RvSpace.m),
            )
            Meter(soldCapped.toFloat() / capacity, Modifier.padding(top = RvSpace.s))
        }
        val extras = listOfNotNull(
            if (s.pendingTickets > 0) "${Fmt.count(s.pendingTickets, "ticket")} waiting for payment" else null,
            if (s.refundedTickets > 0) "${Fmt.count(s.refundedTickets, "ticket")} refunded (${Fmt.rupees(s.refundedAmount)})" else null,
        )
        if (extras.isNotEmpty()) {
            Text(extras.joinToString(" · "), style = RvType.caption, color = Rv.TextDim, modifier = Modifier.padding(top = RvSpace.s))
        }
    }
}

/** A thin bar: bone for the sold share over a faint track (red is kept for actions and live marks). */
@Composable
private fun Meter(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(4.dp).clip(RvRadius.pill).background(Rv.Text.copy(alpha = 0.14f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(RvRadius.pill).background(Rv.Text))
    }
}

/**
 * Tickets sold per day: one bone series (2b keeps red for actions and live marks), bars rounded at the top and square on the baseline, a 2 dp gap between
 * bars. Tap a bar to read its day; the busiest day is labelled. Screen readers get every day as text.
 */
@Composable
internal fun SalesChart(bars: List<SalesBar>) {
    val max = bars.maxOfOrNull { it.tickets } ?: 0
    var picked by remember(bars) { mutableStateOf(bars.indexOfLast { it.tickets > 0 }.takeIf { it >= 0 }) }
    val description = bars.joinToString("; ") { "${dayLabel(it.day)}: ${Fmt.count(it.tickets, "ticket")}" }
    RvCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("Tickets by day", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.weight(1f))
            Text("Last $SALES_CHART_DAYS days", style = RvType.caption, color = Rv.TextDim)
        }
        val p = picked?.let { bars.getOrNull(it) }
        Text(
            if (p == null) "No sales in these days" else "${dayLabel(p.day)} · ${Fmt.count(p.tickets, "ticket")} · ${Fmt.rupees(p.revenue)}",
            style = RvType.bodyStrong.copy(fontFeatureSettings = "tnum"),
            color = Rv.Text,
            modifier = Modifier.padding(top = RvSpace.xs),
        )
        val bar = Rv.Text
        val track = Rv.Text.copy(alpha = 0.10f)
        val baseline = Rv.Text.copy(alpha = 0.22f)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .padding(top = RvSpace.m)
                .semantics { contentDescription = "Tickets sold by day. $description" }
                .pointerInput(bars) {
                    detectTapGestures { o ->
                        val slot = size.width / bars.size.coerceAtLeast(1)
                        picked = (o.x / slot).toInt().coerceIn(0, bars.lastIndex)
                    }
                },
        ) {
            val n = bars.size.coerceAtLeast(1)
            val gap = 2.dp.toPx()
            val slot = size.width / n
            val w = (slot - gap).coerceAtLeast(1f)
            val r = 4.dp.toPx().coerceAtMost(w / 2)
            bars.forEachIndexed { i, b ->
                val x = i * slot + gap / 2
                if (b.tickets == 0 || max == 0) {
                    drawRect(track, Offset(x, size.height - 2.dp.toPx()), Size(w, 2.dp.toPx()))
                } else {
                    val h = (b.tickets.toFloat() / max * size.height).coerceAtLeast(r * 2)
                    val alpha = if (picked == null || picked == i) 1f else 0.45f
                    topRoundedBar(x, size.height - h, w, h, r, bar.copy(alpha = alpha))
                }
            }
            drawLine(baseline, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
        }
        Row(Modifier.fillMaxWidth().padding(top = RvSpace.xs)) {
            Text(bars.firstOrNull()?.let { shortDay(it.day) } ?: "", style = RvType.caption, color = Rv.TextDim, modifier = Modifier.weight(1f))
            Text(bars.lastOrNull()?.let { shortDay(it.day) } ?: "", style = RvType.caption, color = Rv.TextDim)
        }
    }
}

/** A bar with rounded top corners and a square foot on the baseline. */
private fun DrawScope.topRoundedBar(x: Float, y: Float, w: Float, h: Float, r: Float, color: androidx.compose.ui.graphics.Color) {
    val path = Path().apply {
        addRoundRect(
            androidx.compose.ui.geometry.RoundRect(
                left = x, top = y, right = x + w, bottom = y + h,
                topLeftCornerRadius = CornerRadius(r), topRightCornerRadius = CornerRadius(r),
                bottomLeftCornerRadius = CornerRadius.Zero, bottomRightCornerRadius = CornerRadius.Zero,
            ),
        )
    }
    drawPath(path, color)
}

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private fun shortDay(d: LocalDate) = "${d.dayOfMonth} ${MONTHS[d.monthNumber - 1]}"
private fun dayLabel(d: LocalDate) = "${d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${shortDay(d)}"

/** Every pass type: sold of capacity on a thin bar, revenue, and what's left. */
@Composable
internal fun TierList(tiers: List<SalesTier>) {
    if (tiers.isEmpty()) {
        Text("This party has no passes yet.", style = RvType.label, color = Rv.TextMuted)
        return
    }
    RvMenuCard {
        tiers.forEachIndexed { i, t ->
            if (i > 0) RvDivider()
            Column(Modifier.fillMaxWidth().padding(vertical = RvSpace.m), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                        Text(t.name, style = RvType.body, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(t.price?.let { Fmt.rupees(it) }, if (t.capacity == null) "Removed from the page" else null).joinToString(" · "),
                            style = RvType.caption,
                            color = Rv.TextDim,
                        )
                    }
                    Text(Fmt.rupees(t.revenue), style = RvType.bodyStrong.copy(fontFeatureSettings = "tnum"), color = Rv.Text)
                }
                val cap = t.capacity
                if (cap != null && cap > 0) Meter(t.sold.toFloat() / cap)
                Row {
                    Text(
                        if (cap != null) "${t.sold} of $cap sold" else "${t.sold} sold",
                        style = RvType.caption.copy(fontFeatureSettings = "tnum"),
                        color = Rv.TextMuted,
                        modifier = Modifier.weight(1f),
                    )
                    val extra = listOfNotNull(
                        if (t.held > 0) "${t.held} on hold" else null,
                        tierLeftLabel(t),
                    ).joinToString(" · ")
                    if (extra.isNotEmpty()) {
                        Text(extra, style = RvType.caption, color = if (tierLeftLabel(t) == "Sold out") Rv.Text else Rv.TextMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentOrders(orders: List<SalesOrder>, now: Instant) {
    if (orders.isEmpty()) {
        Text("No orders yet. They show here as people buy.", style = RvType.label, color = Rv.TextMuted)
        return
    }
    RvMenuCard {
        orders.forEachIndexed { i, o ->
            if (i > 0) RvDivider()
            Row(
                Modifier.fillMaxWidth().padding(vertical = RvSpace.m),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                    Text("${o.quantity} × ${o.tier ?: "Pass"}", style = RvType.body, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    o.at?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let {
                        Text(orderAgo(it, now), style = RvType.caption, color = Rv.TextDim)
                    }
                }
                if (o.used) RvTag("Checked in")
                Text(Fmt.rupees(o.total), style = RvType.bodyStrong.copy(fontFeatureSettings = "tnum"), color = Rv.Text)
            }
        }
    }
}
