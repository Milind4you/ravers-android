package com.ravers.app.features.match

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalMatches
import com.ravers.app.features.partner.nearby.ChatLinkBadge
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.Route
import com.ravers.app.core.components.CircleIconButton
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvDivider
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvFrostedBar
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberRvHaze
import com.ravers.app.core.components.rvHazeSource
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/** Legacy name for the pushed-screen top bar. Kept as a thin wrapper over [RvTopBar] (VaultView uses it). */
@Composable
fun InlineNavBar(title: String, onBack: () -> Unit, trailing: @Composable () -> Unit = {}) {
    RvTopBar(onBack = onBack, title = title.ifEmpty { null }, actions = { trailing() })
}

/** Ticks every second. Only use inside the small composable that displays the time. */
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

/** Flips to true once [date] has passed. Changes at most once, so callers don't recompose every second. */
@Composable
fun rememberIsUnlocked(date: Instant?): Boolean {
    val state = produceState(initialValue = date != null && date <= Clock.System.now(), date) {
        if (date == null) {
            value = false
            return@produceState
        }
        val wait = date - Clock.System.now()
        if (wait.isPositive()) delay(wait)
        value = true
    }
    return state.value
}

/** Tabular readout: "Chat opens in 2:59:41" (ticking in isolation) or "Chat open". */
@Composable
fun ChatUnlockLabel(date: Instant, modifier: Modifier = Modifier, color: Color = Rv.TextMuted) {
    val open = rememberIsUnlocked(date)
    Row(
        modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(RvSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RvIcons.of(if (open) "bubble.left.and.bubble.right" else "lock.fill"), null, tint = color, modifier = Modifier.size(14.dp))
        // Mono is for the ticking countdown only; the settled state is plain Caption.
        if (open) Text("Chat open", style = RvType.caption, color = color) else CountdownText(date, color)
    }
}

/** The only part of the screen that recomposes every second. */
@Composable
private fun CountdownText(date: Instant, color: Color) {
    val now = rememberNow()
    val total = (date - now).inWholeSeconds.coerceAtLeast(0)
    Text(
        "Chat opens in %d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60),
        style = RvType.codeS,
        color = color,
        maxLines = 1,
    )
}

// ───────────────────────── Messages ─────────────────────────

@Composable
fun SocialMessageBubble(line: ChatLine, showSender: Boolean = false, onRetry: (() -> Unit)? = null) {
    val mine = line.isMine
    val failed = line.state == SendState.Failed
    val sending = line.state == SendState.Sending || line.state == SendState.Waiting
    val shape = if (mine) {
        RoundedCornerShape(topStart = RvRadius.m, topEnd = RvRadius.m, bottomStart = RvRadius.m, bottomEnd = RvRadius.xs)
    } else {
        RoundedCornerShape(topStart = RvRadius.m, topEnd = RvRadius.m, bottomStart = RvRadius.xs, bottomEnd = RvRadius.m)
    }
    // 2a: theirs on Surface 2, mine on Surface 3. Never red; a failed send gets a red ring plus words.
    val fill = if (mine) Rv.Surface2 else Rv.Surface
    val textColor = Rv.Text
    val metaColor = if (failed) Rv.RedText else Rv.TextDim
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier
                .padding(start = if (mine) RvSpace.xxxl else 0.dp, end = if (mine) 0.dp else RvSpace.xxxl)
                .widthIn(max = 340.dp)
                .graphicsLayer { alpha = if (sending) 0.72f else 1f }
                .clip(shape)
                .background(fill)
                .then(if (failed) Modifier.border(1.dp, Rv.RedText, shape) else Modifier)
                .then(
                    if (failed && onRetry != null) Modifier.pressable(onClickLabel = "Retry sending", pressedScale = 0.98f, onClick = onRetry)
                    else Modifier,
                )
                .padding(horizontal = RvSpace.m, vertical = RvSpace.s + RvSpace.xxs),
            verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
        ) {
            if (showSender && !mine) Text(line.sender, style = RvType.captionStrong, color = Rv.TextMuted, maxLines = 1)
            if (failed) {
                Text(line.text, style = RvType.body, color = textColor)
            } else {
                SelectionContainer { Text(line.text, style = RvType.body, color = textColor) }
            }
            Text(
                lineStatus(line),
                style = RvType.monoS,
                color = metaColor,
                modifier = Modifier.align(if (mine) Alignment.End else Alignment.Start),
            )
        }
    }
}

