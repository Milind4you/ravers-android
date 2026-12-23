package com.ravers.app.features.planner

import com.ravers.app.features.onboarding.tourSpot
import com.ravers.app.features.onboarding.TourSpot
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ravers.app.app.AppSession
import com.ravers.app.app.AppTab
import com.ravers.app.app.Route
import com.ravers.app.core.components.BunnyPose
import com.ravers.app.core.components.RaveBunny3d
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvHeaderIconButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.features.party.doorsDay
import com.ravers.app.features.party.scheduledDate
import com.ravers.app.services.PlannerReply
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** The tabs that show the planner button at the top right. */
val PLANNER_TABS = setOf(AppTab.Party, AppTab.Home, AppTab.Vault)

private val MARK_REST = 48.dp
private val MARK_HERO = 168.dp
private val MARK_CHAT = 72.dp
private const val TURN = (2 * PI).toFloat()
/** About 40 frames a second: a screen at 60 or more skips every other one or two. */
private const val BUTTON_FRAME_NS = 24_000_000L

/**
 * The AI planner button and the panel it grows into. One Rave bunny is drawn for both: it jumps out
 * of the button, spins around once and lands at the top of the panel, while the panel opens as a circle
 * from the button. Sits above the tabs so it stays put while a page scrolls.
 */
@Composable
fun PlannerHost(session: AppSession, onTabRoot: Boolean) {
    val planner = session.planner
    val visible = onTabRoot && planner.buttonHidden[session.selectedTab] != true
    val haptics = rememberHaptics()
    val open = planner.isOpen
    val reduced = LocalReducedMotion.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val voice = remember { PlannerVoice(context.applicationContext) }
    DisposableEffect(voice) { onDispose { voice.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { voice.cancel(); voice.hush() }

    val progress = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open) {
        if (!open) { focus.clearFocus(); voice.cancel(); voice.hush() }
        progress.animateTo(if (open) 1f else 0f, RvMotion.springSpec(reduced, dampingRatio = 0.9f, stiffness = if (open) 170f else 320f))
    }
    val chat by animateFloatAsState(if (planner.lines.isEmpty()) 0f else 1f, RvMotion.spring(), label = "chat")
    val shown by animateFloatAsState(if (visible || open) 1f else 0f, RvMotion.tween(RvMotion.MICRO), label = "planner button")

    // The bunny moves the whole time it can be seen: it bops in the button, and while the planner is open it
    // also listens, thinks and talks. In the small button half the frames are enough, which saves battery.
    val bunny = remember { BunnyMotion() }
    LaunchedEffect(open, visible, reduced) {
        if (reduced) { bunny.reset(); return@LaunchedEffect }
        if (!open && !visible) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            if (!open && now - last < BUTTON_FRAME_NS) continue
            bunny.step(
                ((now - last) / 1e9f).coerceAtMost(0.05f),
                listening = open && voice.listening, level = voice.level, thinking = open && planner.sending, speaking = open && voice.speaking,
            )
            last = now
        }
    }
    LaunchedEffect(planner.lines.size) { if (open && !reduced && planner.lines.lastOrNull()?.reply != null) bunny.cheer() }
    val pose = {
        val p = progress.value.coerceIn(0f, 1f)
        val arc = if (reduced) 0f else sin(p * PI.toFloat())
        val b = bunny.pose
        // On the way it spins around once and jumps.
        b.copy(
            yaw = b.yaw + if (reduced) 0f else p * TURN,
            hop = b.hop + arc * 0.2f,
            perk = maxOf(b.perk, arc),
            glow = b.glow * p,
        )
    }

    Box(Modifier.fillMaxSize()) {
        val alive by remember { androidx.compose.runtime.derivedStateOf { progress.value > 0.001f } }
        if (open || alive) {
            Panel(session, voice, open, { progress.value }, onClose = { planner.isOpen = false })
        }
        // The app tour's bunny jumps to this place, before the button is back.
        Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = RvSpace.s, end = RvSpace.gutter).size(RvSpace.touch).tourSpot(TourSpot.Button))
        // The button is only a place to tap: the bunny drawn over it is all there is to see.
        if ((visible || shown > 0f) && !open) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = RvSpace.s, end = RvSpace.gutter)
                    .graphicsLayer {
                        alpha = shown * (1f - progress.value.coerceIn(0f, 1f))
                        translationY = slideAway(shown, reduced)
                    }
                    .size(RvSpace.touch)
                    .pressable(enabled = visible, pressedScale = 0.94f, focusShape = CircleShape) { haptics.tick(); planner.isOpen = true; session.tour.pressed(TourSpot.Button) }
                    .clearAndSetSemantics { if (visible) { contentDescription = "Rave Bunny"; role = Role.Button } },
            )
        }
        if (shown > 0f || alive) {
            Box(Modifier.fillMaxSize().statusBarsPadding()) {
                RaveBunny3d(
                    pose,
                    Modifier
                        .layout { measurable, constraints ->
                            val p = progress.value
                            val hero = lerp(MARK_HERO.toPx(), MARK_CHAT.toPx(), chat)
                            val side = lerp(MARK_REST.toPx(), hero, p).coerceAtLeast(1f)
                            // The canvas has room around the bunny, so it is larger than the bunny's own size.
                            val canvas = side * BunnyPose.ROOM
                            val px = canvas.roundToInt()
                            val placeable = measurable.measure(Constraints.fixed(px, px))
                            val w = constraints.maxWidth
                            val fromX = w - RvSpace.gutter.toPx() - RvSpace.touch.toPx() / 2
                            val fromY = RvSpace.s.toPx() + RvSpace.touch.toPx() / 2
                            val toY = lerp((RvSpace.touch + RvSpace.l).toPx() + hero / 2, RvSpace.s.toPx() + hero / 2, chat)
                            layout(w, constraints.maxHeight) {
                                placeable.place((lerp(fromX, w / 2f, p) - canvas / 2).roundToInt(), (lerp(fromY, toY, p) - canvas / 2).roundToInt())
                            }
                        }
                        .graphicsLayer {
                            alpha = shown
                            translationY = slideAway(shown, reduced)
                        },
                )
            }
        }
    }
}

