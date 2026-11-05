package com.ravers.app.walletcore

import com.ravers.app.core.wallet.CloseEventResponse
import com.ravers.app.core.wallet.EcdsaLowS
import com.ravers.app.core.wallet.EcdsaP256
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.FreezeResponse
import com.ravers.app.core.wallet.MenuItem
import com.ravers.app.core.wallet.QrPayload
import com.ravers.app.core.wallet.RedeemOutcome
import com.ravers.app.core.wallet.RefundResponse
import com.ravers.app.core.wallet.ServerClock
import com.ravers.app.core.wallet.SettlementResponse
import com.ravers.app.core.wallet.SettlementTotals
import com.ravers.app.core.wallet.TillDevice
import com.ravers.app.core.wallet.TillEvent
import com.ravers.app.core.wallet.TillInfo
import com.ravers.app.core.wallet.TillPayment
import com.ravers.app.core.wallet.TillPaymentsResponse
import com.ravers.app.core.wallet.TillRegisterRequest
import com.ravers.app.core.wallet.TillRegisterResponse
import com.ravers.app.core.wallet.TillSyncResponse
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.till.OrderCheck
import com.ravers.app.features.till.OrderMath
import com.ravers.app.features.till.RedeemState
import com.ravers.app.features.till.TillMessages
import com.ravers.app.features.till.TillStore
import com.ravers.app.services.FunctionsClient
import com.ravers.app.services.TillRequestSigning
import com.ravers.app.services.TillService
import com.ravers.app.services.TillServicing
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext

class FakeTillService : TillServicing {
    data class Redeem(val qr: String, val total: Long, val orderId: String)

    val redeems = mutableListOf<Redeem>()
    val outcomes = ArrayDeque<RedeemOutcome>()
    var registered: TillRegisterRequest? = null
    val registerRequests = mutableListOf<TillRegisterRequest>()
    var registerResult: (TillRegisterRequest) -> WalletResult<TillRegisterResponse> = {
        WalletResult.Approved(TillRegisterResponse(tillId = TILL, serverTimeMs = 1_793_000_000_000))
    }
    var recentPayments = listOf(TillPayment("p1", "o_x", 600, "2026-11-05T21:00:00+00:00", "posted"))
    val menu = listOf(MenuItem("beer", "Beer", 300), MenuItem("water", "Water", 50))
    var refundResult: WalletResult<RefundResponse> = WalletResult.Approved(RefundResponse(paymentId = "p1", status = "reversed", balance = 900))
    var paymentsLoads = 0

    override suspend fun register(request: TillRegisterRequest): WalletResult<TillRegisterResponse> {
        registered = request
        registerRequests += request
        return registerResult(request)
    }

    override suspend fun sync(): WalletResult<TillSyncResponse> = WalletResult.Approved(
        TillSyncResponse(
            till = TillInfo(TILL, 2, VENDOR, "Main Bar", "org"),
            event = TillEvent(2, "Bassment 004", "2026-11-08T23:30:00+00:00", "open"),
            menu = menu,
            role = "supervisor",
            serverTimeMs = 1_793_000_000_000,
        ),
    )

    override suspend fun redeem(qr: String, orderTotal: Long, orderId: String): RedeemOutcome {
        redeems += Redeem(qr, orderTotal, orderId)
        return outcomes.removeFirst()
    }

    override suspend fun payments(limit: Int) = WalletResult.Approved(
        TillPaymentsResponse(payments = recentPayments),
    ).also { paymentsLoads++ }

    override suspend fun refund(paymentId: String, supervisorPin: String, reason: String) = refundResult
    override suspend fun freeze(walletId: String, reason: String) = WalletResult.Approved(FreezeResponse(status = "frozen"))
    override suspend fun unfreeze(walletId: String, reason: String) = WalletResult.Approved(FreezeResponse(status = "active"))
    override suspend fun settlement(eid: Long) = WalletResult.Approved(
        SettlementResponse(eid = eid, feeBps = 0, totals = SettlementTotals(600, 0, 600, 0, 600, 1), forfeitedTotal = 0),
    )
    override suspend fun closeEvent(eid: Long, force: Boolean) = WalletResult.Approved(CloseEventResponse(pursesClosed = 3, forfeitedTotal = 120))