/** The small line under a message: when it was sent and how far it got. */
internal fun lineStatus(line: ChatLine): String = when (line.state) {
    SendState.Sending -> "Sending…"
    SendState.Failed -> "Not sent · tap to retry"
    SendState.Waiting -> "Waiting for internet…"
    null -> listOfNotNull(Fmt.time(line.sentAt), line.transfer?.label(line.isMine) ?: line.delivery?.label(line.isMine)).joinToString(" · ")
}

/** Frosted composer bar. Sends never disable typing; only a locked chat does. */
@Composable
fun SocialChatComposer(
    draft: String,
    onDraftChange: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    hazeState: dev.chrisbanes.haze.HazeState? = null,
    lockedHint: String = "Chat is locked",
    /** Group chats: a button before the text field, a row above it, or something in place of both. */
    leading: (@Composable () -> Unit)? = null,
    above: (@Composable () -> Unit)? = null,
    instead: (@Composable () -> Unit)? = null,
    onSend: () -> Unit,
) {
    val tooLong = draft.length > 2000
    val canSend = enabled && draft.isNotBlank() && !tooLong
    RvFrostedBar(hazeState, modifier) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.s),
            verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
        ) {
            if (tooLong) {
                Text("${draft.length} of 2,000 · Messages can contain up to 2,000 characters.", style = RvType.caption, color = Rv.RedText)
            }
            above?.invoke()
            if (instead != null) instead() else Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.Bottom) {
                leading?.invoke()
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = RvSpace.touch)
                        .clip(RvRadius.shapeControl)
                        .background(Rv.Surface1)
                        .border(1.dp, Rv.Border, RvRadius.shapeControl)
                        .padding(horizontal = RvSpace.m, vertical = RvSpace.m),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (draft.isEmpty()) {
                        Text(if (enabled) "Write a message…" else lockedHint, style = RvType.body, color = Rv.TextDim, maxLines = 1)
                    }
                    BasicTextField(
                        draft, onDraftChange,
                        enabled = enabled,
                        maxLines = 5,
                        textStyle = RvType.body.copy(color = Rv.Text),
                        cursorBrush = SolidColor(Rv.Text),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Message" },
                    )
                }
                // Send is the chat screen's one red element, only while there is something to send.
                Box(
                    Modifier
                        .size(RvSpace.touch)
                        .clip(CircleShape)
                        .background(if (canSend) Rv.ButtonRed else Rv.Surface2)
                        .semantics { contentDescription = "Send message" }
                        .pressable(enabled = canSend, pressedScale = 0.94f, focusShape = CircleShape, onClick = onSend),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(RvIcons.of("paperplane.fill"), null, tint = if (canSend) Rv.OnRed else Rv.TextDim, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/**
 * Newest-at-bottom message list (reverse layout) under a frosted composer. Follows new
 * messages when the reader is already at the bottom, or when the new message is their own.
 */
@Composable
internal fun ChatThread(
    lines: List<ChatLine>,
    modifier: Modifier = Modifier,
    showSenders: Boolean,
    emptyContent: (@Composable () -> Unit)?,
    onRetry: (ChatLine) -> Unit,
    bubble: @Composable (ChatLine) -> Unit = { line -> SocialMessageBubble(line, showSender = showSenders, onRetry = { onRetry(line) }) },
    composer: @Composable (Modifier, dev.chrisbanes.haze.HazeState) -> Unit,
) {
    val haze = rememberRvHaze()
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    var composerHeight by remember { mutableIntStateOf(0) }
    val newest = lines.lastOrNull()
    LaunchedEffect(newest?.id) {
        if (newest != null && (newest.isMine || listState.firstVisibleItemIndex <= 1)) listState.animateScrollToItem(0)
    }
    Box(modifier) {
        LazyColumn(
            Modifier.fillMaxSize().rvHazeSource(haze),
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(
                start = RvSpace.gutter,
                end = RvSpace.gutter,
                top = RvSpace.l,
                bottom = with(density) { composerHeight.toDp() } + RvSpace.m,
            ),
            verticalArrangement = Arrangement.spacedBy(RvSpace.s, Alignment.Bottom),
        ) {
            items(lines.asReversed(), key = { it.id }) { line ->
                bubble(line)
            }
            if (lines.isEmpty() && emptyContent != null) item(key = "empty") { emptyContent() }
        }
        composer(Modifier.align(Alignment.BottomCenter).onSizeChanged { composerHeight = it.height }, haze)
    }
}

/** Loading state for a thread: a few bubble-shaped skeletons, alternating sides. */
@Composable
internal fun ChatThreadSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = RvSpace.l).semantics { contentDescription = "Loading messages" },
        verticalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        listOf(false to 0.62f, true to 0.48f, false to 0.7f, true to 0.4f).forEach { (mine, fraction) ->
            Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
                Skeleton(
                    Modifier.fillMaxWidth(fraction).height(44.dp),
                    RvRadius.shapeControl,
                    if (mine) Rv.Surface2 else Rv.Surface,
                )
            }
        }
    }
}

