package com.ravers.app.features.match

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.core.model.ChatMessage
import com.ravers.app.core.model.EventChatMessage
import com.ravers.app.core.model.EventChatRoom
import com.ravers.app.core.model.PartnerMatch
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.core.model.SampleSocialHistory
import com.ravers.app.core.model.isUuid
import com.ravers.app.core.supabase.SupabaseProvider
import com.ravers.app.features.partner.nearby.ChatLink
import com.ravers.app.features.partner.nearby.NearbyPartnerService
import com.ravers.app.services.SocialException
import com.ravers.app.services.SocialService
import com.ravers.app.services.SocialServicing
import com.ravers.app.services.isTransientNetworkError
import io.github.jan.supabase.exceptions.HttpRequestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/** One part of a refresh that failed: what the raver reads about it, and why it failed. */
internal class RefreshFailure(val message: String, val error: Throwable)

/**
 * What the raver reads after a refresh, or null when every part loaded. When every part failed for
 * want of a connection, one line says so; other problems keep a line each.
 */
internal fun refreshNotice(failures: List<RefreshFailure>): String? = when {
    failures.isEmpty() -> null
    failures.all { it.error is HttpRequestException || it.error is IOException } -> "No connection. Try again when you have signal."
    else -> failures.joinToString(" ") { it.message }
}

/**
 * Partner discovery, matches and direct chat.
 *
 * Background refreshes ([load]) never block the user: swipes and sends are optimistic and run
 * independently of polling. Only the very first load is meant to show loading UI
 * (see [hasCompletedFirstLoad]). All state is touched on the main thread.
 */
