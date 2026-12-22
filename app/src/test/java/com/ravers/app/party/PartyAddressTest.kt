package com.ravers.app.party

import com.ravers.app.features.party.addressAwaited
import com.ravers.app.features.party.curatedEvents
import com.ravers.app.features.party.mapsLink
import com.ravers.app.features.party.mapsQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.hours

class PartyAddressTest {
    private val mumbai = curatedEvents().first { it.id == "evt-bassment-004" }

    @Test fun `maps gets the address with the city after it`() {
        assertEquals("12 Kamala Mills, Lower Parel, Mumbai", mapsQuery(mumbai.copy(address = "12 Kamala Mills, Lower Parel")))
    }

    @Test fun `a city already in the address is not repeated`() {
        assertEquals("12 Kamala Mills, mumbai 400013", mapsQuery(mumbai.copy(address = "12 Kamala Mills, mumbai 400013")))
    }

    @Test fun `there is nothing to open without an address`() {
        assertNull(mapsQuery(mumbai))
        assertNull(mapsQuery(mumbai.copy(address = "  ")))
    }

    @Test fun `a missing address is only awaited for a party still to come`() {
        val before = mumbai.date - 1.hours
        assertTrue(addressAwaited(mumbai, before))
        assertFalse("it has one", addressAwaited(mumbai.copy(address = "12 Kamala Mills"), before))
        assertFalse("it is over", addressAwaited(mumbai, mumbai.date + 30.hours))
        assertFalse("the raver's own rave has no address field", addressAwaited(mumbai.copy(id = "hosted-rave-1"), before))
    }

    /** An "&" or "#" left as typed would cut the address short in the maps app. */
    @Test fun `every character of the address reaches the maps app`() {
        assertEquals("geo:0,0?q=Plot%207%2FB%20%26%20C%2C%20Sector%205%20%2318", mapsLink("Plot 7/B & C, Sector 5 #18"))
    }
}
