package com.ravers.app.wallet

import com.ravers.app.core.wallet.EcdsaP256
import com.ravers.app.wallet.TestSupport.hex
import com.ravers.app.wallet.TestSupport.unhex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Random

class EcdsaP256Test {
    private val r32 = "11".repeat(32)
    private val s32 = "22".repeat(32)

    @Test fun derToRawHandles32ByteIntegers() {
        val der = unhex("3044" + "0220" + r32 + "0220" + s32)
        assertEquals(r32 + s32, hex(EcdsaP256.derToRaw(der)))
        assertEquals(hex(der), hex(EcdsaP256.rawToDer(unhex(r32 + s32))))
    }

    @Test fun derToRawHandles33ByteIntegersWithSignByte() {
        val r = "80" + "01".repeat(31)
        val s = "ff".repeat(32)
        val der = unhex("3046" + "022100" + r + "022100" + s)
        assertEquals(r + s, hex(EcdsaP256.derToRaw(der)))
        assertEquals(hex(der), hex(EcdsaP256.rawToDer(unhex(r + s))))
    }

    @Test fun derToRawHandles31ByteAndShorterIntegers() {
        val r31 = "7f" + "01".repeat(30)
        val der = unhex("3043" + "021f" + r31 + "0220" + s32)
        assertEquals("00$r31$s32", hex(EcdsaP256.derToRaw(der)))
        assertEquals(hex(der), hex(EcdsaP256.rawToDer(unhex("00$r31$s32"))))
        // 31 significant bytes but high bit set: 32-byte INTEGER with a sign byte.
        val r31hi = "80" + "01".repeat(30)
        val der2 = unhex("3044" + "022000" + r31hi + "0220" + s32)
        assertEquals("00$r31hi$s32", hex(EcdsaP256.derToRaw(der2)))
        assertEquals(hex(der2), hex(EcdsaP256.rawToDer(unhex("00$r31hi$s32"))))
        // Tiny values.
        val der3 = unhex("3006020101020102")
        assertEquals("00".repeat(31) + "01" + "00".repeat(31) + "02", hex(EcdsaP256.derToRaw(der3)))
        assertEquals("3006020101020102", hex(EcdsaP256.rawToDer(EcdsaP256.derToRaw(der3))))
        // r has a leading zero byte, s full width with high bit.
        val raw = "00" + "aa".repeat(31) + "bb".repeat(32)
        assertEquals("3045" + "022000" + "aa".repeat(31) + "022100" + "bb".repeat(32), hex(EcdsaP256.rawToDer(unhex(raw))))
        assertEquals(raw, hex(EcdsaP256.derToRaw(EcdsaP256.rawToDer(unhex(raw)))))
    }

    @Test fun derToRawRejectsMalformed() {
        val bad = listOf(
            "",
            "3006020101020102" + "00", // trailing byte
            "3007020101020102", // seq length too long
            "3005020101020102", // seq length too short
            "3106020101020102", // not a SEQUENCE
            "3006030101020102", // not an INTEGER
            "308106020101020102", // long-form length
            "3045" + "0221" + "00" + "11".repeat(32) + "0220" + s32, // non-minimal (0x00 before 0x11)
            "3044" + "0220" + "80" + "11".repeat(31) + "0220" + s32, // negative r
            "3046" + "0222" + "0000" + "80" + "11".repeat(31) + "0220" + s32, // 34-byte INTEGER
            "3046" + "022101" + "11".repeat(32) + "0220" + s32, // 33 bytes without sign byte
            "3006020100020102", // r == 0
            "3006020101020100", // s == 0
            "3005020101020002", // zero-length INTEGER
            "3004020101", // missing s
            "3044" + "0220" + r32 + "0221" + s32, // INTEGER length past end
        )
        for (h in bad) assertThrows(h, IllegalArgumentException::class.java) { EcdsaP256.derToRaw(unhex(h)) }
    }

    @Test fun rawToDerRejects() {
        assertThrows(IllegalArgumentException::class.java) { EcdsaP256.rawToDer(ByteArray(63)) }
        assertThrows(IllegalArgumentException::class.java) { EcdsaP256.rawToDer(ByteArray(65)) }
        assertThrows(IllegalArgumentException::class.java) { EcdsaP256.rawToDer(ByteArray(64)) }
        assertThrows(IllegalArgumentException::class.java) { EcdsaP256.rawToDer(unhex("00".repeat(32) + s32)) }
    }

