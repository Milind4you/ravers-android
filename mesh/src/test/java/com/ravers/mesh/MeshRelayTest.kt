package com.ravers.mesh

import com.ravers.mesh.bitchat.mesh.FragmentManager
import com.ravers.mesh.bitchat.mesh.LinkOutbox
import com.ravers.mesh.bitchat.protocol.BinaryProtocol
import com.ravers.mesh.bitchat.protocol.BitchatPacket
import com.ravers.mesh.bitchat.protocol.MessageType
import com.ravers.mesh.bitchat.protocol.SpecialRecipients
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Several phones in a room without real Bluetooth: every packet crosses as the bytes the radio would write. */
class MeshRelayTest {
    private val now = 1_800_000_000_000L

    private inner class Air(private val writeLimit: Int) {
        val cores = HashMap<String, MeshCore>()
        val near = HashMap<String, MutableSet<String>>()
        val got = HashMap<String, MutableList<Pair<ByteArray, Int>>>()
        var largestWrite = 0

        fun phone(name: String): MeshCore {
            near[name] = linkedSetOf()
            got[name] = mutableListOf()
            val splitter = FragmentManager()
            val links = object : MeshLinks {
                override fun current() = near.getValue(name)
                override fun send(packet: BitchatPacket, link: String): Boolean {
                    for (part in splitter.createFragments(packet, 10_000, null, writeLimit)) {
                        val bytes = BinaryProtocol.encode(part, padding = false)!!
                        largestWrite = maxOf(largestWrite, bytes.size)
                        cores.getValue(link).received(BinaryProtocol.decode(bytes)!!, name)
                    }
                    return true
                }
            }
            return MeshCore(ByteArray(8) { name[0].code.toByte() }, links, clock = { now }) { p, _, ttl ->
                got.getValue(name) += p to ttl
            }.also { cores[name] = it }
        }

        fun join(a: String, b: String) {
            near.getValue(a) += b; near.getValue(b) += a
            cores.getValue(a).connected(b); cores.getValue(b).connected(a)
        }
    }

    private val longest = String(CharArray(2000) { "नमस्ते दोस्त"[it * 7 % 12] })

    private fun envelope(body: String) = OfflineGroupProtocol.seal(
        UUID.randomUUID(), 1, ByteArray(32), UUID.randomUUID(), UUID.randomUUID(), now, body, ByteArray(32) { 3 },
    )

    @Test fun theLongestMessageReachesAThirdPhoneOnAnyLink() {
        for (limit in listOf(100, 182, 244, 512)) {
            val air = Air(limit)
            val a = air.phone("a"); air.phone("b"); air.phone("c")
            air.join("a", "b"); air.join("b", "c")
            val env = envelope(longest)
            assertTrue(a.send(env))
            assertEquals(1, air.got.getValue("b").size)
            val (payload, ttl) = air.got.getValue("c").single()
            assertArrayEquals(env, payload)
            assertEquals(6, ttl)
            assertTrue("wrote ${air.largestWrite} on a $limit byte link", air.largestWrite <= limit)
        }
    }

    @Test fun aLateThirdPhoneGetsStoredLongMessagesOnce() {
        val air = Air(182)
        val a = air.phone("a"); air.phone("b"); air.phone("c")
        air.join("a", "b")
        a.send(envelope(longest)); a.send(envelope("hi"))
        air.join("b", "c")
        assertEquals(2, air.got.getValue("c").size)
        air.join("a", "c") // a loop: copies are dropped
        assertEquals(2, air.got.getValue("c").size)
        assertEquals(2, air.got.getValue("b").size)
        assertEquals(0, air.got.getValue("a").size)
    }

    @Test fun hopsRunOutForLongMessagesToo() {
        val air = Air(182)
        val names = "abcdefghij".map { it.toString() }
        val phones = names.map(air::phone)
        names.zipWithNext().forEach { (x, y) -> air.join(x, y) }
        phones[0].send(envelope(longest))
        // Seven hops: b to h get it, i and j are too far.
        assertEquals(listOf(1, 1, 1, 1, 1, 1, 1, 0, 0), names.drop(1).map { air.got.getValue(it).size })
    }

    private fun packet(payload: ByteArray) = BitchatPacket(
        version = 1u, type = MessageType.GROUP_MESSAGE.value, senderID = ByteArray(8) { 1 },
        recipientID = SpecialRecipients.BROADCAST, timestamp = now.toULong(), payload = payload, signature = null, ttl = 7u,
    )

    @Test fun aFullRadioDelaysPiecesWithoutLosingAny() = runBlocking {
        val sent = java.util.Collections.synchronizedList(mutableListOf<ByteArray>())
        val offers = AtomicInteger()
        val splitter = FragmentManager()
        var limit: Int? = null
        val outbox = LinkOutbox(
            CoroutineScope(Dispatchers.Default), limit = { limit },
            split = { p, max -> splitter.createFragments(p, 10_000, null, max).map { it.toBinaryData(padding = false)!! } },
            offer = { data -> (offers.incrementAndGet() % 3 == 0).also { if (it) sent += data } },
            alive = { true }, retryMs = 1,
        )
        val payloads = List(400) { envelope("message $it") }
        payloads.forEach { assertTrue(outbox.add(packet(it))) }
        delay(20)
        assertEquals("nothing goes out before the link size is known", 0, sent.size)
        limit = 182
        val joiner = FragmentManager()
        val back = mutableListOf<ByteArray>()
        withTimeout(20_000) {
            var i = 0
            while (back.size < payloads.size) {
                if (i >= sent.size) { delay(1); continue }
                val bytes = sent[i++]
                assertTrue(bytes.size <= 182)
                val p = BinaryProtocol.decode(bytes)!!
                (if (p.type == MessageType.FRAGMENT.value) joiner.handleFragment(p) else p)?.let { back += it.payload }
            }
        }
        payloads.zip(back).forEach { (x, y) -> assertArrayEquals(x, y) }
    }

    @Test fun aLinkThatGoesAwayStopsAndTooMuchIsRefused() = runBlocking {
        var alive = true
        val outbox = LinkOutbox(CoroutineScope(Dispatchers.Default), { 512 }, { p, _ -> listOf(p.payload) }, { false }, { alive }, retryMs = 1)
        repeat(20) { assertTrue(outbox.add(packet(ByteArray(100_000)))) }
        // The packet being sent no longer counts, so give it time to be taken.
        delay(50)
        assertTrue(outbox.add(packet(ByteArray(100_000))))
        assertFalse(outbox.add(packet(ByteArray(100_000))))
        alive = false
        delay(50)
        assertTrue("a cleared queue takes packets again", outbox.add(packet(ByteArray(100_000))))
    }
}
