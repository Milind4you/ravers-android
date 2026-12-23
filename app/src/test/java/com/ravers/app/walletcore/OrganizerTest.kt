package com.ravers.app.walletcore

import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.PartyAdminSetRequest
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.features.organizer.OrganizerMessages
import com.ravers.app.features.organizer.OrganizerStore
import com.ravers.app.features.wallet.WalletMessages
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Organizer roles (Task 4): role parsing, the overview model and the organizer store. */
class OrganizerTest {

    // -- role ---------------------------------------------------------------------------------------

    @Test fun roleParse() {
        assertEquals(WalletRole.SuperAdmin, WalletRole.parse("super_admin"))
        assertEquals(WalletRole.Admin, WalletRole.parse("admin"))
        assertEquals(WalletRole.User, WalletRole.parse("user"))
        assertEquals(WalletRole.User, WalletRole.parse("owner"))
        assertEquals(WalletRole.User, WalletRole.parse(""))
        assertEquals(WalletRole.User, WalletRole.parse("ADMIN"))
    }

    @Test fun onlyAdminsAndSuperAdminsAreOrganizers() {
        assertTrue(WalletRole.SuperAdmin.isOrganizer)
        assertTrue(WalletRole.Admin.isOrganizer)
        assertFalse(WalletRole.User.isOrganizer)
    }

    // -- overview model -----------------------------------------------------------------------------

    @Test fun overviewParsesSampleJson() {
        val o = WalletJson.decodeFromString(OrganizerOverview.serializer(), SAMPLE)
        assertTrue(o.ok)
        assertEquals("super_admin", o.role)
        assertNull(o.code)
        assertEquals(2, o.parties.size)
        val void = o.parties[0]
        assertEquals(1, void.eid)
        assertEquals("evt-void-frequency", void.eventRef)
        assertEquals("VOID FREQUENCY", void.name)
        assertEquals("2026-11-28T15:30:00+00:00", void.startsAt)
        assertEquals("open", void.status)
        assertEquals(450L, void.total)
        // ranked by total, as sent
        assertEquals(listOf(300L, 150L), void.admins.map { it.total })
        val top = void.admins[0]
        assertEquals("0b7f6c1e-0000-4000-8000-000000000001", top.userId)
        assertEquals("a@b.c", top.email)
        assertEquals("Milind", top.name)
        assertEquals(1L, top.receipts)
        assertEquals("2026-11-17T10:00:00+00:00", top.lastAt)
        val second = void.admins[1]
        assertNull(second.name)
        assertNull(second.lastAt)
        val empty = o.parties[1]
        assertNull(empty.startsAt)
        assertEquals(0L, empty.total)
        assertTrue(empty.admins.isEmpty())
    }

    @Test fun overviewParsesARefusal() {
        val o = WalletJson.decodeFromString(OrganizerOverview.serializer(), """{"ok":false,"code":"NOT_ADMIN"}""")
        assertFalse(o.ok)
        assertEquals("NOT_ADMIN", o.code)
        assertTrue(o.parties.isEmpty())
    }

    @Test fun partyAdminSetSendsTheRpcArgumentNames() {
        val json = WalletJson.encodeToString(PartyAdminSetRequest.serializer(), PartyAdminSetRequest(2, "x@y.z", true))
        assertEquals("""{"p_eid":2,"p_email":"x@y.z","p_add":true}""", json)
    }

    // -- store --------------------------------------------------------------------------------------

    @Test fun refreshLoadsTheOverview() = runBlocking {
        val service = FakeOrganizerService()
        service.overviewReply = WalletResult.Approved(WalletJson.decodeFromString(OrganizerOverview.serializer(), SAMPLE))
        val store = OrganizerStore(service)
        assertNull(store.overview)
        store.refresh()
        assertEquals(2, store.overview?.parties?.size)
        assertNull(store.error)
    }

