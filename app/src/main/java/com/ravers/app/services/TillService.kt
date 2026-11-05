package com.ravers.app.services

import com.ravers.app.BuildConfig
import com.ravers.app.core.net.OkHttpTransport
import com.ravers.app.core.net.PinnedHttp
import com.ravers.app.core.wallet.CloseEventRequest
import com.ravers.app.core.wallet.CloseEventResponse
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.FreezeRequest
import com.ravers.app.core.wallet.FreezeResponse
import com.ravers.app.core.wallet.RawSigner
import com.ravers.app.core.wallet.RedeemOutcome
import com.ravers.app.core.wallet.RedeemRequest
import com.ravers.app.core.wallet.RedeemResponse
import com.ravers.app.core.wallet.RefundRequest
import com.ravers.app.core.wallet.RefundResponse
import com.ravers.app.core.wallet.SettlementResponse
import com.ravers.app.core.wallet.TillPaymentsResponse
import com.ravers.app.core.wallet.TillRegisterRequest
import com.ravers.app.core.wallet.TillRegisterResponse
import com.ravers.app.core.wallet.TillSyncResponse
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import java.security.MessageDigest
import java.util.Base64
import kotlin.coroutines.CoroutineContext

/**
 * Till request signing (CONTRACT section 3):
 * `x-till-sig` = b64(raw low-S r||s) over UTF-8 `"${METHOD}\n${path}\n${ts}\n${hex(sha256(body))}"`.
 * `path` is the route path without `/functions/v1/till` and **without the query string**
 * (e.g. `/tills/payments` for `GET /tills/payments?limit=20`); a GET signs the hash of an empty body.
 */
object TillRequestSigning {
    const val HEADER_TILL_ID = "x-till-id"
    const val HEADER_TS = "x-till-ts"
    const val HEADER_SIG = "x-till-sig"

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun canonical(method: String, path: String, ts: Long, body: ByteArray): String {
        require(!path.contains('?')) { "till: sign the route path without its query" }
        return "${method.uppercase()}\n$path\n$ts\n${sha256Hex(body)}"
    }

    fun headers(tillId: String, ts: Long, sigRaw: ByteArray): Map<String, String> = mapOf(
        HEADER_TILL_ID to tillId,
        HEADER_TS to ts.toString(),
        HEADER_SIG to Base64.getEncoder().encodeToString(sigRaw),
    )

    fun sign(signer: RawSigner, tillId: String, method: String, path: String, ts: Long, body: ByteArray): Map<String, String> =
        headers(tillId, ts, signer.signRaw(canonical(method, path, ts, body).encodeToByteArray()))
}

/** The `till` Edge Function (user JWT + till signature, except register). */
interface TillServicing {
    suspend fun register(request: TillRegisterRequest): WalletResult<TillRegisterResponse>
    suspend fun sync(): WalletResult<TillSyncResponse>
    suspend fun redeem(qr: String, orderTotal: Long, orderId: String): RedeemOutcome
    suspend fun payments(limit: Int = 20): WalletResult<TillPaymentsResponse>
    suspend fun refund(paymentId: String, supervisorPin: String, reason: String): WalletResult<RefundResponse>
    suspend fun freeze(walletId: String, reason: String): WalletResult<FreezeResponse>
    suspend fun unfreeze(walletId: String, reason: String): WalletResult<FreezeResponse>
    suspend fun settlement(eid: Long): WalletResult<SettlementResponse>
    suspend fun closeEvent(eid: Long, force: Boolean = false): WalletResult<CloseEventResponse>
}

