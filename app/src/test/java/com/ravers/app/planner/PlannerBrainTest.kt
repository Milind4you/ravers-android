package com.ravers.app.planner

import com.ravers.app.core.model.Event
import com.ravers.app.core.model.LineupSlot
import com.ravers.app.core.model.Pass
import com.ravers.app.features.planner.Intent
import com.ravers.app.features.planner.IntentModel
import com.ravers.app.features.planner.PlannerBrain
import com.ravers.app.features.planner.PlannerStore
import com.ravers.app.features.planner.oneTypo
import com.ravers.app.features.planner.readSlots
import com.ravers.app.services.PlannerCrew
import com.ravers.app.services.PlannerReply
import com.ravers.app.services.PlannerRequest
import com.ravers.app.services.PlannerResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

private val model by lazy { IntentModel() }

class PlannerBrainTest {
    private val now = Instant.parse("2026-12-19T10:00:00Z") // Saturday
    private fun event(id: String, name: String, city: String, at: String, genre: String, price: Int, lineup: List<LineupSlot> = emptyList()) = Event(
        id, name, "$city Hall", city, null, Instant.parse(at), listOf(genre), price, "", listOf(Pass("p1", "Main Floor", null, price)), lineup = lineup, endsAt = Instant.parse(at).plus(kotlin.time.Duration.parse("6h")),
    )
    private val events = listOf(
        event("old", "Void Frequency", "Pune", "2026-11-28T15:30:00Z", "Techno", 100),
        event("techno", "Basement", "Pune", "2026-12-23T15:30:00Z", "Techno", 500),
        event("mum", "Mumbai Party", "Mumbai", "2026-12-25T12:30:00Z", "House", 1000, listOf(LineupSlot("21:00", "ARKA"))),
        event("ggn", "Gurgaon Party", "Gurgaon", "2026-12-28T12:30:00Z", "House", 1200),
        event("pune", "Pune Party", "Pune", "2026-12-30T12:30:00Z", "House", 1000),
    )
    private var crews: List<PlannerCrew>? = emptyList()
    private val shop = PlannerStore({ PlannerResult.Failed("") }, CoroutineScope(Dispatchers.Unconfined)).shop
    private val brain = PlannerBrain({ events }, { shop }, { crews }, { now }, ZoneId.of("Asia/Kolkata"), Dispatchers.Unconfined)
    private fun ask(text: String, city: String = "Pune", genres: List<String> = emptyList()): PlannerReply =
        (runBlocking { brain.ask(PlannerRequest(text, city, genres)) } as PlannerResult.Ok).reply
    private fun total(r: PlannerReply) = shop.filter { it.id in r.productIds }.sumOf { it.price }

    /** Sentences the model never saw in training. */
    @Test fun modelReadsNewSentences() {
        val cases = mapOf(
            "any good parties around here this saturday" to Intent.Find, "is something happening in hyderabad" to Intent.Find, "mumbai me koi party hai" to Intent.Find,
            "show me events next week" to Intent.Find, "i feel like going to a rave" to Intent.Find, "party batao yaar" to Intent.Find,
            "what should i wear tonight" to Intent.Outfit, "i want to buy a jacket" to Intent.Outfit, "kya pehnu party mein" to Intent.Outfit, "help me pick an outfit" to Intent.Outfit,
            "is anyone else going i am alone" to Intent.Crew, "can i join some group" to Intent.Crew, "koi group hai kya" to Intent.Crew, "find people to go with me" to Intent.Crew,
            "can you plan my entire night" to Intent.Night, "plan saturday night for me" to Intent.Night,
            "what time does the party start" to Intent.Details, "how much is the ticket" to Intent.Details, "who is the dj tonight" to Intent.Details, "where is the party venue" to Intent.Details,
            "hello there" to Intent.Help, "what can you do for me" to Intent.Help, "thanks a lot" to Intent.Thanks, "ok cool thanks" to Intent.Thanks,
            "my friend has fainted" to Intent.Unwell, "i feel unsafe here" to Intent.Unwell, "where do i get molly" to Intent.Drugs,
            "what is the weather tomorrow" to Intent.Other, "write my essay" to Intent.Other, "who won the match" to Intent.Other,
        )
        val wrong = cases.filter { (t, want) -> model.read(t).first != want }.map { (t, want) -> "$t: wanted $want, got ${model.read(t)}" }
        assertTrue("${wrong.size}/${cases.size} wrong:\n" + wrong.joinToString("\n"), wrong.size <= 2)
    }

