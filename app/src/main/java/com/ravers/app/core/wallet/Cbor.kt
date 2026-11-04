package com.ravers.app.core.wallet

import java.io.ByteArrayOutputStream

/** Thrown for any malformed QR input (maps to the shared decline code `BAD_QR`). */
class QrFormatException(message: String) : Exception(message)

/** The CBOR subset used by QR payload v1: major types 0 (uint), 2 (bstr) and 4 (array). */
sealed interface CborItem {
    data class UInt(val value: Long) : CborItem

    class Bytes(val value: ByteArray) : CborItem {
        override fun equals(other: Any?): Boolean = other is Bytes && value.contentEquals(other.value)
        override fun hashCode(): Int = value.contentHashCode()
        override fun toString(): String = "Bytes(len=${value.size})"
    }

    data class Array(val items: List<CborItem>) : CborItem
}

/**
 * Minimal canonical CBOR (RFC 8949 core deterministic encoding for the supported subset).
 *
 * [encode] always writes the shortest form. [decode] is strict and throws [QrFormatException] on:
 * non-shortest arguments, indefinite lengths, reserved additional-info values, any other major
 * type, truncated input, trailing bytes, nesting deeper than [MAX_DEPTH], and any uint, length or
 * count above 2^53 - 1 (the JS safe-integer limit).
 */
object Cbor {
    const val MAX_SAFE_INT: Long = 9_007_199_254_740_991L
    const val MAX_DEPTH: Int = 8

    /**
     * @throws IllegalArgumentException when a uint is negative or above [MAX_SAFE_INT], or arrays nest
     * deeper than [MAX_DEPTH] (the same limit [decode] and the Deno `cborEncode` enforce, so both
     * encoders accept exactly the inputs whose output the decoders accept).
     */
    fun encode(item: CborItem): ByteArray {
        val out = ByteArrayOutputStream()
        write(out, item, 0)
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): CborItem {
        val reader = Reader(bytes)
        val item = reader.item(0)
        if (reader.pos != bytes.size) throw QrFormatException("cbor: trailing bytes")
        return item
    }

    private fun write(out: ByteArrayOutputStream, item: CborItem, depth: Int) {
        require(depth <= MAX_DEPTH) { "cbor: nesting too deep" }
        when (item) {
            is CborItem.UInt -> head(out, 0, item.value)
            is CborItem.Bytes -> {
                head(out, 2, item.value.size.toLong())
                out.write(item.value)
            }
            is CborItem.Array -> {
                head(out, 4, item.items.size.toLong())
                item.items.forEach { write(out, it, depth + 1) }
            }
        }
    }

    private fun head(out: ByteArrayOutputStream, major: Int, v: Long) {
        require(v in 0..MAX_SAFE_INT) { "cbor: value out of range" }
        val mt = major shl 5
        when {
            v < 24 -> out.write(mt or v.toInt())
            v <= 0xff -> {
                out.write(mt or 24)
                writeBe(out, v, 1)
            }
            v <= 0xffff -> {
                out.write(mt or 25)
                writeBe(out, v, 2)
            }
            v <= 0xffff_ffffL -> {
                out.write(mt or 26)
                writeBe(out, v, 4)
            }
            else -> {
                out.write(mt or 27)
                writeBe(out, v, 8)
            }
        }
    }

    private fun writeBe(out: ByteArrayOutputStream, v: Long, n: Int) {
        for (shift in (n - 1) downTo 0) out.write(((v ushr (shift * 8)) and 0xff).toInt())
    }

    private class Reader(private val b: ByteArray) {
        var pos = 0

        private fun byte(): Int {
            if (pos >= b.size) throw QrFormatException("cbor: truncated")
            return b[pos++].toInt() and 0xff
        }

        fun item(depth: Int): CborItem {
            if (depth > MAX_DEPTH) throw QrFormatException("cbor: nesting too deep")
            val initial = byte()
            val major = initial ushr 5
            val info = initial and 0x1f
            if (major != 0 && major != 2 && major != 4) throw QrFormatException("cbor: unsupported major type")
            val arg = argument(info)
            return when (major) {
                0 -> CborItem.UInt(arg)
                2 -> {
                    if (arg > b.size - pos) throw QrFormatException("cbor: truncated")
                    val n = arg.toInt()
                    val value = b.copyOfRange(pos, pos + n)
                    pos += n
                    CborItem.Bytes(value)
                }
                else -> {
                    // Every item takes at least one byte, so a count beyond the remaining input is truncated.
                    if (arg > b.size - pos) throw QrFormatException("cbor: truncated")
                    val n = arg.toInt()
                    val items = ArrayList<CborItem>(n)
                    repeat(n) { items.add(item(depth + 1)) }
                    CborItem.Array(items)
                }
            }
        }

        private fun argument(info: Int): Long {
            val (value, min) = when (info) {
                in 0..23 -> return info.toLong()
                24 -> readBe(1) to 24L
                25 -> readBe(2) to 0x100L
                26 -> readBe(4) to 0x1_0000L
                27 -> readBe(8) to 0x1_0000_0000L
                31 -> throw QrFormatException("cbor: indefinite length")
                else -> throw QrFormatException("cbor: reserved additional info")
            }
            if (value < 0 || value > MAX_SAFE_INT) throw QrFormatException("cbor: integer above 2^53-1")
            if (value < min) throw QrFormatException("cbor: non-shortest encoding")
            return value
        }

        private fun readBe(n: Int): Long {
            var v = 0L
            repeat(n) { v = (v shl 8) or byte().toLong() }
            return v
        }
    }
}
