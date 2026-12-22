package com.ravers.mesh

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A P-256 key used for one link and then forgotten. */
class NearbyChannelKey private constructor(internal val private: PrivateKey, val public: ByteArray) {
    companion object {
        fun random(): NearbyChannelKey {
            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            return NearbyChannelKey(pair.private, P256.bytes((pair.public as ECPublicKey).w))
        }

        /** A key with a known secret, for the test vector shared with the iPhone. */
        internal fun of(secret: BigInteger) =
            NearbyChannelKey(KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(secret, P256.params)), P256.bytes(P256.times(secret)))
    }
}

/** P-256 points as the iPhone writes them: 04, x, y. */
object P256 {
    val params: ECParameterSpec = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
    private val p: BigInteger = (params.curve.field as ECFieldFp).p

    fun bytes(w: ECPoint): ByteArray = byteArrayOf(4) + fixed(w.affineX) + fixed(w.affineY)

    /** Null unless [raw] is 65 bytes naming a point on the curve. */
    fun publicKey(raw: ByteArray): ECPublicKey? {
        if (raw.size != 65 || raw[0].toInt() != 4) return null
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        if (x >= p || y >= p) return null
        if ((y * y - (x * x * x + params.curve.a * x + params.curve.b)).mod(p).signum() != 0) return null
        return runCatching { KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params)) as ECPublicKey }.getOrNull()
    }

    private fun fixed(n: BigInteger): ByteArray {
        val b = n.toByteArray()
        return if (b.size >= 32) b.copyOfRange(b.size - 32, b.size) else ByteArray(32 - b.size) + b
    }

    /** Only for the fixed test key: slow and not constant time. */
    internal fun times(k: BigInteger): ECPoint {
        var out: ECPoint? = null
        var add: ECPoint = params.generator
        for (i in 0 until k.bitLength()) {
            if (k.testBit(i)) out = out?.let { plus(it, add) } ?: add
            add = plus(add, add)
        }
        return out!!
    }

    private fun plus(a: ECPoint, b: ECPoint): ECPoint {
        val m = if (a == b) (a.affineX * a.affineX * 3.toBigInteger() + params.curve.a) * (a.affineY * 2.toBigInteger()).modInverse(p)
        else (b.affineY - a.affineY) * (b.affineX - a.affineX).mod(p).modInverse(p)
        val x = (m * m - a.affineX - b.affineX).mod(p)
        return ECPoint(x, (m * (a.affineX - x) - a.affineY).mod(p))
    }
}

/**
 * Nearby Partner's private link to each phone in Bluetooth range: fresh keys for every link, then everything
 * encrypted. The twin of iOS NearbyChannel.swift, specified in docs/offline-groups-protocol.md section 11; change
 * both together. It says nothing about who the other phone is: each side signs the [onOpen] proof with its account
 * key, and that signature cannot be used on any other link. Use it from one thread.
 */