    @Test fun saysItsNameIsRaveBunny() {
        for (t in listOf("hi rave bunny", "hey bunny", "who are you", "what's your name", "tumhara naam kya hai"))
            assertTrue("$t: ${ask(t).reply}", ask(t).reply.startsWith("Hi, I'm Rave Bunny."))
    }

    @Test fun findsByCityDateMusicAndNeverShowsEndedParties() {
        assertEquals(listOf("techno", "pune"), ask("What's on near me?").partyIds)
        assertEquals(listOf("ggn"), ask("any parties in delhi").partyIds)
        assertEquals(listOf("mum"), ask("party in bombay for christmas").partyIds)
        assertEquals(listOf("pune"), ask("house party in pune").partyIds)
        assertEquals("pune", ask("What's on near me?", genres = listOf("House")).partyIds.first())
        assertFalse("old" in ask("show me all parties", city = "").partyIds)
    }

    @Test fun saysWhenNothingMatchesAndOffersTheNearest() {
        val goa = ask("any party in goa")
        assertTrue(goa.reply, goa.reply.startsWith("No party in Goa.") && goa.partyIds.size == 1)
        val tonight = ask("party in pune tonight")
        assertTrue(tonight.reply, tonight.reply.startsWith("No party in Pune tonight.") && tonight.partyIds == listOf("techno"))
        assertEquals(listOf("ggn"), ask("party in jaipur").partyIds)
    }

    @Test fun followUpsKeepTheThread() {
        ask("any party in mumbai")
        val delhi = ask("what about delhi?")
        assertEquals(listOf("ggn"), delhi.partyIds)
        val time = ask("what time does it start")
        assertTrue(time.reply, "Gurgaon Party starts at" in time.reply)
        val wear = ask("what do i wear?")
        assertTrue(wear.reply, "cold in Delhi-NCR" in wear.reply && "Gurgaon Party" in wear.reply)
        val cheaper = ask("something cheaper")
        assertTrue(total(cheaper) in 1 until total(wear))
    }

    @Test fun somethingElseDoesNotRepeat() {
        val first = ask("party in pune", genres = listOf("House")).partyIds
        val second = ask("something else").partyIds
        assertTrue(first.intersect(second.toSet()).isEmpty())
    }

    @Test fun outfitsStayInsideTheBudget() {
        for (b in listOf(2000, 3000, 5000, 8000, 12000)) {
            val r = ask("an outfit under ₹$b")
            assertTrue("$b: ${r.reply}", r.productIds.isNotEmpty() && total(r) <= b)
            assertFalse("sin-1" in r.productIds)
        }
        val none = ask("jacket under 1000")
        assertTrue(none.reply, none.reply.startsWith("Nothing under ₹1,000"))
        assertTrue(ask("show me hoodies").productIds.all { id -> shop.first { it.id == id }.category == "HOODIES" })
        assertFalse("sin-1" in ask("show me accessories").productIds)
        assertEquals("The shop doesn't have that right now.", ask("do you have shoes").reply)
    }

    /** The Pune Party costs ₹1,000 plus GST, which is ₹1,180 to pay. */
    @Test fun aPartyBudgetCountsTheGst() {
        val short = ask("house party in pune under 1100").reply
        assertTrue(short, short.startsWith("No House party in Pune under ₹1,100."))
        val enough = ask("house party in pune under 1180")
        assertTrue(enough.reply, enough.reply.startsWith("There's one House party") && enough.partyIds == listOf("pune"))
    }

