package com.ravers.app.features.partner

import com.ravers.app.core.model.ChatMessage
import com.ravers.app.core.model.EventChatMessage
import com.ravers.app.core.model.EventChatRoom
import com.ravers.app.core.model.PartnerMatch
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.model.SampleSocialHistory
import com.ravers.app.core.model.SampleSocialSnapshot
import com.ravers.app.features.match.Delivery
import com.ravers.app.features.match.MatchStore
import com.ravers.app.features.match.SendState
import com.ravers.app.features.partner.nearby.ChatLink
import com.ravers.app.features.partner.nearby.NearbyAccess
import com.ravers.app.features.partner.nearby.NearbyEar
import com.ravers.app.features.partner.nearby.NearbyEnvelope
import com.ravers.app.features.partner.nearby.NearbyFiles
import com.ravers.app.features.partner.nearby.NearbyLedger
import com.ravers.app.features.partner.nearby.NearbyPartnerService
import com.ravers.app.features.partner.nearby.NearbyProof
import com.ravers.app.features.partner.nearby.NearbyRadio
import com.ravers.app.features.partner.nearby.NearbySigning
import com.ravers.app.features.partner.nearby.NearbySoftwareKey
import com.ravers.app.features.partner.nearby.nearbyStatus
import com.ravers.app.services.SocialException
import com.ravers.app.services.SocialServicing
import com.ravers.mesh.NearbyChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.time.Duration.Companion.hours

/** Phones in a room without real Bluetooth, over the real encrypted link. */
private class Air {
    val radios = LinkedHashMap<String, Radio>()
    private val waiting = ArrayDeque<() -> Unit>()

    inner class Radio(val name: String) : NearbyRadio {
        val near = linkedSetOf<String>()
        private var ear: NearbyEar? = null
        private val channel: NearbyChannel = NearbyChannel(
            write = { payload, link -> waiting += { radios[link]?.takeIf { name in it.near }?.receive(payload, name) }; link in near },
            onOpen = { link, proof -> ear?.opened(link, proof) },
            onData = { link, data -> ear?.received(link, data) },
            onClosed = { link -> ear?.closed(link) },
        )
        override fun start(ear: NearbyEar): Boolean { this.ear = ear; channel.start(near); return true }
        override fun stop() { channel.stop(); ear = null }
        override fun send(data: ByteArray, link: String) = channel.send(data, link)
        fun receive(payload: ByteArray, from: String) { channel.received(payload, from) }
        fun connected(link: String) { near += link; channel.connected(link) }
        fun disconnected(link: String) { near -= link; channel.disconnected(link) }
    }

    fun join(a: String, b: String) { radios.getValue(a).connected(b); radios.getValue(b).connected(a); settle() }
    fun part(a: String, b: String) { radios.getValue(a).disconnected(b); radios.getValue(b).disconnected(a); settle() }
    fun settle() { var n = 0; while (waiting.isNotEmpty()) { check(n++ < 500); waiting.removeFirst()() } }
}

private class Files : NearbyFiles {
    var saved = NearbyLedger()
    override fun load() = saved
    override fun save(ledger: NearbyLedger) { saved = ledger }
    override fun savePhoto(uid: String, jpeg: ByteArray) = "file:/$uid-${jpeg.size}.jpg"
    override fun smallPhoto(photo: ByteArray) = photo.takeIf { it.size <= 12_000 }
}

