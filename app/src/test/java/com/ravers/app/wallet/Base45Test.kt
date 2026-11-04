package com.ravers.app.wallet

import com.ravers.app.core.wallet.Base45
import com.ravers.app.core.wallet.QrFormatException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Random

class Base45Test {
    @Test fun rfc9285Examples() {
        assertEquals("BB8", Base45.encode("AB".toByteArray()))
        assertEquals("%69 VD92EX0", Base45.encode("Hello!!".toByteArray()))
        assertEquals("UJCLQE7W581", Base45.encode("base-45".toByteArray()))
        assertEquals("ietf!", String(Base45.decode("QED8WEX0")))
        assertArrayEquals("AB".toByteArray(), Base45.decode("BB8"))
        assertArrayEquals("Hello!!".toByteArray(), Base45.decode("%69 VD92EX0"))
        assertArrayEquals("base-45".toByteArray(), Base45.decode("UJCLQE7W581"))
    }

    @Test fun edges() {
        assertEquals("", Base45.encode(ByteArray(0)))
        assertArrayEquals(ByteArray(0), Base45.decode(""))
        assertEquals("00", Base45.encode(byteArrayOf(0)))
        assertEquals("U5", Base45.encode(byteArrayOf(0xff.toByte()))) // 255 = 30 + 5*45
        assertEquals("FGW", Base45.encode(byteArrayOf(0xff.toByte(), 0xff.toByte()))) // 65535
        assertArrayEquals(byteArrayOf(0xff.toByte(), 0xff.toByte()), Base45.decode("FGW"))
        assertArrayEquals(byteArrayOf(0xff.toByte()), Base45.decode("U5"))
    }

    @Test fun rejectsMalformed() {
        val bad = listOf(
            "0", // len % 3 == 1
            "0000", // len % 3 == 1
            "GGW", // 65536
            ":::", // 44 + 44*45 + 44*2025 > 65535
            "V5", // 31 + 5*45 = 256
            "::", // 2024
            "bb8", // lowercase
            "BB#",
            "BBé",
            "BB\n",
        )
        for (s in bad) assertThrows(s, QrFormatException::class.java) { Base45.decode(s) }
    }

    @Test fun randomRoundTrips() {
        val rnd = Random(45)
        repeat(3000) {
            val b = ByteArray(rnd.nextInt(300)).also(rnd::nextBytes)
            val s = Base45.encode(b)
            assertEquals(b.size / 2 * 3 + b.size % 2 * 2, s.length)
            assertArrayEquals(b, Base45.decode(s))
        }
    }

    @Test fun randomStringsNeverCrashUnexpectedly() {
        val alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:a#"
        val rnd = Random(4545)
        repeat(3000) {
            val s = String(CharArray(rnd.nextInt(20)) { alphabet[rnd.nextInt(alphabet.length)] })
            try {
                val b = Base45.decode(s)
                assertEquals(s, Base45.encode(b)) // a successful decode is canonical
            } catch (_: QrFormatException) {
            }
        }
    }
}
