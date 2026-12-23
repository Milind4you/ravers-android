package com.ravers.app.walletcore

import com.ravers.app.core.net.WireRequest
import com.ravers.app.core.net.WireResponse
import com.ravers.app.core.net.WireTransport
import com.ravers.app.core.wallet.ClockSources
import com.ravers.app.core.wallet.EcdsaLowS
import com.ravers.app.core.wallet.OrganizerOverview
import com.ravers.app.core.wallet.EcdsaP256
import com.ravers.app.core.wallet.PayerAuthMode
import com.ravers.app.core.wallet.PayerKeyStore
import com.ravers.app.core.wallet.PayerSigningSession
import com.ravers.app.core.wallet.RawSigner
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.WalletKeyInvalidatedException
import com.ravers.app.core.wallet.WalletKv
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.services.AccessTokenProvider
import com.ravers.app.services.OrganizerServicing
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** In-memory [WalletKv] that records committed writes in [log]. */
class FakeKv(private val log: MutableList<String> = mutableListOf()) : WalletKv {
    val values = linkedMapOf<String, Any>()
    var failSyncCommits = false
    val syncCommits = mutableListOf<Set<String>>()

    override fun getString(key: String): String? = values[key] as? String
    override fun getLong(key: String): Long? = values[key] as? Long

    override fun edit(sync: Boolean, block: WalletKv.Editor.() -> Unit): Boolean {
        val staged = linkedMapOf<String, Any?>()
        object : WalletKv.Editor {
            override fun putString(key: String, value: String?) { staged[key] = value }
            override fun putLong(key: String, value: Long?) { staged[key] = value }
        }.block()
        if (sync && failSyncCommits) return false
        for ((k, v) in staged) if (v == null) values.remove(k) else values[k] = v
        if (sync) syncCommits += staged.keys
        staged.forEach { (k, v) -> log += "${if (sync) "commit" else "apply"} $k=$v" }
        return true
    }
}

class FakeClockSources(var elapsed: Long = 1_000_000L, var boot: Int? = 7, var wall: Long? = null) : ClockSources {
    override fun elapsedRealtimeMs(): Long = elapsed
    override fun bootCount(): Int? = boot
    override fun wallClockMs(): Long? = wall
}

fun newP256(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

/** Software stand-in for the Keystore payer key; records operations in [log]. */
class SoftwarePayerKey(private val log: MutableList<String> = mutableListOf()) : PayerKeyStore {
    var pair: KeyPair? = null
    var invalidated = false
    var failSign = false
    var generated = 0
    val mode = PayerAuthMode.CryptoObject(15 or 32768)

    override fun publicKeyRaw(): ByteArray? = pair?.let { EcdsaP256.publicKeyRaw(it.public) }

    override fun generate(): ByteArray {
        pair = newP256()
        invalidated = false
        generated++
        log += "generate"
        return publicKeyRaw()!!
    }

    override fun delete() {
        pair = null
        log += "delete"
    }

    override fun beginSigning(): PayerSigningSession {
        val p = pair ?: throw WalletKeyInvalidatedException()
        if (invalidated) throw WalletKeyInvalidatedException()
        log += "begin"
        return PayerSigningSession(mode, Signature.getInstance("SHA256withECDSA").apply { initSign(p.private) })
    }

    override fun signRaw(signature: Signature?, bytes: ByteArray): ByteArray {
        if (invalidated) throw WalletKeyInvalidatedException()
        if (failSign) {
            log += "sign-failed"
            throw java.security.SignatureException("user not authenticated")
        }
        val sig = signature ?: Signature.getInstance("SHA256withECDSA").apply { initSign(pair!!.private) }
        sig.update(bytes)
        log += "sign"
        return EcdsaLowS.normalize(EcdsaP256.derToRaw(sig.sign()))
    }
}

class SoftwareRawSigner(val pair: KeyPair = newP256()) : RawSigner {
    val signed = mutableListOf<ByteArray>()
    override fun publicKeyRaw(): ByteArray = EcdsaP256.publicKeyRaw(pair.public)
    override fun signRaw(bytes: ByteArray): ByteArray {
        signed += bytes
        val der = Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(bytes)
            sign()
        }
        return EcdsaLowS.normalize(EcdsaP256.derToRaw(der))
    }
}

