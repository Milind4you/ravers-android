package com.ravers.app.features.party

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.Ticket

/** The chip for a party that can't be booked any more: "Cancelled", "No longer listed", or null when it is on sale. */
fun partyChip(event: Event, listed: Boolean, cancelled: Boolean): String? = when {
    cancelled -> "Cancelled"
    !listed -> "No longer listed"
    else -> null
}

/**
 * The party a held pass shows: the feed's current copy when the party is still listed, else the event snapshot
 * stored on the ticket (pass holders keep their party after it is cancelled or unpublished).
 */
fun heldPassEvent(ticket: Ticket, feed: List<Event>): Event = feed.firstOrNull { it.id == ticket.event.id } ?: ticket.event

/** The server says no seats are left in this pass. A pass the server doesn't count (`remaining == null`) isn't sold out. */
val Pass.isSoldOut: Boolean get() = remaining == 0
val Pass.isSelectable: Boolean get() = !isSoldOut

/** Booking refusals raised by the ticket insert / `spend_tokens_for_ticket` (SQLSTATE RVR03 / RVR04). */
object PartyBookingMessages {
    const val SOLD_OUT = "This pass just sold out."
    const val UNAVAILABLE = "This party isn't taking bookings right now."

    /** The copy for a server reply whose text carries `SOLD_OUT` or `PARTY_UNAVAILABLE`, else null. */
    fun forText(text: String?): String? = when {
        text == null -> null
        text.contains("SOLD_OUT") -> SOLD_OUT
        text.contains("PARTY_UNAVAILABLE") -> UNAVAILABLE
        else -> null
    }
}
