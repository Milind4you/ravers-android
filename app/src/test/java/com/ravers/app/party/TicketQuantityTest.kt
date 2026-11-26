package com.ravers.app.party

import com.ravers.app.core.model.Pass
import com.ravers.app.features.checkout.maxTicketQuantity
import com.ravers.app.services.MAX_TICKET_QUANTITY
import com.ravers.app.services.bookTicketMessage
import org.junit.Assert.assertEquals
import org.junit.Test

/** Several passes in one booking (202611260020 book_ticket). */
class TicketQuantityTest {
    @Test fun upToTenOrWhatIsLeft() {
        assertEquals(MAX_TICKET_QUANTITY, maxTicketQuantity(Pass("p1", "GA", price = 500)))
        assertEquals(10, maxTicketQuantity(Pass("p1", "GA", price = 500, remaining = 40)))
        assertEquals(3, maxTicketQuantity(Pass("p1", "GA", price = 500, remaining = 3)))
        assertEquals(1, maxTicketQuantity(Pass("p1", "GA", price = 500, remaining = 0)))
        assertEquals(MAX_TICKET_QUANTITY, maxTicketQuantity(null))
    }

    @Test fun refusalsReadPlainly() {
        assertEquals("You already have passes for this party. Find them in your Vault.", bookTicketMessage("ALREADY_BOOKED"))
        assertEquals("Not enough passes left. Pick fewer or another pass.", bookTicketMessage("SOLD_OUT"))
        assertEquals("We couldn't save your booking. Please try again.", bookTicketMessage(null))
    }
}
