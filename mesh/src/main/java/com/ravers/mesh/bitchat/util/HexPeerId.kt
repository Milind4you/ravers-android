package com.ravers.mesh.bitchat.util

/** Value of one hex digit, or -1. Replaces BitChat's core:domain helper of the same name. */
fun hexNibbleOrNegative(c: Char): Int = when (c) {
    in '0'..'9' -> c.code - '0'.code
    in 'a'..'f' -> c.code - 'a'.code + 10
    in 'A'..'F' -> c.code - 'A'.code + 10
    else -> -1
}

/** A hex peer id as the 8 bytes sent on the wire: zero padded on the right, extra digits ignored. */
fun hexPeerIdToByteArray(hexString: String): ByteArray {
    val out = ByteArray(8)
    var i = 0
    while (i < 8 && 2 * i + 1 < hexString.length) {
        val hi = hexNibbleOrNegative(hexString[2 * i])
        val lo = hexNibbleOrNegative(hexString[2 * i + 1])
        if (hi >= 0 && lo >= 0) out[i] = ((hi shl 4) or lo).toByte()
        i++
    }
    return out
}