// ───────────────────────── Direct chat ─────────────────────────

@Composable
fun ChatView(raver: RaverProfile) {
    val store = LocalMatches.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var draft by rememberSaveable { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmUnmatch by remember { mutableStateOf(false) }
    var confirmReport by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }

    // Only the first fetch may show loading UI; later polls are silent.
    var threadLoaded by remember(raver.id) { mutableStateOf(raver.isDemo || store.thread(raver).isNotEmpty()) }
    LaunchedEffect(raver.id) {
        while (true) {
            store.loadMessages(raver)
            threadLoaded = true
            store.load()
            delay(4000)
        }
    }

    val unlock = store.chatUnlockDate(raver)
    val unlocked = rememberIsUnlocked(unlock)
    val canChat = unlocked && unlock != null && store.canChat(raver, at = unlock)

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize().imePadding()) {
            RvTopBar(onBack = { nav.pop() }, title = raver.name) {
                Box {
                    CircleIconButton("ellipsis", contentDescription = "Options for ${raver.name}", background = Color.Transparent) { menuOpen = true }
                    DropdownMenu(menuOpen, { menuOpen = false }, Modifier.background(Rv.Surface)) {
                        DropdownMenuItem(
                            text = { Text("Unmatch", style = RvType.label, color = Rv.RedText) },
                            leadingIcon = { Icon(Icons.Filled.PersonRemove, null, tint = Rv.RedText) },
                            enabled = store.isMatched(raver),
                            onClick = {
                                menuOpen = false
                                confirmUnmatch = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Report & block", style = RvType.label, color = Rv.RedText) },
                            leadingIcon = { Icon(RvIcons.of("hand.raised"), null, tint = Rv.RedText) },
                            enabled = store.isMatched(raver),
                            onClick = {
                                menuOpen = false
                                confirmReport = true
                            },
                        )
                    }
                }
            }
            // Who you're talking to, and when the chat opens.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s),
                horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RaverPortrait(raver, Modifier.size(40.dp).clip(CircleShape))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
                    if (unlock != null) ChatUnlockLabel(unlock) else Text("This match is no longer available.", style = RvType.labelRegular, color = Rv.TextMuted)
                    if (!raver.isDemo) ChatLinkBadge(store.link(raver))
                    if (raver.isDemo) {
                        Text(
                            if (store.samplesSavedToAccount) "Sample connection · saved to your account" else "Sample connection · stays on this device",
                            style = RvType.caption, color = Rv.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            store.threadError?.let { RvBanner(it, Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s), symbol = "wifi.slash") }

            ChatThread(
                lines = store.lines(raver),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                showSenders = false,
                emptyContent = {
                    if (!threadLoaded) {
                        ChatThreadSkeleton()
                    } else RvEmptyState(
                        if (unlocked) "bubble.left.and.bubble.right" else "hourglass",
                        if (unlocked) "Say hi" else "A new connection",
                        if (unlocked) "Open with the set you can't stop replaying." else "Chat opens soon. Plan the meet point when it does.",
                    )
                },
                onRetry = { store.retry(raver, it.id) },
            ) { m, haze ->
                SocialChatComposer(
                    draft,
                    onDraftChange = { draft = it },
                    enabled = canChat,
                    modifier = m,
                    hazeState = haze,
                    lockedHint = if (unlock == null) "Chat unavailable" else "Chat is locked",
                ) {
                    if (store.send(draft, raver)) draft = ""
                }
            }
        }
    }

    if (confirmUnmatch) {
        RvConfirmDialog(
            title = "Unmatch ${raver.name}?",
            message = "You'll lose this connection and your messages. This can't be undone.",
            confirmTitle = "Unmatch",
            loading = working,
            onDismiss = { if (!working) confirmUnmatch = false },
            onConfirm = {
                working = true
                scope.launch {
                    val ok = store.unmatch(raver)
                    working = false
                    confirmUnmatch = false
                    if (ok) nav.pop() else actionError = "Couldn't remove this match. Please try again."
                }
            },
        )
    }
    if (confirmReport) {
        ReportDialog(
            name = raver.name,
            working = working,
            onDismiss = { if (!working) confirmReport = false },
            onSubmit = { reason, details ->
                working = true
                scope.launch {
                    val ok = store.reportAndBlock(raver, reason, details)
                    working = false
                    confirmReport = false
                    if (ok) nav.pop() else actionError = "Couldn't send your report. They're blocked on this device; check your connection and try again."
                }
            },
        )
    }
    RvAlert("Something went wrong", actionError) { actionError = null }
}