    companion object {
        const val TILL = "7e6d5c4b-3a29-4817-8f6e-5d4c3b2a1908"
        const val VENDOR = "6f1c2a8e-3b7d-4e55-9a10-2c4d5e6f7a8b"
    }
}

class TillStoreTest {
    private val user = "8c1d2e3f-4a5b-4c6d-8e7f-901a2b3c4d5e"
    private val payer = newP256()
    private val wid = UUID.fromString("0b9d1f5e-8a7c-4f3e-9d2b-1a2b3c4d5e6f")
    private val service = FakeTillService()
    private val signer = SoftwareRawSigner()
    private val deviceKv = FakeKv()
    private val userKv = FakeKv()
    private var orderSeq = 0
    private val clockSources = FakeClockSources()
    private fun newStore(forUser: String = user, kv: FakeKv = userKv) = TillStore(
        forUser, service, signer, TillDevice(deviceKv, kv),
        ServerClock(kv, clockSources, prefix = "till.clock"),
        newOrderId = { "o_test_${++orderSeq}" },
        wallClockMs = { 1_700_000_000_000 },
        io = EmptyCoroutineContext,
    )
    private val store = newStore()

    private fun qr(amount: Long, ctr: Long = 1, eid: Long = 2): String {
        val payload = QrPayload(eid = eid, wid = wid, kid = 9, ctr = ctr, amt = amount, ts = 1_793_000_000)
        val der = java.security.Signature.getInstance("SHA256withECDSA").run { initSign(payer.private); update(payload.signedBytes()); sign() }
        return payload.toQr(EcdsaLowS.normalize(EcdsaP256.derToRaw(der)))
    }

    private fun ready() = runBlocking {
        assertTrue(store.register(2, FakeTillService.VENDOR) is WalletResult.Approved)
        store.add(service.menu[0])
        store.add(service.menu[0])
        store.add(service.menu[1])
    }

    @Test fun registerSendsDeviceIdAndValidProof() = runBlocking {
        ready()
        val req = service.registered!!
        assertEquals(TillDevice(deviceKv, userKv).deviceId, req.deviceId)
        assertEquals(FakeTillService.TILL, store.tillId)
        val msg = "RVRTILL1|$user|${req.deviceId}|${req.ts}".encodeToByteArray()
        assertTrue(EcdsaP256.verify(Base64.getDecoder().decode(req.publicKey), msg, Base64.getDecoder().decode(req.popSig)))
        assertEquals(2, store.menu.size)
        assertTrue(store.isSupervisor)
        assertEquals(650L, store.total)
        // device_id is stable
        assertEquals(req.deviceId, TillDevice(deviceKv, FakeKv()).deviceId)
    }

    @Test fun orderMathIsIntegerAndOverflowSafe() {
        val menu = listOf(MenuItem("a", "A", 300), MenuItem("b", "B", 50))
        assertEquals(650L, OrderMath.total(menu, mapOf("a" to 2, "b" to 1, "gone" to 4)))
        assertThrows(ArithmeticException::class.java) {
            OrderMath.total(listOf(MenuItem("x", "X", Long.MAX_VALUE / 2)), mapOf("x" to 3))
        }
    }

    @Test fun approvedRotatesTheOrderId() = runBlocking {
        ready()
        val id = store.orderId
        service.outcomes += RedeemOutcome.Approved("p1", 650, 850, replay = false)
        val out = store.redeem(qr(650))
        assertTrue(out is RedeemOutcome.Approved)
        assertEquals(id, service.redeems.single().orderId)
        assertEquals(650L, service.redeems.single().total)
        assertEquals(0L, store.total)
        assertNotEquals(id, store.orderId)
        assertEquals("Paid ✓", (store.redeemState as RedeemState.Done).message)
    }

