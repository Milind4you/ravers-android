package com.ravers.app.features.community.offline

import com.ravers.mesh.Ed25519
import com.ravers.mesh.MeshMedia
import com.ravers.mesh.OfflineGroupProtocol
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Offline chat keys and messages, with a pretend server and phones that hear each other. */
class OfflineGroupsTest {
    private val asha = UUID.randomUUID().toString()
    private val dev = UUID.randomUUID().toString()
    private val group = UUID.randomUUID().toString()
    private var now = 1_800_000_000_000L
    private val server = Server()

    private class Files : OfflineFiles {
        val all = HashMap<String, ByteArray>()
        override fun read(name: String) = all[name]
        override fun write(name: String, data: ByteArray) { all[name] = data }
        override fun delete(name: String) { all.remove(name) }
        override fun exists(name: String) = name in all
        override fun keepNewest(prefix: String, count: Int) = Unit
        override fun wipe() = all.clear()
    }

    /** The rules of 202612220037_offline_chat_v2.sql that the app relies on. */
    private inner class Server {
        var online = true
        val members = mutableListOf(asha, dev)
        val keys = HashMap<String, MutableList<String>>()
        val removedSessions = HashSet<Any>()
        var epoch = 1L
        val uploads = mutableListOf<OfflineLine>()
        val stored = HashMap<String, ByteArray>()
        var answer = UploadResult.Done

        fun secret(e: Long) = Base64.getEncoder().encodeToString(ByteArray(32) { e.toByte() })

        inner class Session(private val user: () -> String?) : OfflineServer {
            private var key: String? = null
            private fun check() { if (!online || user() == null) error("no internet") }
            private val mine get() = keys.getOrPut(user()!!) { mutableListOf() }
            override suspend fun setDeviceKey(publicKey: String, name: String): String? {
                check()
                if (this in removedSessions) return "DEVICE_REMOVED"
                key = publicKey
                if (publicKey !in mine) mine.add(0, publicKey)
                return null
            }
            override suspend fun myGroups(): List<OfflineGroupRef> { check(); return if (user() in members) listOf(OfflineGroupRef(group, "squad", "Front left")) else emptyList() }
            override suspend fun groupKey(groupId: String): GroupKeyReply {
                check()
                if (this in removedSessions) throw PhoneRemovedException()
                if (user() !in members) error("not a member")
                val old = if (epoch > 1) listOf(GroupKeyReply.Old(epoch - 1, secret(epoch - 1), "2027-01-15T07:59:00.123456+00:00")) else emptyList()
                return GroupKeyReply(true, epoch, secret(epoch), old, members.map { GroupKeyReply.Member(it, if (it == asha) "Asha" else "Dev", keys[it]?.firstOrNull(), keys[it].orEmpty().toList()) })
            }
            override suspend fun myDevices(): List<OfflineDevice> { check(); return mine.map { OfflineDevice(it) } }
            override suspend fun removeDevice(publicKey: String, lost: Boolean): String? {
                check()
                if (!mine.remove(publicKey)) return "NOT_FOUND"
                if (lost) { epoch++; sessions.filter { it.key == publicKey }.forEach { removedSessions.add(it) } }
                return null
            }
            override suspend fun upload(line: OfflineLine, file: ByteArray?): UploadResult {
                check()
                uploads += line
                if (answer == UploadResult.Done && file != null) stored[line.id] = file
                return answer
            }
            override suspend fun download(groupId: String, id: String, voice: Boolean): ByteArray { check(); return stored.getValue(id) }
        }
        val sessions = mutableListOf<Session>()
        fun session(user: () -> String?) = Session(user).also { sessions += it }
    }

    private inner class Phone(user: String, val files: Files = Files()) {
        var user: String? = user
        val sent = mutableListOf<ByteArray>()
        var reaches = true
        var meshOn = true
        val near = LinkedHashMap<String, Phone>()
        /** False loses that packet on its way out. */
        var carries: () -> Boolean = { true }
        var groups = open()
        fun open() = OfflineGroups(files, server.session { this.user }, CoroutineScope(Dispatchers.Unconfined), { this.user }, { sent.add(it); reaches }, shrink = { ByteArray(9_000) }, meshOn = { meshOn }, clock = { now })
        fun bodies() = groups.lines.value[group].orEmpty().map { it.body }
        fun hears(other: Phone) { other.sent.forEach { groups.received(it, now, 7) } }
    }

    /** A phone whose photos and voice notes can move. [link] joins two of them. */
    private fun Phone.withMedia(name: String): Phone = apply {
        val g = groups
        g.media = MeshMedia(
            { near.keys }, { type, ttl, payload, to -> near[to]?.takeIf { carries() }?.groups?.media?.received(type, payload, ttl, name) },
            g::mediaFor, g::sealPiece, g::openPiece, g::mediaDone, g::mediaChanged, { now },
        )
    }

