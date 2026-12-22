package com.ravers.app.organizer

import com.ravers.app.core.model.HostOrganizer
import com.ravers.app.core.model.HostPartyDraft
import com.ravers.app.core.model.HostPartyField
import com.ravers.app.core.model.HostPartyReply
import com.ravers.app.core.model.HostPartyRequest
import com.ravers.app.core.model.HostPartyStatus
import com.ravers.app.core.model.HostPartyTier
import com.ravers.app.core.model.HostTierDraft
import com.ravers.app.core.model.hostOrganizers
import com.ravers.app.core.model.hostPartyRefusal
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.organizer.HostAdminStore
import com.ravers.app.features.organizer.HostPartyMessages
import com.ravers.app.features.organizer.HostPartyStore
import com.ravers.app.features.organizer.hostPartyWhen
import com.ravers.app.features.organizer.hostStatusLine
import com.ravers.app.features.organizer.hostTierSummary
import com.ravers.app.services.HostPartyServicing
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val IST: ZoneId = ZoneId.of("Asia/Kolkata")
private val NOW = Instant.parse("2026-12-22T06:00:00Z")

/** Host a Party: the server's replies, the form's checks, what gets sent, and the stores behind the screens. */
class HostPartyTest {
    private val mine = """
        {"ok":true,"requests":[{"id":"8C1B6A52-6E0B-4F65-9B3E-0D6F7E1A2B3C","user_id":"0B7D1E2F-1111-2222-3333-444455556666",
          "host_name":"Asha","email":"asha@example.com","phone":"+91 98765 43210","party_name":"Midnight Frequency",
          "description":"Warehouse techno","category":"Techno","city":"Pune","venue":"The Warehouse","address":"Plot 7, Baner",
          "starts_at":"2026-12-20T15:30:00.123456+00:00","ends_at":"2026-12-20T20:30:00+00:00",
          "image_paths":["0b7d1e2f-1111-2222-3333-444455556666/a.jpg"],
          "tiers":[{"name":"Early bird","price":499,"quantity":100},{"name":"VIP","price":1499.0,"quantity":"20"}],
          "extra_info":"","status":"rejected","review_note":"Venue license missing","party_id":null,
          "created_at":"2026-12-14T07:43:01.654321+00:00"}]}
    """

    @Test fun aRequestIsReadInFull() {
        val r = HostPartyReply.parse(mine)
        assertTrue(r.ok)
        val q = r.requests.single()
        assertEquals("8c1b6a52-6e0b-4f65-9b3e-0d6f7e1a2b3c", q.id)
        assertEquals("0b7d1e2f-1111-2222-3333-444455556666", q.userId)
        assertEquals(HostPartyStatus.Rejected, q.status)
        assertEquals("Venue license missing", q.reviewNote)
        assertNull(q.partyId)
        assertNotNull(q.startsAt); assertNotNull(q.endsAt); assertNotNull(q.createdAt)
        assertEquals(listOf(HostPartyTier("Early bird", 499, 100), HostPartyTier("VIP", 1499, 20)), q.tiers)
        assertEquals(120, q.ticketCount)
        assertEquals("Asha", q.organizerLabel)
    }

    @Test fun oneBadRowNeverBlanksTheList() {
        val r = HostPartyReply.parse("""
            {"ok":true,"requests":[
              {"id":"a1","user_id":"u1","party_name":"Neon","status":"published","party_id":"neon-nights","party_status":"published",
               "organizer_display_name":"Rehan","tiers":[],"image_paths":[],"starts_at":"2026-12-20T15:30:00Z"},
              {"user_id":"broken-row-without-id"}, 7,
              {"id":"a2","user_id":"u2","party_name":"Glow","status":"weird","party_id":42,"review_note":"","email":"x@y.in"}]}
        """)
        assertEquals(listOf("a1", "a2"), r.requests.map { it.id })
        assertEquals("published", r.requests[0].partyStatus)
        assertEquals("Rehan", r.requests[0].organizerLabel)
        assertEquals("x@y.in", r.requests[1].organizerLabel)
        assertEquals("42", r.requests[1].partyId)
        assertNull(r.requests[1].reviewNote)
        assertEquals("a status this app doesn't know waits for a person", HostPartyStatus.Pending, r.requests[1].status)
    }

