package com.ravers.app.party

import com.ravers.app.features.party.PartyFeed
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.features.party.PartyServing
import com.ravers.app.features.party.WarehouseRoom
import com.ravers.app.features.party.planFor
import com.ravers.app.core.model.Event
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PartyRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var cache: File

    @Before fun setUp() { cache = File(tmp.root, "parties.json") }

    /** The repository is process-wide; leave the curated fallback for the other test classes. */
    @After fun resetRepository() { PartyRepository.install(null, Fake()) { null } }

    private fun row(id: String, status: String = "published", poster: String = "bundled:party-1", extra: String = "") = """{
        "id": "$id", "name": "NIGHT $id", "venue": "Hall", "city": "Pune",
        "starts_at": "2026-12-05T15:30:00+00:00", "ends_at": "2026-12-05T22:30:00+00:00",
        "genres": ["House"], "poster_path": "$poster",
        "lineup": [], "passes": [{"id": "ga", "name": "GA", "price": 500, "capacity": 100, "zone_id": "floor"}],
        "status": "$status" $extra}"""

    private class Fake(var feed: PartyFeed? = null) : PartyServing {
        var calls = 0
        override suspend fun fetch(): PartyFeed { calls++; return feed ?: throw IOException("offline") }
    }

    private fun install(service: PartyServing) =
        PartyRepository.install(cache, service) { "https://x.test/storage/$it" }

    private fun feed(vararg rows: String, remaining: String = "{}") =
        PartyFeed("[${rows.joinToString(",")}]", remaining)

    @Test fun noCacheAndNoNetworkGivesTheCuratedThree() = runBlocking {
        install(Fake())
        PartyRepository.refresh()
        assertEquals(listOf("evt-void-frequency", "evt-bassment-004", "evt-bassment-005"), PartyRepository.events.value.map { it.id })
    }

    @Test fun aServerResponseReplacesThemAndIsCached() = runBlocking {
        install(Fake(feed(row("night-a"), row("night-b"), remaining = """{"night-a":{"ga":7}}""")))
        PartyRepository.refresh()
        val events = PartyRepository.events.value
        assertEquals(listOf("night-a", "night-b"), events.map { it.id })
        assertEquals(7, events.first().passes.first().remaining)
        assertTrue(cache.exists())
    }

    @Test fun theCacheIsUsedOnTheNextColdStart() = runBlocking {
        install(Fake(feed(row("night-a"))))
        PartyRepository.refresh()
        install(Fake()) // a new process, offline
        assertEquals(listOf("night-a"), PartyRepository.events.value.map { it.id })
        PartyRepository.refresh()
        assertEquals(listOf("night-a"), PartyRepository.events.value.map { it.id })
    }

    @Test fun aPartyThatFailsToParseIsSkipped() = runBlocking {
        install(Fake(feed(row("night-a"), row("bad", extra = ""","venue_plan": {"zones": "nope"}"""), row("night-c"))))
        PartyRepository.refresh()
        assertEquals(listOf("night-a", "night-c"), PartyRepository.events.value.map { it.id })
    }

    @Test fun cancelledPartiesStayOutOfTheFeedButStayAvailable() = runBlocking {
        install(Fake(feed(row("night-a"), row("night-x", status = "cancelled"))))
        PartyRepository.refresh()
        assertEquals(listOf("night-a"), PartyRepository.events.value.map { it.id })
        assertEquals(setOf("night-a", "night-x"), PartyRepository.allEvents.value.map { it.id }.toSet())
        assertEquals(setOf("night-x"), PartyRepository.cancelledIds.value)
    }

    @Test fun postersGoThroughTheStorageUrlAndBundledNamesStay() = runBlocking {
        install(Fake(feed(row("night-a", poster = "night-a/p.jpg"), row("night-b"))))
        PartyRepository.refresh()
        val e = PartyRepository.events.value
        assertEquals("https://x.test/storage/night-a/p.jpg", e[0].imageName)
        assertEquals("party-1", e[1].imageName)
    }

    @Test fun aFailedRefreshKeepsWhatWeHave() = runBlocking {
        val service = Fake(feed(row("night-a")))
        install(service)
        PartyRepository.refresh()
        service.feed = null
        PartyRepository.refresh()
        assertEquals(listOf("night-a"), PartyRepository.events.value.map { it.id })
    }

    @Test fun planComesFromTheRowElseTheWarehouseRoom() = runBlocking {
        install(Fake(feed(row("night-a"))))
        PartyRepository.refresh()
        assertEquals("floor", PartyRepository.plan("night-a").passZones["ga"])
        assertEquals(WarehouseRoom.zones, PartyRepository.plan("night-a").zones)
        assertEquals(WarehouseRoom, PartyRepository.plan("unknown-id"))
    }

    @Test fun anUnreadableRemainingMapDoesNotLoseTheParties() = runBlocking {
        install(Fake(feed(row("night-a"), remaining = "not json")))
        PartyRepository.refresh()
        assertEquals(listOf("night-a"), PartyRepository.events.value.map { it.id })
        assertNull(PartyRepository.events.value.first().passes.first().remaining)
    }

    private val planRow = """{"id": "night-p", "name": "P", "venue": "Hall", "city": "Pune",
        "starts_at": "2026-12-05T15:30:00+00:00", "ends_at": "2026-12-05T22:30:00+00:00",
        "passes": [{"id": "ga", "name": "GA", "price": 500, "capacity": 100, "zone_id": "vip"}], "status": "published",
        "venue_plan": {"min_x": -10, "max_x": 10, "min_z": -5, "max_z": 20, "stage": {"x0": -4, "z0": -4, "x1": 4, "z1": 0},
          "zones": [{"id": "vip", "name": "VIP", "color": "#FFC34D", "area": {"x0": -5, "z0": 2, "x1": 5, "z1": 9}, "capacity": 40}]}}"""

    @Test fun aVenuePlanRoundTripsThroughTheCache() = runBlocking {
        install(Fake(feed(planRow)))
        PartyRepository.refresh()
        val live = PartyRepository.plan("night-p")
        install(Fake()) // cold start from the cache
        val cached = PartyRepository.plan("night-p")
        assertEquals(live, cached)
        assertEquals(listOf("vip"), cached.zones.map { it.id })
        assertEquals("vip", cached.passZones["ga"])
    }

    @Test fun anAllGarbledReplyIsAFailedRefresh() = runBlocking {
        val service = Fake(feed(row("night-a")))
        install(service)
        PartyRepository.refresh()
        val before = cache.readText()
        service.feed = feed(row("bad1", extra = ""","venue_plan": {"zones": "nope"}"""), "{\"id\": 5}")
        PartyRepository.refresh()
        assertEquals(listOf("night-a"), PartyRepository.events.value.map { it.id })
        assertEquals(before, cache.readText())
    }

    @Test fun aGenuinelyEmptyReplyIsAValidEmptyFeed() = runBlocking {
        val service = Fake(feed(row("night-a")))
        install(service)
        PartyRepository.refresh()
        service.feed = PartyFeed("[]", "{}")
        PartyRepository.refresh()
        assertTrue(PartyRepository.events.value.isEmpty())
    }

    @Test fun hostedRavesHaveNoMap() {
        val hosted = com.ravers.app.features.party.curatedEvents().first().copy(id = "hosted-rave-123")
        assertNull(planFor(hosted))
        assertEquals(WarehouseRoom, planFor(hosted.copy(id = "unknown-party")))
    }

    @Test fun stateIsLoadedOnlyWithTheServerFeed() {
        assertEquals(false, PartyRepository.state.value.loaded)
        assertEquals(PartyRepository.events.value, PartyRepository.state.value.events)
        val fake = Fake(PartyFeed("[" + row("night-a") + "," + row("night-x", status = "cancelled") + "]", "{}"))
        PartyRepository.install(cache, fake) { null }
        runBlocking { PartyRepository.refresh() }
        val s = PartyRepository.state.value
        assertTrue(s.loaded)
        assertEquals(listOf("night-a"), s.events.map { it.id })
        assertEquals(setOf("night-x"), s.cancelledIds)
        PartyRepository.install(null, Fake()) { null }
        assertEquals(false, PartyRepository.state.value.loaded)
    }
}