class TillService(
    private val signer: RawSigner,
    /** The registered till id, or null before registration. */
    private val tillId: () -> String?,
    /** Unix seconds for `x-till-ts` (server-corrected when synced). */
    private val nowSeconds: () -> Long,
    private val client: FunctionsClient = FunctionsClient(
        functionUrl = BuildConfig.FUNCTIONS_URL + "/till",
        transport = OkHttpTransport(),
        tokens = SupabaseAccessTokens,
    ),
    /** Keystore signing is blocking IPC: keep it off the main thread. */
    private val signContext: CoroutineContext = Dispatchers.IO,
    /**
     * Called with each reply's HTTP `Date` (server epoch ms). [outOfSync] is true when the server
     * rejected this till's `x-till-ts` as outside its ±300 s window; the owner then resyncs the
     * till clock (and should also sync whenever it has no anchor, e.g. after a reboot).
     */
    private val onServerTime: (serverMs: Long, outOfSync: Boolean) -> Unit = { _, _ -> },
) : TillServicing {

    override suspend fun register(request: TillRegisterRequest): WalletResult<TillRegisterResponse> {
        val raw = client.send("POST", "/tills/register", body = FunctionsClient.encode(TillRegisterRequest.serializer(), request))
        (raw as? FunctionsClient.Raw.Response)?.serverDateMs?.let { onServerTime(it, false) }
        return FunctionsClient.map(raw, TillRegisterResponse.serializer())
    }

    override suspend fun sync(): WalletResult<TillSyncResponse> = signed("GET", "/tills/sync", TillSyncResponse.serializer())

    override suspend fun redeem(qr: String, orderTotal: Long, orderId: String): RedeemOutcome {
        if (!isValidOrderId(orderId) || orderTotal <= 0) return RedeemOutcome.Declined("BAD_REQUEST", "invalid order")
        val till = tillId() ?: return RedeemOutcome.Failure(FailureKind.Auth, "till not registered")
        val path = "/payments/redeem"
        val body = FunctionsClient.encode(RedeemRequest.serializer(), RedeemRequest(qr, orderTotal, orderId))
        // A clock-skew 401 is rejected before the ledger is touched, so the single retry inside
        // signedSend can't double charge (and the same QR + order id would only replay anyway).
        val sent = signedSend(till, "POST", path, null, body, PinnedHttp.REDEEM_CALL_TIMEOUT_MS)
        val outcome = mapRedeem(sent.raw).let { o ->
            val detail = sent.tillAuthDetail()
            if (o is RedeemOutcome.Failure && o.kind == FailureKind.Auth && detail != null) o.copy(detail = detail) else o
        }
        when (outcome) {
            is RedeemOutcome.Approved -> walletLog("redeem approved payment=${outcome.paymentId} replay=${outcome.replay} till=$till")
            is RedeemOutcome.Declined -> walletLog("redeem declined code=${outcome.code} till=$till")
            RedeemOutcome.NoConnection -> walletLog("redeem no connection till=$till")
            is RedeemOutcome.Failure -> walletLog("redeem failure kind=${outcome.kind} status=${outcome.httpStatus} till=$till")
        }
        return outcome
    }

    override suspend fun payments(limit: Int): WalletResult<TillPaymentsResponse> =
        signed("GET", "/tills/payments", TillPaymentsResponse.serializer(), query = "limit=${limit.coerceIn(1, 100)}")

    override suspend fun refund(paymentId: String, supervisorPin: String, reason: String): WalletResult<RefundResponse> {
        val id = canonicalUuid(paymentId) ?: return WalletResult.Declined("BAD_REQUEST", "invalid payment id")
        return signed(
            "POST", "/payments/$id/refund", RefundResponse.serializer(),
            body = FunctionsClient.encode(RefundRequest.serializer(), RefundRequest(supervisorPin, reason)),
        )
    }

    override suspend fun freeze(walletId: String, reason: String): WalletResult<FreezeResponse> = freezeCall(walletId, reason, "freeze")

    override suspend fun unfreeze(walletId: String, reason: String): WalletResult<FreezeResponse> = freezeCall(walletId, reason, "unfreeze")

    private suspend fun freezeCall(walletId: String, reason: String, action: String): WalletResult<FreezeResponse> {
        val id = canonicalUuid(walletId) ?: return WalletResult.Declined("BAD_REQUEST", "invalid wallet id")
        return signed("POST", "/wallets/$id/$action", FreezeResponse.serializer(), body = FunctionsClient.encode(FreezeRequest.serializer(), FreezeRequest(reason)))
    }

    override suspend fun settlement(eid: Long): WalletResult<SettlementResponse> =
        signed("GET", "/events/$eid/settlement", SettlementResponse.serializer())

    override suspend fun closeEvent(eid: Long, force: Boolean): WalletResult<CloseEventResponse> =
        signed(
            "POST", "/events/$eid/close", CloseEventResponse.serializer(),
            body = FunctionsClient.encode(CloseEventRequest.serializer(), CloseEventRequest(force = if (force) true else null)),
        )

    private suspend fun <T> signed(
        method: String,
        path: String,
        deserializer: DeserializationStrategy<T>,
        query: String? = null,
        body: ByteArray? = null,
    ): WalletResult<T> {
        val till = tillId() ?: return WalletResult.Failure(FailureKind.Auth, "till not registered")
        val sent = signedSend(till, method, path, query, body, null)
        val mapped = FunctionsClient.map(sent.raw, deserializer)
        val detail = sent.tillAuthDetail()
        return if (mapped is WalletResult.Failure && mapped.kind == FailureKind.Auth && detail != null) mapped.copy(detail = detail) else mapped
    }

    /** A sent till request: the reply and the `x-till-ts` it carried. */
    private class Sent(val raw: FunctionsClient.Raw, val ts: Long) {
        fun tillAuthDetail(): String? = (raw as? FunctionsClient.Raw.Response)?.let { tillAuthDetail(it.status, it.body, ts, it.serverDateMs) }
    }

    /**
     * Signs and sends one till request. When the server rejects `x-till-ts` as out of sync, the
     * reply's `Date` header resyncs the till clock (via [onServerTime]) and the request is signed
     * again and re-sent once.
     */
    private suspend fun signedSend(till: String, method: String, path: String, query: String?, body: ByteArray?, callTimeoutMs: Long?): Sent {
        var retried = false
        while (true) {
            val ts = nowSeconds()
            val headers = withContext(signContext) { TillRequestSigning.sign(signer, till, method, path, ts, body ?: ByteArray(0)) }
            val sent = Sent(client.send(method, path, query = query, body = body, headers = headers, callTimeoutMs = callTimeoutMs), ts)
            val date = (sent.raw as? FunctionsClient.Raw.Response)?.serverDateMs
            val clockRejected = sent.tillAuthDetail() == DETAIL_TILL_CLOCK
            if (date != null) onServerTime(date, clockRejected)
            if (clockRejected && !retried && date != null &&
                Math.abs(nowSeconds() - Math.floorDiv(date, 1000L)) <= SIG_WINDOW_S
            ) {
                walletLog("till clock out of sync: resynced from Date, retrying once till=$till path=$path")
                retried = true
                continue
            }
            return sent
        }
    }

    companion object {
        private val ORDER_ID = Regex("^[A-Za-z0-9_-]{1,64}$")

        /** `x-till-ts` must be within ±300 s of server time (supabase/functions/_shared/till_sig.ts). */
        const val SIG_WINDOW_S = 300L

        /** [WalletResult.Failure.detail] / [RedeemOutcome.Failure.detail] for a 401 caused by the till clock. */
        const val DETAIL_TILL_CLOCK = "TILL_CLOCK"

        /** ... for a 401 caused by a till signature the server can't verify (till key changed): register again. */
        const val DETAIL_TILL_SIGNATURE = "TILL_SIGNATURE"

        /**
         * Tells a till-specific 401 apart from a missing / expired user JWT. till_sig.ts answers
         * `{code:UNAUTHENTICATED, message:"Till clock out of sync" | "Bad till signature"}`; a
         * `Date` more than [SIG_WINDOW_S] away from the ts we signed also means clock skew.
         * Returns null for any other reply.
         */
        fun tillAuthDetail(status: Int, body: String, sentTs: Long, serverDateMs: Long?): String? {
            if (status != 401) return null
            val obj = FunctionsClient.parseObject(body)
            val code = obj?.let { with(FunctionsClient) { it.string("code") } }
            if (code != null && code != "UNAUTHENTICATED") return null
            val message = obj?.let { with(FunctionsClient) { it.string("message") } }
            return when {
                message == "Till clock out of sync" -> DETAIL_TILL_CLOCK
                serverDateMs != null && Math.abs(Math.floorDiv(serverDateMs, 1000L) - sentTs) > SIG_WINDOW_S -> DETAIL_TILL_CLOCK
                message == "Bad till signature" -> DETAIL_TILL_SIGNATURE
                else -> null
            }
        }

        fun isValidOrderId(orderId: String): Boolean = ORDER_ID.matches(orderId)

        /**
         * - network failure / timeout / pin mismatch → [RedeemOutcome.NoConnection];
         * - 200 `{status:APPROVED}` → Approved; 200 `{status:DECLINED, code}` → Declined;
         * - other envelopes follow [FunctionsClient.mapResponse] (Declined / Auth / Server).
         */
        fun mapRedeem(raw: FunctionsClient.Raw): RedeemOutcome = when (raw) {
            FunctionsClient.Raw.NoSession -> RedeemOutcome.Failure(FailureKind.Auth, "no session")
            is FunctionsClient.Raw.Network -> RedeemOutcome.NoConnection
            is FunctionsClient.Raw.Response -> mapRedeemResponse(raw.status, raw.body)
        }

        fun mapRedeemResponse(status: Int, body: String): RedeemOutcome {
            if (status == 200) {
                val parsed = runCatching { WalletJson.decodeFromString(RedeemResponse.serializer(), body) }.getOrNull()
                if (parsed != null && parsed.ok) {
                    when (parsed.status) {
                        "APPROVED" -> {
                            val id = parsed.paymentId
                            val amount = parsed.amount
                            val balance = parsed.balance
                            return if (id != null && amount != null && balance != null) {
                                RedeemOutcome.Approved(id, amount, balance, parsed.replay)
                            } else {
                                RedeemOutcome.Failure(FailureKind.Server, "incomplete approval", status)
                            }
                        }
                        "DECLINED" -> return RedeemOutcome.Declined(parsed.code ?: "INTERNAL", parsed.message)
                    }
                }
            }
            return when (val mapped = FunctionsClient.mapResponse(status, body, RedeemResponse.serializer())) {
                is WalletResult.Approved -> RedeemOutcome.Failure(FailureKind.Server, "unexpected redeem status", status)
                is WalletResult.Declined -> RedeemOutcome.Declined(mapped.code, mapped.message)
                is WalletResult.Failure -> RedeemOutcome.Failure(mapped.kind, mapped.detail, mapped.httpStatus)
            }
        }
    }
}
