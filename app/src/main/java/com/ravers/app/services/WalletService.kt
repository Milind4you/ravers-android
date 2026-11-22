package com.ravers.app.services

import android.util.Log
import com.ravers.app.BuildConfig
import com.ravers.app.core.net.OkHttpTransport
import com.ravers.app.core.net.WireRequest
import com.ravers.app.core.net.WireTransport
import com.ravers.app.core.supabase.SupabaseProvider
import com.ravers.app.core.wallet.AdminReceiptsResponse
import com.ravers.app.core.wallet.AdminReceiveRequest
import com.ravers.app.core.wallet.AdminReceiveResponse
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.GatewayConfigResponse
import com.ravers.app.core.wallet.GatewayConfirmResponse
import com.ravers.app.core.wallet.PayRequest
import com.ravers.app.features.checkout.PayStart
import com.ravers.app.features.checkout.parsePayStart
import com.ravers.app.core.wallet.KeyRegisterRequest
import com.ravers.app.core.wallet.KeyRegisterResponse
import com.ravers.app.core.wallet.OpenEventsResponse
import com.ravers.app.core.wallet.TopupCompleteResponse
import com.ravers.app.core.wallet.TopupRequest
import com.ravers.app.core.wallet.TopupResponse
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.core.wallet.WalletSnapshot
import io.github.jan.supabase.auth.auth
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.util.UUID

/** Supplies the auth headers: `Authorization: Bearer <access token>` + `apikey: <anon key>`. */
interface AccessTokenProvider {
    /** The signed-in user's Supabase access token, or null when there is no session. */
    suspend fun accessToken(): String?
    val apiKey: String
}

/** Reads the token from the existing supabase-kt session (it refreshes tokens itself). */
object SupabaseAccessTokens : AccessTokenProvider {
    override suspend fun accessToken(): String? =
        runCatching { SupabaseProvider.client().auth.currentSessionOrNull()?.accessToken }.getOrNull()

    override val apiKey: String get() = BuildConfig.SUPABASE_ANON_KEY
}

/** Wallet logging: ids, kid/ctr and codes only, never QR strings, PINs or tokens. */
internal fun walletLog(message: String) {
    runCatching { Log.i("RaversWallet", message) }
}

/**
 * HTTP plumbing shared by [WalletService] and [TillService]: auth headers, JSON bodies and the
 * error envelope mapping (CONTRACT section 3).
 */
class FunctionsClient(
    /** e.g. `https://<ref>.supabase.co/functions/v1/wallet` */
    private val functionUrl: String,
    private val transport: WireTransport,
    private val tokens: AccessTokenProvider,
) {
    sealed interface Raw {
        /** [serverDateMs]: the reply's HTTP `Date` header, when present. */
        data class Response(val status: Int, val body: String, val serverDateMs: Long? = null) : Raw
        data object NoSession : Raw
        data class Network(val cause: IOException) : Raw
    }

    suspend fun send(
        method: String,
        path: String,
        query: String? = null,
        body: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
        callTimeoutMs: Long? = null,
    ): Raw {
        require(body == null || body.size <= MAX_BODY_BYTES) { "wallet: request body over 8 KB" }
        val token = tokens.accessToken()?.takeIf { it.isNotBlank() } ?: return Raw.NoSession
        val all = linkedMapOf(
            "Authorization" to "Bearer $token",
            "apikey" to tokens.apiKey,
            "Accept" to "application/json",
        )
        all.putAll(headers)
        val url = functionUrl.trimEnd('/') + path + (query?.let { "?$it" } ?: "")
        return try {
            val r = transport.send(WireRequest(method, url, all, body, callTimeoutMs))
            Raw.Response(r.status, r.body, r.dateMs)
        } catch (e: IOException) {
            Raw.Network(e)
        }
    }

    suspend fun <T> call(
        method: String,
        path: String,
        deserializer: DeserializationStrategy<T>,
        query: String? = null,
        body: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
    ): WalletResult<T> = map(send(method, path, query, body, headers), deserializer)

    companion object {
        const val MAX_BODY_BYTES = 8 * 1024

        fun <T> map(raw: Raw, deserializer: DeserializationStrategy<T>): WalletResult<T> = when (raw) {
            Raw.NoSession -> WalletResult.Failure(FailureKind.Auth, "no session")
            is Raw.Network -> WalletResult.Failure(FailureKind.Network, raw.cause.javaClass.simpleName)
            is Raw.Response -> mapResponse(raw.status, raw.body, deserializer)
        }

        fun <T> encode(serializer: SerializationStrategy<T>, value: T): ByteArray =
            WalletJson.encodeToString(serializer, value).encodeToByteArray()

        internal fun parseObject(body: String): JsonObject? =
            runCatching { WalletJson.parseToJsonElement(body) as? JsonObject }.getOrNull()

        internal fun JsonObject.string(key: String): String? =
            runCatching { get(key)?.jsonPrimitive?.contentOrNull }.getOrNull()

        /**
         * Maps an HTTP reply to a [WalletResult]:
         * - 2xx with `ok:true` → Approved (an undecodable body → Failure(Server));
         * - 401 or code UNAUTHENTICATED → Failure(Auth);
         * - 5xx or code INTERNAL → Failure(Server);
         * - any other `{ok:false, code}` envelope → Declined(code, message);
         * - anything else → Failure(Server).
         */
        fun <T> mapResponse(status: Int, body: String, deserializer: DeserializationStrategy<T>): WalletResult<T> {
            val obj = parseObject(body)
            val ok = obj?.get("ok")?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() }
            if (status in 200..299 && ok == true) {
                return try {
                    WalletResult.Approved(WalletJson.decodeFromJsonElement(deserializer, obj))
                } catch (e: Exception) {
                    WalletResult.Failure(FailureKind.Server, "unreadable response", status)
                }
            }
            val code = obj?.string("code")
            val message = obj?.string("message")
            return when {
                status == 401 || code == "UNAUTHENTICATED" -> WalletResult.Failure(FailureKind.Auth, code ?: "HTTP 401", status)
                status >= 500 || code == "INTERNAL" -> WalletResult.Failure(FailureKind.Server, code ?: "HTTP $status", status)
                code != null -> WalletResult.Declined(code, message, status)
                else -> WalletResult.Failure(FailureKind.Server, "HTTP $status", status)
            }
        }
    }
}

