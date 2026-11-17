package com.ravers.app.walletcore

import com.ravers.app.core.wallet.AdminReceiptsResponse
import com.ravers.app.core.wallet.AdminReceiveRequest
import com.ravers.app.core.wallet.AdminReceiveResponse
import com.ravers.app.core.wallet.EcdsaLowS
import com.ravers.app.core.wallet.EcdsaP256
import com.ravers.app.core.wallet.HistoryItem
import com.ravers.app.core.wallet.KeyRegisterRequest
import com.ravers.app.core.wallet.KeyRegisterResponse
import com.ravers.app.core.wallet.OpenEvent
import com.ravers.app.core.wallet.OpenEventsResponse
import com.ravers.app.core.wallet.QrPayload
import com.ravers.app.core.wallet.ServerClock
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.TokenLot
import com.ravers.app.core.wallet.TopupCheckout
import com.ravers.app.core.wallet.TopupCompleteResponse
import com.ravers.app.core.wallet.TopupResponse
import com.ravers.app.core.wallet.WalletLocalState
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.core.wallet.WalletSnapshot
import com.ravers.app.features.wallet.NotReadyReason
import com.ravers.app.features.wallet.PaymentPreparation
import com.ravers.app.features.wallet.PaymentSigningResult
import com.ravers.app.features.wallet.WalletKeyState
import com.ravers.app.features.wallet.WalletStore
import com.ravers.app.services.TokenSpending
import com.ravers.app.services.WalletServicing
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext

class FakeWalletService : WalletServicing {
    var snapshot = WalletSnapshot()
    var receiveReply: WalletResult<AdminReceiveResponse> = WalletResult.Approved(AdminReceiveResponse(status = "APPROVED", amount = 0))
    /** (qr, amount, order id) per admin receive call. */
    val received = mutableListOf<Triple<String, Long, String>>()
    /** The party (`eid`) of each admin receive call. */
    val receivedEids = mutableListOf<Int>()
    var receiptsReply: WalletResult<AdminReceiptsResponse> = WalletResult.Approved(AdminReceiptsResponse())
    var registerResult: (KeyRegisterRequest) -> WalletResult<KeyRegisterResponse> = {
        WalletResult.Approved(KeyRegisterResponse(kid = 42, walletId = WID, serverTimeMs = SERVER_MS))
    }
    val registered = mutableListOf<KeyRegisterRequest>()
    val calls = mutableListOf<String>()

    override suspend fun registerKey(request: KeyRegisterRequest): WalletResult<KeyRegisterResponse> {
        calls += "keys"
        registered += request
        return registerResult(request)
    }

    override suspend fun wallet(): WalletResult<WalletSnapshot> {
        calls += "wallet"
        return WalletResult.Approved(snapshot)
    }

    override suspend fun events(): WalletResult<OpenEventsResponse> {
        calls += "events"
        return WalletResult.Approved(OpenEventsResponse(events = listOf(OpenEvent(2, "evt-bassment-004", "Bassment 004", "2026-11-08T16:00:00+00:00", "2026-11-08T23:30:00+00:00"))))
    }

    override suspend fun createTopup(amount: Long): WalletResult<TopupResponse> {
        calls += "topup $amount"
        return WalletResult.Approved(TopupResponse(topupId = TOPUP, checkout = TopupCheckout("dummy", "dummy_order_$TOPUP")))
    }

    override suspend fun completeTopup(topupId: String): WalletResult<TopupCompleteResponse> {
        calls += "complete $topupId"
        snapshot = snapshot.copy(balance = snapshot.balance + 500, lots = snapshot.lots.map { it.copy(remaining = it.remaining + 500) })
        return WalletResult.Approved(TopupCompleteResponse(status = "credited", balance = 2_000))
    }

    override suspend fun adminReceive(request: AdminReceiveRequest): WalletResult<AdminReceiveResponse> {
        calls += "admin receive ${request.amount}"
        received += Triple(request.qr, request.amount, request.orderId)
        receivedEids += request.eid
        return receiveReply
    }

    override suspend fun adminReceipts(): WalletResult<AdminReceiptsResponse> {
        calls += "admin receipts"
        return receiptsReply
    }

    companion object {
        const val WID = "0b9d1f5e-8a7c-4f3e-9d2b-1a2b3c4d5e6f"
        const val TOPUP = "1f2e3d4c-5b6a-4978-8a9b-0c1d2e3f4a5b"
        const val SERVER_MS = 1_793_000_000_000L
    }
}

