package com.ravers.app.features.feedback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.RvSegmented
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvToastKind
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val INBOX_POLL_MS = 60_000L

/** Route.FeedbackInbox. The server lets only super admins see and change it. */
@Composable
fun FeedbackInboxView() {
    val session = LocalSession.current
    val nav = LocalNavigator.current
    FeedbackInboxScreen(session.feedbackInbox, session.scope, onBack = { nav.pop() })
}

/** Super admins: what people sent. Read it, reply, and say where it stands. */
@Composable
internal fun FeedbackInboxScreen(store: FeedbackInboxStore, scope: CoroutineScope, onBack: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val toaster = LocalToaster.current
    var busyId by remember { mutableStateOf<String?>(null) }
    var replyingId by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(store, lifecycle, store.status) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                store.refresh()
                delay(INBOX_POLL_MS)
            }
        }
    }

    fun change(item: FeedbackItem, done: String, action: suspend () -> String?) {
        if (busyId != null) return
        busyId = item.id
        scope.launch {
            val problem = try { action() } finally { busyId = null }
            if (problem == null) replyingId = null
            if (problem != null) toaster?.show(problem, RvToastKind.Error) else toaster?.show(done)
        }
    }

    Column(Modifier.fillMaxSize().background(Rv.Background).imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        RvTopBar(onBack = onBack, title = "Feedback inbox")
        RvSegmented(
            FeedbackStatus.entries.map { s -> store.counts[s.wire]?.takeIf { it > 0 }?.let { "${s.label} ($it)" } ?: s.label },
            store.status.ordinal,
            { store.show(FeedbackStatus.entries[it]); replyingId = null },
            Modifier.widthIn(max = 560.dp).padding(horizontal = RvSpace.gutter, vertical = RvSpace.s),
        )
        val items = store.items
        val error = store.error
        when {
            items == null && error != null -> RvErrorState(error, onRetry = { scope.launch { store.refresh() } }, title = "Couldn't load the feedback")
            items == null -> RvLoader(Modifier.padding(top = RvSpace.xxxl))
            else -> LazyColumn(
                Modifier.widthIn(max = 560.dp).fillMaxSize(),
                contentPadding = PaddingValues(start = RvSpace.gutter, end = RvSpace.gutter, top = RvSpace.s, bottom = RvSpace.xxxl),
                verticalArrangement = Arrangement.spacedBy(RvSpace.l),
            ) {
                if (error != null) item(key = "stale") {
                    RvBanner("Couldn't refresh. Showing the last list. $error", actionTitle = "Retry", onAction = { scope.launch { store.refresh() } })
                }
                if (items.isEmpty()) item(key = "none") {
                    val (title, message) = when (store.status) {
                        FeedbackStatus.New -> "Nothing new" to "Feedback people send from Profile shows up here."
                        FeedbackStatus.InProgress -> "Nothing in progress" to "Messages you replied to or are working on stay here."
                        FeedbackStatus.Resolved -> "Nothing resolved yet" to "Messages you mark as resolved move here."
                    }
                    RvEmptyState(symbol = "tray", title = title, message = message, inset = 0.dp)
                }
                items(items, key = { it.id }) { item ->
                    InboxCard(item) {
                        if (replyingId == item.id) {
                            ReplyBox(
                                draft, { draft = it }, busy = busyId == item.id,
                                onSend = {
                                    val said = if (item.state == FeedbackStatus.New) "Reply sent. Moved to In progress." else "Reply sent."
                                    change(item, said) { store.reply(item, draft) }
                                },
                                onCancel = { replyingId = null },
                            )
                        } else {
                            Actions(
                                item, busy = busyId == item.id, free = busyId == null,
                                onReply = { draft = item.reply.orEmpty(); replyingId = item.id },
                                onMove = { to -> change(item, "Moved to ${to.label}.") { store.move(item, to) } },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxCard(item: FeedbackItem, actions: @Composable () -> Unit) {
    RvCard(Modifier.fillMaxWidth()) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                    Text(FeedbackTopic.label(item.category), style = RvType.title, color = Rv.Text, modifier = Modifier.weight(1f))
                    item.rating?.let { n ->
                        Row(
                            Modifier.clearAndSetSemantics { contentDescription = "$n of 5 stars" },
                            Arrangement.spacedBy(RvSpace.xs), Alignment.CenterVertically,
                        ) {
                            Icon(RvIcons.of("star.fill"), null, tint = Rv.Text, modifier = Modifier.size(16.dp))
                            Text("$n", style = RvType.labelStrong, color = Rv.Text)
                        }
                    }
                }
                item.about?.let { Text(it, style = RvType.label, color = Rv.TextMuted) }
                Text(item.message, style = RvType.body, color = Rv.Text)
                Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                    Text(listOfNotNull(item.userName, item.userEmail).joinToString(" · "), style = RvType.label, color = Rv.TextMuted)
                    Text(listOfNotNull(item.time, item.appVersion, item.device).joinToString(" · "), style = RvType.caption, color = Rv.TextDim)
                }
                item.reply?.let { ReplyBlock(it, "Your reply") }
            }
        }
        actions()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Actions(item: FeedbackItem, busy: Boolean, free: Boolean, onReply: () -> Unit, onMove: (FeedbackStatus) -> Unit) {
    FlowRow(Modifier.padding(top = RvSpace.m), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        RvButton(
            if (item.reply == null) "Reply" else "Change reply", onReply,
            variant = RvButtonVariant.Secondary, size = RvButtonSize.Small, fillWidth = false, enabled = free,
        )
        val open = item.state != FeedbackStatus.Resolved
        RvButton(
            if (open) "Mark resolved" else "Open again", { onMove(if (open) FeedbackStatus.Resolved else FeedbackStatus.InProgress) },
            variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false, loading = busy,
        )
        if (item.state == FeedbackStatus.New) RvButton(
            "In progress", { onMove(FeedbackStatus.InProgress) },
            variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false, enabled = free,
        )
    }
}

@Composable
private fun ReplyBox(draft: String, onDraft: (String) -> Unit, busy: Boolean, onSend: () -> Unit, onCancel: () -> Unit) {
    Column(Modifier.padding(top = RvSpace.m), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        RvTextField(
            draft, onDraft, label = "Reply", placeholder = "They read this in the app", enabled = !busy, singleLine = false, minLines = 3, maxLines = 8,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            RvButton("Send reply", onSend, size = RvButtonSize.Small, fillWidth = false, loading = busy)
            RvButton("Cancel", onCancel, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, fillWidth = false, enabled = !busy)
        }
    }
}
