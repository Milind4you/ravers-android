package com.ravers.app.core.wallet

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec

/**
 * ECDSA P-256 / SHA-256 helpers. Pure JVM (java.security only).
 *
 * The wire format is raw r||s (64 bytes, each value left-padded to 32 bytes); JCA uses DER.
 * Public keys on the wire are 65-byte uncompressed SEC1 points (0x04 || X || Y).
 */
object EcdsaP256 {
    private const val COORD = 32
    const val RAW_SIG_SIZE = 64
    const val RAW_PUBLIC_KEY_SIZE = 65

    /** P-256 field prime and curve coefficients (SEC 2 / FIPS 186-4). */
    private val P = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
    private val A = P.subtract(BigInteger.valueOf(3))
    private val B = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)

    val params: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
    }

    /**
     * DER `SEQUENCE { INTEGER r, INTEGER s }` to raw r||s.
     * Accepts INTEGERs of 1..33 bytes (33 only with a required 0x00 sign byte). Rejects non-DER
     * lengths, non-minimal or negative INTEGERs, zero values, values wider than 32 bytes and
     * trailing data.
     * @throws IllegalArgumentException on malformed DER.
     */
    fun derToRaw(der: ByteArray): ByteArray {
        fun fail(): Nothing = throw IllegalArgumentException("ecdsa: malformed DER signature")
        if (der.size < 8 || der[0] != 0x30.toByte()) fail()
        val seqLen = der[1].toInt() and 0xff
        // Max P-256 signature is 72 bytes, so DER requires the short length form.
        if (seqLen >= 0x80 || seqLen != der.size - 2) fail()
        val out = ByteArray(RAW_SIG_SIZE)
        var pos = 2
        for (half in 0..1) {
            if (pos + 2 > der.size || der[pos] != 0x02.toByte()) fail()
            val len = der[pos + 1].toInt() and 0xff
            pos += 2
            if (len < 1 || len > COORD + 1 || pos + len > der.size) fail()
            val first = der[pos].toInt() and 0xff
            if (first and 0x80 != 0) fail() // negative
            var start = pos
            if (first == 0 && len > 1) {
                if (der[pos + 1].toInt() and 0x80 == 0) fail() // non-minimal leading zero
                start = pos + 1
            }
            val valueLen = pos + len - start
            if (valueLen > COORD) fail()
            if (valueLen == 1 && der[start] == 0.toByte()) fail() // zero is never a valid r or s
            System.arraycopy(der, start, out, half * COORD + (COORD - valueLen), valueLen)
            pos += len
        }
        if (pos != der.size) fail()
        return out
    }

    /**
     * Raw r||s to DER. @throws IllegalArgumentException unless [raw] is 64 bytes with r, s != 0.
     */
    fun rawToDer(raw: ByteArray): ByteArray {
        require(raw.size == RAW_SIG_SIZE) { "ecdsa: raw signature must be 64 bytes" }
        val r = derInteger(raw, 0)
        val s = derInteger(raw, COORD)
        return byteArrayOf(0x30, (r.size + s.size).toByte()) + r + s
    }

    private fun derInteger(raw: ByteArray, off: Int): ByteArray {
        var start = off
        while (start < off + COORD && raw[start] == 0.toByte()) start++
        require(start < off + COORD) { "ecdsa: r and s must be non-zero" }
        val pad = if (raw[start].toInt() and 0x80 != 0) 1 else 0
        val len = off + COORD - start + pad
        val out = ByteArray(2 + len)
        out[0] = 0x02
        out[1] = len.toByte()
        System.arraycopy(raw, start, out, 2 + pad, off + COORD - start)
        return out
    }

    /** 65-byte uncompressed SEC1 encoding of a P-256 public key. */
    fun publicKeyRaw(key: PublicKey): ByteArray {
        require(key is ECPublicKey) { "ecdsa: not an EC public key" }
        val p = key.params
        require(
            p.curve == params.curve && p.generator == params.generator && p.order == params.order,
        ) { "ecdsa: not a P-256 key" }
        val out = ByteArray(RAW_PUBLIC_KEY_SIZE)
        out[0] = 0x04
        writeCoord(key.w.affineX, out, 1)
        writeCoord(key.w.affineY, out, 1 + COORD)
        return out
    }

    private fun writeCoord(v: BigInteger, out: ByteArray, off: Int) {
        val b = v.toByteArray() // big-endian two's complement; may carry a 0x00 sign byte
        var start = 0
        while (start < b.size - 1 && b[start] == 0.toByte()) start++
        val len = b.size - start
        require(v.signum() >= 0 && len <= COORD) { "ecdsa: coordinate out of range" }
        System.arraycopy(b, start, out, off + COORD - len, len)
    }

    /**
     * Parses a 65-byte uncompressed SEC1 point, checking the 0x04 prefix, that both coordinates
     * are below p, and that the point lies on P-256.
     * @throws IllegalArgumentException otherwise.
     */
    fun publicKeyFromRaw(raw: ByteArray): PublicKey {
        require(raw.size == RAW_PUBLIC_KEY_SIZE) { "ecdsa: public key must be 65 bytes" }
        require(raw[0] == 0x04.toByte()) { "ecdsa: public key must be uncompressed (0x04)" }
        val x = BigInteger(1, raw.copyOfRange(1, 1 + COORD))
        val y = BigInteger(1, raw.copyOfRange(1 + COORD, RAW_PUBLIC_KEY_SIZE))
        require(x < P && y < P) { "ecdsa: coordinate out of range" }
        val lhs = y.multiply(y).mod(P)
        val rhs = x.multiply(x).multiply(x).add(A.multiply(x)).add(B).mod(P)
        require(lhs == rhs) { "ecdsa: point is not on P-256" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params))
    }

    /**
     * SHA256withECDSA verification of a raw r||s signature. Any malformed input (including an
     * invalid or off-curve public key) returns false. High-S signatures are accepted, as in the Deno
     * verifier, so signatures are malleable: see [QrPayload] for the (kid, ctr) keying rule.
     */
    fun verify(publicKeyRaw: ByteArray, signed: ByteArray, sigRaw: ByteArray): Boolean {
        if (sigRaw.size != RAW_SIG_SIZE) return false
        return try {
            val key = publicKeyFromRaw(publicKeyRaw)
            val der = rawToDer(sigRaw)
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(key)
                update(signed)
                verify(der)
            }
        } catch (e: Exception) {
            false
        }
    }
}