    private val totals = """
        {"ok":true,"organizers":[{"user_id":"U1","name":"Asha","email":"asha@example.com","parties":[
          {"party_id":"midnight-frequency","name":"Midnight Frequency","starts_at":"2026-12-20T15:30:00.5+00:00",
           "status":"published","tickets_sold":120,"bookings":80,"ticket_revenue":59880.00,"token_collected":"12000",
           "receivers":[{"user_id":"ABC-1","email":"door@example.com","name":"Door","total":9000,"receipts":31,"is_organizer":true},
                        {"email":"bar@example.com","name":null,"total":3000.4,"receipts":12}]}]},
          {"user_id":"u2","name":"","email":"","parties":[]}]}
    """

    @Test fun earningsAreRead() {
        val o = HostPartyReply.parse(totals).organizers
        val p = o[0].parties.single()
        assertEquals(120, p.ticketsSold); assertEquals(80, p.bookings)
        assertEquals(59_880L, p.ticketRevenue); assertEquals(12_000L, p.tokenCollected)
        assertEquals(listOf(9000L, 3000L), p.receivers.map { it.total })
        assertTrue(p.receivers[0].isOrganizer); assertFalse(p.receivers[1].isOrganizer)
        assertEquals("bar@example.com", p.receivers[1].label)
        assertEquals(59_880L, o[0].ticketRevenue); assertEquals(12_000L, o[0].tokenCollected)
        assertEquals("Organizer", o[1].label)
    }

    // ───────────────────────── The form ─────────────────────────

    private fun valid() = HostPartyDraft(
        partyName = "Midnight Frequency", description = "Warehouse techno", category = "Techno", city = "Pune", venue = "The Warehouse",
        address = "Plot 7, Baner Road, Pune 411045", day = LocalDate.of(2026, 12, 27),
        tiers = listOf(HostTierDraft(1, "Early bird", "499", "100")), hostName = "Asha", email = "asha@example.com", phone = "+91 98765 43210",
    )

    private fun fields(d: HostPartyDraft, photos: Int = 0) = d.problems(photos, NOW, IST).map { it.field }

    @Test fun aPartyThatEndsAfterMidnightEndsTheNextDay() {
        val d = valid().copy(start = LocalTime.of(21, 0), end = LocalTime.of(3, 0))
        assertEquals(Instant.parse("2026-12-27T15:30:00Z"), d.startsAt(IST))
        assertEquals(Instant.parse("2026-12-27T21:30:00Z"), d.endsAt(IST))
        assertTrue(d.endsNextDay)
        assertFalse(d.copy(end = LocalTime.of(23, 30)).endsNextDay)
        assertEquals("the same time is a whole day later", Instant.parse("2026-12-28T15:30:00Z"), d.copy(end = d.start).endsAt(IST))
    }

    @Test fun theFormChecksWhatTheServerChecks() {
        val ok = valid()
        assertEquals(emptyList<Any>(), ok.problems(6, NOW, IST))
        assertEquals(listOf(HostPartyField.Photos), fields(ok, photos = 7))
        assertEquals(listOf(HostPartyField.PartyName), fields(ok.copy(partyName = " A ")))
        assertEquals(listOf(HostPartyField.PartyName), fields(ok.copy(partyName = "x".repeat(81))))
        assertEquals(listOf(HostPartyField.Description), fields(ok.copy(description = "  ")))
        assertEquals(listOf(HostPartyField.Description), fields(ok.copy(description = "x".repeat(2001))))
        assertEquals(listOf(HostPartyField.Category), fields(ok.copy(category = "")))
        assertEquals(listOf(HostPartyField.City), fields(ok.copy(city = "P")))
        assertEquals(listOf(HostPartyField.Venue), fields(ok.copy(venue = "")))
        assertEquals(listOf(HostPartyField.Address), fields(ok.copy(address = "abc")))
        assertEquals(listOf(HostPartyField.Address), fields(ok.copy(address = "x".repeat(201))))
        assertEquals(listOf(HostPartyField.When), fields(ok.copy(day = LocalDate.of(2026, 12, 20))))
        assertEquals(listOf(HostPartyField.HostName), fields(ok.copy(hostName = "A")))
        assertEquals(listOf(HostPartyField.Email), fields(ok.copy(email = "not-an-email")))
        for (bad in listOf("12345", "9".repeat(21), "98765.43210", "+ - + - +")) assertEquals(bad, listOf(HostPartyField.Phone), fields(ok.copy(phone = bad)))
        assertEquals(listOf(HostPartyField.ExtraInfo), fields(ok.copy(extraInfo = "x".repeat(1001))))
    }

