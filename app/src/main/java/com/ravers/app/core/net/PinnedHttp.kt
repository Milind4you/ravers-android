package com.ravers.app.core.net

import com.ravers.app.BuildConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CertificatePinner
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The OkHttp client for every wallet and till call (CONTRACT section 4).
 *
 * Pins the Supabase host at the CA level (Google Trust Services WE1 intermediate + GTS Root R4,
 * with Roots R1–R3 as backups), so Supabase's routine leaf rotation never breaks the app.
 */
object PinnedHttp {
    val PINS: List<String> = listOf(
        "sha256/kIdp6NNEd8wsugYyyIYFsi1ylMCED3hZbSR8ZFsa/A4=", // GTS WE1
        "sha256/mEflZT5enoR1FuXLgYYGqnVEoZvmf9c2bVBpiOjYQ0c=", // GTS Root R4
        "sha256/hxqRlPTu1bMS/0DITB1SSu0vd4u/8l8TjPgfaAp63Gc=", // GTS Root R1 (backup)
        "sha256/Vfd95BwDeSQo+NUYxVEEIlvkOlWY2SalKK1lPhzOx78=", // GTS Root R2 (backup)
        "sha256/QXnt2YHvdHR3tJYmQIr0Paosp6t/nggsEGD4QJZ3Q0g=", // GTS Root R3 (backup)
    )

    const val CONNECT_TIMEOUT_S = 10L
    const val READ_TIMEOUT_S = 15L
    const val WRITE_TIMEOUT_S = 15L
    const val CALL_TIMEOUT_S = 20L

    /** The till's redeem call gives up after 5 s and shows "No connection — payment not taken". */
    const val REDEEM_CALL_TIMEOUT_MS = 5_000L

    /** Host of [supabaseUrl], or null when it isn't an https URL with a host. */
    fun hostOf(supabaseUrl: String): String? {
        val uri = runCatching { URI(supabaseUrl.trim()) }.getOrNull() ?: return null
        if (uri.scheme != "https") return null
        return uri.host?.takeIf { it.isNotBlank() }
    }

    fun certificatePinner(host: String): CertificatePinner =
        CertificatePinner.Builder().apply { PINS.forEach { add(host, it) } }.build()

    fun build(supabaseUrl: String): OkHttpClient {
        val host = hostOf(supabaseUrl) ?: throw IllegalStateException("wallet: SUPABASE_URL is missing or not https")
        return OkHttpClient.Builder()
            .certificatePinner(certificatePinner(host))
            .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_S, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_S, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /** Built on first use; throws IllegalStateException if SUPABASE_URL is misconfigured. */
    val client: OkHttpClient by lazy { build(BuildConfig.SUPABASE_URL) }
}

/** One HTTP exchange, kept free of OkHttp types so services are testable with fakes. */
class WireRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: ByteArray?,
    /** Overrides the client's call timeout (redeem: 5 s). */
    val callTimeoutMs: Long? = null,
) {
    // Bodies can hold QR strings or PINs: never print them.
    override fun toString(): String = "WireRequest($method $url)"
}

/** [dateMs]: the HTTP `Date` header (server time, 1 s resolution), when present. */
class WireResponse(val status: Int, val body: String, val dateMs: Long? = null)

fun interface WireTransport {
    /** @throws IOException on any network failure, timeout or certificate pin mismatch. */
    suspend fun send(request: WireRequest): WireResponse
}

/** [WireTransport] over a (pinned) OkHttp client; cancels the call when the coroutine is cancelled. */
class OkHttpTransport(private val client: () -> OkHttpClient = { PinnedHttp.client }) : WireTransport {
    override suspend fun send(request: WireRequest): WireResponse {
        val http = try {
            client()
        } catch (e: IllegalStateException) {
            throw IOException("wallet: http client unavailable", e)
        }
        val builder = Request.Builder().url(request.url)
        request.headers.forEach { (k, v) -> builder.header(k, v) }
        val body = request.body?.toRequestBody(JSON)
            ?: if (request.method == "POST") ByteArray(0).toRequestBody(JSON) else null
        builder.method(request.method, body)
        val call = http.newCall(builder.build())
        request.callTimeoutMs?.let { call.timeout().timeout(it, TimeUnit.MILLISECONDS) }
        return call.await()
    }

    private suspend fun Call.await(): WireResponse = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use { WireResponse(it.code, it.body?.string().orEmpty(), it.headers.getDate("Date")?.time) }
                } catch (e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                    return
                }
                if (cont.isActive) cont.resume(result)
            }
        })
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
