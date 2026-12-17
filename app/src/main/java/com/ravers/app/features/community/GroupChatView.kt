package com.ravers.app.features.community

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.app.LocalCommunity
import com.ravers.app.app.LocalNavigator
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.features.match.ChatLine
import com.ravers.app.features.match.ChatThreadSkeleton
import com.ravers.app.features.match.SocialChatComposer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.ravers.app.features.match.ChatThread as MatchThread

private const val POLL_MS = 8_000L

/**
 * A group or ride chat. Messages are fetched every 8 seconds while the screen is in front. Photos, stickers
 * and locations sent from the website or iOS show as one line ("Photo", "Sticker", "Location").
 */
@Composable
fun GroupChatView(groupId: String, title: String) {
    val community = LocalCommunity.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    // The store lives on the session scope, so a message still sending survives leaving the screen.
    val chat = remember(groupId) { community.chat(groupId) }
    var loaded by remember(groupId) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(groupId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                chat.load()
                loaded = true
                delay(POLL_MS)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize().imePadding()) {
            RvTopBar(onBack = { nav.pop() }, title = title)
            chat.error?.let { message ->
                RvBanner(
                    message,
                    Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s),
                    symbol = "wifi.slash",
                    actionTitle = "Retry",
                    onAction = { scope.launch { chat.load() } },
                )
            }
            Box(Modifier.weight(1f).fillMaxSize()) {
                if (!loaded && chat.lines.isEmpty()) {
                    ChatThreadSkeleton(Modifier.align(Alignment.BottomCenter).padding(horizontal = RvSpace.gutter))
                } else {
                    ChatThread(
                        lines = chat.lines,
                        onSend = chat::send,
                        onRetry = { chat.retry(it.id) },
                        modifier = Modifier.fillMaxSize(),
                        emptyContent = {
                            RvEmptyState("bubble.left.and.bubble.right", "Say hello", "No messages yet. Send the first one.")
                        },
                    )
                }
            }
        }
    }
}

/**
 * The shared message list and composer for group chats (ride chats now, friends groups next). Newest message at
 * the bottom, a failed message shows "tap to retry". [onSend] gets the text and returns false when it was not
 * accepted (blank or over 2,000 characters), in which case the draft stays.
 */
@Composable
fun ChatThread(
    lines: List<ChatLine>,
    onSend: (String) -> Boolean,
    onRetry: (ChatLine) -> Unit,
    modifier: Modifier = Modifier,
    showSenders: Boolean = true,
    emptyContent: (@Composable () -> Unit)? = null,
) {
    var draft by rememberSaveable { mutableStateOf("") }
    MatchThread(
        lines = lines,
        modifier = modifier,
        showSenders = showSenders,
        emptyContent = emptyContent,
        onRetry = onRetry,
    ) { m, haze ->
        SocialChatComposer(draft, onDraftChange = { draft = it }, enabled = true, modifier = m, hazeState = haze) {
            if (onSend(draft)) draft = ""
        }
    }
}
