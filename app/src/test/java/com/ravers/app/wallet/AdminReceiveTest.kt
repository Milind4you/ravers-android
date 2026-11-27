package com.ravers.app.wallet

import com.ravers.app.core.wallet.AdminReceiveResponse
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.HistoryItem
import com.ravers.app.core.wallet.PendingPayment
import com.ravers.app.core.wallet.PendingReconciler
import com.ravers.app.core.wallet.ServerClock
import com.ravers.app.core.wallet.WalletLocalState
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.core.wallet.WalletRole
import com.ravers.app.features.wallet.ReceiveLook
import com.ravers.app.features.wallet.ReceiveResult
import com.ravers.app.features.wallet.ReceiveStep
import com.ravers.app.features.wallet.receiveLook
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.features.wallet.WalletStore
import com.ravers.app.features.wallet.receiveAmountProblem
import com.ravers.app.features.wallet.receiveOrderId
import com.ravers.app.services.WalletRoles
import com.ravers.app.walletcore.FakeClockSources
import com.ravers.app.walletcore.FakeKv
import com.ravers.app.walletcore.FakeWalletService
import com.ravers.app.walletcore.SoftwarePayerKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/** Admin Receive Tokens (Task 9): amount checks, the Profile row rule, role loading and decline copy. */
class AdminReceiveTest {
    private class FakeRoles(var reply: WalletResult<String> = WalletResult.Approved("admin")) : WalletRoles {
        var calls = 0
        override suspend fun walletRole(): WalletResult<String> { calls++; return reply }
    }

    private val service = FakeWalletService()
    private val roles = FakeRoles()
    private fun store(kv: FakeKv = FakeKv()): WalletStore {
        return WalletStore(
            "8C1D2E3F-4A5B-4C6D-8E7F-901A2B3C4D5E", service, SoftwarePayerKey(), WalletLocalState(kv),
            ServerClock(kv, FakeClockSources(), prefix = "wallet.clock"), io = EmptyCoroutineContext, roles = roles,
        )
    }

    // -- amount ------------------------------------------------------------------------------------

    @Test fun amountProblems() {
        assertEquals("Enter an amount", receiveAmountProblem("", 5_000))
        assertEquals("Enter an amount", receiveAmountProblem("0", 5_000))
        assertEquals("Enter an amount", receiveAmountProblem("abc", 5_000))
        assertEquals("Up to 5,000 tokens at a time", receiveAmountProblem("6000", 5_000))
        assertEquals("Up to 5,000 tokens at a time", receiveAmountProblem("99999999999999999999", 5_000))
        assertNull(receiveAmountProblem("300", 5_000))
        assertNull(receiveAmountProblem("5000", 5_000))
    }

    // -- copy ---------------------------------------------------------------------------------------

    @Test fun declineCopy() {
        assertEquals("This code was already used", WalletMessages.forCode("CODE_USED"))
        assertEquals("Only RAVERS.IN admins can receive tokens.", WalletMessages.forCode("NOT_ADMIN"))
        assertEquals("Code expired — ask for a new one", WalletMessages.forCode("EXPIRED"))
        assertEquals("Not a valid RAVERS code", WalletMessages.forCode("BAD_SIGNATURE"))
        assertEquals("Not enough Rave Tokens.", WalletMessages.forCode("INSUFFICIENT_FUNDS"))
        // the payer's wallet, not the admin's
        assertEquals("This wallet is blocked.", WalletMessages.forReceiveCode("WALLET_FROZEN"))
        assertEquals("This code was already used", WalletMessages.forReceiveCode("CODE_USED"))
    }

    // -- role ---------------------------------------------------------------------------------------

    @Test fun roleComesFromWalletRoleOnLoad() = runBlocking {
        val s = store()
        assertEquals("a user until loaded", WalletRole.User, s.role)
        s.load()
        assertEquals(WalletRole.Admin, s.role)
        assertEquals(1, roles.calls)
        roles.reply = WalletResult.Approved("super_admin")
        s.load()
        assertEquals(WalletRole.SuperAdmin, s.role)
        assertTrue(s.role.isOrganizer)
        roles.reply = WalletResult.Approved("user")
        s.load()
        assertEquals(WalletRole.User, s.role)
        roles.reply = WalletResult.Approved("admin")
        s.load()
        roles.reply = WalletResult.Failure(FailureKind.Network)
        s.load()
        assertEquals("a network error keeps the saved role", WalletRole.Admin, s.role)
        roles.reply = WalletResult.Declined("NOT_SIGNED_IN")
        s.load()
        assertEquals("a refusal is a user", WalletRole.User, s.role)
    }