    @Test fun noConnectionRetryReusesTheSameQrAndOrderId() = runBlocking {
        ready()
        val code = qr(650)
        service.outcomes += RedeemOutcome.NoConnection
        service.outcomes += RedeemOutcome.Approved("p1", 650, 850, replay = true)
        assertEquals(RedeemOutcome.NoConnection, store.redeem(code))
        val state = store.redeemState as RedeemState.Done
        assertEquals("No connection — payment not taken", state.message)
        assertTrue(state.canRetry)
        val retried = store.retry()
        assertEquals(2, service.redeems.size)
        assertEquals(service.redeems[0], service.redeems[1])
        assertEquals(TillMessages.REPLAY, (store.redeemState as RedeemState.Done).message)
        assertTrue((retried as RedeemOutcome.Approved).replay)
    }

    @Test fun aFreshQrForTheSameOrderKeepsTheOrderId() = runBlocking {
        ready()
        service.outcomes += RedeemOutcome.NoConnection
        service.outcomes += RedeemOutcome.Declined("ORDER_ALREADY_PAID", null)
        store.redeem(qr(650, ctr = 1))
        store.redeem(qr(650, ctr = 2))
        assertEquals(service.redeems[0].orderId, service.redeems[1].orderId)
        assertNotEquals(service.redeems[0].qr, service.redeems[1].qr)
        assertEquals("Order already paid", (store.redeemState as RedeemState.Done).message)
        // The cashier starts the next order explicitly.
        store.newOrder()
        assertNotEquals(service.redeems[0].orderId, store.orderId)
    }

    @Test fun localChecksNeverHitTheNetwork() = runBlocking {
        ready()
        assertEquals(RedeemOutcome.Declined("BAD_QR", null), store.redeem("RVR1:not-base45!"))
        assertEquals(RedeemOutcome.Declined("AMOUNT_MISMATCH", null), store.redeem(qr(600)))
        assertEquals(RedeemOutcome.Declined("WRONG_EVENT", null), store.redeem(qr(650, eid = 3)))
        assertTrue(service.redeems.isEmpty())
        assertEquals("Not a valid RAVERS code", TillMessages.forCode("BAD_SIGNATURE"))
        store.newOrder()
        assertEquals(RedeemOutcome.Declined("EMPTY_ORDER", null), store.redeem(qr(650)))
    }

    @Test fun declineMessagesFollowTheContract() {
        assertEquals("Not enough tokens for this event", TillMessages.forCode("INSUFFICIENT_BALANCE"))
        assertEquals("This code was already used", TillMessages.forCode("CODE_USED"))
        assertEquals("Code expired — ask for a new one", TillMessages.forCode("EXPIRED"))
        assertEquals("Wallet blocked", TillMessages.forCode("WALLET_FROZEN"))
        assertEquals("This payment was refunded", TillMessages.forCode("ALREADY_REVERSED"))
        assertEquals("Too many scans, wait a moment", TillMessages.forCode("RATE_LIMITED"))
        assertEquals("No connection — payment not taken", TillMessages.forOutcome(RedeemOutcome.NoConnection))
    }

    // -- review findings: unresolved orders survive restarts and can't be dropped by accident ----

    @Test fun aRestartedTillReusesTheUnresolvedOrderId() = runBlocking {
        ready()
        val id = store.orderId
        service.outcomes += RedeemOutcome.NoConnection
        store.redeem(qr(650, ctr = 1))
        assertTrue(store.hasUnresolvedOrder)
        // Process death / crash / AppSession re-created: a new TillStore over the same storage.
        val restarted = newStore()
        assertTrue(restarted.hasUnresolvedOrder)
        assertEquals(id, restarted.orderId)
        assertFalse(restarted.newOrder())
        restarted.sync()
        restarted.add(service.menu[0]); restarted.add(service.menu[0]); restarted.add(service.menu[1])
        // The customer shows a fresh QR: same order id, so the server answers ORDER_ALREADY_PAID.
        service.outcomes += RedeemOutcome.Declined("ORDER_ALREADY_PAID", null)
        restarted.redeem(qr(650, ctr = 2))
        assertEquals(id, service.redeems.last().orderId)
        assertFalse(restarted.hasUnresolvedOrder)
        assertNull(TillDevice(deviceKv, userKv).unresolvedOrder)
        assertTrue(restarted.newOrder())
        assertNotEquals(id, restarted.orderId)
    }