/** How far up the button sits while it leaves: it slides up as it fades. Still under reduced motion. */
private fun GraphicsLayerScope.slideAway(shown: Float, reduced: Boolean): Float =
    if (reduced) 0f else (shown - 1f) * RvSpace.touch.toPx()

@Composable
private fun Panel(session: AppSession, voice: PlannerVoice, open: Boolean, progress: () -> Float, onClose: () -> Unit) {
    val planner = session.planner
    val context = LocalContext.current
    val profile = session.profile.profile
    val city = profile?.city.orEmpty()
    val genres = profile?.genres.orEmpty()
    var draft by rememberSaveable { mutableStateOf("") }

    // Only a question that was spoken is answered out loud.
    fun send(text: String, spoken: Boolean = false) {
        voice.hush()
        voice.clearError()
        val sent = planner.send(text, city, genres) { if (spoken && planner.isOpen) voice.speak(it) }
        if (sent) draft = ""
    }
    val sendSpoken by rememberUpdatedState<(String) -> Unit> { heard ->
        // Keep the words if they could not be sent, so nothing said is lost.
        draft = heard
        send(heard, spoken = true)
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.listen { sendSpoken(it) } else voice.denied()
    }
    fun talk() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            voice.listen { sendSpoken(it) }
        } else mic.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun go(route: Route) {
        onClose()
        session.navigators.getValue(session.selectedTab).push(route)
    }

    BackHandler(enabled = open) { if (voice.listening) voice.cancel() else onClose() }

    val path = remember { Path() }
    Box(
        Modifier
            .fillMaxSize()
            .drawWithContent {
                // A circle that opens from the button until it covers the farthest corner.
                val p = progress().coerceIn(0f, 1f)
                if (p >= 0.999f) { drawContent(); return@drawWithContent }
                val c = Offset(size.width - 40.dp.toPx(), 56.dp.toPx())
                val r = hypot(size.width, size.height) * p
                path.rewind()
                path.addOval(Rect(c, r))
                clipPath(path) { this@drawWithContent.drawContent() }
            }
            .background(Rv.Background)
            // Nothing under the panel can be tapped, and a tap on empty space stops the voice.
            .pointerInput(voice) { detectTapGestures { voice.hush() } }
            .semantics { paneTitle = "Rave Bunny" },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .graphicsLayer { alpha = ((progress() - 0.45f) / 0.55f).coerceIn(0f, 1f) },
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(top = RvSpace.s), horizontalArrangement = Arrangement.End) {
                RvHeaderIconButton(RvIcons.Close, "Close Rave Bunny", onClose)
            }
            if (planner.lines.isEmpty()) {
                val next = session.vault.tickets.filter { it.isActive && it.event.doorsDay >= java.time.LocalDate.now() }.minByOrNull { it.event.scheduledDate }?.event?.name
                Welcome(starters(session.selectedTab, city, next), Modifier.weight(1f)) { send(it) }
            } else {
                Chat(planner, Modifier.weight(1f), onSend = { send(it) }, onRoute = ::go)
            }
            voice.error?.let { Text(it, style = RvType.caption, color = Rv.TextMuted, modifier = Modifier.padding(horizontal = RvSpace.gutter).semantics { liveRegion = LiveRegionMode.Polite }) }
            Composer(
                draft = draft,
                onDraft = { draft = it.take(PLANNER_MESSAGE_MAX); voice.clearError() },
                voice = voice,
                busy = planner.sending,
                onTalk = ::talk,
                onSend = { send(draft) },
            )
        }
    }
}