private class Social : SocialServicing {
    var live = listOf<PartnerMatch>()
    var down = false
    val swiped = mutableListOf<String>()
    val sent = mutableListOf<String>()
    val keys = HashMap<String, List<String>>()
    val registered = mutableListOf<String>()
    private fun up() { if (down) throw java.io.IOException("no internet") }
    override suspend fun candidates(): List<RaverProfile> { up(); return emptyList() }
    override suspend fun matches(): List<PartnerMatch> { up(); return live }
    override suspend fun swipe(raverID: String, action: String) { up(); swiped += "$raverID $action" }
    override suspend fun unmatch(matchID: String) = up()
    override suspend fun report(raverID: String, reason: String, details: String?) = up()
    override suspend fun messages(match: PartnerMatch): List<ChatMessage> { up(); return emptyList() }
    override suspend fun send(text: String, id: String, match: PartnerMatch): ChatMessage {
        up(); sent += "$id $text"; return ChatMessage(id, match.raver.id, text, true)
    }
    override suspend fun eventRoom(eventID: String): EventChatRoom = throw SocialException.unavailable()
    override suspend fun eventMessages(eventID: String) = emptyList<EventChatMessage>()
    override suspend fun sendEvent(text: String, id: String, eventID: String): EventChatMessage = throw SocialException.unavailable()
    override suspend fun sampleHistory(): SampleSocialSnapshot? = null
    override suspend fun saveSampleHistory(history: SampleSocialHistory, revision: Int): SampleSocialSnapshot = throw SocialException.unavailable()
    override suspend fun registerNearbyKey(publicKey: String) { up(); registered += publicKey }
    override suspend fun nearbyKeys(users: List<String>): Map<String, List<String>> { up(); return keys.filterKeys { it in users } }
}

class NearbyPartnerTest {
    private val air = Air()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private var now = Instant.parse("2026-12-22T20:00:00Z")

    private inner class Phone(val name: String, val key: NearbySigning = NearbySoftwareKey(), val uid: String = UUID.randomUUID().toString(), val files: Files = Files()) {
        val social = Social()
        val radio = air.Radio(name).also { air.radios[name] = it }
        val nearby = NearbyPartnerService(uid, { key }, radio, files, scope, now = { now })
        val store = MatchStore(null, scope, social, now = { now })
        init {
            social.down = true
            nearby.online(false)
            nearby.open()
            store.attach(nearby)
            nearby.setCard(NearbyEnvelope(NearbyEnvelope.HELLO, name = name, city = "Mumbai", bio = "Night owl", genres = listOf("Techno", "House"), artists = listOf("é")))
            nearby.update(active = true, access = NearbyAccess.Ready)
        }
        fun visible() = apply { nearby.showMe(true); air.settle() }
        fun raver(p: Phone) = nearby.ravers.first { it.id == p.uid }.profile
        fun online(on: Boolean) { social.down = !on; nearby.online(on); air.settle() }
    }

    private fun pair(): Pair<Phone, Phone> {
        val a = Phone("asha").visible(); val b = Phone("bo").visible()
        air.join("asha", "bo")
        return a to b
    }

    private fun match(a: Phone, b: Phone) = runBlocking {
        a.store.likeNearby(a.raver(b)); air.settle()
        b.store.likeNearby(b.raver(a)); air.settle()
    }

    // ---- format ----

    @Test fun signedTextIsTheSameAsOnTheIPhone() {
        assertEquals("RVNEAR2|4:like|1:a|2:é", NearbyProof.text(listOf("like", "a", "é")))
        assertEquals("RVNEAR2", NearbyProof.text(emptyList()))
        val key = NearbySoftwareKey()
        assertTrue(key.publicKey.matches(Regex("^B[A-Za-z0-9+/]{86}=$")))
        val sig = key.sign("x")!!
        assertEquals(64, java.util.Base64.getDecoder().decode(sig).size)
        assertTrue(NearbyProof.verify("x", sig, key.publicKey))
        assertFalse(NearbyProof.verify("y", sig, key.publicKey))
        assertFalse(NearbyProof.verify("x", sig, NearbySoftwareKey().publicKey))
        assertFalse(NearbyProof.verify("x", null, key.publicKey))
        assertFalse(NearbyProof.verify("x", "rubbish", "rubbish"))
    }

    @Test fun rawSignaturesConvertBothWays() {
        // Many keys: r or s with leading zeros or a high first bit are where this breaks.
        repeat(300) { val k = NearbySoftwareKey(); assertTrue(NearbyProof.verify("n$it", k.sign("n$it"), k.publicKey)) }
    }

