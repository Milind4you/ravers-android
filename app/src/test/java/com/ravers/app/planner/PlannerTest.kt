package com.ravers.app.planner

import com.ravers.app.app.AppTab
import com.ravers.app.features.planner.PlannerStore
import com.ravers.app.features.planner.starters
import com.ravers.app.services.PlannerReply
import com.ravers.app.services.PlannerRequest
import com.ravers.app.services.PlannerResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerTest {
    private val asked = mutableListOf<PlannerRequest>()
    private var answer: suspend (PlannerRequest) -> PlannerResult = { PlannerResult.Ok(PlannerReply("Pune on the 30th.")) }
    private val store = PlannerStore({ asked += it; answer(it) }, CoroutineScope(Dispatchers.Unconfined))

    @Test fun answersAndReadsItBack() {
        var spoken = ""
        assertTrue(store.send(" Party? ", "Pune", listOf("House")) { spoken = it })
        assertEquals("Pune on the 30th.", spoken)
        store.send("And clothes?", "Pune", emptyList())
        assertEquals(listOf("Party?", "And clothes?"), asked.map { it.message })
        assertEquals(4, store.lines.size)
    }

    @Test fun refusesBlankLongAndSecondWhileSending() {
        assertFalse(store.send("  ", "", emptyList()))
        assertFalse(store.send("x".repeat(501), "", emptyList()))
        val gate = CompletableDeferred<PlannerResult>()
        answer = { gate.await() }
        assertTrue(store.send("one", "", emptyList()))
        assertFalse(store.send("two", "", emptyList()))
        gate.complete(PlannerResult.Ok(PlannerReply("ok")))
        assertFalse(store.sending)
        assertEquals(2, store.lines.size)
    }

    @Test fun retryResendsWithoutASecondLine() {
        answer = { PlannerResult.Failed("No connection.") }
        store.send("hi", "", emptyList())
        assertEquals("No connection.", store.error)
        answer = { PlannerResult.Ok(PlannerReply("ok")) }
        store.retry()
        assertNull(store.error)
        assertEquals(listOf("hi", "ok"), store.lines.map { it.text })
    }

    @Test fun aNewMessageReplacesAFailedOne() {
        answer = { PlannerResult.Failed("x") }
        store.send("first", "", emptyList())
        answer = { PlannerResult.Ok(PlannerReply("ok")) }
        store.send("second", "", emptyList())
        assertEquals(listOf("second", "ok"), store.lines.map { it.text })
    }

    @Test fun shopIdsAreUniqueAndStartersFollowTheTab() {
        assertTrue(store.shop.isNotEmpty())
        assertEquals(store.shop.size, store.shop.map { it.id }.toSet().size)
        assertEquals("What's on in Pune?", starters(AppTab.Party, "Pune", null).first())
        assertTrue(starters(AppTab.Vault, "", "Pune Party").first().contains("Pune Party"))
    }
}
