package com.ravers.app.features.party

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalShowVaultPasses
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.EventFallbackBrush
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.HeldPass
import com.ravers.app.core.model.Pass
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.checkout.TicketCheckoutFlowView
import com.ravers.app.features.vault.VaultTab
import kotlinx.datetime.Clock

@Composable
fun EventDetailView(event: Event) {
    val nav = LocalNavigator.current
    val vault = LocalVault.current
    val showVaultPasses = LocalShowVaultPasses.current
    var isSaved by rememberSaveable { mutableStateOf(false) }
    var showBooking by rememberSaveable { mutableStateOf(false) }

    val savedTicket = vault.ticket(event.id)
    val hasPass = savedTicket != null
    val availableTiers: List<Pass> =
        if (event.passes.isEmpty()) listOf(Pass("general", "General admission", "Entry", event.fromPrice))
        else event.passes.filter { (it.remaining ?: 1) > 0 }.sortedBy { it.price }
    val ended = event.date <= Clock.System.now()

    fun openPasses() {
        if (showVaultPasses != null) showVaultPasses() else nav.push(Route.Vault(VaultTab.Passes))
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                // Hero
                Box(Modifier.fillMaxWidth().height(240.dp)) {
                    RvImage(event.imageName, Modifier.matchParentSize(), fallback = { Box(it.background(EventFallbackBrush)) })
                    Box(
                        Modifier.matchParentSize().background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.55f),
                                0.35f to Color.Transparent,
                                0.7f to Color.Transparent,
                                1f to Rv.Background,
                            ),
                        ),
                    )
                    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        CircleIconButton("chevron.left", tint = Rv.Text, background = Color.Black.copy(alpha = 0.45f)) { nav.pop() }
                        Spacer(Modifier.weight(1f))
                        CircleIconButton(
                            if (isSaved) "bookmark.fill" else "bookmark",
                            tint = if (isSaved) Rv.Red else Rv.Text,
                            background = Color.Black.copy(alpha = 0.45f),
                        ) { isSaved = !isSaved }
                    }
                }
                Column(
                    Modifier.padding(horizontal = 18.dp).padding(bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    // Date + time
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            Fmt.dateBadge(event.date),
                            style = RvFont.system(11, FontWeight.Bold, mono = true).copy(letterSpacing = 1.sp),
                            color = Rv.Text,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                                .padding(horizontal = 11.dp, vertical = 7.dp),
                        )
                        Spacer(Modifier.weight(1f))
                        if (event.startTimeText != null && event.endTimeText != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(RvIcons.of("clock"), null, tint = Rv.TextMuted, modifier = Modifier.size(13.dp))
                                Text(
                                    "${event.startTimeText} TO ${event.endTimeText}",
                                    style = RvFont.system(12, FontWeight.Bold, mono = true).copy(letterSpacing = 0.5.sp),
                                    color = Rv.TextMuted,
                                )
                            }
                        }
                    }
                    Text(event.name, style = RvFont.system(32, FontWeight.Black), color = Rv.Text)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of("mappin.and.ellipse"), null, tint = Rv.Red, modifier = Modifier.size(14.dp))
                        Text(
                            event.distanceKm?.let { "${event.venue} · ${"%.1f".format(it)} km away" } ?: "${event.venue}, ${event.city}",
                            style = RvFont.system(13, FontWeight.Medium), color = Rv.TextMuted,
                        )
                    }
                    savedTicket?.let { ticket ->
                        val code = ticket.code
                        if (ticket.isActive && code != null) {
                            PassActiveCard(HeldPass(ticket.tier.name, ticket.quantity, code))
                        } else {
                            Text("${ticket.statusLabel}. View this booking under Vault → Passes.", style = RvFont.system(15), color = Rv.TextMuted)
                        }
                    }
                    if (event.lineup.isNotEmpty()) LineupSection(event)
                    event.about?.let { AboutSection(event, it) }
                    EventChatEntry(enabled = savedTicket?.grantsEventChat == true) { nav.push(Route.EventChat(event)) }
                }
            }
        }
        // Pass bar
        val title = when {
            savedTicket != null -> "VIEW IN VAULT · PASSES"
            ended -> "EVENT ENDED"
            availableTiers.isEmpty() -> "SOLD OUT"
            else -> "GET PASS · FROM ₹${availableTiers.first().price}"
        }
        val enabled = hasPass || !(availableTiers.isEmpty() || ended || vault.isBusy)
        Box(Modifier.fillMaxWidth().background(Color(0xFF111114).copy(alpha = 0.96f)).navigationBarsPadding()) {
            val shape = RoundedCornerShape(16.dp)
            Row(
                Modifier
                    .padding(horizontal = 18.dp)
                    .padding(top = 10.dp, bottom = 8.dp)
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(shape)
                    .background(if (hasPass) Rv.Surface else Rv.Red)
                    .border(1.dp, if (hasPass) Rv.Border else Color.Transparent, shape)
                    .alpha(if (enabled) 1f else 0.5f)
                    .plainClick(enabled) { if (hasPass) openPasses() else showBooking = true },
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(RvIcons.of(if (hasPass) "checkmark.circle.fill" else "ticket.fill"), null, tint = Color.White, modifier = Modifier.size(18.dp))
                Text(title, style = RvFont.system(15, FontWeight.ExtraBold).copy(letterSpacing = 0.8.sp), color = Color.White)
            }
        }
    }

    FullScreenCover(showBooking, onDismiss = { showBooking = false }) {
        TicketCheckoutFlowView(
            event, availableTiers,
            onFinish = { showBooking = false },
            onCompleted = {
                showBooking = false
                openPasses()
            },
        )
    }
}