    @Test fun randomDerRoundTrips() {
        val rnd = Random(256)
        repeat(3000) {
            val raw = ByteArray(64).also(rnd::nextBytes)
            // Exercise leading zeros and high bits.
            val zr = rnd.nextInt(4)
            for (i in 0 until zr) raw[i] = 0
            val zs = rnd.nextInt(4)
            for (i in 0 until zs) raw[32 + i] = 0
            if (rnd.nextBoolean()) raw[zr] = (raw[zr].toInt() or 0x80).toByte()
            raw[31] = 1 // never zero
            raw[63] = 1
            assertArrayEquals(raw, EcdsaP256.derToRaw(EcdsaP256.rawToDer(raw)))
        }
    }

    private fun newKeyPair() = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        generateKeyPair()
    }

    @Test fun softwareKeySignToRawVerifyRoundTrip() {
        val rnd = Random(1)
        var sawShort = false
        val pairs = List(10) { newKeyPair() }
        // ~2/256 of signatures have r or s with a leading zero byte; 2000 iterations make a miss ~e^-15.
        repeat(2000) { i ->
            val pair = pairs[i % pairs.size]
            val pub = EcdsaP256.publicKeyRaw(pair.public)
            assertEquals(65, pub.size)
            assertEquals(0x04, pub[0].toInt())
            val msg = ByteArray(rnd.nextInt(200)).also(rnd::nextBytes)
            val der = Signature.getInstance("SHA256withECDSA").run {
                initSign(pair.private)
                update(msg)
                sign()
            }
            val raw = EcdsaP256.derToRaw(der)
            if (raw[0] == 0.toByte() || raw[32] == 0.toByte()) sawShort = true
            assertEquals(64, raw.size)
            assertTrue(EcdsaP256.verify(pub, msg, raw))
            // JCA accepts our re-encoded DER and the original DER is reproduced exactly.
            assertArrayEquals(der, EcdsaP256.rawToDer(raw))
            val tampered = msg + byteArrayOf(1)
            assertFalse(EcdsaP256.verify(pub, tampered, raw))
            val idx = rnd.nextInt(64)
            val flipped = raw.copyOf().also { it[idx] = (it[idx].toInt() xor 0x01).toByte() }
            assertFalse(EcdsaP256.verify(pub, msg, flipped))
        }
        assertTrue("expected some signatures with a leading zero byte in r or s", sawShort)
    }

    @Test fun publicKeyRawLeftPadsCoordinates() {
        // Find keys whose X or Y has a leading zero byte (probability ~1/128 per coordinate).
        var found = 0
        repeat(2000) {
            if (found >= 2) return@repeat
            val kp = newKeyPair()
            val raw = EcdsaP256.publicKeyRaw(kp.public)
            assertEquals(65, raw.size)
            if (raw[1] == 0.toByte() || raw[33] == 0.toByte()) found++
            assertArrayEquals(raw, EcdsaP256.publicKeyRaw(EcdsaP256.publicKeyFromRaw(raw)))
        }
        assertTrue("no coordinate with a leading zero byte found", found > 0)
    }

    @Test fun publicKeyFromRawValidates() {
        val good = EcdsaP256.publicKeyRaw(newKeyPair().public)
        EcdsaP256.publicKeyFromRaw(good)
        val p = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
        val bad = listOf(
            good.copyOf(64),
            good + byteArrayOf(0),
            good.copyOf().also { it[0] = 0x02 }, // compressed prefix with 65 bytes
            good.copyOf().also { it[0] = 0x00 },
            good.copyOf().also { it[64] = (it[64].toInt() xor 1).toByte() }, // off curve
            ByteArray(65).also { it[0] = 0x04 }, // (0,0) is not on the curve
            byteArrayOf(0x04) + unhex(p.toString(16)) + good.copyOfRange(33, 65), // x == p
            byteArrayOf(0x04) + good.copyOfRange(1, 33) + unhex(p.add(BigInteger.ONE).toString(16)), // y >= p
            ByteArray(0),
        )
        for (b in bad) assertThrows(IllegalArgumentException::class.java) { EcdsaP256.publicKeyFromRaw(b) }
        // verify() never throws on bad input.
        for (b in bad) assertFalse(EcdsaP256.verify(b, byteArrayOf(1), ByteArray(64) { 1 }))
        assertFalse(EcdsaP256.verify(good, byteArrayOf(1), ByteArray(63) { 1 }))
        assertFalse(EcdsaP256.verify(good, byteArrayOf(1), ByteArray(64)))
    }

    @Test fun publicKeyRawRejectsOtherCurves() {
        val kp = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp384r1"))
            generateKeyPair()
        }
        assertThrows(IllegalArgumentException::class.java) { EcdsaP256.publicKeyRaw(kp.public) }
        val rsa = KeyPairGenerator.getInstance("RSA").run {
            initialize(1024)
            generateKeyPair()
        }
        assertThrows(IllegalArgumentException::class.java) { EcdsaP256.publicKeyRaw(rsa.public) }
    }
}
