package com.ravers.app.features.checkout

import android.os.Handler
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.cashfree.pg.api.CFPaymentGatewayService
import com.cashfree.pg.core.api.CFSession
import com.cashfree.pg.core.api.callback.CFCheckoutResponseCallback
import com.cashfree.pg.core.api.utils.CFErrorResponse
import com.cashfree.pg.core.api.webcheckout.CFWebCheckoutPayment
import com.ravers.app.core.wallet.WalletJson
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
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
    val activity = this
    // The SDK callback can be lost (seen on a release build: the screen waited forever after a paid
    // checkout). Coming back to this activity after the checkout covered it also ends the wait, after a
    // short grace for a late callback; the caller confirms with the server either way.
    val watcher = SdkReturnWatcher()
    val main = Handler(Looper.getMainLooper())
    var observer: LifecycleEventObserver? = null
    try {
        return CashfreeSdkSession.run { onResult ->
            observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> watcher.onPause()
                    Lifecycle.Event.ON_RESUME ->
                        if (watcher.onResume()) main.postDelayed({ onResult(SdkOutcome.Returned) }, RETURN_GRACE_MS)
                    else -> Unit
                }
            }.also { activity.lifecycle.addObserver(it) }
            startCheckout(activity, env, sessionId, c.orderId, onResult)
        }
    } finally {
        observer?.let { activity.lifecycle.removeObserver(it) }
    }
}

/** Waits after a resume for the SDK's own callback before treating the checkout as returned. */
private const val RETURN_GRACE_MS = 1_500L

/**
 * Tells when the user is back from the checkout screen: a resume that follows a pause seen after the
 * checkout started. Fires once.
 */
class SdkReturnWatcher {
    private var paused = false
    private var fired = false

    fun onPause() { paused = true }

    /** True on the first resume after a pause. */
    fun onResume(): Boolean {
        if (!paused || fired) return false
        fired = true
        return true
    }
}

private fun startCheckout(
    activity: FragmentActivity,
    env: CFSession.Environment,
    sessionId: String,
    orderId: String,
    onResult: (SdkOutcome) -> Unit,
) {
    run {
        val session = CFSession.CFSessionBuilder()
            .setEnvironment(env)
            .setPaymentSessionID(sessionId)
            .setOrderId(orderId)
            .build()
        val payment = CFWebCheckoutPayment.CFWebCheckoutPaymentBuilder()
            .setSession(session)
            .build()
        val service = CFPaymentGatewayService.getInstance()
        service.setCheckoutCallback(object : CFCheckoutResponseCallback {
            override fun onPaymentVerify(orderID: String?) = onResult(SdkOutcome.Returned)

            override fun onPaymentFailure(error: CFErrorResponse?, orderID: String?) =
                onResult(sdkFailureOutcome(error?.code, error?.message))
        })
        service.doPayment(activity, payment)
    }
}

/** The SDK is a singleton with one callback slot, so there is one in-flight checkout at a time. */
private val CashfreeSdkSession = SdkSession(clear = {
    try {
        CFPaymentGatewayService.getInstance().setCheckoutCallback(object : CFCheckoutResponseCallback {
            override fun onPaymentVerify(orderID: String?) = Unit
            override fun onPaymentFailure(error: CFErrorResponse?, orderID: String?) = Unit
        })
    } catch (_: Exception) {
    }
})

/**
 * Owns the single in-flight SDK checkout. Guarantees: every [run] resumes exactly once; a new [run]
 * resumes the previous one with [SdkOutcome.Cancelled]; cancelling or finishing releases the SDK
 * callback via [clear] so the singleton never retains the continuation or the activity.
 */
internal class SdkSession(private val clear: () -> Unit) {
    private class Pending(val cont: CancellableContinuation<SdkOutcome>) {
        private val done = AtomicBoolean(false)
        fun finish(outcome: SdkOutcome) {
            if (done.compareAndSet(false, true) && cont.isActive) cont.resume(outcome)
        }
        fun abandon() { done.set(true) }
    }

    private var inFlight: Pending? = null

    /** [start] launches the SDK and must call its argument when the SDK reports back. */
    suspend fun run(start: ((SdkOutcome) -> Unit) -> Unit): SdkOutcome =
        suspendCancellableCoroutine { cont ->
            val p = Pending(cont)
            val previous = synchronized(this) { inFlight.also { inFlight = p } }
            previous?.finish(SdkOutcome.Cancelled)
            cont.invokeOnCancellation {
                p.abandon()
                release(p)
            }
            try {
                start { outcome -> complete(p, outcome) }
            } catch (e: Exception) {
                complete(p, SdkOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: DEFAULT_FAILURE))
            }
        }

    private fun complete(p: Pending, outcome: SdkOutcome) {
        release(p)
        p.finish(outcome)
    }

    /**
     * Clears the SDK callback only if [p] still owns it (a newer call has registered its own). [clear] runs
     * inside the lock, so a newer [run] can't register its callback between the check and the clear.
     */
    private fun release(p: Pending) {
        synchronized(this) {
            if (inFlight === p) {
                inFlight = null
                clear()
            }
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
