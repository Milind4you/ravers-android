package com.ravers.app.walletcore

import com.ravers.app.core.wallet.AdminTotal
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.PartyEditSetReply
import com.ravers.app.core.wallet.PartyTotals
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.features.organizer.EditControl
import com.ravers.app.features.organizer.OrganizerStore
import com.ravers.app.features.organizer.canEditParty
import com.ravers.app.features.organizer.canManageTeam
import com.ravers.app.features.organizer.canOpenEditor
import com.ravers.app.features.organizer.canRemoveAdmin
import com.ravers.app.features.organizer.editControl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who may edit a party and choose who else can (202612230038). The iPhone app has the same cases. */
class PartyRightsTest {
    private val rohan = AdminTotal(userId = "u2", email = "rohan@x.y", isPartyAdmin = true)
    private val asha = AdminTotal(userId = "u1", email = "asha@x.y", isPartyAdmin = true, canEdit = true, isOrganizer = true)
    private fun party(edit: Boolean = false, manage: Boolean = false, rohanEdits: Boolean = false) =
        PartyTotals(1, "part", "Part", status = "open", admins = listOf(asha, rohan.copy(canEdit = rohanEdits)), canEdit = edit, canManage = manage)

    @Test fun eachRoleGetsItsOwnButtons() {
        // super admin, organizer, member with editing on, member with editing off
        val cases = listOf(
            Triple(WalletRole.SuperAdmin, party(edit = true, manage = true), true to true),
            Triple(WalletRole.Admin, party(edit = true, manage = true), true to true),
            Triple(WalletRole.Admin, party(edit = true), true to false),
            Triple(WalletRole.Admin, party(), false to false),
            Triple(WalletRole.User, party(edit = true, manage = true), false to false),
        )
        cases.forEach { (role, p, want) -> assertEquals("$role $p", want, canEditParty(role, p) to canManageTeam(role, p)) }
    }

    @Test fun aServerWithoutTheRuleMeansNoForAdminsAndYesForSuperAdmins() {
        val old = WalletJson.decodeFromString(
            OrganizerOverview.serializer(),
            """{"ok":true,"role":"admin","parties":[{"eid":1,"event_ref":"part","name":"Part","status":"open","admins":[{"user_id":"u2","email":"r@x.y","is_party_admin":true}]}]}""",
        ).parties.single()
        assertFalse(canEditParty(WalletRole.Admin, old))
        assertFalse(canManageTeam(WalletRole.Admin, old))
        assertTrue(canEditParty(WalletRole.SuperAdmin, old))
        assertTrue(canManageTeam(WalletRole.SuperAdmin, old))
        assertFalse(old.admins.single().canEdit)
        assertFalse(old.admins.single().isOrganizer)
    }

    @Test fun theNewFieldsAreRead() {
        val p = WalletJson.decodeFromString(
            PartyTotals.serializer(),
            """{"eid":1,"event_ref":"part","name":"Part","status":"open","can_edit":true,"can_manage":true,"admins":[{"user_id":"u1","is_party_admin":true,"can_edit":true,"is_organizer":true}]}""",
        )
        assertTrue(p.canEdit && p.canManage && p.admins.single().canEdit && p.admins.single().isOrganizer)
    }

    @Test fun theEditorNeedsTheRight() {
        fun ov(p: PartyTotals) = OrganizerOverview(ok = true, role = "admin", parties = listOf(p))
        assertTrue(canOpenEditor(WalletRole.Admin, ov(party(edit = true)), "part"))
        assertFalse(canOpenEditor(WalletRole.Admin, ov(party()), "part"))
    }

    @Test fun theSwitchIsForManagersAndNeverOnTheOrganizer() {
        assertEquals(EditControl.Switch, editControl(rohan, manage = true))
        assertEquals(EditControl.None, editControl(asha, manage = true))
        assertEquals(EditControl.None, editControl(asha, manage = false))
        assertEquals(EditControl.Tag, editControl(rohan.copy(canEdit = true), manage = false))
        assertEquals(EditControl.None, editControl(rohan, manage = false))
        val left = rohan.copy(isPartyAdmin = false, total = 200)
        assertEquals("took payments but left the team", EditControl.None, editControl(left, manage = true))
        assertEquals(EditControl.None, editControl(left, manage = false))
    }