    @Test fun envelopeReadsWhatTheIPhoneWrites() {
        val e = NearbyEnvelope.decode("""{"at":1766433600.25,"id":"0A","kind":"message","text":"a\/b","to":"t","uid":"u","new":1}""".toByteArray())!!
        assertEquals("a/b", e.text)
        assertEquals(NearbyProof.text(listOf("message", "u", "t", "0a", "1766433600", "a/b")), e.messageText())
        assertFalse(String(NearbyEnvelope(NearbyEnvelope.LIKE, uid = "u", to = "t").encoded()).contains("null"))
        assertNull(NearbyEnvelope.decode("not json".toByteArray()))
        assertNull(NearbyEnvelope.decode("""{"kind":"other"}""".toByteArray()))
        assertNull(NearbyEnvelope.decode(ByteArray(NearbyEnvelope.MAX_BYTES + 1)))
    }

    /** Made by the iPhone app's own code. The iPhone tests check the same three made by this app. */
    @Test fun aCardALikeAndAMessageFromAnIPhoneAreAccepted() {
        val (hello, like, message) = listOf(
            """{"pk":"BPKotzdg8pSKtlQDqtsSOT6IMpW6I0wzJMw2bjGGuZgeJzn7tvdH32TrvhyxRAeAJYAhsIRrBc80tSBMjB+3NGQ=","name":"Zoë \/ 🐰","bio":"Night \"owl\"","uid":"11111111-2222-4333-8444-555555555555","sig":"jg1XNRUv\/Gk2ri9N+P6Y4Is\/ewtWODHxApxpLHCPo7+XIInvtHdUJsXR0stmveB0SfebBIr1QOaOBLEfmjv0sQ==","genres":["Techno","House"],"city":"Mumbai","artists":["é"],"kind":"hello","photo":"AAcOFRwjKjE4P0ZNVFtiaXB3foWMk5qhqK+2vcTL0tng5+71\/AMKEQ=="}""",
            """{"kind":"like","to":"99999999-8888-4777-8666-555555555555","sig":"iNNUQJeMomg5fWmBh61wKC1HdrZId0bP3HKA8eRCWuVLQfNv5MOVBx\/VDSdMO\/ewpee7jHrX8CchkAKKrCWUkA==","uid":"11111111-2222-4333-8444-555555555555"}""",
            """{"text":"a\/b \\ é 🐰","to":"99999999-8888-4777-8666-555555555555","kind":"message","at":1766433600,"sig":"674fgVsP6zYhL9zPqrUJffWQkpKiRtESS0iq3Lkz4\/LHyYzW922EG3uVISCGg1VE\/GQY0VsORZXJEx5ovMJ9xQ==","id":"0a0a0a0a-2222-4333-8444-555555555555","uid":"11111111-2222-4333-8444-555555555555"}""",
        ).map { NearbyEnvelope.decode(it.toByteArray())!! }
        val key = hello.pk!!
        assertTrue(NearbyProof.verify(hello.helloText("hvDpvLPA56WsGFLPmX5FdOlqtY4ByH7pzn0sM5xjZOU="), hello.sig, key))
        assertTrue(NearbyProof.verify(like.likeText(), like.sig, key))
        assertTrue(NearbyProof.verify(message.messageText(), message.sig, key))
        assertEquals("a/b \\ é 🐰", message.text)
        assertEquals(40, hello.photo!!.bytes.size)
    }

    // ---- finding each other ----

    @Test fun twoVisiblePhonesShowEachOther() {
        val (a, b) = pair()
        val seen = a.nearby.ravers.single()
        assertEquals("bo", seen.profile.name); assertEquals("Mumbai", seen.profile.city)
        assertEquals(listOf("é"), seen.profile.artists)
        assertTrue(seen.connected); assertFalse(seen.verified)
        assertEquals("asha", b.nearby.ravers.single().profile.name)
    }

    @Test fun nothingIsSharedUntilBothAreVisible() {
        val a = Phone("asha").visible(); val b = Phone("bo")
        air.join("asha", "bo")
        assertTrue(a.nearby.ravers.isEmpty() && b.nearby.ravers.isEmpty())
        b.visible()
        assertEquals(1, a.nearby.ravers.size); assertEquals(1, b.nearby.ravers.size)
        b.nearby.showMe(false); air.settle()
        assertTrue(b.nearby.ravers.isEmpty())
        assertFalse("they turned it off while still in range", a.nearby.ravers.single().connected)
    }