    @Test fun aFailedRefreshKeepsTheLastOverview() = runBlocking {
        val service = FakeOrganizerService()
        service.overviewReply = WalletResult.Approved(WalletJson.decodeFromString(OrganizerOverview.serializer(), SAMPLE))
        val store = OrganizerStore(service)
        store.refresh()
        service.overviewReply = WalletResult.Failure(FailureKind.Network)
        store.refresh()
        assertEquals(2, store.overview?.parties?.size)
        assertEquals(WalletMessages.forFailure(FailureKind.Network), store.error)
        // and a good one clears the error
        service.overviewReply = WalletResult.Approved(WalletJson.decodeFromString(OrganizerOverview.serializer(), SAMPLE))
        store.refresh()
        assertNull(store.error)
    }

    @Test fun aRefusedOverviewClearsIt() = runBlocking {
        val service = FakeOrganizerService()
        service.overviewReply = WalletResult.Approved(WalletJson.decodeFromString(OrganizerOverview.serializer(), SAMPLE))
        val store = OrganizerStore(service)
        store.refresh()
        service.overviewReply = WalletResult.Approved(OrganizerOverview(ok = false, code = "NOT_ADMIN"))
        store.refresh()
        assertNull(store.overview)
        assertEquals(OrganizerMessages.forCode("NOT_ADMIN"), store.error)
    }

    @Test fun storeMapsNoSuchUser() = runBlocking {
        val service = FakeOrganizerService()
        service.setReply = WalletResult.Approved(SpendResult(ok = false, code = "NO_SUCH_USER"))
        val store = OrganizerStore(service)
        assertEquals("No RAVERS account uses that email yet. Ask them to sign up first.", store.setAdmin(1, "new@x.y", true))
        assertEquals(listOf(Triple(1, "new@x.y", true)), service.sets)
    }

    @Test fun setAdminOkRefreshesTheOverview() = runBlocking {
        val service = FakeOrganizerService()
        service.overviewReply = WalletResult.Approved(WalletJson.decodeFromString(OrganizerOverview.serializer(), SAMPLE))
        val store = OrganizerStore(service)
        assertNull(store.setAdmin(1, "  New@X.y ", false))
        assertEquals("trimmed", listOf(Triple(1, "New@X.y", false)), service.sets)
        assertEquals(1, service.overviewCalls)
        assertEquals(2, store.overview?.parties?.size)
    }

    @Test fun setAdminOtherOutcomes() = runBlocking {
        val service = FakeOrganizerService()
        val store = OrganizerStore(service)
        assertEquals("Enter an email.", store.setAdmin(1, "  ", true))
        assertTrue("no call for a blank email", service.sets.isEmpty())
        service.setReply = WalletResult.Approved(SpendResult(ok = false, code = "NOT_ADMIN"))
        assertEquals("Only the organizer or a RAVERS.IN super admin can change this team.", store.setAdmin(1, "a@b.c", true))
        service.setReply = WalletResult.Failure(FailureKind.Network)
        assertEquals(WalletMessages.forFailure(FailureKind.Network), store.setAdmin(1, "a@b.c", true))
    }

    @Test fun signOutForgetsTheOverview() = runBlocking {
        val service = FakeOrganizerService()
        service.overviewReply = WalletResult.Approved(WalletJson.decodeFromString(OrganizerOverview.serializer(), SAMPLE))
        val store = OrganizerStore(service)
        store.refresh()
        store.signedOut()
        assertNull(store.overview)
        assertNull(store.error)
    }

    @Test fun partyClosedCopy() {
        assertEquals("This party isn't taking payments.", WalletMessages.forReceiveCode("PARTY_CLOSED"))
    }

    private companion object {
        val SAMPLE = """
            {"ok":true,"role":"super_admin","parties":[
              {"eid":1,"event_ref":"evt-void-frequency","name":"VOID FREQUENCY","starts_at":"2026-11-28T15:30:00+00:00",
               "status":"open","total":450,"admins":[
                 {"user_id":"0b7f6c1e-0000-4000-8000-000000000001","email":"a@b.c","name":"Milind","total":300,"receipts":1,
                  "last_at":"2026-11-17T10:00:00+00:00"},
                 {"user_id":"0b7f6c1e-0000-4000-8000-000000000002","email":"d@e.f","name":null,"total":150,"receipts":2,
                  "last_at":null}]},
              {"eid":2,"event_ref":"evt-bassment-004","name":"BASSMENT 004","starts_at":null,"status":"open","total":0,
               "admins":[]}]}
        """.trimIndent()
    }
}
