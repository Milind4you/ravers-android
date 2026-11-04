package com.ravers.app.features.partner

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalMatches
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.Route
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.core.theme.RvGradient
import com.ravers.app.features.match.EmptyState
import com.ravers.app.features.match.RaverPortrait
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun PartnerView(goToProfile: () -> Unit = {}) {
    val store = LocalMatches.current
    val profile = LocalProfile.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        while (true) {
            store.load()
            delay(8000)
        }
    }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()).statusBarsPadding().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("FIND YOUR CREW", style = RvFont.system(28, FontWeight.Black), color = Rv.Text)
                    Text("Same music. New connections.", color = Rv.TextMuted)
                }
                Column(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Rv.Surface)
                        .plainClick { nav.push(Route.MatchesInbox) }
                        .padding(12.dp)
                        .semantics { contentDescription = "View matches, ${store.matches.size}" },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(RvIcons.of("person.2.fill"), null, tint = Rv.Red, modifier = Modifier.size(22.dp))
                    Text("${store.matches.size} matches", style = RvFont.system(12), color = Rv.Red)
                }
            }
            if (!profile.isLoading && (profile.ghostMode || profile.profile?.displayName.isNullOrEmpty())) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Let your crew find you", style = RvFont.system(17, FontWeight.SemiBold), color = Rv.Text)
                    Text(
                        "Complete your profile and turn off Ghost mode so other members can swipe on you.",
                        style = RvFont.system(13), color = Rv.TextMuted,
                    )
                    Text("Update my profile", style = RvFont.system(15, FontWeight.Bold), color = Rv.Red, modifier = Modifier.plainClick(onClick = goToProfile))
                }
            }
            store.errorMessage?.let { error ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(error, style = RvFont.system(13), color = Rv.TextMuted)
                    Text("Retry live discovery", color = Rv.Red, modifier = Modifier.plainClick { scope.launch { store.load() } })
                }
            }
            val matched = store.lastMatch
            if (matched != null) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Rv.Red.copy(alpha = 0.12f))
                        .plainClick {
                            store.lastMatch = null
                            nav.push(Route.Chat(matched))
                        }
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of("sparkles"), null, tint = Rv.Text, modifier = Modifier.size(18.dp))
                        Text("You matched with ${matched.name}", style = RvFont.system(17, FontWeight.SemiBold), color = Rv.Text)
                    }
                    Text("Chat unlocks 3 hours after matching. View your connection.", style = RvFont.system(13), color = Rv.Text)
                }
            } else {
                store.notice?.let { Text(it, style = RvFont.system(13), color = Rv.TextMuted) }
            }
            if (store.showingSamples) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(RvIcons.of("sparkles"), null, tint = Rv.Red, modifier = Modifier.size(13.dp))
                    Text("SAMPLE PROFILES", style = RvFont.system(11, FontWeight.Bold, mono = true).copy(letterSpacing = 1.sp), color = Rv.Red)
                }
                Text(
                    "Try swiping with sample ravers. Real profiles appear here when other members are discoverable.",
                    style = RvFont.system(13), color = Rv.TextMuted,
                )
            }
            val raver = store.topCandidate
            if (raver != null) {
                key(raver.id) {
                    SwipeRaverCard(
                        raver, store.isBusy,
                        onPass = { scope.launch { store.pass(raver) } },
                        onLike = { scope.launch { store.like(raver) } },
                    )
                }
            } else {
                EmptyState("waveform", "You're all caught up", "Check back for new ravers, or explore your matches.")
                Text(
                    "Try sample profiles again", color = Rv.Red,
                    modifier = Modifier.align(Alignment.CenterHorizontally).plainClick { store.resetSamplePasses() },
                )
            }
            if (store.isBusy) CircularProgressIndicator(color = Rv.Red, modifier = Modifier.align(Alignment.CenterHorizontally))
            Text(
                "Real connections need two right swipes. Messages unlock 3 hours after a mutual match.",
                style = RvFont.system(13), color = Rv.TextMuted,
            )
        }
    }
}