    @Test fun ticketCategoriesAreChecked() {
        val ok = valid()
        fun with(vararg t: HostTierDraft) = fields(ok.copy(tiers = t.toList()))
        assertEquals("free entry is allowed", emptyList<Any>(), with(HostTierDraft(1, "Free", "0", "1")))
        assertEquals(listOf(HostPartyField.Tier(0)), with(HostTierDraft(1, "", "10", "1")))
        assertEquals(listOf(HostPartyField.Tier(0)), with(HostTierDraft(1, "Big", "200001", "10")))
        assertEquals(listOf(HostPartyField.Tier(1)), with(HostTierDraft(1, "A", "1", "1"), HostTierDraft(2, "B", "100", "10001")))
        assertEquals(listOf(HostPartyField.Tiers), with())
        assertEquals(listOf(HostPartyField.Tiers), with(*Array(7) { HostTierDraft(it, "T", "1", "1") }))
    }

    @Test fun everythingIsSentTrimmed() {
        val p = valid().copy(partyName = "  Midnight Frequency ", extraInfo = " 21+ ").payload(listOf("u/1.jpg"), IST)
        assertEquals(
            setOf("host_name", "email", "phone", "party_name", "description", "category", "city", "venue", "address", "starts_at", "ends_at", "image_paths", "tiers", "extra_info"),
            p.keys,
        )
        assertEquals("Midnight Frequency", p.getValue("party_name").jsonPrimitive.content)
        assertEquals("21+", p.getValue("extra_info").jsonPrimitive.content)
        assertEquals("2026-12-27T15:30:00Z", p.getValue("starts_at").jsonPrimitive.content)
        assertEquals("u/1.jpg", p.getValue("image_paths").jsonArray.single().jsonPrimitive.content)
        val tier = p.getValue("tiers").jsonArray.single().jsonObject
        assertEquals("499", tier.getValue("price").jsonPrimitive.content)
        assertFalse("numbers, not text", tier.getValue("price").jsonPrimitive.isString)
    }

    // ───────────────────────── Texts ─────────────────────────

    @Test fun refusalsReadPlainly() {
        assertTrue(HostPartyMessages.forCode("BAD_REQUEST", "phone").contains("contact number"))
        assertTrue(HostPartyMessages.forCode("BAD_REQUEST", "tiers.2.price").contains("tickets"))
        assertTrue(HostPartyMessages.forCode("ALREADY_REVIEWED").contains("already reviewed"))
        assertEquals("You've sent 5 requests today. Try again tomorrow.", HostPartyMessages.forCode("RATE_LIMITED"))
        assertEquals("RATE_LIMITED", hostPartyRefusal("54000 too many RATE_LIMITED"))
        assertEquals("NOT_AUTHENTICATED", hostPartyRefusal("42501 Sign in again."))
        assertNull(hostPartyRefusal("XX000 something else"))
    }

    @Test fun datesAndTicketsReadPlainly() {
        assertEquals("Sun, 27 Dec, 9:00 PM to 3:00 AM (next day)", hostPartyWhen(Instant.parse("2026-12-27T15:30:00Z"), Instant.parse("2026-12-27T21:30:00Z"), IST))
        assertEquals("Sun, 27 Dec, 9:00 PM to 11:30 PM", hostPartyWhen(Instant.parse("2026-12-27T15:30:00Z"), Instant.parse("2026-12-27T18:00:00Z"), IST))
        assertNull(hostPartyWhen(null, null, IST))
        assertEquals("2 ticket types, 120 tickets, ₹499 to ₹1,499", hostTierSummary(HostPartyReply.parse(mine).requests.single().tiers))
        assertEquals("1 ticket type, 10 tickets, free", hostTierSummary(listOf(HostPartyTier("Free", 0, 10))))
        for (s in HostPartyStatus.entries) assertFalse(hostStatusLine(s).contains("—") || hostStatusLine(s).contains("–"))
    }