// ───────────────────────── Inbox ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MatchesInboxView() {
    val store = LocalMatches.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val pullState = rememberPullToRefreshState()
    LaunchedEffect(Unit) { store.load() }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize()) {
            RvTopBar(onBack = { nav.pop() }, title = "Your matches")
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    scope.launch {
                        store.refresh()
                        refreshing = false
                    }
                },
                state = pullState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullState,
                        isRefreshing = refreshing,
                        modifier = Modifier.align(Alignment.TopCenter),
                        containerColor = Rv.Surface2,
                        color = Rv.Text,
                    )
                },
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = RvSpace.gutter, vertical = RvSpace.s),
                ) {
                    // One line of the list, always there: a list keeps its top line in place, so a notice added later as a
                    // line of its own above the count would sit out of sight.
                    item(key = "top") {
                        Column {
                            store.errorMessage?.let { error ->
                                RvBanner(error, Modifier.padding(bottom = RvSpace.m), actionTitle = "Retry", onAction = {
                                    refreshing = true
                                    scope.launch {
                                        store.refresh()
                                        refreshing = false
                                    }
                                })
                            }
                            if (store.records.isNotEmpty()) {
                                RvSectionHeader("${store.records.size} ${if (store.records.size == 1) "match" else "matches"}")
                            }
                        }
                    }
                    when {
                        store.records.isEmpty() && !store.hasCompletedFirstLoad -> {
                            items(3, key = { "skeleton-$it" }) { InboxRowSkeleton() }
                        }
                        store.records.isEmpty() -> item(key = "empty") {
                            RvEmptyState(
                                "person.2", "Your next connection is out there",
                                "Swipe right in discovery. When you both like each other, your match appears here.",
                                actionTitle = "Start swiping",
                                onAction = { nav.pop() },
                            )
                        }
                        else -> items(store.records, key = { it.id }) { pair ->
                            InboxRow(
                                pair.raver, store.lastLine(pair.raver), pair.chatUnlocksAt,
                                showDivider = pair.id != store.records.lastOrNull()?.id,
                            ) { nav.push(Route.Chat(pair.raver)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxRow(raver: RaverProfile, last: ChatLine?, unlocksAt: Instant, showDivider: Boolean = true, onOpen: () -> Unit) {
    // A list row (2a): no card, 72dp+ tall, hairline divider inset past the portrait.
    val open = rememberIsUnlocked(unlocksAt)
    Column(Modifier.fillMaxWidth()) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(RvRadius.shapeControl)
            .pressable(onClickLabel = "Open chat with ${raver.name}", pressedScale = 1f, onClick = onOpen)
            .padding(vertical = RvSpace.m),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RaverPortrait(raver, Modifier.size(48.dp).clip(CircleShape).border(1.dp, Rv.Hairline9, CircleShape))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xxs)) {
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
                Text(raver.name, style = RvType.bodyStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (raver.isDemo) Text("Sample", style = RvType.caption, color = Rv.TextDim)
            }
            Text(
                when {
                    last == null && open -> "You matched. Say hi."
                    last == null -> "You matched." // the countdown under it says when chat opens
                    last.state == SendState.Failed -> "Not sent: ${last.text}"
                    last.isMine -> "You: ${last.text}"
                    else -> last.text
                },
                style = RvType.labelRegular,
                color = if (last?.state == SendState.Failed) Rv.RedText else Rv.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Once chat is open the line above already says so ("Say hi", the last message); only the wait is news.
            if (!open) ChatUnlockLabel(unlocksAt, color = Rv.TextDim)
        }
        Icon(RvIcons.ChevronRight, null, tint = Rv.TextDim, modifier = Modifier.size(20.dp))
    }
    if (showDivider) RvDivider(Modifier.padding(start = 48.dp + RvSpace.m))
    }
}

@Composable
private fun InboxRowSkeleton() {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = RvSpace.m).semantics { contentDescription = "Loading matches" },
        horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Skeleton(Modifier.size(48.dp), CircleShape)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Skeleton(Modifier.width(120.dp).height(16.dp))
            Skeleton(Modifier.fillMaxWidth().height(12.dp))
            Skeleton(Modifier.width(140.dp).height(12.dp))
        }
    }
}

