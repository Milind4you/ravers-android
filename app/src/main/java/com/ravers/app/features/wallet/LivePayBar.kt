package com.ravers.app.features.wallet

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.BuildConfig
import com.ravers.app.MainActivity
import com.ravers.app.R
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RaveTokenAmount
import com.ravers.app.core.components.pressable
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvGradient
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.wallet.Purse
import com.ravers.app.features.party.PartyViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.datetime.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * AUDIT-2 A1 (LIVE pay bar) and A6 (app-icon shortcut). Both read the CACHED wallet snapshot, so
 * they work offline; the snapshot is refreshed only on app start/resume (RootView). Nothing here
 * renders, and no shortcut is published, unless the compile flag AND the server flag are on.
 */

private const val HOUR_MS = 3_600_000L
/** The bar appears this long before the event starts. */
internal const val LIVE_LEAD_MS = 2 * HOUR_MS
/** Without a known start, a purse is live once its end is this close. */
internal const val LIVE_UNKNOWN_START_MS = 24 * HOUR_MS
/** In this last stretch before endsAt the bar says when the Rave Tokens expire. */
internal const val EXPIRY_WARNING_MS = HOUR_MS

/** Shortcut id and the MainActivity extra it carries. */
const val PAY_SHORTCUT_ID = "wallet_pay"
const val EXTRA_PAY_EID = "ravers.pay_eid"

/** ISO-8601 instant (with Z or an offset) to epoch ms, or null. */
internal fun isoToMs(iso: String?): Long? =
    iso?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }

/** The open window for [purse]: [start − 2 h, endsAt], or [endsAt − 24 h, endsAt] with no known start. */
private fun liveWindow(purse: Purse, startsAtMs: (Purse) -> Long?): LongRange? {
    val end = isoToMs(purse.endsAt) ?: return null
    val from = startsAtMs(purse)?.let { it - LIVE_LEAD_MS } ?: (end - LIVE_UNKNOWN_START_MS)
    return if (from <= end) from..end else null
}

/**
 * The purse the LIVE bar is for: open, holding Rave Tokens (balance > 0), and inside its live window
 * (both edges inclusive). Several live at once → the one that ends soonest.
 */
fun livePurse(purses: List<Purse>, nowMs: Long, startsAtMs: (Purse) -> Long?): Purse? =
    purses
        .filter { it.isOpen && it.balance > 0 }
        .mapNotNull { p -> liveWindow(p, startsAtMs)?.takeIf { nowMs in it }?.let { p to it.last } }
        .minByOrNull { it.second }
        ?.first

/** The next instant after [nowMs] at which [livePurse] or the expiry subtext could change, or null. */
internal fun nextLiveBoundary(purses: List<Purse>, nowMs: Long, startsAtMs: (Purse) -> Long?): Long? =
    purses.filter { it.isOpen && it.balance > 0 }.flatMap { p ->
        val w = liveWindow(p, startsAtMs) ?: return@flatMap emptyList()
        listOf(w.first, w.last - EXPIRY_WARNING_MS, w.last + 1)
    }.filter { it > nowMs }.minOrNull()

/** "4 AM" / "4:30 AM" in the phone's zone. */
private fun expiryLabel(endMs: Long): String {
    val t = java.time.Instant.ofEpochMilli(endMs).atZone(ZoneId.systemDefault())
    val pattern = if (t.minute == 0) "h a" else "h:mm a"
    return t.format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH)).uppercase(Locale.ENGLISH)
}

/**
 * The live purse for the signed-in user, or null (always null when the wallet isn't visible).
 * Re-evaluated at the next window edge and on every resume, not on a polling timer.
 */
@Composable
fun rememberLivePurse(): LivePurse? {
    if (!walletVisible()) return null
    val store = LocalSession.current.wallet
    val purses = emptyList<Purse>() // Task 6: snapshot no longer has per-event purses
    val events = store.events
    val catalog = remember { PartyViewModel().events }
    val startsAt: (Purse) -> Long? = remember(events, catalog) {
        { p ->
            isoToMs(events.firstOrNull { it.eid == p.eid }?.startsAt)
                ?: catalog.firstOrNull { it.id == p.eventRef }?.date?.toEpochMilliseconds()
        }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(purses, startsAt, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = System.currentTimeMillis()
                val next = nextLiveBoundary(purses, now, startsAt) ?: break
                delay((next - now).coerceIn(1_000L, HOUR_MS))
            }
        }
    }
    return livePurse(purses, now, startsAt)?.let { LivePurse(it, now) }
}

/** A live purse and the clock reading it was chosen at (for the expiry subtext). */
data class LivePurse(val purse: Purse, val nowMs: Long)