    // ───────────────────────── Organizers list ─────────────────────────

    @Test fun organizersJoinRequestsWithTakings() {
        val requests = HostPartyReply.parse("""
            {"ok":true,"requests":[
              {"id":"r1","user_id":"u1","party_name":"Old","status":"published","party_id":"midnight-frequency","email":"asha@example.com","created_at":"2026-12-01T00:00:00Z"},
              {"id":"r2","user_id":"u1","party_name":"New","status":"pending","email":"asha@example.com","phone":"98","created_at":"2026-12-10T00:00:00Z"},
              {"id":"r3","user_id":"u3","party_name":"Glow","status":"pending","host_name":"Zed","created_at":"2026-12-11T00:00:00Z"}]}
        """).requests
        val list: List<HostOrganizer> = hostOrganizers(requests, HostPartyReply.parse(totals).organizers)
        assertEquals("most tokens first, then who is waiting", listOf("u1", "u3", "u2"), list.map { it.userId })
        val asha = list[0]
        assertEquals(listOf("r2", "r1"), asha.requests.map { it.id })
        assertEquals("2 parties, 1 live, 1 pending", asha.summary)
        assertEquals("98", asha.phone)
        assertEquals(12_000L, asha.tokens)
        assertEquals("midnight-frequency", asha.party(asha.requests[1])?.partyId)
        assertNull(asha.party(asha.requests[0]))
        assertTrue(asha.matches("glow").not() && asha.matches("OLD") && asha.matches("asha@"))
    }

    // ───────────────────────── Stores ─────────────────────────

    private class Fake : HostPartyServicing {
        var mine = HostPartyReply(ok = true)
        var submit: WalletResult<HostPartyReply> = WalletResult.Approved(HostPartyReply(ok = true, id = "new"))
        var onSubmit: () -> Unit = {}
        var uploads = 0
        var uploadFailsAt = -1
        val removed = mutableListOf<String>()
        val sent = mutableListOf<List<String>>()
        var lists = mutableMapOf<HostPartyStatus?, List<HostPartyRequest>>()
        var review: WalletResult<HostPartyReply> = WalletResult.Approved(HostPartyReply(ok = true, partyId = "glow-1"))
        val reviews = mutableListOf<Triple<String, Boolean, String?>>()
        override suspend fun mine() = WalletResult.Approved(mine)
        override suspend fun list(status: HostPartyStatus?) = WalletResult.Approved(HostPartyReply(ok = true, requests = lists[status].orEmpty()))
        override suspend fun submit(draft: HostPartyDraft, photos: List<String>): WalletResult<HostPartyReply> { sent += photos; onSubmit(); return submit }
        override suspend fun review(id: String, approve: Boolean, note: String?): WalletResult<HostPartyReply> { reviews += Triple(id, approve, note); return review }
        override suspend fun totals() = WalletResult.Approved(HostPartyReply(ok = true))
        override suspend fun uploadPhoto(jpeg: ByteArray): String? = if (uploads == uploadFailsAt) null else "me/${uploads++}.jpg"
        override suspend fun removePhotos(paths: List<String>) { removed += paths }
        override suspend fun photoUrl(path: String): String? = null
    }

    private fun store(f: Fake) = HostPartyStore(f, now = { NOW }, zone = IST)

    private fun request(name: String = "Midnight Frequency", at: String = "2026-12-22T06:00:00Z") = HostPartyReply.parse(
        """{"ok":true,"requests":[{"id":"q","user_id":"me","party_name":"$name","status":"pending","starts_at":"2026-12-27T15:30:00Z","created_at":"$at"}]}""",
    )

    @Test fun sendingUploadsThePhotosThenClearsTheForm() = runBlocking {
        val f = Fake(); val s = store(f)
        s.draft = valid()
        s.addPhoto(byteArrayOf(1)); s.addPhoto(byteArrayOf(2))
        assertTrue(s.send())
        assertEquals(listOf(listOf("me/0.jpg", "me/1.jpg")), f.sent)
        assertEquals("Midnight Frequency", s.sentName)
        assertEquals("", s.draft.partyName)
        assertEquals("who to call stays filled in", "Asha", s.draft.hostName)
        assertTrue(s.photos.isEmpty())
        assertEquals(emptyList<String>(), f.removed)
    }

