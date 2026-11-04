package com.ravers.app.features.match

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalMatches
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.Route
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import java.util.UUID

/** iOS inline navigation bar: back chevron, centered title, optional trailing item. */
@Composable
fun InlineNavBar(title: String, onBack: () -> Unit, trailing: @Composable () -> Unit = { Spacer(Modifier.size(40.dp)) }) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleIconButton("chevron.left", tint = Rv.Text, background = Color.Transparent, onClick = onBack)
        Spacer(Modifier.weight(1f))
        Text(title, style = RvFont.system(17, FontWeight.SemiBold), color = Rv.Text, maxLines = 1)
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/** Ticks every second, like `TimelineView(.periodic(by: 1))`. */
@Composable
fun rememberNow(): Instant {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    return Instant.fromEpochMilliseconds(now)
}

@Composable
fun RaverPortrait(raver: RaverProfile, modifier: Modifier = Modifier) {
    RvImage(
        raver.imageName.takeIf { it.isNotEmpty() },
        modifier.semantics { contentDescription = "${raver.name}'s profile photo" },
        fallback = { m ->
            BoxWithConstraints(m.background(Brush.linearGradient(listOf(Rv.RedDeep, Rv.Surface))), contentAlignment = Alignment.Center) {
                Icon(
                    RvIcons.of("person.fill"), null, tint = Rv.Text.copy(alpha = 0.18f),
                    modifier = Modifier.size(maxWidth * 0.6f),
                )
                Text(raver.name.take(1), style = RvFont.system(if (maxWidth < 100.dp) 26 else 52, FontWeight.Black), color = Rv.Text)
            }
        },
    )
}

@Composable
fun ChatUnlockLabel(date: Instant, color: Color = Rv.Red, size: Int = 13) {
    val now = rememberNow()
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (date > now) {
            val total = (date - now).inWholeSeconds
            Icon(RvIcons.of("lock.fill"), null, tint = color, modifier = Modifier.size(size.dp))
            Text("Chat opens in", style = RvFont.system(size, FontWeight.Bold), color = color)
            Text(
                "%d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60),
                style = RvFont.system(size, FontWeight.Bold, mono = true), color = color,
            )
        } else {
            Icon(RvIcons.of("bubble.left.and.bubble.right"), null, tint = color, modifier = Modifier.size(size.dp))
            Text("Chat is open", style = RvFont.system(size, FontWeight.Bold), color = color)
        }
    }
}

@Composable
fun SocialMessageBubble(text: String, isMine: Boolean, sender: String, sentAt: Instant) {
    Row(Modifier.fillMaxWidth()) {
        if (isMine) Spacer(Modifier.weight(1f).widthIn(min = 36.dp))
        Column(
            Modifier.weight(1f, fill = false).clip(RoundedCornerShape(16.dp)).background(if (isMine) Rv.RedDeep else Rv.Surface).padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (!isMine) Text(sender, style = RvFont.system(12, FontWeight.Bold), color = Rv.Red)
            SelectionContainer { Text(text, style = RvFont.system(17), color = Rv.Text) }
            Text(Fmt.time(sentAt), style = RvFont.system(11), color = Rv.Text.copy(alpha = 0.6f))
        }
        if (!isMine) Spacer(Modifier.weight(1f).widthIn(min = 36.dp))
    }
}

@Composable
fun SocialChatComposer(draft: String, onDraftChange: (String) -> Unit, enabled: Boolean, isSending: Boolean, onSend: () -> Unit) {
    val canSend = enabled && !isSending && draft.isNotBlank() && draft.length <= 2000
    Column(Modifier.fillMaxWidth().background(Rv.Background).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (draft.length > 2000) Text("Messages can contain up to 2,000 characters.", style = RvFont.system(12), color = Rv.Red)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Rv.Surface).padding(13.dp)) {
                if (draft.isEmpty()) {
                    Text(if (enabled) "Write a message…" else "Chat is locked", style = RvFont.system(17), color = Rv.TextMuted.copy(alpha = 0.6f))
                }
                BasicTextField(
                    draft, onDraftChange,
                    enabled = enabled && !isSending,
                    maxLines = 4,
                    textStyle = RvFont.system(17).copy(color = Rv.Text),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Rv.Red),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Message" },
                )
            }
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(if (canSend) Rv.Red else Rv.Surface).plainClick(canSend, onSend)
                    .semantics { contentDescription = "Send message" },
                contentAlignment = Alignment.Center,
            ) {
                if (isSending) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(Icons.Filled.ArrowUpward, null, tint = Color.White)
            }
        }
    }
}

