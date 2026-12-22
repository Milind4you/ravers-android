package com.ravers.mesh

import com.ravers.mesh.bitchat.mesh.FragmentManager
import com.ravers.mesh.bitchat.noise.NoisePeerIdentity
import com.ravers.mesh.bitchat.noise.NoiseSession
import com.ravers.mesh.bitchat.noise.southernstorm.protocol.Noise
import com.ravers.mesh.bitchat.protocol.BinaryProtocol
import com.ravers.mesh.bitchat.protocol.BitchatPacket
import com.ravers.mesh.bitchat.protocol.MessageType
import com.ravers.mesh.bitchat.protocol.SpecialRecipients
import com.ravers.mesh.bitchat.util.AppConstants
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Vendored BitChat framing, fragmentation and Noise XX, as RAVERS uses them. */
class MeshFramingTest {
    private val now = 1_800_000_000_000L
    private val sender = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)

    private fun groupPacket(payload: ByteArray, ttl: Int = 7) = BitchatPacket(
        version = 1u, type = MessageType.GROUP_MESSAGE.value, senderID = sender,
        recipientID = SpecialRecipients.BROADCAST, timestamp = now.toULong(), payload = payload,
        signature = null, ttl = ttl.toUByte(),
    )

    private fun envelope(body: String) = OfflineGroupProtocol.seal(
        UUID.randomUUID(), 1, ByteArray(32), UUID.randomUUID(), UUID.randomUUID(), now, body, ByteArray(32) { 3 },
    )

    @Test fun ravesUseTheirOwnBleServiceUuid() {
        assertEquals("54706f32-30df-476b-8766-b86b061ff57b", AppConstants.Mesh.Gatt.SERVICE_UUID.toString())
        assertEquals("86abea39-66c7-4391-afeb-ab3458fd878f", AppConstants.Mesh.Gatt.CHARACTERISTIC_UUID.toString())
        assertEquals(7, AppConstants.MESSAGE_TTL_HOPS.toInt())
        assertEquals(0x25, MessageType.GROUP_MESSAGE.value.toInt())
    }

    @Test fun headerLayoutMatchesTheProtocolDoc() {
        val bytes = BinaryProtocol.encode(groupPacket(byteArrayOf(9, 9, 9)), padding = false)!!
        assertEquals(1, bytes[0].toInt())                 // version
        assertEquals(0x25, bytes[1].toInt())              // type
        assertEquals(7, bytes[2].toInt())                 // ttl
        assertEquals(now, java.nio.ByteBuffer.wrap(bytes, 3, 8).long) // timestamp, big-endian ms
        assertEquals(0x01, bytes[11].toInt())             // flags: hasRecipient only
        assertEquals(3, ((bytes[12].toInt() and 0xff) shl 8) or (bytes[13].toInt() and 0xff))
        assertArrayEquals(sender, bytes.copyOfRange(14, 22))
        assertArrayEquals(SpecialRecipients.BROADCAST, bytes.copyOfRange(22, 30))
        assertArrayEquals(byteArrayOf(9, 9, 9), bytes.copyOfRange(30, 33))
        assertEquals(33, bytes.size)
    }

    @Test fun packetRoundTripsWithPaddingAndCompression() {
        val env = envelope("x".repeat(1500)) // compressible, so the compressed flag is used
        val bytes = BinaryProtocol.encode(groupPacket(env), padding = true)!!
        val back = BinaryProtocol.decode(bytes)!!
        assertEquals(MessageType.GROUP_MESSAGE.value, back.type)
        assertEquals(7, back.ttl.toInt())
        assertEquals(now, back.timestamp.toLong())
        assertArrayEquals(sender, back.senderID)
        assertArrayEquals(env, back.payload)
    }

    @Test fun garbageDoesNotDecode() {
        assertNull(BinaryProtocol.decode(byteArrayOf(1, 0x25, 7)))
        assertNull(BinaryProtocol.decode(ByteArray(40) { 0x7f }))
    }

    @Test fun largeGroupMessageFragmentsAndReassembles() {
        val fm = FragmentManager()
        try {
            val env = envelope(String(CharArray(4000) { 'a' + (it * 7919 % 26) })) // poorly compressible
            val original = groupPacket(env)
            val frags = fm.createFragments(original)
            assertTrue("expected several fragments, got ${frags.size}", frags.size > 1)
            frags.forEach {
                assertEquals(MessageType.FRAGMENT.value, it.type)
                assertTrue(BinaryProtocol.encode(it, padding = false)!!.size <= 512 + 64)
            }
            var rebuilt: BitchatPacket? = null
            // Arrival order on a mesh is not guaranteed.
            for (f in frags.reversed()) {
                val decoded = BinaryProtocol.decode(BinaryProtocol.encode(f, padding = true)!!)!!
                fm.handleFragment(decoded)?.let { rebuilt = it }
            }
            assertNotNull(rebuilt)
            assertEquals(MessageType.GROUP_MESSAGE.value, rebuilt!!.type)
            assertArrayEquals(env, rebuilt!!.payload)
            // Without its hops a long message would stop at the first phone.
            assertEquals(7, rebuilt!!.ttl.toInt())
        } finally { fm.shutdown() }
    }

    @Test fun smallPacketIsNotFragmented() {
        val fm = FragmentManager()
        try {
            val frags = fm.createFragments(groupPacket(byteArrayOf(1, 2, 3)))
            assertEquals(1, frags.size)
            assertEquals(MessageType.GROUP_MESSAGE.value, frags[0].type)
        } finally { fm.shutdown() }
    }

    @Test fun noiseXxHandshakeThenEncryptedTransport() {
        fun keyPair(): Pair<ByteArray, ByteArray> {
            val dh = Noise.createDH("25519"); dh.generateKeyPair()
            val priv = ByteArray(32).also { dh.getPrivateKey(it, 0) }
            val pub = ByteArray(32).also { dh.getPublicKey(it, 0) }
            return priv to pub
        }
        val (aPriv, aPub) = keyPair()
        val (bPriv, bPub) = keyPair()
        var clock = 0L
        val alice = NoiseSession(NoisePeerIdentity.derivePeerID(bPub)!!, true, aPriv, aPub) { clock }
        val bob = NoiseSession(NoisePeerIdentity.derivePeerID(aPub)!!, false, bPriv, bPub) { clock }

        val m1 = alice.startHandshake()
        assertEquals(32, m1.size) // XX message 1: e
        val m2 = bob.processHandshakeMessage(m1)!!
        val m3 = alice.processHandshakeMessage(m2)!!
        assertNull(bob.processHandshakeMessage(m3))
        assertTrue(alice.isEstablished()); assertTrue(bob.isEstablished())
        assertArrayEquals(bPub, alice.getRemoteStaticPublicKey())
        assertArrayEquals(aPub, bob.getRemoteStaticPublicKey())

        val ct = alice.encrypt("hello from the dance floor".toByteArray())
        assertEquals("hello from the dance floor", String(bob.decrypt(ct)))
        val tampered = ct.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        val failed = runCatching { alice.encrypt("x".toByteArray()).let { bob.decrypt(tampered) } }.isFailure
        assertTrue(failed)
    }
}
