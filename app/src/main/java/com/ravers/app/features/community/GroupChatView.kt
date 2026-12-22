package com.ravers.app.features.community

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.app.LocalCommunity
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.Route
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.community.offline.BluetoothAccess
import com.ravers.app.features.community.offline.GroupLink
import com.ravers.app.features.community.offline.OfflineChatControl
import com.ravers.app.features.community.offline.OfflineGroupRepository
import com.ravers.app.features.community.offline.OfflineLine
import com.ravers.app.features.community.offline.OfflineMeshService
import com.ravers.app.features.community.offline.OfflineNotifier
import com.ravers.app.features.community.offline.groupLink
import com.ravers.app.features.community.offline.rememberBluetoothOn
import com.ravers.app.features.community.offline.rememberOnline
import com.ravers.app.features.match.ChatItem
import com.ravers.app.features.match.ChatLine
import com.ravers.app.features.match.ChatThreadSkeleton
import com.ravers.app.features.match.Delivery
import com.ravers.app.features.match.SendState
import com.ravers.app.features.match.SocialChatComposer
import com.ravers.app.features.match.SocialMessageBubble
import com.ravers.app.features.match.Transfer
import com.ravers.mesh.MediaProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import com.ravers.app.features.match.ChatThread as MatchThread

private const val POLL_MS = 8_000L

/** A ride, ticket or crew chat: [GroupChatBody] under a title. */
@Composable
fun GroupChatView(groupId: String, title: String, kind: String = "") {
    val nav = LocalNavigator.current
    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxSize().imePadding()) {
            RvTopBar(onBack = { nav.pop() }, title = title)
            groupWarning(kind)?.let {
                RvBanner(it, Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s), symbol = "shield")
            }
            GroupChatBody(groupId)
        }
    }
}

/**
 * Any group's chat: the status bar, the messages and the composer. With internet, messages are fetched every
 * 8 seconds while the screen is in front.
 *
 * With no internet, a group whose key this phone already has keeps working over the RAVERS Bluetooth mesh.
 * [OfflineMeshService] runs it while this chat is open, or all the time with "Keep offline chat on". Each phone
 * sends its own offline messages to the server once it has internet again.
 */
@Composable
internal fun ColumnScope.GroupChatBody(groupId: String) {
    val community = LocalCommunity.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    // The store lives on the session scope, so a message still sending survives leaving the screen.
    val chat = remember(groupId) { community.chat(groupId) }
    var loaded by remember(groupId) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val offline = remember { OfflineGroupRepository.get(context) }
    val control = remember { OfflineChatControl.get(context) }
    val online by rememberOnline()
    val bluetoothOn by rememberBluetoothOn()
    val phones by offline.connectedPhones.collectAsState()
    val removed by offline.removed.collectAsState()
    val notice by control.notice.collectAsState()
    var hasKey by remember(groupId) { mutableStateOf(offline.canChatOffline(groupId)) }
    var allowed by remember { mutableStateOf(BluetoothAccess.granted(context)) }
    val offlineLines by offline.lines.collectAsState()
    val transfers by offline.transfers.collectAsState()
    val attach = rememberGroupAttach(groupId, online)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = BluetoothAccess.granted(context)
        if (!allowed) control.openAppSettings(context)
    }
    val turnOn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val link = groupLink(online, removed, hasKey, allowed, bluetoothOn, phones)

    LaunchedEffect(groupId) { offline.open(groupId) }
    // Online: register this phone's key and fetch the group key, so the chat is ready if the signal drops.
    LaunchedEffect(groupId, online) {
        if (online && offline.refresh(groupId)) hasKey = true
    }
    // While this chat is on screen it needs no notification, and it keeps Bluetooth on without the switch.
    DisposableEffect(groupId) {
        control.chatOpened(groupId)
        onDispose { control.chatClosed(groupId) }
    }
    LaunchedEffect(groupId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            allowed = BluetoothAccess.granted(context)
            OfflineNotifier.clear(context, groupId)
        }
    }
    // The service stops by itself when the chat closes or the internet returns.
    LaunchedEffect(online, hasKey, allowed) { if (!online && hasKey && allowed) OfflineMeshService.start(context) }

    LaunchedEffect(groupId, online) {
        if (!online) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                chat.load()
                loaded = true
                offline.upload(groupId)
                // The server says the group is gone or I am not in it.
                if (chat.unreachable) break
                delay(POLL_MS)
            }
        }
    }
    val lines = remember(chat.lines, offlineLines[groupId], transfers, online) {
        withBluetoothLines(chat.lines, offlineLines[groupId].orEmpty().map { offlineChatLine(it, online, offline.transfer(it)) })
    }

    GroupLinkBar(
        link,
        Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s),
        action = when (link) {
            GroupLink.NotAllowed -> "Allow"
            GroupLink.BluetoothOff -> "Turn on"
            else -> null
        },
        onAction = {
            when (link) {
                GroupLink.NotAllowed -> ask.launch(BluetoothAccess.toAsk)
                GroupLink.BluetoothOff -> runCatching { turnOn.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                else -> Unit
            }
        },
        onClick = { nav.push(Route.OfflineChat) },
    )
    chatBanners(notice, attach.problem, chat.error?.takeIf { online }).forEach { banner ->
        val loadError = banner is ChatBanner.LoadError
        RvBanner(
            banner.message,
            Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s),
            symbol = if (loadError) "wifi.slash" else "info.circle",
            actionTitle = if (loadError) "Retry" else "OK",
            onAction = {
                when (banner) {
                    is ChatBanner.Notice -> control.dismissNotice()
                    is ChatBanner.Problem -> attach.problem = null
                    is ChatBanner.LoadError -> scope.launch { chat.load() }
                }
            },
        )
    }
    Box(Modifier.weight(1f).fillMaxSize()) {
        if (online && !loaded && lines.isEmpty()) {
            ChatThreadSkeleton(Modifier.align(Alignment.BottomCenter).padding(horizontal = RvSpace.gutter))
        } else {
            ChatThread(
                lines = lines,
                onSend = { text -> if (online || !hasKey) chat.send(text) else offline.send(groupId, text, CHAT_MAX) },
                onRetry = { if (offlineLines[groupId].orEmpty().any { l -> l.id == it.id }) offline.retry(groupId, it.id) else chat.retry(it.id) },
                attach = attach,
                modifier = Modifier.fillMaxSize(),
                emptyContent = {
                    RvEmptyState(
                        "bubble.left.and.bubble.right", "Say hi",
                        "Agree a meeting spot now. If the signal drops, this chat keeps going phone to phone.",
                    )
                },
            )
        }
    }
}

