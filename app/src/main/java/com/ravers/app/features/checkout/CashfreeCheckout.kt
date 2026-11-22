package com.ravers.app.features.checkout

import androidx.fragment.app.FragmentActivity
import com.cashfree.pg.api.CFPaymentGatewayService
import com.cashfree.pg.core.api.CFSession
import com.cashfree.pg.core.api.callback.CFCheckoutResponseCallback
import com.cashfree.pg.core.api.utils.CFErrorResponse
import com.cashfree.pg.core.api.webcheckout.CFWebCheckoutPayment
import com.ravers.app.core.wallet.WalletJson
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.coroutines.resume

/**
 * The `checkout` object of a pay response. `type` is `cashfree` (session id + environment set) or
 * `dummy` (only `order_id`; no SDK is opened).
 */
@Serializable
data class GatewayCheckout(
    val type: String,
    @SerialName("payment_session_id") val paymentSessionId: String? = null,
    @SerialName("order_id") val orderId: String,
    val environment: String? = null,
)

/** What a pay route (`/checkout/.../pay`, `/wallet/topups`) told the app to do next. */
sealed interface PayStart {
    /** Open [checkout]; afterwards ask the server about [gatewayOrderId] via confirm. */
    data class Checkout(val gatewayOrderId: String, val checkout: GatewayCheckout) : PayStart

    /** The server already has a payment in flight: skip the SDK and go straight to confirm. */
    data class Pending(val gatewayOrderId: String) : PayStart
}

/** Parses a pay response; throws [IllegalArgumentException] when it is neither shape. */
fun parsePayStart(body: String): PayStart {
    val obj: JsonObject = try {
        WalletJson.parseToJsonElement(body).jsonObject
    } catch (e: Exception) {
        throw IllegalArgumentException("Pay response is not a JSON object", e)
    }
    val gatewayOrderId = obj["gateway_order_id"]?.jsonPrimitive?.contentOrNull
        ?: throw IllegalArgumentException("Pay response has no gateway_order_id")
    val checkout = obj["checkout"]
    if (checkout != null && checkout !is kotlinx.serialization.json.JsonNull) {
        val c = try {
            WalletJson.decodeFromJsonElement<GatewayCheckout>(checkout)
        } catch (e: Exception) {
            throw IllegalArgumentException("Pay response has a malformed checkout", e)
        }
        return PayStart.Checkout(gatewayOrderId, c)
    }
    if (obj["status"]?.jsonPrimitive?.contentOrNull == "pending") return PayStart.Pending(gatewayOrderId)
    throw IllegalArgumentException("Pay response has neither checkout nor pending status")
}

/**
 * How the SDK ended. This is never the payment outcome: the caller always asks the server (confirm)
 * and shows what it says.
 */
sealed interface SdkOutcome {
    /** The SDK reports it finished (success, pending or unknown): confirm with the server. */
    data object Returned : SdkOutcome

    /** The user backed out of the checkout screen. Still worth a confirm (they may have paid). */
    data object Cancelled : SdkOutcome

    /** The SDK could not run or reported an error. Still worth a confirm. */
    data class Failed(val message: String) : SdkOutcome
}

private const val SDK_CANCELLED_CODE = "action_cancelled"
private const val DEFAULT_FAILURE = "Payment failed"

/** Maps an SDK failure callback (error `code` / `message`) to an outcome. */
fun sdkFailureOutcome(code: String?, message: String?): SdkOutcome =
    if (code?.trim().equals(SDK_CANCELLED_CODE, ignoreCase = true)) {
        SdkOutcome.Cancelled
    } else {
        SdkOutcome.Failed(message?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_FAILURE)
    }

/**
 * Opens Cashfree Web Checkout for [c] and suspends until the SDK reports back. A `dummy` checkout has
 * no SDK step and returns [SdkOutcome.Returned] straight away. Never decides whether money moved.
 */
suspend fun FragmentActivity.payWithCashfree(c: GatewayCheckout): SdkOutcome {
    if (c.type == "dummy") return SdkOutcome.Returned
    if (c.type != "cashfree") return SdkOutcome.Failed("Unsupported payment type")
    val sessionId = c.paymentSessionId?.takeIf { it.isNotBlank() }
        ?: return SdkOutcome.Failed("Missing payment session")
    val env = when (c.environment?.uppercase()) {
        "SANDBOX" -> CFSession.Environment.SANDBOX
        "PRODUCTION" -> CFSession.Environment.PRODUCTION
        else -> return SdkOutcome.Failed("Unknown payment environment")
    }
    return suspendCancellableCoroutine { cont ->
        try {
            val session = CFSession.CFSessionBuilder()
                .setEnvironment(env)
                .setPaymentSessionID(sessionId)
                .setOrderId(c.orderId)
                .build()
            val payment = CFWebCheckoutPayment.CFWebCheckoutPaymentBuilder()
                .setSession(session)
                .build()
            val service = CFPaymentGatewayService.getInstance()
            service.setCheckoutCallback(object : CFCheckoutResponseCallback {
                override fun onPaymentVerify(orderID: String?) {
                    if (cont.isActive) cont.resume(SdkOutcome.Returned)
                }

                override fun onPaymentFailure(error: CFErrorResponse?, orderID: String?) {
                    if (cont.isActive) cont.resume(sdkFailureOutcome(error?.code, error?.message))
                }
            })
            service.doPayment(this@payWithCashfree, payment)
        } catch (e: Exception) {
            if (cont.isActive) cont.resume(SdkOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: DEFAULT_FAILURE))
        }
    }
}

/**
 * Normalises an Indian mobile number to 10 digits (the server's rule): strips spaces and dashes and a
 * leading +91 or 0. Returns null unless exactly 10 digits remain.
 */
fun normalizePhone(input: String): String? {
    var s = input.filterNot { it == ' ' || it == '-' }
    s = when {
        s.startsWith("+91") -> s.removePrefix("+91")
        s.startsWith("0") -> s.removePrefix("0")
        else -> s
    }
    return s.takeIf { it.length == 10 && it.all { c -> c in '0'..'9' } }
}