    @Test fun itNeedsTheAppOpenAndBluetoothAllowed() {
        val a = Phone("asha")
        a.nearby.update(active = true, access = NearbyAccess.NotAllowed); a.visible()
        assertFalse(a.nearby.isRunning)
        a.nearby.update(active = true, access = NearbyAccess.Ready); assertTrue(a.nearby.isRunning)
        a.nearby.update(active = false, access = NearbyAccess.Ready); assertFalse(a.nearby.isRunning)
        a.nearby.update(active = true, access = NearbyAccess.Off); assertFalse(a.nearby.isRunning)
    }

    @Test fun someoneWhoWalksAwayShowsAsAway() {
        val (a, _) = pair()
        air.part("asha", "bo")
        assertFalse(a.nearby.ravers.single().connected)
        air.join("asha", "bo")
        assertTrue(a.nearby.ravers.single().connected)
    }

    @Test fun twoLinksToOnePhoneAreOnePerson() {
        val a = Phone("asha").visible()
        val key = NearbySoftwareKey(); val uid = UUID.randomUUID().toString()
        Phone("bo", key, uid).visible(); Phone("bo2", key, uid).visible()
        air.join("asha", "bo"); air.join("asha", "bo2")
        assertEquals(1, a.nearby.ravers.size)
        air.part("asha", "bo")
        assertTrue("the other link is still there", a.nearby.ravers.single().connected)
        air.part("asha", "bo2")
        assertFalse(a.nearby.ravers.single().connected)
    }

    // ---- who they are ----

    @Test fun aHelloSignedForAnotherLinkOrByAnotherKeyIsRefused() {
        val a = Phone("asha").visible()
        val key = NearbySoftwareKey(); val uid = UUID.randomUUID().toString()
        fun hello(link: String, proof: String, signer: NearbySigning = key, name: String = "Zed") {
            val card = NearbyEnvelope(NearbyEnvelope.HELLO, uid = uid, name = "Zed", pk = key.publicKey)
            a.nearby.received(link, card.copy(sig = signer.sign(card.helloText(proof)), name = name).encoded())
        }
        a.nearby.opened("l1", "proof-one-0123456789"); hello("l1", "proof-two-0123456789")
        a.nearby.opened("l2", "proof-one-0123456789"); hello("l2", "proof-one-0123456789", signer = NearbySoftwareKey())
        a.nearby.opened("l3", "proof-one-0123456789"); hello("l3", "proof-one-0123456789", name = "Changed")
        hello("never opened", "proof-one-0123456789")
        assertTrue(a.nearby.ravers.isEmpty())
        hello("l1", "proof-one-0123456789") // a refused link stays refused
        assertTrue(a.nearby.ravers.isEmpty())
        a.nearby.opened("l4", "proof-one-0123456789"); hello("l4", "proof-one-0123456789")
        assertEquals("Zed", a.nearby.ravers.single().profile.name)
    }

    @Test fun aSecondPhoneClaimingTheSameAccountIsRefused() {
        val a = Phone("asha").visible()
        val b = Phone("bo").visible()
        Phone("fake", NearbySoftwareKey(), b.uid).visible()
        air.join("asha", "bo"); air.join("asha", "fake")
        assertEquals("bo", a.nearby.ravers.single().profile.name)
    }

    @Test fun serverKeysConfirmOrUnmask() {
        val (a, b) = pair()
        a.nearby.updateKnownKeys(mapOf(b.uid to listOf(b.key.publicKey)), listOf(b.uid))
        assertTrue(a.nearby.ravers.single().verified)
        assertNull(a.nearby.ledger.pinnedKeys[b.uid])
        a.nearby.updateKnownKeys(mapOf(b.uid to listOf(NearbySoftwareKey().publicKey)), listOf(b.uid))
        assertTrue(a.nearby.ravers.isEmpty())
        assertFalse(a.nearby.isConnected(b.uid))
    }

    @Test fun anImpostorsMatchIsRemoved() {
        val (a, b) = pair(); match(a, b)
        assertTrue(a.store.matches.any { it.id == b.uid })
        a.nearby.updateKnownKeys(mapOf(b.uid to listOf(NearbySoftwareKey().publicKey)), listOf(b.uid))
        assertFalse(a.store.matches.any { it.id == b.uid })
        assertEquals("A nearby match couldn't prove who they are, so it was removed.", a.store.notice)
    }

