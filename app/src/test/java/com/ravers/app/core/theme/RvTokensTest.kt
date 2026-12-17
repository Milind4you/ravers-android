package com.ravers.app.core.theme

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

class RvTokensTest {
    @Test fun displaySizes() {
        assertEquals(48.sp, RvType.displayXL.fontSize)
        assertEquals(34.sp, RvType.displayL.fontSize)
        assertEquals(26.sp, RvType.displayM.fontSize)
        assertEquals(40.sp, RvType.displaySignOff.fontSize)
        assertEquals(34.sp, RvType.screenTitle.fontSize)
    }

    @Test fun passCardTitleStaysThirtySp() {
        assertEquals(30.sp, RvType.ticketCardTitle.fontSize)
        assertEquals(31.5.sp, RvType.ticketCardTitle.lineHeight)
    }

    @Test fun ticketTitleKeepsFortySp() {
        assertEquals(40.sp, RvType.ticketTitle.fontSize)
        assertEquals(42.sp, RvType.ticketTitle.lineHeight)
    }

    @Test fun eyebrowStyle() {
        assertEquals(12.sp, RvType.eyebrow.fontSize)
        assertEquals(0.18.em, RvType.eyebrow.letterSpacing)
    }

    @Test fun radii() {
        assertEquals(24.dp, RvRadius.card)
        assertEquals(28.dp, RvRadius.sheet)
        assertEquals(24.dp, RvRadius.dialog)
        assertEquals(24.dp, RvRadius.l)
    }

    @Test fun space() {
        assertEquals(20.dp, RvSpace.cardInner)
        assertEquals(24.dp, RvSpace.cardHero)
        assertEquals(32.dp, RvSpace.section)
        assertEquals(48.dp, RvSpace.block)
        assertEquals(64.dp, RvSpace.signOffTop)
    }
}
