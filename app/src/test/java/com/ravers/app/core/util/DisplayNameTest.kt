package com.ravers.app.core.util

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayNameTest {
    @Test fun allCapsBecomesTitleCase() = assertEquals("Void Frequency", Fmt.displayName("VOID FREQUENCY"))
    @Test fun mixedCaseIsKept() = assertEquals("Bassment 004 Warehouse", Fmt.displayName("Bassment 004 Warehouse"))
    @Test fun shortWordsKeepCapitals() = assertEquals("Arka B2B Nullpoint", Fmt.displayName("ARKA B2B NULLPOINT"))
    @Test fun digitsKeepCapitals() = assertEquals("Bassment 004", Fmt.displayName("BASSMENT 004"))
    @Test fun shortNamesAreLeftAlone() = assertEquals("SIN", Fmt.displayName("SIN"))
}