/** Rises into place with a short delay per [step], once. */
@Composable
private fun Modifier.arrive(fresh: Boolean, step: Int): Modifier {
    val still = !fresh || LocalReducedMotion.current
    val shown = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (shown.value < 1f) { delay(step * 70L); shown.animateTo(1f, RvMotion.springSpec(false, dampingRatio = 0.9f, stiffness = 260f)) }
    }
    return graphicsLayer { alpha = shown.value.coerceIn(0f, 1f); translationY = (1f - shown.value) * 18.dp.toPx() }
}

@Composable
private fun Welcome(starters: List<String>, modifier: Modifier, onPick: (String) -> Unit) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = RvSpace.gutter),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Spacer(Modifier.height(MARK_HERO + RvSpace.l))
        Text("Hi, I’m Rave Bunny", style = RvType.displayL, color = Rv.Text, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Text(
            "I can plan your night. Ask for a party, an outfit or people to go with.",
            style = RvType.body,
            color = Rv.TextMuted,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(RvSpace.s))
        starters.forEach { s -> SelectChip(s, false, role = Role.Button) { onPick(s) } }
    }
}

@Composable
private fun Chat(planner: PlannerStore, modifier: Modifier, onSend: (String) -> Unit, onRoute: (Route) -> Unit) {
    val list = rememberLazyListState()
    val count = planner.lines.size
    val seen = remember { (if (count == 1) emptyList() else planner.lines.map { it.id }).toMutableSet() }
    LaunchedEffect(count, planner.sending, planner.error) {
        // A new answer starts at its first line; anything else follows the end of the chat.
        val last = planner.lines.lastOrNull() ?: return@LaunchedEffect
        if (last.reply != null) list.animateScrollToItem(planner.lines.lastIndex)
        else list.animateScrollToItem(planner.lines.size)
    }
    LazyColumn(
        modifier.fillMaxWidth().padding(top = RvSpace.xl),
        state = list,
        contentPadding = PaddingValues(horizontal = RvSpace.gutter, vertical = RvSpace.m),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        items(planner.lines, key = { it.id }, contentType = { it.reply == null }) { line ->
            val reply = line.reply
            // Only a line that has just arrived moves in. Scrolling back does not replay it.
            val fresh = remember { line.id !in seen }
            LaunchedEffect(line.id) { seen += line.id }
            if (reply == null) {
                Box(Modifier.fillMaxWidth().arrive(fresh, 0), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        line.text,
                        style = RvType.body,
                        color = Rv.Text,
                        modifier = Modifier.padding(start = 48.dp).clip(RvRadius.shapeCard).background(Rv.Surface2).padding(horizontal = RvSpace.l, vertical = RvSpace.m),
                    )
                }
            } else {
                Reply(planner, reply, latest = line.id == planner.lines.last().id, fresh, onSend, onRoute)
            }
        }
        item(key = "state", contentType = "state") {
            val error = planner.error
            Box(Modifier.fillMaxWidth().heightIn(min = 1.dp)) {
                if (planner.sending) {
                    Text("Looking at what's on…", style = RvType.label, color = Rv.TextMuted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                } else if (error != null) {
                    RvBanner(error, actionTitle = "Retry", onAction = planner::retry)
                }
            }
        }
    }
}

