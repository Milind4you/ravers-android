package com.ravers.app.checkout

import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.GatewayConfigResponse
import com.ravers.app.core.wallet.GatewayConfirmResponse
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.checkout.GatewayCheckout
import com.ravers.app.features.checkout.GatewayMode
import com.ravers.app.features.checkout.GatewayPayResult
import com.ravers.app.features.checkout.PAYMENT_PROCESSING
import com.ravers.app.features.checkout.PayStart
import com.ravers.app.features.checkout.PendingPayments
import com.ravers.app.features.checkout.SdkOutcome
import com.ravers.app.features.checkout.runGatewayPayment
import com.ravers.app.features.checkout.showsTestModeCopy
import com.ravers.app.features.checkout.GatewayConfigStore
import com.ravers.app.features.checkout.PAYMENTS_UNREACHABLE
import com.ravers.app.features.checkout.PayAction
import com.ravers.app.features.checkout.payActionFor
import com.ravers.app.features.checkout.tokenLoadsShown
import com.ravers.app.features.checkout.topUpPayBlocked
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Pass
import com.ravers.app.core.model.PaymentMode
import com.ravers.app.core.model.Ticket
import kotlinx.datetime.Instant
import org.junit.After
import com.ravers.app.services.GatewayPayments
import com.ravers.app.walletcore.FakeKv
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingPaymentsTest {
    private class FakeGateway : GatewayPayments {
        val confirms = mutableListOf<String>()
        var answer: (String) -> WalletResult<GatewayConfirmResponse> = { WalletResult.Approved(GatewayConfirmResponse("paid")) }
        override suspend fun gatewayConfig(): WalletResult<GatewayConfigResponse> = WalletResult.Approved(GatewayConfigResponse("dummy"))
        override suspend fun startTopup(amount: Long, phone: String?): WalletResult<PayStart> = error("unused")
        override suspend fun payOrder(orderId: String, phone: String?): WalletResult<PayStart> = error("unused")
        override suspend fun payTicket(ticketId: String, phone: String?): WalletResult<PayStart> = error("unused")
        override suspend fun confirmPayment(gatewayOrderId: String): WalletResult<GatewayConfirmResponse> {
            confirms += gatewayOrderId
            return answer(gatewayOrderId)
        }
    }

    private val checkout = GatewayCheckout(type = "cashfree", paymentSessionId = "sess", orderId = "cf_1", environment = "SANDBOX")

    // -- PendingPayments ------------------------------------------------------------------------

    @Test fun `a remembered order is confirmed on the next confirmAll and then forgotten`() = runBlocking {
        val kv = FakeKv()
        PendingPayments(kv).remember("cf_1")
        val gw = FakeGateway()
        val pending = PendingPayments(kv) // as after an app restart
        val r = pending.confirmAll(gw)
        assertEquals(listOf("cf_1"), gw.confirms)
        assertEquals(1, r.paid)
        assertTrue(pending.ids.isEmpty())
        assertTrue(PendingPayments(kv).ids.isEmpty())
    }

    @Test fun `a failed confirm call keeps it`() = runBlocking {
        val kv = FakeKv()
        val pending = PendingPayments(kv)
        pending.remember("cf_1")
        val gw = FakeGateway().apply { answer = { WalletResult.Failure(FailureKind.Network, "IOException") } }
        pending.confirmAll(gw)
        assertEquals(listOf("cf_1"), PendingPayments(kv).ids)
        gw.answer = { WalletResult.Failure(FailureKind.Server, "HTTP 502") }
        pending.confirmAll(gw)
        assertEquals(listOf("cf_1"), pending.ids)
    }

    @Test fun `pending is kept, failed and unknown orders are forgotten`() = runBlocking {
        val pending = PendingPayments(FakeKv())
        listOf("a", "b", "c").forEach { pending.remember(it) }
        val gw = FakeGateway().apply {
            answer = {
                when (it) {
                    "a" -> WalletResult.Approved(GatewayConfirmResponse("pending"))
                    "b" -> WalletResult.Approved(GatewayConfirmResponse("failed"))
                    else -> WalletResult.Declined("NOT_FOUND", null)
                }
            }
        }
        val r = pending.confirmAll(gw)
        assertEquals(listOf("a"), pending.ids)
        assertEquals(0, r.paid)
    }

    @Test fun `remember stores ids once and ignores invalid ones`() {
        val pending = PendingPayments(FakeKv())
        pending.remember("cf_1")
        pending.remember("cf_1")
        pending.remember("bad id/with slash")
        pending.remember("")
        assertEquals(listOf("cf_1"), pending.ids)
    }

    // -- the pay flow ---------------------------------------------------------------------------

    @Test fun `checkout remembers the order before the SDK and confirms even when cancelled`() = runBlocking {
        val pending = PendingPayments(FakeKv())
        var rememberedBeforeSdk = false
        val confirms = mutableListOf<String>()
        val r = runGatewayPayment(
            phone = null,
            pending = pending,
            start = { WalletResult.Approved(PayStart.Checkout("cf_1", checkout)) },
            openSdk = { rememberedBeforeSdk = pending.ids == listOf("cf_1"); SdkOutcome.Cancelled },
            confirm = { confirms += it; WalletResult.Approved(GatewayConfirmResponse("paid", balance = 500)) },
        )
        assertTrue(rememberedBeforeSdk)
        assertEquals(listOf("cf_1"), confirms)
        assertEquals(GatewayPayResult.Paid(500), r)
        assertTrue(pending.ids.isEmpty())
    }

    @Test fun `a pending start skips the SDK and goes straight to confirm`() = runBlocking {
        val pending = PendingPayments(FakeKv())
        var sdkOpened = false
        val r = runGatewayPayment(
            phone = null,
            pending = pending,
            start = { WalletResult.Approved(PayStart.Pending("cf_2")) },
            openSdk = { sdkOpened = true; SdkOutcome.Returned },
            confirm = { WalletResult.Approved(GatewayConfirmResponse("pending")) },
        )
        assertFalse(sdkOpened)
        assertEquals(GatewayPayResult.Processing, r)
        assertEquals(listOf("cf_2"), pending.ids)
    }

    @Test fun `a failed payment shows a message and is forgotten`() = runBlocking {
        val pending = PendingPayments(FakeKv())
        val r = runGatewayPayment(
            phone = null,
            pending = pending,
            start = { WalletResult.Approved(PayStart.Checkout("cf_3", checkout)) },
            openSdk = { SdkOutcome.Failed("declined") },
            confirm = { WalletResult.Approved(GatewayConfirmResponse("failed")) },
        )
        assertTrue(r is GatewayPayResult.Failed)
        assertTrue(pending.ids.isEmpty())
    }

    @Test fun `a lost confirm reads as processing and keeps the order`() = runBlocking {
        val pending = PendingPayments(FakeKv())
        val r = runGatewayPayment(
            phone = null,
            pending = pending,
            start = { WalletResult.Approved(PayStart.Checkout("cf_4", checkout)) },
            openSdk = { SdkOutcome.Returned },
            confirm = { WalletResult.Failure(FailureKind.Network, "IOException") },
        )
        assertEquals(GatewayPayResult.Processing, r)
        assertEquals(listOf("cf_4"), pending.ids)
        assertEquals("Payment processing. We'll update it shortly.", PAYMENT_PROCESSING)
    }

    @Test fun `PHONE_REQUIRED asks for the phone once, then is a plain failure`() = runBlocking {
        val pending = PendingPayments(FakeKv())
        val phones = mutableListOf<String?>()
        val start: suspend (String?) -> WalletResult<PayStart> = { phones += it; WalletResult.Declined("PHONE_REQUIRED", "Add your phone number to pay") }
        val noSdk: suspend (GatewayCheckout) -> SdkOutcome = { error("no SDK") }
        val noConfirm: suspend (String) -> WalletResult<GatewayConfirmResponse> = { error("no confirm") }
        assertEquals(GatewayPayResult.PhoneRequired, runGatewayPayment(null, pending, start, noSdk, noConfirm))
        val retried = runGatewayPayment("9876543210", pending, start, noSdk, noConfirm)
        assertTrue(retried is GatewayPayResult.Failed)
        assertEquals(listOf(null, "9876543210"), phones)
        assertTrue(pending.ids.isEmpty())
    }

    @Test fun `a declined start shows the server's reason and opens nothing`() = runBlocking {
        val r = runGatewayPayment(
            phone = null,
            pending = PendingPayments(FakeKv()),
            start = { WalletResult.Declined("SOLD_OUT", null) },
            openSdk = { error("no SDK") },
            confirm = { error("no confirm") },
        )
        assertEquals(GatewayPayResult.Failed("This pass just sold out."), r)
    }

    // -- mode and copy --------------------------------------------------------------------------

    @Test fun `the test-mode copy shows in dummy and before the mode is known, never in Cashfree`() {
        assertTrue(showsTestModeCopy(GatewayMode.Dummy))
        assertTrue(showsTestModeCopy(null))
        assertFalse(showsTestModeCopy(GatewayMode.Cashfree))
        // Release builds: never test-mode copy, and a dummy server can't take a simulated payment.
        assertFalse(showsTestModeCopy(GatewayMode.Dummy, simulatedAllowed = false))
        assertFalse(showsTestModeCopy(null, simulatedAllowed = false))
        assertEquals(PayAction.Unreachable, payActionFor(GatewayMode.Dummy, simulatedAllowed = false))
        assertEquals(PayAction.Gateway, payActionFor(GatewayMode.Cashfree, simulatedAllowed = false))
    }

    @Test fun `no mode or an unknown one is dummy`() {
        assertEquals(GatewayMode.Dummy, GatewayMode.parse("dummy"))
        assertEquals(GatewayMode.Cashfree, GatewayMode.parse("cashfree_sandbox"))
        assertEquals(GatewayMode.Cashfree, GatewayMode.parse("cashfree_production"))
        assertEquals(GatewayMode.Dummy, GatewayMode.parse(null))
        assertEquals(GatewayMode.Dummy, GatewayMode.parse("stripe"))
    }

    @Test fun `a pay tap simulates only for a known dummy mode`() {
        assertEquals(PayAction.Simulated, payActionFor(GatewayMode.Dummy))
        assertEquals(PayAction.Gateway, payActionFor(GatewayMode.Cashfree))
        assertEquals(PayAction.Unreachable, payActionFor(null))
        assertEquals("Couldn't reach payments. Try again.", PAYMENTS_UNREACHABLE)
    }

    // -- GatewayConfigStore -------------------------------------------------------------------

    @After fun resetPaymentMode() { PaymentMode.TEST = false }

    private class ConfigGateway(var answer: WalletResult<GatewayConfigResponse>) : GatewayPayments {
        override suspend fun gatewayConfig() = answer
        override suspend fun startTopup(amount: Long, phone: String?): WalletResult<PayStart> = error("unused")
        override suspend fun payOrder(orderId: String, phone: String?): WalletResult<PayStart> = error("unused")
        override suspend fun payTicket(ticketId: String, phone: String?): WalletResult<PayStart> = error("unused")
        override suspend fun confirmPayment(gatewayOrderId: String): WalletResult<GatewayConfirmResponse> = error("unused")
    }

    private fun pendingPass() = Ticket(
        id = "t1", event = Event(
            id = "e1", name = "P", venue = "V", city = "C", date = Instant.parse("2026-12-01T10:00:00Z"),
            genres = emptyList(), fromPrice = 500, imageName = "", passes = listOf(Pass("ga", "GA", null, 500)),
        ),
        tier = Pass("ga", "GA", null, 500), quantity = 1, total = 500,
        paymentStatus = "pending", status = "Pending", bookedAt = Instant.parse("2026-11-01T10:00:00Z"),
    )

    @Test fun `a failed config fetch with nothing cached is an error at pay time, not a simulated payment`() = runBlocking {
        val store = GatewayConfigStore(ConfigGateway(WalletResult.Failure(FailureKind.Network, "IOException")), FakeKv())
        assertEquals(PayAction.Unreachable, payActionFor(store.current()))
        assertTrue(showsTestModeCopy(store.mode)) // copy as today until the config arrives
    }

    @Test fun `a server with no gateway mode is dummy`() = runBlocking {
        val store = GatewayConfigStore(ConfigGateway(WalletResult.Approved(GatewayConfigResponse(null))), FakeKv())
        assertEquals(PayAction.Simulated, payActionFor(store.current()))
    }

    @Test fun `the cached mode is used before the config arrives`() = runBlocking {
        val kv = FakeKv()
        GatewayConfigStore(ConfigGateway(WalletResult.Approved(GatewayConfigResponse("cashfree_sandbox"))), kv).refresh()
        val restarted = GatewayConfigStore(ConfigGateway(WalletResult.Failure(FailureKind.Network, "IOException")), kv)
        assertEquals(GatewayMode.Cashfree, restarted.mode)
        assertFalse(showsTestModeCopy(restarted.mode))
        assertEquals(PayAction.Gateway, payActionFor(restarted.current()))
    }

    @Test fun `a pending pass is never active, whatever the gateway mode`() = runBlocking {
        val kv = FakeKv()
        val store = GatewayConfigStore(ConfigGateway(WalletResult.Failure(FailureKind.Network, "IOException")), kv)
        store.refresh()
        assertFalse(PaymentMode.TEST)
        assertFalse(pendingPass().isActive)
        GatewayConfigStore(ConfigGateway(WalletResult.Approved(GatewayConfigResponse("dummy"))), kv).refresh()
        assertTrue(PaymentMode.TEST)
        assertFalse(pendingPass().isActive)
        GatewayConfigStore(ConfigGateway(WalletResult.Approved(GatewayConfigResponse("cashfree_production"))), kv).refresh()
        assertFalse(pendingPass().isActive)
        // A restart with dummy cached applies it straight away.
        GatewayConfigStore(ConfigGateway(WalletResult.Approved(GatewayConfigResponse("dummy"))), kv).refresh()
        PaymentMode.TEST = false
        GatewayConfigStore(ConfigGateway(WalletResult.Failure(FailureKind.Network, "IOException")), kv)
        assertTrue(PaymentMode.TEST)
        assertFalse(pendingPass().isActive)
    }

    @Test fun `token loads are hidden only when the server turned them off`() = runBlocking {
        val gw = ConfigGateway(WalletResult.Failure(FailureKind.Network, "IOException"))
        val store = GatewayConfigStore(gw, FakeKv())
        assertTrue(tokenLoadsShown(store))
        gw.answer = WalletResult.Approved(GatewayConfigResponse("cashfree_production", tokenLoadsEnabled = false))
        store.refresh()
        assertFalse(tokenLoadsShown(store))
        gw.answer = WalletResult.Approved(GatewayConfigResponse("cashfree_production", tokenLoadsEnabled = true))
        store.refresh()
        assertTrue(tokenLoadsShown(store))
    }

    // -- settle, SDK failure, token-load blocking ---------------------------------------------

    @Test fun `only failed, NOT_FOUND or BAD_REQUEST are final and other declines stay pending`() = runBlocking {
        val pending = PendingPayments(FakeKv())
        listOf("a", "b", "c", "d").forEach { pending.remember(it) }
        val gw = FakeGateway().apply {
            answer = {
                when (it) {
                    "a" -> WalletResult.Declined("RATE_LIMITED", null)
                    "b" -> WalletResult.Declined("WALLET_DISABLED", null)
                    "c" -> WalletResult.Declined("BAD_REQUEST", null)
                    else -> WalletResult.Declined("NOT_FOUND", null)
                }
            }
        }
        val r = pending.confirmAll(gw)
        assertEquals(listOf("a", "b"), pending.ids)
        assertEquals(2, r.kept)
        assertEquals(2, r.failed)
    }

    @Test fun `an SDK that couldn't open says so, still confirms, and keeps the id`() = runBlocking {
        val pending = PendingPayments(FakeKv())
        val confirms = mutableListOf<String>()
        val r = runGatewayPayment(
            phone = null,
            pending = pending,
            start = { WalletResult.Approved(PayStart.Checkout("cf_5", checkout)) },
            openSdk = { SdkOutcome.Failed("Missing payment session") },
            confirm = { confirms += it; WalletResult.Approved(GatewayConfirmResponse("pending")) },
            topup = true,
        )
        assertEquals(GatewayPayResult.Failed("Couldn't open the payment screen. Try again."), r)
        assertEquals(listOf("cf_5"), confirms)
        assertEquals(listOf("cf_5"), pending.ids)
        assertFalse(topUpPayBlocked(pending)) // nothing was paid: a new load may start
    }

    @Test fun `an SDK failure the server reports as paid is paid`() = runBlocking {
        val r = runGatewayPayment(
            phone = null,
            pending = PendingPayments(FakeKv()),
            start = { WalletResult.Approved(PayStart.Checkout("cf_6", checkout)) },
            openSdk = { throw IllegalStateException("boom") },
            confirm = { WalletResult.Approved(GatewayConfirmResponse("paid")) },
        )
        assertEquals(GatewayPayResult.Paid(null), r)
    }

    @Test fun `a processing token load blocks another PAY until it settles`() = runBlocking {
        val kv = FakeKv()
        val pending = PendingPayments(kv)
        val r = runGatewayPayment(
            phone = null,
            pending = pending,
            start = { WalletResult.Approved(PayStart.Checkout("cf_7", checkout)) },
            openSdk = { SdkOutcome.Returned },
            confirm = { WalletResult.Approved(GatewayConfirmResponse("pending")) },
            topup = true,
        )
        assertEquals(GatewayPayResult.Processing, r)
        assertTrue(topUpPayBlocked(pending))
        assertTrue(topUpPayBlocked(PendingPayments(kv))) // survives a restart
        pending.confirmAll(FakeGateway()) // the server now says paid
        assertFalse(topUpPayBlocked(pending))
    }

    @Test fun `a cancelled token load the server still holds as pending doesn't block PAY`() = runBlocking {
        val pending = PendingPayments(FakeKv())
        val r = runGatewayPayment(
            phone = null,
            pending = pending,
            start = { WalletResult.Approved(PayStart.Checkout("cf_9", checkout)) },
            openSdk = { SdkOutcome.Cancelled },
            confirm = { WalletResult.Approved(GatewayConfirmResponse("pending")) },
            topup = true,
        )
        assertEquals(GatewayPayResult.Processing, r)
        assertEquals(listOf("cf_9"), pending.ids) // still recovered later
        assertFalse(topUpPayBlocked(pending))
    }

    @Test fun `a pending start (no SDK) followed by processing still blocks PAY`() = runBlocking {
        val pending = PendingPayments(FakeKv())
        runGatewayPayment(
            phone = null,
            pending = pending,
            start = { WalletResult.Approved(PayStart.Pending("cf_10")) },
            openSdk = { error("no SDK") },
            confirm = { WalletResult.Failure(FailureKind.Network, "IOException") },
            topup = true,
        )
        assertTrue(topUpPayBlocked(pending))
    }

    @Test fun `a pending pass or order payment doesn't block token loads`() {
        val pending = PendingPayments(FakeKv())
        pending.remember("cf_8")
        assertFalse(topUpPayBlocked(pending))
    }
}
