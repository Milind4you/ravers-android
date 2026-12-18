package com.ravers.app.features.wallet

import com.ravers.app.core.util.Fmt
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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.ravers.app.core.model.PaymentMode
import com.ravers.app.app.LocalVault
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RaveTokenAmount
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.pressable
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.wallet.OpenEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.time.Duration.Companion.hours

/*
 * AUDIT-2 A1 (LIVE pay bar) and A6 (app-icon shortcut). Both read the CACHED wallet snapshot, so
 * they work offline; the snapshot is refreshed only on app start/resume (RootView). Nothing here
 * renders, and no shortcut is published, unless the compile flag AND the server flag are on.
 */

/** The bar appears this long before the event starts. */
internal val LIVE_LEAD = 2.hours

/** Shortcut id (it just opens the app, where the LIVE bar waits). */
const val PAY_SHORTCUT_ID = "wallet_pay"
/** Boolean MainActivity extra on the shortcut intent: open Pay once the wallet is ready. */
const val EXTRA_OPEN_PAY = "ravers.open_pay"

enum class PayRequestAction { Wait, Push, Drop }

/**
 * What to do with a pending shortcut pay request: push Pay once the wallet is visible (unless Pay is
 * already on top), drop it when the flags have loaded with the wallet off, else keep waiting.
 */
fun payRequestAction(pending: Boolean, walletVisible: Boolean, flagsLoaded: Boolean, payAlreadyOnTop: Boolean): PayRequestAction = when {
    !pending -> PayRequestAction.Wait
    walletVisible -> if (payAlreadyOnTop) PayRequestAction.Drop else PayRequestAction.Push
    flagsLoaded -> PayRequestAction.Drop
    else -> PayRequestAction.Wait
}

private fun parseIso(iso: String): Instant? = runCatching { Instant.parse(iso) }.getOrNull()

/** The live window of [e]: from 2 h before the start (inclusive) to the end (exclusive), or null if unparsable. */
private fun liveWindow(e: OpenEvent): Pair<Instant, Instant>? {
    val start = parseIso(e.startsAt) ?: return null
    val end = parseIso(e.endsAt) ?: return null
    return (start - LIVE_LEAD) to end
}

/**
 * The event the LIVE bar is for: one the user holds a pass for ([heldEventIds] are app event ids,
 * which equal a wallet event's `eventRef`) and that is inside its live window, `startsAt − 2 h`
 * inclusive to `endsAt` exclusive. Several live at once → the one that ends soonest.
 */
fun liveEvent(heldEventIds: Set<String>, events: List<OpenEvent>, now: Instant): OpenEvent? =
    events
        .filter { it.eventRef in heldEventIds }
        .mapNotNull { e -> liveWindow(e)?.takeIf { (from, to) -> now >= from && now < to }?.let { e to it.second } }
        .minByOrNull { it.second }
        ?.first

/** The next instant after [now] at which [liveEvent] could change, or null. */
internal fun nextLiveBoundary(heldEventIds: Set<String>, events: List<OpenEvent>, now: Instant): Instant? =
    events.filter { it.eventRef in heldEventIds }
        .flatMap { e -> liveWindow(e)?.toList() ?: emptyList() }
        .filter { it > now }
        .minOrNull()

/**
 * The live event for the signed-in user, or null (always null when the wallet isn't visible, there is
 * nothing to spend, or no held pass is live). Re-evaluated at the next window edge and on every
 * resume, not on a polling timer.
 */
@Composable
fun rememberLiveEvent(): LiveEvent? {
    if (!walletVisible()) return null
    val store = LocalSession.current.wallet
    val vault = LocalVault.current
    val events = store.events
    // PaymentMode.TEST changes whether a pending pass counts as active.
    val held = remember(vault.tickets, PaymentMode.TEST) { vault.tickets.filter { it.isActive }.map { it.event.id }.toSet() }
    var now by remember { mutableStateOf(Clock.System.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(held, events, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = Clock.System.now()
                val next = nextLiveBoundary(held, events, now) ?: break
                delay((next - now).inWholeMilliseconds.coerceIn(1_000L, 3_600_000L))
            }
        }
    }
    if (rememberReadiness().available <= 0) return null
    return liveEvent(held, events, now)?.let { LiveEvent(it, now) }
}

