package com.ravers.mesh

import com.ravers.mesh.bitchat.mesh.FragmentManager
import com.ravers.mesh.bitchat.protocol.BinaryProtocol
import com.ravers.mesh.bitchat.protocol.BitchatPacket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

/** Nearby Partner's encrypted link between two phones. The fixed bytes are in docs/offline-groups-protocol.md section 11. */
class NearbyChannelTest {
    private class Phone(val name: String, keys: List<NearbyChannelKey> = emptyList()) {
        val out = ArrayDeque<ByteArray>()
        val opened = mutableListOf<String>()
        val got = mutableListOf<String>()
        var closed = 0
        private val fixed = ArrayDeque(keys)
        var now = 0L
        val channel = NearbyChannel(
            write = { payload, _ -> out += payload; true },
            onOpen = { _, proof -> opened += proof },
            onData = { _, data -> got += String(data) },
            onClosed = { closed++ },
            newKey = { fixed.removeFirstOrNull() ?: NearbyChannelKey.random() },
            clock = { now },
        )
    }

    /** Carries everything waiting both ways until it is quiet. */
    private fun settle(a: Phone, b: Phone) {
        var n = 0
        while (a.out.isNotEmpty() || b.out.isNotEmpty()) {
            assertTrue("they never stop talking", n++ < 50)
            a.out.removeFirstOrNull()?.let { b.channel.received(it, "a") }
            b.out.removeFirstOrNull()?.let { a.channel.received(it, "b") }
        }
    }

    private fun joined(): Pair<Phone, Phone> {
        val a = Phone("a"); val b = Phone("b")
        a.channel.start(listOf("b")); b.channel.start(listOf("a"))
        settle(a, b)
        return a to b
    }

    private fun scalar(from: Int) = NearbyChannelKey.of(BigInteger(1, ByteArray(32) { (from + it).toByte() }))
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun bytes(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun fixedBytesMatchTheIPhone() {
        val a = Phone("a", listOf(scalar(1))); val b = Phone("b", listOf(scalar(33)))
        a.channel.start(listOf("b")); b.channel.start(listOf("a"))
        assertEquals("0101" + "04515c3d6eb9e396b904d3feca7f54fdcd0cc1e997bf375dca515ad0a6c3b4035f4536be3a50f318fbf9a5475902a221502bef0d57e08c53b2cc0a56f17d9f9354", hex(a.out.first()))
        settle(a, b)
        assertEquals("hvDpvLPA56WsGFLPmX5FdOlqtY4ByH7pzn0sM5xjZOU=", a.opened.single())
        assertEquals(a.opened, b.opened)
        assertTrue(a.channel.send("meet at the bar".toByteArray(), "b"))
        assertEquals("020000000000000001bdf950f4e919378207d9ecca71613e2b98f0a351de7049a4043bd2094850de", hex(a.out.first()))
        settle(a, b)
        assertEquals(listOf("meet at the bar"), b.got)
    }

    @Test fun messagesGoBothWaysInOrder() {
        val (a, b) = joined()
        for (i in 1..3) { a.channel.send("a$i".toByteArray(), "b"); b.channel.send("b$i".toByteArray(), "a") }
        settle(a, b)
        assertEquals(listOf("a1", "a2", "a3"), b.got)
        assertEquals(listOf("b1", "b2", "b3"), a.got)
    }

    @Test fun nothingIsSentBeforeTheOtherPhoneAnswers() {
        val a = Phone("a")
        a.channel.start(listOf("b"))
        assertFalse(a.channel.send("hi".toByteArray(), "b"))
        assertFalse(a.channel.send("hi".toByteArray(), "someone else"))
        assertEquals(1, a.out.size)
    }

    @Test fun aRepeatedChangedOrReflectedPacketIsDropped() {
        val (a, b) = joined()
        a.channel.send("one".toByteArray(), "b")
        val packet = a.out.removeFirst()
        b.channel.received(packet, "a"); b.channel.received(packet, "a")
        assertEquals(listOf("one"), b.got)
        a.channel.received(packet, "b") // its own packet back
        a.channel.send("two".toByteArray(), "b")
        b.channel.received(a.out.removeFirst().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }, "a")
        assertEquals(listOf("one"), b.got)
        assertTrue(a.got.isEmpty())
        // A broken packet does not stop the next good one.
        a.channel.send("three".toByteArray(), "b"); settle(a, b)
        assertEquals(listOf("one", "three"), b.got)
    }

    @Test fun badKeysAndRubbishAreIgnored() {
        val a = Phone("a")
        a.channel.start(listOf("b"))
        val mine = a.out.removeFirst()
        a.channel.received(mine, "b")                                          // its own key back
        a.channel.received(byteArrayOf(1, 1) + byteArrayOf(4) + ByteArray(64) { 7 }, "b") // not on the curve
        a.channel.received(byteArrayOf(1, 1) + ByteArray(65), "b")
        for (r in listOf(ByteArray(0), byteArrayOf(9), byteArrayOf(1), byteArrayOf(2, 0), ByteArray(40) { 2 })) a.channel.received(r, "b")
        assertTrue(a.opened.isEmpty() && a.got.isEmpty() && a.out.isEmpty())
    }

    @Test fun turningItOnLaterStillConnects() {
        val a = Phone("a"); val b = Phone("b")
        a.channel.start(listOf("b"))
        b.channel.received(a.out.removeFirst(), "a") // b is not visible: it says nothing
        assertTrue(b.out.isEmpty())
        b.channel.start(listOf("a"))
        settle(a, b)
        assertEquals(1, a.opened.size); assertEquals(a.opened, b.opened)
    }

