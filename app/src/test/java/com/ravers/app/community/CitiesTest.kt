package com.ravers.app.community

import com.ravers.app.features.party.POPULAR_CITIES
import com.ravers.app.features.party.canonicalCity
import com.ravers.app.features.party.cityFromPlace
import com.ravers.app.features.party.cityMatches
import com.ravers.app.features.party.otherCities
import com.ravers.app.features.party.partiesLabel
import com.ravers.app.features.party.partyCounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CitiesTest {
    @Test fun delhiAndGurgaonCountAsDelhiNcr() {
        val counts = partyCounts(listOf("Delhi", "Gurgaon", "Mumbai", "mumbai"))
        assertEquals(2, counts["Delhi-NCR"])
        assertEquals(2, counts["Mumbai"])
        assertTrue(cityMatches("Delhi-NCR", "Gurgaon"))
        assertFalse(cityMatches("Pune", "Gurgaon"))
        assertTrue(cityMatches(null, "Anywhere"))
    }

    @Test fun unknownPartyCityJoinsTheListOnceAndStillMatches() {
        val list = otherCities(listOf("Kasol", "Kasol", "Mumbai"))
        assertEquals(1, list.count { it == "Kasol" })
        assertTrue(list.none { it in POPULAR_CITIES })
        assertEquals(list.sortedBy { it.lowercase() }, list)
        assertTrue(cityMatches("Kasol", "Kasol"))
    }

    @Test fun placeResolvesToAKnownCity() {
        assertEquals("Goa", cityFromPlace("Calangute", "North Goa", "Goa"))
        assertEquals("Delhi-NCR", cityFromPlace("Gurugram", null, "Haryana"))
        assertEquals("Bengaluru", canonicalCity(" Bangalore "))
        assertEquals(null, cityFromPlace(null, " ", null))
    }

    @Test fun labels() {
        assertEquals("1 party", partiesLabel(1))
        assertEquals("2 parties", partiesLabel(2))
    }
}