@Composable
private fun Reply(planner: PlannerStore, reply: PlannerReply, latest: Boolean, fresh: Boolean, onSend: (String) -> Unit, onRoute: (Route) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Text(reply.reply, style = RvType.body, color = Rv.Text, modifier = Modifier.arrive(fresh, 0).semantics { liveRegion = LiveRegionMode.Polite })
        var step = 1
        val parties = reply.partyIds.mapNotNull { PartyRepository.event(it) }
        parties.forEach { Box(Modifier.arrive(fresh, step++)) { PartyCard(it, onRoute) } }
        val products = reply.productIds.mapNotNull { id -> planner.shop.firstOrNull { it.id == id } }
        if (products.isNotEmpty()) {
            Text("What to wear", style = RvType.labelStrong, color = Rv.TextMuted, modifier = Modifier.arrive(fresh, step))
            products.forEach { p ->
                Box(Modifier.arrive(fresh, step++)) {
                    SuggestionRow(p.imageName, p.name, Fmt.rupees(p.price)) { onRoute(Route.ProductDetail(p, planner.shop.filter { it.id != p.id })) }
                }
            }
        }
        if (reply.crews.isNotEmpty()) {
            Text("Crews to join", style = RvType.labelStrong, color = Rv.TextMuted, modifier = Modifier.arrive(fresh, step))
            reply.crews.forEach { c ->
                val party = PartyRepository.event(c.partyId)?.name
                Box(Modifier.arrive(fresh, step++)) {
                    SuggestionRow(null, c.name, listOfNotNull(party, "${c.members} of ${c.maxMembers} in").joinToString(" · ")) { onRoute(Route.Crews(c.partyId)) }
                }
            }
        }
        if (latest && reply.suggestions.isNotEmpty()) {
            Row(Modifier.arrive(fresh, step).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap)) {
                reply.suggestions.forEach { s -> SelectChip(s, false, role = Role.Button) { onSend(s) } }
            }
        }
    }
}

@Composable
private fun PartyCard(event: Event, onRoute: (Route) -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RvRadius.shapeCard).border(1.dp, Rv.Hairline12, RvRadius.shapeCard).padding(RvSpace.m), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        SuggestionRow(event.imageName, event.name, "${Fmt.partyDate(event.date)} · ${listOf(event.venue, event.city).distinct().joinToString(", ")}") { onRoute(Route.EventDetail(event)) }
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            RvButton("See passes", { onRoute(Route.EventDetail(event)) }, variant = RvButtonVariant.Secondary, size = RvButtonSize.Small, fillWidth = false)
            RvButton("Crews", { onRoute(Route.Crews(event.id)) }, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, fillWidth = false)
        }
    }
}

@Composable
private fun SuggestionRow(image: String?, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = RvSpace.touch).pressable(focusShape = RvRadius.shapeThumb, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
    ) {
        Box(Modifier.size(56.dp).clip(RvRadius.shapeThumb).background(Rv.Surface2), contentAlignment = Alignment.Center) {
            if (image != null) RvImage(image, Modifier.fillMaxSize()) else Icon(RvIcons.of("person.3"), null, tint = Rv.TextMuted, modifier = Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = RvType.bodyStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = RvType.labelRegular, color = Rv.TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Composer(draft: String, onDraft: (String) -> Unit, voice: PlannerVoice, busy: Boolean, onTalk: () -> Unit, onSend: () -> Unit) {
    val listening = voice.listening
    val canSend = draft.isNotBlank() && !busy
    Column(Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.s), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.Bottom) {
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = RvSpace.touch)
                    .clip(RvRadius.shapeControl)
                    .background(Rv.Surface1)
                    .border(1.dp, Rv.Border, RvRadius.shapeControl)
                    .padding(RvSpace.m),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (listening) {
                    Text(voice.heard.ifEmpty { "Listening…" }, style = RvType.body, color = if (voice.heard.isEmpty()) Rv.TextMuted else Rv.Text, maxLines = 4)
                } else {
                    if (draft.isEmpty()) Text("Ask Rave Bunny", style = RvType.body, color = Rv.TextDim, maxLines = 1)
                    BasicTextField(
                        draft, onDraft,
                        maxLines = 4,
                        textStyle = RvType.body.copy(color = Rv.Text),
                        cursorBrush = SolidColor(Rv.Text),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Message to Rave Bunny" },
                    )
                }
            }
            // One button: talk when the box is empty, send when it is not, stop while listening.
            val talk = draft.isBlank()
            val enabled = listening || !busy
            val label = when { listening -> "Stop listening"; talk -> "Speak to Rave Bunny"; else -> "Send message" }
            Box(
                Modifier
                    .size(RvSpace.touch)
                    .clip(CircleShape)
                    .background(if (enabled) Rv.ButtonRed else Rv.Surface2)
                    .semantics { contentDescription = label }
                    .pressable(enabled = enabled, pressedScale = 0.94f, focusShape = CircleShape) {
                        when { listening -> voice.cancel(); talk -> onTalk(); else -> onSend() }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val icon = when { listening -> Icons.Filled.Stop; talk -> Icons.Outlined.Mic; else -> RvIcons.of("paperplane.fill") }
                Icon(icon, null, tint = if (enabled) Rv.OnRed else Rv.TextDim, modifier = Modifier.size(22.dp))
            }
        }
        Text("Rave Bunny is an AI on your phone. It can get things wrong.", style = RvType.caption, color = Rv.TextDim)
    }
}
