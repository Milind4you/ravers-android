package com.ravers.app.checkout

import com.ravers.app.core.model.Ticket
import com.ravers.app.features.checkout.passGst
import com.ravers.app.features.checkout.payable
import com.ravers.app.features.checkout.priceChange
import com.ravers.app.features.checkout.withPassGst
import com.ravers.app.features.party.curatedEvents
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PassGstTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val party = curatedEvents().first()

    /** Reads a booking the way the server sends it, with or without its GST. */
    private fun ticket(gst: Int?): Ticket {
        val row = Ticket(
            id = "t", event = party, tier = party.passes.first(), quantity = 1, total = 899,
            paymentStatus = "pending", status = "Pending", bookedAt = Instant.parse("2026-12-19T10:00:00Z"),
        )
        val fields = json.encodeToJsonElement(Ticket.serializer(), row).jsonObject - "gst"
        return json.decodeFromJsonElement(Ticket.serializer(), JsonObject(if (gst == null) fields else fields + ("gst" to JsonPrimitive(gst))))
    }

    @Test
    fun `GST is 18 percent to the nearest rupee`() {
        assertEquals(162, passGst(899)) // 161.82
        assertEquals(485, passGst(2697)) // 485.46
        assertEquals(180, passGst(1000))
        assertEquals(5, passGst(25)) // 4.5 goes up
        assertEquals(0, passGst(0))
        assertEquals(180_000_000, passGst(1_000_000_000))
    }

    @Test
    fun `the price shown for a pass is what one costs at checkout`() {
        assertEquals(1180, withPassGst(1000))
        assertEquals(1061, withPassGst(899))
        assertEquals(ticket(162).payable, withPassGst(899))
        assertEquals("a free pass stays free", 0, withPassGst(0))
    }

    @Test
    fun `a booking costs its price plus the GST the server saved`() {
        assertEquals(1061, ticket(162).payable)
        assertEquals("an older booking has none", 899, ticket(null).payable)
    }

    @Test
    fun `a booking that costs something else than the total shown is not paid`() {
        assertNull(priceChange(ticket(162), 1061))
        assertNotNull(priceChange(ticket(null), 1061))
    }
}
