package com.ravers.app

import com.ravers.app.features.auth.AgeGateStore
import com.ravers.app.features.auth.AgeGateStore.State
import com.ravers.app.features.auth.AgeResult
import com.ravers.app.features.auth.AgeServicing
import com.ravers.app.features.auth.AgeStatus
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgeGateTest {
    private val today = LocalDate(2026, 11, 24)

    private class Fake(
        var status: AgeStatus = AgeStatus(),
        var result: AgeResult = AgeResult(ok = true, adult = true),
        var fail: Boolean = false,
    ) : AgeServicing {
        val sent = mutableListOf<LocalDate>()
        override suspend fun status(): AgeStatus = if (fail) throw IOException("offline") else status
        override suspend fun confirm(birthDate: LocalDate): AgeResult {
            if (fail) throw IOException("offline")
            sent += birthDate
            return result
        }
    }

    private fun store(fake: Fake, cached: Boolean = false, saved: MutableList<Boolean> = mutableListOf()) =
        AgeGateStore(fake, cached, { saved += it }, { today })

    @Test fun newUserIsAsked() = runBlocking {
        val s = store(Fake())
        s.refresh()
        assertEquals(State.Needed, s.state)
    }

    @Test fun adultIsLetInAndRemembered() = runBlocking {
        val saved = mutableListOf<Boolean>()
        val s = store(Fake(), saved = saved)
        s.submit("5", "5", "1995")
        assertEquals(State.Adult, s.state)
        assertEquals(listOf(true), saved)
    }

    @Test fun minorIsBlocked() = runBlocking {
        val s = store(Fake(result = AgeResult(ok = true, adult = false)))
        s.submit("1", "1", "2015")
        assertEquals(State.Underage, s.state)
    }

    @Test fun alreadySetUsesTheServerAnswer() = runBlocking {
        val s = store(Fake(result = AgeResult(ok = false, adult = false, code = "ALREADY_SET")))
        s.submit("1", "1", "1990")
        assertEquals(State.Underage, s.state)
    }

    @Test fun badDatesNeverReachTheServer() = runBlocking {
        val fake = Fake()
        val s = store(fake)
        for ((d, m, y) in listOf(Triple("31", "2", "1995"), Triple("1", "13", "1995"), Triple("1", "1", "1899"), Triple("25", "11", "2026"), Triple("", "1", "1995"))) {
            s.submit(d, m, y)
            assertTrue(s.errorMessage != null)
        }
        assertTrue(fake.sent.isEmpty())
        assertEquals(LocalDate(2026, 11, 24), s.parse("24", "11", "2026"))
    }

    @Test fun offlineRememberedAdultStaysIn() = runBlocking {
        val s = store(Fake(fail = true), cached = true)
        s.refresh()
        assertEquals(State.Adult, s.state)
    }

    @Test fun offlineUnknownGetsRetry() = runBlocking {
        val s = store(Fake(fail = true))
        s.refresh()
        assertEquals(State.Error, s.state)
    }

    @Test fun serverWinsOverTheCache() = runBlocking {
        val saved = mutableListOf<Boolean>()
        val s = store(Fake(status = AgeStatus(set = false)), cached = true, saved = saved)
        s.refresh()
        assertEquals(State.Needed, s.state)
        assertEquals(listOf(false), saved)
    }

    @Test fun submitFailureShowsMessage() = runBlocking {
        val s = store(Fake(fail = true))
        s.submit("5", "5", "1995")
        assertTrue(s.errorMessage!!.contains("connection"))
    }
}
