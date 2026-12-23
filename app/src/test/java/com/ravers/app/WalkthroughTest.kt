package com.ravers.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.ravers.app.app.AppTab
import com.ravers.app.app.landingTab
import com.ravers.app.core.model.Event
import com.ravers.app.core.model.Pass
import com.ravers.app.features.onboarding.TourLeg
import com.ravers.app.features.onboarding.TourMove
import com.ravers.app.features.onboarding.TourPage
import com.ravers.app.features.onboarding.TourPath
import com.ravers.app.features.onboarding.TourPlan
import com.ravers.app.features.onboarding.TourSpot
import com.ravers.app.features.onboarding.TourStance
import com.ravers.app.features.onboarding.TourSteps
import com.ravers.app.features.onboarding.TourSwipe
import com.ravers.app.features.onboarding.Walkthrough
import com.ravers.app.features.onboarding.tourBunnyHeight
import com.ravers.app.features.onboarding.tourHopRise
import com.ravers.app.features.onboarding.tourHopTravel
import com.ravers.app.features.onboarding.tourIdleMove
import com.ravers.app.features.party.tourParty
import java.io.File
import kotlin.time.Duration.Companion.days
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app tour: who gets it, what a press, Next, Back, Skip and Done do, and where the bunny goes.
 * The same rules as iOS WalkthroughTests.
 */
class WalkthroughTest {
    private var saved = 0
    private fun tour(seen: Boolean = false, pass: Boolean = true) = Walkthrough(seen) { saved++ }.apply { hasPass = pass }

    private fun at(spot: TourSpot, pass: Boolean = true) = tour(pass = pass).apply {
        start()
        while (step?.spot != spot && !isLast) next()
    }

    /** Presses the lit button and lets the tour go on, as on screen. */
    private fun Walkthrough.press() {
        val i = index!!
        pressed(step!!.spot)
        moveOn(i)
        settle()
    }

    @Test fun startsByItselfOnlyOnce() {
        val t = tour()
        assertTrue(t.due)
        t.start()
        assertFalse("already running", t.due)
        t.finish()
        assertFalse(t.due)
        assertEquals(1, saved)
        assertFalse(tour(seen = true).due)
    }

    @Test fun pressingEveryLitButtonWalksTheWholeTour() {
        for (pass in listOf(true, false)) {
            saved = 0
            val t = tour(pass = pass).apply { start() }
            val seen = mutableListOf<TourSpot>()
            while (t.active) {
                seen += t.step!!.spot
                assertTrue("goes round in circles", seen.size < 40)
                t.press()
            }
            assertEquals(1, saved)
            assertEquals(pass, TourSpot.Qr in seen)
            assertEquals(pass, TourSpot.CloseQr in seen)
            assertEquals(!pass, TourSpot.NoPass in seen)
            assertEquals(TourSpot.Button, seen.last())
        }
    }

    @Test fun onlyTheLitButtonCounts() {
        val t = at(TourSpot.Heart)
        t.pressed(TourSpot.PartyTab)
        t.pressed(TourSpot.Back)
        assertFalse(t.done)
        t.pressed(TourSpot.Heart)
        assertTrue(t.done)
    }

    @Test fun nextDoesTheSameWithoutPressing() {
        val t = at(TourSpot.Party)
        assertEquals(AppTab.Party, t.section)
        assertEquals(TourPage.Root, t.page)
        t.next()
        assertEquals(TourSpot.Pass, t.step?.spot)
        assertEquals(TourPage.Event, t.page)
    }

    /** Back leaves an opened page for the step that opened it. */
    @Test fun backClosesAnOpenedPage() {
        val t = at(TourSpot.Book)
        t.back()
        assertEquals(TourSpot.Party, t.step?.spot)
        t.back()
        assertEquals(TourSpot.PartyTab, t.step?.spot)
        assertEquals(AppTab.Home, t.section)
        val first = tour().apply { start(); back() }
        assertEquals(0, first.index)
        // Without a pass, Back from Partner's tab goes to the empty Vault.
        val none = at(TourSpot.PartnerTab, pass = false).apply { back() }
        assertEquals(TourSpot.NoPass, none.step?.spot)
    }