/** The `wallet` Edge Function (user JWT). */
interface WalletServicing {
    suspend fun registerKey(request: KeyRegisterRequest): WalletResult<KeyRegisterResponse>
    suspend fun wallet(): WalletResult<WalletSnapshot>
    suspend fun events(): WalletResult<OpenEventsResponse>
    suspend fun createTopup(amount: Long): WalletResult<TopupResponse>
    suspend fun completeTopup(topupId: String): WalletResult<TopupCompleteResponse>
    /** Admins only (403 NOT_ADMIN otherwise): charge a payer's Pay QR for RAVERS.IN. */
    suspend fun adminReceive(request: AdminReceiveRequest): WalletResult<AdminReceiveResponse>
    /** Admins only: this admin's receipts, newest 50. */
    suspend fun adminReceipts(): WalletResult<AdminReceiptsResponse>
}

/**
 * Card / UPI payments through the gateway (Cashfree), on the `wallet` function's ungated routes. The pay
 * routes answer a [PayStart]; [confirmPayment] is the only source of truth for whether money moved.
 */
interface GatewayPayments {
    /** GET /wallet/config */
    suspend fun gatewayConfig(): WalletResult<GatewayConfigResponse>
    /** POST /wallet/topups {amount, phone?} (Rave Tokens load) */
    suspend fun startTopup(amount: Long, phone: String?): WalletResult<PayStart>
    /** POST /checkout/orders/{id}/pay {phone?} */
    suspend fun payOrder(orderId: String, phone: String?): WalletResult<PayStart>
    /** POST /checkout/tickets/{id}/pay {phone?} */
    suspend fun payTicket(ticketId: String, phone: String?): WalletResult<PayStart>
    /** POST /checkout/{gateway_order_id}/confirm */
    suspend fun confirmPayment(gatewayOrderId: String): WalletResult<GatewayConfirmResponse>
}

/** A gateway order id as the server accepts it in a path (`^[A-Za-z0-9_.:-]{1,128}$`). */
private val GATEWAY_ORDER_ID = Regex("^[A-Za-z0-9_.:-]{1,128}$")

fun isGatewayOrderId(value: String): Boolean = GATEWAY_ORDER_ID.matches(value)

