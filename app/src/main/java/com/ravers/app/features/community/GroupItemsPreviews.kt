package com.ravers.app.features.community

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.features.community.offline.GroupLink
import com.ravers.app.features.match.ChatItem
import com.ravers.app.features.match.ChatLine
import com.ravers.app.features.match.Delivery
import com.ravers.app.features.match.SendState
import com.ravers.app.features.match.Transfer
import kotlinx.datetime.Clock
import kotlin.time.Duration.Companion.minutes

// Group chat previews: every kind of message and state. They need a phone or emulator (Run Preview).

private fun line(n: Int, mine: Boolean, text: String = "", item: ChatItem? = null, delivery: Delivery = Delivery.Nearby, state: SendState? = null, transfer: Transfer? = null) =
    ChatLine("00000000-0000-0000-0000-00000000000$n", text, mine, if (mine) "You" else "Asha", Clock.System.now() - (10 - n).minutes, state, delivery, item, transfer)

@Composable
private fun Chat(link: GroupLink, menu: Boolean, lines: List<ChatLine>) {
    val attach = rememberGroupAttach("11111111-2222-3333-4444-555555555555", online = link == GroupLink.Online)
    LaunchedEffect(Unit) { attach.menu = menu }
    Column(Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding().navigationBarsPadding()) {
        GroupLinkBar(link, Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s), onClick = {})
        Box(Modifier.weight(1f)) { ChatThread(lines, onSend = { true }, onRetry = {}, attach = attach, modifier = Modifier.fillMaxSize()) }
    }
}

@Preview(name = "Group chat, offline", widthDp = 360, heightDp = 800)
@Composable
internal fun GroupChatOfflinePreview() = Chat(
    GroupLink.Nearby(2), menu = true,
    listOf(
        line(1, false, "Meet at the bar?"),
        line(2, false, item = ChatItem.Photo, transfer = Transfer(40, false)),
        line(3, false, item = ChatItem.Voice(42_000), transfer = Transfer(60, true)),
        line(4, true, item = ChatItem.Voice(8_000), delivery = Delivery.Waiting, transfer = Transfer(25, false)),
        line(5, false, "within 8 m", ChatItem.Location(19.07, 72.87)),
    ),
)

@Preview(name = "Group chat, online", widthDp = 360, heightDp = 800)
@Composable
internal fun GroupChatOnlinePreview() = Chat(
    GroupLink.Online, menu = false,
    listOf(
        line(1, false, "Meet at the bar?", delivery = Delivery.Server),
        line(2, true, "On my way", delivery = Delivery.Server),
        line(3, true, item = ChatItem.Sticker("meet_here"), delivery = Delivery.Server),
        line(4, true, "This one was refused", state = SendState.Failed),
        line(5, true, "within 8 m", ChatItem.Location(19.07, 72.87), Delivery.Waiting, SendState.Sending),
    ),
)