    @Test fun aMissingButtonIsSkipped() {
        // No parties: everything on the party's page goes too.
        var t = at(TourSpot.Party)
        t.skipMissing(t.index!!)
        assertEquals(TourSpot.VaultTab, t.step?.spot)
        // One kind of pass only: the page stays open.
        t = at(TourSpot.Pass)
        t.skipMissing(t.index!!)
        assertEquals(TourSpot.Book, t.step?.spot)
        t.skipMissing(t.index!!)
        assertEquals(TourSpot.Back, t.step?.spot)
        assertEquals(TourPage.Event, t.page)
        // Too late: somebody already went on.
        val i = t.index!!
        t.next()
        t.skipMissing(i)
        assertEquals(TourSpot.VaultTab, t.step?.spot)
        // The pass is gone: out of the QR page too.
        t = at(TourSpot.CloseQr)
        t.skipMissing(t.index!!)
        assertEquals(TourSpot.PartnerTab, t.step?.spot)
    }

    @Test fun movingOnByItselfOnlyLeavesTheStepItBelongsTo() {
        val t = at(TourSpot.Heart)
        t.pressed(TourSpot.Heart)
        val i = t.index!!
        t.next()
        t.moveOn(i)
        assertEquals(TourSpot.PartyTab, t.step?.spot)
        t.moveOn(t.index!!)
        assertEquals("nothing was pressed here yet", TourSpot.PartyTab, t.step?.spot)
    }

    /** Next, tapped just as the tour goes on by itself, must not skip the new step. */
    @Test fun aTapDuringTheAutomaticMoveSkipsNothing() {
        val t = at(TourSpot.Heart)
        t.pressed(TourSpot.Heart)
        t.moveOn(t.index!!)
        t.next()
        assertEquals(TourSpot.PartyTab, t.step?.spot)
        t.settle()
        t.next()
        assertEquals(TourSpot.Party, t.step?.spot)
    }

    @Test fun skipClosesAndCanBeReplayed() {
        val t = tour().apply { start(); next(); finish() }
        assertNull(t.index)
        assertNull(t.section)
        assertNull(t.page)
        assertEquals(1, saved)
        assertEquals(0, t.runs)
        t.start(again = true)
        assertEquals(0, t.index)
        assertEquals(1, t.runs)
    }

    /** What the tour saved for show is put back once, however it ends. */
    @Test fun theTourCleansUpAfterItself() {
        var undone = 0
        val t = at(TourSpot.Heart)
        t.atEnd { undone++ }
        t.next()
        assertEquals(0, undone)
        t.finish()
        assertEquals(1, undone)
        t.start(again = true)
        t.finish()
        assertEquals(1, undone)
    }

    /** One bunny at a time: the button is away during the tour, until the bunny has landed in it. Pressing it ends the tour. */
    @Test fun theButtonComesBackWhenTheBunnyLands() {
        val t = tour()
        assertTrue(t.buttonShown)
        t.start()
        t.land()
        assertFalse(t.buttonShown)
        while (!t.isLast) t.next()
        assertFalse(t.buttonShown)
        t.land()
        assertTrue(t.buttonShown)
        t.pressed(TourSpot.Button)
        assertFalse(t.active)
        assertTrue(t.buttonShown)
    }

    @Test fun partnerShowsTheRightHalf() {
        assertNull(at(TourSpot.Heart).partnerSection)
        assertEquals(0, at(TourSpot.Swipe).partnerSection)
        val t = at(TourSpot.Community)
        assertEquals(0, t.partnerSection)
        t.pressed(TourSpot.Community)
        assertEquals(1, t.partnerSection)
        assertEquals(1, at(TourSpot.Offline).partnerSection)
    }

    /** The place is asked for anew every time, and an old button that leaves never takes a new one with it. */
    @Test fun aButtonIsWhereItIsNow() {
        val t = at(TourSpot.Back)
        var x = 0f
        val old = { Rect(Offset(x, 0f), Size(48f, 48f)) }
        val new = { Rect(Offset(99f, 0f), Size(48f, 48f)) }
        t.place(TourSpot.Back, old)
        x = 20f
        assertEquals(20f, t.whereIs(TourSpot.Back)!!.left)
        t.place(TourSpot.Back, new)
        t.leave(TourSpot.Back, old)
        assertEquals(99f, t.whereIs(TourSpot.Back)!!.left)
        t.leave(TourSpot.Back, new)
        assertNull(t.whereIs(TourSpot.Back))
    }

