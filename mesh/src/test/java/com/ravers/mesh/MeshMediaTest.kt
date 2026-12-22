package com.ravers.mesh

import com.ravers.mesh.bitchat.mesh.FragmentManager
import com.ravers.mesh.bitchat.protocol.BinaryProtocol
import com.ravers.mesh.bitchat.protocol.BitchatPacket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.ravers.mesh.OfflineGroupProtocol as P
import java.security.MessageDigest
import java.util.UUID
import kotlin.random.Random

/** Photos and voice notes between phones in a room without real Bluetooth. */
class MeshMediaTest {
    private var now = 1_800_000_000_000L
    private val group = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val id = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef")
    private val key = ByteArray(32) { it.toByte() }
    private val photo = Random(7).nextBytes(150 * 1024)
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

    private inner class Room(private val limit: Int = 182) {
        inner class Phone(val name: String, val member: Boolean) {
            val near = sortedSetOf<String>()
            val files = HashMap<UUID, ByteArray>()
            var chunksSent = 0
            /** Return false to lose a packet on its way out. */
            var keeps: (Int) -> Boolean = { true }
            private val splitter = FragmentManager()
            val media: MeshMedia = MeshMedia(
                links = { near.toList() },
                send = { type, ttl, payload, link -> core.sendTo(link, type, ttl, payload) },
                file = { _, id -> files[id] },
                seal = { g, id, i, n, plain -> if (member) P.sealChunk(g, 3, key, id, i, n, plain) else null },
                open = { if (member) P.openChunk(it, key) else null },
                onDone = { _, id, data -> files[id] = data },
                clock = { now },
            )
            val core: MeshCore = MeshCore(ByteArray(8) { name[0].code.toByte() }, object : MeshLinks {
                override fun current() = near
                override fun send(packet: BitchatPacket, link: String): Boolean {
                    if (link !in near) return false
                    if (packet.type.toInt() == P.CHUNK_TYPE) chunksSent++
                    if (!keeps(packet.type.toInt())) return true
                    for (part in splitter.createFragments(packet, 10_000, null, limit)) {
                        val bytes = BinaryProtocol.encode(part, padding = false)!!
                        assertTrue(bytes.size <= limit)
                        phones.getValue(link).core.received(BinaryProtocol.decode(bytes)!!, name)
                    }
                    return true
                }
            }, clock = { now }, onMedia = { type, payload, ttl, link -> media.received(type, payload, ttl, link) }) { _, _, _ -> }
        }

        val phones = HashMap<String, Phone>()
        fun phone(name: String, member: Boolean = true) = Phone(name, member).also { phones[name] = it }
        fun join(a: Phone, b: Phone) { a.near += b.name; b.near += a.name; a.media.connected(); b.media.connected() }
        fun part(a: Phone, b: Phone) { a.near -= b.name; b.near -= a.name; a.media.disconnected(b.name); b.media.disconnected(a.name) }
        fun wait(seconds: Int) = repeat(seconds) { now += 1000; phones.values.forEach { it.media.tick() } }
    }

    private fun Room.Phone.wants(data: ByteArray = photo) = media.want(group, id, sha(data), data.size)

    @Test fun aPhotoCrossesPieceByPiece() {
        val r = Room()
        val a = r.phone("a"); val b = r.phone("b")
        a.files[id] = photo
        b.wants()
        assertEquals(MediaProgress(0, 38), b.media.receiving(id))
        r.join(a, b)
        assertArrayEquals(photo, b.files[id])
        assertNull(b.media.receiving(id))
        assertEquals(MediaProgress(38, 38), a.media.sending(id, photo.size))
        assertEquals("no piece is sent twice", 38, a.chunksSent)
    }

    @Test fun aPhoneOutsideTheGroupPassesPiecesOn() {
        val r = Room()
        val a = r.phone("a"); val b = r.phone("b", member = false); val c = r.phone("c")
        a.files[id] = photo
        r.join(a, b); r.join(b, c)
        c.wants()
        r.wait(20)
        assertArrayEquals(photo, c.files[id])
        assertNull(b.files[id])
        // It kept the sealed pieces, so a phone that comes later gets them after the sender has left.
        r.part(a, b)
        val d = r.phone("d")
        d.wants()
        r.join(b, d)
        r.wait(10)
        assertArrayEquals(photo, d.files[id])
        assertEquals(38, a.chunksSent)
    }

    @Test fun sevenHopsAndNoMore() {
        val r = Room(512)
        val line = "abcdefghi".map { r.phone(it.toString(), member = it == 'a' || it >= 'h') }
        line[0].files[id] = photo.copyOf(9000)
        line.zipWithNext().forEach { (x, y) -> r.join(x, y) }
        line[7].wants(photo.copyOf(9000))
        r.wait(60)
        assertNotNull(line[7].files[id])
        val far = Room(512)
        val longer = "abcdefghi".map { far.phone(it.toString(), member = it == 'a' || it == 'i') }
        longer[0].files[id] = photo.copyOf(9000)
        longer.zipWithNext().forEach { (x, y) -> far.join(x, y) }
        longer[8].wants(photo.copyOf(9000))
        far.wait(120)
        assertNull(longer[8].files[id])
        assertTrue(longer[8].media.receiving(id)!!.stalled)
    }

