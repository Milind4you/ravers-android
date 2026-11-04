package com.ravers.app.core.wallet

/**
 * Base45 (RFC 9285). Pure JVM.
 *
 * Every 2 bytes become 3 characters, and a trailing single byte becomes 2 characters.
 * [decode] is strict: it rejects characters outside the 45-character alphabet (including
 * lowercase letters), a length where `length % 3 == 1`, a 3-character group whose value
 * exceeds 65535 and a trailing 2-character group whose value exceeds 255.
 */
object Base45 {
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

    private val DECODE: IntArray = IntArray(128) { -1 }.also { table ->
        ALPHABET.forEachIndexed { index, c -> table[c.code] = index }
    }

    fun encode(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size / 2 * 3 + 2)
        var i = 0
        while (i + 1 < bytes.size) {
            val n = ((bytes[i].toInt() and 0xff) shl 8) or (bytes[i + 1].toInt() and 0xff)
            sb.append(ALPHABET[n % 45])
            sb.append(ALPHABET[n / 45 % 45])
            sb.append(ALPHABET[n / 2025])
            i += 2
        }
        if (i < bytes.size) {
            val n = bytes[i].toInt() and 0xff
            sb.append(ALPHABET[n % 45])
            sb.append(ALPHABET[n / 45])
        }
        return sb.toString()
    }

    /** @throws QrFormatException on any malformed input. */
    fun decode(text: String): ByteArray {
        val len = text.length
        if (len % 3 == 1) throw QrFormatException("base45: invalid length")
        val out = ByteArray(len / 3 * 2 + if (len % 3 == 2) 1 else 0)
        var o = 0
        var i = 0
        while (i + 2 < len) {
            val n = value(text[i]) + value(text[i + 1]) * 45 + value(text[i + 2]) * 2025
            if (n > 0xffff) throw QrFormatException("base45: group value out of range")
            out[o++] = (n ushr 8).toByte()
            out[o++] = n.toByte()
            i += 3
        }
        if (i < len) {
            val n = value(text[i]) + value(text[i + 1]) * 45
            if (n > 0xff) throw QrFormatException("base45: group value out of range")
            out[o] = n.toByte()
        }
        return out
    }

    private fun value(c: Char): Int {
        val code = c.code
        val v = if (code < 128) DECODE[code] else -1
        if (v < 0) throw QrFormatException("base45: invalid character")
        return v
    }
}
