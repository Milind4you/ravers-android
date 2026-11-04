package com.ravers.app.wallet

import com.ravers.app.core.wallet.Base45
import com.ravers.app.core.wallet.Cbor
import com.ravers.app.core.wallet.EcdsaP256
import com.ravers.app.core.wallet.QrFormatException
import com.ravers.app.core.wallet.QrPayload
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Random
import java.util.UUID

class QrPayloadTest {
    private val wid = UUID.fromString("3f9c2d1e-8b7a-4c6d-9e5f-0a1b2c3d4e5f")

    private fun randomField(rnd: Random): Long = when (rnd.nextInt(5)) {
        0 -> rnd.nextInt(24).toLong()
        1 -> rnd.nextInt(70000).toLong()
        2 -> rnd.nextLong() and 0xffff_ffffL
        3 -> listOf(0L, 23L, 24L, 255L, 256L, 65535L, 65536L, 4294967295L, 4294967296L, Cbor.MAX_SAFE_INT)[rnd.nextInt(10)]
        else -> rnd.nextLong() and Cbor.MAX_SAFE_INT
    }

    @Test fun randomRoundTrips() {
        val rnd = Random(53)
        repeat(3000) {
            val p = QrPayload(
                eid = randomField(rnd),
                wid = UUID(rnd.nextLong(), rnd.nextLong()),
                kid = randomField(rnd),
                ctr = randomField(rnd),
                amt = maxOf(1L, randomField(rnd)),
                ts = randomField(rnd),
            )
            val sig = ByteArray(64).also(rnd::nextBytes)
            val qr = p.toQr(sig)
            assertTrue(qr.startsWith("RVR1:"))
            assertTrue(qr.length <= 200)
            val parsed = QrPayload.parse(qr)
            assertEquals(p, parsed.payload)
            assertArrayEquals(sig, parsed.sig)
            assertArrayEquals(p.signedBytes(), parsed.signedBytes)
        }
    }

    @Test fun signedBytesArePrefixOfFullEncoding() {
        val p = QrPayload(eid = 1, wid = wid, kid = 1, ctr = 1, amt = 450, ts = 1762329600)
        val signed = p.signedBytes()
        val full = Base45.decode(p.toQr(ByteArray(64) { 7 }).removePrefix("RVR1:"))
        assertEquals(0x87, signed[0].toInt() and 0xff)
        assertEquals(0x88, full[0].toInt() and 0xff)
        assertArrayEquals(signed.copyOfRange(1, signed.size), full.copyOfRange(1, signed.size))
    }

    @Test fun signAndVerifyRoundTripWithSoftwareKey() {
        val kp = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }
        val pub = EcdsaP256.publicKeyRaw(kp.public)
        val rnd = Random(9)
        repeat(100) { i ->
            val p = QrPayload(eid = 3, wid = UUID(rnd.nextLong(), rnd.nextLong()), kid = 5, ctr = i.toLong(), amt = 100L + i, ts = 1762329600L + i)
            val der = Signature.getInstance("SHA256withECDSA").run {
                initSign(kp.private)
                update(p.signedBytes())
                sign()
            }
            val parsed = QrPayload.parse(p.toQr(EcdsaP256.derToRaw(der)))
            assertTrue(EcdsaP256.verify(pub, parsed.signedBytes, parsed.sig))
            val tampered = parsed.payload.copy(amt = parsed.payload.amt + 1)
            assertTrue(!EcdsaP256.verify(pub, tampered.signedBytes(), parsed.sig))
        }
    }

    @Test fun constructionAndToQrValidate() {
        assertThrows(IllegalArgumentException::class.java) { QrPayload(1, wid, 1, 1, 0, 1) }
        assertThrows(IllegalArgumentException::class.java) { QrPayload(-1, wid, 1, 1, 1, 1) }
        assertThrows(IllegalArgumentException::class.java) { QrPayload(1, wid, 1, 1, 1, Cbor.MAX_SAFE_INT + 1) }
        val p = QrPayload(1, wid, 1, 1, 1, 1)
        assertThrows(IllegalArgumentException::class.java) { p.toQr(ByteArray(63)) }
        assertThrows(IllegalArgumentException::class.java) { p.toQr(ByteArray(65)) }
    }

    @Test fun parseRejectsOverlongInput() {
        val p = QrPayload(1, wid, 1, 1, 1, 1)
        val qr = p.toQr(ByteArray(64))
        assertThrows(QrFormatException::class.java) { QrPayload.parse(qr + "0".repeat(600)) }
        assertThrows(QrFormatException::class.java) { QrPayload.parse(" $qr") }
        assertThrows(QrFormatException::class.java) { QrPayload.parse("$qr ") }
    }

    @Test fun uuidBytesAreBigEndian() {
        val u = UUID.fromString("00010203-0405-0607-0809-0a0b0c0d0e0f")
        assertArrayEquals(ByteArray(16) { it.toByte() }, QrPayload.uuidToBytes(u))
        assertEquals(u, QrPayload.bytesToUuid(ByteArray(16) { it.toByte() }))
    }

    @Test fun exceptionMessagesNeverContainTheQr() {
        val qr = QrPayload(1, wid, 1, 1, 1, 1).toQr(ByteArray(64)) + "00"
        val e = assertThrows(QrFormatException::class.java) { QrPayload.parse(qr) }
        assertTrue(!e.message!!.contains(qr.substring(5, 20)))
    }
}