    private fun link(a: Phone, an: String, b: Phone, bn: String) {
        a.near[bn] = b; b.near[an] = a
        a.groups.media!!.connected(); b.groups.media!!.connected()
    }

    private val photo = ByteArray(100_000) { (it * 31 + (it shr 8)).toByte() }
    private fun Phone.lines() = groups.lines.value[group].orEmpty()

    @Test fun aPhotoCrossesByBluetoothAndIsUploadedOnce() {
        val a = Phone(asha).withMedia("a"); val b = Phone(dev).withMedia("b")
        sync(a, b); sync(a, b)
        server.online = false
        assertTrue(a.groups.sendItem(group, OfflineItem.Photo(photo)))
        assertFalse(a.lines().single().handedOver)
        b.hears(a)
        assertEquals("image", b.lines().single().kind)
        assertEquals("Photo", b.lines().single().preview)
        assertEquals(0, b.groups.transfer(b.lines().single())!!.done)
        link(a, "a", b, "b")
        val id = a.lines().single().id
        assertTrue(photo.contentEquals(runBlocking { b.groups.file(group, id, voice = false) }))
        assertTrue(b.groups.transfer(b.lines().single()) == null)
        assertTrue(a.lines().single().handedOver)
        server.online = true
        sync(a, b); sync(a, b)
        assertEquals(listOf(id), server.uploads.map { it.id })
        assertTrue(photo.contentEquals(server.stored[id]))
        assertTrue(a.lines().single().uploaded)
    }

    @Test fun aPhotoStillOnItsWayGoesOnAfterTheAppRestarts() {
        val a = Phone(asha).withMedia("a"); val b = Phone(dev).withMedia("b")
        sync(a, b); sync(a, b)
        server.online = false
        a.groups.sendItem(group, OfflineItem.Voice(photo, 42_000))
        b.hears(a)
        var n = 0
        a.carries = { ++n <= 5 }
        link(a, "a", b, "b")
        assertEquals(5, b.groups.transfer(b.lines().single())!!.done)
        b.groups = b.open(); b.withMedia("b")
        a.carries = { true }
        now += 10_000
        b.groups.offerMine()
        val line = b.lines().single()
        assertEquals(42_000, line.durationMs)
        assertTrue(photo.contentEquals(runBlocking { b.groups.file(group, line.id, voice = true) }))
    }

    @Test fun aLargePhotoIsShrunkBeforeBluetoothOnly() {
        val a = Phone(asha).withMedia("a"); val b = Phone(dev).withMedia("b")
        sync(a, b); sync(a, b)
        a.meshOn = false
        a.groups.sendItem(group, OfflineItem.Photo(ByteArray(290_000)))
        assertEquals(290_000, server.stored.values.single().size)
        server.online = false
        a.groups.sendItem(group, OfflineItem.Photo(ByteArray(290_000)))
        assertTrue(a.sent.isEmpty())
        a.meshOn = true
        a.groups.offerMine()
        assertEquals(1, a.sent.size)
        b.hears(a); link(a, "a", b, "b")
        assertEquals(9_000, runBlocking { b.groups.file(group, b.lines().single().id, voice = false) }!!.size)
    }

    @Test fun stickersAndPinsCrossAndBadOnesAreRefused() {
        val a = Phone(asha); val b = Phone(dev)
        sync(a, b); sync(a, b)
        server.online = false
        assertTrue(a.groups.sendItem(group, OfflineItem.Sticker("meet_here")))
        now += 1
        assertTrue(a.groups.sendItem(group, OfflineItem.Location(19.07609, -72.877426, "within 8 m")))
        assertFalse(a.groups.sendItem(group, OfflineItem.Sticker("nope")))
        assertFalse(a.groups.sendItem(group, OfflineItem.Location(91.0, 0.0, "")))
        assertFalse(a.groups.sendItem(group, OfflineItem.Voice(photo, 61_001)))
        assertFalse(a.groups.sendItem(group, OfflineItem.Voice(ByteArray(150 * 1024 + 1), 1000)))
        b.hears(a)
        assertEquals(listOf("Meet here", "Location · within 8 m"), b.lines().map { it.preview })
        assertEquals(19_076_090 to -72_877_426, b.lines()[1].latE6 to b.lines()[1].lngE6)
    }

    @Test fun whatTheServerRefusesSaysNotSentUntilRetried() {
        val a = Phone(asha)
        sync(a)
        server.answer = UploadResult.Refused
        a.groups.sendItem(group, OfflineItem.Sticker("bass"))
        assertTrue(a.lines().single().failed && !a.lines().single().uploaded)
        sync(a)
        assertEquals(1, server.uploads.size)
        server.answer = UploadResult.Done
        a.groups.retry(group, a.lines().single().id)
        assertTrue(a.lines().single().uploaded && !a.lines().single().failed)
    }

