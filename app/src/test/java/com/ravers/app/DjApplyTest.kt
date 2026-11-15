package com.ravers.app

import com.ravers.app.features.profile.djApplicationProblems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DjApplyTest {
    private fun problems(name: String = "NULLPOINT", city: String = "Bengaluru", genres: Set<String> = setOf("Techno"),
                         years: String = "4", mix: String = "https://soundcloud.com/x", bio: String = "") =
        djApplicationProblems(name, city, genres, years, mix, bio)

    @Test fun completeApplicationHasNoProblems() = assertTrue(problems().isEmpty())

    @Test fun eachMissingFieldIsExplained() {
        assertEquals(listOf("Add your artist name."), problems(name = " "))
        assertEquals(listOf("Pick at least one sound."), problems(genres = emptySet()))
        assertEquals(listOf("Add a link to a mix or set."), problems(mix = ""))
        assertEquals(listOf("The mix link should start with https://"), problems(mix = "soundcloud.com/x"))
        assertEquals(listOf("Years playing should be a number from 0 to 60."), problems(years = "99"))
        assertTrue(problems(years = "").isEmpty())
    }
}
