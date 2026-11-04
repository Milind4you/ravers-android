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
}