    @Test fun theUnresolvedMarkerIsCommittedBeforeSendingAndNeverHoldsTheQr() = runBlocking {
        ready()
        val code = qr(650)
        service.outcomes += RedeemOutcome.NoConnection
        store.redeem(code)
        val marker = TillDevice(deviceKv, userKv).unresolvedOrder!!
        assertEquals(FakeTillService.TILL, marker.tillId)
        assertEquals(service.redeems.single().orderId, marker.orderId)
        assertEquals(650L, marker.total)
        assertEquals(9L, marker.kid)
        assertEquals(1L, marker.ctr)
        assertTrue(deviceKv.syncCommits.any { "till.unresolved_order" in it })
        assertFalse(deviceKv.values.values.any { it.toString().contains("RVR1") })
        assertFalse(userKv.values.values.any { it.toString().contains("RVR1") })
    }

    @Test fun aFailedCommitMeansTheRedeemIsNotSent() = runBlocking {
        ready()
        deviceKv.failSyncCommits = true
        val out = store.redeem(qr(650))
        assertEquals(RedeemOutcome.Declined(TillStore.STORAGE_ERROR, null), out)
        assertTrue(service.redeems.isEmpty())
        assertEquals("Couldn't save on this phone — payment not taken", (store.redeemState as RedeemState.Done).message)
    }

    @Test fun newOrderRegisterAndUnregisterRefuseWhileUnresolved() = runBlocking {
        ready()
        val id = store.orderId
        service.outcomes += RedeemOutcome.Failure(FailureKind.Server, "HTTP 502", 502)
        store.redeem(qr(650))
        assertTrue((store.redeemState as RedeemState.Done).canRetry)
        assertFalse(store.newOrder())
        assertEquals(id, store.orderId)
        assertEquals(WalletResult.Declined(TillStore.ORDER_UNRESOLVED, null), store.register(2, FakeTillService.VENDOR))
        assertFalse(store.unregister())
        assertTrue(store.isRegistered)
        assertEquals(id, store.orderId)
        // Only an explicit cashier decision drops it.
        store.abandonUnresolvedOrder()
        assertFalse(store.hasUnresolvedOrder)
        assertTrue(store.newOrder())
        assertNotEquals(id, store.orderId)
    }

    @Test fun aDeclineAfterAnUncertainAttemptKeepsTheOrderUnresolved() = runBlocking {
        ready()
        service.outcomes += RedeemOutcome.NoConnection
        service.outcomes += RedeemOutcome.Declined("EXPIRED", null) // decided before the ledger
        store.redeem(qr(650, ctr = 1))
        store.redeem(qr(650, ctr = 2))
        assertTrue(store.hasUnresolvedOrder)
        assertEquals(1L, store.unresolvedOrder!!.ctr) // still the attempt in doubt
        assertFalse(store.newOrder())
        // INSUFFICIENT_BALANCE is decided after the order check: nothing was charged for this order.
        service.outcomes += RedeemOutcome.Declined("INSUFFICIENT_BALANCE", null)
        store.redeem(qr(650, ctr = 3))
        assertFalse(store.hasUnresolvedOrder)
    }

    @Test fun aPlainDeclineLeavesNothingUnresolved() = runBlocking {
        ready()
        service.outcomes += RedeemOutcome.Declined("EXPIRED", null)
        store.redeem(qr(650))
        assertFalse(store.hasUnresolvedOrder)
        assertNull(TillDevice(deviceKv, userKv).unresolvedOrder)
        service.outcomes += RedeemOutcome.Failure(FailureKind.Auth, "UNAUTHENTICATED", 401)
        store.redeem(qr(650, ctr = 2))
        assertFalse(store.hasUnresolvedOrder) // a 401 never reaches the ledger
    }

    @Test fun checkUnresolvedOrderSettlesFromRecentPayments() = runBlocking {
        ready()
        service.outcomes += RedeemOutcome.NoConnection
        store.redeem(qr(650))
        val id = store.unresolvedOrder!!.orderId
        assertEquals(OrderCheck.NotFound, store.checkUnresolvedOrder())
        assertTrue(store.hasUnresolvedOrder)
        service.recentPayments = listOf(TillPayment("p9", id, 650, "2026-11-05T21:00:00+00:00", "posted"))
        val check = store.checkUnresolvedOrder()
        assertEquals("p9", (check as OrderCheck.Paid).payment.paymentId)
        assertFalse(store.hasUnresolvedOrder)
        assertEquals(0L, store.total)
        assertNotEquals(id, store.orderId)
        assertEquals(OrderCheck.NothingUnresolved, store.checkUnresolvedOrder())
    }