class WalletService(
    private val client: FunctionsClient = FunctionsClient(
        functionUrl = BuildConfig.FUNCTIONS_URL + "/wallet",
        transport = OkHttpTransport(),
        tokens = SupabaseAccessTokens,
    ),
) : WalletServicing, GatewayPayments {

    /** POST /wallet/keys */
    override suspend fun registerKey(request: KeyRegisterRequest): WalletResult<KeyRegisterResponse> =
        client.call("POST", "/wallet/keys", KeyRegisterResponse.serializer(), body = FunctionsClient.encode(KeyRegisterRequest.serializer(), request))

    /** GET /wallet */
    override suspend fun wallet(): WalletResult<WalletSnapshot> =
        client.call("GET", "/wallet", WalletSnapshot.serializer())

    /** GET /wallet/events */
    override suspend fun events(): WalletResult<OpenEventsResponse> =
        client.call("GET", "/wallet/events", OpenEventsResponse.serializer())

    /** POST /wallet/topups */
    override suspend fun createTopup(amount: Long): WalletResult<TopupResponse> =
        client.call("POST", "/wallet/topups", TopupResponse.serializer(), body = FunctionsClient.encode(TopupRequest.serializer(), TopupRequest(amount)))

    /** POST /wallet/topups/{id}/complete (dummy gateway only) */
    override suspend fun completeTopup(topupId: String): WalletResult<TopupCompleteResponse> {
        val id = canonicalUuid(topupId) ?: return WalletResult.Declined("BAD_REQUEST", "invalid topup id")
        return client.call("POST", "/wallet/topups/$id/complete", TopupCompleteResponse.serializer(), body = "{}".encodeToByteArray())
    }

    /** POST /wallet/admin/receive (business declines are a 200 with status DECLINED) */
    override suspend fun adminReceive(request: AdminReceiveRequest): WalletResult<AdminReceiveResponse> =
        client.call("POST", "/wallet/admin/receive", AdminReceiveResponse.serializer(), body = FunctionsClient.encode(AdminReceiveRequest.serializer(), request))

    /** GET /wallet/admin/receipts */
    override suspend fun adminReceipts(): WalletResult<AdminReceiptsResponse> =
        client.call("GET", "/wallet/admin/receipts", AdminReceiptsResponse.serializer())

    override suspend fun gatewayConfig(): WalletResult<GatewayConfigResponse> =
        client.call("GET", "/wallet/config", GatewayConfigResponse.serializer())

    override suspend fun startTopup(amount: Long, phone: String?): WalletResult<PayStart> =
        payStart("/wallet/topups", FunctionsClient.encode(TopupRequest.serializer(), TopupRequest(amount, phone)))

    override suspend fun payOrder(orderId: String, phone: String?): WalletResult<PayStart> {
        val id = canonicalUuid(orderId) ?: return WalletResult.Declined("BAD_REQUEST", "invalid order id")
        return payStart("/checkout/orders/$id/pay", FunctionsClient.encode(PayRequest.serializer(), PayRequest(phone)))
    }

    override suspend fun payTicket(ticketId: String, phone: String?): WalletResult<PayStart> {
        val id = canonicalUuid(ticketId) ?: return WalletResult.Declined("BAD_REQUEST", "invalid ticket id")
        return payStart("/checkout/tickets/$id/pay", FunctionsClient.encode(PayRequest.serializer(), PayRequest(phone)))
    }

    override suspend fun confirmPayment(gatewayOrderId: String): WalletResult<GatewayConfirmResponse> {
        if (!isGatewayOrderId(gatewayOrderId)) return WalletResult.Declined("BAD_REQUEST", "invalid gateway order id")
        return client.call("POST", "/checkout/$gatewayOrderId/confirm", GatewayConfirmResponse.serializer(), body = "{}".encodeToByteArray())
    }

    /** A pay route's reply as a [PayStart]; an unreadable 2xx is a server failure. */
    private suspend fun payStart(path: String, body: ByteArray): WalletResult<PayStart> =
        when (val r = client.call("POST", path, JsonObject.serializer(), body = body)) {
            is WalletResult.Approved -> try {
                WalletResult.Approved(parsePayStart(r.value.toString()))
            } catch (e: IllegalArgumentException) {
                WalletResult.Failure(FailureKind.Server, "unreadable pay response")
            }
            is WalletResult.Declined -> r
            is WalletResult.Failure -> r
        }
}

/** Lower-case canonical UUID, or null (ids are interpolated into paths, so they must be UUIDs). */
internal fun canonicalUuid(value: String): String? =
    runCatching { UUID.fromString(value.trim()).toString() }.getOrNull()?.takeIf { it.equals(value.trim(), ignoreCase = true) }
