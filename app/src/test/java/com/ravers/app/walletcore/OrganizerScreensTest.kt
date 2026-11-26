package com.ravers.app.walletcore

import com.ravers.app.core.util.Fmt
import com.ravers.app.core.wallet.AdminTotal
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.PartyTotals
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.features.organizer.OrganizerMessages
import com.ravers.app.features.organizer.OrganizerStore
import com.ravers.app.features.organizer.adminLabel
import com.ravers.app.features.organizer.autoOpenParty
import com.ravers.app.features.organizer.canManageAdmins
import com.ravers.app.features.organizer.canRemoveAdmin
import com.ravers.app.features.organizer.grandTotal
import com.ravers.app.features.organizer.isYou
import com.ravers.app.features.organizer.lastPaymentLabel
import com.ravers.app.features.organizer.organizerMenuVisible
import com.ravers.app.features.organizer.overviewRole
import com.ravers.app.features.organizer.showFormerChip
import com.ravers.app.core.wallet.WalletJson
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Organizer screens (Task 5): the Profile row, landing, "You" marking and labels. */
class OrganizerScreensTest {

    private fun party(eid: Int, total: Long = 0) =
        PartyTotals(eid = eid, eventRef = "evt-$eid", name = "P$eid", status = "open", total = total)

    @Test fun organizerMenuOnlyForAdminsAndSuperAdminsWithTheWalletVisible() {
        assertTrue(organizerMenuVisible(WalletRole.Admin, walletVisible = true))
        assertTrue(organizerMenuVisible(WalletRole.SuperAdmin, walletVisible = true))
        assertFalse(organizerMenuVisible(WalletRole.User, walletVisible = true))
        assertFalse(organizerMenuVisible(WalletRole.Admin, walletVisible = false))
        assertFalse(organizerMenuVisible(WalletRole.SuperAdmin, walletVisible = false))
        assertFalse(organizerMenuVisible(WalletRole.User, walletVisible = false))
    }

    @Test fun overviewRoleComesFromTheServerReply() {
        assertEquals(WalletRole.SuperAdmin, overviewRole(OrganizerOverview(ok = true, role = "super_admin")))
        assertEquals(WalletRole.Admin, overviewRole(OrganizerOverview(ok = true, role = "admin")))
        // an ok overview without a role is never treated as a super admin
        assertEquals(WalletRole.Admin, overviewRole(OrganizerOverview(ok = true, role = null)))
    }

    @Test fun anAdminWithOnePartyOpensStraightIntoIt() {
        assertEquals(7, autoOpenParty(WalletRole.Admin, listOf(party(7))))
        assertNull("several parties: the list", autoOpenParty(WalletRole.Admin, listOf(party(1), party(2))))
        assertNull("no parties: the empty list", autoOpenParty(WalletRole.Admin, emptyList()))
        assertNull("super admins always see the list", autoOpenParty(WalletRole.SuperAdmin, listOf(party(7))))
    }

    @Test fun grandTotalAddsEveryParty() {
        assertEquals(0L, grandTotal(emptyList()))
        assertEquals(650L, grandTotal(listOf(party(1, 450), party(2, 0), party(3, 200))))
    }

    @Test fun onlySuperAdminsManageAdmins() {
        assertTrue(canManageAdmins(WalletRole.SuperAdmin))
        assertTrue("party admins manage their own team", canManageAdmins(WalletRole.Admin))
        assertFalse(canManageAdmins(WalletRole.User))
    }

    @Test fun theSignedInAdminIsYouWhateverTheCase() {
        val a = AdminTotal(userId = "0b7f6c1e-0000-4000-8000-00000000000a", email = "a@b.c")
        assertTrue(isYou(a, "0b7f6c1e-0000-4000-8000-00000000000a"))
        assertTrue(isYou(a, "0B7F6C1E-0000-4000-8000-00000000000A"))
        assertFalse(isYou(a, "0b7f6c1e-0000-4000-8000-00000000000b"))
    }

    @Test fun adminLabelPrefersTheName() {
        assertEquals("Milind", adminLabel(AdminTotal(userId = "u", email = "a@b.c", name = "Milind")))
        assertEquals("a@b.c", adminLabel(AdminTotal(userId = "u", email = "a@b.c", name = null)))
        assertEquals("a@b.c", adminLabel(AdminTotal(userId = "u", email = "a@b.c", name = "  ")))
    }