@Composable
fun ChatView(raver: RaverProfile) {
    val store = LocalMatches.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable { mutableStateOf("") }
    var requestID by rememberSaveable { mutableStateOf(UUID.randomUUID().toString().uppercase()) }
    var menuOpen by remember { mutableStateOf(false) }
    val now = rememberNow()
    val thread = store.thread(raver)
    val listState = rememberLazyListState()

    LaunchedEffect(raver.id) {
        while (true) {
            store.load()
            store.loadMessages(raver)
            delay(4000)
        }
    }
    LaunchedEffect(thread.lastOrNull()?.id) { if (thread.isNotEmpty()) listState.animateScrollToItem(thread.size) }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize().imePadding()) {
            InlineNavBar(raver.name, onBack = { nav.pop() }) {
                Box {
                    CircleIconButton("ellipsis", tint = Rv.Red, background = Color.Transparent) { menuOpen = true }
                    DropdownMenu(menuOpen, { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Unmatch", color = Color.Red) },
                            leadingIcon = { Icon(Icons.Filled.PersonRemove, null, tint = Color.Red) },
                            enabled = !store.isBusy,
                            onClick = {
                                menuOpen = false
                                scope.launch { if (store.unmatch(raver)) nav.pop() }
                            },
                        )
                    }
                }
            }
            if (raver.isDemo) {
                Text(
                    if (store.samplesSavedToAccount) "Sample connection. Messages are saved to your account."
                    else "Sample connection. Messages stay on this device.",
                    style = RvFont.system(13), color = Rv.TextMuted, modifier = Modifier.padding(12.dp).align(Alignment.CenterHorizontally),
                )
            }
            val unlock = store.chatUnlockDate(raver)
            Box(Modifier.padding(12.dp).align(Alignment.CenterHorizontally)) {
                if (unlock != null) ChatUnlockLabel(unlock)
                else Text("This match is no longer available.", color = Rv.TextMuted)
            }
            store.errorMessage?.let { Text(it, style = RvFont.system(13), color = Rv.TextMuted, modifier = Modifier.padding(horizontal = 16.dp)) }
            LazyColumn(
                Modifier.weight(1f),
                state = listState,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (thread.isEmpty()) {
                    item {
                        Text(
                            "A new connection starts here. Chat opens 3 hours after matching.",
                            style = RvFont.system(15), color = Rv.TextMuted, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                        )
                    }
                }
                items(thread, key = { it.id }) { message ->
                    SocialMessageBubble(message.text, message.isMine, if (message.isMine) "You" else raver.name, message.sentAt)
                }
            }
            SocialChatComposer(
                draft,
                onDraftChange = {
                    draft = it
                    if (!store.isSending) requestID = UUID.randomUUID().toString().uppercase()
                },
                enabled = store.canChat(raver, now),
                isSending = store.isSending,
            ) {
                scope.launch {
                    if (store.send(draft, raver, requestID)) {
                        draft = ""
                        requestID = UUID.randomUUID().toString().uppercase()
                    }
                }
            }
        }
    }
}

