package com.ravers.app.core.components

import org.junit.Assert.assertEquals
import org.junit.Test

/** The context line (city or party picker) never wraps under the trailing header buttons. */
class RootTopBarLayoutTest {

    @Test fun contextLineIsOneLine() {
        assertEquals(1, contextLineMaxLines())
    }
}