    // ---- likes, matches, chat ----

    @Test fun bothLikingMakesAMatchWithNoInternet() {
        val (a, b) = pair()
        runBlocking { a.store.likeNearby(a.raver(b)) }; air.settle()
        assertTrue(a.store.matches.isEmpty() && b.store.matches.isEmpty())
        assertEquals("Like sent to bo. You'll match when they like you back.", a.store.notice)
        runBlocking { b.store.likeNearby(b.raver(a)) }; air.settle()
        assertEquals("nearby-${b.uid}", a.store.records.single().id)
        assertEquals("asha", b.store.lastMatch?.name)
        // The usual three hours before the chat opens.
        assertFalse(a.store.canChat(a.raver(b)))
        assertFalse(a.store.send("hi", a.raver(b)))
        now += 3.hours
        assertTrue(a.store.canChat(a.raver(b)))
    }

    @Test fun aLikeMadeWhileApartArrivesWhenTheyMeetAgain() {
        val (a, b) = pair()
        air.radios.getValue("asha").near.clear() // the like is lost on the way
        runBlocking { a.store.likeNearby(a.raver(b)) }; air.settle()
        air.part("asha", "bo"); air.join("asha", "bo")
        runBlocking { b.store.likeNearby(b.raver(a)) }; air.settle()
        assertEquals(1, a.store.records.size); assertEquals(1, b.store.records.size)
    }

    @Test fun messagesGoPhoneToPhoneThenToTheServer() {
        val (a, b) = pair(); match(a, b); now += 3.hours
        val bo = a.raver(b); val asha = b.raver(a)
        assertEquals(ChatLink.Nearby, a.store.link(bo))
        assertTrue(a.store.send("where are you?", bo)); air.settle()
        assertEquals("where are you?", b.store.thread(asha).single().text)
        assertFalse(b.store.thread(asha).single().isMine)
        val line = a.store.lines(bo).single()
        assertEquals(Delivery.Nearby, line.delivery); assertNull(line.state)

        // Online again: the like and the message are copied to the server, the match becomes a real one.
        a.social.live = listOf(PartnerMatch(UUID.randomUUID().toString(), now - 3.hours, now, bo))
        a.store.lastMatch = null
        a.online(true)
        runBlocking { a.store.syncNearby() }
        assertEquals(listOf("${b.uid} like"), a.social.swiped)
        assertEquals(listOf("${line.id} where are you?"), a.social.sent)
        assertEquals(a.social.live.single().id, a.store.records.single().id)
        assertNull("no second match moment", a.store.lastMatch)
        assertNull(a.store.lines(bo).single().delivery)
        assertEquals(listOf(a.key.publicKey), a.social.registered)
    }

    @Test fun aMessageWithNobodyInRangeWaitsForInternet() {
        val (a, b) = pair(); match(a, b); now += 3.hours
        val bo = a.raver(b)
        air.part("asha", "bo")
        assertEquals(ChatLink.Offline, a.store.link(bo))
        assertTrue(a.store.send("later", bo))
        assertEquals(SendState.Waiting, a.store.lines(bo).single().state)
        a.social.live = listOf(PartnerMatch(UUID.randomUUID().toString(), now - 3.hours, now, bo))
        a.online(true)
        runBlocking { a.store.syncNearby() }
        assertEquals("later", a.store.thread(bo).single().text)
        assertNull(a.store.lines(bo).single().state)
        assertEquals(1, a.social.sent.size)
    }

    @Test fun anOnlineMatchNeedsAConfirmedPhone() {
        val (a, b) = pair()
        fun online(me: Phone, other: Phone) {
            me.social.live = listOf(PartnerMatch(UUID.randomUUID().toString(), now - 4.hours, now - 1.hours, me.raver(other)))
            me.social.down = false
            runBlocking { me.store.load() }
        }
        online(a, b); online(b, a)
        assertFalse(a.nearby.isConnected(b.uid))
        a.nearby.updateKnownKeys(mapOf(b.uid to listOf(b.key.publicKey)), listOf(b.uid))
        assertTrue(a.nearby.isConnected(b.uid))
        assertTrue(a.store.send("hi", a.raver(b))); air.settle()
        assertTrue("b has not confirmed a yet", b.store.thread(b.raver(a)).isEmpty())
        b.nearby.updateKnownKeys(mapOf(a.uid to listOf(a.key.publicKey)), listOf(a.uid))
        a.store.send("hi again", a.raver(b)); air.settle()
        assertEquals("hi again", b.store.thread(b.raver(a)).single().text)
    }

