package com.ravers.app.community

import com.ravers.app.core.model.CommunityGroup
import com.ravers.app.core.model.CommunityPerson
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
import com.ravers.app.features.community.CommunityStore
import com.ravers.app.services.CommunityResult
import com.ravers.app.services.CommunityServicing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeCommunity : CommunityServicing {
    data class FeedCall(val party: String, val topic: Topic?, val before: Instant?)

    val feedCalls = mutableListOf<FeedCall>()
    /** Each feed call waits on the gate queued for it, if any; otherwise answers from [feedAnswers]. */
    val feedGates = ArrayDeque<CompletableDeferred<List<CommunityPost>>>()
    var feedFails = false
    var feedAnswers: (FeedCall) -> List<CommunityPost> = { emptyList() }

    private fun ok() = CommunityResult.Ok(Unit)

    override suspend fun feed(partyId: String, topic: Topic?, before: Instant?): CommunityResult<List<CommunityPost>> {
        val call = FeedCall(partyId, topic, before)
        feedCalls += call
        val gate = feedGates.removeFirstOrNull()
        if (feedFails && gate == null) return CommunityResult.Failed("NETWORK", "No connection.")
        return CommunityResult.Ok(gate?.await() ?: feedAnswers(call))
    }
    /** When set, every write (post, report, hide, create group, join) answers with this failure. */
    var writeFails: CommunityResult.Failed? = null

    override suspend fun post(id: String, partyId: String, topic: Topic, body: String): CommunityResult<String> =
        writeFails ?: CommunityResult.Ok(id)
    override suspend fun deletePost(id: String) = ok()
    override suspend fun toggleLike(postId: String) = CommunityResult.Ok(true)
    override suspend fun report(postId: String, reason: String): CommunityResult<Boolean> = writeFails ?: CommunityResult.Ok(false)
    override suspend fun hide(postId: String, hidden: Boolean): CommunityResult<Boolean> = writeFails ?: CommunityResult.Ok(hidden)
    override suspend fun hiddenPosts(partyId: String?) = CommunityResult.Ok(emptyList<HiddenPost>())
    override suspend fun isModerator(partyId: String) = CommunityResult.Ok(false)
    override suspend fun rides(partyId: String) = CommunityResult.Ok(emptyList<Ride>())
    override suspend fun offerRide(
        partyId: String, mode: RideMode, from: String, departAt: Instant, seats: Int, costShare: Int, note: String,
    ) = CommunityResult.Ok(RideCreated("r"))
    override suspend fun requestSeat(rideId: String, note: String) = ok()
    override suspend fun cancelSeat(rideId: String) = ok()
    override suspend fun answerSeat(rideId: String, riderId: String, accept: Boolean) = ok()
    override suspend fun closeRide(rideId: String, open: Boolean) = ok()
    override suspend fun rideRequests(rideId: String) = CommunityResult.Ok(emptyList<RideRequest>())
    override suspend fun myGroups() = CommunityResult.Ok(emptyList<GroupSummary>())
    override suspend fun group(groupId: String): CommunityResult<CommunityGroup> = error("unused")
    override suspend fun createSquad(name: String, partyId: String): CommunityResult<SquadCreated> =
        writeFails ?: CommunityResult.Ok(SquadCreated("g", "EC80F4"))
    override suspend fun joinGroup(code: String): CommunityResult<JoinedGroup> = writeFails ?: CommunityResult.Ok(JoinedGroup("g"))
    override suspend fun leaveGroup(groupId: String) = ok()
    override suspend fun messages(groupId: String, before: Instant?) = CommunityResult.Ok(emptyList<GroupMessage>())
    override suspend fun send(groupId: String, id: String, body: String) = ok()
}

class CommunityStoreTest {
    private val t0 = Instant.parse("2026-12-20T12:00:00Z")
    private fun post(id: String, minutesAgo: Int = 0, category: String = "general") = CommunityPost(
        id = id, category = category, body = "b", createdAt = Instant.fromEpochSeconds(t0.epochSeconds - minutesAgo * 60L),
        author = CommunityPerson("u"),
    )

    /** Unconfined: launched work runs until it first suspends on a gate, so tests stay deterministic. */
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test fun switchingParty_dropsLateAnswerAndKeepsLoadingForNewParty() {
        val fake = FakeCommunity()
        val a = CompletableDeferred<List<CommunityPost>>()
        val b = CompletableDeferred<List<CommunityPost>>()
        fake.feedGates += a
        fake.feedGates += b
        val s = scope()
        val store = CommunityStore(fake, s)
        val loadA: Job = s.launch { store.load("A") }
        val loadB: Job = s.launch { store.load("B") }
        // A is still pending when B starts; cancel it as a screen leaving A would.
        loadA.cancel()
        assertTrue(store.loading)
        assertEquals("B", store.party)

        a.complete(listOf(post("fromA")))
        assertTrue("A finishing must not clear B's spinner", store.loading)
        assertTrue(store.posts.isEmpty())

        b.complete(listOf(post("fromB")))
        assertTrue(loadB.isCompleted)
        assertEquals(listOf("fromB"), store.posts.map { it.id })
        assertFalse(store.loading)
    }

    @Test fun lateAnswerFromOldParty_whenNotCancelled_isIgnored() {
        val fake = FakeCommunity()
        val a = CompletableDeferred<List<CommunityPost>>()
        fake.feedGates += a
        val s = scope()
        val store = CommunityStore(fake, s)
        s.launch { store.load("A") }
        s.launch { store.load("B") } // answers at once with no posts
        assertFalse(store.loading)
        a.complete(listOf(post("fromA")))
        assertEquals("B", store.party)
        assertTrue(store.posts.isEmpty())
    }

