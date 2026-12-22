package com.ravers.mesh

import com.ravers.mesh.bitchat.mesh.FragmentManager
import com.ravers.mesh.bitchat.protocol.BitchatPacket
import com.ravers.mesh.bitchat.protocol.MessageType
import com.ravers.mesh.bitchat.protocol.SpecialRecipients

/** The directly connected phones, one link each, named by the radio. */
interface MeshLinks {
    fun current(): Collection<String>
    /** Queues [packet] for one phone, split to whatever that link takes. */
    fun send(packet: BitchatPacket, link: String): Boolean
}

/**
 * The mesh rules with no Android in them, the twin of OfflineMesh.swift: joins fragments, drops duplicates,
 * relays with one hop fewer, and hands stored packets to a phone that has just connected.
 */
class MeshCore(
    private val sender: ByteArray,
    private val links: MeshLinks,
    private val store: MeshPacketStore = MeshPacketStore(),
    private val clock: () -> Long = System::currentTimeMillis,
    /** Pieces of files and requests for them: type, payload, hops left, link. They go to one phone, never to all. */
    private val onMedia: (type: Int, payload: ByteArray, ttl: Int, link: String) -> Unit = { _, _, _, _ -> },
    /** Nearby Partner: from the phone at the other end of this link, never passed on. */
    private val onNearby: (payload: ByteArray, link: String) -> Unit = { _, _ -> },
    private val onIncoming: (payload: ByteArray, timestampMs: Long, ttl: Int) -> Unit,
) {
    private val fragments = FragmentManager()

    /** Sends to every phone in range and keeps the packet for phones that arrive later. */
    fun send(envelope: ByteArray): Boolean {
        val now = clock()
        val id = MeshPacketStore.packetId(OfflineGroupProtocol.PACKET_TYPE, sender, now, envelope)
        val s = MeshPacketStore.Stored(id, now, sender, envelope, OfflineGroupProtocol.MAX_TTL)
        store.firstSighting(id, now, now)
        store.keep(s, now)
        return broadcast(s, except = null)
    }

    /** Store and forward: only the phone that just arrived gets everything still inside the 12 hour window. */
    fun connected(link: String) {
        store.forwardable(clock()).forEach { links.send(packet(it), link) }
    }

    /** [groups] is false while only Nearby Partner uses the radio: group packets are then left alone. */
    fun received(raw: BitchatPacket, link: String?, nearbyLink: String? = null, groups: Boolean = true) {
        val packet = if (raw.type == MessageType.FRAGMENT.value) fragments.handleFragment(raw) ?: return else raw
        if (packet.type == MessageType.NEARBY.value) {
            if (nearbyLink != null && packet.ttl.toInt() <= 1) onNearby(packet.payload, nearbyLink)
            return
        }
        if (!groups) return
        val media = packet.type == MessageType.MEDIA_CHUNK.value || packet.type == MessageType.MEDIA_WANT.value
        if (packet.type != MessageType.GROUP_MESSAGE.value && !media) return // RAVERS carries nothing else.
        val now = clock()
        val ts = packet.timestamp.toLong()
        if (ts < now - OfflineGroupProtocol.MAX_AGE_MS || ts > now + OfflineGroupProtocol.MAX_FUTURE_SKEW_MS) return
        val ttl = packet.ttl.toInt()
        if (ttl > OfflineGroupProtocol.MAX_TTL) return
        if (media) { if (link != null) onMedia(packet.type.toInt(), packet.payload, ttl, link); return }
        val id = MeshPacketStore.packetId(OfflineGroupProtocol.PACKET_TYPE, packet.senderID, ts, packet.payload)
        if (!store.firstSighting(id, ts, now)) return
        if (OfflineGroupProtocol.decodeEnvelope(packet.payload) == null) return
        onIncoming(packet.payload, ts, ttl)
        // A packet that arrived with one hop or none left stops here.
        if (ttl < 2) return
        val next = MeshPacketStore.Stored(id, ts, packet.senderID, packet.payload, ttl - 1)
        store.keep(next, now)
        broadcast(next, except = link)
    }

    /** One packet for one phone. It isn't kept or passed on. */
    fun sendTo(link: String, type: Int, ttl: Int, payload: ByteArray): Boolean = links.send(packet(type, ttl, payload), link)

    internal fun packet(type: Int, ttl: Int, payload: ByteArray) = BitchatPacket(
        version = 1u, type = type.toUByte(), senderID = sender, recipientID = SpecialRecipients.BROADCAST,
        timestamp = clock().toULong(), payload = payload, signature = null, ttl = ttl.toUByte(),
    )

    private fun broadcast(s: MeshPacketStore.Stored, except: String?): Boolean {
        val p = packet(s)
        var sent = false
        for (l in links.current()) if (l != except && links.send(p, l)) sent = true
        return sent
    }

    private fun packet(s: MeshPacketStore.Stored) = BitchatPacket(
        version = 1u,
        type = MessageType.GROUP_MESSAGE.value,
        senderID = s.senderId,
        recipientID = SpecialRecipients.BROADCAST,
        timestamp = s.timestampMs.toULong(),
        payload = s.payload,
        signature = null,
        ttl = s.ttl.toUByte(),
    )
}