class FakeSpender : TokenSpending {
    val calls = mutableListOf<String>()
    var reply: WalletResult<SpendResult> = WalletResult.Approved(SpendResult(ok = true, balance = 100))
    override suspend fun spendTokensForOrder(orderId: String): WalletResult<SpendResult> { calls += "order $orderId"; return reply }
    override suspend fun spendTokensForTicket(ticketId: String): WalletResult<SpendResult> { calls += "ticket $ticketId"; return reply }
}

class WalletStoreTest {
    private val user = "8C1D2E3F-4A5B-4C6D-8E7F-901A2B3C4D5E"
    private val log = mutableListOf<String>()
    private val kv = FakeKv(log)
    private val sources = FakeClockSources(elapsed = 10_000)
    private val clock = ServerClock(kv, sources, prefix = "wallet.clock")
    private val keys = SoftwarePayerKey(log)
    private val service = FakeWalletService().apply {
        snapshot = WalletSnapshot(
            walletId = FakeWalletService.WID,
            status = "active",
            balance = 1_500,
            lots = listOf(TokenLot("lot-1", 1_500, 1_500, FAR_FUTURE)),
            serverTimeMs = FakeWalletService.SERVER_MS,
        )
    }
    private val local = WalletLocalState(kv)
    private val spender = FakeSpender()
    private fun store() = WalletStore(user, service, keys, local, clock, wallClockMs = { 1_000L }, io = EmptyCoroutineContext, spender = spender)
    private companion object { const val FAR_FUTURE = "2099-01-01T00:00:00+00:00" }
    private fun iso(epochMs: Long) = kotlinx.datetime.Instant.fromEpochMilliseconds(epochMs).toString()

    private fun registered(): WalletStore = runBlocking {
        val s = store()
        s.load()
        val prompt = s.prepareKeyRegistration()!!
        val r = s.finishKeyRegistration(prompt)
        assertTrue(r is WalletResult.Approved)
        s
    }

    @Test fun loadAppliesSnapshotAndSyncsClock() = runBlocking {
        val s = store()
        assertFalse(s.clockSynced)
        s.load()
        assertTrue(s.clockSynced)
        assertEquals(1_500L, s.snapshot?.balance)
        assertEquals(FakeWalletService.WID, local.walletId)
        assertEquals(FakeWalletService.WID, local.cachedWallet?.walletId)
        assertEquals(WalletKeyState.NeedsRegistration, s.keyState)
        val r = s.readiness()
        assertFalse(r.isReady)
        assertEquals(NotReadyReason.KeyNotRegistered, r.reason)
    }

    @Test fun keyRegistrationSendsAValidProofOfPossession() {
        val s = registered()
        assertEquals(WalletKeyState.Registered, s.keyState)
        assertEquals(42L, local.kid)
        val req = service.registered.single()
        assertEquals("android", req.platform)
        val pub = Base64.getDecoder().decode(req.publicKey)
        val message = "RVRKEY1|${user.lowercase()}|${req.ts}".encodeToByteArray()
        assertTrue(EcdsaP256.verify(pub, message, Base64.getDecoder().decode(req.popSig)))
        assertEquals(FakeWalletService.SERVER_MS / 1000, req.ts) // server-corrected, not the wall clock
        assertTrue(s.readiness().isReady)
    }

    @Test fun payProducesAVerifiableLowSQrAndPendingEntry() = runBlocking {
        val s = registered()
        sources.elapsed += 5_000
        val prep = s.preparePayment(amount = 450)
        val request = (prep as PaymentPreparation.Ready).request
        val signed = s.finishPayment(request) as PaymentSigningResult.Signed
        val parsed = QrPayload.parse(signed.qr.qr)
        assertEquals(0L, parsed.payload.eid)
        assertEquals(UUID.fromString(FakeWalletService.WID), parsed.payload.wid)
        assertEquals(42L, parsed.payload.kid)
        assertEquals(450L, parsed.payload.amt)
        assertEquals(FakeWalletService.SERVER_MS / 1000 + 5, parsed.payload.ts)
        assertEquals(parsed.payload.ts + 120, signed.qr.expiresAt)
        assertTrue(EcdsaLowS.isLowS(parsed.sig))
        assertTrue(EcdsaP256.verify(keys.publicKeyRaw()!!, parsed.signedBytes, parsed.sig))
        assertEquals(request.ctr, parsed.payload.ctr)
        assertEquals(1, s.pending.size)
        assertEquals(1_050L, s.readiness().available)
        assertFalse(signed.qr.toString().contains("RVR1"))
        assertEquals(120L, s.secondsLeft(signed.qr))
    }