    /** Asking with another group's key must not bring a file out of this group. */
    @Test fun aFileOnlyLeavesUnderItsOwnGroup() {
        val a = Phone(asha).withMedia("a")
        sync(a)
        a.groups.sendItem(group, OfflineItem.Photo(photo))
        val id = UUID.fromString(a.lines().single().id)
        assertTrue(a.groups.mediaFor(UUID.fromString(group), id) != null)
        assertTrue(a.groups.mediaFor(UUID.randomUUID(), id) == null)
        runBlocking { a.groups.signOut() }
        assertTrue(a.files.all.isEmpty())
    }

    private fun sync(vararg p: Phone) = runBlocking { now += 61_000; p.forEach { it.groups.sync() } }

    @Test fun onePersonOnTwoPhonesIsHeardFromBothAndSeesBoth() {
        val a1 = Phone(asha); val a2 = Phone(asha); val b = Phone(dev)
        sync(a1, a2, b); sync(a1, a2, b)
        assertNotEquals(a1.groups.myPublicKey, a2.groups.myPublicKey)
        server.online = false
        assertTrue(a1.groups.send(group, "From phone one", 2000))
        assertTrue(a2.groups.send(group, "From phone two", 2000))
        b.hears(a1); b.hears(a2); b.hears(a2)
        assertEquals(listOf("From phone one", "From phone two"), b.bodies())
        assertEquals(listOf("Asha", "Asha"), b.groups.lines.value[group]!!.map { it.senderName })
        a2.hears(a1)
        val copy = a2.groups.lines.value[group]!!.first { it.body == "From phone one" }
        assertTrue(copy.mine && copy.uploaded)
        // Each phone sends only what was written on it.
        server.online = true
        sync(a1, a2, b)
        assertEquals(listOf("From phone one", "From phone two"), server.uploads.map { it.body }.sorted())
        sync(a1, a2, b)
        assertEquals(2, server.uploads.size)
    }

    @Test fun aLostPhoneIsShutOutAndTheKeyChanges() {
        val a1 = Phone(asha); val lost = Phone(asha); val b = Phone(dev)
        sync(a1, lost, b); sync(a1, lost, b)
        assertTrue(runBlocking { a1.groups.removeDevice(lost.groups.myPublicKey) })
        sync(b); now += 300_000; sync(b)
        assertTrue(a1.groups.send(group, "New key", 2000))
        b.hears(a1)
        assertEquals(listOf("New key"), b.bodies())
        // The lost phone still has the old key while it has no internet, but nobody accepts it and it can't read the new one.
        lost.hears(a1)
        assertTrue(lost.bodies().isEmpty())
        assertTrue(lost.groups.send(group, "Pretending", 2000))
        b.hears(lost)
        assertEquals(listOf("New key"), b.bodies())
        // Back online it clears itself and stays out.
        now += 300_000; sync(lost)
        assertTrue(lost.groups.removed.value)
        assertFalse(lost.groups.canChatOffline(group))
        assertTrue(lost.files.all.keys.none { it.startsWith("group_") || it.startsWith("messages_") })
        sync(lost)
        assertFalse(lost.groups.canChatOffline(group))
    }

    @Test fun signingOutClearsThisPhoneAndLeavesTheOtherOne() = runBlocking<Unit> {
        val a1 = Phone(asha); val a2 = Phone(asha)
        sync(a1, a2)
        a1.groups.send(group, "hi", 2000)
        a1.groups.signOut()
        assertEquals(listOf(a2.groups.myPublicKey), server.keys[asha])
        assertTrue(a1.files.all.isEmpty() && a1.bodies().isEmpty() && !a1.groups.canChatOffline(group))
        a1.groups.sync()
        assertTrue("nothing comes back while signing out", a1.files.all.isEmpty())
        assertEquals(1L, server.epoch)
        // The next person on this phone gets their own key and none of the old chat.
        a1.user = dev
        sync(a1)
        assertTrue(a1.groups.canChatOffline(group) && a1.bodies().isEmpty())
        assertNotEquals(server.keys[asha], server.keys[dev])
    }

    @Test fun signingOutWithNoInternetStillClears() = runBlocking<Unit> {
        val a = Phone(asha)
        sync(a)
        server.online = false
        a.groups.signOut()
        assertTrue(a.files.all.isEmpty())
    }