class NearbyChannel(
    private val write: (payload: ByteArray, link: String) -> Boolean,
    /** Ready to talk. Called again when the other phone may have missed what was said first. */
    private val onOpen: (link: String, proof: String) -> Unit,
    private val onData: (link: String, data: ByteArray) -> Unit,
    private val onClosed: (link: String) -> Unit,
    private val newKey: () -> NearbyChannelKey = NearbyChannelKey::random,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Session(val theirKey: ByteArray, val bind: ByteArray, val out: SecretKeySpec, val into: SecretKeySpec) {
        var sent = 0L
        var seen = 0L
    }

    private class Link(var mine: NearbyChannelKey) {
        var session: Session? = null
        var askedAt = 0L
        var asked = 0
    }

    private val links = LinkedHashMap<String, Link>()
    private var on = false

    fun start(connected: Collection<String>) {
        if (on) return
        on = true
        connected.forEach(::connected)
    }

    /** Tells the phones that stay in range (group chat may keep the link) with an empty message. */
    fun stop() {
        val open = links.filterValues { it.session != null }.keys.toList()
        open.forEach { send(ByteArray(0), it) }
        on = false
        links.clear()
        open.forEach(onClosed)
    }

    fun connected(link: String) {
        if (!on || link in links || links.size >= MAX_LINKS) return
        links[link] = Link(newKey())
        ask(link)
    }

    fun disconnected(link: String) {
        if (links.remove(link)?.session != null) onClosed(link)
    }

    /** Call about once a second: a key that got no answer is sent a few more times. */
    fun tick() {
        if (!on) return
        for ((name, l) in links.toMap()) if (l.session == null && l.asked <= RETRIES && clock() - l.askedAt >= RETRY_MS) ask(name)
    }

    /** False when the other phone isn't ready or [data] doesn't fit one packet. */
    fun send(data: ByteArray, link: String): Boolean {
        val s = links[link]?.session ?: return false
        if (data.size > MAX_BYTES) return false
        s.sent++
        val count = long(s.sent)
        return write(byteArrayOf(DATA) + count + crypt(Cipher.ENCRYPT_MODE, s.out, count, s.bind, data), link)
    }

    fun received(payload: ByteArray, link: String) {
        if (!on || payload.isEmpty()) return
        when (payload[0]) {
            KEY -> if (payload.size == 67) keyArrived(payload[1].toInt() and 1 != 0, payload.copyOfRange(2, 67), link)
            DATA -> dataArrived(payload, link)
        }
    }

    private fun ask(link: String) {
        val l = links[link] ?: return
        l.asked++
        l.askedAt = clock()
        write(byteArrayOf(KEY, 1) + l.mine.public, link)
    }

    private fun keyArrived(wantsMine: Boolean, theirs: ByteArray, link: String) {
        if (link !in links) connected(link)
        val l = links[link] ?: return
        if (theirs.contentEquals(l.mine.public)) return
        val before = l.session
        if (before == null || !before.theirKey.contentEquals(theirs)) {
            val key = P256.publicKey(theirs) ?: return
            // The other phone started again: never reuse my key with a second one of theirs.
            if (before != null) { l.mine = newKey(); l.session = null; onClosed(link) }
            l.session = session(l.mine, theirs, key) ?: return
        } else if (!wantsMine) return
        if (wantsMine) write(byteArrayOf(KEY, 0) + l.mine.public, link)
        onOpen(link, Base64.getEncoder().encodeToString(l.session!!.bind))
    }

    private fun dataArrived(payload: ByteArray, link: String) {
        val s = links[link]?.session ?: return
        if (payload.size < 9 + 16 || payload.size > 9 + 16 + MAX_BYTES) return
        val count = payload.copyOfRange(1, 9)
        val n = count.fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xff) }
        if (n <= s.seen) return
        val plain = runCatching { crypt(Cipher.DECRYPT_MODE, s.into, count, s.bind, payload.copyOfRange(9, payload.size)) }.getOrNull() ?: return
        s.seen = n
        if (plain.isNotEmpty()) return onData(link, plain)
        // They turned it off. It is their turn to ask, if they turn it on again.
        links[link] = Link(newKey()).apply { asked = RETRIES + 1 }
        onClosed(link)
    }

    private fun session(mine: NearbyChannelKey, theirs: ByteArray, key: ECPublicKey): Session? = runCatching {
        val iAmLow = below(mine.public, theirs)
        val (low, high) = if (iAmLow) mine.public to theirs else theirs to mine.public
        val bind = MessageDigest.getInstance("SHA-256").run { update("RVNEARBLE1".toByteArray()); update(low); update(high); digest() }
        val shared = KeyAgreement.getInstance("ECDH").run { init(mine.private); doPhase(key, true); generateSecret() }
        val prk = hmac(bind, shared)
        fun derive(info: String) = SecretKeySpec(hmac(prk, info.toByteArray() + 1), "AES")
        val lowKey = derive("rvnear lo")
        val highKey = derive("rvnear hi")
        Session(theirs, bind, if (iAmLow) lowKey else highKey, if (iAmLow) highKey else lowKey)
    }.getOrNull()

    private fun hmac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    private fun crypt(mode: Int, key: SecretKeySpec, count: ByteArray, bind: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run { init(mode, key, GCMParameterSpec(128, ByteArray(4) + count)); updateAAD(bind); doFinal(data) }

    private fun below(a: ByteArray, b: ByteArray): Boolean {
        for (i in a.indices) { val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff); if (d != 0) return d < 0 }
        return false
    }

    private fun long(n: Long) = ByteArray(8) { (n ushr (56 - 8 * it)).toByte() }

    companion object {
        /** The most one packet carries: a card with a small photo is well under it. */
        const val MAX_BYTES = 40_000
        const val RETRY_MS = 4_000L
        const val RETRIES = 5
        private const val MAX_LINKS = 16
        private const val KEY: Byte = 1
        private const val DATA: Byte = 2
    }
}
