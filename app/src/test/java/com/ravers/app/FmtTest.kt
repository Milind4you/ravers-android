package com.ravers.app

import com.ravers.app.core.util.Fmt
import org.junit.Assert.assertEquals
import org.junit.Test

class FmtTest {
    @Test fun rupeesUseIndianGrouping() {
        assertEquals("₹0", Fmt.rupees(0))
        assertEquals("₹799", Fmt.rupees(799))
        assertEquals("₹2,499", Fmt.rupees(2499))
        assertEquals("₹1,23,456", Fmt.rupees(123456))
    }

    @Test fun titleCaseForDisplayText() {
        assertEquals("No Passes Yet", Fmt.titleCase("No passes yet"))
        assertEquals("You\u2019re on the List", Fmt.titleCase("You\u2019re on the list"))
        assertEquals("No Rave Tokens Yet", Fmt.titleCase("No Rave Tokens yet"))
        assertEquals("Play for the Community", Fmt.titleCase("Play for the Community"))
        assertEquals("A New Connection", Fmt.titleCase("a new connection"))
        assertEquals("Party Not Found", Fmt.titleCase("Party not found"))
        assertEquals("Check Your\nEmail", Fmt.titleCase("Check your\nemail"))
        assertEquals("RAVERS.IN Is Here", Fmt.titleCase("RAVERS.IN is here"))
        assertEquals("", Fmt.titleCase(""))
    }
}