    @Test fun lostPiecesAreAskedForAgain() {
        val r = Room()
        val a = r.phone("a"); val b = r.phone("b")
        a.files[id] = photo
        var n = 0
        a.keeps = { ++n % 5 != 0 }
        r.join(a, b)
        b.wants()
        assertNull(b.files[id])
        val before = b.media.receiving(id)!!
        assertTrue(before.done in 1..37)
        r.wait(120)
        assertArrayEquals(photo, b.files[id])
        assertTrue("only missing pieces go again: ${a.chunksSent}", a.chunksSent <= 60)
    }

    @Test fun aBrokenLinkGoesOnWithAnotherPhoneAndRetryWorks() {
        val r = Room()
        val a = r.phone("a"); val b = r.phone("b"); val c = r.phone("c")
        a.files[id] = photo; c.files[id] = photo
        var n = 0
        a.keeps = { ++n <= 10 }
        r.join(a, b)
        b.wants()
        assertEquals(10, b.media.receiving(id)!!.done)
        r.part(a, b)
        r.wait(61)
        assertTrue(b.media.receiving(id)!!.stalled)
        b.media.retry(id)
        assertEquals(MediaProgress(10, 38), b.media.receiving(id))
        r.join(b, c)
        assertArrayEquals(photo, b.files[id])
        assertEquals(28, c.chunksSent)
    }

    @Test fun wrongPiecesAreThrownAway() {
        val r = Room()
        val a = r.phone("a"); val b = r.phone("b"); val c = r.phone("c")
        a.files[id] = photo.copyOf().also { it[70_000] = (it[70_000] + 1).toByte() } // same length, other bytes
        c.files[id] = photo
        r.join(a, b)
        b.wants()
        assertNull(b.files[id])
        r.join(b, c)
        r.wait(10)
        assertArrayEquals(photo, b.files[id])
    }

    @Test fun piecesNobodyAskedForAndBrokenPacketsAreIgnored() {
        val r = Room()
        val b = r.phone("b")
        val piece = P.sealChunk(group, 3, key, id, 0, 1, ByteArray(10))
        b.media.received(P.CHUNK_TYPE, piece, 1, "x")
        assertNull(b.media.receiving(id))
        b.near += "x"; r.phone("x").near += "b"
        b.wants(ByteArray(10))
        for (n in piece.indices) b.media.received(P.CHUNK_TYPE, piece.copyOf(n), 1, "x")
        b.media.received(P.CHUNK_TYPE, piece.copyOf().also { it[60] = (it[60] + 1).toByte() }, 1, "x")
        assertNull(b.files[id])
        b.media.received(P.CHUNK_TYPE, piece, 1, "x")
        assertArrayEquals(ByteArray(10), b.files[id])
        val want = P.encodeWant(P.Want(group, id, 3, 0b101))
        assertEquals(5L, P.decodeWant(want)!!.mask)
        assertNull(P.decodeWant(P.encodeWant(P.Want(group, id, 3, 0b1101))))
        assertNull(P.decodeWant(P.encodeWant(P.Want(group, id, 65, 1))))
    }

    // ---- the message around the file ----

    private val seed = ByteArray(32) { (100 + it).toByte() }
    private val sender = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private fun seal(c: P.Content, body: String = "") =
        P.seal(group, 3, key, id, sender, now, body, seed, nonce = ByteArray(12) { (7 + it).toByte() }, content = c)

    @Test fun everyKindOpensAndIsSigned() {
        val all = listOf(
            P.Content.File(sha(photo), photo.size), P.Content.File(sha(photo), 120_000, 60_000),
            P.Content.Sticker("drop_fire"), P.Content.Location(19_076_090, -72_877_426),
        )
        for (c in all) {
            val e = P.decodeEnvelope(seal(c, "at the front"))!!
            val m = P.decrypt(e, key)!!
            assertEquals("at the front", m.body)
            assertEquals(P.kindOf(c), P.kindOf(m.content))
            assertTrue(P.verifySignature(group, 3, m))
            val moved = P.Message(m.id, m.senderUserId, m.sentAtMs, m.senderPublicKey, m.body, m.signature, P.Content.Sticker("lost"))
            assertTrue("the signature covers what was sent", !P.verifySignature(group, 3, moved))
        }
        for (bad in listOf(P.Content.File(sha(photo), 150 * 1024 + 1), P.Content.File(sha(photo), 10, 61_001), P.Content.Sticker("Bad id"), P.Content.Location(90_000_001, 0))) {
            assertNull(P.decrypt(P.decodeEnvelope(seal(bad))!!, key))
        }
    }

    /** The same bytes are in the iPhone test OfflineMediaTests.swift. */
    @Test fun printBytesForTheIPhoneTest() {
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        val nonce = ByteArray(12) { (7 + it).toByte() }
        val small = ByteArray(5000) { (it % 251).toByte() }
        val lines = listOf(
            "photo" to seal(P.Content.File(sha(small), small.size), "Front left"),
            "voice" to seal(P.Content.File(sha(small), small.size, 4200)),
            "sticker" to seal(P.Content.Sticker("drop_fire")),
            "location" to seal(P.Content.Location(19_076_090, -72_877_426), "within 8 m"),
            "chunk" to P.sealChunk(group, 3, key, id, 1, 2, small.copyOfRange(4096, 5000), nonce),
            "want" to P.encodeWant(P.Want(group, id, 38, 0b1010_0000_0001)),
        )
        java.io.File("build").mkdirs()
        java.io.File("build/iphone-media-bytes.txt").writeText(lines.joinToString("\n") { "${it.first} ${hex(it.second)}" })
    }
}
