package com.ravers.app.wallet

import com.ravers.app.core.wallet.Cbor
import com.ravers.app.core.wallet.EcdsaP256
import com.ravers.app.core.wallet.QrFormatException
import com.ravers.app.core.wallet.QrPayload
import com.ravers.app.wallet.TestSupport.b64
import com.ravers.app.wallet.TestSupport.hex
import com.ravers.app.wallet.TestSupport.unhex
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.math.BigInteger
import java.security.Signature
import java.util.UUID

/** Runs every shared vector in docs/wallet/qr-vectors.json through the Kotlin codec. */
class QrVectorsTest {

    private fun JsonObject.str(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.num(k: String) = this[k]!!.jsonPrimitive.long

    private fun payloadOf(f: JsonObject) = QrPayload(
        eid = f.num("eid"),
        wid = UUID.fromString(f.str("wid")),
        kid = f.num("kid"),
        ctr = f.num("ctr"),
        amt = f.num("amt"),
        ts = f.num("ts"),
        v = f.num("v"),
    )

    @Test fun fileHasRequiredCases() {
        val valid = TestSupport.valid.map { it.jsonObject.str("name") }.toSet()
        val invalid = TestSupport.invalid.map { it.jsonObject.str("name") }.toSet()
        for (n in listOf(
            "uint_23", "uint_24", "uint_255", "uint_256", "uint_65535", "uint_65536", "uint_2pow32",
            "uint_max_safe_int", "eid_0", "wid_leading_zero_bytes", "sig_r_leading_zero_byte", "sig_s_leading_zero_byte",
            "jvm_signed_sha256withecdsa", "jvm_signed_r_short_der", "jvm_signed_s_short_der",
            "webcrypto_signed", "webcrypto_signed_r_leading_zero", "webcrypto_signed_s_leading_zero",
        )) assertTrue("missing valid vector $n", n in valid)
        for (n in listOf(
            "non_canonical_uint_1byte_for_small", "indefinite_length_array", "trailing_bytes", "wrong_prefix_rvr2",
            "base45_invalid_char_lowercase", "base45_triple_overflow", "wid_15_bytes", "sig_63_bytes", "version_2",
            "amt_0", "tampered_amount",
        )) assertTrue("missing invalid vector $n", n in invalid)
        assertTrue(TestSupport.vectors["note"]!!.jsonPrimitive.content.contains("TEST-ONLY"))
    }

    @Test fun validVectors() {
        assertTrue(TestSupport.valid.size >= 10)
        for (el in TestSupport.valid) {
            val v = el.jsonObject
            val name = v.str("name")
            val payload = payloadOf(v["fields"]!!.jsonObject)
            val sig = unhex(v.str("sig_hex"))
            val pub = b64(v.str("public_key_b64"))
            val qr = v.str("qr")

            assertEquals(name, v.str("signed_hex"), hex(payload.signedBytes()))
            assertEquals(name, qr, payload.toQr(sig))

            val parsed = QrPayload.parse(qr)
            assertEquals(name, payload, parsed.payload)
            assertEquals(name, v["fields"]!!.jsonObject.str("wid"), parsed.payload.wid.toString())
            assertArrayEquals(name, sig, parsed.sig)
            assertArrayEquals(name, payload.signedBytes(), parsed.signedBytes)

            assertTrue(name, EcdsaP256.verify(pub, parsed.signedBytes, parsed.sig))
            val tamperedAmt = if (payload.amt == Cbor.MAX_SAFE_INT) payload.amt - 1 else payload.amt + 1
            val tampered = payload.copy(amt = tamperedAmt)
            assertFalse(name, EcdsaP256.verify(pub, tampered.signedBytes(), parsed.sig))

            // The public key round-trips and matches the private key: a JVM-only self-check (JVM sign,
            // JVM verify). Cross-implementation coverage comes from the pinned webcrypto_signed_* (WebCrypto
            // -> JVM, checked by the EcdsaP256.verify above) and jvm_signed_* (JVM -> WebCrypto, checked by
            // qr_test.ts) vectors.
            assertArrayEquals(name, pub, EcdsaP256.publicKeyRaw(EcdsaP256.publicKeyFromRaw(pub)))
            val jvmSig = Signature.getInstance("SHA256withECDSA").run {
                initSign(TestSupport.privateKey(v.str("private_key_pkcs8_b64")))
                update(payload.signedBytes())
                sign()
            }
            assertTrue(name, EcdsaP256.verify(pub, payload.signedBytes(), EcdsaP256.derToRaw(jvmSig)))
        }
    }

    private fun vector(name: String) = TestSupport.valid.map { it.jsonObject }.first { it.str("name") == name }

    /** DER INTEGER lengths (r, s) of rawToDer(sig). */
    private fun derIntLens(sig: ByteArray): Pair<Int, Int> {
        val der = EcdsaP256.rawToDer(sig)
        val rLen = der[3].toInt() and 0xff
        return rLen to (der[4 + rLen + 1].toInt() and 0xff)
    }

    /** WebCrypto -> JVM: real WebCrypto signatures, including r/s with a leading zero byte for rawToDer to strip. */
    @Test fun webCryptoSignaturesVerifyOnJvm() {
        for (name in listOf("webcrypto_signed", "webcrypto_signed_r_leading_zero", "webcrypto_signed_s_leading_zero")) {
            val v = vector(name)
            val parsed = QrPayload.parse(v.str("qr"))
            assertTrue(name, EcdsaP256.verify(b64(v.str("public_key_b64")), parsed.signedBytes, parsed.sig))
            assertArrayEquals(name, parsed.sig, EcdsaP256.derToRaw(EcdsaP256.rawToDer(parsed.sig)))
        }
        assertEquals(0, unhex(vector("webcrypto_signed_r_leading_zero").str("sig_hex"))[0].toInt())
        assertEquals(0, unhex(vector("webcrypto_signed_s_leading_zero").str("sig_hex"))[32].toInt())
    }

    /** The pinned JVM signatures really exercise derToRaw left-padding (DER INTEGER of 31 bytes). */
    @Test fun jvmShortDerVectorsArePinned() {
        val rShort = unhex(vector("jvm_signed_r_short_der").str("sig_hex"))
        val sShort = unhex(vector("jvm_signed_s_short_der").str("sig_hex"))
        assertTrue(derIntLens(rShort).first <= 0x1f)
        assertTrue(derIntLens(sShort).second <= 0x1f)
        val full = unhex(vector("jvm_signed_sha256withecdsa").str("sig_hex"))
        assertEquals(0x21 to 0x21, derIntLens(full))
    }

    /** Kotlin publicKeyFromRaw and Deno isValidP256PublicKey agree on the shared public_key_checks. */
    @Test fun publicKeyChecks() {
        val checks = TestSupport.vectors["public_key_checks"]!!.jsonObject
        val valid = checks["valid"]!!.jsonArray.map { it.jsonObject }
        val invalid = checks["invalid"]!!.jsonArray.map { it.jsonObject }
        assertTrue(valid.size >= 4 && invalid.size >= 10)
        for (k in valid) {
            val raw = b64(k.str("public_key_b64"))
            assertArrayEquals(k.str("name"), raw, EcdsaP256.publicKeyRaw(EcdsaP256.publicKeyFromRaw(raw)))
        }
        val basic = vector("basic")
        val parsed = QrPayload.parse(basic.str("qr"))
        for (k in invalid) {
            val raw = b64(k.str("public_key_b64"))
            assertThrows(k.str("name"), IllegalArgumentException::class.java) { EcdsaP256.publicKeyFromRaw(raw) }
            assertFalse(k.str("name"), EcdsaP256.verify(raw, parsed.signedBytes, parsed.sig))
        }
    }

    /**
     * Pins the malleability invariant (QrPayload KDoc): (r, n-s) also verifies, and its QR string
     * differs but decodes to the same (kid, ctr) and signed bytes. Consumers must key on (kid, ctr).
     */
    @Test fun highSMalleationKeepsKidCtr() {
        val n = BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16)
        for (el in TestSupport.valid) {
            val v = el.jsonObject
            val name = v.str("name")
            val parsed = QrPayload.parse(v.str("qr"))
            val s = BigInteger(1, parsed.sig.copyOfRange(32, 64))
            val s2 = unhex(n.subtract(s).toString(16).padStart(64, '0'))
            val sig2 = parsed.sig.copyOfRange(0, 32) + s2
            val qr2 = parsed.payload.toQr(sig2)
            assertNotEquals(name, v.str("qr"), qr2)
            val p2 = QrPayload.parse(qr2)
            assertEquals(name, parsed.payload.kid to parsed.payload.ctr, p2.payload.kid to p2.payload.ctr)
            assertArrayEquals(name, parsed.signedBytes, p2.signedBytes)
            assertTrue(name, EcdsaP256.verify(b64(v.str("public_key_b64")), p2.signedBytes, p2.sig))
        }
    }

    @Test fun invalidVectors() {
        assertTrue(TestSupport.invalid.size >= 15)
        for (el in TestSupport.invalid) {
            val v = el.jsonObject
            val name = v.str("name")
            val expected = v.str("error")
            val pub = b64(v.str("public_key_b64"))
            val outcome = try {
                val parsed = QrPayload.parse(v.str("qr"))
                if (EcdsaP256.verify(pub, parsed.signedBytes, parsed.sig)) "OK" else "BAD_SIGNATURE"
            } catch (e: QrFormatException) {
                "BAD_QR"
            } catch (e: Exception) {
                fail("$name threw ${e.javaClass.simpleName} instead of QrFormatException")
                "?"
            }
            assertEquals(name, expected, outcome)
        }
    }
}