    @Test fun selectTopic_requestsThatCategoryAndResetsPosts() {
        val fake = FakeCommunity()
        fake.feedAnswers = { c -> if (c.topic == null) listOf(post("all")) else listOf(post("venue1", category = "venue")) }
        val s = scope()
        val store = CommunityStore(fake, s)
        s.launch { store.load("A") }
        assertEquals(listOf("all"), store.posts.map { it.id })

        val gate = CompletableDeferred<List<CommunityPost>>()
        fake.feedGates += gate
        store.selectTopic(Topic.Venue)
        assertEquals(Topic.Venue, store.topic)
        assertTrue("list resets while the new page loads", store.posts.isEmpty())
        assertEquals(FakeCommunity.FeedCall("A", Topic.Venue, null), fake.feedCalls.last())
        gate.complete(listOf(post("venue1", category = "venue")))
        assertEquals(listOf("venue1"), store.posts.map { it.id })
    }

    @Test fun loadMore_passesTopicAndDedupsById() {
        val fake = FakeCommunity()
        val page1 = (0 until 20).map { post("p$it", minutesAgo = it, category = "venue") }
        fake.feedAnswers = { c ->
            if (c.before == null) page1 else listOf(page1.last(), post("older", minutesAgo = 99, category = "venue"))
        }
        val s = scope()
        val store = CommunityStore(fake, s)
        s.launch { store.load("A") }
        store.selectTopic(Topic.Venue)
        assertEquals(20, store.posts.size)
        s.launch { store.loadMore() }
        val call = fake.feedCalls.last()
        assertEquals(Topic.Venue, call.topic)
        assertEquals(page1.last().createdAt, call.before)
        assertEquals(21, store.posts.size)
        assertEquals(1, store.posts.count { it.id == "p19" })
        assertNull(store.error)
    }

    @Test fun loadInFlight_whenChipPicked_doesNotOverwriteFilteredPage() {
        val fake = FakeCommunity()
        val venuePage = (0 until 20).map { post("v$it", minutesAgo = it, category = "venue") }
        fake.feedAnswers = { venuePage }
        val gate = CompletableDeferred<List<CommunityPost>>()
        fake.feedGates += gate
        val s = scope()
        val store = CommunityStore(fake, s)
        s.launch { store.load("A") }
        store.selectTopic(Topic.Venue)
        assertEquals(20, store.posts.size)
        assertTrue(store.hasMore)
        gate.complete(listOf(post("all1"))) // the original unfiltered load finally returns
        assertEquals(venuePage.map { it.id }, store.posts.map { it.id })
        assertTrue("hasMore stays from the filtered page", store.hasMore)
        assertFalse(store.loading)
    }

    @Test fun selectTopic_setsLoadingUntilPageLands_andSurfacesFailure() {
        val fake = FakeCommunity()
        val s = scope()
        val store = CommunityStore(fake, s)
        s.launch { store.load("A") }
        val gate = CompletableDeferred<List<CommunityPost>>()
        fake.feedGates += gate
        store.selectTopic(Topic.Tickets)
        assertTrue(store.loading)
        gate.complete(emptyList())
        assertFalse(store.loading)

        fake.feedFails = true
        store.selectTopic(Topic.Pricing)
        assertEquals("No connection.", store.error)
        assertFalse(store.loading)
    }

    @Test fun post_refreshForCurrentParty_landsInFeed() {
        val fake = FakeCommunity()
        val s = scope()
        val store = CommunityStore(fake, s)
        s.launch { store.load("A") }
        assertTrue(store.posts.isEmpty())
        fake.feedAnswers = { listOf(post("mine")) }
        s.launch { assertTrue(store.post(Topic.General, "hello") is CommunityResult.Ok) }
        assertEquals(listOf("mine"), store.posts.map { it.id })
    }

    private val offline = CommunityResult.Failed("NETWORK", "No connection.")

    @Test fun post_failure_isReturnedAndLeavesBoardErrorAlone() {
        val fake = FakeCommunity()
        val s = scope()
        val store = CommunityStore(fake, s)
        s.launch { store.load("A") }
        fake.writeFails = offline
        s.launch { assertEquals(offline, store.post(Topic.General, "hello")) }
        assertNull(store.error)
    }

    @Test fun createSquad_failure_isReturnedAndLeavesBoardErrorAlone() {
        val fake = FakeCommunity()
        val s = scope()
        val store = CommunityStore(fake, s)
        s.launch { store.load("A") }
        fake.writeFails = offline
        s.launch { assertEquals(offline, store.createSquad("Crew")) }
        assertNull(store.error)
    }

    @Test fun join_networkFailure_returnsNetworkMessageNotInviteInvalid() {
        val fake = FakeCommunity()
        val s = scope()
        val store = CommunityStore(fake, s)
        fake.writeFails = offline
        s.launch { assertEquals(offline, store.join("EC80F4")) }
        s.launch { assertEquals("INVITE_INVALID", (store.join("nope") as CommunityResult.Failed).code) }
        assertNull(store.error)
    }

    @Test fun reportAndHide_returnServerProblem_andNullOnSuccess() {
        val fake = FakeCommunity()
        val s = scope()
        val store = CommunityStore(fake, s)
        s.launch { store.load("A") }
        s.launch { assertNull(store.report("p", "spam")); assertNull(store.hide("p", true)) }
        fake.writeFails = offline
        s.launch {
            assertEquals("No connection.", store.report("p", "spam"))
            assertEquals("No connection.", store.hide("p", true))
        }
    }
}