    @Test fun counterIsCommittedBeforeSigningAndNeverReused() = runBlocking {
        val s = registered()
        log.clear()
        val first = (s.preparePayment(100) as PaymentPreparation.Ready).request
        s.finishPayment(first)
        val commitIndex = log.indexOfFirst { it.startsWith("commit ctr=") }
        val signIndex = log.indexOf("sign")
        assertTrue("counter commit must precede signing: $log", commitIndex in 0 until signIndex)

        // Auth fails on the next attempt: its counter is burnt, not reused.
        keys.failSign = true
        val second = (s.preparePayment(100) as PaymentPreparation.Ready).request
        val failed = s.finishPayment(second)
        assertTrue(failed is PaymentSigningResult.Failed)
        keys.failSign = false
        // A request can't be signed twice.
        assertTrue(s.finishPayment(second) is PaymentSigningResult.Failed)
        val third = (s.preparePayment(100) as PaymentPreparation.Ready).request
        assertEquals(first.ctr + 1, second.ctr)
        assertEquals(second.ctr + 1, third.ctr)
        // An abandoned prepare (app killed before auth) also burns its counter.
        val reopened = WalletStore(user, service, keys, WalletLocalState(kv), clock, io = EmptyCoroutineContext)
        reopened.load()
        val fourth = (reopened.preparePayment(100) as PaymentPreparation.Ready).request
        assertEquals(third.ctr + 1, fourth.ctr)
    }

    @Test fun counterCommitFailureBlocksSigning() = runBlocking {
        val s = registered()
        log.clear()
        kv.failSyncCommits = true
        val prep = s.preparePayment(100)
        assertEquals(PaymentPreparation.NotReady(NotReadyReason.StorageError), prep)
        assertFalse(log.contains("sign"))
    }

    @Test fun notReadyCases() = runBlocking {
        val s = registered()
        assertEquals(PaymentPreparation.NotReady(NotReadyReason.InvalidAmount), s.preparePayment(0))
        assertEquals(PaymentPreparation.NotReady(NotReadyReason.InsufficientBalance), s.preparePayment(1_501))
        // Reboot: clock unsynced until the next GET /wallet.
        sources.boot = 8
        assertEquals(PaymentPreparation.NotReady(NotReadyReason.ClockNotSynced), s.preparePayment(10))
        s.load()
        assertTrue(s.preparePayment(10) is PaymentPreparation.Ready)
    }

    @Test fun pendingClearsWhenHistoryShowsThePayment() = runBlocking {
        val s = registered()
        val req = (s.preparePayment(450) as PaymentPreparation.Ready).request
        val qr = (s.finishPayment(req) as PaymentSigningResult.Signed).qr
        assertEquals(1, s.pending.size)
        val at = kotlinx.datetime.Instant.fromEpochSeconds(qr.signedAt + 20).toString()
        service.snapshot = service.snapshot.copy(
            balance = 1_050,
            lots = listOf(TokenLot("lot-1", 1_500, 1_050, FAR_FUTURE)),
            history = listOf(HistoryItem("payment", "5d6e7f80-1a2b-4c3d-8e9f-0a1b2c3d4e5f", 0, 450, at, "Main Bar")),
            serverTimeMs = (qr.signedAt + 30) * 1000,
        )
        s.load()
        assertTrue(s.pending.isEmpty())
        assertEquals(1_050L, s.readiness().available)
    }

    @Test fun keyInvalidationDeletesTheKeyAndRequiresReRegistration() = runBlocking {
        val s = registered()
        keys.invalidated = true
        assertEquals(PaymentPreparation.NotReady(NotReadyReason.KeyInvalidated), s.preparePayment(10))
        assertEquals(WalletKeyState.Invalidated, s.keyState)
        assertNull(keys.pair)
        assertNull(local.kid)
        service.registerResult = { WalletResult.Approved(KeyRegisterResponse(kid = 43, walletId = FakeWalletService.WID)) }
        val prompt = s.prepareKeyRegistration()!!
        assertTrue(s.finishKeyRegistration(prompt) is WalletResult.Approved)
        assertEquals(43L, local.kid)
        assertEquals(WalletKeyState.Registered, s.keyState)
        assertEquals(2, keys.generated)
    }

