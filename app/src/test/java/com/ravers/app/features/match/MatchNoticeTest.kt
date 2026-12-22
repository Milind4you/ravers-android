package com.ravers.app.features.match

import com.ravers.app.services.SocialException
import io.github.jan.supabase.exceptions.HttpRequestException
import io.ktor.client.request.HttpRequestBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.SocketTimeoutException

class MatchNoticeTest {
    private val offline = HttpRequestException("Unable to resolve host", HttpRequestBuilder())
    private val history = "Couldn't restore your saved sample connections. Retry before swiping."
    private val matches = "Couldn't refresh your matches. Please retry."
    private val people = "Live discovery couldn't load. Please retry."

    @Test fun nothingFailedMeansNoNotice() {
        assertNull(refreshNotice(emptyList()))
    }

    @Test fun noConnectionIsOneLine() {
        val notice = refreshNotice(
            listOf(RefreshFailure(history, offline), RefreshFailure(matches, offline), RefreshFailure(people, SocketTimeoutException())),
        )
        assertEquals("No connection. Try again when you have signal.", notice)
    }

    @Test fun otherProblemsKeepALineEach() {
        val notice = refreshNotice(listOf(RefreshFailure(matches, SocialException.unavailable()), RefreshFailure(people, offline)))
        assertEquals("$matches $people", notice)
    }

    @Test fun oneServerProblemKeepsItsLine() {
        assertEquals(matches, refreshNotice(listOf(RefreshFailure(matches, IllegalStateException("bad reply")))))
    }
}
