package com.ravers.app.checkout

import com.ravers.app.features.checkout.GatewayCheckout
import com.ravers.app.features.checkout.PayStart
import com.ravers.app.features.checkout.SdkOutcome
import com.ravers.app.features.checkout.normalizePhone
import com.ravers.app.features.checkout.parsePayStart
import com.ravers.app.features.checkout.sdkFailureOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CashfreeCheckoutTest {
    @Test fun `normalizePhone strips formatting and country prefix`() {
        assertEquals("9876543210", normalizePhone("+91 98765 43210"))
        assertEquals("9876543210", normalizePhone("09876543210"))
        assertEquals("9876543210", normalizePhone("98765-43210"))
        assertEquals("9876543210", normalizePhone(" 9876543210 "))
    }

    @Test fun `normalizePhone rejects anything but ten digits`() {
        assertNull(normalizePhone("12345"))
        assertNull(normalizePhone(""))
        assertNull(normalizePhone("98765432101"))
        assertNull(normalizePhone("98765abc10"))
        assertNull(normalizePhone("+1 9876543210"))
    }

    @Test fun `cashfree pay response parses to Checkout`() {
        val body = """{"gateway_order_id":"go_1","gateway":"cashfree","amount":49900,"extra":1,
            "checkout":{"type":"cashfree","payment_session_id":"session_abc","order_id":"cf_1","environment":"SANDBOX"}}"""
        val r = parsePayStart(body)
        assertTrue(r is PayStart.Checkout)
        r as PayStart.Checkout
        assertEquals("go_1", r.gatewayOrderId)
        assertEquals(
            GatewayCheckout("cashfree", "session_abc", "cf_1", "SANDBOX"),
            r.checkout,
        )
    }

    @Test fun `dummy pay response parses to Checkout with no session`() {
        val body = """{"gateway_order_id":"go_2","gateway":"dummy","amount":100,
            "checkout":{"type":"dummy","order_id":"d_2"}}"""
        val r = parsePayStart(body) as PayStart.Checkout
        assertEquals("go_2", r.gatewayOrderId)
        assertEquals("dummy", r.checkout.type)
        assertNull(r.checkout.paymentSessionId)
        assertNull(r.checkout.environment)
        assertEquals("d_2", r.checkout.orderId)
    }

    @Test fun `pending pay response parses to Pending`() {
        val r = parsePayStart("""{"status":"pending","gateway_order_id":"go_3","gateway":"cashfree","amount":5}""")
        assertEquals(PayStart.Pending("go_3"), r)
    }

    @Test fun `unrecognised pay response is rejected`() {
        try {
            parsePayStart("""{"gateway_order_id":"go_4"}""")
            fail("expected an exception")
        } catch (_: IllegalArgumentException) {
        }
        try {
            parsePayStart("""{"status":"paid"}""")
            fail("expected an exception")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun `sdk failure codes map to outcomes`() {
        assertEquals(SdkOutcome.Cancelled, sdkFailureOutcome("action_cancelled", "action has been cancelled"))
        assertEquals(SdkOutcome.Cancelled, sdkFailureOutcome("ACTION_CANCELLED", null))
        assertEquals(SdkOutcome.Failed("The id sent is invalid"), sdkFailureOutcome("invalid_request", "The id sent is invalid"))
        assertEquals(SdkOutcome.Failed("Payment failed"), sdkFailureOutcome(null, null))
        assertEquals(SdkOutcome.Failed("Payment failed"), sdkFailureOutcome("x", "  "))
    }
}