    /** Every opened page is closed again before the tour leaves the section, and every section is visited. */
    @Test fun theRouteHoldsTogether() {
        assertEquals(AppTab.entries.toSet(), TourSteps.map { it.tab }.toSet())
        assertEquals(TourSteps.map { it.chapter }.sorted(), TourSteps.map { it.chapter })
        assertEquals(TourSpot.Bunny, TourSteps.first().spot)
        assertEquals(TourSpot.Button, TourSteps.last().spot)
        TourSteps.zipWithNext { a, b ->
            assertNotEquals("two steps in a row light the same button", a.spot, b.spot)
            if (a.tab != b.tab) assertTrue(a.page == TourPage.Root && b.page == TourPage.Root)
            if (a.page == TourPage.Root && b.page != TourPage.Root) assertTrue(a.opensPage)
            if (a.page != TourPage.Root && b.page == TourPage.Root) assertTrue(a.spot == TourSpot.Back || a.spot == TourSpot.CloseQr)
        }
        AppTab.entries.forEach { assertEquals(it, TourSpot.of(it).tab) }
    }

    @Test fun theTextsArePlainAndShort() {
        TourSteps.flatMap { listOfNotNull(it.title, it.body, it.praise) }.forEach { w ->
            assertFalse(w, w.any { it == '\u2013' || it == '\u2014' })
            assertTrue(w, w.split(" ").size <= 16)
        }
    }

    /** Every picture of every move is in the app, and no others. */
    @Test fun everyMoveHasItsPictures() {
        val files = TourMove.entries.flatMap { it.files }
        files.forEach { assertTrue(it, File("src/main/assets/$it").exists()) }
        assertEquals(files.size, File("src/main/assets/tour").list { _, n -> n.endsWith(".webp") }!!.size)
    }

    @Test fun shopIsWhereTheAppOpens() {
        assertEquals(AppTab.Home, landingTab(AppTab.Party, pageOpen = false))
        assertEquals("a booking in progress is kept", AppTab.Party, landingTab(AppTab.Party, pageOpen = true))
    }

    /** A party with a choice of passes that is not booked yet, else the first one. */
    @Test fun thePartyWorthOpening() {
        val now = Instant.parse("2026-12-23T12:00:00Z")
        fun party(id: String, vararg left: Int?, date: Instant = now + 5.days) = Event(
            id = id, name = id, venue = "V", city = "C", date = date, genres = emptyList(), fromPrice = 0, imageName = "",
            passes = left.mapIndexed { i, n -> Pass("$id$i", "Pass", price = 100, remaining = n) },
        )
        val one = party("one", 5)
        val soldOut = party("soldOut", 0, 4)
        val over = party("over", 5, 5, date = now - 1.days)
        val two = party("two", null, 3)
        assertEquals("two", tourParty(listOf(one, soldOut, over, two), emptySet(), now)?.id)
        assertEquals("one", tourParty(listOf(one, soldOut, over, two), setOf("two"), now)?.id)
        assertNull(tourParty(emptyList(), emptySet(), now))
    }

    // The way

    private fun stance(x: Float, feet: Float) = TourStance(x, feet, 130f)
    private fun kinds(a: TourStance, b: TourStance) = TourPath.legs(a, b).map { it.kind }

    @Test fun itWalksAlongAndThenClimbs() {
        assertEquals(listOf(TourLeg.Kind.Walk, TourLeg.Kind.Climb), kinds(stance(60f, 700f), stance(300f, 300f)))
        assertEquals(listOf(TourLeg.Kind.Drop, TourLeg.Kind.Walk), kinds(stance(300f, 300f), stance(60f, 700f)))
        assertEquals(listOf(TourLeg.Kind.Walk), kinds(stance(60f, 700f), stance(300f, 710f)))
        assertEquals(listOf(TourLeg.Kind.Climb), kinds(stance(60f, 700f), stance(64f, 300f)))
        assertTrue(kinds(stance(60f, 700f), stance(60f, 700f)).isEmpty())
        for (legs in listOf(TourPath.legs(stance(20f, 780f), stance(380f, 190f)), TourPath.legs(stance(380f, 190f), stance(20f, 780f)))) {
            assertEquals(legs[0].to, legs[1].from)
            assertTrue(TourPath.seconds(legs) <= 2.6f)
        }
    }