    @Test fun forbiddenRegistrationReplacesTheKey() = runBlocking {
        val s = store()
        s.load()
        service.registerResult = { WalletResult.Declined("FORBIDDEN", null, 403) }
        val prompt = s.prepareKeyRegistration()!!
        val firstKey = keys.publicKeyRaw()!!
        s.finishKeyRegistration(prompt)
        assertNull(keys.pair)
        assertEquals(WalletKeyState.NeedsRegistration, s.keyState)
        service.registerResult = { WalletResult.Approved(KeyRegisterResponse(kid = 50, walletId = FakeWalletService.WID)) }
        s.finishKeyRegistration(s.prepareKeyRegistration()!!)
        assertNotEquals(firstKey.toList(), keys.publicKeyRaw()!!.toList())
        assertEquals(50L, local.kid)
    }

    @Test fun frozenWalletDropsTheKeyAndIsNotReady() = runBlocking {
        val s = registered()
        service.snapshot = service.snapshot.copy(status = "frozen")
        s.load()
        assertNull(keys.pair)
        assertNull(local.kid)
        assertEquals(NotReadyReason.Frozen, s.readiness().reason)
    }

    /** Review finding: the payer alias is device-wide; another account's frozen load must not delete it. */
    @Test fun frozenWalletOfAnotherAccountKeepsThisDevicesKey() = runBlocking {
        val b = registered() // account B owns and registered the device key
        val bKey = keys.publicKeyRaw()!!.toList()
        val aKv = FakeKv()
        val aService = FakeWalletService().apply { snapshot = WalletSnapshot(walletId = "1d2c3b4a-0000-4000-8000-000000000001", status = "frozen", serverTimeMs = FakeWalletService.SERVER_MS) }
        val a = WalletStore("a0000000-0000-4000-8000-00000000000a", aService, keys, WalletLocalState(aKv), ServerClock(aKv, sources, "wallet.clock"), io = EmptyCoroutineContext)
        a.load()
        assertEquals(bKey, keys.publicKeyRaw()!!.toList())
        b.refreshKeyState()
        assertEquals(WalletKeyState.Registered, b.keyState)
        assertTrue(b.readiness().isReady)
    }

    /** Review finding: FORBIDDEN for a key another account registered must not delete it. */
    @Test fun forbiddenForAnotherAccountsKeyKeepsItUntilTheUserChoosesToReplaceIt() = runBlocking {
        val b = registered()
        val bKey = keys.publicKeyRaw()!!.toList()
        val aKv = FakeKv()
        val aService = FakeWalletService().apply {
            snapshot = WalletSnapshot(walletId = null, status = "active", serverTimeMs = FakeWalletService.SERVER_MS)
            registerResult = { WalletResult.Declined("FORBIDDEN", null, 403) }
        }
        val aLocal = WalletLocalState(aKv)
        val a = WalletStore("a0000000-0000-4000-8000-00000000000a", aService, keys, aLocal, ServerClock(aKv, sources, "wallet.clock"), io = EmptyCoroutineContext)
        a.load()
        assertTrue(a.finishKeyRegistration(a.prepareKeyRegistration()!!) is WalletResult.Declined)
        assertEquals(WalletKeyState.InUseByAnotherAccount, a.keyState)
        assertEquals(bKey, keys.publicKeyRaw()!!.toList())
        assertEquals(1, keys.generated)
        // No pointless biometric prompt while the key is someone else's.
        assertNull(a.prepareKeyRegistration())
        b.refreshKeyState()
        assertEquals(WalletKeyState.Registered, b.keyState)

        // The user explicitly takes the phone over: a new key replaces B's.
        aService.registerResult = { WalletResult.Approved(KeyRegisterResponse(kid = 77, walletId = FakeWalletService.WID)) }
        assertTrue(a.finishKeyRegistration(a.prepareKeyRegistration(replaceOtherAccountsKey = true)!!) is WalletResult.Approved)
        assertEquals(77L, aLocal.kid)
        assertEquals(WalletKeyState.Registered, a.keyState)
        assertNotEquals(bKey, keys.publicKeyRaw()!!.toList())
        b.refreshKeyState()
        assertEquals(WalletKeyState.NeedsRegistration, b.keyState)
    }