class MatchStore(
    userID: String? = null,
    private val scope: CoroutineScope,
    private val service: SocialServicing = SocialService(userID),
    private val now: () -> Instant = { Clock.System.now() },
    private val defaults: SharedPreferences? = null,
) {
    var candidates by mutableStateOf<List<RaverProfile>>(emptyList())
        private set
    var records by mutableStateOf<List<PartnerMatch>>(emptyList())
        private set
    var messages by mutableStateOf<Map<String, List<ChatMessage>>>(emptyMap())
        private set
    /** Messages written here that the server hasn't confirmed, per raver id. */
    var outbox by mutableStateOf<Map<String, List<OutgoingMessage>>>(emptyMap())
        private set
    var isLoading by mutableStateOf(false)
        private set
    /** False until the first load finishes (successfully or not). Only then is loading UI shown. */
    var hasCompletedFirstLoad by mutableStateOf(false)
        private set
    var isUpdating by mutableStateOf(false)
        private set
    /** Discovery / match-list problems. */
    var errorMessage by mutableStateOf<String?>(null)
        private set
    /** Direct-chat refresh problems (kept separate so discovery errors don't leak into a chat). */
    var threadError by mutableStateOf<String?>(null)
        private set
    var lastMatch by mutableStateOf<RaverProfile?>(null)
    var notice by mutableStateOf<String?>(null)

    private var dismissedDemoIDs: Set<String> = emptySet()
    private var hasLoaded = false
    private val cacheKey: String? = userID?.let { "raverse.demo-social.${it.lowercase()}" }
    private val blockedKey: String? = userID?.let { "raverse.blocked.${it.lowercase()}" }
    private val usesCloudHistory = userID != null
    private var sampleHistoryLoaded = userID == null
    private var sampleRevision = 0

    /** Serialises full reloads; background polls skip while one is running. */
    private val loadMutex = Mutex()
    /** Serialises every read-modify-write of the sample history (it is revisioned server-side). */
    private val historyMutex = Mutex()
    /** Cards swiped away whose swipe is still being recorded. */
    private val pendingSwipeIDs = mutableSetOf<String>()
    /** Live people swiped this session, so a poll that raced the swipe can't put them back. */
    private val swipedLiveIDs = mutableSetOf<String>()
    /** Matches ended here, so a poll that raced the unmatch can't restore them. */
    private val endedMatchIDs = mutableSetOf<String>()
    /** People reported and blocked on this device. There is no backend for reports yet. */
    private var blockedIDs: Set<String> = blockedKey?.let { defaults?.getStringSet(it, null)?.toSet() } ?: emptySet()

    init {
        val key = cacheKey
        val raw = if (key != null) defaults?.getString(key, null) else null
        if (raw != null) {
            runCatching { SupabaseProvider.json.decodeFromString(SampleSocialHistory.serializer(), raw) }
                .getOrNull()?.let { applySampleHistory(it) }
        }
        showSamples()
    }

    val matches: List<RaverProfile> get() = records.map { it.raver }
    /** Real (non-sample) matches. The one crew count shown on Partner and Profile. */
    val crewCount: Int get() = records.count { !it.raver.isDemo }
    val hasCandidates: Boolean get() = candidates.isNotEmpty()
    val topCandidate: RaverProfile? get() = candidates.firstOrNull()
    val isBusy: Boolean get() = isLoading || isUpdating
    val isSending: Boolean get() = outbox.values.any { list -> list.any { it.state == SendState.Sending } }
    val showingSamples: Boolean get() = candidates.firstOrNull()?.isDemo == true
    val samplesSavedToAccount: Boolean get() = usesCloudHistory

    fun match(raver: RaverProfile): PartnerMatch? = records.firstOrNull { it.raver.id == raver.id }
    fun chatUnlockDate(raver: RaverProfile): Instant? = match(raver)?.chatUnlocksAt

    fun canChat(raver: RaverProfile, at: Instant? = null): Boolean {
        if (raver.isDemo && !sampleHistoryLoaded) return false
        val unlock = chatUnlockDate(raver) ?: return false
        return unlock <= (at ?: now())
    }

    fun isMatched(raver: RaverProfile) = match(raver) != null

    private fun isHidden(raver: RaverProfile) =
        raver.id in pendingSwipeIDs || raver.id in swipedLiveIDs || raver.id in blockedIDs || isMatched(raver)

    /** Background refresh. Returns immediately if a load is already running. */
    suspend fun load() {
        if (loadMutex.isLocked) return
        loadMutex.withLock { reload() }
    }

    /** User-initiated refresh (pull-to-refresh, retry): waits for any running load, then reloads. */
    suspend fun refresh() = loadMutex.withLock { reload() }

    private suspend fun reload() {
        isLoading = true
        try {
            val failures = mutableListOf<RefreshFailure>()
            // Restore each source independently. A failed discovery request must not
            // prevent saved matches or the original countdown from being restored.
            if (usesCloudHistory) {
                try {
                    historyMutex.withLock {
                        val saved = service.sampleHistory()
                        if (saved != null) {
                            sampleRevision = saved.revision
                            applySampleHistory(saved.history)
                        } else {
                            val local = sampleHistory()
                            if (local.matches.isNotEmpty() || local.dismissedIDs.isNotEmpty() || local.messages.isNotEmpty()) {
                                // Upload the old per-account cache once, keeping its dates.
                                val uploaded = service.saveSampleHistory(local, 0)
                                sampleRevision = uploaded.revision
                                applySampleHistory(uploaded.history)
                            } else {
                                sampleRevision = 0
                                applySampleHistory(SampleSocialHistory())
                            }
                        }
                        sampleHistoryLoaded = true
                        saveDemoHistory()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logFailure("sample history", e)
                    sampleHistoryLoaded = false
                    candidates = candidates.filterNot { it.isDemo }
                    failures += RefreshFailure("Couldn't restore your saved sample connections. Retry before swiping.", e)
                }
            }
            try {
                apply(service.matches())
                hasLoaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logFailure("matches", e)
                failures += RefreshFailure("Couldn't refresh your matches. Please retry.", e)
            }
            try {
                val people = service.candidates().filterNot { isHidden(it) }
                if (people.isEmpty()) showSamples() else candidates = mergeCandidates(people)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logFailure("candidates", e)
                failures += RefreshFailure("Live discovery couldn't load. Please retry.", e)
                if (candidates.isEmpty()) showSamples()
            }
            errorMessage = refreshNotice(failures)
        } finally {
            isLoading = false
            hasCompletedFirstLoad = true
        }
    }

    /** Keeps the current deck order for people still available and appends new ones, so a poll never reshuffles the deck. */
    private fun mergeCandidates(live: List<RaverProfile>): List<RaverProfile> {
        val byID = live.associateBy { it.id }
        val kept = candidates.mapNotNull { byID[it.id] }
        val keptIDs = kept.mapTo(HashSet()) { it.id }
        return kept + live.filter { it.id !in keptIDs }
    }

    private fun apply(live: List<PartnerMatch>) {
        val visible = live.filter { it.id !in endedMatchIDs && it.raver.id !in blockedIDs }
        if (hasLoaded) {
            // A match made nearby was announced when it happened.
            visible.firstOrNull { pair -> records.none { it.id == pair.id || it.id == NEARBY + pair.raver.id } }?.let { lastMatch = it.raver }
        }
        val liveRavers = visible.mapTo(HashSet()) { it.raver.id }
        records = visible + records.filter { it.raver.isDemo || (it.isNearby && it.raver.id !in liveRavers) }
        val validIDs = records.mapTo(HashSet()) { it.raver.id }
        messages = messages.filterKeys { it in validIDs }
        outbox = outbox.filterKeys { it in validIDs }
    }

    // ───────────────────────── Swipes ─────────────────────────

    /** Whether [swipe] would accept this card right now. */
    fun canSwipe(raver: RaverProfile): Boolean =
        candidates.any { it.id == raver.id } && raver.id !in pendingSwipeIDs && (!raver.isDemo || sampleHistoryLoaded)

    /**
     * Optimistic swipe: the card leaves the deck immediately and the swipe is recorded in the
     * background (independent of polling). If recording fails, the card comes back on top and
     * [errorMessage] explains. Returns false if the swipe was refused outright.
     */
    fun swipe(raver: RaverProfile, liked: Boolean): Boolean {
        if (!canSwipe(raver)) {
            if (raver.isDemo && !sampleHistoryLoaded) errorMessage = "Couldn't restore your saved sample connections. Retry before swiping."
            return false
        }
        val index = candidates.indexOfFirst { it.id == raver.id }
        pendingSwipeIDs += raver.id
        candidates = candidates.filterNot { it.id == raver.id }
        if (!liked) notice = null
        scope.launch {
            val recorded = try {
                if (raver.isDemo) recordSampleSwipe(raver, liked) else recordLiveSwipe(raver, liked)
            } finally {
                pendingSwipeIDs -= raver.id
            }
            if (!recorded && candidates.none { it.id == raver.id } && !isMatched(raver)) {
                candidates = candidates.toMutableList().apply { add(index.coerceIn(0, size), raver) }
            }
        }
        return true
    }

    private suspend fun recordSampleSwipe(raver: RaverProfile, liked: Boolean): Boolean = try {
        historyMutex.withLock {
            var history = sampleHistory()
            history = history.copy(dismissedIDs = history.dismissedIDs + raver.id)
            if (liked && !isMatched(raver)) {
                val date = now()
                history = history.copy(
                    matches = listOf(PartnerMatch("demo-${raver.id}", date, date + 3.hours, raver)) + history.matches,
                )
            }
            persistSampleHistory(history)
        }
        if (liked) lastMatch = raver
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        errorMessage = "Couldn't save your connection. Refresh and try again."
        false
    }

    private suspend fun recordLiveSwipe(raver: RaverProfile, liked: Boolean): Boolean {
        try {
            service.swipe(raver.id, if (liked) "like" else "pass")
            swipedLiveIDs += raver.id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = "Couldn't save your swipe. Please try again."
            return false
        }
        notice = if (liked) "Like sent. You'll match when they like you back." else null
        try {
            val previousIDs = records.mapTo(HashSet()) { it.id }
            val live = service.matches()
            apply(live)
            live.firstOrNull { it.id !in previousIDs && it.id !in endedMatchIDs }?.let {
                lastMatch = it.raver
                notice = null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = "Your swipe was saved. Refresh to check for new matches."
        }
        return true
    }

    // ───────────────────────── Ending a match ─────────────────────────

    /** Ends the match (`end_partner_match`, or the sample history). Returns false on failure. */
    suspend fun unmatch(raver: RaverProfile): Boolean {
        val pair = match(raver)
        if (isUpdating || pair == null) return false
        isUpdating = true
        try {
            if (raver.isDemo) {
                if (!sampleHistoryLoaded) return false
                historyMutex.withLock {
                    val history = sampleHistory()
                    persistSampleHistory(
                        history.copy(
                            matches = history.matches.filterNot { it.raver.id == raver.id },
                            messages = history.messages - raver.id,
                        ),
                    )
                }
            } else if (pair.isNearby) {
                // Matched with no internet and never reached the server: forget it here and stop syncing the like.
                nearby?.block(raver.id)
                records = records.filterNot { it.raver.id == raver.id }
                messages = messages - raver.id
            } else {
                service.unmatch(pair.id)
                nearby?.forget(raver.id)
                endedMatchIDs += pair.id
                records = records.filterNot { it.raver.id == raver.id }
                messages = messages - raver.id
            }
            outbox = outbox - raver.id
            if (lastMatch?.id == raver.id) lastMatch = null
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        } finally {
            isUpdating = false
        }
    }

    /**
     * Sends the report to the server (`report_partner`: saved for review, blocks both ways and
     * ends the match), then hides the person here too. Returns false if the report didn't reach
     * the server; the person is still hidden on this device.
     */
    suspend fun reportAndBlock(raver: RaverProfile, reason: String = "other", details: String? = null): Boolean {
        blockedIDs = blockedIDs + raver.id
        blockedKey?.let { defaults?.edit()?.putStringSet(it, blockedIDs)?.apply() }
        candidates = candidates.filterNot { it.id == raver.id }
        if (raver.isDemo) return unmatch(raver)
        // Also without internet: they can't reach this phone nearby from now on.
        nearby?.block(raver.id)
        records = records.filterNot { it.isNearby && it.raver.id == raver.id }
        try {
            service.report(raver.id, reason, details?.trim()?.take(1000)?.ifEmpty { null })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logFailure("report", e)
            return false
        }
        match(raver)?.let { endedMatchIDs += it.id }
        records = records.filterNot { it.raver.id == raver.id }
        messages = messages - raver.id
        outbox = outbox - raver.id
        if (lastMatch?.id == raver.id) lastMatch = null
        return true
    }

    // ───────────────────────── Direct chat ─────────────────────────

    /** The server's messages and those carried phone to phone, each once. */
    fun thread(raver: RaverProfile): List<ChatMessage> {
        val server = messages[raver.id].orEmpty()
        val carried = nearby?.ledger?.messages?.get(raver.id).orEmpty()
        if (carried.isEmpty()) return server
        val known = server.mapTo(HashSet()) { it.id.lowercase() }
        return (server + carried.filter { it.id.lowercase() !in known }).sortedBy { it.sentAt }
    }

    /** Confirmed messages plus pending/failed outgoing ones, oldest first. */
    fun lines(raver: RaverProfile): List<ChatLine> = mergeLines(
        thread(raver).map {
            val onlyNearby = it.isMine && it.id.lowercase() in nearby?.ledger?.unsyncedMine.orEmpty()
            ChatLine(it.id, it.text, it.isMine, if (it.isMine) "You" else raver.name, it.sentAt, delivery = if (onlyNearby) Delivery.Nearby else null)
        },
        outbox[raver.id].orEmpty(),
    )

    /** The newest line, for the inbox preview. */
    fun lastLine(raver: RaverProfile): ChatLine? = lines(raver).lastOrNull()

    suspend fun loadMessages(raver: RaverProfile) {
        val pair = match(raver)
        if (pair == null || raver.isDemo || pair.isNearby) return
        val knownIDs = messages[raver.id].orEmpty().mapTo(HashSet()) { it.id }
        try {
            val received = service.messages(pair)
            if (match(raver)?.id != pair.id) return
            val receivedIDs = received.mapTo(HashSet()) { it.id }
            // Keep messages confirmed by a send that finished while this request was in flight.
            val justSent = messages[raver.id].orEmpty().filter { it.isMine && it.id !in knownIDs && it.id !in receivedIDs }
            val merged = (received + justSent).sortedBy { it.sentAt }
            if (merged != messages[raver.id]) messages = messages + (raver.id to merged)
            pruneOutbox(raver.id, receivedIDs)
            threadError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            threadError = "Couldn't refresh messages. We'll keep trying."
        }
    }

    /**
     * Sends independently of polling: the message appears at once as "sending…", then either
     * becomes a confirmed message or stays as "failed — tap to retry" with its text intact.
     * Returns false only when the message was not accepted at all (empty, too long, chat locked).
     */
    fun send(text: String, raver: RaverProfile): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > 2000 || !canChat(raver) || match(raver) == null) return false
        val item = OutgoingMessage(UUID.randomUUID().toString(), clean, now(), SendState.Sending)
        // Close by: hand it straight to their phone, then copy it to the server when there is internet.
        if (!raver.isDemo && nearby?.send(clean, item.id, raver.id, item.sentAt) == true) {
            scope.launch { syncNearby() }
            return true
        }
        outbox = outbox + (raver.id to outbox[raver.id].orEmpty() + item)
        scope.launch { deliver(raver, item) }
        return true
    }

    /** Retries a failed message with the same id, so the server can de-duplicate it. */
    fun retry(raver: RaverProfile, messageID: String) {
        val item = outbox[raver.id]?.firstOrNull { it.id == messageID && it.state == SendState.Failed } ?: return
        setOutboxState(raver.id, item.id, SendState.Sending)
        scope.launch { deliver(raver, item) }
    }

    private suspend fun deliver(raver: RaverProfile, item: OutgoingMessage) {
        val pair = match(raver)
        if (pair == null) {
            setOutboxState(raver.id, item.id, SendState.Failed)
            return
        }
        // No internet, or a match the server doesn't have yet: it sends by itself later.
        if (!raver.isDemo && (pair.isNearby || nearby?.isOnline == false)) {
            setOutboxState(raver.id, item.id, SendState.Waiting)
            return
        }
        try {
            if (raver.isDemo) {
                historyMutex.withLock {
                    val history = sampleHistory()
                    val thread = history.messages[raver.id] ?: emptyList()
                    if (thread.none { it.id == item.id }) {
                        persistSampleHistory(
                            history.copy(
                                messages = history.messages + (raver.id to thread + ChatMessage(item.id, raver.id, item.text, true, item.sentAt)),
                            ),
                        )
                    }
                }
            } else {
                val message = service.send(item.text, item.id, pair)
                if (match(raver)?.id == pair.id && messages[raver.id].orEmpty().none { it.id == message.id }) {
                    messages = messages + (raver.id to messages[raver.id].orEmpty() + message)
                }
            }
            outbox = outbox + (raver.id to outbox[raver.id].orEmpty().filterNot { it.id == item.id })
        } catch (e: CancellationException) {
            setOutboxState(raver.id, item.id, SendState.Failed)
            throw e
        } catch (e: Exception) {
            setOutboxState(raver.id, item.id, if (nearby?.isOnline == false) SendState.Waiting else SendState.Failed)
        }
    }

    private fun setOutboxState(raverID: String, messageID: String, state: SendState) {
        val list = outbox[raverID] ?: return
        outbox = outbox + (raverID to list.map { if (it.id == messageID) it.copy(state = state) else it })
    }

    private fun pruneOutbox(raverID: String, confirmedIDs: Set<String>) {
        val list = outbox[raverID] ?: return
        val left = list.filterNot { it.id in confirmedIDs }
        if (left.size != list.size) outbox = outbox + (raverID to left)
    }

    // ───────────────────────── Nearby Partner ─────────────────────────

    private var nearby: NearbyPartnerService? by mutableStateOf(null)
    private var nearbyKeyRegistered = false
    private var lastKeyRefresh = Instant.DISTANT_PAST
    private val syncMutex = Mutex()
    private val PartnerMatch.isNearby get() = id.startsWith(NEARBY)

    /** Likes, matches and messages made phone to phone join the ones from the server. */
    fun attach(service: NearbyPartnerService) {
        nearby = service
        service.canChat = { uid, verified ->
            val pair = records.firstOrNull { it.raver.id == uid }
            // A match made online only chats nearby with a phone whose key the server confirms.
            pair != null && (pair.isNearby || verified) && canChat(pair.raver)
        }
        service.onImpostor = { uid ->
            records = records.filterNot { it.id == NEARBY + uid }
            messages = messages - uid
            if (lastMatch?.id == uid) lastMatch = null
            notice = "A nearby match couldn't prove who they are, so it was removed."
        }
        service.onNeedKeys = { scope.launch { refreshNearbyKeys() } }
        service.onMatch = { addNearbyMatch(it, announce = true) }
        service.onOnline = { scope.launch { syncNearby() } }
        // Matches made with no internet in an earlier session.
        for (uid in service.ledger.matchedAt.keys) service.ledger.profiles[uid]?.let { addNearbyMatch(it, announce = false) }
    }

    /** Like someone found nearby. Goes to their phone at once and to the server when online. */
    suspend fun likeNearby(raver: RaverProfile) {
        val nearby = nearby ?: return
        nearby.like(raver.id)
        candidates = candidates.filterNot { it.id == raver.id }
        if (nearby.isOnline) syncNearby()
        if (!isMatched(raver)) notice = "Like sent to ${raver.name}. You'll match when they like you back."
    }

    private fun addNearbyMatch(raver: RaverProfile, announce: Boolean) {
        val nearby = nearby ?: return
        if (isMatched(raver) || raver.id in blockedIDs || raver.id in nearby.ledger.blocked) return
        val date = nearby.ledger.matchedAt[raver.id]?.let(Instant::fromEpochMilliseconds) ?: now()
        records = listOf(PartnerMatch(NEARBY + raver.id, date, date + 3.hours, raver)) + records
        if (announce) { lastMatch = raver; notice = null }
    }

    /** How this chat reaches the other person right now. */
    fun link(raver: RaverProfile): ChatLink {
        val close = nearby?.isConnected(raver.id) == true
        return if (nearby?.isOnline != false) { if (close) ChatLink.Both else ChatLink.Online } else if (close) ChatLink.Nearby else ChatLink.Offline
    }

    /** Sends offline likes and nearby messages to the server, and messages that waited for internet. */
    suspend fun syncNearby() = syncMutex.withLock {
        val nearby = nearby?.takeIf { it.isOnline } ?: return@withLock
        var liked = false
        for (uid in nearby.ledger.unsyncedLikes) quietly { service.swipe(uid, "like"); nearby.markLikeSynced(uid); liked = true }
        if (liked || records.any { it.isNearby }) quietly { apply(service.matches()) }
        for ((uid, thread) in nearby.ledger.messages) {
            val pair = records.firstOrNull { it.raver.id == uid && !it.isNearby } ?: continue
            for (m in thread) if (m.isMine && m.id in nearby.ledger.unsyncedMine) quietly { service.send(m.text, m.id, pair); nearby.markSynced(m.id) }
        }
        refreshNearbyKeys()
        for ((raverID, items) in outbox) {
            val raver = records.firstOrNull { it.raver.id == raverID }?.raver?.takeIf { !it.isDemo } ?: continue
            for (item in items) if (item.state != SendState.Sending) {
                setOutboxState(raverID, item.id, SendState.Sending)
                deliver(raver, item)
            }
        }
    }

    /**
     * Registers this phone's Nearby key once per launch and downloads the keys of everyone met nearby or matched,
     * so phones can prove who they are without internet later.
     */
    private suspend fun refreshNearbyKeys() {
        val nearby = nearby?.takeIf { it.isOnline && now() - lastKeyRefresh > 5.seconds } ?: return
        lastKeyRefresh = now()
        if (!nearbyKeyRegistered) quietly { service.registerNearbyKey(withContext(Dispatchers.IO) { nearby.publicKey }); nearbyKeyRegistered = true }
        val ids = nearby.keyLookupIDs(records.filter { !it.raver.isDemo }.map { it.raver.id })
        if (ids.isNotEmpty()) quietly { nearby.updateKnownKeys(service.nearbyKeys(ids), ids) }
    }

    /** Tried again at the next sync. */
    private suspend fun quietly(work: suspend () -> Unit) {
        try { work() } catch (e: CancellationException) { throw e } catch (e: Exception) { logFailure("nearby", e) }
    }

    // ───────────────────────── Samples ─────────────────────────

    fun loadIfNeeded() {
        if (candidates.isEmpty()) showSamples()
    }

    private fun showSamples() {
        if (!sampleHistoryLoaded) return
        candidates = sampleRavers.filter { it.id !in dismissedDemoIDs && !isHidden(it) }
    }

    fun resetSamplePasses() {
        scope.launch {
            if (isUpdating || !sampleHistoryLoaded) return@launch
            isUpdating = true
            try {
                historyMutex.withLock {
                    val history = sampleHistory()
                    persistSampleHistory(history.copy(dismissedIDs = history.matches.map { it.raver.id }.toSet()))
                }
                showSamples()
                errorMessage = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = "Couldn't reset sample passes. Refresh and try again."
            } finally {
                isUpdating = false
            }
        }
    }

    private fun sampleHistory() = SampleSocialHistory(
        matches = records.filter { it.raver.isDemo },
        messages = messages.filterKeys { !isUuid(it) },
        dismissedIDs = dismissedDemoIDs,
    )

    private fun applySampleHistory(history: SampleSocialHistory) {
        val allowed = sampleRavers.map { it.id }.toSet()
        val samples = history.matches.filter { it.raver.id in allowed && it.raver.id !in blockedIDs }
        records = records.filterNot { it.raver.isDemo } + samples
        val matchedIDs = samples.map { it.raver.id }.toSet()
        messages = messages.filterKeys { isUuid(it) } + history.messages.filterKeys { it in matchedIDs }
        dismissedDemoIDs = history.dismissedIDs.intersect(allowed) + matchedIDs
    }

    /** Callers hold [historyMutex] when the history is revisioned in the cloud. */
    private suspend fun persistSampleHistory(history: SampleSocialHistory) {
        if (usesCloudHistory) {
            if (!sampleHistoryLoaded) throw SocialException.unavailable()
            val saved = service.saveSampleHistory(history, sampleRevision)
            sampleRevision = saved.revision
            applySampleHistory(saved.history)
        } else {
            applySampleHistory(history)
        }
        saveDemoHistory()
    }

    private fun saveDemoHistory() {
        val key = cacheKey ?: return
        val data = runCatching {
            SupabaseProvider.json.encodeToString(SampleSocialHistory.serializer(), sampleHistory())
        }.getOrNull() ?: return
        defaults?.edit()?.putString(key, data)?.apply()
    }

    private fun logFailure(what: String, e: Exception) {
        if (!com.ravers.app.BuildConfig.DEBUG) return
        // Unit tests have no Android log.
        runCatching { android.util.Log.w("MatchStore", "$what failed: ${e::class.simpleName}: ${e.message?.lineSequence()?.firstOrNull()}") }
    }

    companion object {
        /** Before the raver's id: a match made phone to phone that the server doesn't have yet. */
        private const val NEARBY = "nearby-"

        /**
         * Made-up people that fill the deck while there are few real users. Debug builds only:
         * Play treats invented people in a matching feature as deceptive, so release builds
         * show the real deck (or its empty state) and drop any saved sample matches.
         */
        /** No made-up profiles: Partner shows only real ravers (debug builds too). */
        val sampleRavers: List<RaverProfile> get() = emptyList()

        private val debugSampleRavers = listOf(
            RaverProfile(
                "zoya", "Zoya", 26, 3.1, "raver-zoya", listOf("Drum & Bass", "Techno"), listOf("Sub Focus", "Nolsie"),
                "Hooked to Bassment 004",
                "I fly to Mumbai for 170 BPM and stand exactly one row off the rail. If the ceiling is low and the sub is loud, I'm home.",
            ),
            RaverProfile(
                "arjun", "Arjun", 29, 5.4, "raver-arjun", listOf("Melodic Techno", "Progressive"), listOf("Tale Of Us", "Colyn"),
                "Front-left at Void Frequency",
                "Sunrise sets over drops. I'll trade you a warehouse coordinate for a good coffee the morning after.",
            ),
            RaverProfile(
                "meher", "Meher", 24, 1.8, "raver-meher", listOf("House", "Deep House"), listOf("Peggy Gou", "ARKA"),
                "Rooftop regular",
                "Groove over speed. Find me by the booth asking the DJ what that edit was.",
            ),
        )
    }
}

