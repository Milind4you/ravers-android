package com.ravers.app.walletcore

import com.ravers.app.core.net.PinnedHttp
import com.ravers.app.core.wallet.EcdsaLowS
import com.ravers.app.core.wallet.EcdsaP256
import com.ravers.app.services.TillRequestSigning
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.Signature
import java.util.Base64

class LowSTest {
    private fun raw(r: BigInteger, s: BigInteger): ByteArray {
        fun pad(v: BigInteger): ByteArray {
            val b = v.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
            return ByteArray(32 - b.size) + b
        }
        return pad(r) + pad(s)
    }

    @Test fun boundaries() {
        val r = BigInteger.valueOf(12345)
        val half = EcdsaLowS.HALF_N
        assertArrayEquals(raw(r, half), EcdsaLowS.normalize(raw(r, half)))
        val high = half.add(BigInteger.ONE)
        val normalized = EcdsaLowS.normalize(raw(r, high))
        assertEquals(EcdsaLowS.N.subtract(high), BigInteger(1, normalized.copyOfRange(32, 64)))
        assertEquals(r, BigInteger(1, normalized.copyOfRange(0, 32)))
        assertTrue(EcdsaLowS.isLowS(normalized))
        // n - 1 maps to 1, which needs left padding.
        val one = EcdsaLowS.normalize(raw(r, EcdsaLowS.N.subtract(BigInteger.ONE)))
        assertEquals(BigInteger.ONE, BigInteger(1, one.copyOfRange(32, 64)))
    }

    @Test fun normalisedSignaturesStillVerify() {
        val pair = newP256()
        val pub = EcdsaP256.publicKeyRaw(pair.public)
        var sawHigh = false
        repeat(64) { i ->
            val msg = "payload-$i".encodeToByteArray()
            val der = Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(msg); sign() }
            val rawSig = EcdsaP256.derToRaw(der)
            if (!EcdsaLowS.isLowS(rawSig)) sawHigh = true
            val low = EcdsaLowS.normalize(rawSig)
            assertTrue(EcdsaLowS.isLowS(low))
            assertTrue(EcdsaP256.verify(pub, msg, low))
        }
        assertTrue("expected at least one high-S signature in 64 tries", sawHigh)
    }
}

class TillRequestSigningTest {
    @Test fun canonicalStringIsExact() {
        val body = """{"qr":"RVR1:X","order_total":450,"order_id":"o_1"}""".encodeToByteArray()
        val c = TillRequestSigning.canonical("post", "/payments/redeem", 1_793_000_000, body)
        val lines = c.split('\n')
        assertEquals(4, lines.size)
        assertEquals("POST", lines[0])
        assertEquals("/payments/redeem", lines[1])
        assertEquals("1793000000", lines[2])
        assertEquals(TillRequestSigning.sha256Hex(body), lines[3])
        assertEquals(64, lines[3].length)
        assertEquals(lines[3], lines[3].lowercase())
    }

    @Test fun getSignsTheEmptyBodyHash() {
        val c = TillRequestSigning.canonical("GET", "/tills/sync", 10, ByteArray(0))
        assertEquals("GET\n/tills/sync\n10\ne3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", c)
    }

    @Test fun queryStringIsNotPartOfThePath() {
        assertThrows(IllegalArgumentException::class.java) {
            TillRequestSigning.canonical("GET", "/tills/payments?limit=20", 1, ByteArray(0))
        }
    }

    @Test fun headersVerifyWithEcdsaP256() {
        val signer = SoftwareRawSigner()
        val body = """{"supervisor_pin":"1234","reason":"wrong item"}""".encodeToByteArray()
        val headers = TillRequestSigning.sign(signer, "till-1", "POST", "/payments/abc/refund", 1_793_000_123, body)
        assertEquals("till-1", headers["x-till-id"])
        assertEquals("1793000123", headers["x-till-ts"])
        val sig = Base64.getDecoder().decode(headers["x-till-sig"])
        assertEquals(64, sig.size)
        assertTrue(EcdsaLowS.isLowS(sig))
        val canonical = TillRequestSigning.canonical("POST", "/payments/abc/refund", 1_793_000_123, body).encodeToByteArray()
        assertTrue(EcdsaP256.verify(signer.publicKeyRaw(), canonical, sig))
        assertFalse(EcdsaP256.verify(signer.publicKeyRaw(), canonical + 1, sig))
    }
}

class PinnedHttpTest {
    @Test fun hostAndPins() {
        assertEquals("abcdefgh.supabase.co", PinnedHttp.hostOf("https://abcdefgh.supabase.co"))
        assertEquals("abcdefgh.supabase.co", PinnedHttp.hostOf("https://abcdefgh.supabase.co/"))
        assertNull(PinnedHttp.hostOf("http://abcdefgh.supabase.co"))
        assertNull(PinnedHttp.hostOf(""))
        val pinner = PinnedHttp.certificatePinner("abcdefgh.supabase.co")
        assertEquals(5, pinner.pins.size)
        assertTrue(pinner.pins.all { it.pattern == "abcdefgh.supabase.co" })
        assertTrue(pinner.pins.any { it.toString().contains("kIdp6NNEd8wsugYyyIYFsi1ylMCED3hZbSR8ZFsa/A4=") })
        val client = PinnedHttp.build("https://abcdefgh.supabase.co")
        assertEquals(pinner.pins, client.certificatePinner.pins)
        assertEquals(PinnedHttp.CALL_TIMEOUT_S * 1000, client.callTimeoutMillis.toLong())
        assertEquals(5_000L, PinnedHttp.REDEEM_CALL_TIMEOUT_MS)
    }
}
