package com.ravers.app.walletcore

import com.ravers.app.core.model.PartyLineup
import com.ravers.app.core.model.PartyPass
import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.PartyPassList
import com.ravers.app.core.wallet.PartyTotals
import com.ravers.app.core.wallet.PassState
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.features.organizer.OrganizerMessages
import com.ravers.app.features.organizer.OrganizerStore
import com.ravers.app.features.organizer.autoOpenParty
import com.ravers.app.features.organizer.canCreateParty
import com.ravers.app.features.organizer.canOpenEditor
import com.ravers.app.features.organizer.ownPartyRows
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Organizer party pass (202611260018): the overview flag, the pass list, the store and the screen rules. */
class PartyPassTest {

    private fun party(ref: String) = PartyTotals(eid = ref.hashCode(), eventRef = ref, name = ref, status = "open")
    private val start = Instant.parse("2026-12-05T15:30:00Z")
    private fun row(id: String) = PartyRow(
        id = id, name = id, venue = "Hall", city = "Pune", startsAt = start, endsAt = start,
        lineup = listOf(PartyLineup("21:00", "A")), passes = listOf(PartyPass("p1", "P", 100, 10)), status = "draft",
    )

    @Test fun overviewParsesHasPartyPass() {
        val with = WalletJson.decodeFromString(OrganizerOverview.serializer(), """{"ok":true,"role":"admin","has_party_pass":true,"parties":[]}""")
        assertTrue(with.hasPartyPass)
        val without = WalletJson.decodeFromString(OrganizerOverview.serializer(), """{"ok":true,"role":"admin","parties":[]}""")
        assertFalse(without.hasPartyPass)
    }

    @Test fun passListParsesAndEachRowKnowsItsState() {
        val list = WalletJson.decodeFromString(PartyPassList.serializer(), """{"ok":true,"passes":[
            {"id":"a","user_id":"u1","email":"a@x.in","granted_at":"2026-11-26T10:00:00Z"},
            {"id":"b","user_id":"u2","email":"b@x.in","used_at":"2026-11-26T11:00:00Z","used_party":"void","used_party_name":"Void"},
            {"id":"c","user_id":"u3","revoked_at":"2026-11-26T12:00:00Z"}]}""")
        assertEquals(listOf(PassState.Unused, PassState.Used, PassState.Revoked), list.passes.map { it.state })
        assertEquals("Void", list.passes[1].usedPartyName)
        assertNull(list.passes[2].email)
    }

    @Test fun setPassNeedsAnEmailAndMapsRefusals() = runBlocking {
        val fake = FakeOrganizerService()
        val store = OrganizerStore(fake)
        assertEquals(OrganizerMessages.ENTER_EMAIL, store.setPass("  ", true))
        assertTrue(fake.passSets.isEmpty())

        fake.passSetReply = WalletResult.Approved(SpendResult(ok = false, code = "NO_SUCH_USER"))
        assertEquals(OrganizerMessages.NO_SUCH_USER, store.setPass("x@y.in", true))
        fake.passSetReply = WalletResult.Approved(SpendResult(ok = false, code = "BAD_REQUEST"))
        assertEquals("Check the email. Super admins don't need a pass.", store.setPass("boss@y.in", true))

        fake.passSetReply = WalletResult.Approved(SpendResult(ok = true))
        fake.passesReply = WalletResult.Approved(PartyPassList(ok = true, passes = listOf(
            com.ravers.app.core.wallet.PartyPassRow(id = "a", userId = "u1", email = "x@y.in"))))
        assertNull(store.setPass(" x@y.in ", true))
        assertEquals("x@y.in" to true, fake.passSets.last())
        assertEquals(1, store.passes.size)
    }

    @Test fun superAdminsSeeEveryPageOrganizersOnlyTheirs() {
        val rows = listOf(row("mine"), row("theirs"))
        val ov = OrganizerOverview(ok = true, role = "admin", parties = listOf(party("mine")))
        assertEquals(listOf("mine", "theirs"), ownPartyRows(WalletRole.SuperAdmin, rows, ov).map { it.id })
        assertEquals(listOf("mine"), ownPartyRows(WalletRole.Admin, rows, ov).map { it.id })
    }

    @Test fun createShowsForSuperAdminsAndPassHolders() {
        val plain = OrganizerOverview(ok = true, role = "admin")
        val holder = plain.copy(hasPartyPass = true)
        assertTrue(canCreateParty(WalletRole.SuperAdmin, plain))
        assertTrue(canCreateParty(WalletRole.Admin, holder))
        assertFalse(canCreateParty(WalletRole.Admin, plain))
    }

    @Test fun theEditorOpensOnlyForPartiesTheCallerCanEdit() {
        val ov = OrganizerOverview(ok = true, role = "admin", parties = listOf(party("mine").copy(canEdit = true)))
        assertTrue(canOpenEditor(WalletRole.Admin, ov, "mine"))
        assertFalse(canOpenEditor(WalletRole.Admin, ov, "theirs"))
        assertFalse("no pass: no new party", canOpenEditor(WalletRole.Admin, ov, null))
        assertTrue(canOpenEditor(WalletRole.Admin, ov.copy(hasPartyPass = true), null))
        assertTrue(canOpenEditor(WalletRole.SuperAdmin, ov, "theirs"))
    }

    @Test fun aPassHolderSeesTheListNotTheirOnlyParty() {
        assertEquals(7, autoOpenParty(WalletRole.Admin, listOf(PartyTotals(7, "e", "P", status = "open"))))
        assertNull(autoOpenParty(WalletRole.Admin, listOf(PartyTotals(7, "e", "P", status = "open")), hasPartyPass = true))
    }
}
