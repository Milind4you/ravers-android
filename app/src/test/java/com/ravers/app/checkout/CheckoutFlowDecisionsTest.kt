package com.ravers.app.checkout

import com.ravers.app.core.wallet.GatewayConfirmResponse
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.checkout.GatewayCheckout
import com.ravers.app.features.checkout.GatewayMode
import com.ravers.app.features.checkout.GatewayPayResult
import com.ravers.app.features.checkout.GatewayStep
import com.ravers.app.features.checkout.PayStart
import com.ravers.app.features.checkout.PaymentMethodDraft
import com.ravers.app.features.checkout.PendingPayments
import com.ravers.app.features.checkout.SdkOutcome
import com.ravers.app.features.checkout.SdkReturnWatcher
import com.ravers.app.features.checkout.canLeaveCheckout
import com.ravers.app.features.checkout.cardPayReady
import com.ravers.app.features.checkout.runGatewayPayment
import com.ravers.app.features.checkout.usesLegacyPreferences
import com.ravers.app.walletcore.FakeKv
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckoutFlowDecisionsTest {
    private val checkout = GatewayCheckout(type = "cashfree", paymentSessionId = "sess", orderId = "cf_1", environment = "SANDBOX")

    // -- the method is picked in Cashfree's checkout -------------------------------------------

    @Test fun `Cashfree mode needs no legacy preference to pay`() {
        val empty = PaymentMethodDraft() // UPI with no UPI ID: invalid as a preference
        assertTrue(cardPayReady(GatewayMode.Cashfree, emptyList(), null, empty))
        assertFalse(usesLegacyPreferences(GatewayMode.Cashfree))
    }

    @Test fun `dummy mode and an unknown mode keep today's preference form`() {
        val empty = PaymentMethodDraft()
        assertFalse(cardPayReady(GatewayMode.Dummy, emptyList(), null, empty))
        assertFalse(cardPayReady(null, emptyList(), null, empty))
        val valid = PaymentMethodDraft(upiID = "raver@okbank")
        assertTrue(cardPayReady(GatewayMode.Dummy, emptyList(), null, valid))
        assertTrue(usesLegacyPreferences(GatewayMode.Dummy))
        assertTrue(usesLegacyPreferences(null))
    }

    // -- leaving the screen ---------------------------------------------------------------------

    @Test fun `close and back work except while saving or confirming`() {
        assertTrue(canLeaveCheckout(GatewayStep.Idle))
        assertTrue(canLeaveCheckout(GatewayStep.InCheckout)) // a lost SDK result never traps the screen
        assertFalse(canLeaveCheckout(GatewayStep.Saving))
        assertFalse(canLeaveCheckout(GatewayStep.Confirming))
    }

    @Test fun `the flow reports checkout then confirming, and a paid confirm is Paid`() = runBlocking {
        val steps = mutableListOf<GatewayStep>()
        val r = runGatewayPayment(
            phone = null,
            pending = PendingPayments(FakeKv()),
            start = { WalletResult.Approved(PayStart.Checkout("cf_1", checkout)) },
            openSdk = { SdkOutcome.Returned },
            confirm = { WalletResult.Approved(GatewayConfirmResponse("paid")) },
            onStep = { steps += it },
        )
        assertEquals(listOf(GatewayStep.InCheckout, GatewayStep.Confirming), steps)
        assertEquals(GatewayPayResult.Paid(null), r)
    }

    @Test fun `a pending start goes straight to confirming`() = runBlocking {
        val steps = mutableListOf<GatewayStep>()
        runGatewayPayment(
            phone = null,
            pending = PendingPayments(FakeKv()),
            start = { WalletResult.Approved(PayStart.Pending("cf_2")) },
            openSdk = { error("no SDK") },
            confirm = { WalletResult.Approved(GatewayConfirmResponse("paid")) },
            onStep = { steps += it },
        )
        assertEquals(listOf(GatewayStep.Confirming), steps)
    }

    // -- a lost SDK callback --------------------------------------------------------------------

    @Test fun `coming back to the app after the checkout screen counts as returned`() {
        val w = SdkReturnWatcher()
        assertFalse(w.onResume()) // a resume before the checkout screen covered us
        w.onPause()
        assertTrue(w.onResume())
        assertFalse(w.onResume()) // once only
    }
}
