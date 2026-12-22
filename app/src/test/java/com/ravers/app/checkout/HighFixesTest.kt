package com.ravers.app.checkout

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.LineupSlot
import com.ravers.app.core.util.birthDateText
import com.ravers.app.features.checkout.normalizePincode
import com.ravers.app.features.checkout.plainError
import com.ravers.app.features.party.searchParties
import com.ravers.app.services.CommerceException
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class HighFixesTest {
    @Test fun `technical errors never reach the raver`() {
        assertEquals("fb", plainError(IllegalStateException("NullPointer at foo.kt:3"), "fb"))
        assertEquals(CommerceException.CONNECT_FAILED, plainError(IOException("ECONNRESET"), "fb"))
        assertEquals("Sold out", plainError(CommerceException("Sold out"), "fb"))
    }

    @Test fun `a pincode is six digits and never starts with 0`() {
        assertEquals("560102", normalizePincode("560102"))
        assertEquals("560102", normalizePincode(" 560 102 "))
        for (bad in listOf("", "56010", "5601022", "056010", "56010a")) assertNull(bad, normalizePincode(bad))
    }

    @Test fun `the birthday is read back with the month in words`() {
        assertEquals("4 May 2001", birthDateText(LocalDate(2001, 5, 4)))
    }

    private fun party(id: String, name: String, venue: String, city: String, genre: String, artist: String) = Event(
        id = id, name = name, venue = venue, city = city, date = Instant.parse("2027-01-02T14:30:00Z"),
        genres = listOf(genre), fromPrice = 500, imageName = "", passes = emptyList(),
        lineup = listOf(LineupSlot(artist = artist, time = "9 PM")),
    )

    @Test fun `search matches name, venue, city, genre and DJ, every word, any case`() {
        val a = party("a", "Warehouse Night", "The Bunker", "Mumbai", "Techno", "Kaal")
        val b = party("b", "Sunset", "Beach Club", "Goa", "House", "Mira")
        val all = listOf(a, b)
        assertEquals(all, searchParties(all, "  "))
        for (q in listOf("warehouse", "BUNKER", "mumbai", "techno", "kaal", "techno  mumbai")) assertEquals(q, listOf(a), searchParties(all, q))
        assertEquals(emptyList<Event>(), searchParties(all, "techno goa"))
    }
}
