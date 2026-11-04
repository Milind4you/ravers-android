package com.ravers.app.features.match

import androidx.compose.runtime.Immutable
import kotlinx.datetime.Instant

/** Delivery state of a message the server hasn't confirmed yet. */
enum class SendState { Sending, Failed }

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
)

/** Confirmed messages followed by the outgoing ones the server doesn't know about yet. */
internal fun mergeLines(confirmed: List<ChatLine>, outbox: List<OutgoingMessage>, me: String = "You"): List<ChatLine> {
    if (outbox.isEmpty()) return confirmed
    val known = confirmed.mapTo(HashSet()) { it.id }
    return confirmed + outbox.filter { it.id !in known }.map { ChatLine(it.id, it.text, true, me, it.sentAt, it.state) }
}