    @Test fun adminLabelFallsBackToDeletedAccount() {
        assertEquals("Deleted account", adminLabel(AdminTotal(userId = "u", email = null, name = null)))
        assertEquals("Deleted account", adminLabel(AdminTotal(userId = "u", email = " ", name = "")))
        assertEquals("Milind", adminLabel(AdminTotal(userId = "u", email = null, name = "Milind")))
    }

    @Test fun anAdminWithANullEmailDecodes() {
        val a = WalletJson.decodeFromString(
            AdminTotal.serializer(),
            """{"user_id":"u1","email":null,"name":null,"total":250,"receipts":2,"last_at":null,"is_party_admin":false}""",
        )
        assertNull(a.email)
        assertEquals(250L, a.total)
        assertFalse(a.isPartyAdmin)
        assertEquals("Deleted account", adminLabel(a))
        assertFalse("no email: nothing to remove by", canRemoveAdmin(a.copy(isPartyAdmin = true), manage = true))
    }

    @Test fun isPartyAdminDecodesAndDefaultsToFalse() {
        val flagged = WalletJson.decodeFromString(
            AdminTotal.serializer(), """{"user_id":"u1","email":"a@b.c","is_party_admin":true}""",
        )
        assertTrue(flagged.isPartyAdmin)
        // an older server (202611170007) sends no flag: treated as not a party admin (no remove offered)
        val old = WalletJson.decodeFromString(AdminTotal.serializer(), """{"user_id":"u1","email":"a@b.c"}""")
        assertFalse(old.isPartyAdmin)
    }

    @Test fun removeOnlyOnCurrentPartyAdminsForSuperAdmins() {
        val current = AdminTotal(userId = "u", email = "a@b.c", isPartyAdmin = true)
        val former = AdminTotal(userId = "u", email = "a@b.c", total = 200, isPartyAdmin = false)
        assertTrue(canRemoveAdmin(current, manage = true))
        assertFalse("not a super admin", canRemoveAdmin(current, manage = false))
        assertFalse("former admin with receipts: remove would change nothing", canRemoveAdmin(former, manage = true))
        assertFalse(canRemoveAdmin(current.copy(email = null), manage = true))
        assertFalse("not yourself", canRemoveAdmin(current, manage = true, you = true))
    }

    @Test fun formerChipOnlyForOthersWhoAreNoLongerPartyAdmins() {
        val current = AdminTotal(userId = "u", email = "a@b.c", isPartyAdmin = true)
        val former = AdminTotal(userId = "u", email = "a@b.c", isPartyAdmin = false)
        assertTrue(showFormerChip(former, you = false))
        assertFalse(showFormerChip(current, you = false))
        assertFalse("the signed-in super admin's own row shows You only", showFormerChip(former, you = true))
        assertFalse(showFormerChip(current, you = true))
    }

    @Test fun lastPaymentLabelUsesTheTime() {
        val at = "2026-11-17T16:12:00+00:00"
        assertEquals("last " + Fmt.time(Instant.parse(at)), lastPaymentLabel(at))
        assertNull(lastPaymentLabel(null))
        assertNull(lastPaymentLabel("not a time"))
    }

    // -- copy: the email hint is only for add / remove ----------------------------------------------

    @Test fun badRequestEmailCopyOnlyForSetAdmin() = runBlocking {
        assertEquals("Check the email and try again.", OrganizerMessages.forSetCode("BAD_REQUEST"))
        assertNotEquals("Check the email and try again.", OrganizerMessages.forCode("BAD_REQUEST"))
        val service = FakeOrganizerService()
        service.overviewReply = WalletResult.Approved(OrganizerOverview(ok = false, code = null))
        val store = OrganizerStore(service)
        store.refresh()
        assertNotEquals("Check the email and try again.", store.error)
        service.overviewReply = WalletResult.Declined("BAD_REQUEST", null, 400)
        store.refresh()
        assertNotEquals("Check the email and try again.", store.error)
        service.setReply = WalletResult.Approved(SpendResult(ok = false, code = "BAD_REQUEST"))
        assertEquals("Check the email and try again.", store.setAdmin(1, "a@b.c", true))
        service.setReply = WalletResult.Declined("BAD_REQUEST", null, 400)
        assertEquals("Check the email and try again.", store.setAdmin(1, "a@b.c", true))
    }
}