    @Test fun savedRoleShowsBeforeTheFirstLoad() = runBlocking {
        val kv = FakeKv()
        store(kv).load()
        val next = store(kv)
        assertEquals("the saved role shows at once on the next launch", WalletRole.Admin, next.role)
        next.signedOut()
        assertEquals(WalletRole.User, store(kv).role)
    }

    @Test fun signOutResetsTheRole() = runBlocking {
        val s = store()
        s.load()
        assertEquals(WalletRole.Admin, s.role)
        s.signedOut()
        assertEquals(WalletRole.User, s.role)
    }

    // -- receive ------------------------------------------------------------------------------------

    @Test fun receiveApproved() = runBlocking {
        val s = store()
        s.load()
        service.receiveReply = WalletResult.Approved(AdminReceiveResponse(status = "APPROVED", receiptId = "r-1", amount = 300))
        assertEquals(ReceiveResult.Approved(300), s.receive("RVR1:qr", 300, eid = 2))
        val (qr, amount, orderId) = service.received.single()
        assertEquals("receive sends eid", listOf(2), service.receivedEids)
        assertEquals("RVR1:qr", qr)
        assertEquals(300L, amount)
        assertEquals(receiveOrderId("RVR1:qr"), orderId)
        assertTrue(orderId, Regex("^[A-Za-z0-9_-]{1,64}$").matches(orderId))
        assertFalse(s.isWorking)
    }

    @Test fun sameQrSameOrderIdSoARetryReplays() {
        assertEquals(receiveOrderId("RVR1:a"), receiveOrderId("RVR1:a"))
        assertTrue(receiveOrderId("RVR1:a") != receiveOrderId("RVR1:b"))
    }

    @Test fun receiveDeclines() = runBlocking {
        val s = store()
        s.load()
        service.receiveReply = WalletResult.Approved(AdminReceiveResponse(status = "DECLINED", code = "CODE_USED", message = "This code was already used"))
        assertEquals(ReceiveResult.Declined("This code was already used"), s.receive("RVR1:qr", 300, eid = 1))
        service.receiveReply = WalletResult.Approved(AdminReceiveResponse(status = "DECLINED", code = "WALLET_FROZEN"))
        assertEquals(ReceiveResult.Declined("This wallet is blocked."), s.receive("RVR1:qr", 300, eid = 1))
        // NOT_ADMIN (revoked meanwhile, or not an admin of this party): the server decides the role again
        service.receiveReply = WalletResult.Declined("NOT_ADMIN", "Only RAVERS.IN admins can receive tokens.", 403)
        val before = roles.calls
        assertEquals(ReceiveResult.Declined("Only RAVERS.IN admins can receive tokens."), s.receive("RVR1:qr", 300, eid = 1))
        assertEquals("role re-read from the server", before + 1, roles.calls)
        assertEquals("still an admin of other parties", WalletRole.Admin, s.role)
        roles.reply = WalletResult.Approved("user")
        s.receive("RVR1:qr", 300, eid = 1)
        assertEquals(WalletRole.User, s.role)
    }

    @Test fun receiptsNotAdminRereadsTheRole() = runBlocking {
        val s = store()
        s.load()
        service.receiptsReply = WalletResult.Declined("NOT_ADMIN", null, 403)
        val before = roles.calls
        s.loadReceipts()
        assertEquals(before + 1, roles.calls)
        assertEquals(WalletRole.Admin, s.role)
    }

    @Test fun aLostReplyIsOutcomeUnknownNeverNothingTaken() = runBlocking {
        val s = store()
        s.load()
        // offline / timeout and 5xx: the receipt may have committed
        for (failure in listOf(FailureKind.Network, FailureKind.Server)) {
            service.receiveReply = WalletResult.Failure(failure)
            val r = s.receive("RVR1:qr", 300, eid = 1)
            assertEquals(failure.name, ReceiveResult.Unknown(WalletMessages.RECEIVE_UNCONFIRMED), r)
        }
        assertTrue(WalletMessages.RECEIVE_UNCONFIRMED.contains("Received"))
        assertFalse(WalletMessages.RECEIVE_UNCONFIRMED.contains("Nothing was taken"))
        // a retry sends the same QR with the same order id, so a committed receipt replays
        service.receiveReply = WalletResult.Approved(AdminReceiveResponse(status = "APPROVED", receiptId = "r-1", amount = 300, replay = true))
        assertEquals(ReceiveResult.Approved(300, replay = true), s.receive("RVR1:qr", 300, eid = 1))
        assertEquals(1, service.received.map { it.third }.distinct().size)
        // a rejected session never reached the server
        service.receiveReply = WalletResult.Failure(FailureKind.Auth)
        assertEquals(ReceiveResult.Declined(WalletMessages.forFailure(FailureKind.Auth)), s.receive("RVR1:qr", 300, eid = 1))
    }

    // -- result screen ------------------------------------------------------------------------------

