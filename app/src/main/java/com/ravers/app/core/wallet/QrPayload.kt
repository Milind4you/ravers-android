package com.ravers.app.core.wallet

import java.nio.ByteBuffer
import java.util.UUID

/**
 * QR payload v1 (CONTRACT section 1).
 *
 * ```
 * qr     = "RVR1:" + Base45(CBOR([v, eid, wid, kid, ctr, amt, ts, sig]))
 * signed = CBOR([v, eid, wid, kid, ctr, amt, ts])
 * ```
 * All integer fields are in 0..2^53-1 and amt >= 1 (enforced at construction). `v` is only
 * required to be 1 when parsing; it stays a field so later versions can share the type.
 *
 * Signature malleability: ECDSA (r, s) and (r, n - s) both verify, and low-S is not required, so
 * anyone who has seen a QR can produce a different QR string for the same payload. Never use the
 * QR string, the sig bytes or a hash of them as a dedupe, cache or idempotency key. That includes
 * the till's offline and recent-scan caches. Key on (kid, ctr), like payments UNIQUE(kid, ctr).
 */
data class QrPayload(
    val eid: Long,
    val wid: UUID,
    val kid: Long,
    val ctr: Long,
    val amt: Long,
    val ts: Long,
    val v: Long = 1,
) {
    init {
        for (x in longArrayOf(v, eid, kid, ctr, amt, ts)) {
            require(x in 0..Cbor.MAX_SAFE_INT) { "qr: field out of range" }
        }
        require(amt >= 1) { "qr: amt must be >= 1" }
    }

    /** The exact bytes that are signed: CBOR array(7). */
    fun signedBytes(): ByteArray = Cbor.encode(CborItem.Array(signedItems()))

    /** @throws IllegalArgumentException unless [sigRaw] is a 64-byte raw r||s signature. */
    fun toQr(sigRaw: ByteArray): String {
        require(sigRaw.size == SIG_SIZE) { "qr: signature must be 64 bytes" }
        val full = CborItem.Array(signedItems() + CborItem.Bytes(sigRaw.copyOf()))
        return PREFIX + Base45.encode(Cbor.encode(full))
    }

    private fun signedItems(): List<CborItem> = listOf(
        CborItem.UInt(v),
        CborItem.UInt(eid),
        CborItem.Bytes(uuidToBytes(wid)),
        CborItem.UInt(kid),
        CborItem.UInt(ctr),
        CborItem.UInt(amt),
        CborItem.UInt(ts),
    )

    companion object {
        const val PREFIX = "RVR1:"
        const val VERSION = 1L
        const val WID_SIZE = 16
        const val SIG_SIZE = 64

        /** Longest well-formed v1 QR is 200 characters; anything far beyond that is rejected early. */
        const val MAX_QR_LENGTH = 512

        /**
         * Strictly parses a v1 QR string. Does NOT verify the signature.
         * @throws QrFormatException on any format violation (decline code `BAD_QR`).
         */
        fun parse(qr: String): SignedQr {
            if (qr.length > MAX_QR_LENGTH) throw QrFormatException("qr: too long")
            if (!qr.startsWith(PREFIX)) throw QrFormatException("qr: wrong prefix")
            val root = Cbor.decode(Base45.decode(qr.substring(PREFIX.length)))
            if (root !is CborItem.Array) throw QrFormatException("qr: root is not an array")
            val items = root.items
            if (items.size != 8) throw QrFormatException("qr: wrong array length")
            val v = uint(items[0])
            if (v != VERSION) throw QrFormatException("qr: unsupported version")
            val eid = uint(items[1])
            val wid = bytes(items[2], WID_SIZE)
            val kid = uint(items[3])
            val ctr = uint(items[4])
            val amt = uint(items[5])
            if (amt == 0L) throw QrFormatException("qr: amt must be >= 1")
            val ts = uint(items[6])
            val sig = bytes(items[7], SIG_SIZE)
            val payload = QrPayload(eid = eid, wid = bytesToUuid(wid), kid = kid, ctr = ctr, amt = amt, ts = ts, v = v)
            // Decoding is canonical, so re-encoding reproduces the exact signed bytes from the QR.
            return SignedQr(payload, sig, payload.signedBytes())
        }

        private fun uint(item: CborItem): Long =
            (item as? CborItem.UInt)?.value ?: throw QrFormatException("qr: expected uint")

        private fun bytes(item: CborItem, size: Int): ByteArray {
            val b = (item as? CborItem.Bytes)?.value ?: throw QrFormatException("qr: expected bstr")
            if (b.size != size) throw QrFormatException("qr: wrong bstr length")
            return b
        }

        /** UUID to 16 bytes, big-endian (RFC 4122 order). */
        fun uuidToBytes(uuid: UUID): ByteArray =
            ByteBuffer.allocate(16).putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits).array()

        fun bytesToUuid(bytes: ByteArray): UUID {
            require(bytes.size == 16) { "uuid must be 16 bytes" }
            val buf = ByteBuffer.wrap(bytes)
            return UUID(buf.long, buf.long)
        }
    }
}

/** A parsed QR: the payload, its raw 64-byte r||s signature and the exact signed bytes. */
class SignedQr(val payload: QrPayload, val sig: ByteArray, val signedBytes: ByteArray)