    @Test fun anotherStaffUserOnTheSameTillPicksUpTheUnresolvedOrder() = runBlocking {
        ready()
        service.outcomes += RedeemOutcome.NoConnection
        store.redeem(qr(650))
        val id = store.unresolvedOrder!!.orderId
        // User B signs in on the same phone: own prefs, same device storage and till row.
        val other = newStore("9d2e3f40-5b6c-4d7e-8f90-a1b2c3d4e5f6", FakeKv())
        assertFalse(other.isRegistered)
        assertTrue(other.register(2, FakeTillService.VENDOR) is WalletResult.Approved)
        assertTrue(other.hasUnresolvedOrder)
        assertEquals(id, other.orderId)
    }

    @Test fun registerRetriesOnceWhenTheReplySyncedAnUnsyncedClock() = runBlocking {
        val clock = ServerClock(userKv, clockSources, prefix = "till.clock")
        var calls = 0
        service.registerResult = {
            calls++
            if (calls == 1) {
                clock.sync(1_793_000_000_000) // what TillService.onServerTime does with the Date header
                WalletResult.Declined("BAD_REQUEST", "Proof of possession expired; sync the clock and retry", 400)
            } else {
                WalletResult.Approved(TillRegisterResponse(tillId = FakeTillService.TILL, serverTimeMs = 1_793_000_000_000))
            }
        }
        assertTrue(store.register(2, FakeTillService.VENDOR) is WalletResult.Approved)
        assertEquals(listOf(1_700_000_000L, 1_793_000_000L), service.registerRequests.map { it.ts })
    }

    @Test fun tillAuthFailuresHaveTheirOwnMessages() {
        assertEquals(TillMessages.TILL_CLOCK, TillMessages.forOutcome(RedeemOutcome.Failure(FailureKind.Auth, TillService.DETAIL_TILL_CLOCK, 401)))
        assertEquals(TillMessages.TILL_SIGNATURE, TillMessages.forOutcome(RedeemOutcome.Failure(FailureKind.Auth, TillService.DETAIL_TILL_SIGNATURE, 401)))
        assertEquals("Sign in again to use the till", TillMessages.forOutcome(RedeemOutcome.Failure(FailureKind.Auth, "UNAUTHENTICATED", 401)))
    }

    @Test fun refundsAndOrganizerTools() = runBlocking {
        ready()
        assertTrue(store.refund("p1", "", "x") is WalletResult.Declined)
        assertTrue(store.refund("p1", "1234", "wrong item") is WalletResult.Approved)
        assertEquals(1, service.paymentsLoads)
        assertEquals(1, store.payments.size)
        service.refundResult = WalletResult.Declined("PIN_INVALID", null, 409)
        assertTrue(store.refund("p1", "0000", "x") is WalletResult.Declined)
        assertEquals(wid.toString(), TillStore.walletIdFromQr(qr(650)))
        assertNull(TillStore.walletIdFromQr("nope"))
        assertTrue(store.freeze(wid.toString(), "abuse") is WalletResult.Approved)
        assertEquals(600L, (store.loadSettlement(2) as WalletResult.Approved).value.totals.payable)
        assertEquals(600L, store.settlement?.totals?.gross)
        assertTrue(store.closeEvent(2) is WalletResult.Approved)
        store.unregister()
        assertFalse(store.isRegistered)
    }
}

/** TillService over a scripted transport: signing headers, timeouts and error mapping. */
class TillServiceTest {
    private val signer = SoftwareRawSigner()
    private val transport = FakeTransport()
    private val service = TillService(
        signer = signer,
        tillId = { FakeTillService.TILL },
        nowSeconds = { 1_793_000_000 },
        client = FunctionsClient("https://ref.supabase.co/functions/v1/till", transport, FakeTokens),
        signContext = EmptyCoroutineContext,
    )