object FakeTokens : AccessTokenProvider {
    override suspend fun accessToken(): String = "test-access-token"
    override val apiKey: String = "test-anon-key"
}

/** Scripted [WireTransport]: records requests and replays queued responses (or throws). */
class FakeTransport : WireTransport {
    val requests = mutableListOf<WireRequest>()
    val replies = ArrayDeque<() -> WireResponse>()

    fun reply(status: Int, body: String, dateMs: Long? = null) = replies.addLast { WireResponse(status, body, dateMs) }
    fun fail(e: java.io.IOException = java.io.IOException("offline")) = replies.addLast { throw e }

    override suspend fun send(request: WireRequest): WireResponse {
        requests += request
        return replies.removeFirst().invoke()
    }
}

fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** [OrganizerServicing] with canned replies; records each `party_admin_set` call. */
class FakeOrganizerService : OrganizerServicing {
    var overviewReply: WalletResult<OrganizerOverview> =
        WalletResult.Approved(OrganizerOverview(ok = true))
    var setReply: WalletResult<SpendResult> =
        WalletResult.Approved(SpendResult(ok = true))
    var overviewCalls = 0
    /** (eid, email, add) per call. */
    val sets = mutableListOf<Triple<Int, String, Boolean>>()

    /** Holds the next overview back until completed. The answer is the one from when it was asked for. */
    var overviewGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun overview(): WalletResult<OrganizerOverview> {
        overviewCalls++
        val reply = overviewReply
        overviewGate?.await()
        return reply
    }

    var editReply: WalletResult<com.ravers.app.core.wallet.PartyEditSetReply> =
        WalletResult.Approved(com.ravers.app.core.wallet.PartyEditSetReply(ok = true))
    /** Holds `party_member_edit_set` back until completed. */
    var editGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    /** (eid, user, on) per `party_member_edit_set` call. */
    val editSets = mutableListOf<Triple<Int, String, Boolean>>()

    override suspend fun setMemberCanEdit(eid: Int, userId: String, on: Boolean): WalletResult<com.ravers.app.core.wallet.PartyEditSetReply> {
        editSets += Triple(eid, userId, on)
        editGate?.await()
        return editReply
    }

    override suspend fun setPartyAdmin(eid: Int, email: String, add: Boolean) =
        setReply.also { sets += Triple(eid, email, add) }

    var passesReply: WalletResult<com.ravers.app.core.wallet.PartyPassList> =
        WalletResult.Approved(com.ravers.app.core.wallet.PartyPassList(ok = true))
    var passSetReply: WalletResult<SpendResult> = WalletResult.Approved(SpendResult(ok = true))
    /** (email, enabled) per `party_pass_set` call. */
    val passSets = mutableListOf<Pair<String, Boolean>>()

    override suspend fun passes() = passesReply

    override suspend fun setPass(email: String, enabled: Boolean) =
        passSetReply.also { passSets += email to enabled }

    var alertsReply: WalletResult<com.ravers.app.core.wallet.PaymentAlertList> =
        WalletResult.Approved(com.ravers.app.core.wallet.PaymentAlertList(ok = true))
    var alertSetReply: WalletResult<SpendResult> = WalletResult.Approved(SpendResult(ok = true))
    /** (id, sorted) per `payment_alert_set` call. */
    val alertSets = mutableListOf<Pair<Long, Boolean>>()

    override suspend fun paymentAlerts() = alertsReply

    override suspend fun setPaymentAlert(id: Long, sorted: Boolean) =
        alertSetReply.also { alertSets += id to sorted }
}
