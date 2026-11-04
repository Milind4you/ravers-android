package com.ravers.app.wallet

import com.ravers.app.core.wallet.Cbor
import com.ravers.app.core.wallet.CborItem
import com.ravers.app.core.wallet.QrFormatException
import com.ravers.app.wallet.TestSupport.hex
import com.ravers.app.wallet.TestSupport.unhex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Random

class CborTest {
    private fun u(v: Long) = CborItem.UInt(v)

    @Test fun shortestFormBoundaries() {
        val cases = listOf(
            0L to "00", 23L to "17", 24L to "1818", 255L to "18ff", 256L to "190100", 65535L to "19ffff",
            65536L to "1a00010000", 4294967295L to "1affffffff", 4294967296L to "1b0000000100000000",
            Cbor.MAX_SAFE_INT to "1b001fffffffffffff",
        )
        for ((v, h) in cases) {
            assertEquals(h, hex(Cbor.encode(u(v))))
            assertEquals(u(v), Cbor.decode(unhex(h)))
        }
        assertEquals("40", hex(Cbor.encode(CborItem.Bytes(ByteArray(0)))))
        assertEquals("5818" + "00".repeat(24), hex(Cbor.encode(CborItem.Bytes(ByteArray(24)))))
        assertEquals("80", hex(Cbor.encode(CborItem.Array(emptyList()))))
        assertEquals("8201820203", hex(Cbor.encode(CborItem.Array(listOf(u(1), CborItem.Array(listOf(u(2), u(3))))))))
        assertEquals(CborItem.Bytes(byteArrayOf(1, 2)), Cbor.decode(unhex("420102")))
    }

    @Test fun encodeRejectsOutOfRange() {
        assertThrows(IllegalArgumentException::class.java) { Cbor.encode(u(-1)) }
        assertThrows(IllegalArgumentException::class.java) { Cbor.encode(u(Cbor.MAX_SAFE_INT + 1)) }
    }

    @Test fun strictDecodeRejections() {
        val bad = listOf(
            "", // empty
            "1800", "1817", "190000", "1900ff", "1a00000000", "1a0000ffff", "1b00000000ffffffff", // non-shortest
            "5800", "580100", "590001" + "00", "9800", "990000", // non-shortest lengths
            "1b0020000000000000", "1bffffffffffffffff", // above 2^53-1
            "5b0020000000000000", "9b0020000000000000", // lengths above 2^53-1
            "9f01ff", "5f4101ff", "1f", // indefinite
            "1c", "1d", "1e", "5c", "9c", // reserved
            "20", "3817", "6161", "a0", "c001", "f4", "f93c00", "fb3ff0000000000000", // other majors
            "0000", "810100", // trailing
            "18", "19ff", "4201", "82010282", "5a00010000", "83", // truncated
            "81".repeat(Cbor.MAX_DEPTH + 1) + "00", // nesting too deep
        )
        for (h in bad) assertThrows(h, QrFormatException::class.java) { Cbor.decode(unhex(h)) }
    }

    @Test fun maxDepthAccepted() {
        val nested = "81".repeat(Cbor.MAX_DEPTH) + "00"
        var item: CborItem = u(0)
        repeat(Cbor.MAX_DEPTH) { item = CborItem.Array(listOf(item)) }
        assertEquals(item, Cbor.decode(unhex(nested)))
    }

    /** Regression: the encoder must accept exactly what the decoder (and Deno cborEncode) accept. */
    @Test fun encoderEnforcesMaxDepthLikeDecoder() {
        var item: CborItem = u(0)
        repeat(Cbor.MAX_DEPTH) { item = CborItem.Array(listOf(item)) }
        assertEquals("81".repeat(Cbor.MAX_DEPTH) + "00", hex(Cbor.encode(item)))
        val tooDeep = CborItem.Array(listOf(item))
        val e = assertThrows(IllegalArgumentException::class.java) { Cbor.encode(tooDeep) }
        assertEquals("cbor: nesting too deep", e.message)
        // Same limit when the deep branch is not the first element.
        val sibling = CborItem.Array(listOf(u(1), CborItem.Bytes(ByteArray(2)), item))
        assertThrows(IllegalArgumentException::class.java) { Cbor.encode(sibling) }
    }

    private fun randomUint(rnd: Random): Long = when (rnd.nextInt(6)) {
        0 -> rnd.nextInt(24).toLong()
        1 -> rnd.nextInt(256).toLong()
        2 -> rnd.nextInt(65536).toLong()
        3 -> rnd.nextLong() and 0xffff_ffffL
        4 -> listOf(23L, 24L, 255L, 256L, 65535L, 65536L, 4294967295L, 4294967296L, Cbor.MAX_SAFE_INT)[rnd.nextInt(9)]
        else -> rnd.nextLong() and Cbor.MAX_SAFE_INT
    }

    private fun randomItem(rnd: Random, depth: Int): CborItem = when (if (depth >= 3) rnd.nextInt(2) else rnd.nextInt(3)) {
        0 -> u(randomUint(rnd))
        1 -> CborItem.Bytes(ByteArray(rnd.nextInt(80)).also(rnd::nextBytes))
        else -> CborItem.Array(List(rnd.nextInt(6)) { randomItem(rnd, depth + 1) })
    }

    @Test fun randomRoundTrips() {
        val rnd = Random(2053)
        repeat(3000) {
            val item = randomItem(rnd, 0)
            val enc = Cbor.encode(item)
            assertEquals(item, Cbor.decode(enc))
        }
    }

    @Test fun randomMutationsEitherRejectOrReencodeIdentically() {
        val rnd = Random(77)
        repeat(3000) {
            val enc = Cbor.encode(randomItem(rnd, 0)).let { e ->
                if (e.isEmpty()) e else e.copyOf().also { it[rnd.nextInt(it.size)] = rnd.nextInt(256).toByte() }
            }
            try {
                val decoded = Cbor.decode(enc)
                // Strict decoding means any accepted input is the canonical encoding of its value.
                assertEquals(hex(enc), hex(Cbor.encode(decoded)))
            } catch (_: QrFormatException) {
            }
        }
    }
}