    @Test fun forgedChangedRepeatedAndMisaddressedMessagesAreDropped() {
        val (a, b) = pair(); match(a, b); now += 3.hours
        val link = "bo"
        fun message(text: String, to: String = a.uid, key: NearbySigning = b.key, id: String = UUID.randomUUID().toString()): NearbyEnvelope {
            val m = NearbyEnvelope(NearbyEnvelope.MESSAGE, uid = b.uid, to = to, id = id, text = text, at = now.epochSeconds.toDouble())
            return m.copy(sig = key.sign(m.messageText()))
        }
        val good = message("hey")
        a.nearby.received(link, good.encoded()); a.nearby.received(link, good.encoded())
        a.nearby.received(link, message("forged", key = NearbySoftwareKey()).encoded())
        a.nearby.received(link, message("original").copy(text = "changed").encoded())
        a.nearby.received(link, message("for someone else", to = UUID.randomUUID().toString()).encoded())
        a.nearby.received(link, message("bad id", id = "7").encoded())
        a.nearby.received(link, message("x".repeat(2001)).encoded())
        assertEquals(listOf("hey"), a.store.thread(a.raver(b)).map { it.text })
    }

    @Test fun blockingStopsThemAtOnce() {
        val (a, b) = pair(); match(a, b)
        val bo = a.raver(b)
        assertFalse("no internet: the report did not go", runBlocking { a.store.reportAndBlock(bo) })
        assertTrue(a.nearby.ravers.isEmpty())
        air.part("asha", "bo"); air.join("asha", "bo")
        assertTrue(a.nearby.ravers.isEmpty())
        assertTrue(a.store.matches.isEmpty())
    }

    @Test fun matchesAndMessagesSurviveARestart() {
        val (a, b) = pair(); match(a, b); now += 3.hours
        b.store.send("hello", b.raver(a)); air.settle()
        val bo = a.raver(b)
        a.nearby.close()
        val again = Phone("asha", a.key, a.uid, a.files)
        assertEquals("nearby-${b.uid}", again.store.records.single().id)
        assertNull("not announced again", again.store.lastMatch)
        assertEquals("hello", again.store.thread(bo).single().text)
    }

    @Test fun myCardIsKeptForAStartWithNoInternet() {
        val a = Phone("asha")
        assertEquals("asha", a.files.saved.card?.name)
        val started = NearbyPartnerService(a.uid, { a.key }, air.Radio("asha").also { air.radios["asha"] = it }, a.files, scope)
        started.open(); started.update(true, NearbyAccess.Ready); started.showMe(true)
        val b = Phone("bo").visible(); air.join("asha", "bo")
        assertEquals("asha", b.nearby.ravers.single().profile.name)
    }

    @Test fun theCardNeverSaysVisibleWithoutBluetooth() {
        assertEquals("Other ravers can't see you yet.", nearbyStatus(true, NearbyAccess.NotAllowed, 0))
        assertEquals("Other ravers can't see you yet.", nearbyStatus(true, NearbyAccess.Off, 0))
        assertEquals("You're visible to ravers close by.", nearbyStatus(true, NearbyAccess.Ready, 0))
        assertEquals("1 raver close to you.", nearbyStatus(true, NearbyAccess.Ready, 1))
        assertEquals("2 ravers close to you.", nearbyStatus(true, NearbyAccess.Ready, 2))
    }

    @Test fun theChatSaysHowItTravels() {
        assertEquals("Offline · chatting nearby over Bluetooth", ChatLink.Nearby.label)
        assertEquals("Offline · messages send when you reconnect", ChatLink.Offline.label)
        assertEquals("Online", ChatLink.Online.label)
        assertEquals("Online · also nearby", ChatLink.Both.label)
    }

}
