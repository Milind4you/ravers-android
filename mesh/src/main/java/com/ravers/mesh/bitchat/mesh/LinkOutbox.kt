package com.ravers.mesh.bitchat.mesh

import com.ravers.mesh.bitchat.protocol.BitchatPacket
import com.ravers.mesh.bitchat.protocol.MessageType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * RAVERS addition: packets waiting for one phone. Each packet is split to what that link takes, and the next
 * piece is only handed over when the radio has room, so a long message or a full 12 hour store is never cut short.
 */
internal class LinkOutbox(
    private val scope: CoroutineScope,
    /** The most bytes one write takes on this link, or null while it is not known yet. */
    private val limit: () -> Int?,
    private val split: (BitchatPacket, Int) -> List<ByteArray>,
    /** False when the radio is full; the same piece is offered again a moment later. */
    private val offer: (ByteArray) -> Boolean,
    private val alive: () -> Boolean,
    private val retryMs: Long = 10L,
    private val limitWaitMs: Long = 5_000L,
) {
    /** Group messages go before pieces of photos and voice notes, and before Nearby Partner (which needs its own order kept). */
    private val waiting = ArrayDeque<BitchatPacket>()
    private val waitingMedia = ArrayDeque<BitchatPacket>()
    private var waitingBytes = 0
    private var working = false

    /** False when too much is already waiting for this phone. */
    fun add(packet: BitchatPacket): Boolean {
        synchronized(this) {
            if (waitingBytes + packet.payload.size > MAX_WAITING_BYTES) return false
            (if (packet.type == MessageType.MEDIA_CHUNK.value || packet.type == MessageType.NEARBY.value) waitingMedia else waiting).addLast(packet)
            waitingBytes += packet.payload.size
            if (working) return true
            working = true
        }
        scope.launch { drain() }
        return true
    }

    private suspend fun drain() {
        while (true) {
            val packet = synchronized(this) {
                val next = if (alive()) waiting.removeFirstOrNull() ?: waitingMedia.removeFirstOrNull() else null
                if (next == null) { waiting.clear(); waitingMedia.clear(); waitingBytes = 0; working = false } else waitingBytes -= next.payload.size
                next
            } ?: return
            for (frame in split(packet, knownLimit())) {
                while (!offer(frame)) {
                    if (!alive()) break
                    delay(retryMs)
                }
                if (!alive()) break
            }
        }
    }

    private suspend fun knownLimit(): Int {
        var waited = 0L
        while (waited < limitWaitMs && alive()) {
            limit()?.let { return it.coerceAtMost(MAX_FRAME_BYTES) }
            delay(retryMs)
            waited += retryMs
        }
        return limit()?.coerceAtMost(MAX_FRAME_BYTES) ?: MAX_FRAME_BYTES
    }

    companion object {
        const val MAX_FRAME_BYTES = 512
        /** Same as the iPhone's queue for one link. */
        const val MAX_WAITING_BYTES = 2_000_000
    }
}