    @Test fun redeemIsSignedAndUsesTheShortTimeout() = runBlocking {
        transport.reply(200, """{"ok":true,"status":"APPROVED","payment_id":"p1","amount":450,"balance":50,"replay":false}""")
        val out = service.redeem("RVR1:ABC", 450, "o_1")
        assertTrue(out is RedeemOutcome.Approved)
        val req = transport.requests.single()
        assertEquals("POST", req.method)
        assertEquals("https://ref.supabase.co/functions/v1/till/payments/redeem", req.url)
        assertEquals(5_000L, req.callTimeoutMs)
        assertEquals("Bearer test-access-token", req.headers["Authorization"])
        assertEquals("test-anon-key", req.headers["apikey"])
        assertEquals("""{"qr":"RVR1:ABC","order_total":450,"order_id":"o_1"}""", req.body!!.decodeToString())
        val canonical = TillRequestSigning.canonical("POST", "/payments/redeem", 1_793_000_000, req.body!!)
        assertEquals("1793000000", req.headers["x-till-ts"])
        assertTrue(EcdsaP256.verify(signer.publicKeyRaw(), canonical.encodeToByteArray(), Base64.getDecoder().decode(req.headers["x-till-sig"])))
        assertFalse(req.toString().contains("RVR1"))
    }

    @Test fun networkFailureIsNoConnection() = runBlocking {
        transport.fail(java.net.SocketTimeoutException("timeout"))
        assertEquals(RedeemOutcome.NoConnection, service.redeem("RVR1:ABC", 450, "o_1"))
        transport.fail(javax.net.ssl.SSLPeerUnverifiedException("pin mismatch"))
        assertEquals(RedeemOutcome.NoConnection, service.redeem("RVR1:ABC", 450, "o_1"))
        assertEquals(RedeemOutcome.Declined("BAD_REQUEST", "invalid order"), service.redeem("RVR1:ABC", 450, "bad id!"))
    }

    @Test fun getsSignThePathWithoutTheQuery() = runBlocking {
        transport.reply(200, """{"ok":true,"payments":[]}""")
        assertTrue(service.payments(20) is WalletResult.Approved)
        val req = transport.requests.single()
        assertEquals("https://ref.supabase.co/functions/v1/till/tills/payments?limit=20", req.url)
        assertNull(req.body)
        val canonical = TillRequestSigning.canonical("GET", "/tills/payments", 1_793_000_000, ByteArray(0))
        assertTrue(EcdsaP256.verify(signer.publicKeyRaw(), canonical.encodeToByteArray(), Base64.getDecoder().decode(req.headers["x-till-sig"])))
    }

    @Test fun registerIsNotTillSignedAndIdsAreValidated() = runBlocking {
        transport.reply(200, """{"ok":true,"till_id":"${FakeTillService.TILL}","server_time_ms":1}""")
        service.register(TillRegisterRequest(2, FakeTillService.VENDOR, "dev", "BAAA", 1, "sig"))
        assertNull(transport.requests.single().headers["x-till-sig"])
        assertTrue(service.refund("../wallets/x", "1234", "r") is WalletResult.Declined)
        assertTrue(service.freeze("not-a-uuid", "r") is WalletResult.Declined)
        transport.fail()
        assertEquals(FailureKind.Network, (service.sync() as WalletResult.Failure).kind)
    }

    @Test fun clockSkew401ResyncsFromTheDateHeaderAndRetriesOnce() = runBlocking {
        var now = 1_793_000_000L + 3_600 // wall clock an hour fast after a reboot
        val synced = mutableListOf<Pair<Long, Boolean>>()
        val skewed = TillService(
            signer = signer,
            tillId = { FakeTillService.TILL },
            nowSeconds = { now },
            client = FunctionsClient("https://ref.supabase.co/functions/v1/till", transport, FakeTokens),
            signContext = EmptyCoroutineContext,
            onServerTime = { ms, outOfSync ->
                synced += ms to outOfSync
                if (outOfSync) now = ms / 1000
            },
        )
        transport.reply(401, """{"ok":false,"code":"UNAUTHENTICATED","message":"Till clock out of sync"}""", dateMs = 1_793_000_000_000)
        transport.reply(200, """{"ok":true,"status":"APPROVED","payment_id":"p1","amount":450,"balance":50,"replay":false}""", dateMs = 1_793_000_001_000)
        assertTrue(skewed.redeem("RVR1:ABC", 450, "o_1") is RedeemOutcome.Approved)
        assertEquals(listOf("1793003600", "1793000000"), transport.requests.map { it.headers["x-till-ts"] })
        assertEquals(transport.requests[0].body!!.toList(), transport.requests[1].body!!.toList()) // same QR + order id
        assertEquals(listOf(1_793_000_000_000L to true, 1_793_000_001_000L to false), synced)
    }

