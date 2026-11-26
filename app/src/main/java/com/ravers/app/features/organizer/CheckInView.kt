package com.ravers.app.features.organizer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.CheckInReply
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.till.QrScanner
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.services.OrganizerService
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant

/** What the door sees after a scan. */
sealed interface CheckInLook {
    /** Let [people] in. */
    data class Admit(val people: Int, val pass: String?, val holder: String?) : CheckInLook
    /** Don't let them in: [title] big, [detail] under it. */
    data class Refuse(val title: String, val detail: String?) : CheckInLook
}

fun peopleLabel(n: Int) = if (n == 1) "1 PERSON" else "$n PEOPLE"

/** Turns a `ticket_check_in` reply into the door's answer. */
fun checkInLook(reply: CheckInReply): CheckInLook {
    if (reply.ok) return CheckInLook.Admit(reply.quantity ?: 1, reply.pass, reply.holder)
    val who = listOfNotNull(reply.pass, reply.quantity?.let { "admits ${peopleLabel(it).lowercase()}" }).joinToString(" · ")
        .ifEmpty { null }
    return when (reply.code) {
        "ALREADY_USED" -> CheckInLook.Refuse(
            "ALREADY USED",
            listOfNotNull(reply.usedAt?.let { runCatching { "Scanned in at ${Fmt.time(Instant.parse(it))}" }.getOrNull() }, who)
                .joinToString(" · ").ifEmpty { null },
        )
        "WRONG_PARTY" -> CheckInLook.Refuse("WRONG PARTY", reply.party?.let { "This pass is for $it." })
        "NOT_PAID" -> CheckInLook.Refuse("NOT PAID", "This booking hasn't been paid. Don't let them in on it.")
        "CANCELLED" -> CheckInLook.Refuse("CANCELLED", "This pass was cancelled and refunded.")
        "NOT_FOUND" -> CheckInLook.Refuse("NOT A PASS", "That code isn't a RAVERS pass.")
        "NOT_ADMIN" -> CheckInLook.Refuse("NOT ALLOWED", "Only this party's organizers can check guests in.")
        else -> CheckInLook.Refuse("TRY AGAIN", WalletMessages.forCode(reply.code ?: "BAD_REQUEST"))
    }
}

/** Route.OrganizerCheckIn: scan guests' pass QRs at party [eid]; each pass works once and admits its quantity. */
@Composable
fun CheckInView(eid: Int) {
    val nav = LocalNavigator.current
    val session = LocalSession.current
    val haptics = rememberHaptics()
    val service = remember(session.userID) { OrganizerService(session.userID) }
    val partyName = session.organizer.overview?.parties?.firstOrNull { it.eid == eid }?.name
    var look by remember { mutableStateOf<CheckInLook?>(null) }
    var busy by remember { mutableStateOf(false) }
    var admitted by remember { mutableStateOf<Int?>(null) }
    var expected by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(eid) {
        val r = service.checkInStats(eid)
        if (r is WalletResult.Approved && r.value.ok) { admitted = r.value.admitted; expected = r.value.expected }
    }

    fun scanned(code: String) {
        if (busy || look != null) return
        busy = true
        session.scope.launch {
            val next = when (val r = service.checkIn(code, eid)) {
                is WalletResult.Approved -> {
                    r.value.admitted?.let { admitted = it }
                    r.value.expected?.let { expected = it }
                    checkInLook(r.value)
                }
                is WalletResult.Declined -> checkInLook(CheckInReply(ok = false, code = r.code))
                is WalletResult.Failure -> CheckInLook.Refuse("TRY AGAIN", WalletMessages.forFailure(r.kind))
            }
            if (next is CheckInLook.Admit) haptics.confirm() else haptics.reject()
            look = next
            busy = false
        }
    }

    BackHandler(enabled = look != null) { look = null }

    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        val current = look
        if (current == null) {
            QrScanner(active = !busy, onCode = ::scanned)
            if (busy) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { RvLoader(height = 36.dp, barWidth = 5.dp) }
        } else {
            CheckInResult(current, Modifier.fillMaxSize())
        }
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(RvSpace.gutter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            CircleIconButton("xmark", contentDescription = "Close check-in") { nav.pop() }
            Column(Modifier.weight(1f)) {
                Text("CHECK IN", style = RvType.titleM, color = Rv.Text)
                partyName?.let { Text(it, style = RvType.bodyS, color = Rv.TextMuted, maxLines = 1) }
            }
            admitted?.let { a ->
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(expected?.let { "$a / $it" } ?: "$a", style = RvType.titleM, color = Rv.Text)
                    Eyebrow("Inside", color = Rv.TextMuted)
                }
            }
        }
        if (current != null) {
            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(RvSpace.gutter)) {
                RvButton("SCAN NEXT", onClick = { look = null }, leadingSymbol = "qrcode")
            }
        }
    }
}

@Composable
private fun CheckInResult(look: CheckInLook, modifier: Modifier) {
    val admit = look is CheckInLook.Admit
    val tint = if (admit) Rv.Success else Rv.Red
    Column(
        modifier.background(tint.copy(alpha = 0.14f)).padding(horizontal = RvSpace.gutter)
            .semantics { liveRegion = LiveRegionMode.Assertive },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(96.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
            Icon(RvIcons.of(if (admit) "checkmark" else "xmark"), null, tint = Rv.Background, modifier = Modifier.size(48.dp))
        }
        Spacer(Modifier.height(RvSpace.xl))
        when (look) {
            is CheckInLook.Admit -> {
                Eyebrow("Let in", color = tint)
                Text(peopleLabel(look.people), style = RvType.displayXL, color = Rv.Text, textAlign = TextAlign.Center)
                listOfNotNull(look.holder, look.pass).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = RvType.titleS, color = Rv.TextMuted, textAlign = TextAlign.Center)
                }
            }
            is CheckInLook.Refuse -> {
                Eyebrow("Don't let in", color = tint)
                Text(look.title, style = RvType.displayL, color = Rv.Text, textAlign = TextAlign.Center)
                look.detail?.let { Text(it, style = RvType.bodyS, color = Rv.TextMuted, textAlign = TextAlign.Center) }
            }
        }
        Spacer(Modifier.height(120.dp))
    }
}