    @Test fun theWayStartsAtTheStartAndEnds() {
        val legs = TourPath.legs(stance(60f, 700f), stance(300f, 300f))
        assertEquals(TourLeg.Kind.Walk, TourPath.at(0f, legs)?.first?.kind)
        assertEquals(0f, TourPath.at(0f, legs)!!.second)
        assertEquals(TourLeg.Kind.Climb, TourPath.at(legs[0].seconds + 0.01f, legs)?.first?.kind)
        assertNull(TourPath.at(TourPath.seconds(legs) + 0.01f, legs))
    }

    @Test fun aHopLeavesTheGroundInTheMiddle() {
        assertEquals(0f, tourHopRise(0f))
        assertEquals(0f, tourHopRise(1f))
        assertEquals(1f, tourHopRise(0.5f), 0.001f)
        assertEquals(0f, tourHopTravel(0.1f))
        assertEquals(1f, tourHopTravel(0.9f))
    }

    private fun box(x: Float, y: Float, w: Float, h: Float) = Rect(Offset(x, y), Size(w, h))
    private fun Rect.holds(r: Rect) = r.left >= left - 0.01f && r.top >= top - 0.01f && r.right <= right + 0.01f && r.bottom <= bottom + 0.01f

    /** Whatever is lit: the bunny and its bubble are on the screen, apart from each other, and off a small button. */
    @Test fun theBubbleIsNeverOnTheButtonOrTheBunny() {
        for (screen in listOf(Size(320f, 548f), Size(360f, 640f), Size(412f, 830f), Size(440f, 860f))) {
            val height = tourBunnyHeight(screen)
            val bubble = Size(TourPlan.bubbleWidth(screen, height), 150f)
            val w = screen.width
            val h = screen.height
            val small = listOf(
                box(12f, 4f, 48f, 48f), box(w - 64, 8f, 48f, 48f), box(120f, h * 0.25f, 48f, 48f), box(16f, h * 0.4f, w - 32, 72f),
            ) + (0 until 5).map { box(24 + it * (w - 48) / 5, h - 80, (w - 48) / 5, 64f) }
            val big = listOf(box(16f, h * 0.2f, w - 32, h * 0.4f), box(16f, h * 0.1f, w - 32, h * 0.8f))
            for ((target, beside) in (small + big).map { it to false } + (small[0] to true)) {
                val p = TourPlan.make(target, screen, height, bubble, beside)
                val half = TourPlan.half(height)
                val bunny = box(p.stand.x - half, p.stand.feet - height, half * 2, height)
                val all = Rect(Offset.Zero, screen)
                assertTrue("$screen $target", all.holds(p.bubble))
                assertTrue("$screen $target", all.holds(bunny))
                assertFalse("$screen $target", p.bubble.overlaps(bunny))
                if (target in small) assertFalse("$screen $target", p.bubble.overlaps(target) || bunny.overlaps(target))
            }
        }
    }

    @Test fun itPointsAtWhatItExplains() {
        fun plan(r: Rect?) = TourPlan.make(r, Size(402f, 778f), 130f, Size(270f, 150f)).points
        assertEquals(TourPlan.Points.Down, plan(box(170f, 700f, 70f, 64f)))
        assertEquals(TourPlan.Points.Up, plan(box(12f, 4f, 48f, 48f)))
        assertEquals(TourPlan.Points.Nowhere, plan(null))
    }

    /** First its own move, then pointing, and a tapping foot when nothing happens. */
    @Test fun itGetsImpatient() {
        assertEquals(TourMove.Dance, tourIdleMove(TourMove.Dance, TourPlan.Points.Down, 1f))
        assertEquals(TourMove.Down, tourIdleMove(TourMove.Dance, TourPlan.Points.Down, 4f))
        assertEquals(TourMove.Up, tourIdleMove(null, TourPlan.Points.Up, 0.5f))
        assertEquals(TourMove.Tap, tourIdleMove(null, TourPlan.Points.Up, 9f))
        assertEquals(TourMove.Up, tourIdleMove(null, TourPlan.Points.Up, 12f))
        assertEquals(TourMove.Wave, tourIdleMove(TourMove.Wave, TourPlan.Points.Nowhere, 30f))
    }

    @Test fun aSwipeNeedsToGoFarEnough() {
        assertEquals(TourSwipe.Like, TourSwipe.of(120f))
        assertEquals(TourSwipe.Pass, TourSwipe.of(-120f))
        assertNull(TourSwipe.of(30f))
        assertNull(TourSwipe.of(-30f))
    }
}
