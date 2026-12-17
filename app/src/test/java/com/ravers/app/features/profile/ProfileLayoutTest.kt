package com.ravers.app.features.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Profile tab (2b): the stats row and the contact prompt's copy. */
class ProfileLayoutTest {

    @Test fun noStatsWhileEveryCountIsZero() {
        assertNull(profileStats(parties = 0, items = 0, crew = 0))
    }

    @Test fun statsShowAllThreeOnceAnyCountIsAboveZero() {
        val stats = profileStats(parties = 0, items = 2, crew = 0)!!
        assertEquals(listOf("0 parties", "2 items", "0 crew"), stats.map { "${it.value} ${it.label}" })
    }

    @Test fun statLabelsAreSingularForOne() {
        val stats = profileStats(parties = 1, items = 1, crew = 1)!!
        assertEquals(listOf("party", "item", "crew"), stats.map { it.label })
    }

    @Test fun contactPromptAsksForWhatIsMissing() {
        assertEquals("Add your email and phone", contactPromptTitle("", " "))
        assertEquals("Add your email address", contactPromptTitle("", "+91 98765 43210"))
        assertEquals("Add your phone number", contactPromptTitle("me@example.com", ""))
        assertNull(contactPromptTitle("me@example.com", "+91 98765 43210"))
    }

    @Test fun promptCopyHasNoDashes() {
        val copy = listOf(
            CONTACT_PROMPT_EYEBROW,
            CONTACT_PROMPT_BODY,
            contactPromptTitle("", "")!!,
            contactPromptTitle("", "1")!!,
            contactPromptTitle("a", "")!!,
        )
        copy.forEach { assertFalse(it, it.contains('—') || it.contains('–')) }
    }
}
