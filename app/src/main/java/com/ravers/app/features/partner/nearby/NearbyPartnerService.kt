package com.ravers.app.features.partner.nearby

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.ChatMessage
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.model.isUuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/** The encrypted Bluetooth links under Nearby Partner. */
interface NearbyRadio {
    fun start(ear: NearbyEar): Boolean
    fun stop()
    /** False when the other phone is out of reach. */
    fun send(data: ByteArray, link: String): Boolean
}

/** Called on the main thread. */
interface NearbyEar {
    /** Ready to talk. A hello on this link must be signed over [proof]. May come twice for one link. */
    fun opened(link: String, proof: String)
    fun received(link: String, data: ByteArray)
    fun closed(link: String)
}

interface NearbyFiles {
    fun load(): NearbyLedger
    fun save(ledger: NearbyLedger)
    /** Keeps the photo from a card; returns what a portrait can show, or null when it isn't a photo. */
    fun savePhoto(uid: String, jpeg: ByteArray): String?
    /** My photo made small enough to send over Bluetooth. */
    fun smallPhoto(photo: ByteArray): ByteArray?
}

enum class NearbyAccess { Ready, NotAllowed, Off }

/**
 * Nearby Partner: ravers at the same party find, like and message each other phone to phone. The twin of iOS
 * NearbyPartnerService.swift; change both together. Off until "Visible nearby" is on, and only while the app is
 * open. A card holds a name, city, short bio, music taste and a small photo, and is signed with this phone's key.
 * All state is touched on the main thread.
 */