    @Test fun aLostAnswerIsAskedForAgainAndTheCardIsSentAgain() {
        val a = Phone("a"); val b = Phone("b")
        a.channel.start(listOf("b"))
        b.channel.start(listOf("a")); b.out.clear()
        b.channel.received(a.out.removeFirst(), "a")
        b.out.clear() // b's key never reached a
        assertEquals(1, b.opened.size)
        a.now = NearbyChannel.RETRY_MS; a.channel.tick()
        settle(a, b)
        assertEquals(1, a.opened.size)
        assertEquals("b says hello again, the first one was lost too", 2, b.opened.size)
        b.channel.send("hi".toByteArray(), "a"); settle(a, b)
        assertEquals(listOf("hi"), a.got)
    }

    @Test fun itStopsAskingAPhoneThatIsNotVisible() {
        val a = Phone("a")
        a.channel.start(listOf("b"))
        for (i in 1..100) { a.now += NearbyChannel.RETRY_MS; a.channel.tick() }
        assertEquals(1 + NearbyChannel.RETRIES, a.out.size)
    }

    @Test fun aPhoneThatTurnsItOffSaysSo() {
        val (a, b) = joined()
        b.channel.stop()
        settle(a, b)
        assertEquals(1, a.closed)
        assertFalse(a.channel.send("anyone?".toByteArray(), "b"))
        for (i in 1..10) { a.now += NearbyChannel.RETRY_MS; a.channel.tick() }
        assertTrue("it does not keep asking", a.out.isEmpty())
        b.channel.start(listOf("a")); settle(a, b)
        assertTrue(a.channel.send("back".toByteArray(), "b")); settle(a, b)
        assertEquals(listOf("back"), b.got)
        assertEquals(1, a.closed)
    }

    @Test fun aPhoneThatStartsAgainGetsNewKeys() {
        val (a, b) = joined()
        b.channel.stop()
        b.channel.start(listOf("a"))
        settle(a, b)
        assertEquals(2, a.opened.size)
        assertNotEquals(a.opened[0], a.opened[1])
        assertEquals(1, a.closed)
        a.channel.send("still here".toByteArray(), "b"); settle(a, b)
        assertEquals(listOf("still here"), b.got)
    }

    @Test fun aLostLinkIsClosedAndABiggerCardStillFitsOnePacket() {
        val (a, b) = joined()
        assertFalse("too big for one packet", a.channel.send(ByteArray(NearbyChannel.MAX_BYTES + 1), "b"))
        val card = ByteArray(NearbyChannel.MAX_BYTES) { 'x'.code.toByte() }
        assertTrue(a.channel.send(card, "b"))
        val payload = a.out.removeFirst()
        // Over a real link: split for a small write, joined again.
        val packet = BitchatPacket(1u, OfflineGroupProtocol.NEARBY_TYPE.toUByte(), ByteArray(8) { 1 }, ByteArray(8) { -1 }, 5uL, payload, null, 1u)
        val join = FragmentManager()
        var whole: BitchatPacket? = null
        for (part in FragmentManager().createFragments(packet, 10_000, null, 182)) {
            whole = join.handleFragment(BinaryProtocol.decode(BinaryProtocol.encode(part, padding = false)!!)!!) ?: whole
        }
        assertArrayEquals(payload, whole!!.payload)
        b.channel.received(whole.payload, "a")
        assertEquals(card.size, b.got.single().length)
        a.channel.disconnected("b")
        assertEquals(1, a.closed)
        assertFalse(a.channel.send("x".toByteArray(), "b"))
    }

    @Test fun meshHandsNearbyPacketsOverAndNeverPassesThemOn() {
        val sent = mutableListOf<Pair<Int, String>>()
        val links = object : MeshLinks {
            override fun current() = listOf("b", "c")
            override fun send(packet: BitchatPacket, link: String): Boolean { sent += packet.type.toInt() to link; return true }
        }
        val got = mutableListOf<String>()
        var groups = 0
        val now = 1_800_000_000_000L
        val core = MeshCore(ByteArray(8), links, clock = { now }, onNearby = { p, link -> got += String(p) + "@" + link }) { _, _, _ -> groups++ }
        fun packet(type: Int, ttl: Int = 1) = BitchatPacket(1u, type.toUByte(), ByteArray(8) { 1 }, ByteArray(8) { -1 }, now.toULong(), "x".toByteArray(), null, ttl.toUByte())
        core.received(packet(OfflineGroupProtocol.NEARBY_TYPE), "b", nearbyLink = "b#1")
        assertEquals(listOf("x@b#1"), got)
        core.received(packet(OfflineGroupProtocol.NEARBY_TYPE, ttl = 3), "b", nearbyLink = "b#1") // someone relayed it: refused
        core.received(packet(0x2B), "b", nearbyLink = "b#1")
        assertEquals(1, got.size)
        assertTrue(sent.isEmpty())
        assertEquals(0, groups)
    }

    @Test fun groupChatStaysAsleepWhileOnlyNearbyIsOn() {
        val links = object : MeshLinks {
            override fun current() = listOf("b", "c")
            override fun send(packet: BitchatPacket, link: String): Boolean { error("nothing is passed on") }
        }
        val now = 1_800_000_000_000L
        val core = MeshCore(ByteArray(8), links, clock = { now }) { _, _, _ -> error("group chat is off") }
        val env = OfflineGroupProtocol.seal(java.util.UUID.randomUUID(), 1, ByteArray(32), java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), now, "hi", ByteArray(32) { 3 })
        core.received(BitchatPacket(1u, 0x25u, ByteArray(8) { 1 }, ByteArray(8) { -1 }, now.toULong(), env, null, 7u), "b", groups = false)
    }
}