/** A live event and the clock reading it was chosen at. */
data class LiveEvent(val event: OpenEvent, val now: Instant)

/**
 * A1: the LIVE pay bar, shown just above the tab bar while [live] is set and [hidden] is false.
 * Hidden it composes nothing and takes no space.
 */
@Composable
fun LivePayBar(live: LiveEvent?, hidden: Boolean, onPay: () -> Unit) {
    // Keep the last event so the exit animation still has content to draw.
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
private fun LivePayBarContent(live: LiveEvent, onPay: () -> Unit) {
    val event = live.event
    val left = rememberReadiness().available
    val description = "Pay with ${RaveTokens.NAME} at ${event.name}, ${RaveTokens.label(left)} left"

    Box(Modifier.fillMaxWidth().padding(start = RvSpace.gutter, end = RvSpace.gutter, bottom = RvSpace.xs)) {
        // Surface 3 bar (a filled surface floating over content, like the tab bar), radius 24 (2b): red
        // is spent only on the live signal (dot + "Live"), never the whole bar.
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RvRadius.shapeCard)
                .background(Rv.Surface3)
                .border(1.dp, Rv.Hairline10, RvRadius.shapeCard)
                .pressable(onClickLabel = "Pay", focusShape = RvRadius.shapeCard, onClick = onPay)
                .clearAndSetSemantics {
                    role = Role.Button
                    contentDescription = description
                }
                .padding(horizontal = RvSpace.cardInner),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Column(Modifier.weight(1f).padding(vertical = RvSpace.s)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                    LiveDot()
                    Text("Live", style = RvType.captionStrong, color = Rv.RedText, maxLines = 1)
                }
                Text(Fmt.displayName(event.name), style = RvType.bodyStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            RaveTokenAmount(left, color = Rv.Text, unitColor = Rv.TextMuted)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                Text("Pay", style = RvType.labelStrong, color = Rv.Text, maxLines = 1)
                Icon(RvIcons.ChevronRight, null, tint = Rv.Text, modifier = Modifier.size(20.dp))
            }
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
            animationSpec = infiniteRepeatable(tween(RvMotion.SLOW * 2, easing = RvMotion.EaseOut), RepeatMode.Reverse),
            label = "liveDotAlpha",
        ).value
    }
    Box(Modifier.size(RvSpace.s).alpha(alpha).clip(CircleShape).background(Rv.Red))
}

/**
 * A6: publishes "Pay · <EVENT>" while [event] is live; removes it otherwise (and whenever the
 * wallet is not visible, since [event] is null then). Tapping it opens Pay.
 */
@Composable
fun LivePayShortcut(event: OpenEvent?) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(event?.eid, event?.name) {
        withContext(Dispatchers.IO) {
            runCatching {
                if (event == null || !BuildConfig.WALLET_ENABLED) removePayShortcut(context)
                else publishPayShortcut(context, event)
            }
        }
    }
}

private fun publishPayShortcut(context: Context, event: OpenEvent) {
    val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(EXTRA_OPEN_PAY, true)
    val label = "Pay · ${event.name}"
    val shortcut = ShortcutInfoCompat.Builder(context, PAY_SHORTCUT_ID)
        .setShortLabel(label)
        .setLongLabel(label)
        .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
        .setIntent(intent)
        .build()
    ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
}

/** Removes the pay shortcut (no live event, wallet off, or sign-out). Safe to call any time. */
fun removePayShortcut(context: Context) {
    ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(PAY_SHORTCUT_ID))
}
