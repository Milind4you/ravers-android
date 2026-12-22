package com.ravers.app.party

import androidx.compose.ui.graphics.Color
import com.ravers.app.core.model.PartyDraft
import com.ravers.app.core.model.PartyJson
import com.ravers.app.core.model.decodePartyRows
import com.ravers.app.core.model.PartyLineup
import com.ravers.app.core.model.PartyPass
import com.ravers.app.core.model.PartyProblem
import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.model.toDraft
import com.ravers.app.core.model.toEvent
import com.ravers.app.core.model.validateParty
import com.ravers.app.core.model.venuePlan
import com.ravers.app.features.party.Area
import com.ravers.app.features.party.Landmark
import com.ravers.app.features.party.VenuePlan
import com.ravers.app.features.party.VenueZone
import com.ravers.app.features.party.WarehouseRoom
import com.ravers.app.features.party.curatedEvents
import kotlinx.datetime.Instant
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyMappingTest {
    private val json = PartyJson

    // Copied from the seed in supabase/migrations/202611210010_parties.sql (as PostgREST returns it).
    private val planJson = """{
        "min_x": -20, "max_x": 20, "min_z": -7, "max_z": 32,
        "stage": {"x0": -9, "z0": -6, "x1": 9, "z1": 0},
        "zones": [
            {"id": "pit", "name": "FRONT PIT", "color": "#F2051F", "area": {"x0": -9, "z0": 1, "x1": 9, "z1": 8},
             "elevation": 0, "capacity": 150, "view": "Front centre", "entry": "Gate A",
             "includes": ["Barrier access", "Re-entry wristband"], "crowd_density": 2.4},
            {"id": "floor", "name": "MAIN FLOOR", "color": "#5CE1E6", "area": {"x0": -16, "z0": 10, "x1": 16, "z1": 22},
             "elevation": 0, "capacity": 600, "view": "Centre floor", "entry": "Gate A",
             "includes": ["Main floor", "All bars"], "crowd_density": 1.5},
            {"id": "deck", "name": "VIP DECK", "color": "#FFC34D", "area": {"x0": -8, "z0": 24.5, "x1": 8, "z1": 30.5},
             "elevation": 2.4, "capacity": 60, "view": "Above crowd", "entry": "Gate B",
             "includes": ["Private bar", "Seating", "Own toilets"], "crowd_density": 0.6}
        ],
        "landmarks": [{"label": "BAR", "x": -17.5, "z": 16}, {"label": "WATER", "x": 17.5, "z": 9},
                      {"label": "MEDIC", "x": 17.5, "z": 27}, {"label": "EXIT", "x": -15, "z": 30.5}],
        "default_zone": "floor"}"""

    private val voidRowJson = """{
        "id": "evt-void-frequency", "name": "VOID FREQUENCY",
        "venue": "Warehouse 7, Peenya Industrial Area", "city": "Bengaluru", "address": null,
        "starts_at": "2027-01-16T15:30:00+00:00", "ends_at": "2027-01-16T22:30:00+00:00",
        "genres": ["Techno", "Industrial"],
        "about": "Raw industrial techno inside a working warehouse. One room, one system, zero phones on the floor. Strict door, pass and ID only.",
        "about_title": null, "poster_path": "bundled:party-1",
        "lineup": [
            {"time": "21:00", "artist": "NULLPOINT", "is_headline": false},
            {"time": "23:00", "artist": "Tremor Kaur", "is_headline": false},
            {"time": "01:00", "artist": "ARKA", "is_headline": false},
            {"time": "03:00", "artist": "ARKA b2b NULLPOINT", "is_headline": true}],
        "passes": [
            {"id": "p1", "name": "Main Floor · Phase 1", "price": 799, "capacity": 42, "perks": ["Centre floor, all bars"], "zone_id": "floor"},
            {"id": "p2", "name": "Main Floor · Phase 2", "price": 999, "capacity": 120, "perks": ["Centre floor, all bars"], "zone_id": "floor"},
            {"id": "pit", "name": "Front Pit", "price": 1299, "capacity": 30, "perks": ["First 8 m from the stage, barrier access"], "zone_id": "pit"},
            {"id": "deck", "name": "VIP Deck", "price": 2499, "capacity": 12, "perks": ["Raised deck, private bar and seating"], "zone_id": "deck"}],
        "venue_plan": $planJson,
        "status": "published", "created_at": "2026-11-21 10:00:00.123456+00", "updated_at": "2026-11-21T10:00:00Z",
        "updated_by": null}"""

    private val voidRow: PartyRow get() = json.decodeFromString(voidRowJson)
    private val capacities = mapOf("p1" to 42, "p2" to 120, "pit" to 30, "deck" to 12)

    @Test fun seededVoidFrequencyMapsToTheCuratedEvent() {
        val curated = curatedEvents().first { it.id == "evt-void-frequency" }
        val event = voidRow.toEvent({ null }, capacities)
        assertEquals(curated.id, event.id)
        assertEquals(curated.name, event.name)
        assertEquals(curated.venue, event.venue)
        assertEquals(curated.city, event.city)
        assertEquals(curated.genres, event.genres)
        assertEquals(curated.fromPrice, event.fromPrice)
        assertEquals(curated.imageName, event.imageName)
        assertEquals(curated.date, event.date)
        assertEquals(curated.startTimeText, event.startTimeText)
        assertEquals(curated.endTimeText, event.endTimeText)
        assertEquals(curated.about, event.about)
        assertEquals(curated.aboutTitle, event.aboutTitle)
        assertEquals(curated.lineup, event.lineup)
        assertEquals(curated.passes, event.passes) // id, name, detail, price, remaining
    }

    @Test fun timesAreIndiaTime() {
        val event = voidRow.toEvent({ null }, capacities)
        assertEquals("21:00", event.startTimeText)
        assertEquals("04:00", event.endTimeText)
    }

    @Test fun remainingComesFromTheServerAndIsNullWhenAbsent() {
        val event = voidRow.toEvent({ null }, mapOf("p1" to 0, "pit" to 7))
        assertEquals(listOf(0, null, 7, null), event.passes.map { it.remaining })
    }

    @Test fun fromPriceIsTheCheapestPassAndDetailJoinsPerks() {
        val row = voidRow.copy(
            passes = listOf(
                PartyPass("a", "A", 500, 10, listOf("One", "Two")),
                PartyPass("b", "B", 300, 10),
            ),
        )
        val event = row.toEvent({ null }, emptyMap())
        assertEquals(300, event.fromPrice)
        assertEquals("One · Two", event.passes[0].detail)
        assertNull(event.passes[1].detail)
    }

    @Test fun uploadedPosterGoesThroughTheUrlResolver() {
        val row = voidRow.copy(posterPath = "evt-void-frequency/poster.jpg")
        val event = row.toEvent({ "https://cdn.test/$it" }, capacities)
        assertEquals("https://cdn.test/evt-void-frequency/poster.jpg", event.imageName)
        assertEquals("", voidRow.copy(posterPath = null).toEvent({ "x" }, capacities).imageName)
    }

    @Test fun theAddressReachesTheEventAndABlankOneDoesNot() {
        fun shown(address: String?) = voidRow.copy(address = address).toEvent({ null }, capacities).address
        assertEquals("12 Kamala Mills, Lower Parel", shown(" 12 Kamala Mills, Lower Parel "))
        assertNull(shown("  "))
        assertNull(shown(null))
    }

    @Test fun planJsonRoundTrips() {
        val plan: VenuePlan = json.decodeFromString(planJson)
        assertEquals(3, plan.zones.size)
        assertEquals(Color(0xFFF2051F), plan.zones[0].color)
        assertEquals(2.4f, plan.zones[0].crowdDensity)
        assertEquals(2.4f, plan.zones[2].elevation)
        assertEquals(4, plan.landmarks.size)
        assertEquals("floor", plan.defaultZone)
        val encoded = json.encodeToString(plan)
        assertTrue(encoded, encoded.contains("\"#F2051F\""))
        assertTrue(encoded, encoded.contains("\"crowd_density\""))
        assertEquals(plan, json.decodeFromString<VenuePlan>(encoded))
    }

    @Test fun crowdDensityDefaultsWhenAbsent() {
        val zone: VenueZone = json.decodeFromString(
            """{"id":"z","name":"Z","color":"#112233","area":{"x0":0,"z0":0,"x1":1,"z1":1},"capacity":5}""",
        )
        assertEquals(1.5f, zone.crowdDensity)
    }

    @Test fun passZonesComeFromThePassesZoneId() {
        val plan = voidRow.venuePlan()!!
        assertEquals(mapOf("p1" to "floor", "p2" to "floor", "pit" to "pit", "deck" to "deck"), plan.passZones)
        assertEquals("pit", plan.zoneFor(voidRow.toEvent({ null }, capacities).passes[2]).id)
        // A pass without a zone falls back to the default zone.
        val row = voidRow.copy(passes = listOf(PartyPass("x", "X", 100, 5, zoneId = null)))
        assertEquals("floor", row.venuePlan()!!.zoneFor(row.toEvent({ null }, emptyMap()).passes[0]).id)
    }

    @Test fun aRowWithoutAPlanHasNone() {
        assertNull(voidRow.copy(venuePlan = null).venuePlan())
    }

    // ---- validation ----

    private val ist = Instant.parse("2026-11-28T15:30:00Z")
    private fun valid() = voidRow.toDraft()
    private fun problems(d: PartyDraft) = validateParty(d)

    @Test fun theSeededPartyIsValid() = assertEquals(emptyList<PartyProblem>(), problems(valid()))

    @Test fun idRule() {
        assertEquals(listOf(PartyProblem("id")), problems(valid().copy(id = "Ab")))
        assertEquals(listOf(PartyProblem("id")), problems(valid().copy(id = "UPPER-case")))
    }

    @Test fun textLengthRules() {
        val d = valid()
        assertEquals(PartyProblem("name"), problems(d.copy(name = "  ")).single())
        assertEquals(PartyProblem("name"), problems(d.copy(name = "x".repeat(81))).single())
        assertEquals(PartyProblem("venue"), problems(d.copy(venue = "")).single())
        assertEquals(PartyProblem("city"), problems(d.copy(city = "x".repeat(61))).single())
        assertEquals(PartyProblem("address"), problems(d.copy(address = "x".repeat(201))).single())
        assertEquals(PartyProblem("about"), problems(d.copy(about = "x".repeat(2001))).single())
        assertEquals(PartyProblem("about_title"), problems(d.copy(aboutTitle = "x".repeat(41))).single())
    }

    @Test fun timeRules() {
        val d = valid()
        assertEquals(PartyProblem("starts_at"), problems(d.copy(startsAt = null)).single())
        assertEquals(PartyProblem("ends_at"), problems(d.copy(endsAt = null)).single())
        assertEquals(PartyProblem("ends_at"), problems(d.copy(startsAt = ist, endsAt = ist)).single())
    }

    @Test fun genreRules() {
        val d = valid()
        assertEquals(PartyProblem("genres"), problems(d.copy(genres = List(11) { "g" })).single())
        assertEquals(PartyProblem("genres"), problems(d.copy(genres = listOf(""))).single())
        assertEquals(PartyProblem("genres"), problems(d.copy(genres = listOf("x".repeat(41)))).single())
    }

    @Test fun posterRule() {
        val d = valid()
        assertEquals(emptyList<PartyProblem>(), problems(d.copy(posterPath = "")))
        assertEquals(emptyList<PartyProblem>(), problems(d.copy(posterPath = "evt-void-frequency/p.jpg")))
        assertEquals(PartyProblem("poster_path"), problems(d.copy(posterPath = "other-party/p.jpg")).single())
        assertEquals(PartyProblem("poster_path"), problems(d.copy(posterPath = "bundled:Bad Name")).single())
    }

    @Test fun lineupRules() {
        val d = valid()
        assertEquals(PartyProblem("lineup"), problems(d.copy(lineup = List(41) { PartyLineup("21:00", "A") })).single())
        assertEquals(PartyProblem("lineup", 1), problems(d.copy(lineup = listOf(PartyLineup("21:00", "A"), PartyLineup("", "B")))).single())
        assertEquals(PartyProblem("lineup", 0), problems(d.copy(lineup = listOf(PartyLineup("21:00", "x".repeat(81))))).single())
        assertEquals(PartyProblem("lineup", 0), problems(d.copy(lineup = listOf(PartyLineup("x".repeat(17), "A")))).single())
    }

    @Test fun passRules() {
        val d = valid()
        val p = PartyPass("ok", "Ok", 100, 10, zoneId = "floor")
        assertEquals(PartyProblem("passes"), problems(d.copy(passes = emptyList())).single())
        assertEquals(PartyProblem("passes"), problems(d.copy(passes = List(21) { p.copy(id = "p$it") })).single())
        assertEquals(PartyProblem("passes.id", 1), problems(d.copy(passes = listOf(p, p))).single())
        assertEquals(PartyProblem("passes.id", 0), problems(d.copy(passes = listOf(p.copy(id = "Bad_Id")))).single())
        assertEquals(PartyProblem("passes.name", 0), problems(d.copy(passes = listOf(p.copy(name = "")))).single())
        assertEquals(PartyProblem("passes.price", 0), problems(d.copy(passes = listOf(p.copy(price = 0)))).single())
        assertEquals(PartyProblem("passes.price", 0), problems(d.copy(passes = listOf(p.copy(price = 1_000_001)))).single())
        assertEquals(PartyProblem("passes.capacity", 0), problems(d.copy(passes = listOf(p.copy(capacity = 0)))).single())
        assertEquals(PartyProblem("passes.capacity", 0), problems(d.copy(passes = listOf(p.copy(capacity = 100_001)))).single())
        assertEquals(PartyProblem("passes.perks", 0), problems(d.copy(passes = listOf(p.copy(perks = List(11) { "x" })))).single())
        assertEquals(PartyProblem("passes.perks", 0), problems(d.copy(passes = listOf(p.copy(perks = listOf(""))))).single())
        assertEquals(PartyProblem("passes.zone_id", 0), problems(d.copy(passes = listOf(p.copy(zoneId = "nope")))).single())
        // a zone needs a plan
        assertEquals(PartyProblem("passes.zone_id", 0), problems(d.copy(venuePlan = null, passes = listOf(p))).single())
        assertEquals(emptyList<PartyProblem>(), problems(d.copy(venuePlan = null, passes = listOf(p.copy(zoneId = null)))))
    }

    private fun plan() = valid().venuePlan!!
    private fun withPlan(p: VenuePlan) = valid().copy(venuePlan = p)
    private fun zone0(f: (VenueZone) -> VenueZone) = plan().let { it.copy(zones = listOf(f(it.zones[0])) + it.zones.drop(1)) }

    @Test fun planRules() {
        assertEquals(PartyProblem("venue_plan"), problems(withPlan(plan().copy(minX = 20f))).first())
        assertEquals(PartyProblem("venue_plan"), problems(withPlan(plan().copy(minX = -300f, maxX = 300f))).first())
        assertEquals(PartyProblem("venue_plan.stage"), problems(withPlan(plan().copy(stage = Area(-9f, 0f, -9f, 1f)))).single())
        assertEquals(PartyProblem("venue_plan.stage"), problems(withPlan(plan().copy(stage = Area(-30f, -6f, 9f, 0f)))).single())
        assertEquals(PartyProblem("venue_plan.zones"), problems(withPlan(plan().copy(zones = emptyList()))).first())
        assertEquals(PartyProblem("venue_plan.zones"), problems(withPlan(plan().copy(zones = List(21) { plan().zones[0].copy(id = "z$it") }))).first())
        assertEquals(PartyProblem("venue_plan.zones.id", 1), problems(withPlan(plan().copy(zones = listOf(plan().zones[0], plan().zones[0])))).first())
        assertEquals(PartyProblem("venue_plan.zones.name", 0), problems(withPlan(zone0 { it.copy(name = "") })).single())
        assertEquals(PartyProblem("venue_plan.zones.area", 0), problems(withPlan(zone0 { it.copy(area = Area(1f, 1f, 0f, 2f)) })).single())
        assertEquals(PartyProblem("venue_plan.zones.elevation", 0), problems(withPlan(zone0 { it.copy(elevation = 21f) })).single())
        assertEquals(PartyProblem("venue_plan.zones.capacity", 0), problems(withPlan(zone0 { it.copy(capacity = 0) })).single())
        assertEquals(PartyProblem("venue_plan.zones.view", 0), problems(withPlan(zone0 { it.copy(view = "x".repeat(61)) })).single())
        assertEquals(PartyProblem("venue_plan.zones.entry", 0), problems(withPlan(zone0 { it.copy(entry = "x".repeat(61)) })).single())
        assertEquals(PartyProblem("venue_plan.zones.includes", 0), problems(withPlan(zone0 { it.copy(includes = List(11) { "x" }) })).single())
        assertEquals(PartyProblem("venue_plan.zones.crowd_density", 0), problems(withPlan(zone0 { it.copy(crowdDensity = 0f) })).single())
        assertEquals(PartyProblem("venue_plan.zones.crowd_density", 0), problems(withPlan(zone0 { it.copy(crowdDensity = 10.5f) })).single())
        assertEquals(PartyProblem("venue_plan.landmarks", 0), problems(withPlan(plan().copy(landmarks = listOf(Landmark("", 0f, 0f))))).single())
        assertEquals(PartyProblem("venue_plan.landmarks", 0), problems(withPlan(plan().copy(landmarks = listOf(Landmark("X", 99f, 0f))))).single())
        assertEquals(PartyProblem("venue_plan.landmarks"), problems(withPlan(plan().copy(landmarks = List(21) { Landmark("X", 0f, 0f) }))).single())
        assertEquals(PartyProblem("venue_plan.default_zone"), problems(withPlan(plan().copy(defaultZone = "nope"))).single())
    }

    @Test fun aBadColourFailsDecodingWithASerializationException() {
        val bad = runCatching {
            json.decodeFromString<VenueZone>("""{"id":"z","name":"Z","color":"red","area":{"x0":0,"z0":0,"x1":1,"z1":1},"capacity":5}""")
        }
        assertTrue(bad.exceptionOrNull() is kotlinx.serialization.SerializationException)
    }

    @Test fun aBadRowIsSkippedNotTheWholeList() {
        val badRow = voidRowJson.replace("#5CE1E6", "red").replace("evt-void-frequency", "evt-bad")
        val rows = decodePartyRows("[$voidRowJson,$badRow,$voidRowJson]")
        assertEquals(2, rows.size)
        assertEquals("evt-void-frequency", rows[0].id)
    }

    @Test fun explicitNullsDecodeToDefaults() {
        val row = json.decodeFromString<PartyRow>(
            voidRowJson
                .replace("\"perks\": [\"Centre floor, all bars\"], \"zone_id\": \"floor\"", "\"perks\": null, \"zone_id\": \"floor\"")
                .replace("\"is_headline\": true", "\"is_headline\": null")
                .replace("\"elevation\": 2.4", "\"elevation\": null")
                .replace("\"includes\": [\"Private bar\", \"Seating\", \"Own toilets\"]", "\"includes\": null")
                .replace("\"crowd_density\": 0.6", "\"crowd_density\": null")
                .replace("\"view\": \"Above crowd\"", "\"view\": null")
                .replace("\"entry\": \"Gate B\"", "\"entry\": null")
                .replace("\"landmarks\": [", "\"landmarks\": null, \"x_old\": ["),
        )
        assertEquals(emptyList<String>(), row.passes[0].perks)
        assertEquals(false, row.lineup[3].isHeadline)
        val deck = row.venuePlan!!.zones[2]
        assertEquals(0f, deck.elevation)
        assertEquals(emptyList<String>(), deck.includes)
        assertEquals(1.5f, deck.crowdDensity)
        assertEquals("", deck.view)
        assertEquals("", deck.entry)
        assertEquals(emptyList<Landmark>(), row.venuePlan!!.landmarks)
    }

    @Test fun wholeNumberFloatsDecodeAsInts() {
        val row = json.decodeFromString<PartyRow>(
            voidRowJson.replace("\"price\": 799,", "\"price\": 799.0,").replace("\"capacity\": 42,", "\"capacity\": 42.0,"),
        )
        assertEquals(799, row.passes[0].price)
        assertEquals(42, row.passes[0].capacity)
    }

    @Test fun theSeededPlanIsTheBuiltInWarehouseRoom() {
        val plan: VenuePlan = json.decodeFromString(planJson)
        assertEquals(WarehouseRoom, plan.copy(passZones = WarehouseRoom.passZones))
    }
}