    @Test fun anotherAccountNeverSeesTheOldOnesData() {
        val a = Phone(asha)
        sync(a)
        a.groups.send(group, "private", 2000)
        val old = a.groups.myPublicKey
        a.user = dev // the sign-in expired and someone else signed in, with no sign-out in between
        assertFalse(a.groups.canChatOffline(group))
        sync(a)
        assertNotEquals(old, a.groups.myPublicKey)
        a.groups.open(group)
        assertTrue(a.bodies().isEmpty())
    }

    @Test fun messagesSurviveARestartEvenBeforeTheSignInLoads() {
        val a = Phone(asha); val b = Phone(dev)
        sync(a, b); sync(a, b)
        a.groups.send(group, "before restart", 2000)
        a.user = null; server.online = false
        a.groups = a.open()
        a.groups.open(group)
        assertEquals(listOf("before restart"), a.bodies())
        b.groups.send(group, "reply", 2000)
        a.hears(b)
        assertEquals(listOf("before restart", "reply"), a.bodies())
        assertTrue(a.groups.send(group, "still me", 2000))
        a.user = asha; server.online = true
        sync(a)
        assertEquals(listOf("before restart", "still me"), server.uploads.map { it.body })
    }

    @Test fun uploadsWaitWhenTheServerIsBusyAndStopWhenRefused() {
        val a = Phone(asha)
        sync(a)
        a.groups.send(group, "one", 2000)
        server.answer = UploadResult.Later
        sync(a); sync(a)
        assertEquals(2, server.uploads.size)
        server.answer = UploadResult.Refused
        sync(a); sync(a)
        assertEquals(3, server.uploads.size)
        assertEquals(listOf("one"), a.bodies())
    }

    @Test fun leavingAGroupForgetsIt() {
        val a = Phone(asha)
        sync(a)
        assertTrue(a.groups.canChatOffline(group))
        server.members.remove(asha)
        sync(a)
        assertFalse(a.groups.canChatOffline(group))
    }

    @Test fun keysSavedByTheOldVersionStillWork() {
        // Written by versionCode 26: one key per member, no owner file.
        val files = Files()
        val seed = ByteArray(32) { (100 + it).toByte() }
        val pk = Base64.getEncoder().encodeToString(Ed25519.publicKey(seed))
        files.all["account_seed"] = seed
        files.all["group_$group"] = """{"groupId":"$group","epochs":[{"epoch":1,"key":"${server.secret(1)}"}],"members":[{"userId":"$asha","name":"Asha","publicKey":"$pk"}]}""".encodeToByteArray()
        files.all["messages_$group"] = """[{"id":"${UUID.randomUUID()}","groupId":"$group","senderUserId":"$asha","senderName":"You","body":"old","sentAtMs":1,"mine":true}]""".encodeToByteArray()
        val a = Phone(asha, files)
        assertEquals(pk, a.groups.myPublicKey)
        assertTrue(a.groups.canChatOffline(group))
        val m = OfflineGroupProtocol.seal(UUID.fromString(group), 1, ByteArray(32) { 1 }, UUID.randomUUID(), UUID.fromString(asha), now, "hello", seed)
        a.groups.received(m, now, 7)
        assertEquals(listOf("old", "hello"), a.bodies())
        sync(a)
        assertTrue("messages from before stay on the phone", server.uploads.isEmpty())
    }

    @Test fun aNewMessageIsAnnouncedWithItsGroupButMyOwnIsNot() {
        val a1 = Phone(asha); val a2 = Phone(asha); val b = Phone(dev)
        assertFalse(b.groups.ready.value)
        sync(a1, a2, b); sync(a1, a2, b)
        assertTrue(b.groups.ready.value)
        assertEquals("Front left", b.groups.known().single().name)
        val news = mutableListOf<OfflineArrival>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { b.groups.arrived.collect { news += it } }
        scope.launch { a2.groups.arrived.collect { news += it } }
        a1.groups.send(group, "At the bar", 2000)
        b.hears(a1); b.hears(a1); a2.hears(a1)
        assertEquals(listOf(OfflineArrival(group, "Front left", "Asha", "At the bar")), news)
        scope.cancel()
    }

    @Test fun aMessageWrittenBeforeTheAppWasClosedIsHandedOverAfterwards() {
        val a = Phone(asha); val b = Phone(dev)
        sync(a, b); sync(a, b)
        server.online = false
        a.reaches = false
        a.groups.send(group, "Anyone near?", 2000)
        assertFalse(a.groups.lines.value.getValue(group).single().handedOver)
        a.sent.clear()
        a.groups = a.open()
        assertTrue(a.groups.ready.value)
        a.groups.offerMine(); a.groups.offerMine()
        assertEquals(1, a.sent.size)
        b.hears(a)
        assertEquals(listOf("Anyone near?"), b.bodies())
        a.groups.phoneConnected()
        assertTrue(a.groups.lines.value.getValue(group).single().handedOver)
    }
}