    @Test fun onlyASuperAdminRemovesTheOrganizer() {
        assertFalse(canRemoveAdmin(asha, manage = true))
        assertTrue(canRemoveAdmin(asha, manage = true, superAdmin = true))
        assertFalse("never yourself", canRemoveAdmin(asha, manage = true, you = true, superAdmin = true))
        assertTrue(canRemoveAdmin(rohan, manage = true))
    }

    private fun overview(rohanEdits: Boolean) = WalletResult.Approved(
        OrganizerOverview(ok = true, role = "admin", parties = listOf(party(edit = true, manage = true, rohanEdits = rohanEdits))),
    )
    private fun OrganizerStore.rohan() = overview!!.parties.single().admins.last()
    private suspend fun store(s: FakeOrganizerService) = OrganizerStore(s).apply { refresh() }

    @Test fun turningItOnIsSentAndShown() = runBlocking {
        val s = FakeOrganizerService().apply { overviewReply = overview(false) }
        val store = store(s)
        s.overviewReply = overview(true)
        assertNull(store.setCanEdit(1, "u2", true))
        assertEquals(listOf(Triple(1, "u2", true)), s.editSets)
        assertTrue(store.canEditShown(1, store.rohan()))
        assertFalse(store.savingEdit(1, "u2"))
    }

    @Test fun aSavedSwitchStaysEvenWhenTheReloadFails() = runBlocking {
        val s = FakeOrganizerService().apply { overviewReply = overview(false) }
        val store = store(s)
        s.overviewReply = WalletResult.Failure(FailureKind.Network)
        assertNull(store.setCanEdit(1, "U2", true))
        assertTrue(store.canEditShown(1, store.rohan()))
    }

    @Test fun aRefusalGoesBackAndSaysWhy() = runBlocking {
        val s = FakeOrganizerService().apply { overviewReply = overview(false) }
        val store = store(s)
        for ((code, text) in listOf(
            "NOT_FOUND" to "That person isn't on the team any more.",
            "NOT_ADMIN" to "Only the organizer or a RAVERS.IN super admin can choose who edits this party.",
        )) {
            s.editReply = WalletResult.Approved(PartyEditSetReply(ok = false, code = code))
            assertEquals(text, store.setCanEdit(1, "u2", true))
            assertFalse(store.canEditShown(1, store.rohan()))
            assertFalse(store.savingEdit(1, "u2"))
        }
        s.editReply = WalletResult.Failure(FailureKind.Network)
        assertTrue(store.setCanEdit(1, "u2", true)!!.isNotBlank())
        assertFalse(store.canEditShown(1, store.rohan()))
    }

    @Test fun aRefreshDuringASaveKeepsTheNewValueAndASecondTapIsIgnored() = runBlocking {
        val s = FakeOrganizerService().apply { overviewReply = overview(false); editGate = CompletableDeferred() }
        val store = store(s)
        val save = launch(start = CoroutineStart.UNDISPATCHED) { store.setCanEdit(1, "u2", true) }
        assertTrue(store.savingEdit(1, "u2"))
        store.refresh() // still the old answer
        assertTrue(store.canEditShown(1, store.rohan()))
        assertNull(store.setCanEdit(1, "u2", false))
        assertEquals(1, s.editSets.size)
        s.overviewReply = overview(true)
        s.editGate!!.complete(Unit)
        save.join()
        assertTrue(store.canEditShown(1, store.rohan()))
    }

    @Test fun anAnswerAskedForBeforeTheSaveDoesNotFlipItBack() = runBlocking {
        val s = FakeOrganizerService().apply { overviewReply = overview(false) }
        val store = store(s)
        s.overviewGate = CompletableDeferred()
        val poll = launch(start = CoroutineStart.UNDISPATCHED) { store.refresh() } // answers with the old value, late
        val gate = s.overviewGate!!
        s.overviewGate = null
        s.overviewReply = overview(true)
        assertNull(store.setCanEdit(1, "u2", true))
        gate.complete(Unit)
        poll.join()
        assertTrue(store.canEditShown(1, store.rohan()))
    }

    @Test fun signingOutForgetsASwitch() = runBlocking {
        val s = FakeOrganizerService().apply { overviewReply = overview(false); editGate = CompletableDeferred() }
        val store = store(s)
        val save = launch(start = CoroutineStart.UNDISPATCHED) { store.setCanEdit(1, "u2", true) }
        store.signedOut()
        assertFalse(store.savingEdit(1, "u2"))
        s.editGate!!.complete(Unit)
        save.join()
        assertNull(store.overview)
    }
}