@Composable
private fun SwipeRaverCard(raver: RaverProfile, isBusy: Boolean, onPass: () -> Unit, onLike: () -> Unit) {
    val dragX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val threshold = with(density) { 80.dp.toPx() }
    val labelThreshold = with(density) { 30.dp.toPx() }

    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(420.dp)
                .offset { IntOffset(dragX.value.roundToInt(), 0) }
                .rotate(with(density) { dragX.value.toDp().value } / 24f)
                .clip(RoundedCornerShape(24.dp))
                .pointerInput(isBusy) {
                    if (isBusy) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            when {
                                dragX.value > threshold -> onLike()
                                dragX.value < -threshold -> onPass()
                            }
                            scope.launch { dragX.animateTo(0f) }
                        },
                        onDragCancel = { scope.launch { dragX.animateTo(0f) } },
                    ) { _, amount -> scope.launch { dragX.snapTo(dragX.value + amount) } }
                },
        ) {
            RaverPortrait(raver, Modifier.matchParentSize())
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.95f)),
                ),
            )
            Column(Modifier.align(Alignment.BottomStart).padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (abs(dragX.value) > labelThreshold) {
                    Text(
                        if (dragX.value > 0) "LIKE" else "PASS",
                        style = RvFont.system(28, FontWeight.Bold),
                        color = if (dragX.value > 0) Color.Green else Rv.Red,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        raver.name + if (raver.age > 0) ", ${raver.age}" else "",
                        style = RvFont.system(30, FontWeight.ExtraBold), color = Color.White,
                    )
                    if (raver.isDemo) {
                        Text(
                            "SAMPLE", style = RvFont.system(12, FontWeight.Bold), color = Color.White,
                            modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.15f)).padding(6.dp),
                        )
                    }
                }
                raver.city?.takeIf { it.isNotEmpty() }?.let { city ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of("mappin"), null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Text(city, style = RvFont.system(15), color = Color.White)
                    }
                }
                Text(raver.genres.joinToString(" · "), style = RvFont.system(15, FontWeight.Bold), color = Rv.Red)
                if (raver.artists.isNotEmpty()) Text(raver.artists.joinToString(" · "), style = RvFont.system(13), color = Color.White)
                if (raver.bio.isNotEmpty()) Text(raver.bio, style = RvFont.system(15), color = Color.White, maxLines = 4)
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SwipeAction("Pass ${raver.name}", "xmark", Rv.TextMuted, !isBusy, onPass)
            Text(
                "LEFT TO PASS\nRIGHT TO LIKE",
                style = RvFont.system(10, FontWeight.Bold, mono = true), color = Rv.TextMuted, textAlign = TextAlign.Center,
            )
            SwipeAction("Like ${raver.name}", "heart.fill", Rv.Red, !isBusy, onLike)
        }
    }
}

@Composable
private fun SwipeAction(label: String, icon: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(62.dp)
            .clip(CircleShape)
            .background(Rv.Surface)
            .border(1.dp, color.copy(alpha = 0.45f), CircleShape)
            .plainClick(enabled, onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(RvIcons.of(icon), null, tint = color, modifier = Modifier.size(26.dp)) }
}

