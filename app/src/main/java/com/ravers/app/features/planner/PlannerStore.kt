package com.ravers.app.features.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.app.AppTab
import com.ravers.app.core.model.Product
import com.ravers.app.features.home.HomeViewModel
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.features.party.isHostedRave
import com.ravers.app.services.CommunityResult
import com.ravers.app.services.CrewService
import com.ravers.app.services.PlannerCrew
import com.ravers.app.services.PlannerReply
import com.ravers.app.services.PlannerRequest
import com.ravers.app.services.PlannerResult
import com.ravers.app.services.PlannerServing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

const val PLANNER_MESSAGE_MAX = 500

/** One line of the chat: mine when [reply] is null. */
data class PlannerLine(val id: Int, val text: String, val reply: PlannerReply? = null)

/** The chat with the AI planner. Lives on the session, so it is still there when the panel opens again. */
class PlannerStore(private val service: PlannerServing, private val scope: CoroutineScope) {
    var isOpen by mutableStateOf(false)

    /** Tabs whose page is scrolled down, where the button has slid away. */
    val buttonHidden = mutableStateMapOf<AppTab, Boolean>()
    val lines = mutableStateListOf<PlannerLine>()
    var sending by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** The shop as this app shows it, once per item name. */
    val shop: List<Product> get() = plannerShop

    private var nextId = 0
    private var last: (() -> Unit)? = null

    /** Sends [text]. False when it was not accepted (blank, too long or one is already on its way). */
    fun send(text: String, city: String, genres: List<String>, onReply: (String) -> Unit = {}): Boolean {
        val message = text.trim()
        if (sending || message.isEmpty() || message.length > PLANNER_MESSAGE_MAX) return false
        // A message that failed and was not retried is replaced, so the chat never shows it unanswered.
        if (error != null && lines.lastOrNull()?.reply == null) lines.removeAt(lines.lastIndex)
        lines += PlannerLine(nextId++, message)
        val request = PlannerRequest(message, city, genres)
        last = { run(request, onReply) }
        run(request, onReply)
        return true
    }

    fun retry() {
        if (!sending) last?.invoke()
    }

    private fun run(request: PlannerRequest, onReply: (String) -> Unit) {
        sending = true
        error = null
        scope.launch {
            try {
                when (val r = service.ask(request)) {
                    is PlannerResult.Ok -> {
                        lines += PlannerLine(nextId++, r.reply.reply, r.reply)
                        onReply(r.reply.reply)
                    }
                    is PlannerResult.Failed -> error = r.message
                }
            } finally {
                sending = false
            }
        }
    }
}

private val plannerShop: List<Product> by lazy {
    val m = HomeViewModel().apply { load() }
    (m.catalog + m.newDrops + listOfNotNull(m.heroProduct)).distinctBy { it.name }
}

/** The in-app planner over the live party list, the shop and open crews. */
fun appPlannerBrain() = PlannerBrain(
    parties = { PartyRepository.events.value.filterNot { it.isHostedRave } },
    shop = { plannerShop },
    crews = { id ->
        (withTimeoutOrNull(5_000) { CrewService.crews(id) } as? CommunityResult.Ok)?.value?.map { PlannerCrew(it.id, it.name, id, it.members, it.maxMembers) }
    },
    pauseMs = 900,
)

/** First things to tap, by where the planner was opened. [nextParty] is the party on their next pass. */
internal fun starters(tab: com.ravers.app.app.AppTab, city: String, nextParty: String?): List<String> = when (tab) {
    com.ravers.app.app.AppTab.Home -> listOf("What do I wear to a techno night?", "An outfit under ₹5,000", "Something warm for an open air")
    com.ravers.app.app.AppTab.Vault ->
        if (nextParty != null) listOf("What do I wear to $nextParty?", "Find me a crew for $nextParty", "What's on after that?")
        else listOf("Plan my next night out", "Find me a crew", "What's on this month?")
    else -> listOf(if (city.isBlank()) "What's on near me?" else "What's on in $city?", "Plan my whole night", "Find me a crew")
}