class NearbyPartnerService(
    userID: String,
    identity: () -> NearbySigning,
    private val radio: NearbyRadio,
    private val files: NearbyFiles,
    private val scope: CoroutineScope,
    private val now: () -> Instant = { Clock.System.now() },
    private val rememberVisible: (Boolean) -> Unit = {},
) : NearbyEar {
    private val me = userID.lowercase()
    private val identity by lazy(identity)
    val publicKey: String get() = identity.publicKey

    var ravers by mutableStateOf<List<NearbyRaver>>(emptyList())
        private set
    var ledger by mutableStateOf(NearbyLedger())
        private set
    var isVisible by mutableStateOf(false)
        private set
    var isOnline by mutableStateOf(true)
        private set
    var isRunning by mutableStateOf(false)
        private set
    var access by mutableStateOf(NearbyAccess.Ready)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    // Set by MatchStore.
    var onMatch: (RaverProfile) -> Unit = {}
    var onOnline: () -> Unit = {}
    /** May this person chat with me? The Boolean says whether the server confirmed their key. */
    var canChat: (uid: String, verified: Boolean) -> Boolean = { _, _ -> false }
    /** Someone met nearby turned out not to own the account they claimed. */
    var onImpostor: (String) -> Unit = {}
    /** A phone said hello whose key the server hasn't confirmed; fetch keys when online. */
    var onNeedKeys: () -> Unit = {}

    private var active = false
    private var card = NearbyEnvelope(NearbyEnvelope.HELLO)

    private class Peer(var proof: String) {
        var uid: String? = null
        var key: String? = null
        /** It failed a check: nothing more is read from it until it connects again. */
        var refused = false
    }
    private val peers = LinkedHashMap<String, Peer>()

    /** Reads what was kept from before. Call once, before anything else. */
    fun open(saved: NearbyLedger = files.load()) {
        ledger = saved
        saved.card?.let { card = it }
    }

    fun close() {
        active = false
        follow()
    }

    fun showMe(on: Boolean) {
        if (isVisible == on) return
        isVisible = on
        rememberVisible(on)
        problem = null
        follow()
    }

    /** [active] is the app on screen. */
    fun update(active: Boolean, access: NearbyAccess) {
        this.active = active
        this.access = access
        follow()
    }

    fun online(now: Boolean) {
        val cameBack = now && !isOnline
        isOnline = now
        if (cameBack) onOnline()
    }

    private fun follow() {
        val should = isVisible && active && access == NearbyAccess.Ready
        if (should == isRunning) return
        if (should) {
            isRunning = radio.start(this)
            problem = if (isRunning) null else "Couldn't turn on nearby. Switch Bluetooth off and on, then try again."
        } else {
            isRunning = false
            radio.stop()
            peers.clear()
            ravers = emptyList()
        }
    }

    // ───────────────────────── My card ─────────────────────────

    /** The card other phones see. */
    fun setCard(card: NearbyEnvelope) {
        this.card = card.copy(uid = me)
        if (ledger.card != this.card) save(ledger.copy(card = this.card))
        for (link in peers.keys.toList()) sendHello(link)
    }

    private fun sendHello(link: String) {
        val peer = peers[link]?.takeIf { !it.refused } ?: return
        val hello = card.copy(uid = me, pk = identity.publicKey)
        send(hello.copy(sig = identity.sign(hello.helloText(peer.proof)) ?: return), link)
    }

    private fun sendLike(uid: String, link: String) {
        val like = NearbyEnvelope(NearbyEnvelope.LIKE, uid = me, to = uid)
        send(like.copy(sig = identity.sign(like.likeText()) ?: return), link)
    }

    private fun send(envelope: NearbyEnvelope, link: String) = radio.send(envelope.encoded(), link)

    // ───────────────────────── Actions ─────────────────────────

    /** True when a chat with this person can go phone to phone right now (proven and allowed). */
    fun isConnected(uid: String) = link(uid) != null && canChat(uid, isVerified(uid))

    fun isVerified(uid: String) = ravers.firstOrNull { it.id == uid }?.verified == true

    fun like(uid: String) {
        if (uid in ledger.blocked) return
        val profile = ravers.firstOrNull { it.id == uid }?.profile
        ledger = ledger.copy(
            likesSent = ledger.likesSent + uid, unsyncedLikes = ledger.unsyncedLikes + uid,
            profiles = if (profile == null) ledger.profiles else ledger.profiles + (uid to profile),
        )
        link(uid)?.let { sendLike(uid, it) }
        checkMatch(uid)
        save()
    }

    fun markLikeSynced(uid: String) = save(ledger.copy(unsyncedLikes = ledger.unsyncedLikes - uid))

    /** Sends a chat message phone to phone. True when it went out. */
    fun send(text: String, id: String, uid: String, at: Instant): Boolean {
        val link = link(uid) ?: return false
        if (!canChat(uid, isVerified(uid))) return false
        // Whole seconds, so both phones sign and check the same time.
        val message = NearbyEnvelope(NearbyEnvelope.MESSAGE, uid = me, to = uid, id = id.lowercase(), text = text, at = at.epochSeconds.toDouble())
        if (!send(message.copy(sig = identity.sign(message.messageText()) ?: return false), link)) return false
        append(ChatMessage(id.lowercase(), uid, text, true, at))
        save(ledger.copy(unsyncedMine = ledger.unsyncedMine + id.lowercase()))
        return true
    }

    fun markSynced(id: String) { if (id.lowercase() in ledger.unsyncedMine) save(ledger.copy(unsyncedMine = ledger.unsyncedMine - id.lowercase())) }

    fun block(uid: String) {
        ledger = ledger.copy(
            blocked = ledger.blocked + uid, matchedAt = ledger.matchedAt - uid, messages = ledger.messages - uid,
            likesSent = ledger.likesSent - uid, unsyncedLikes = ledger.unsyncedLikes - uid,
        )
        drop(uid)
        save()
    }

    fun forget(uid: String) = save(ledger.copy(matchedAt = ledger.matchedAt - uid, messages = ledger.messages - uid))

    /** Everyone whose keys are worth asking the server for (up to 100). */
    fun keyLookupIDs(extra: List<String>): List<String> =
        (ravers.map { it.id } + ledger.matchedAt.keys + ledger.pinnedKeys.keys + extra.map { it.lowercase() }.filter(::isUuid))
            .toSortedSet().minus(me).minus(ledger.blocked).take(100)

    /**
     * Server keys for [uids] (an id missing from [keys] has none). Confirms people met nearby and drops anyone
     * whose key doesn't belong to the account they claimed.
     */
    fun updateKnownKeys(keys: Map<String, List<String>>, uids: List<String>) {
        for (uid in uids.map { it.lowercase() }) {
            val real = keys[uid].orEmpty()
            ledger = ledger.copy(knownKeys = if (real.isEmpty()) ledger.knownKeys - uid else ledger.knownKeys + (uid to real))
            if (real.isEmpty()) continue
            val pinned = ledger.pinnedKeys[uid]
            ledger = ledger.copy(pinnedKeys = ledger.pinnedKeys - uid)
            if (pinned != null && pinned !in real) {
                // The phone we met nearby wasn't really them: undo what it did here.
                ledger = ledger.copy(likesReceived = ledger.likesReceived - uid, profiles = ledger.profiles - uid)
                if (uid in ledger.matchedAt) { forget(uid); onImpostor(uid) }
            }
            val theirs = peers.values.filter { it.uid == uid }
            if (theirs.isEmpty()) continue
            if (theirs.all { it.key in real }) ravers = ravers.map { if (it.id == uid) it.copy(verified = true) else it } else drop(uid)
        }
        save()
    }

    // ───────────────────────── From the radio ─────────────────────────

    override fun opened(link: String, proof: String) {
        val peer = peers[link]
        if (peer == null || peer.proof != proof) peers[link] = Peer(proof)
        sendHello(link)
    }

    override fun closed(link: String) {
        val uid = peers.remove(link)?.uid ?: return
        if (peers.values.any { it.uid == uid }) return
        ravers = ravers.map { if (it.id == uid) it.copy(connected = false, lastSeenMs = now().toEpochMilliseconds()) else it }
        // Kept briefly, so the list doesn't flicker when a link drops and comes back.
        scope.launch {
            delay(AWAY_MS)
            ravers = ravers.filterNot { it.id == uid && !it.connected && now().toEpochMilliseconds() - it.lastSeenMs >= AWAY_MS - 5_000 }
        }
    }

    override fun received(link: String, data: ByteArray) {
        val peer = peers[link]?.takeIf { !it.refused } ?: return
        val e = NearbyEnvelope.decode(data) ?: return
        if (e.kind == NearbyEnvelope.HELLO) return hello(e, peer, link)
        val uid = peer.uid ?: return
        val key = peer.key ?: return
        if (uid in ledger.blocked || e.uid?.lowercase() != uid || e.to?.lowercase() != me) return
        if (e.kind == NearbyEnvelope.LIKE) {
            if (!NearbyProof.verify(e.likeText(), e.sig, key)) return
            ledger = ledger.copy(likesReceived = ledger.likesReceived + uid)
            checkMatch(uid)
        } else {
            val id = e.id?.lowercase()?.takeIf(::isUuid) ?: return
            val text = e.text?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2000 } ?: return
            if (!NearbyProof.verify(e.messageText(), e.sig, key) || !canChat(uid, isVerified(uid))) return
            val sentAt = e.at?.let { Instant.fromEpochSeconds(it.toLong()) } ?: now()
            append(ChatMessage(id, uid, text, false, minOf(sentAt, now())))
        }
        save()
    }

    /** Must be signed over this link's proof, by a key that belongs to the claimed account. */
    private fun hello(e: NearbyEnvelope, peer: Peer, link: String) {
        val uid = e.uid?.lowercase()
        val key = e.pk
        if (uid == null || key == null || !isUuid(uid) || uid == me || uid in ledger.blocked || (peer.uid != null && peer.uid != uid) ||
            !NearbyProof.verify(e.helloText(peer.proof), e.sig, key)
        ) return refuse(peer)
        val real = ledger.knownKeys[uid].orEmpty()
        val verified = key in real
        if (!verified) {
            if (real.isNotEmpty() || (ledger.pinnedKeys[uid] ?: key) != key) return refuse(peer)
            if (uid !in ledger.pinnedKeys) save(ledger.copy(pinnedKeys = ledger.pinnedKeys + (uid to key)))
        }
        peer.uid = uid
        peer.key = key
        val profile = RaverProfile(
            id = uid, name = clean(e.name, 40) ?: "Raver", age = 0, distanceKm = 0.0,
            imageName = e.photo?.bytes?.takeIf { it.size <= MAX_PHOTO }?.let { files.savePhoto(uid, it) }.orEmpty(),
            genres = e.genres.orEmpty().take(6).mapNotNull { clean(it, 30) },
            artists = e.artists.orEmpty().take(6).mapNotNull { clean(it, 40) },
            anthem = "", bio = clean(e.bio, 120).orEmpty(), city = clean(e.city, 40),
        )
        ravers = (ravers.filterNot { it.id == uid } + NearbyRaver(profile, true, now().toEpochMilliseconds(), verified)).sortedBy { it.profile.name }
        if (uid in ledger.matchedAt) save(ledger.copy(profiles = ledger.profiles + (uid to profile)))
        // Tell them again in case they missed our like while apart.
        if (uid in ledger.likesSent) sendLike(uid, link)
        if (!verified && isOnline) onNeedKeys()
    }

    private fun refuse(peer: Peer) { peer.refused = true; peer.uid = null; peer.key = null }

    private fun drop(uid: String) {
        peers.values.filter { it.uid == uid }.forEach(::refuse)
        ravers = ravers.filterNot { it.id == uid }
    }

    private fun link(uid: String): String? = peers.entries.firstOrNull { it.value.uid == uid }?.key

    private fun checkMatch(uid: String) {
        val l = ledger
        if (uid !in l.likesSent || uid !in l.likesReceived || uid in l.matchedAt) return
        val profile = l.profiles[uid] ?: ravers.firstOrNull { it.id == uid }?.profile ?: return
        save(l.copy(matchedAt = l.matchedAt + (uid to now().toEpochMilliseconds()), profiles = l.profiles + (uid to profile)))
        onMatch(profile)
    }

    private fun append(message: ChatMessage) {
        val thread = ledger.messages[message.raverID].orEmpty()
        if (thread.any { it.id == message.id }) return
        ledger = ledger.copy(messages = ledger.messages + (message.raverID to (thread + message).sortedBy { it.sentAt }.takeLast(500)))
    }

    private fun save(next: NearbyLedger = ledger) {
        ledger = next
        files.save(next)
    }

    private fun clean(text: String?, max: Int): String? =
        text.orEmpty().filterNot { it.isISOControl() }.trim().take(max).ifEmpty { null }

    companion object {
        const val MAX_PHOTO = 60_000
        private const val AWAY_MS = 45_000L
    }
}