@Composable
fun PartnerLockedView(goToStore: () -> Unit = {}, goToParties: () -> Unit = {}) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Rv.Background)
            .background(Brush.radialGradient(listOf(Rv.Red.copy(alpha = 0.28f), Color.Transparent), center = Offset(540f, 0f), radius = 1140f)),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).statusBarsPadding()
                .padding(horizontal = 24.dp).padding(top = 44.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            // Emblem
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                RvImage(
                    "subscription-logo",
                    Modifier.size(180.dp).shadow(26.dp, CircleShape, ambientColor = Rv.Red.copy(alpha = 0.55f), spotColor = Rv.Red.copy(alpha = 0.55f)),
                    contentScale = ContentScale.Fit,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("RAVERS PLUS", style = RvFont.system(13, FontWeight.ExtraBold, mono = true).copy(letterSpacing = 4.sp), color = Rv.Red)
                    Text(
                        "MEMBERS ONLY",
                        style = RvFont.system(9, FontWeight.ExtraBold, mono = true).copy(letterSpacing = 1.5.sp),
                        color = Rv.Text,
                        modifier = Modifier.clip(CircleShape).background(Rv.Red.copy(alpha = 0.18f))
                            .border(1.dp, Rv.Red.copy(alpha = 0.5f), CircleShape).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            // Perks
            val cardShape = RoundedCornerShape(22.dp)
            Column(Modifier.fillMaxWidth().clip(cardShape).background(Rv.Surface).border(1.dp, Rv.Border, cardShape).padding(18.dp)) {
                PerkRow("waveform", "Taste-matched crew", "Paired on the music you live in, never on a photo grid.")
                PerkDivider()
                PerkRow("antenna", "See who's on the same floor", "Spot ravers heading to the exact parties you hold passes for.")
                PerkDivider()
                PerkRow("bubble.left.and.bubble.right.fill", "Frequency chats", "Lock in your crew and a meet point before the doors open.")
                PerkDivider()
                PerkRow("checkmark.seal.fill", "Verified ravers only", "Everyone here has bought a drop or booked a pass. Real people, real floors.")
            }
            // Unlock card
            Column(
                Modifier.fillMaxWidth().clip(cardShape).background(Rv.Surface.copy(alpha = 0.6f))
                    .border(1.dp, Rv.Red.copy(alpha = 0.25f), cardShape).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("UNLOCK RAVE SYNC", style = RvFont.system(11, FontWeight.ExtraBold, mono = true).copy(letterSpacing = 2.5.sp), color = Rv.Red)
                val btn = RoundedCornerShape(16.dp)
                Box(
                    Modifier.fillMaxWidth().height(54.dp)
                        .shadow(16.dp, btn, ambientColor = Rv.Red.copy(alpha = 0.4f), spotColor = Rv.Red.copy(alpha = 0.4f))
                        .clip(btn).background(RvGradient.redCTA).plainClick(onClick = goToStore),
                    contentAlignment = Alignment.Center,
                ) { Text("Buy a drop", style = RvFont.system(16, FontWeight.Bold), color = Color.White) }
                Box(
                    Modifier.fillMaxWidth().height(54.dp).border(1.5.dp, Rv.Red.copy(alpha = 0.6f), btn).clip(btn).plainClick(onClick = goToParties),
                    contentAlignment = Alignment.Center,
                ) { Text("Book a party pass", style = RvFont.system(16, FontWeight.Bold), color = Rv.Red) }
            }
            Text(
                "MEMBERSHIP IS EARNED, NOT SOLD SEPARATELY",
                style = RvFont.system(10, FontWeight.ExtraBold, mono = true).copy(letterSpacing = 1.5.sp),
                color = Rv.TextMuted.copy(alpha = 0.7f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PerkDivider() = HorizontalDivider(Modifier.padding(vertical = 14.dp), color = Color.White.copy(alpha = 0.06f))

@Composable
private fun PerkRow(icon: String, title: String, subtitle: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(width = 30.dp, height = 22.dp), contentAlignment = Alignment.Center) {
            Icon(
                if (icon == "antenna") Icons.Filled.SettingsInputAntenna else RvIcons.of(icon), null,
                tint = Rv.Red, modifier = Modifier.size(18.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = RvFont.system(15, FontWeight.Bold), color = Color.White)
            Text(subtitle, style = RvFont.system(13, FontWeight.Medium).copy(fontSize = 12.5.sp), color = Rv.TextMuted)
        }
    }
}
