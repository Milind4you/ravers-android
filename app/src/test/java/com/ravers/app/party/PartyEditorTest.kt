package com.ravers.app.party

import com.ravers.app.core.model.PartyLineup
import com.ravers.app.core.model.PartyPass
import com.ravers.app.core.model.PartyProblem
import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.organizer.PartyAdminListStore
import com.ravers.app.features.organizer.PartyEditorStore
import com.ravers.app.features.organizer.SaveResult
import com.ravers.app.features.organizer.bookedSeats
import com.ravers.app.features.organizer.formatIst
import com.ravers.app.features.organizer.parseIst
import com.ravers.app.features.organizer.partySaveBody
import com.ravers.app.features.organizer.partySlug
import com.ravers.app.features.organizer.posterCrop
import com.ravers.app.features.organizer.posterSize
import com.ravers.app.services.PartyAdminList
import com.ravers.app.services.PartyEditing
import com.ravers.app.services.PartyWriteReply
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyEditorTest {

    private class FakeEditing : PartyEditing {
        val saves = mutableListOf<JsonObject>()
        val statuses = mutableListOf<Pair<String, String>>()
        val uploads = mutableListOf<Pair<String, Int>>()
        var saveReply: WalletResult<PartyWriteReply> = WalletResult.Approved(PartyWriteReply(ok = true, status = "draft"))
        var statusReply: (String) -> WalletResult<PartyWriteReply> = { WalletResult.Approved(PartyWriteReply(ok = true, status = it)) }
        var uploadReply: WalletResult<Unit> = WalletResult.Approved(Unit)
        var listReply: WalletResult<PartyAdminList> = WalletResult.Approved(PartyAdminList(emptyList(), emptyMap()))

        override suspend fun list() = listReply
        override suspend fun save(body: JsonObject): WalletResult<PartyWriteReply> { saves += body; return saveReply }
        override suspend fun setStatus(id: String, status: String): WalletResult<PartyWriteReply> {
            statuses += id to status
            return statusReply(status)
        }
        override suspend fun uploadPoster(path: String, jpeg: ByteArray): WalletResult<Unit> {
            uploads += path to jpeg.size
            return uploadReply
        }
    }

    private val start = Instant.parse("2026-12-05T15:30:00Z")
    private val end = Instant.parse("2026-12-05T22:30:00Z")

    private fun row(status: String = "published") = PartyRow(
        id = "evt-night", name = "NIGHT", venue = "Hall", city = "Pune", startsAt = start, endsAt = end,
        lineup = listOf(PartyLineup("21:00", "A")),
        passes = listOf(PartyPass("p1", "Phase 1", 799, 40), PartyPass("p2", "Phase 2", 999, 100)),
        status = status,
    )

    private var refreshes = 0
    private fun store(service: FakeEditing, existing: PartyRow? = null, booked: Map<String, Int> = emptyMap()) =
        PartyEditorStore(service, existing, booked, afterChange = { refreshes++ }, newFileId = { "file-1" })

    /** A new draft that passes validation. */
    private fun validNew(service: FakeEditing): PartyEditorStore = store(service).apply {
        setName("Void Frequency 2")
        setVenue("Hall"); setCity("Pune")
        setStartText("2026-12-05 21:00"); setEndText("2026-12-06 04:00")
        addPass(); setPassName(0, "General"); setPassPrice(0, 500); setPassCapacity(0, 100)
    }

    // ── New draft and slug ──

    @Test fun aNewDraftStartsEmptyWithASlugFromTheName() {
        val s = store(FakeEditing())
        assertTrue(s.isNew)
        assertEquals("", s.draft.id)
        assertEquals("", s.draft.name)
        assertTrue(s.draft.passes.isEmpty() && s.draft.lineup.isEmpty())
        assertEquals("draft", s.status)
        s.setName("Void Frequency 2")
        assertEquals("void-frequency-2", s.draft.id)
    }

    @Test fun slugRules() {
        assertEquals("void-frequency-2", partySlug("Void Frequency 2"))
        assertEquals("bassment-004", partySlug("  BASSMENT · 004!! "))
        assertEquals("", partySlug("···"))
        assertEquals(64, partySlug("a".repeat(100)).length)
        assertEquals("ab", partySlug("ab-" + "c".repeat(10), max = 3))
    }

    @Test fun aHandEditedIdStopsFollowingTheName() {
        val s = store(FakeEditing())
        s.setName("One")
        s.setId("my-party")
        s.setName("Two")
        assertEquals("my-party", s.draft.id)
    }

    @Test fun anExistingPartyKeepsItsId() {
        val s = store(FakeEditing(), row())
        assertFalse(s.isNew)
        assertFalse(s.idEditable)
        s.setName("Renamed")
        assertEquals("evt-night", s.draft.id)
    }

    // ── Save ──

    @Test fun isNewIsSentOnlyWhenCreating() = runBlocking {
        val f = FakeEditing()
        val s = validNew(f)
        assertEquals(SaveResult.Saved("draft"), s.save(publish = false))
        assertTrue(f.saves[0]["is_new"]!!.jsonPrimitive.boolean)
        assertFalse(s.isNew)
        s.save(publish = false)
        assertNull(f.saves[1]["is_new"])
        assertEquals(2, refreshes)
    }

    @Test fun theSaveBodyUsesTheServerFieldNames() {
        val body = partySaveBody(store(FakeEditing(), row()).draft, isNew = false)
        assertEquals("evt-night", body["id"]!!.jsonPrimitive.content)
        assertEquals("2026-12-05T15:30:00Z", body["starts_at"]!!.jsonPrimitive.content)
        assertTrue(body.containsKey("ends_at") && body.containsKey("passes") && body.containsKey("lineup"))
        assertNull(body["is_new"])
    }

    @Test fun clientValidationStopsTheSave() = runBlocking {
        val f = FakeEditing()
        val s = store(f)
        val r = s.save(publish = false)
        assertTrue(r is SaveResult.Invalid)
        assertTrue(f.saves.isEmpty())
        assertTrue(s.problems.any { it.field == "name" })
        assertTrue(s.problems.any { it.field == "passes" })
    }

    @Test fun saveMapsBadRequestToAFieldError() = runBlocking {
        val f = FakeEditing()
        f.saveReply = WalletResult.Approved(PartyWriteReply(ok = false, code = "BAD_REQUEST", field = "lineup", index = 0))
        val s = store(f, row())
        val r = s.save(publish = false)
        assertEquals(SaveResult.Invalid(listOf(PartyProblem("lineup", 0))), r)
        assertEquals(listOf(PartyProblem("lineup", 0)), s.problems)
        assertEquals(0, refreshes)
    }

    @Test fun aTakenIdOnCreateSaysSo() = runBlocking {
        val f = FakeEditing()
        f.saveReply = WalletResult.Approved(PartyWriteReply(ok = false, code = "BAD_REQUEST", field = "id"))
        val s = validNew(f)
        s.save(publish = false)
        assertEquals(listOf(PartyProblem("id")), s.problems)
        assertEquals(PartyEditorStore.ID_TAKEN, s.problemMessage(PartyProblem("id")))
        assertTrue(s.isNew)
    }

    @Test fun saveMapsPassSoldToThePassRow() = runBlocking {
        val f = FakeEditing()
        f.saveReply = WalletResult.Approved(
            PartyWriteReply(ok = false, code = "PASS_SOLD", field = "passes.capacity", passId = "p2", sold = 12),
        )
        val s = store(f, row())
        s.save(publish = false)
        assertEquals(listOf(PartyProblem("passes.capacity", 1)), s.problems)
        assertTrue(s.problemMessage(PartyProblem("passes.capacity", 1)).contains("12"))
    }

    @Test fun aRemovedSoldPassIsAPartyLevelError() = runBlocking {
        val f = FakeEditing()
        f.saveReply = WalletResult.Approved(PartyWriteReply(ok = false, code = "PASS_SOLD", field = "passes", passId = "gone"))
        val s = store(f, row())
        val r = s.save(publish = false)
        assertEquals(SaveResult.Invalid(listOf(PartyProblem("passes"))), r)
        assertNotNullMessage(s.message)
    }

    @Test fun notAdminAndTransportFailuresBecomeMessages() = runBlocking {
        val f = FakeEditing()
        f.saveReply = WalletResult.Approved(PartyWriteReply(ok = false, code = "NOT_ADMIN"))
        val s = store(f, row())
        assertTrue(s.save(publish = false) is SaveResult.Failed)
        assertEquals(PartyEditorStore.NOT_ADMIN, s.message)
        f.saveReply = WalletResult.Failure(FailureKind.Network)
        assertTrue(s.save(publish = false) is SaveResult.Failed)
        assertTrue(s.problems.isEmpty())
    }

    @Test fun publishSavesThenPublishesThenRefreshes() = runBlocking {
        val f = FakeEditing()
        val s = validNew(f)
        assertEquals(SaveResult.Saved("published"), s.save(publish = true))
        assertEquals(listOf("void-frequency-2" to "published"), f.statuses)
        assertEquals("published", s.status)
        assertTrue(refreshes >= 1)
    }

    @Test fun aRefusedPublishShowsTheProblemAndStaysDraft() = runBlocking {
        val f = FakeEditing()
        f.statusReply = { WalletResult.Approved(PartyWriteReply(ok = false, code = "BAD_REQUEST", field = "passes.zone_id", index = 0)) }
        val s = validNew(f)
        val r = s.save(publish = true)
        assertEquals(SaveResult.Invalid(listOf(PartyProblem("passes.zone_id", 0))), r)
        assertEquals("draft", s.status)
        assertFalse(s.isNew)
    }

    @Test fun unpublishSetsDraftAndRefreshes() = runBlocking {
        val f = FakeEditing()
        val s = store(f, row())
        assertTrue(s.setStatus("draft"))
        assertEquals(listOf("evt-night" to "draft"), f.statuses)
        assertEquals("draft", s.status)
        assertEquals(1, refreshes)
    }

    // ── Sold passes ──

    @Test fun aSoldPassCantChangePriceOrBeDeleted() {
        val s = store(FakeEditing(), row(), booked = mapOf("p1" to 3))
        assertTrue(s.isPassLocked(0))
        assertFalse(s.canEditPrice(0))
        assertFalse(s.canDeletePass(0))
        assertEquals(3, s.minCapacity(0))
        assertTrue(s.canEditPrice(1))
        assertTrue(s.canDeletePass(1))
        // The store refuses too, not just the UI.
        s.setPassPrice(0, 1)
        s.deletePass(0)
        assertEquals(799, s.draft.passes[0].price)
        assertEquals(2, s.draft.passes.size)
    }

    @Test fun bookedSeatsComeFromCapacityMinusRemaining() {
        val r = row()
        assertEquals(mapOf("p1" to 2), bookedSeats(r, mapOf("evt-night" to mapOf("p1" to 38, "p2" to 100))))
        assertEquals(emptyMap<String, Int>(), bookedSeats(r, emptyMap()))
    }

    @Test fun aSavedPassKeepsItsIdButANewOneFollowsItsName() {
        val s = store(FakeEditing(), row())
        s.setPassName(0, "Early Bird")
        assertEquals("p1", s.draft.passes[0].id)
        s.addPass()
        s.setPassName(2, "VIP Deck")
        assertEquals("vip-deck", s.draft.passes[2].id)
        s.addPass()
        s.setPassName(3, "VIP Deck")
        assertEquals("vip-deck-2", s.draft.passes[3].id)
    }

    // ── Cancel ──

    @Test fun cancelAsksForConfirmationFirst() = runBlocking {
        val f = FakeEditing()
        val s = store(f, row())
        s.requestCancel()
        assertEquals("Refunds every pass as Rave Tokens. This can't be undone.", s.cancelPrompt)
        assertEquals("Refunds every pass as Rave Tokens. This can't be undone.", PartyEditorStore.CANCEL_CONFIRM)
        assertTrue(f.statuses.isEmpty())
        s.dismissCancel()
        assertNull(s.cancelPrompt)
        s.requestCancel()
        assertTrue(s.confirmCancel())
        assertEquals(listOf("evt-night" to "cancelled"), f.statuses)
        assertEquals("cancelled", s.status)
        assertTrue(s.readOnly)
        assertNull(s.cancelPrompt)
        assertEquals(1, refreshes)
    }

    @Test fun aCancelledPartyIsReadOnly() {
        val s = store(FakeEditing(), row(status = "cancelled"))
        assertTrue(s.readOnly)
        s.setName("Changed")
        assertEquals("NIGHT", s.draft.name)
    }

    // ── Lineup ──

    @Test fun lineupRowsAddMoveAndRemove() {
        val s = store(FakeEditing(), row())
        s.addSlot()
        s.setSlotArtist(1, "B")
        s.moveSlot(1, -1)
        assertEquals(listOf("B", "A"), s.draft.lineup.map { it.artist })
        s.removeSlot(0)
        assertEquals(listOf("A"), s.draft.lineup.map { it.artist })
    }

    // ── Times and genres ──

    @Test fun timesAreIndiaTime() {
        assertEquals(Instant.parse("2026-12-05T15:30:00Z"), parseIst("2026-12-05 21:00"))
        assertNull(parseIst("5 Dec 9pm"))
        assertEquals("2026-12-05 21:00", formatIst(start))
        val s = store(FakeEditing(), row())
        assertEquals("2026-12-05 21:00", s.startText)
        s.setStartText("nope")
        assertNull(s.draft.startsAt)
    }

    @Test fun genresSplitOnCommas() {
        val s = store(FakeEditing())
        s.setGenres("Techno, House , ,Acid")
        assertEquals(listOf("Techno", "House", "Acid"), s.draft.genres)
    }

    // ── Poster ──

    @Test fun posterUploadsUnderThePartyIdAndLocksTheId() = runBlocking {
        val f = FakeEditing()
        val s = validNew(f)
        val path = s.uploadPoster(ByteArray(10))
        assertEquals("void-frequency-2/file-1.jpg", path)
        assertEquals(listOf("void-frequency-2/file-1.jpg" to 10), f.uploads)
        assertEquals(path, s.draft.posterPath)
        assertFalse(s.idEditable)
        s.setName("Other")
        assertEquals("void-frequency-2", s.draft.id)
    }

    @Test fun posterNeedsAValidIdAndAtMost5Mb() = runBlocking {
        val f = FakeEditing()
        val s = store(f)
        assertNull(s.uploadPoster(ByteArray(10)))
        assertTrue(s.problems.any { it.field == "id" })
        s.setName("Night")
        assertNull(s.uploadPoster(ByteArray(5 * 1024 * 1024 + 1)))
        assertTrue(f.uploads.isEmpty())
        f.uploadReply = WalletResult.Failure(FailureKind.Network)
        assertNull(s.uploadPoster(ByteArray(10)))
        assertEquals("", s.draft.posterPath)
    }

    @Test fun posterCropIsCentred4by5() {
        // Landscape 2000x1000: 800x1000 from x=600.
        assertEquals(listOf(600, 0, 800, 1000), posterCrop(2000, 1000).toList())
        // Tall 1000x2000: 1000x1250 from y=375.
        assertEquals(listOf(0, 375, 1000, 1250), posterCrop(1000, 2000).toList())
        // Long side down to 1600 px; smaller images are never upscaled.
        assertEquals(1280 to 1600, posterSize(3200, 4000))
        assertEquals(800 to 1000, posterSize(800, 1000))
    }

    // ── Admin list ──

    @Test fun theAdminListKeepsDraftsAndRemaining() = runBlocking {
        val f = FakeEditing()
        f.listReply = WalletResult.Approved(PartyAdminList(listOf(row("draft"), row()), mapOf("evt-night" to mapOf("p1" to 1))))
        val list = PartyAdminListStore(f)
        list.refresh()
        assertEquals(listOf("draft", "published"), list.rows.map { it.status })
        assertEquals(mapOf("p1" to 39), list.booked("evt-night"))
        assertNull(list.error)
        f.listReply = WalletResult.Failure(FailureKind.Network)
        list.refresh()
        assertEquals(2, list.rows.size)
        assertTrue(list.error != null)
    }

    private fun assertNotNullMessage(m: String?) = assertTrue("expected a message", !m.isNullOrBlank())
}
