package com.ravers.app.features.wallet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RaveTokenSymbol
import com.ravers.app.core.components.pressable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.components.RaveTokenAmount
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.wallet.OpenEvent
import com.ravers.app.core.wallet.Purse
import kotlinx.coroutines.delay
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.time.Duration.Companion.hours

/*
 * Wallet entry points that live on other screens (AUDIT-2 §A3–A5): the Rave Tokens row on a Vault pass,
 * the event-detail card and split CTA, and the post-checkout LOAD prompt.
 *
 * Matching: an app [com.ravers.app.core.model.Event.id] IS the wallet `event_ref`
 * (`evt-void-frequency`, `hosted-rave-<uuid>`; CONTRACT §wallet.events), so a purse or open wallet
 * event belongs to an app event when `eventRef == event.id`.
 */

/** The wallet side of one app event: the user's purse (if any) and the open wallet event (if any). */
data class EventKicks(val purse: Purse?, val openEvent: OpenEvent?) {
    val eid: Long get() = purse?.eid ?: openEvent!!.eid

    /** Still accepting loads and payments. A purse's own status wins over the open-events list. */
    val isOpen: Boolean get() = purse?.isOpen ?: (openEvent != null)

    /** Rave Tokens left tonight that can be spent now. */
    val canPay: Boolean get() = purse != null && purse.isOpen && purse.balance > 0

    val startsAt: Instant? get() = openEvent?.startsAt?.let(::parseIso)
    val endsAt: Instant? get() = (purse?.endsAt ?: openEvent?.endsAt)?.let(::parseIso)
}

/** The wallet state for [eventRef], or null when it isn't a wallet event. Pure, for tests. */
fun kicksFor(eventRef: String, purses: List<Purse>, openEvents: List<OpenEvent>): EventKicks? {
    val purse = purses.firstOrNull { it.eventRef == eventRef }
    val open = openEvents.firstOrNull { it.eventRef == eventRef }
    return if (purse == null && open == null) null else EventKicks(purse, open)
}

/** The live window: from 2 h before the start until the end (AUDIT-2 §A1). */
fun isLiveWindow(now: Instant, startsAt: Instant, endsAt: Instant): Boolean =
    now >= startsAt - 2.hours && now < endsAt

private fun parseIso(iso: String): Instant? = runCatching { Instant.parse(iso) }.getOrNull()

/**
 * The wallet state for [eventRef], or null when the wallet is hidden (compile or server flag off)
 * or this isn't a wallet event. Never touches the wallet store with the flag off. Reads what is in
 * memory; the screen calls [WalletFreshness] once to load it.
 */
@Composable
fun rememberEventKicks(eventRef: String): EventKicks? {
    if (!walletVisible()) return null
    val store = LocalSession.current.wallet
    val purses = emptyList<Purse>() // Task 6: snapshot no longer has per-event purses
    val events = store.events
    return remember(eventRef, purses, events) { kicksFor(eventRef, purses, events) }
}

/**
 * Loads the wallet and open events once per screen when nothing current is in memory.
 * A no-op when the wallet is hidden.
 */
@Composable
fun WalletFreshness() {
    if (!walletVisible()) return
    val store = LocalSession.current.wallet
    LaunchedEffect(store) {
        if ((!store.isCurrent || store.events.isEmpty()) && !store.isLoading) store.refresh()
    }
}

/** The current time, ticking once a minute; enough for live-window checks. */
@Composable
fun rememberMinuteClock(): Instant {
    val now by produceState(Clock.System.now()) {
        while (true) {
            delay(60_000)
            value = Clock.System.now()
        }
    }
    return now
}

/** True while [kicks]'s event is live (start − 2 h … end) and the user holds spendable Rave Tokens. */
@Composable
fun rememberCanPayLive(kicks: EventKicks?, fallbackStart: Instant): Boolean {
    if (kicks == null || !kicks.canPay) return false
    val end = kicks.endsAt ?: return false
    val now = rememberMinuteClock()
    return isLiveWindow(now, kicks.startsAt ?: fallbackStart, end)
}

/**
 * The Rave Tokens row under a Vault pass: eyebrow + amount + PAY / LOAD while open, or
 * "Ended · N Rave Tokens expired" after close.
 */
@Composable
fun PassTokensRow(kicks: EventKicks, onPay: () -> Unit, onLoad: () -> Unit, modifier: Modifier = Modifier) {
    val purse = kicks.purse
    if (!kicks.isOpen) {
        val forfeited = purse?.forfeited ?: 0
        val ended = if (forfeited > 0) "Ended · ${RaveTokens.label(forfeited)} expired" else "Ended"
        Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Eyebrow(RaveTokens.WALLET, modifier = Modifier.weight(1f))
            Text(ended.uppercase(), style = RvType.monoS, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Eyebrow(RaveTokens.WALLET)
            val left = purse?.balance ?: 0
            if (left > 0) RaveTokenAmount(left)
            else Text("Skip the bar queue", style = RvType.bodyS, color = Rv.TextMuted, maxLines = 1)
        }
        if (kicks.canPay) {
            RvButton("PAY", onPay, Modifier.weight(0.8f), variant = RvButtonVariant.Primary, height = RvSpace.touch)
        }
        RvButton("LOAD", onLoad, Modifier.weight(0.8f), variant = RvButtonVariant.Secondary, leadingSymbol = "plus", height = RvSpace.touch)
    }
}

/** Event detail, open wallet event without a purse yet: invite a LOAD. */
@Composable
fun LoadTokensPromptCard(onLoad: () -> Unit, modifier: Modifier = Modifier, message: String = "Load Rave Tokens for this night — skip the bar queue") {
    RvCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Eyebrow(RaveTokens.WALLET, color = Rv.Red)
                Text(message, style = RvType.titleS, color = Rv.Text)
                Text("${RaveTokens.RATE_NOTE} · ${RaveTokens.EXPIRY_NOTE}", style = RvType.bodyS, color = Rv.TextDim)
            }
            RvButton("LOAD TOKENS", onLoad, variant = RvButtonVariant.Secondary, leadingSymbol = "plus", height = RvSpace.touch)
        }
    }
}


/** Vault header pill: the coin symbol and the Rave Tokens the user holds across open events. */
@Composable
fun RaveTokenBalancePill(tokens: Long, onClick: () -> Unit) {
    Row(
        Modifier
            .heightIn(min = RvSpace.touch)
            .clip(RoundedCornerShape(percent = 50))
            .pressable(onClickLabel = "Open Rave Tokens", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "${RaveTokens.label(tokens)}. Open Rave Tokens" }
            .padding(vertical = RvSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .clip(RoundedCornerShape(percent = 50))
                .background(Rv.Surface2)
                .border(1.dp, Rv.BorderStrong, RoundedCornerShape(percent = 50))
                .padding(start = RvSpace.xs, end = RvSpace.m, top = RvSpace.xs, bottom = RvSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            RaveTokenSymbol(28.dp)
            RaveTokenAmount(tokens, showSymbol = false, unitColor = Rv.TextMuted)
        }
    }
}
