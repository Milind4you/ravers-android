package com.ravers.app.features.community

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.CommunityGroup
import com.ravers.app.core.model.CommunityPost
import com.ravers.app.core.model.GroupMessage
import com.ravers.app.core.model.GroupSummary
import com.ravers.app.core.model.HiddenPost
import com.ravers.app.core.model.JoinedGroup
import com.ravers.app.core.model.Ride
import com.ravers.app.core.model.RideCreated
import com.ravers.app.core.model.RideMode
import com.ravers.app.core.model.RideRequest
import com.ravers.app.core.model.SquadCreated
import com.ravers.app.core.model.Topic
import com.ravers.app.features.match.ChatItem
import com.ravers.app.features.match.ChatLine
import com.ravers.app.features.match.Delivery
import com.ravers.app.features.match.OutgoingMessage
import com.ravers.app.features.match.SendState
import com.ravers.app.features.match.mergeLines
import com.ravers.app.services.CommunityResult
import com.ravers.app.services.CommunityServicing
import com.ravers.app.services.communityMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import java.util.UUID

const val POST_MAX = 1000
const val CHAT_MAX = 2000
const val PLACE_MAX = 80
const val RIDE_NOTE_MAX = 300
const val SEAT_NOTE_MAX = 200
const val GROUP_NAME_MAX = 40
const val REPORT_MAX = 200