@Composable
private fun PassActiveCard(pass: HeldPass) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Rv.Red.copy(alpha = 0.10f)).border(1.dp, Rv.Red.copy(alpha = 0.55f), shape).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(Rv.Red), contentAlignment = Alignment.Center) {
            Icon(RvIcons.of("qrcode"), null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("PASS ACTIVE", style = RvFont.system(13, FontWeight.ExtraBold).copy(letterSpacing = 0.5.sp), color = Rv.Text)
            Text(
                "${pass.tierName} · ${pass.entries} entry · ${pass.code}",
                style = RvFont.system(11, FontWeight.Medium, mono = true), color = Rv.TextMuted, maxLines = 1,
            )
        }
        Text("SHOW\nQR", style = RvFont.system(11, FontWeight.Bold), color = Rv.Text, textAlign = TextAlign.End)
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(text, style = RvFont.system(18, FontWeight.ExtraBold).copy(letterSpacing = 0.5.sp), color = Rv.Text)
}

@Composable
private fun LineupSection(event: Event) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("LINEUP")
        val shape = RoundedCornerShape(18.dp)
        Column(Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Color.White.copy(alpha = 0.08f), shape).padding(horizontal = 16.dp)) {
            event.lineup.forEachIndexed { index, slot ->
                Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Text(slot.time, style = RvFont.system(12, FontWeight.Bold, mono = true), color = Rv.TextMuted, modifier = Modifier.width(44.dp))
                    Text(
                        slot.artist,
                        style = RvFont.system(14, if (slot.isHeadline) FontWeight.ExtraBold else FontWeight.Normal),
                        color = Rv.Text,
                    )
                }
                if (index < event.lineup.lastIndex) HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
            }
        }
    }
}

@Composable
private fun AboutSection(event: Event, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionHeader(event.aboutTitle)
        Text(text, style = RvFont.system(14).copy(lineHeight = 21.sp), color = Rv.TextMuted)
        event.goingCount?.let { going ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Row {
                    repeat(3) { i ->
                        Box(
                            Modifier
                                .offset(x = (-10 * i).dp)
                                .zIndex((3 - i).toFloat())
                                .size(28.dp)
                                .border(2.dp, Rv.Background, CircleShape)
                                .clip(CircleShape)
                                .background(Brush.verticalGradient(listOf(Rv.Red, Rv.RedDeep))),
                            contentAlignment = Alignment.Center,
                        ) { Icon(RvIcons.of("person.fill"), null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(13.dp)) }
                    }
                }
                Row(Modifier.offset(x = (-20).dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(RvIcons.of("person.2.fill"), null, tint = Rv.TextMuted, modifier = Modifier.size(13.dp))
                    Text("$going going", style = RvFont.system(13, FontWeight.SemiBold), color = Rv.TextMuted)
                }
            }
        }
    }
}

@Composable
private fun EventChatEntry(enabled: Boolean, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Rv.Surface).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(RvIcons.of("bubble.left.and.bubble.right.fill"), null, tint = Rv.Text, modifier = Modifier.size(18.dp))
            Text("EVENT GROUP", style = RvFont.system(17, FontWeight.SemiBold), color = Rv.Text)
        }
        Text(
            if (enabled) "Meet the other ticket holders heading to this event."
            else "Buy a ticket to join this event's group. Your access opens after payment is confirmed.",
            style = RvFont.system(15), color = Rv.TextMuted,
        )
        Row(
            Modifier.alpha(if (enabled) 1f else 0.4f).plainClick(enabled, onOpen),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(RvIcons.of("person.3.fill"), null, tint = Rv.Red, modifier = Modifier.size(18.dp))
            Text("Open event group", style = RvFont.system(15, FontWeight.Bold), color = Rv.Red)
        }
    }
}
