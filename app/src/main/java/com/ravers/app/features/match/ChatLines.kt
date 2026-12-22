package com.ravers.app.features.match

import androidx.compose.runtime.Immutable
import kotlinx.datetime.Instant

/** Delivery state of a message the server hasn't confirmed yet. Waiting: no internet, it sends by itself later. */
enum class SendState { Sending, Failed, Waiting }

/**
 * A message the user wrote that is still on its way (or failed). It keeps the exact text,
 * so a failed send never loses what was typed. Its [id] is the idempotency key sent to the
 * server, so a retry can never post the message twice.
 */
@Immutable
data class OutgoingMessage(
    val id: String,
    val text: String,
    val sentAt: Instant,
    val state: SendState,
)

/** One row in a chat list: a confirmed message ([state] == null) or a pending outgoing one. */
@Immutable
data class ChatLine(
    val id: String,
    val text: String,
    val isMine: Boolean,
    val sender: String,
    val sentAt: Instant,
    val state: SendState? = null,
    /** Group chats only: how the message is travelling. */
    val delivery: Delivery? = null,
    /** Group chats only: a photo, voice note, sticker or pin. [text] is then its caption. */
    val item: ChatItem? = null,
    /** A photo or voice note on its way over Bluetooth. */
    val transfer: Transfer? = null,
)

/** What a group message carries besides text. */
sealed interface ChatItem {
    data object Photo : ChatItem
    data class Voice(val durationMs: Int) : ChatItem
    data class Sticker(val id: String) : ChatItem
    data class Location(val lat: Double, val lng: Double) : ChatItem
}

/** How far a photo or voice note has come. Same words as the iPhone app (SquadTransfer). */
data class Transfer(val percent: Int, val stalled: Boolean) {
    fun label(mine: Boolean): String = when {
        mine -> if (stalled) "Sent $percent% · waiting for signal" else "Sending $percent%"
        stalled -> "Stopped at $percent% · tap to retry"
        else -> "Receiving $percent%"
    }
}

/** How a group message got here (theirs) or how far it got (mine). Same words as the iPhone app. */
enum class Delivery {
    Server, Nearby, Waiting;

    fun label(mine: Boolean): String? = when {
        !mine -> if (this == Nearby) "via nearby" else null
        this == Server -> "Sent"
        this == Nearby -> "Sent nearby"
        else -> "Waiting for signal"
    }
}

/** Confirmed messages followed by the outgoing ones the server doesn't know about yet. */
internal fun mergeLines(confirmed: List<ChatLine>, outbox: List<OutgoingMessage>, me: String = "You"): List<ChatLine> {
    if (outbox.isEmpty()) return confirmed
    val known = confirmed.mapTo(HashSet()) { it.id }
    return confirmed + outbox.filter { it.id !in known }.map { ChatLine(it.id, it.text, true, me, it.sentAt, it.state) }
}
