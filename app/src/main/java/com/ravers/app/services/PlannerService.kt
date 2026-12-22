package com.ravers.app.services

/** What the planner works from: the message, the profile's city and music taste. It all stays on the phone. */
data class PlannerRequest(val message: String, val city: String, val genres: List<String>)

/** An open crew the planner suggested. */
data class PlannerCrew(val id: String, val name: String, val partyId: String, val members: Int = 0, val maxMembers: Int = 12)

data class PlannerReply(
    val reply: String,
    val partyIds: List<String> = emptyList(),
    val productIds: List<String> = emptyList(),
    val crews: List<PlannerCrew> = emptyList(),
    val suggestions: List<String> = emptyList(),
)

sealed interface PlannerResult {
    data class Ok(val reply: PlannerReply) : PlannerResult
    data class Failed(val message: String) : PlannerResult
}

fun interface PlannerServing {
    suspend fun ask(request: PlannerRequest): PlannerResult
}