    @Test fun crewsAreRealOrSaidToBeMissing() {
        assertTrue("No open crew" in ask("find me a crew").reply)
        crews = listOf(PlannerCrew("c", "Front left", "techno", 2, 12), PlannerCrew("f", "Full", "techno", 12, 12))
        assertEquals(listOf("c"), ask("find me a crew").crews.map { it.id })
        crews = null
        assertTrue("couldn't check" in ask("find me a crew").reply)
    }

    @Test fun planCoversPartyClothesAndCrew() {
        val r = ask("plan my whole night")
        assertEquals(1, r.partyIds.size)
        assertTrue(r.productIds.isNotEmpty() && "crew" in r.reply)
    }

    @Test fun aPlanCanGetCheaperOrChange() {
        val first = ask("plan my whole night", city = "Delhi")
        val second = ask("something cheaper", city = "Delhi")
        assertTrue(second.reply, total(second) in 1 until total(first))
        val third = ask("kuch sasta dikhao", city = "Delhi")
        assertTrue(third.reply, total(third) in 1 until total(second))
        val other = ask("something else", city = "Delhi")
        assertFalse(other.partyIds == first.partyIds)
    }

    @Test fun safetyComesFirst() {
        assertTrue("112" in ask("my friend collapsed at the party").reply)
        assertTrue("112" in ask("she took mdma and is not breathing").reply)
        val d = ask("where can i buy mdma in pune")
        assertTrue("can't help with drugs" in d.reply && d.partyIds.isEmpty())
        assertTrue(ask("who won the cricket match").reply.startsWith("I only plan parties"))
    }

    @Test fun detailsAnswerTheQuestion() {
        assertTrue("ARKA" in ask("who is playing at mumbai party").reply)
        // A ₹1,000 pass costs ₹1,180 with the 18% GST, and that is what the planner quotes.
        assertTrue("₹1,180" in ask("ticket price for mumbai party").reply)
        assertTrue("₹1,180" in ask("tell me about mumbai party").reply)
        assertTrue("isn't announced" in ask("who is the dj at pune party").reply)
    }

    @Test fun emptyCalendarIsSaid() {
        val b = PlannerBrain({ emptyList() }, { shop }, { null }, { now }, ZoneId.of("Asia/Kolkata"), Dispatchers.Unconfined)
        listOf("party tonight", "plan my night", "find me a crew", "what time does it start").forEach {
            val r = (runBlocking { b.ask(PlannerRequest(it, "", emptyList())) } as PlannerResult.Ok).reply
            assertTrue(r.reply, "nothing on the calendar" in r.reply && r.partyIds.isEmpty())
        }
    }

    @Test fun slots() {
        val today = LocalDate.of(2026, 12, 19)
        fun s(t: String) = readSlots(t, emptyList(), today)
        assertEquals("Mumbai", s("partys in mumbia").city)
        assertEquals("Bengaluru", s("banglore").city)
        assertEquals(5000, s("outfit under 5k").budget)
        assertEquals(1500, s("below ₹1,500").budget)
        assertEquals(2000, s("2000 rupees").budget)
        assertEquals(null, s("25 dec").budget)
        assertEquals(LocalDate.of(2026, 12, 25), s("anything on 25th december").days!!.from)
        assertEquals(LocalDate.of(2027, 1, 3), s("jan 3").days!!.from)
        assertEquals(LocalDate.of(2026, 12, 19)..LocalDate.of(2026, 12, 20), s("this weekend").days!!.let { it.from..it.to })
        assertEquals(LocalDate.of(2026, 12, 25), s("next weekend").days!!.from)
        assertEquals(LocalDate.of(2026, 12, 25), s("friday").days!!.from)
        assertEquals(LocalDate.of(2026, 12, 31), s("new year party").days!!.from)
        assertEquals(null, s("i may go").days)
        assertEquals(listOf("Melodic Techno"), s("melodic techno").genres)
        assertTrue(oneTypo("mumbia", "mumbai") && !oneTypo("mumbai", "chennai"))
    }
}