/**
 * A1: the LIVE pay bar, shown just above the tab bar while [live] is set and [hidden] is false.
 * Hidden it composes nothing and takes no space.
 */
@Composable
fun LivePayBar(live: LivePurse?, hidden: Boolean, onPay: (eid: Long) -> Unit) {
    // Keep the last purse so the exit animation still has content to draw.
    var shown by remember { mutableStateOf(live) }
    if (live != null) shown = live
    val enter = expandVertically(RvMotion.tween(RvMotion.BASE, RvMotion.EmphasizedDecelerate), expandFrom = Alignment.Top) +
        slideInVertically(RvMotion.tween(RvMotion.BASE, RvMotion.EmphasizedDecelerate)) { it } +
        fadeIn(RvMotion.tween(RvMotion.BASE, RvMotion.EmphasizedDecelerate))
    val exit = shrinkVertically(RvMotion.tween(RvMotion.FAST, RvMotion.EmphasizedAccelerate), shrinkTowards = Alignment.Top) +
        slideOutVertically(RvMotion.tween(RvMotion.FAST, RvMotion.EmphasizedAccelerate)) { it } +
        fadeOut(RvMotion.tween(RvMotion.FAST, RvMotion.EmphasizedAccelerate))
    AnimatedVisibility(visible = live != null && !hidden, enter = enter, exit = exit, label = "livePayBar") {
        shown?.let { p -> LivePayBarContent(p, onPay) }
    }
}

@Composable
private fun LivePayBarContent(live: LivePurse, onPay: (Long) -> Unit) {
    val purse = live.purse
    val store = LocalSession.current.wallet
    val left = store.readiness().available
    val end = isoToMs(purse.endsAt)
    val now = live.nowMs
    val expiry = end?.takeIf { it - now in 0..EXPIRY_WARNING_MS }?.let { "EXPIRES ${expiryLabel(it)}" }
    val description = "Pay with ${RaveTokens.NAME} at ${purse.name}, ${RaveTokens.label(left)} left"

    Box(Modifier.fillMaxWidth().padding(start = RvSpace.gutter, end = RvSpace.gutter, bottom = RvSpace.xs)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(RvRadius.shapeM)
                .background(RvGradient.redCTA)
                .pressable(onClickLabel = "Pay") { onPay(purse.eid) }
                .clearAndSetSemantics {
                    role = Role.Button
                    contentDescription = description
                }
                .padding(horizontal = RvSpace.l),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                    LiveDot()
                    Text("LIVE", style = RvType.eyebrow, color = Rv.OnRed, maxLines = 1)
                    if (expiry != null) Text("· $expiry", style = RvType.eyebrow, color = Rv.OnRed, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(purse.name, style = RvType.titleS, color = Rv.OnRed, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            RaveTokenAmount(left, color = Rv.OnRed, unitColor = Rv.OnRed)
            Text("PAY ›", style = RvType.button, color = Rv.OnRed, maxLines = 1)
        }
    }
}

/** The pulsing live dot; holds still under reduced motion. */
@Composable
private fun LiveDot() {
    val reduced = LocalReducedMotion.current
    val alpha = if (reduced) 1f else {
        val t = rememberInfiniteTransition(label = "liveDot")
        t.animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(tween(RvMotion.SLOW * 2, easing = RvMotion.Emphasized), RepeatMode.Reverse),
            label = "liveDotAlpha",
        ).value
    }
    Box(Modifier.size(RvSpace.s).alpha(alpha).clip(CircleShape).background(Rv.OnRed))
}

/**
 * A6: publishes "Pay · <EVENT>" while [purse] is live; removes it otherwise (and whenever the
 * wallet is not visible, since [purse] is null then).
 */
@Composable
fun LivePayShortcut(purse: Purse?) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(purse?.eid, purse?.name) {
        withContext(Dispatchers.IO) {
            runCatching {
                if (purse == null || !BuildConfig.WALLET_ENABLED) removePayShortcut(context)
                else publishPayShortcut(context, purse)
            }
        }
    }
}

private fun publishPayShortcut(context: Context, purse: Purse) {
    val intent = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_VIEW)
        .putExtra(EXTRA_PAY_EID, purse.eid)
    val label = "Pay · ${purse.name}"
    val shortcut = ShortcutInfoCompat.Builder(context, PAY_SHORTCUT_ID)
        .setShortLabel(label)
        .setLongLabel(label)
        .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
        .setIntent(intent)
        .build()
    ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
}

/** Removes the pay shortcut (no live purse, wallet off, or sign-out). Safe to call any time. */
fun removePayShortcut(context: Context) {
    ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(PAY_SHORTCUT_ID))
}
