package com.ravers.app.checkout

import com.ravers.app.features.checkout.SdkOutcome
import com.ravers.app.features.checkout.SdkSession
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SdkSessionTest {
    private class Fake {
        val callbacks = mutableListOf<(SdkOutcome) -> Unit>()
        var clears = 0
        val session = SdkSession(clear = { clears++ })
        suspend fun run() = session.run { callbacks += it }
    }

    @Test fun `result resumes once and a second callback is ignored`() = runBlocking {
        val f = Fake()
        val r = async(start = CoroutineStart.UNDISPATCHED) { f.run() }
        f.callbacks[0](SdkOutcome.Returned)
        f.callbacks[0](SdkOutcome.Failed("late"))
        assertEquals(SdkOutcome.Returned, r.await())
        assertEquals(1, f.clears)
    }

    @Test fun `cancellation clears the callback and a late result is harmless`() = runBlocking {
        val f = Fake()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { f.run() }
        job.cancelAndJoin()
        assertEquals(1, f.clears)
        f.callbacks[0](SdkOutcome.Returned)
        assertEquals(1, f.clears)
    }

    @Test fun `a second call cancels the first so nothing hangs`() = runBlocking {
        val f = Fake()
        val first = async(start = CoroutineStart.UNDISPATCHED) { f.run() }
        val second = async(start = CoroutineStart.UNDISPATCHED) { f.run() }
        assertEquals(SdkOutcome.Cancelled, first.await())
        f.callbacks[0](SdkOutcome.Returned) // stale callback of the first call
        assertTrue(!second.isCompleted)
        f.callbacks[1](SdkOutcome.Returned)
        assertEquals(SdkOutcome.Returned, second.await())
    }

    @Test fun `a throwing start becomes Failed and releases the callback`() = runBlocking {
        val f = Fake()
        val r = f.session.run { error("boom") }
        assertEquals(SdkOutcome.Failed("boom"), r)
        assertEquals(1, f.clears)
    }
}