/** Shown the whole time in a chat of this [kind]. Same words as iPhone. */
internal fun groupWarning(kind: String): String? =
    if (kind == "ticket") "Check the ticket before you pay. Never pay a stranger in advance." else null

/** A line above the messages, from top to bottom. */
internal sealed interface ChatBanner {
    val message: String
    /** Offline chat stopped by itself. */
    data class Notice(override val message: String) : ChatBanner
    /** What the user just tried did not work. */
    data class Problem(override val message: String) : ChatBanner
    data class LoadError(override val message: String) : ChatBanner
}

/** The notice stays until it is read and never hides what went wrong after it, as on iPhone. */
internal fun chatBanners(notice: String?, problem: String?, loadError: String?): List<ChatBanner> = listOfNotNull(
    notice?.let(ChatBanner::Notice),
    problem?.let(ChatBanner::Problem) ?: loadError?.let(ChatBanner::LoadError),
)

internal fun offlineChatLine(l: OfflineLine, online: Boolean = false, moving: MediaProgress? = null) = ChatLine(
    l.id, l.body, l.mine, if (l.mine) "You" else l.senderName, Instant.fromEpochMilliseconds(l.sentAtMs),
    delivery = when {
        !l.mine -> Delivery.Nearby
        l.uploaded -> Delivery.Server
        l.handedOver -> Delivery.Nearby
        else -> Delivery.Waiting
    },
    state = when {
        l.failed -> SendState.Failed
        online && l.mine && !l.uploaded && !l.handedOver && moving == null -> SendState.Sending
        else -> null
    },
    item = when (l.kind) {
        "image" -> ChatItem.Photo
        "voice" -> ChatItem.Voice(l.durationMs)
        "sticker" -> ChatItem.Sticker(l.sticker.orEmpty())
        "location" -> if (l.latE6 != null && l.lngE6 != null) ChatItem.Location(l.latE6 / 1e6, l.lngE6 / 1e6) else null
        else -> null
    },
    transfer = moving?.let { Transfer(100 * it.done / it.total.coerceAtLeast(1), it.stalled) },
)

/** "Online" or "Offline mode" and how messages travel right now. A tap opens the offline chat settings. */
@Composable
internal fun GroupLinkBar(link: GroupLink, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}, onClick: () -> Unit) {
    val color = when (link) {
        GroupLink.Online -> Rv.Success
        is GroupLink.Nearby -> Rv.Warning
        else -> Rv.TextDim
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RvRadius.shapeControl)
            .background(Rv.Surface1)
            .border(1.dp, Rv.Hairline8, RvRadius.shapeControl)
            .pressable(onClickLabel = "Offline chat settings", pressedScale = 1f, focusShape = RvRadius.shapeControl, onClick = onClick)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(start = RvSpace.m, end = RvSpace.xs, top = RvSpace.s, bottom = RvSpace.s),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Column(Modifier.weight(1f)) {
            Text(link.title, style = RvType.captionStrong, color = Rv.Text)
            Text(link.detail, style = RvType.labelRegular, color = Rv.TextMuted)
        }
        if (action != null) TextAction(action, onAction)
    }
}

/**
 * The shared message list and composer for group chats. Newest message at
 * the bottom, a failed message shows "tap to retry". [onSend] gets the text and returns false when it was not
 * accepted (blank or over 2,000 characters), in which case the draft stays.
 */
@Composable
internal fun ChatThread(
    lines: List<ChatLine>,
    onSend: (String) -> Boolean,
    onRetry: (ChatLine) -> Unit,
    attach: GroupAttach,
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
        bubble = { line ->
            if (line.item == null) SocialMessageBubble(line, showSender = showSenders, onRetry = { onRetry(line) })
            else GroupItemBubble(line, attach, showSender = showSenders, onRetry = { onRetry(line) })
        },
    ) { m, haze ->
        SocialChatComposer(
            draft, onDraftChange = { draft = it }, enabled = true, modifier = m, hazeState = haze,
            leading = { AttachButton(attach) },
            above = if (attach.menu) { { AttachMenu(attach) } } else null,
            instead = if (attach.recording) { { RecorderBar(attach) } } else null,
        ) {
            if (onSend(draft)) draft = ""
        }
    }
}

/**
 * Server lines plus the ones that came over Bluetooth, oldest first. Every phone uploads its own offline messages
 * once it has internet, with the same id, so a line the server also has is shown once, from the server.
 */
internal fun withBluetoothLines(server: List<ChatLine>, bluetooth: List<ChatLine>): List<ChatLine> {
    if (bluetooth.isEmpty()) return server
    val ids = server.mapTo(HashSet()) { it.id.lowercase() }
    return (server + bluetooth.filter { it.id.lowercase() !in ids }).sortedBy { it.sentAt }
}
