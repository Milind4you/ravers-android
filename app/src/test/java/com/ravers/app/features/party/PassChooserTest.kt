package com.ravers.app.features.party

import com.ravers.app.core.model.Pass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which pass the Get button books on the Passes and Venue tabs. */
class PassChooserTest {
    private val floor = Pass("p1", "Main floor", price = 799, remaining = 42)
    private val pit = Pass("pit", "Front pit", price = 1299, remaining = 0)
    private val deck = Pass("deck", "VIP deck", price = 2499)

    @Test fun keepsThePickWhenItIsOpen() = assertEquals("deck", chosenPass(listOf(floor, pit, deck), "deck")?.id)
    @Test fun soldOutPickFallsBackToCheapestOpen() = assertEquals("p1", chosenPass(listOf(deck, pit, floor), "pit")?.id)
    @Test fun pickFromAnotherZoneFallsBack() = assertEquals("deck", chosenPass(listOf(deck), "p1")?.id)
    @Test fun nothingWhenAllSoldOut() = assertNull(chosenPass(listOf(pit), null))
}
