package com.ravers.app

import com.ravers.app.features.party.PartyViewModel
import com.ravers.app.features.party.djsFrom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DjsTest {
    private val djs = djsFrom(PartyViewModel().events)

    @Test fun b2bSetCountsForBothArtists() {
        val arka = djs.first { it.name == "ARKA" }
        val nullpoint = djs.first { it.name == "NULLPOINT" }
        assertEquals(2, arka.sets.size)
        assertEquals(2, nullpoint.sets.size)
        assertEquals(1, nullpoint.parties.size)
        assertEquals("NULLPOINT", arka.sets.first { it.isHeadline }.b2bWith)
        assertTrue(djs.none { it.name.contains("b2b", ignoreCase = true) })
    }

    @Test fun headlinersComeFirstAndEverySetPointsAtItsParty() {
        val firstPlain = djs.indexOfFirst { !it.headlines }
        assertTrue(djs.take(firstPlain).all { it.headlines })
        djs.forEach { dj -> dj.sets.forEach { set -> assertTrue(set.event.lineup.any { dj.name in it.artist }) } }
    }

    @Test fun initials() {
        assertEquals("TK", djs.first { it.name == "Tremor Kaur" }.initials)
        assertEquals("NU", djs.first { it.name == "NULLPOINT" }.initials)
    }
}