/** State and actions behind the Community tab for one party at a time. */
class CommunityStore(
    private val service: CommunityServicing,
    private val scope: CoroutineScope,
) {
    var party by mutableStateOf<String?>(null)
        private set
    var topic by mutableStateOf<Topic?>(null)
        private set
    var posts by mutableStateOf<List<CommunityPost>>(emptyList())
        private set
    var rides by mutableStateOf<List<Ride>>(emptyList())
        private set
    /** My friends group for this party, if I have one. */
    var squad by mutableStateOf<GroupSummary?>(null)
        private set
    /** Every friends group I am in, for Offline Groups. Null until the server has answered once. */
    var friendGroups by mutableStateOf<List<GroupSummary>?>(null)
        private set
    var moderator by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    /** Plain-words message for the last failure; null when fine. */
    var error by mutableStateOf<String?>(null)
    /** False once a page comes back short, so the screen can stop asking for more. */
    var hasMore by mutableStateOf(true)
        private set

    private val pageSize = 20

    /** Bumped by every load; only the newest load may clear [loading]. */
    private var loadToken = 0

    /** True while [p] is still the party on screen. Late answers for another party are dropped. */
    private fun current(p: String) = p.isEmpty() || party == p

    private fun <T> CommunityResult<T>.value(p: String): T? = when (this) {
        is CommunityResult.Ok -> value
        is CommunityResult.Failed -> { if (current(p)) error = message; null }
    }

    private fun fail(p: String, msg: String) { if (current(p)) error = msg }

    // Board

    suspend fun load(partyId: String) {
        if (party != partyId) {
            party = partyId
            topic = null
            posts = emptyList(); rides = emptyList(); squad = null; moderator = false; hasMore = true; error = null
        }
        val token = ++loadToken
        val t = topic
        loading = true
        try {
            coroutineScope {
                val feed = async { service.feed(partyId, t, null) }
                val ridesCall = async { service.rides(partyId) }
                val groups = async { service.myGroups() }
                val mod = async { service.isModerator(partyId) }
                val feedR = feed.await()
                val ridesR = ridesCall.await()
                val groupsR = groups.await()
                val modR = mod.await()
                if (!current(partyId) || token != loadToken) return@coroutineScope
                var failure: String? = null
                // A chip picked while this load ran owns the feed; its own fetch decides posts and hasMore.
                if (topic == t) when (feedR) {
                    is CommunityResult.Ok -> { posts = feedR.value; hasMore = feedR.value.size >= pageSize }
                    is CommunityResult.Failed -> failure = feedR.message
                }
                when (ridesR) {
                    is CommunityResult.Ok -> rides = ridesR.value
                    is CommunityResult.Failed -> failure = failure ?: ridesR.message
                }
                when (groupsR) {
                    is CommunityResult.Ok -> squad = groupsR.value.firstOrNull { it.kind == "squad" && it.partyId == partyId }
                    is CommunityResult.Failed -> failure = failure ?: groupsR.message
                }
                moderator = (modR as? CommunityResult.Ok)?.value == true
                error = failure
            }
        } finally {
            if (token == loadToken) loading = false
        }
    }

    suspend fun refresh() { party?.let { load(it) } }

    /** Picks a topic chip (null is All). The list resets and page 1 of that topic is fetched. */
    fun selectTopic(t: Topic?) {
        val p = party ?: return
        if (t == topic) return
        topic = t
        posts = emptyList()
        hasMore = true
        loading = true
        scope.launch {
            try { refreshFeed(p) } finally { if (current(p) && topic == t) loading = false }
        }
    }

    suspend fun loadMore() {
        val p = party ?: return
        val t = topic
        val oldest = posts.minByOrNull { it.createdAt }?.createdAt ?: return
        if (!hasMore) return
        when (val r = service.feed(p, t, oldest)) {
            is CommunityResult.Ok -> {
                if (!current(p) || topic != t) return
                val known = posts.mapTo(HashSet()) { it.id }
                posts = posts + r.value.filter { it.id !in known }
                hasMore = r.value.size >= pageSize
            }
            is CommunityResult.Failed -> fail(p, r.message)
        }
    }

    private fun invalid(): CommunityResult.Failed = CommunityResult.Failed("INVALID", communityMessage("UNKNOWN"))

    /**
     * Posts to the party board. The feed is reloaded on success. A failure is returned to the sheet that asked
     * and does not touch [error].
     */
    suspend fun post(topic: Topic, body: String): CommunityResult<Unit> {
        val p = party ?: return invalid()
        val clean = body.trim()
        if (clean.isEmpty() || clean.length > POST_MAX) return invalid()
        return when (val r = service.post(UUID.randomUUID().toString(), p, topic, clean)) {
            is CommunityResult.Ok -> { refreshFeed(p); CommunityResult.Ok(Unit) }
            is CommunityResult.Failed -> r
        }
    }

    private suspend fun refreshFeed(p: String) {
        val t = topic
        val r = service.feed(p, t, null)
        if (!current(p) || topic != t) return
        when (r) {
            is CommunityResult.Ok -> { posts = r.value; hasMore = r.value.size >= pageSize }
            is CommunityResult.Failed -> error = r.message
        }
    }

    /** Heart flips and the count moves at once; both go back if the server says no. */
    fun toggleLike(id: String) {
        val p = party ?: return
        val before = posts.firstOrNull { it.id == id } ?: return
        val flipped = before.copy(liked = !before.liked, likes = maxOf(0, before.likes + if (before.liked) -1 else 1))
        replacePost(flipped)
        scope.launch {
            val r = service.toggleLike(id)
            if (r is CommunityResult.Failed && current(p)) {
                error = r.message
                posts.firstOrNull { it.id == id }?.let { cur ->
                    replacePost(cur.copy(liked = before.liked, likes = before.likes))
                }
            }
        }
    }

    private fun replacePost(p: CommunityPost) { posts = posts.map { if (it.id == p.id) p else it } }

    fun delete(id: String) {
        val p = party ?: return
        scope.launch {
            if (service.deletePost(id).value(p) != null && current(p)) posts = posts.filterNot { it.id == id }
        }
    }

    /** Sends a report and waits for the server. Returns null when it worked, else a plain-words problem. */
    suspend fun report(id: String, reason: String): String? {
        val p = party ?: return communityMessage("UNKNOWN")
        val clean = reason.trim().take(REPORT_MAX)
        return when (val r = service.report(id, clean)) {
            is CommunityResult.Ok -> { if (r.value && current(p)) posts = posts.filterNot { it.id == id }; null }
            is CommunityResult.Failed -> r.message
        }
    }

    /** Hidden posts across every party, for the super admin's moderation list. */
    suspend fun hiddenPosts(): CommunityResult<List<HiddenPost>> = service.hiddenPosts(null)

    /** Puts a hidden post back (its reports are cleared). Returns null when it worked, else a plain-words problem. */
    suspend fun unhide(id: String): String? = when (val r = service.hide(id, false)) {
        is CommunityResult.Ok -> null
        is CommunityResult.Failed -> r.message
    }

    /** Hides (or shows) a post and waits for the server. Returns null when it worked, else a plain-words problem. */
    suspend fun hide(id: String, hidden: Boolean): String? {
        val p = party ?: return communityMessage("UNKNOWN")
        return when (val r = service.hide(id, hidden)) {
            is CommunityResult.Ok -> {
                if (current(p)) { if (hidden) posts = posts.filterNot { it.id == id } else refreshFeed(p) }
                null
            }
            is CommunityResult.Failed -> r.message
        }
    }

    // Rides

    suspend fun offerRide(
        mode: RideMode, from: String, departAt: Instant, seats: Int, costShare: Int, note: String,
    ): CommunityResult<RideCreated> {
        val p = party ?: return invalid()
        val place = from.trim()
        if (place.isEmpty() || place.length > PLACE_MAX || note.trim().length > RIDE_NOTE_MAX) return invalid()
        if (seats !in 1..8 || costShare !in 0..50_000) return invalid()
        val r = service.offerRide(p, mode, place, departAt, seats, costShare, note.trim())
        if (r is CommunityResult.Ok) refreshRides(p)
        return r
    }

    private suspend fun refreshRides(p: String) {
        val r = service.rides(p)
        if (r is CommunityResult.Ok && current(p)) rides = r.value
    }

    /**
     * Each ride action returns its job, so the screen can keep a button busy until the server has answered.
     * A failure goes to [onFailure] (the screen shows it where the user tapped) and not to [error]; a success
     * clears any older [error].
     */
    private fun rideAction(p: String, onFailure: (String) -> Unit, call: suspend () -> CommunityResult<*>): Job =
        scope.launch {
            when (val r = call()) {
                is CommunityResult.Ok -> { if (current(p)) error = null; refreshRides(p) }
                is CommunityResult.Failed -> if (current(p)) { onFailure(r.message); refreshRides(p) }
            }
        }

    fun askToJoin(rideId: String, note: String = "", onFailure: (String) -> Unit = {}): Job? {
        val p = party ?: return null
        return rideAction(p, onFailure) { service.requestSeat(rideId, note.trim().take(SEAT_NOTE_MAX)) }
    }

    fun cancelRequest(rideId: String, onFailure: (String) -> Unit = {}): Job? {
        val p = party ?: return null
        return rideAction(p, onFailure) { service.cancelSeat(rideId) }
    }

    fun answer(rideId: String, riderId: String, accept: Boolean, onFailure: (String) -> Unit = {}): Job? {
        val p = party ?: return null
        return rideAction(p, onFailure) { service.answerSeat(rideId, riderId, accept) }
    }

    fun closeRide(rideId: String, open: Boolean, onFailure: (String) -> Unit = {}): Job? {
        val p = party ?: return null
        return rideAction(p, onFailure) { service.closeRide(rideId, open) }
    }

    /** Pending and accepted requests on a ride of mine. */
    suspend fun rideRequests(rideId: String): CommunityResult<List<RideRequest>> = service.rideRequests(rideId)

    // Groups

    /** The chat for a group or ride, with its own polling and send state. */
    fun chat(groupId: String): GroupChatStore = GroupChatStore(groupId, service, scope)

    suspend fun createSquad(name: String): CommunityResult<SquadCreated> {
        val p = party ?: return invalid()
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > GROUP_NAME_MAX) return invalid()
        val r = service.createSquad(clean, p)
        if (r is CommunityResult.Ok) refreshSquad(p)
        return r
    }

    /** Reads [friendGroups]. A failure keeps the list as it was and comes back in plain words. */
    suspend fun loadFriendGroups(): String? = when (val r = service.myGroups()) {
        is CommunityResult.Ok -> { friendGroups = r.value.filter { it.kind == "squad" }; null }
        is CommunityResult.Failed -> r.message
    }

    /** A friends group that is not about one party (Offline Groups), as on iPhone. */
    suspend fun createGroup(name: String): CommunityResult<SquadCreated> {
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > GROUP_NAME_MAX) return invalid()
        return service.createSquad(clean, null)
    }

    /** Joins by invite code. A failure comes back to the screen that asked; it does not touch [error]. */
    suspend fun join(code: String): CommunityResult<JoinedGroup> {
        val p = party
        val clean = parseInviteCode(code)
            ?: return CommunityResult.Failed("INVITE_INVALID", communityMessage("INVITE_INVALID"))
        val r = service.joinGroup(clean)
        if (r is CommunityResult.Ok && p != null) refreshSquad(p)
        return r
    }

    /** Members and invite code for a group I am in. */
    suspend fun group(groupId: String): CommunityResult<CommunityGroup> = service.group(groupId)

    /** Leaves a group and waits for the server. Returns null when it worked, else a plain-words problem. */
    suspend fun leaveGroup(groupId: String): String? = when (val r = service.leaveGroup(groupId)) {
        is CommunityResult.Ok -> { if (squad?.id == groupId) squad = null; null }
        is CommunityResult.Failed -> r.message
    }

    private suspend fun refreshSquad(p: String) {
        val r = service.myGroups()
        if (r is CommunityResult.Ok && current(p)) {
            squad = r.value.firstOrNull { it.kind == "squad" && it.partyId == p }
        }
    }
}

