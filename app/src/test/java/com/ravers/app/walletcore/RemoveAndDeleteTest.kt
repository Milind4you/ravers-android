package com.ravers.app.walletcore

import com.ravers.app.services.PartyAdminList
import com.ravers.app.services.PartyWriteReply
import com.ravers.app.core.wallet.AdminTotal
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.PartyPassList
import com.ravers.app.core.wallet.PartyPassRow
import com.ravers.app.core.wallet.PartyTotals
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.organizer.OrganizerStore
import com.ravers.app.features.organizer.PartyDeletePrompt
import com.ravers.app.features.organizer.PartyDeletion
import com.ravers.app.features.organizer.canRemoveOrganizer
import com.ravers.app.features.organizer.organizerAccess
import com.ravers.app.features.organizer.removeOrganizerMessage
import com.ravers.app.services.PartyEditing
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The super admin's Delete on a party card and Remove organizer. The iPhone app has the same cases. */
class RemoveAndDeleteTest {
    private class Editing : PartyEditing {
        val calls = mutableListOf<String>()
        var status: WalletResult<PartyWriteReply> = WalletResult.Approved(PartyWriteReply(ok = true))
        var deletes = ArrayDeque<WalletResult<PartyWriteReply>>()
        override suspend fun list() = WalletResult.Approved(PartyAdminList(emptyList(), emptyMap()))
        override suspend fun save(body: JsonObject) = error("not used")
        override suspend fun setStatus(id: String, status: String) = this.status.also { calls += "$status $id" }
        override suspend fun uploadPoster(path: String, jpeg: ByteArray) = error("not used")
        override suspend fun delete(id: String): WalletResult<PartyWriteReply> {
            calls += "delete $id"
            return deletes.removeFirstOrNull() ?: WalletResult.Approved(PartyWriteReply(ok = true))
        }
    }

    private var changes = 0
    private fun deletion(e: Editing) = PartyDeletion(e) { changes++ }
    private fun no(code: String) = WalletResult.Approved(PartyWriteReply(ok = false, code = code))

    @Test fun aPartyWithNoPaidPassesIsJustDeleted() = runBlocking {
        val e = Editing()
        val d = deletion(e)
        assertFalse(d.confirm())
        d.ask("part", "Part", hasPaidPasses = false)
        assertEquals("Delete party", d.prompt?.confirmTitle)
        assertTrue(e.calls.isEmpty())
        assertTrue(d.confirm())
        assertEquals(listOf("delete part"), e.calls)
        assertNull(d.prompt)
        assertEquals(1, changes)
    }

    @Test fun paidPassesAreRefundedFirstAndTheQuestionSaysSo() = runBlocking {
        val e = Editing()
        val d = deletion(e)
        d.ask("void", "Void", hasPaidPasses = true)
        assertEquals("Refund and delete", d.prompt?.confirmTitle)
        assertTrue(d.prompt!!.message.contains("refunds every pass"))
        assertTrue(d.confirm())
        assertEquals(listOf("cancelled void", "delete void"), e.calls)
    }

    @Test fun aPassSoldInTheMeantimeAsksAgainBeforeRefunding() = runBlocking {
        val e = Editing().apply { deletes += no("HAS_SALES") }
        val d = deletion(e)
        d.ask("part", "Part", hasPaidPasses = false)
        assertFalse(d.confirm())
        assertEquals(listOf("delete part"), e.calls)
        assertEquals(PartyDeletePrompt("part", "Part", refund = true), d.prompt)
        assertEquals(0, changes)
        assertTrue(d.confirm())
        assertEquals(listOf("delete part", "cancelled part", "delete part"), e.calls)
    }

    @Test fun aFailedRefundNeverDeletes() = runBlocking {
        val e = Editing().apply { status = WalletResult.Failure(FailureKind.Network) }
        val d = deletion(e)
        d.ask("void", "Void", hasPaidPasses = true)
        assertFalse(d.confirm())
        assertEquals(listOf("cancelled void"), e.calls)
        assertNotNull(d.prompt?.problem)
        assertTrue(d.prompt!!.refund)
        assertFalse(d.busy)
    }

    @Test fun aRefundedPartyThatIsStillThereSaysSo() = runBlocking {
        val e = Editing().apply { deletes += WalletResult.Failure(FailureKind.Network) }
        val d = deletion(e)
        d.ask("void", "Void", hasPaidPasses = true)
        assertFalse(d.confirm())
        assertTrue(d.prompt!!.message.startsWith(PartyDeletion.REFUNDED))
        assertFalse(d.prompt!!.refund)
        assertEquals(1, changes)
        assertTrue(d.confirm())
        assertEquals(listOf("cancelled void", "delete void", "delete void"), e.calls)
    }

    // -- organizers --

    private fun admin(id: String, email: String?, current: Boolean = true) = AdminTotal(userId = id, email = email, isPartyAdmin = current)
    private val parties = listOf(
        PartyTotals(1, "a", "Alpha", status = "open", admins = listOf(admin("U1", "one@x.y"), admin("u2", "two@x.y"))),
        PartyTotals(2, "b", "Beta", status = "open", admins = listOf(admin("u1", "one@x.y", current = false))),
        PartyTotals(3, "c", "Gamma", status = "open", admins = listOf(admin("u1", "one@x.y"))),
    )
    private val pass = PartyPassRow(id = "p", userId = "u1", email = "one@x.y")

    @Test fun accessIsTheCurrentTeamsAndAnUnusedPass() {
        val a = organizerAccess(parties, listOf(pass), "u1")
        assertEquals(listOf(1 to "one@x.y", 3 to "one@x.y"), a.teams)
        assertEquals("one@x.y", a.passEmail)
        assertNull(organizerAccess(parties, listOf(pass.copy(usedAt = "2026-12-01")), "u1").passEmail)
        assertTrue(organizerAccess(parties, emptyList(), "u9").isEmpty)
        assertTrue(canRemoveOrganizer(a, "u1", "u2"))
        assertFalse(canRemoveOrganizer(a, "u1", "U1"))
        val text = removeOrganizerMessage("Asha", a)
        assertTrue(text.contains("Alpha, Gamma") && text.contains("pass is taken back") && text.contains("past takings stay"))
    }

    private suspend fun loaded(s: FakeOrganizerService): OrganizerStore {
        s.overviewReply = WalletResult.Approved(OrganizerOverview(ok = true, role = "super_admin", parties = parties))
        s.passesReply = WalletResult.Approved(PartyPassList(ok = true, passes = listOf(pass)))
        return OrganizerStore(s).apply { refresh(); refreshPasses() }
    }

    @Test fun removingTakesThemOffEveryTeamAndOnlyThem() = runBlocking {
        val s = FakeOrganizerService()
        assertNull(loaded(s).removeOrganizer("u1"))
        assertEquals(listOf(Triple(1, "one@x.y", false), Triple(3, "one@x.y", false)), s.sets)
        assertEquals(listOf("one@x.y" to false), s.passSets)
        assertEquals(2, s.overviewCalls)
    }

    @Test fun aRefusalStopsAndSaysWhy() = runBlocking {
        val s = FakeOrganizerService()
        val store = loaded(s)
        s.setReply = WalletResult.Approved(SpendResult(ok = false, code = "NOT_ADMIN"))
        assertNotNull(store.removeOrganizer("u1"))
        assertEquals(1, s.sets.size)
        assertTrue(s.passSets.isEmpty())
        assertEquals(2, s.overviewCalls)
    }
}