    @Test fun anUnfinishedFormSendsNothing() = runBlocking {
        val f = Fake(); val s = store(f)
        assertTrue("no errors before the first try", s.shownProblems.isEmpty())
        assertFalse(s.send())
        assertTrue(s.shownProblems.isNotEmpty())
        assertEquals(0, f.sent.size)
    }

    @Test fun aRefusalKeepsTheFormAndThePhotos() = runBlocking {
        val f = Fake().apply { submit = WalletResult.Approved(HostPartyReply(ok = false, code = "BAD_REQUEST", field = "phone")) }
        val s = store(f)
        s.draft = valid(); s.addPhoto(byteArrayOf(1))
        assertFalse(s.send())
        assertTrue(s.error!!.contains("contact number"))
        assertEquals("Midnight Frequency", s.draft.partyName)
        f.submit = WalletResult.Approved(HostPartyReply(ok = true, id = "new"))
        assertTrue(s.send())
        assertEquals("a photo already up isn't sent twice", 1, f.uploads)
    }

    @Test fun aPhotoThatCannotGoUpStopsTheRequest() = runBlocking {
        val f = Fake().apply { uploadFailsAt = 1 }
        val s = store(f)
        s.draft = valid(); s.addPhoto(byteArrayOf(1)); s.addPhoto(byteArrayOf(2))
        assertFalse(s.send())
        assertEquals(0, f.sent.size)
        s.left()
        assertEquals("photos of a request nobody sent are taken down", listOf("me/0.jpg"), f.removed)
    }

    @Test fun aLostAnswerIsNotSentTwice() = runBlocking {
        val f = Fake().apply { submit = WalletResult.Failure(FailureKind.Network) }
        val s = store(f)
        s.draft = valid(); s.addPhoto(byteArrayOf(1))
        // The request arrived but the answer didn't: the list has it.
        f.onSubmit = { f.mine = request() }
        assertTrue(s.send())
        assertEquals("Midnight Frequency", s.sentName)
        s.left()
        assertEquals("its photos stay up", emptyList<String>(), f.removed)
    }

    @Test fun anOlderRequestIsNotTakenForThisOne() = runBlocking {
        val f = Fake().apply { submit = WalletResult.Failure(FailureKind.Network); mine = request(at = "2026-12-21T06:00:00Z") }
        val s = store(f)
        s.draft = valid()
        assertFalse(s.send())
        assertNotNull(s.error)
    }

    @Test fun upToSixPhotos() {
        val s = store(Fake())
        repeat(8) { s.addPhoto(byteArrayOf(it.toByte())) }
        assertEquals(6, s.photos.size)
    }

    @Test fun approvingOpensTheDraftPartyAndRefreshesTheList() = runBlocking {
        val f = Fake()
        f.lists[HostPartyStatus.Pending] = request().requests
        val s = HostAdminStore(f)
        s.loadRequests()
        assertEquals(1, s.pending)
        f.lists[HostPartyStatus.Pending] = emptyList()
        assertNull(s.review("q", approve = true, note = null))
        assertEquals("glow-1", s.approvedPartyId)
        assertEquals(emptyList<Any>(), s.requests)
        assertEquals(0, s.pending)
        f.review = WalletResult.Approved(HostPartyReply(ok = false, code = "ALREADY_REVIEWED"))
        assertTrue(s.review("q", approve = false, note = "  no licence ")!!.contains("already reviewed"))
        assertEquals(Triple("q", false, "no licence"), f.reviews.last())
    }

    @Test fun changingTheFilterShowsNothingOfTheOldOne() = runBlocking {
        val f = Fake()
        f.lists[HostPartyStatus.Pending] = request().requests
        val s = HostAdminStore(f)
        s.loadRequests()
        s.pick(HostPartyStatus.Rejected)
        assertNull(s.requests)
        s.loadRequests()
        assertEquals(emptyList<Any>(), s.requests)
        assertEquals("the count of what waits stays", 1, s.pending)
    }
}
