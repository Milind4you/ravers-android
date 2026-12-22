package com.ravers.mesh

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OfflineGroupProtocolTest {
    private val group = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val sender = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val msgId = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef")
    private val key = ByteArray(32) { it.toByte() }
    private val seed = ByteArray(32) { (it + 100).toByte() }
    private val nonce = ByteArray(12) { (it + 7).toByte() }
    private val now = 1_800_000_000_000L

    private fun seal(body: String = "Meet at the bar", k: ByteArray = key, epoch: Long = 3, s: ByteArray = seed, at: Long = now) =
        OfflineGroupProtocol.seal(group, epoch, k, msgId, sender, at, body, s, nonce)

    // ---- framing ----

    @Test fun envelopeFieldsAreTlvInOrder() {
        val env = seal()
        assertEquals(0x01, env[0].toInt()); assertEquals(0, env[1].toInt()); assertEquals(16, env[2].toInt())
        assertArrayEquals(OfflineGroupProtocol.uuidBytes(group), env.copyOfRange(3, 19))
        assertEquals(0x02, env[19].toInt()); assertEquals(4, env[21].toInt())
        assertArrayEquals(byteArrayOf(0, 0, 0, 3), env.copyOfRange(22, 26))
        assertEquals(0x03, env[26].toInt()); assertEquals(12, env[28].toInt())
        assertArrayEquals(nonce, env.copyOfRange(29, 41))
        assertEquals(0x04, env[41].toInt())
        val ctLen = ((env[42].toInt() and 0xff) shl 8) or (env[43].toInt() and 0xff)
        assertEquals(env.size - 44, ctLen)
        // plaintext = 1+16+16+8+32+2 + body + 64 signature, plus 16 tag
        assertEquals(75 + "Meet at the bar".length + 64 + 16, ctLen)
    }

    @Test fun envelopeRoundTrips() {
        val e = OfflineGroupProtocol.decodeEnvelope(seal())!!
        assertEquals(group, e.groupId); assertEquals(3L, e.epoch); assertArrayEquals(nonce, e.nonce)
    }

    @Test fun envelopeRejectsTruncationDuplicatesAndUnknownFields() {
        val env = seal()
        assertNull(OfflineGroupProtocol.decodeEnvelope(env.copyOf(env.size - 1)))
        assertNull(OfflineGroupProtocol.decodeEnvelope(env + env.copyOfRange(0, 19)))
        assertNull(OfflineGroupProtocol.decodeEnvelope(env + byteArrayOf(0x09, 0, 1, 0)))
        assertNull(OfflineGroupProtocol.decodeEnvelope(env.copyOfRange(19, env.size)))
    }

    @Test fun uuidBytesAreBigEndianRfcOrder() {
        assertArrayEquals(
            byteArrayOf(0x01, 0x23, 0x45, 0x67, 0x89.toByte(), 0xab.toByte(), 0xcd.toByte(), 0xef.toByte(),
                0x01, 0x23, 0x45, 0x67, 0x89.toByte(), 0xab.toByte(), 0xcd.toByte(), 0xef.toByte()),
            OfflineGroupProtocol.uuidBytes(msgId),
        )
    }

    /** Fixed vector copied into docs/offline-groups-protocol.md section 9; iOS must produce the same bytes. */
    @Test fun fixedVectorForIos() {
        assertArrayEquals(hex("0bbc346a57667c380120bd9c7fd7e51d2c5fdfea37cd2f5bf405b2c6bf6f2d78"), Ed25519.publicKey(seed))
        assertArrayEquals(hex(VECTOR_ENVELOPE), seal())
    }

    // ---- encryption ----

    @Test fun decryptsWithRightKey() {
        val m = OfflineGroupProtocol.decrypt(OfflineGroupProtocol.decodeEnvelope(seal("नमस्ते 🎧"))!!, key)!!
        assertEquals("नमस्ते 🎧", m.body); assertEquals(msgId, m.id); assertEquals(sender, m.senderUserId)
        assertEquals(now, m.sentAtMs); assertArrayEquals(Ed25519.publicKey(seed), m.senderPublicKey)
    }

    @Test fun wrongKeyOrTamperedCiphertextFails() {
        val env = OfflineGroupProtocol.decodeEnvelope(seal())!!
        assertNull(OfflineGroupProtocol.decrypt(env, ByteArray(32) { 9 }))
        val ct = env.ciphertext.copyOf().also { it[5] = (it[5].toInt() xor 1).toByte() }
        assertNull(OfflineGroupProtocol.decrypt(OfflineGroupProtocol.Envelope(group, 3, env.nonce, ct), key))
    }

    @Test fun groupAndEpochAreBoundAsAssociatedData() {
        val env = OfflineGroupProtocol.decodeEnvelope(seal())!!
        assertNull(OfflineGroupProtocol.decrypt(OfflineGroupProtocol.Envelope(group, 4, env.nonce, env.ciphertext), key))
        assertNull(OfflineGroupProtocol.decrypt(OfflineGroupProtocol.Envelope(UUID.randomUUID(), 3, env.nonce, env.ciphertext), key))
    }

    @Test fun randomNonceDiffersEachTime() {
        val a = OfflineGroupProtocol.seal(group, 1, key, msgId, sender, now, "x", seed)
        val b = OfflineGroupProtocol.seal(group, 1, key, msgId, sender, now, "x", seed)
        assertTrue(!a.contentEquals(b))
    }

    // ---- signatures ----

    @Test fun ed25519MatchesRfc8032TestVector1() {
        val sk = hex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
        assertArrayEquals(hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"), Ed25519.publicKey(sk))
        val sig = Ed25519.sign(sk, ByteArray(0))
        assertArrayEquals(
            hex("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"),
            sig,
        )
        assertTrue(Ed25519.verify(Ed25519.publicKey(sk), ByteArray(0), sig))
    }

    @Test fun signatureVerifiesAndBindsGroupAndEpoch() {
        val m = OfflineGroupProtocol.decrypt(OfflineGroupProtocol.decodeEnvelope(seal())!!, key)!!
        assertTrue(OfflineGroupProtocol.verifySignature(group, 3, m))
        assertTrue(!OfflineGroupProtocol.verifySignature(group, 2, m))
        assertTrue(!OfflineGroupProtocol.verifySignature(UUID.randomUUID(), 3, m))
    }

    @Test fun forgedBodyFailsSignature() {
        // A key holder re-encrypts someone else's signed message with a changed body: decrypt works, signature fails.
        val m = OfflineGroupProtocol.decrypt(OfflineGroupProtocol.decodeEnvelope(seal())!!, key)!!
        val forged = OfflineGroupProtocol.Message(m.id, m.senderUserId, m.sentAtMs, m.senderPublicKey, "Meet outside", m.signature)
        assertTrue(!OfflineGroupProtocol.verifySignature(group, 3, forged))
    }

    // ---- acceptance rules ----

    private fun receiver(members: Map<UUID, List<ByteArray>> = mapOf(sender to listOf(Ed25519.publicKey(seed)))) =
        OfflineGroupReceiver { id -> if (id == group) GroupKeys(group, mapOf(3L to key, 2L to ByteArray(32)), members) else null }

    @Test fun acceptsValidMessageOnceThenFlagsDuplicate() {
        val r = receiver()
        val v = r.accept(seal(), now, 7, now)
        assertTrue(v is Verdict.Accepted)
        assertEquals("Meet at the bar", (v as Verdict.Accepted).value.message.body)
        assertEquals(Verdict.Rejected(Verdict.Reason.DUPLICATE), r.accept(seal(), now, 6, now))
    }

    @Test fun rejectionReasons() {
        val r = receiver()
        assertEquals(Verdict.Reason.BAD_TTL, (r.accept(seal(), now, 8, now) as Verdict.Rejected).reason)
        assertEquals(Verdict.Reason.BAD_ENVELOPE, (r.accept(byteArrayOf(1, 2), now, 7, now) as Verdict.Rejected).reason)
        val otherGroup = OfflineGroupProtocol.seal(UUID.randomUUID(), 3, key, msgId, sender, now, "x", seed)
        assertEquals(Verdict.Reason.UNKNOWN_GROUP, (r.accept(otherGroup, now, 7, now) as Verdict.Rejected).reason)
        assertEquals(Verdict.Reason.UNKNOWN_EPOCH, (r.accept(seal(epoch = 9), now, 7, now) as Verdict.Rejected).reason)
        assertEquals(Verdict.Reason.DECRYPT_FAILED, (r.accept(seal(epoch = 2), now, 7, now) as Verdict.Rejected).reason)
        assertEquals(Verdict.Reason.TOO_OLD, (r.accept(seal(at = now - 13 * 3_600_000L), now, 7, now) as Verdict.Rejected).reason)
        assertEquals(Verdict.Reason.IN_FUTURE, (r.accept(seal(at = now + 600_000L), now, 7, now) as Verdict.Rejected).reason)
        assertEquals(Verdict.Reason.TOO_OLD, (r.accept(seal(), now - 13 * 3_600_000L, 7, now) as Verdict.Rejected).reason)
    }

    @Test fun nonMemberAndWrongAccountKeyAreRejected() {
        assertEquals(Verdict.Reason.NOT_A_MEMBER, (receiver(emptyMap()).accept(seal(), now, 7, now) as Verdict.Rejected).reason)
        val other = Ed25519.publicKey(ByteArray(32) { 1 })
        assertEquals(Verdict.Reason.KEY_MISMATCH, (receiver(mapOf(sender to listOf(other))).accept(seal(), now, 7, now) as Verdict.Rejected).reason)
        // A member on two phones: either key is good.
        assertTrue(receiver(mapOf(sender to listOf(other, Ed25519.publicKey(seed)))).accept(seal(), now, 7, now) is Verdict.Accepted)
    }

    // ---- store and forward ----

    @Test fun packetStoreSuppressesDuplicatesAndExpiresAfter12Hours() {
        val s = MeshPacketStore()
        val id = MeshPacketStore.packetId(0x25, ByteArray(8) { 1 }, now, byteArrayOf(1, 2, 3))
        assertEquals(32, id.length)
        assertTrue(s.firstSighting(id, now, now))
        assertTrue(!s.firstSighting(id, now, now + 1000))
        s.keep(MeshPacketStore.Stored(id, now, ByteArray(8), byteArrayOf(1), 6), now)
        assertEquals(1, s.forwardable(now + 11 * 3_600_000L).size)
        assertEquals(0, s.forwardable(now + 12 * 3_600_000L + 1).size)
    }

    @Test fun packetIdIgnoresTtlButCoversPayload() {
        val a = MeshPacketStore.packetId(0x25, ByteArray(8), now, byteArrayOf(1))
        assertEquals(a, MeshPacketStore.packetId(0x25, ByteArray(8), now, byteArrayOf(1)))
        assertTrue(a != MeshPacketStore.packetId(0x25, ByteArray(8), now, byteArrayOf(2)))
        assertTrue(a != MeshPacketStore.packetId(0x25, ByteArray(8), now + 1, byteArrayOf(1)))
    }

    private companion object {
        const val VECTOR_ENVELOPE =
            "010010111111112222333344445555555555550200040000000303000c0708090a0b0c0d0e0f1011120400aa516208d94fdbba" +
            "5ded2ae33ad301e8feeef52d367c62dd2e8137d02605a2dbd8b14d134274a2d9e608ae875106bde5e59f65d0ece5b43dcc45c7" +
            "19483e2b9993da67986c77c3792e04229bccbc6f1943f1ceb306bf3c78e98fd0674dfe0690a1e6b7f185e353afccfbf65c2e70" +
            "fcf16b096158b9a8ca81e8a211c90deffc7cfbc5405a30443548cceb33aec3ffcfe40bd19a66e1ec872e21abe167d0b4062841" +
            "a02ab4357f7982bf500b"
    }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}