/**
 * Event group chat. Polling is silent: a transient network failure keeps the messages on
 * screen and raises [connectionBlip]; only a real refusal (no ticket, signed out) clears them.
 */
class EventChatStore(
    private val eventID: String,
    private val scope: CoroutineScope,
    private val service: SocialServicing = SocialService(),
) {
    var room by mutableStateOf<EventChatRoom?>(null)
        private set
    var messages by mutableStateOf<List<EventChatMessage>>(emptyList())
        private set
    var outbox by mutableStateOf<List<OutgoingMessage>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var hasCompletedFirstLoad by mutableStateOf(false)
        private set
    /** Access was refused (or the first load failed): the chat can't be shown. */
    var errorMessage by mutableStateOf<String?>(null)
        private set
    /** A refresh failed for network reasons; the last messages stay visible. */
    var connectionBlip by mutableStateOf<String?>(null)
        private set

    private val loadMutex = Mutex()

    val isSending: Boolean get() = outbox.any { it.state == SendState.Sending }

    val lines: List<ChatLine>
        get() = mergeLines(messages.map { ChatLine(it.id, it.text, it.isMine, if (it.isMine) "You" else it.senderName, it.sentAt) }, outbox)

    /** Background refresh; skipped while another load runs. */
    suspend fun load() {
        if (loadMutex.isLocked) return
        loadMutex.withLock { reload() }
    }

    /** User-initiated refresh: waits for a running load, then reloads. */
    suspend fun refresh() = loadMutex.withLock { reload() }

    private suspend fun reload() {
        isLoading = true
        val knownIDs = messages.mapTo(HashSet()) { it.id }
        try {
            val joined = service.eventRoom(eventID)
            val thread = service.eventMessages(eventID)
            if (room != joined) room = joined
            val receivedIDs = thread.mapTo(HashSet()) { it.id }
            val justSent = messages.filter { it.isMine && it.id !in knownIDs && it.id !in receivedIDs }
            val merged = (thread + justSent).sortedBy { it.sentAt }
            if (merged != messages) messages = merged
            val left = outbox.filterNot { it.id in receivedIDs }
            if (left.size != outbox.size) outbox = left
            errorMessage = null
            connectionBlip = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (room != null && e.isTransientNetworkError()) {
                connectionBlip = "Connection blip. Showing the latest messages we have, retrying."
            } else {
                // A refund or cancellation removes membership; do not keep showing stale chat.
                room = null
                messages = emptyList()
                connectionBlip = null
                errorMessage = "Couldn't open this group. A paid ticket for this event is required. " +
                    "If you already have one, retry when connected."
            }
        } finally {
            isLoading = false
            hasCompletedFirstLoad = true
        }
    }

    /** Optimistic send, independent of polling. See [MatchStore.send]. */
    fun send(text: String): Boolean {
        val clean = text.trim()
        if (room == null || clean.isEmpty() || clean.length > 2000) return false
        val item = OutgoingMessage(UUID.randomUUID().toString(), clean, Clock.System.now(), SendState.Sending)
        outbox = outbox + item
        scope.launch { deliver(item) }
        return true
    }

    fun retry(messageID: String) {
        val item = outbox.firstOrNull { it.id == messageID && it.state == SendState.Failed } ?: return
        setState(item.id, SendState.Sending)
        scope.launch { deliver(item) }
    }

    private suspend fun deliver(item: OutgoingMessage) {
        try {
            val sent = service.sendEvent(item.text, item.id, eventID)
            if (messages.none { it.id == sent.id }) messages = (messages + sent).sortedBy { it.sentAt }
            outbox = outbox.filterNot { it.id == item.id }
        } catch (e: CancellationException) {
            setState(item.id, SendState.Failed)
            throw e
        } catch (e: Exception) {
            setState(item.id, SendState.Failed)
        }
    }

    private fun setState(id: String, state: SendState) {
        outbox = outbox.map { if (it.id == id) it.copy(state = state) else it }
    }
}