@Composable
fun MatchesInboxView() {
    val store = LocalMatches.current
    val nav = LocalNavigator.current
    LaunchedEffect(Unit) { store.load() }
    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize()) {
            InlineNavBar("Your matches", onBack = { nav.pop() })
            LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (store.matches.isEmpty()) {
                    item {
                        EmptyState(
                            "person.2", "Your next connection is out there",
                            "Swipe right in discovery. When you both like each other, your match appears here.",
                        )
                    }
                }
                store.errorMessage?.let { item { Text(it, style = RvFont.system(13), color = Rv.TextMuted) } }
                items(store.matches, key = { it.id }) { raver ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Rv.Surface)
                            .plainClick { nav.push(Route.Chat(raver)) }.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RaverPortrait(raver, Modifier.size(58.dp).clip(CircleShape))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(raver.name + if (raver.isDemo) " · Sample" else "", style = RvFont.system(17, FontWeight.SemiBold), color = Rv.Text)
                            store.chatUnlockDate(raver)?.let { ChatUnlockLabel(it, size = 12) }
                            store.thread(raver).lastOrNull()?.let { last ->
                                Text(
                                    (if (last.isMine) "You: " else "") + last.text,
                                    style = RvFont.system(12), color = Rv.TextMuted, maxLines = 1,
                                )
                            }
                        }
                        Icon(RvIcons.of("chevron.right"), null, tint = Rv.Text, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

/** `ContentUnavailableView` equivalent. */
@Composable
fun EmptyState(symbol: String, title: String, description: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(RvIcons.of(symbol), null, tint = Rv.TextMuted, modifier = Modifier.size(44.dp))
        Text(title, style = RvFont.system(20, FontWeight.Bold), color = Rv.Text, textAlign = TextAlign.Center)
        Text(description, style = RvFont.system(15), color = Rv.TextMuted, textAlign = TextAlign.Center)
    }
}

@Composable
fun EventChatView(event: Event) {
    val nav = LocalNavigator.current
    val store = remember(event.id) { EventChatStore(event.id) }
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable { mutableStateOf("") }
    var requestID by rememberSaveable { mutableStateOf(UUID.randomUUID().toString().uppercase()) }
    val listState = rememberLazyListState()

    LaunchedEffect(event.id) {
        while (true) {
            store.load()
            delay(4000)
        }
    }
    LaunchedEffect(store.messages.lastOrNull()?.id) {
        if (store.messages.isNotEmpty()) listState.animateScrollToItem(store.messages.size)
    }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize().imePadding()) {
            InlineNavBar("Event group", onBack = { nav.pop() })
            Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(event.name, style = RvFont.system(17, FontWeight.SemiBold), color = Rv.Text)
                val room = store.room
                if (room != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(RvIcons.of("ticket.fill"), null, tint = Rv.Red, modifier = Modifier.size(12.dp))
                        Text("${room.memberCount} ticket holders", style = RvFont.system(12), color = Rv.Red)
                    }
                } else {
                    Text("Only ticket holders for this event can join.", style = RvFont.system(12), color = Rv.TextMuted)
                }
            }
            store.errorMessage?.let {
                Text(it, style = RvFont.system(13), color = Rv.TextMuted, modifier = Modifier.padding(horizontal = 16.dp))
                Text("Retry group access", color = Rv.Red, modifier = Modifier.padding(8.dp).align(Alignment.CenterHorizontally).plainClick { scope.launch { store.load() } })
            }
            if (store.isLoading && store.room == null) {
                CircularProgressIndicator(color = Rv.Red, modifier = Modifier.padding(16.dp).align(Alignment.CenterHorizontally))
            }
            LazyColumn(
                Modifier.weight(1f),
                state = listState,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (store.room != null && store.messages.isEmpty()) {
                    item { EmptyState("bubble.left.and.bubble.right", "Start the conversation", "Meet the people heading to ${event.name}.") }
                }
                items(store.messages, key = { it.id }) { m -> SocialMessageBubble(m.text, m.isMine, m.senderName, m.sentAt) }
            }
            SocialChatComposer(
                draft,
                onDraftChange = {
                    draft = it
                    if (!store.isSending) requestID = UUID.randomUUID().toString().uppercase()
                },
                enabled = store.room != null,
                isSending = store.isSending,
            ) {
                scope.launch {
                    if (store.send(draft, requestID)) {
                        draft = ""
                        requestID = UUID.randomUUID().toString().uppercase()
                    }
                }
            }
        }
    }
}