    @Test fun pendingFromThisPhoneSurvivesAnotherKeysPaymentOfTheSameAmount() = runBlocking {
        val s = registered()
        val qr = (s.finishPayment((s.preparePayment(100) as PaymentPreparation.Ready).request) as PaymentSigningResult.Signed).qr
        val at = kotlinx.datetime.Instant.fromEpochSeconds(qr.signedAt + 10).toString()
        service.snapshot = service.snapshot.copy(
            balance = 1_400,
            lots = listOf(TokenLot("lot-1", 1_500, 1_400, FAR_FUTURE)),
            history = listOf(HistoryItem("payment", "p-other", 2, 100, at, "Main Bar", kid = 77, ctr = 5)),
            serverTimeMs = (qr.signedAt + 20) * 1000,
        )
        s.load()
        assertEquals(1, s.pending.size)
        assertEquals(1_300L, s.readiness().available)
        service.snapshot = service.snapshot.copy(
            balance = 1_300,
            lots = listOf(TokenLot("lot-1", 1_500, 1_300, FAR_FUTURE)),
            history = service.snapshot.history + HistoryItem("payment", "p-ours", 2, 100, at, "Main Bar", kid = qr.kid, ctr = qr.ctr),
        )
        s.load()
        assertTrue(s.pending.isEmpty())
        assertEquals(1_300L, s.readiness().available)
    }

    @Test fun topUpCreatesCompletesAndReloads() = runBlocking {
        val s = registered()
        s.loadEvents()
        assertEquals(1, s.events.size)
        val r = s.topUp(500)
        assertTrue(r is WalletResult.Approved)
        assertEquals(listOf("topup 500", "complete ${FakeWalletService.TOPUP}", "wallet"), service.calls.takeLast(3))
        assertEquals(2_000L, s.snapshot?.balance)
        assertTrue(s.topUp(0) is WalletResult.Declined)
    }

    @Test fun `available excludes lots expired by server clock`() = runBlocking {
        val now = FakeWalletService.SERVER_MS
        service.snapshot = service.snapshot.copy(
            balance = 1_500,
            lots = listOf(
                TokenLot("expired", 1_000, 1_000, iso(now - 1_000)),
                TokenLot("live", 500, 500, iso(now + 3_600_000)),
            ),
        )
        val s = registered()
        assertEquals(500L, s.readiness().available)
        assertEquals(PaymentPreparation.NotReady(NotReadyReason.InsufficientBalance), s.preparePayment(501))
        val req = (s.preparePayment(100) as PaymentPreparation.Ready).request
        s.finishPayment(req)
        assertEquals(400L, s.readiness().available) // 500 - pending 100
        // Time passes on the monotonic clock: the live lot expires too.
        sources.elapsed += 3_700_000
        assertEquals(0L, s.readiness().available)
        assertEquals(NotReadyReason.NoBalance, s.readiness().reason)
    }

    @Test fun `payment QR signs eid 0`() = runBlocking {
        val s = registered()
        val req = (s.preparePayment(amount = 200) as PaymentPreparation.Ready).request
        val signed = s.finishPayment(req) as PaymentSigningResult.Signed
        assertEquals(0L, QrPayload.parse(signed.qr.qr).payload.eid)
        assertEquals(0L, signed.qr.eid)
    }

    @Test fun `payOrderWithTokens maps PRICE_MISMATCH`() = runBlocking {
        val s = registered()
        spender.reply = WalletResult.Approved(SpendResult(ok = false, code = "PRICE_MISMATCH"))
        val r = s.payOrderWithTokens("order-1") as WalletResult.Declined
        assertEquals("PRICE_MISMATCH", r.code)
        assertEquals("Prices changed. Refresh and try again.", r.message)
        assertEquals(listOf("order order-1"), spender.calls)
        spender.reply = WalletResult.Approved(SpendResult(ok = false, code = "INSUFFICIENT_FUNDS"))
        assertEquals("Not enough Rave Tokens.", (s.payTicketWithTokens("t-1") as WalletResult.Declined).message)
    }

    @Test fun payWithTokensSuccessReloadsWallet() = runBlocking {
        val s = registered()
        service.calls.clear()
        val r = s.payTicketWithTokens("t-1")
        assertTrue(r is WalletResult.Approved && r.value.ok)
        assertEquals(listOf("wallet"), service.calls)
        spender.reply = WalletResult.Failure(com.ravers.app.core.wallet.FailureKind.Network)
        assertTrue(s.payOrderWithTokens("o") is WalletResult.Failure)
    }
}
