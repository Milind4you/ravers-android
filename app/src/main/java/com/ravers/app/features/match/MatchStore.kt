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
import com.ravers.app.services.SocialException
import com.ravers.app.services.SocialService
import com.ravers.app.services.SocialServicing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import java.util.UUID
import kotlin.time.Duration.Companion.hours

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
    var isLoading by mutableStateOf(false)
        private set
    var isUpdating by mutableStateOf(false)
        private set
    var isSending by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var lastMatch by mutableStateOf<RaverProfile?>(null)
    var notice by mutableStateOf<String?>(null)

    private var dismissedDemoIDs: Set<String> = emptySet()
    private var hasLoaded = false
    private val cacheKey: String? = userID?.let { "raverse.demo-social.${it.lowercase()}" }
    private val usesCloudHistory = userID != null
    private var sampleHistoryLoaded = userID == null
    private var sampleRevision = 0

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
    val hasCandidates: Boolean get() = candidates.isNotEmpty()
    val topCandidate: RaverProfile? get() = candidates.firstOrNull()
    val isBusy: Boolean get() = isLoading || isUpdating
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

    suspend fun load() {
        if (isBusy || isSending) return
        isLoading = true
        try {
            val failures = mutableListOf<String>()
            // Restore each source independently. A failed discovery request must not
            // prevent saved matches or the original countdown from being restored.
            if (usesCloudHistory) {
                try {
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
                } catch (e: Exception) {
                    logFailure("sample history", e)
                    sampleHistoryLoaded = false
                    candidates = candidates.filterNot { it.isDemo }
                    failures += "Couldn't restore your saved sample connections. Retry before swiping."
                }
            }
            try {
                apply(service.matches())
                hasLoaded = true
            } catch (e: Exception) {
                logFailure("matches", e)
                failures += "Couldn't refresh your matches. Please retry."
            }
            try {
                val people = service.candidates()
                candidates = people.filterNot { isMatched(it) }
                if (candidates.isEmpty()) showSamples()
            } catch (e: Exception) {
                logFailure("candidates", e)
                failures += "Live discovery couldn't load. Please retry."
                if (candidates.isEmpty()) showSamples()
            }
            errorMessage = failures.takeIf { it.isNotEmpty() }?.joinToString(" ")
        } finally {
            isLoading = false
        }
    }

    private fun apply(live: List<PartnerMatch>) {
        if (hasLoaded) {
            live.firstOrNull { pair -> records.none { it.id == pair.id } }?.let { lastMatch = it.raver }
        }
        records = live + records.filter { it.raver.isDemo }
        val validIDs = records.map { it.raver.id }.toSet()
        messages = messages.filterKeys { it in validIDs }
    }

    suspend fun pass(raver: RaverProfile) = swipe(raver, liked = false)
    suspend fun like(raver: RaverProfile) = swipe(raver, liked = true)

    private suspend fun swipe(raver: RaverProfile, liked: Boolean) {
        if (isBusy || isSending || candidates.none { it.id == raver.id }) return
        isUpdating = true
        errorMessage = null
        try {
            if (raver.isDemo) {
                if (!sampleHistoryLoaded) return
                var history = sampleHistory()
                history = history.copy(dismissedIDs = history.dismissedIDs + raver.id)
                if (liked && !isMatched(raver)) {
                    val date = now()
                    history = history.copy(
                        matches = listOf(PartnerMatch("demo-${raver.id}", date, date + 3.hours, raver)) + history.matches,
                    )
                }
                try {
                    persistSampleHistory(history)
                    candidates = candidates.filterNot { it.id == raver.id }
                    if (liked) lastMatch = raver
                } catch (e: Exception) {
                    errorMessage = "Couldn't save your connection. Refresh and try again."
                }
                return
            }
            try {
                service.swipe(raver.id, if (liked) "like" else "pass")
                candidates = candidates.filterNot { it.id == raver.id }
                notice = if (liked) "Like sent. You'll match when they like you back." else null
                try {
                    val live = service.matches()
                    val previousIDs = records.map { it.id }.toSet()
                    apply(live)
                    live.firstOrNull { it.id !in previousIDs }?.let {
                        lastMatch = it.raver
                        notice = null
                    }
                } catch (e: Exception) {
                    errorMessage = "Your swipe was saved. Refresh to check for new matches."
                }
            } catch (e: Exception) {
                errorMessage = "Couldn't save your swipe. Please try again."
            }
        } finally {
            isUpdating = false
        }
    }

    suspend fun unmatch(raver: RaverProfile): Boolean {
        val pair = match(raver)
        if (isBusy || isSending || pair == null) return false
        isUpdating = true
        try {
            if (raver.isDemo) {
                if (!sampleHistoryLoaded) return false
                val history = sampleHistory()
                persistSampleHistory(
                    history.copy(
                        matches = history.matches.filterNot { it.raver.id == raver.id },
                        messages = history.messages - raver.id,
                    ),
                )
            } else {
                service.unmatch(pair.id)
                records = records.filterNot { it.raver.id == raver.id }
                messages = messages - raver.id
            }
            if (lastMatch?.id == raver.id) lastMatch = null
            return true
        } catch (e: Exception) {
            errorMessage = "Couldn't remove this match. Please try again."
            return false
        } finally {
            isUpdating = false
        }
    }

    fun thread(raver: RaverProfile): List<ChatMessage> = messages[raver.id] ?: emptyList()

    suspend fun loadMessages(raver: RaverProfile) {
        val pair = match(raver)
        if (pair == null || raver.isDemo || isSending) return
        val knownIDs = thread(raver).map { it.id }.toSet()
        try {
            val received = service.messages(pair)
            if (!isMatched(raver)) return
            val receivedIDs = received.map { it.id }.toSet()
            val justSent = thread(raver).filter { it.isMine && it.id !in knownIDs && it.id !in receivedIDs }
            messages = messages + (raver.id to (received + justSent).sortedBy { it.sentAt })
            errorMessage = null
        } catch (e: Exception) {
            errorMessage = "Couldn't refresh messages. Please try again."
        }
    }

    suspend fun send(text: String, raver: RaverProfile, id: String = UUID.randomUUID().toString().uppercase()): Boolean {
        val clean = text.trim()
        val pair = match(raver)
        if (clean.isEmpty() || clean.length > 2000 || isSending || isBusy || !canChat(raver) || pair == null) return false
        isSending = true
        try {
            if (raver.isDemo) {
                val history = sampleHistory()
                val thread = history.messages[raver.id] ?: emptyList()
                if (thread.any { it.id == id }) return true
                persistSampleHistory(
                    history.copy(
                        messages = history.messages + (raver.id to thread + ChatMessage(id, raver.id, clean, true, now())),
                    ),
                )
            } else {
                val message = service.send(clean, id, pair)
                if (match(raver)?.id != pair.id) return false
                if (thread(raver).none { it.id == message.id }) {
                    messages = messages + (raver.id to thread(raver) + message)
                }
            }
            errorMessage = null
            return true
        } catch (e: Exception) {
            errorMessage = "Couldn't send your message. Keep it here and try again."
            return false
        } finally {
            isSending = false
        }
    }

    fun loadIfNeeded() {
        if (candidates.isEmpty()) showSamples()
    }

    private fun showSamples() {
        if (!sampleHistoryLoaded) return
        candidates = sampleRavers.filter { it.id !in dismissedDemoIDs && !isMatched(it) }
    }

    fun resetSamplePasses() {
        scope.launch {
            if (isBusy || isSending || !sampleHistoryLoaded) return@launch
            isUpdating = true
            try {
                val history = sampleHistory()
                persistSampleHistory(history.copy(dismissedIDs = history.matches.map { it.raver.id }.toSet()))
                showSamples()
                errorMessage = null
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
        val samples = history.matches.filter { it.raver.id in allowed }
        records = records.filterNot { it.raver.isDemo } + samples
        val matchedIDs = samples.map { it.raver.id }.toSet()
        messages = messages.filterKeys { isUuid(it) } + history.messages.filterKeys { it in matchedIDs }
        dismissedDemoIDs = history.dismissedIDs.intersect(allowed) + matchedIDs
    }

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
        if (com.ravers.app.BuildConfig.DEBUG) android.util.Log.w("MatchStore", "$what failed: ${e::class.simpleName}: ${e.message?.lineSequence()?.firstOrNull()}")
    }

    companion object {
        val sampleRavers = listOf(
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

class EventChatStore(
    private val eventID: String,
    private val service: SocialServicing = SocialService(),
) {
    var room by mutableStateOf<EventChatRoom?>(null)
        private set
    var messages by mutableStateOf<List<EventChatMessage>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var isSending by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    suspend fun load() {
        if (isLoading) return
        isLoading = true
        try {
            val joined = service.eventRoom(eventID)
            val thread = service.eventMessages(eventID)
            room = joined
            messages = thread
            errorMessage = null
        } catch (e: Exception) {
            // A refund or cancellation removes membership; do not keep showing stale chat.
            room = null
            messages = emptyList()
            errorMessage = "Couldn't open this group. A paid ticket for this event is required. " +
                "If you already have one, retry when connected."
        } finally {
            isLoading = false
        }
    }

    suspend fun send(text: String, id: String): Boolean {
        val clean = text.trim()
        if (room == null || isSending || clean.isEmpty() || clean.length > 2000) return false
        isSending = true
        try {
            service.sendEvent(clean, id, eventID)
            isSending = false
            load()
            return true
        } catch (e: Exception) {
            errorMessage = "Couldn't send your message. Retry, or refresh to check your ticket access."
            return false
        } finally {
            isSending = false
        }
    }
}