// ───────────────────────── Event group chat ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventChatView(event: Event) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    // Session-scoped so an in-flight send survives leaving the screen or rotating.
    val sessionScope = LocalSession.current.scope
    val store = remember(event.id) { EventChatStore(event.id, sessionScope) }
    var draft by rememberSaveable { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    val pullState = rememberPullToRefreshState()

    LaunchedEffect(event.id) {
        while (true) {
            store.load()
            delay(4000)
        }
    }
    val refresh: () -> Unit = {
        refreshing = true
        scope.launch {
            store.refresh()
            refreshing = false
        }
    }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize().imePadding()) {
            RvTopBar(onBack = { nav.pop() }, title = Fmt.displayName(event.name))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s),
                horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(RvIcons.of("ticket.fill"), null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
                val room = store.room
                Text(
                    if (room != null) "Event group · ${room.memberCount} ticket holders" else "Event group · ticket holders only",
                    style = RvType.caption,
                    color = if (room != null) Rv.TextMuted else Rv.TextDim,
                )
            }
            store.connectionBlip?.let {
                RvBanner(it, Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s), symbol = "wifi.slash", actionTitle = "Retry", onAction = refresh)
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    store.room == null && !store.hasCompletedFirstLoad -> {
                        ChatThreadSkeleton(Modifier.align(Alignment.BottomCenter).padding(horizontal = RvSpace.gutter))
                    }
                    store.room == null -> {
                        RvEmptyState(
                            "ticket",
                            "Ticket holders only",
                            store.errorMessage ?: "Only ticket holders for this event can join.",
                            Modifier.align(Alignment.Center),
                            actionTitle = "Retry group access",
                            onAction = refresh,
                        )
                    }
                    else -> PullToRefreshBox(
                        isRefreshing = refreshing,
                        onRefresh = refresh,
                        state = pullState,
                        modifier = Modifier.fillMaxSize(),
                        indicator = {
                            PullToRefreshDefaults.Indicator(
                                state = pullState,
                                isRefreshing = refreshing,
                                modifier = Modifier.align(Alignment.TopCenter),
                                containerColor = Rv.Surface2,
                                color = Rv.Text,
                            )
                        },
                    ) {
                        ChatThread(
                            lines = store.lines,
                            modifier = Modifier.fillMaxSize(),
                            showSenders = true,
                            emptyContent = {
                                RvEmptyState("bubble.left.and.bubble.right", "Start the conversation", "Meet the people heading to ${event.name}.")
                            },
                            onRetry = { store.retry(it.id) },
                        ) { m, haze ->
                            SocialChatComposer(draft, onDraftChange = { draft = it }, enabled = true, modifier = m, hazeState = haze) {
                                if (store.send(draft)) draft = ""
                            }
                        }
                    }
                }
            }
        }
    }
}