private fun serverChatLine(m: GroupMessage): ChatLine {
    val item = when (m.kind) {
        "image" -> ChatItem.Photo
        "voice" -> ChatItem.Voice(m.durationMs ?: 0)
        "sticker" -> ChatItem.Sticker(m.sticker.orEmpty())
        "location" -> if (m.lat != null && m.lng != null) ChatItem.Location(m.lat, m.lng) else null
        else -> null
    }
    val text = if (item == null) m.preview else m.body.orEmpty()
    return ChatLine(m.id, text, m.isMine, if (m.isMine) "You" else m.sender.name, m.sentAt ?: m.createdAt, delivery = Delivery.Server, item = item)
}

/** One group or ride chat: polled messages plus optimistic sends that never lose what was typed. */
class GroupChatStore(
    private val groupId: String,
    private val service: CommunityServicing,
    private val scope: CoroutineScope,
) {
    var messages by mutableStateOf<List<GroupMessage>>(emptyList())
        private set
    var outbox by mutableStateOf<List<OutgoingMessage>>(emptyList())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** True once the server says this group is gone or I am not in it; polling should stop. */
    var unreachable by mutableStateOf(false)
        private set

    val lines: List<ChatLine>
        get() = mergeLines(
            messages.map(::serverChatLine),
            outbox,
        )

    suspend fun load() {
        when (val r = service.messages(groupId, null)) {
            is CommunityResult.Ok -> {
                val ids = r.value.mapTo(HashSet()) { it.id }
                messages = r.value.sortedBy { it.createdAt }
                outbox = outbox.filterNot { it.id in ids }
                error = null
                unreachable = false
            }
            is CommunityResult.Failed -> { error = r.message; unreachable = r.code == "NOT_MEMBER" || r.code == "NOT_FOUND" }
        }
    }

    fun send(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > CHAT_MAX) return false
        val item = OutgoingMessage(UUID.randomUUID().toString(), clean, Clock.System.now(), SendState.Sending)
        outbox = outbox + item
        scope.launch { deliver(item) }
        return true
    }

    fun retry(messageId: String) {
        val item = outbox.firstOrNull { it.id == messageId && it.state == SendState.Failed } ?: return
        setState(item.id, SendState.Sending)
        scope.launch { deliver(item) }
    }

    private suspend fun deliver(item: OutgoingMessage) {
        try {
            when (val r = service.send(groupId, item.id, item.text)) {
                is CommunityResult.Ok -> load()
                is CommunityResult.Failed -> { error = r.message; setState(item.id, SendState.Failed) }
            }
        } catch (e: CancellationException) {
            setState(item.id, SendState.Failed)
            throw e
        }
    }

    private fun setState(id: String, state: SendState) {
        outbox = outbox.map { if (it.id == id) it.copy(state = state) else it }
    }
}
