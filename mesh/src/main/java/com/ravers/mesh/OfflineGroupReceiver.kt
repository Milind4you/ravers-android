package com.ravers.mesh

import java.security.MessageDigest
import java.util.UUID

/** What one phone knows about one friends group, fetched online through `community_group_key`. */
class GroupKeys(
    val groupId: UUID,
    /** Key bytes by epoch. Keep older epochs for 12 hours after a rotation so late messages still open. */
    val keysByEpoch: Map<Long, ByteArray>,
    /** Ed25519 public keys by member user id, one for each phone the member uses. */
    val memberKeys: Map<UUID, List<ByteArray>>,
    /** Display names by member user id, for showing offline messages. */
    val memberNames: Map<UUID, String> = emptyMap(),
) {
    val currentEpoch: Long? get() = keysByEpoch.keys.maxOrNull()
}

/** Accepted message plus the group context it arrived in. */
class AcceptedGroupMessage(val groupId: UUID, val epoch: Long, val message: OfflineGroupProtocol.Message)

sealed class Verdict {
    class Accepted(val value: AcceptedGroupMessage) : Verdict()
    data class Rejected(val reason: Reason) : Verdict()

    enum class Reason {
        BAD_TTL, BAD_ENVELOPE, UNKNOWN_GROUP, UNKNOWN_EPOCH, DECRYPT_FAILED, NOT_A_MEMBER,
        KEY_MISMATCH, BAD_SIGNATURE, TOO_OLD, IN_FUTURE, DUPLICATE,
    }
}

/**
 * The acceptance rules from docs/offline-groups-protocol.md section 7, in order. A phone shows a message only
 * when this returns [Verdict.Accepted]. Relaying does not depend on this (see [MeshPacketStore]).
 */
class OfflineGroupReceiver(private val keys: (UUID) -> GroupKeys?) {
    private val seenMessageIds = LinkedHashMap<UUID, Long>()

    @Synchronized
    fun accept(payload: ByteArray, packetTimestampMs: Long, ttl: Int, nowMs: Long): Verdict {
        if (ttl < 0 || ttl > OfflineGroupProtocol.MAX_TTL) return reject(Verdict.Reason.BAD_TTL)
        val env = OfflineGroupProtocol.decodeEnvelope(payload) ?: return reject(Verdict.Reason.BAD_ENVELOPE)
        val group = keys(env.groupId) ?: return reject(Verdict.Reason.UNKNOWN_GROUP)
        val key = group.keysByEpoch[env.epoch] ?: return reject(Verdict.Reason.UNKNOWN_EPOCH)
        val m = OfflineGroupProtocol.decrypt(env, key) ?: return reject(Verdict.Reason.DECRYPT_FAILED)
        val registered = group.memberKeys[m.senderUserId].orEmpty()
        if (registered.isEmpty()) return reject(Verdict.Reason.NOT_A_MEMBER)
        if (registered.none { MessageDigest.isEqual(it, m.senderPublicKey) }) return reject(Verdict.Reason.KEY_MISMATCH)
        if (!OfflineGroupProtocol.verifySignature(env.groupId, env.epoch, m)) return reject(Verdict.Reason.BAD_SIGNATURE)
        for (t in longArrayOf(m.sentAtMs, packetTimestampMs)) {
            if (t > nowMs + OfflineGroupProtocol.MAX_FUTURE_SKEW_MS) return reject(Verdict.Reason.IN_FUTURE)
            if (t < nowMs - OfflineGroupProtocol.MAX_AGE_MS) return reject(Verdict.Reason.TOO_OLD)
        }
        pruneSeen(nowMs)
        if (seenMessageIds.containsKey(m.id)) return reject(Verdict.Reason.DUPLICATE)
        seenMessageIds[m.id] = nowMs
        return Verdict.Accepted(AcceptedGroupMessage(env.groupId, env.epoch, m))
    }

    /** Marks a message id as already shown (for example our own sent messages, or ones loaded from disk). */
    @Synchronized
    fun markSeen(id: UUID, nowMs: Long) { seenMessageIds[id] = nowMs }

    private fun pruneSeen(nowMs: Long) {
        val it = seenMessageIds.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.value < nowMs - OfflineGroupProtocol.MAX_AGE_MS - OfflineGroupProtocol.MAX_FUTURE_SKEW_MS) it.remove() else break
        }
    }

    private fun reject(r: Verdict.Reason) = Verdict.Rejected(r)
}

/**
 * Duplicate suppression and store and forward for group packets, by packet id (section 6 of the protocol doc).
 * Packets are kept for 12 hours from their own timestamp and handed again to every newly connected phone.
 */
class MeshPacketStore(private val maxPackets: Int = 1000) {
    class Stored(val id: String, val timestampMs: Long, val senderId: ByteArray, val payload: ByteArray, val ttl: Int)

    private val seen = LinkedHashMap<String, Long>()
    private val stored = LinkedHashMap<String, Stored>()

    /** True the first time a packet id is offered; false for a duplicate. */
    @Synchronized
    fun firstSighting(id: String, timestampMs: Long, nowMs: Long): Boolean {
        prune(nowMs)
        if (seen.containsKey(id)) return false
        seen[id] = timestampMs
        while (seen.size > maxPackets * 4) seen.remove(seen.keys.first())
        return true
    }

    @Synchronized
    fun keep(s: Stored, nowMs: Long) {
        prune(nowMs)
        if (s.timestampMs < nowMs - OfflineGroupProtocol.MAX_AGE_MS) return
        stored[s.id] = s
        while (stored.size > maxPackets) stored.remove(stored.keys.first())
    }

    @Synchronized
    fun forwardable(nowMs: Long): List<Stored> { prune(nowMs); return stored.values.toList() }

    private fun prune(nowMs: Long) {
        val oldest = nowMs - OfflineGroupProtocol.MAX_AGE_MS
        stored.values.removeAll { it.timestampMs < oldest }
        seen.values.removeAll { it < oldest - OfflineGroupProtocol.MAX_FUTURE_SKEW_MS }
    }

    companion object {
        /**
         * Packet id: lower-case hex of the first 16 bytes of
         * SHA-256(type (1 byte) || senderID (8) || timestamp (8, big-endian) || payload). TTL is left out so every
         * relayed copy of a packet has the same id.
         */
        fun packetId(type: Int, senderId: ByteArray, timestampMs: Long, payload: ByteArray): String {
            val d = MessageDigest.getInstance("SHA-256")
            d.update(type.toByte())
            d.update(senderId.copyOf(8))
            d.update(java.nio.ByteBuffer.allocate(8).putLong(timestampMs).array())
            d.update(payload)
            return d.digest().copyOf(16).joinToString("") { "%02x".format(it) }
        }
    }
}
