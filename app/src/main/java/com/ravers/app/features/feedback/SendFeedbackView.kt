package com.ravers.app.features.feedback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.Chip
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Route.Feedback, from Profile: a topic, stars if you like, a message, and what you sent before. */
@Composable
fun SendFeedbackView() {
    val session = LocalSession.current
    val nav = LocalNavigator.current
    SendFeedbackScreen(session.feedback, session.scope, onBack = { nav.pop() })
}

/** [scope] outlives the screen, so leaving it doesn't cut off a message that is being sent. */
@Composable
internal fun SendFeedbackScreen(store: FeedbackStore, scope: CoroutineScope, onBack: () -> Unit) {
    var sent by rememberSaveable { mutableStateOf(false) }
    val haptics = rememberHaptics()
    LaunchedEffect(store) { store.loadMine() }
    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        RvTopBar(onBack = onBack, title = "Send feedback")
        Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = RvSpace.gutter).padding(top = RvSpace.s, bottom = RvSpace.xxl).navigationBarsPadding(),
            ) {
                if (sent) Thanks { sent = false } else Form(store) {
                    scope.launch {
                        if (store.submit()) {
                            haptics.confirm()
                            sent = true
                            store.loadMine()
                        } else haptics.reject()
                    }
                }
                store.mine?.takeIf { it.isNotEmpty() }?.let { mine ->
                    RvSectionHeader("What you sent")
                    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) { mine.forEach { MineCard(it) } }
                }
                store.loadProblem?.let {
                    RvBanner(it, Modifier.padding(top = RvSpace.xl), actionTitle = "Retry", onAction = { scope.launch { store.loadMine() } })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Form(store: FeedbackStore, onSend: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xl)) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Text("What's on your mind?", style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
            Text("Something broken, something missing or something you love. The team reads every message.", style = RvType.body, color = Rv.TextMuted)
        }
        Column {
            Text("What is it about?", style = RvType.label, color = Rv.TextMuted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                FeedbackTopic.entries.forEach { t -> SelectChip(t.label, store.topic == t, role = Role.RadioButton) { store.topic = t } }
            }
        }
        Column {
            Text("Rate it, if you like", style = RvType.label, color = Rv.TextMuted)
            StarPicker(store.rating) { store.rating = it }
        }
        RvTextField(
            store.message, { store.message = it },
            label = "Message", placeholder = "Tell us what happened", error = store.problem, enabled = !store.sending,
            helper = "Your app version and phone model go along, so we can find the problem.",
            singleLine = false, minLines = 4, maxLines = 10,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        RvButton("Send feedback", onSend, loading = store.sending, loadingTitle = "Sending")
    }
}

/** Five stars. Tapping the chosen one again takes the rating back. */
@Composable
private fun StarPicker(rating: Int?, onRate: (Int?) -> Unit) {
    val haptics = rememberHaptics()
    Row(Modifier.offset(x = (-12).dp)) {
        for (n in 1..5) {
            val on = n <= (rating ?: 0)
            Box(
                Modifier.size(RvSpace.touch)
                    .semantics { contentDescription = if (n == 1) "1 star" else "$n stars"; selected = rating == n }
                    .pressable(role = Role.RadioButton, pressedScale = 0.9f, focusShape = CircleShape) {
                        haptics.tick()
                        onRate(if (rating == n) null else n)
                    },
                Alignment.Center,
            ) { Icon(RvIcons.of(if (on) "star.fill" else "star"), null, tint = if (on) Rv.Red else Rv.TextDim, modifier = Modifier.size(28.dp)) }
        }
    }
}

@Composable
private fun Thanks(onAnother: () -> Unit) {
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Text("Got it, thank you", style = RvType.displayM, color = Rv.Text, modifier = Modifier.semantics { heading() })
        Text("If the team replies, you'll see it on this page.", style = RvType.body, color = Rv.TextMuted)
        RvButton("Send another", onAnother, variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false)
    }
}

/** One past message: its topic, where it stands and the team's reply. */
@Composable
private fun MineCard(item: FeedbackItem) {
    RvCard(Modifier.fillMaxWidth()) {
        Column(Modifier.semantics(mergeDescendants = true) { }, verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(FeedbackTopic.label(item.category), style = RvType.bodyStrong, color = Rv.Text, modifier = Modifier.weight(1f))
                Chip(if (item.state == FeedbackStatus.New) "Sent" else item.state.label)
            }
            Text(listOfNotNull(item.time, item.rating?.let { "$it of 5 stars" }).joinToString(" · "), style = RvType.label, color = Rv.TextMuted)
            Text(item.message, style = RvType.labelRegular, color = Rv.Text)
            item.reply?.let { ReplyBlock(it, "RAVERS.IN replied") }
        }
    }
}

@Composable
internal fun ReplyBlock(text: String, from: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = RvSpace.xs).clip(RoundedCornerShape(RvRadius.thumb)).background(Rv.Surface2).padding(RvSpace.m),
        verticalArrangement = Arrangement.spacedBy(RvSpace.xxs),
    ) {
        Text(from, style = RvType.captionStrong, color = Rv.TextMuted)
        Text(text, style = RvType.labelRegular, color = Rv.Text)
    }
}
