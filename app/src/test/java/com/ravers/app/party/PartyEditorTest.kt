package com.ravers.app.party

import com.ravers.app.core.model.PartyLineup
import com.ravers.app.core.model.PartyPass
import com.ravers.app.core.model.PartyProblem
import com.ravers.app.core.model.PartyRow
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.organizer.PartyAdminListStore
import com.ravers.app.features.organizer.PartyEditorStore
import com.ravers.app.features.organizer.PartyEditorStores
import com.ravers.app.features.organizer.ImageBounds
import com.ravers.app.features.organizer.posterPlan
import com.ravers.app.features.organizer.readImageBounds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.io.ByteArrayInputStream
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
        var saveGate: CompletableDeferred<Unit>? = null
        override suspend fun save(body: JsonObject): WalletResult<PartyWriteReply> {
            saves += body
            saveGate?.await()
            return saveReply
        }
        override suspend fun setStatus(id: String, status: String): WalletResult<PartyWriteReply> {
            statuses += id to status
            return statusReply(status)
        }
        var deleteReply: WalletResult<PartyWriteReply> = WalletResult.Approved(PartyWriteReply(ok = true))
        val deletes = mutableListOf<String>()
        override suspend fun delete(id: String): WalletResult<PartyWriteReply> = deleteReply.also { deletes += id }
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
    private fun store(
        service: FakeEditing,
        existing: PartyRow? = null,
        booked: Map<String, Int> = emptyMap(),
        everPublished: Boolean = false,
        isSuperAdmin: Boolean = true,
    ) = PartyEditorStore(service, existing, booked, everPublished = everPublished, isSuperAdmin = isSuperAdmin, afterChange = { refreshes++ }, newFileId = { "file-1" })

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

    // ── Review fixes ──

    @Test fun posterPlanDecodesOnlyTheCropAndKeepsQuality() {
        // 4000x3000 landscape, upright: 2400x3000 crop from x=800, sampled once (3000/2 = 1500 < 1600).
        val p = posterPlan(4000, 3000, 0)
        assertEquals(listOf(800, 0, 2400, 3000), p.src.toList())
        assertEquals(1, p.sample)
        assertEquals(1280 to 1600, p.outW to p.outH)
        // A phone photo stored 4000x3000 with EXIF 90: upright 3000x4000, crop 3000x3750 → source 3750 wide.
        val r = posterPlan(4000, 3000, 90)
        assertEquals(listOf(125, 0, 3750, 3000), r.src.toList())
        assertEquals(1280 to 1600, r.outW to r.outH)
        // 270 and 180 map back the same centred rect.
        assertEquals(listOf(125, 0, 3750, 3000), posterPlan(4000, 3000, 270).src.toList())
        assertEquals(listOf(800, 0, 2400, 3000), posterPlan(4000, 3000, 180).src.toList())
    }

    @Test fun aWidePanoramaIsDownsampledForTheFullDecodeFallback() {
        val p = posterPlan(40_000, 4_000, 0)
        assertEquals(2, p.sample) // crop 3200x4000: 4000/2 = 2000 >= 1600
        // A full decode of 160 Mpx must be sampled to the pixel budget.
        val pixels = (40_000L / p.fallbackSample) * (4_000L / p.fallbackSample)
        assertTrue(pixels <= 16_000_000L)
        assertTrue(p.fallbackSample >= p.sample)
    }

    @Test fun datesAreStrict() {
        assertNull(parseIst("2026-02-30 21:00"))
        assertNull(parseIst("2026-13-01 21:00"))
        assertEquals(Instant.parse("2028-02-29T15:30:00Z"), parseIst("2028-02-29 21:00"))
    }

    @Test fun theStoreSurvivesBeingObtainedAgainForTheSameRoute() {
        val holder = PartyEditorStores()
        var made = 0
        val a = holder.obtain("evt-night") { made++; store(FakeEditing(), row()) }
        a.setName("Changed")
        val b = holder.obtain("evt-night") { made++; store(FakeEditing(), row()) }
        assertTrue(a === b)
        assertEquals("Changed", b.draft.name)
        assertEquals(1, made)
        // A popped route's store is dropped; the next open starts fresh.
        holder.retain(emptySet())
        val c = holder.obtain("evt-night") { made++; store(FakeEditing(), row()) }
        assertFalse(a === c)
        // A new party has its own slot.
        assertFalse(holder.obtain(PartyEditorStores.NEW) { store(FakeEditing()) } === c)
    }

    @Test fun cancelIsOfferedOnlyForAPublishedParty() {
        assertTrue(store(FakeEditing(), row()).canCancel)
        assertFalse(store(FakeEditing(), row(status = "draft")).canCancel)
        assertTrue(store(FakeEditing(), row(status = "draft"), everPublished = true).canCancel)
        assertFalse(store(FakeEditing()).canCancel)
        val s = store(FakeEditing(), row(status = "draft"))
        s.requestCancel()
        assertNull(s.cancelPrompt)
    }

    @Test fun cancellingANeverPublishedDraftSaysSo() = runBlocking {
        val f = FakeEditing()
        f.statusReply = { WalletResult.Approved(PartyWriteReply(ok = false, code = "BAD_REQUEST", field = "status")) }
        val s = store(f, row(status = "draft"), everPublished = true)
        s.requestCancel()
        assertFalse(s.confirmCancel())
        assertEquals(PartyEditorStore.NEVER_PUBLISHED, s.message)
        assertEquals("This draft was never published, so there's nothing to cancel.", PartyEditorStore.NEVER_PUBLISHED)
        assertEquals("draft", s.status)
    }

    @Test fun aTakenIdWithAPosterSaysToRemoveThePoster() = runBlocking {
        val f = FakeEditing()
        val s = validNew(f)
        s.uploadPoster(ByteArray(10))
        f.saveReply = WalletResult.Approved(PartyWriteReply(ok = false, code = "BAD_REQUEST", field = "id"))
        s.save(publish = false)
        assertEquals(PartyEditorStore.ID_TAKEN_POSTER, s.problemMessage(PartyProblem("id")))
        assertTrue(PartyEditorStore.ID_TAKEN_POSTER.contains("Remove the poster to change the ID."))
        assertEquals(PartyEditorStore.ID_LOCKED_HINT, s.idHint)
    }

    @Test fun theIdStopsFollowingTheNameOnceAPosterStarts() = runBlocking {
        val f = FakeEditing()
        val s = validNew(f)
        assertTrue(s.beginPoster())
        assertTrue(s.posterWorking)
        assertFalse(s.idEditable)
        s.setName("Something Else")
        assertEquals("void-frequency-2", s.draft.id)
        s.setId("other")
        assertEquals("void-frequency-2", s.draft.id)
        // A failed read ends the work without a poster; the id is free again.
        s.posterFailed("Couldn't read that image.")
        assertFalse(s.posterWorking)
        assertTrue(s.idEditable)
        assertTrue(s.beginPoster())
        assertEquals("void-frequency-2/file-1.jpg", s.uploadPoster(ByteArray(10)))
        assertFalse(s.posterWorking)
    }

    @Test fun theGenresTextIsKeptAsTyped() {
        val s = store(FakeEditing(), row().copy(genres = listOf("Techno", "House")))
        assertEquals("Techno, House", s.genresText)
        s.setGenres("Techno, ")
        assertEquals("Techno, ", s.genresText)
        assertEquals(listOf("Techno"), s.draft.genres)
    }

    // ── Review round 2 ──

    /** Like BitmapFactory.decodeStream with inJustDecodeBounds: returns null, the sizes come back as a side effect. */
    private fun fakeBoundsDecode(w: Int, h: Int): (java.io.InputStream, ImageBounds) -> Unit = { _, b ->
        val result: Any? = run { b.width = w; b.height = h; null }
        assertNull(result)
    }

    @Test fun boundsAreReadEvenThoughTheBoundsDecodeReturnsNull() {
        var closed = false
        val stream = object : ByteArrayInputStream(ByteArray(4)) { override fun close() { closed = true; super.close() } }
        assertEquals(4000 to 3000, readImageBounds({ stream }, fakeBoundsDecode(4000, 3000)))
        assertTrue(closed)
    }

    @Test fun boundsAreNullOnlyForAMissingStreamOrNoSize() {
        assertNull(readImageBounds({ null }, fakeBoundsDecode(4000, 3000)))
        assertNull(readImageBounds({ ByteArrayInputStream(ByteArray(4)) }, fakeBoundsDecode(0, 3000)))
        assertNull(readImageBounds({ ByteArrayInputStream(ByteArray(4)) }, fakeBoundsDecode(-1, -1)))
    }

    @Test fun aCancelRefusedOnStatusForAPublishedPartyMeansItIsAlreadyCancelled() = runBlocking {
        val f = FakeEditing()
        f.statusReply = { WalletResult.Approved(PartyWriteReply(ok = false, code = "BAD_REQUEST", field = "status")) }
        val s = store(f, row())
        s.requestCancel()
        assertFalse(s.confirmCancel())
        assertEquals(PartyEditorStore.CANCELLED, s.message)
        assertEquals("cancelled", s.status)
        assertTrue(s.readOnly)
    }

    @Test fun publishingInThisSessionMakesTheDraftCancellableAfterUnpublish() = runBlocking {
        val f = FakeEditing()
        val s = store(f, row(status = "draft"))
        assertFalse(s.canCancel)
        assertTrue(s.setStatus("published"))
        assertTrue(s.setStatus("draft"))
        assertEquals("draft", s.status)
        assertTrue(s.canCancel)
        // Also through Save + publish on a new party.
        val n = validNew(FakeEditing())
        n.save(publish = true)
        n.setStatus("draft")
        assertTrue(n.canCancel)
    }

    @Test fun aPosterPickWhileSavingSaysToWait() = runBlocking {
        val f = FakeEditing()
        f.saveGate = CompletableDeferred()
        val s = store(f, row())
        val job = launch { s.save(publish = false) }
        while (!s.busy) yield()
        assertFalse(s.beginPoster())
        assertEquals(PartyEditorStore.POSTER_WAIT_SAVE, s.message)
        assertEquals("Wait for the save to finish, then add the poster.", PartyEditorStore.POSTER_WAIT_SAVE)
        f.saveGate!!.complete(Unit)
        job.join()
        assertTrue(s.beginPoster())
    }

    // ── Venue (Task 7) ──

    @Test fun startingACustomPlanCopiesTheWarehouseAndKeepsPassSpots() {
        val f = FakeEditing()
        val s = store(f, row(status = "draft").copy(passes = listOf(PartyPass("pit", "Pit", 999, 50), PartyPass("vip", "VIP", 2999, 20))))
        assertNull(s.draft.venuePlan)
        s.startCustomPlan()
        assertEquals(listOf("pit", "floor", "deck"), s.draft.venuePlan!!.zones.map { it.id })
        assertEquals(listOf("pit", null), s.draft.passes.map { it.zoneId })
        // The body carries the plan, colours as #RRGGBB.
        val body = com.ravers.app.features.organizer.partySaveBody(s.draft, isNew = false).toString()
        assertTrue(body.contains("\"color\":\"#F2051F\""))
        // Back to the built-in room: the pit pass stands in the pit there too, so its zone_id is dropped.
        assertNull(s.useBuiltInRoom())
        assertNull(s.draft.venuePlan)
        assertEquals(listOf(null, null), s.draft.passes.map { it.zoneId })
    }

    @Test fun theBuiltInRoomIsRefusedWhileAPassStandsInACustomZone() {
        val s = store(FakeEditing(), row(status = "draft"))
        s.startCustomPlan()
        val id = s.addZone()!!
        s.setPassZone(0, id)
        assertNotNullMessage(s.useBuiltInRoom())
        assertTrue(s.draft.venuePlan != null)
        // Nor can that zone be removed; another can.
        assertTrue(s.removeZone(id)!!.contains("Phase 1"))
        assertNull(s.removeZone("deck"))
        assertEquals(listOf("pit", "floor", id), s.draft.venuePlan!!.zones.map { it.id })
    }

    @Test fun zoneEditsClearTheirProblemsAndStayValid() = runBlocking {
        val f = FakeEditing()
        val s = store(f, row(status = "draft"))
        s.startCustomPlan()
        s.setZoneName("deck", "")
        s.setZoneCapacity("deck", 0)
        assertTrue(s.save(publish = false) is SaveResult.Invalid)
        assertEquals(listOf(PartyProblem("venue_plan.zones.name", 2), PartyProblem("venue_plan.zones.capacity", 2)), s.problems)
        s.setZoneName("deck", "SKY DECK")
        assertEquals(listOf(PartyProblem("venue_plan.zones.capacity", 2)), s.problems)
        s.setZoneCapacity("deck", 80)
        s.setRoomSize(30f, 25f)
        s.moveZoneBy("pit", 0f, -10f)
        assertEquals(SaveResult.Saved("draft"), s.save(publish = false))
        assertEquals(1, f.saves.size)
    }

    private fun assertNotNullMessage(m: String?) = assertTrue("expected a message", !m.isNullOrBlank())

    // ── Organizers (party pass) ──

    @Test fun organizersCanNotCancel() {
        val s = store(FakeEditing(), row(), everPublished = true, isSuperAdmin = false)
        assertFalse(s.canCancel)
        assertTrue(store(FakeEditing(), row(), everPublished = true).canCancel)
    }

    @Test fun anOrganizerSavesANewPartyBeforeAddingAPoster() {
        val s = store(FakeEditing(), isSuperAdmin = false)
        assertFalse(s.beginPoster())
        assertEquals(PartyEditorStore.SAVE_FIRST_POSTER, s.message)
        assertTrue("an existing party takes a poster", store(FakeEditing(), row(), isSuperAdmin = false).beginPoster())
    }

    @Test fun aTakenBackPassSaysSoAndKeepsTheForm() = runBlocking {
        val f = FakeEditing()
        f.saveReply = WalletResult.Approved(PartyWriteReply(ok = false, code = "NO_PASS"))
        val s = validNew(f)
        s.save(publish = false)
        assertEquals(PartyEditorStore.NO_PASS, s.message)
        assertTrue(s.isNew)
        assertEquals("Void Frequency 2", s.draft.name)
    }

    // ── Delete (super admins) ──

    @Test fun superAdminsDeleteAfterConfirming() = runBlocking {
        val f = FakeEditing()
        val s = store(f, row())
        assertTrue(s.canDelete)
        assertFalse("nothing sent without the prompt", s.confirmDelete())
        s.requestDelete()
        assertTrue(s.confirmDelete())
        assertTrue(s.deleted)
        assertEquals(listOf("evt-night"), f.deletes)
        assertEquals(1, refreshes)
    }

    @Test fun deletingAPartyWithSalesSaysCancelFirst() = runBlocking {
        val f = FakeEditing()
        f.deleteReply = WalletResult.Approved(PartyWriteReply(ok = false, code = "HAS_SALES"))
        val s = store(f, row())
        s.requestDelete()
        assertFalse(s.confirmDelete())
        assertFalse(s.deleted)
        assertEquals(PartyEditorStore.DELETE_HAS_SALES, s.message)
    }

    @Test fun organizersAndNewDraftsCanNotDelete() {
        assertFalse(store(FakeEditing(), row(), isSuperAdmin = false).canDelete)
        assertFalse(store(FakeEditing()).canDelete)
    }
}