    @Test fun onlyAnExplicitDeclineSaysNothingWasTaken() {
        // a result lost to a recreate / process restart: not confirmed, check Received (no code to retry)
        val lost = receiveLook(null, hasQr = false)
        assertEquals(ReceiveLook.Unconfirmed(WalletMessages.RECEIVE_CHECK_RECEIVED, canRetry = false), lost)
        assertFalse(lost.detail.contains("Nothing was taken"))
        assertTrue(WalletMessages.RECEIVE_CHECK_RECEIVED.contains("Received"))
        assertEquals(ReceiveLook.Unconfirmed(WalletMessages.RECEIVE_CHECK_RECEIVED, canRetry = false), receiveLook(null, hasQr = true))
        // unknown outcome: RETRY only while the scanned code is still in memory
        val unknown = ReceiveResult.Unknown(WalletMessages.RECEIVE_UNCONFIRMED)
        assertEquals(ReceiveLook.Unconfirmed(WalletMessages.RECEIVE_UNCONFIRMED, canRetry = true), receiveLook(unknown, hasQr = true))
        assertEquals(ReceiveLook.Unconfirmed(WalletMessages.RECEIVE_CHECK_RECEIVED, canRetry = false), receiveLook(unknown, hasQr = false))
        assertEquals(ReceiveLook.Declined("This code was already used"), receiveLook(ReceiveResult.Declined("This code was already used"), hasQr = false))
        assertEquals("Nothing was taken", receiveLook(ReceiveResult.Declined("x"), hasQr = false).detail)
        assertEquals(ReceiveLook.Approved(300, replay = false), receiveLook(ReceiveResult.Approved(300), hasQr = false))
    }

    @Test fun theReceiveFlowLivesInTheStoreAcrossRecreation() = runBlocking {
        val s = store()
        s.load()
        s.setReceiveAmount("300")
        s.showReceiveStep(ReceiveStep.Scan)
        service.receiveReply = WalletResult.Failure(FailureKind.Network)
        s.submitReceive("RVR1:qr", eid = 3)
        // a recreated screen reads all of this back from the store
        assertEquals(ReceiveStep.Done, s.receiveStep)
        assertEquals(ReceiveResult.Unknown(WalletMessages.RECEIVE_UNCONFIRMED), s.receiveResult)
        assertTrue(s.hasReceiveQr)
        assertEquals("300", s.receiveAmountText)
        // RETRY reuses the kept code and amount
        service.receiveReply = WalletResult.Approved(AdminReceiveResponse(status = "APPROVED", receiptId = "r-1", amount = 300, replay = true))
        s.retryReceive()
        assertEquals(ReceiveResult.Approved(300, replay = true), s.receiveResult)
        assertFalse("the code is dropped once the outcome is known", s.hasReceiveQr)
        assertEquals(listOf("RVR1:qr", "RVR1:qr"), service.received.map { it.first })
        assertEquals("RETRY keeps the party", listOf(3, 3), service.receivedEids)
        assertEquals("", s.receiveAmountText)
        // a process restart lands here: the screen was past the scan but the store is fresh
        val fresh = store()
        fresh.restoreReceive(savedStep = ReceiveStep.Working)
        assertEquals(ReceiveStep.Done, fresh.receiveStep)
        assertEquals(null, fresh.receiveResult)
        assertFalse(fresh.hasReceiveQr)
        // sign-out forgets the flow (and the code)
        s.signedOut()
        assertEquals(ReceiveStep.Amount, s.receiveStep)
        assertFalse(s.hasReceiveQr)
    }

    @Test fun notEligibleCopy() {
        assertEquals("That account can't be made an admin.", WalletMessages.forCode("NOT_ELIGIBLE"))
    }

    @Test fun receiveRefusesABadAmountWithoutACall() = runBlocking {
        val s = store()
        assertEquals(ReceiveResult.Declined("Enter an amount"), s.receive("RVR1:qr", 0, eid = 1))
        assertEquals(ReceiveResult.Declined(WalletMessages.RECEIVE_NO_PARTY), s.receive("RVR1:qr", 300, eid = 0))
        assertTrue(service.received.isEmpty())
    }

    // -- payer side -----------------------------------------------------------------------------------

    @Test fun anAdminReceiptSettlesThePayersPendingQr() {
        val pending = listOf(PendingPayment(kid = 7, ctr = 3, amount = 300, ts = 1_000))
        val history = listOf(HistoryItem(type = "admin_receipt", id = "r-1", amount = 300, at = "2026-11-16T12:00:00Z", label = "Paid to RAVERS.IN", kid = 7, ctr = 3))
        val (keep, removed) = PendingReconciler.reconcile(pending, history, serverNowSeconds = 1_010)
        assertTrue(keep.isEmpty())
        assertEquals(pending, removed)
    }
}