    @Test fun clockSkewThatCantBeFixedIsNotASignInProblem() = runBlocking {
        // No Date header and no resync: one attempt, then a till-clock failure (not "sign in again").
        transport.reply(401, """{"ok":false,"code":"UNAUTHENTICATED","message":"Till clock out of sync"}""")
        val out = service.sync() as WalletResult.Failure
        assertEquals(FailureKind.Auth, out.kind)
        assertEquals(TillService.DETAIL_TILL_CLOCK, out.detail)
        assertEquals(1, transport.requests.size)
        transport.reply(401, """{"ok":false,"code":"UNAUTHENTICATED","message":"Bad till signature"}""")
        assertEquals(TillService.DETAIL_TILL_SIGNATURE, (service.redeem("RVR1:A", 1, "o") as RedeemOutcome.Failure).detail)
        transport.reply(401, """{"ok":false,"code":"UNAUTHENTICATED","message":"Sign in required"}""")
        assertEquals("UNAUTHENTICATED", (service.payments(5) as WalletResult.Failure).detail)
        // A Date header far from the signed ts identifies skew even without the message.
        assertEquals(TillService.DETAIL_TILL_CLOCK, TillService.tillAuthDetail(401, """{"ok":false,"code":"UNAUTHENTICATED"}""", 1_793_000_000, 1_792_999_000_000))
        assertNull(TillService.tillAuthDetail(401, """{"ok":false,"code":"UNAUTHENTICATED"}""", 1_793_000_000, 1_793_000_010_000))
        assertNull(TillService.tillAuthDetail(403, """{"ok":false,"code":"TILL_NOT_AUTHORISED"}""", 1, null))
    }

    /** CONTRACT section 6 + supabase/functions/_shared/till_sig.ts: path without query, sha256("") for no body. */
    @Test fun bodylessRequestsSignTheEmptyHashAndTheRoutePath() = runBlocking {
        transport.reply(200, """{"ok":true,"eid":2,"fee_bps":0,"totals":{"gross":0,"reversed":0,"net_collected":0,"fee":0,"payable":0,"payments":0},"forfeited_total":0}""")
        transport.reply(200, """{"ok":true,"payments":[]}""")
        service.settlement(2)
        service.payments(7)
        val (settle, pays) = transport.requests
        assertNull(settle.body)
        assertEquals("https://ref.supabase.co/functions/v1/till/events/2/settlement", settle.url)
        val empty = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        for ((req, path) in listOf(settle to "/events/2/settlement", pays to "/tills/payments")) {
            val canonical = "GET\n$path\n1793000000\n$empty"
            assertEquals(canonical, TillRequestSigning.canonical("GET", path, 1_793_000_000, ByteArray(0)))
            assertTrue(EcdsaP256.verify(signer.publicKeyRaw(), canonical.encodeToByteArray(), Base64.getDecoder().decode(req.headers["x-till-sig"])))
        }
        assertTrue(pays.url.endsWith("/tills/payments?limit=7"))
    }

    @Test fun missingSessionIsAnAuthFailure() = runBlocking {
        val noSession = TillService(
            signer, { FakeTillService.TILL }, { 1 },
            FunctionsClient("https://ref.supabase.co/functions/v1/till", transport, object : com.ravers.app.services.AccessTokenProvider {
                override suspend fun accessToken(): String? = null
                override val apiKey = "k"
            }),
            EmptyCoroutineContext,
        )
        assertEquals(FailureKind.Auth, (noSession.redeem("RVR1:A", 1, "o") as RedeemOutcome.Failure).kind)
        assertTrue(transport.requests.isEmpty())
    }
}
