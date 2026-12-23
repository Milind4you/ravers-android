package com.ravers.app.features.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import com.ravers.app.app.AppTab

/*
 * The app tour (iOS Walkthrough.swift): the same steps and words. Rave Bunny walks people round the real app and they
 * press the real buttons. Nothing is booked or sent.
 */

/** What the tour lights up. [tourSpot] tags the real buttons. */
enum class TourSpot(val tab: AppTab? = null) {
    Bunny, Heart, Party, Pass, Book, Back, Qr, CloseQr, NoPass, Swipe, Community, Offline, Feedback, Button,
    PartnerTab(AppTab.Partner), PartyTab(AppTab.Party), ShopTab(AppTab.Home), VaultTab(AppTab.Vault), ProfileTab(AppTab.Profile);

    /** The page may not have it (no parties, no internet), so the tour goes on without it. */
    val mayBeMissing: Boolean get() = this in setOf(Heart, Party, Pass, Book, Back, Qr, CloseQr, NoPass, Community, Offline, Feedback)

    /** Lit to look at. A tap on it goes on, and the real button is left alone. */
    val lookOnly: Boolean get() = this == Book || this == NoPass

    companion object {
        fun of(tab: AppTab): TourSpot = entries.first { it.tab == tab }
    }
}

/** The page a step happens on. */
enum class TourPage { Root, Event, Qr, Offline, Feedback }

enum class TourChapter { Shop, Party, Vault, Partner, Profile, Finish }

/** One step: where it is, what to press and what the bunny says. */
data class TourStep(
    val chapter: TourChapter,
    val tab: AppTab,
    val spot: TourSpot,
    val title: String,
    val body: String,
    val page: TourPage = TourPage.Root,
    /** What the bunny does first when it gets there. Then it points. */
    val move: TourMove? = null,
    /** Said after the press, for steps worth a moment. */
    val praise: String? = null,
    /** Only for people with a pass (true) or without one (false). */
    val withPass: Boolean? = null,
) {
    /** Pressing it opens another page. */
    val opensPage: Boolean get() = spot in setOf(TourSpot.Party, TourSpot.Qr, TourSpot.Offline, TourSpot.Feedback)
}

val TourSteps: List<TourStep> = listOf(
    TourStep(TourChapter.Shop, AppTab.Home, TourSpot.Bunny, "Hey, I'm Rave Bunny", "Tap me and I'll walk you round the app.", move = TourMove.Wave),
    TourStep(TourChapter.Shop, AppTab.Home, TourSpot.Heart, "See something you like?", "Tap the heart to save it.", praise = "Saved for later"),
    TourStep(TourChapter.Shop, AppTab.Home, TourSpot.PartyTab, "Weekend ka plan?", "Tap Party and let's look."),
    TourStep(TourChapter.Party, AppTab.Party, TourSpot.Party, "Pick a night", "Tap this one to open it."),
    TourStep(TourChapter.Party, AppTab.Party, TourSpot.Pass, "Now pick a pass", "Tap one. It only shows you the price.", TourPage.Event),
    TourStep(TourChapter.Party, AppTab.Party, TourSpot.Book, "This button books it", "It's switched off for the tour. Tap it to go on.", TourPage.Event),
    TourStep(TourChapter.Party, AppTab.Party, TourSpot.Back, "Seen enough?", "Tap the arrow to go back.", TourPage.Event),
    TourStep(TourChapter.Party, AppTab.Party, TourSpot.VaultTab, "Where do passes go?", "Into Vault. Tap it."),
    TourStep(TourChapter.Vault, AppTab.Vault, TourSpot.Qr, "Here's your pass", "Tap it to see the QR code.", withPass = true),
    TourStep(
        TourChapter.Vault, AppTab.Vault, TourSpot.CloseQr, "This gets you in", "They scan it at the door. Tap the X to close it.",
        TourPage.Qr, TourMove.Scan, withPass = true,
    ),
    TourStep(
        TourChapter.Vault, AppTab.Vault, TourSpot.NoPass, "Your passes land here",
        "Book a night and its QR code shows up on this page. Tap to go on.", move = TourMove.Scan, withPass = false,
    ),
    TourStep(TourChapter.Vault, AppTab.Vault, TourSpot.PartnerTab, "Going alone?", "Tap Partner to find someone to dance with.", move = TourMove.Dance),
    TourStep(
        TourChapter.Partner, AppTab.Partner, TourSpot.Swipe, "Like the vibe?", "Swipe this practice card to the right.",
        move = TourMove.Swipe, praise = "You can chat when you both swipe right",
    ),
    TourStep(TourChapter.Partner, AppTab.Partner, TourSpot.Community, "There's more in here", "Tap Community."),
    TourStep(
        TourChapter.Partner, AppTab.Partner, TourSpot.Offline, "No signal? No stress.", "Tap Offline Groups. It chats over Bluetooth.",
        move = TourMove.Signal,
    ),
    TourStep(
        TourChapter.Partner, AppTab.Partner, TourSpot.Back, "Make a group before you go",
        "Share its code with your friends. Tap the arrow to go back.", TourPage.Offline,
    ),
    TourStep(TourChapter.Partner, AppTab.Partner, TourSpot.ProfileTab, "Now your corner", "Tap Profile."),
    TourStep(TourChapter.Profile, AppTab.Profile, TourSpot.Feedback, "Got something to say?", "Tap Send feedback."),
    TourStep(
        TourChapter.Profile, AppTab.Profile, TourSpot.Back, "We read every message", "Write to us here any time. Tap the arrow to go back.",
        TourPage.Feedback, TourMove.Thumbsup,
    ),
    TourStep(TourChapter.Profile, AppTab.Profile, TourSpot.ShopTab, "Last stop", "Tap Shop and watch me go."),
    TourStep(
        TourChapter.Finish, AppTab.Home, TourSpot.Button, "That's the tour. Shoes ready?",
        "I live up here on Party, Shop and Vault. Tap me to chat.", move = TourMove.Peace,
    ),
)

/** Where the tour is. [remember] is called once somebody finishes or skips it, so it never starts by itself again. */
class Walkthrough(seen: Boolean, private val remember: () -> Unit) {
    /** The step on screen, or null while the tour is closed. */
    var index by mutableStateOf<Int?>(null)
        private set
    /** The lit button was pressed. */
    var done by mutableStateOf(false)
        private set
    /** The bunny has jumped into its button at the end. */
    var landed by mutableStateOf(false)
        private set
    /** The tour just went on by itself. A tap on Next at that moment was meant for the step before. */
    private var settling = false
    /** Goes up when the tour is started again from Profile, so every section opens on its first page. */
    var runs by mutableIntStateOf(0)
        private set
    /** A pass is in Vault, so the tour can open it. */
    var hasPass = false
    /** Asks a tagged button where it is on the screen, in pixels. */
    private val places = mutableMapOf<TourSpot, () -> Rect?>()
    /** What the tour did for show, to be put back when it ends. */
    private val undo = mutableListOf<() -> Unit>()
    private var seen by mutableStateOf(seen)

    val active: Boolean get() = index != null
    val step: TourStep? get() = index?.let(TourSteps::get)
    val isFirst: Boolean get() = index == 0
    val isLast: Boolean get() = index == TourSteps.lastIndex

    /** True until this account has finished or skipped the tour on this phone. */
    val due: Boolean get() = !seen && !active

    /** The section and the page behind the tour, or null while the tour is closed. */
    val section: AppTab? get() = step?.tab
    val page: TourPage? get() = step?.page

    /** Partner's Swipe (0) or Community (1) while the tour is there. */
    val partnerSection: Int? get() {
        val s = step?.takeIf { it.tab == AppTab.Partner } ?: return null
        return if (s.spot == TourSpot.Swipe || (s.spot == TourSpot.Community && !done)) 0 else 1
    }

    /** One bunny at a time: the Rave Bunny button is away until the bunny has landed in it. */
    val buttonShown: Boolean get() = !active || landed

    fun start(again: Boolean = false) {
        if (again) runs++
        go(0)
    }

    fun next() {
        val i = index ?: return
        if (settling) return
        val to = (i + 1..TourSteps.lastIndex).firstOrNull(::applies)
        if (to != null) go(to) else finish()
    }

    /** To the step before that is on a section's first page. Opened pages close by themselves. */
    fun back() {
        val i = index ?: return
        go((0 until i).lastOrNull { applies(it) && TourSteps[it].page == TourPage.Root } ?: return)
    }

    /** Skip and Done. */
    fun finish() {
        if (index == null) return
        go(null)
        undo.forEach { it() }
        undo.clear()
        seen = true
        remember()
    }

    /** A real button was pressed. Only the lit one counts. */
    fun pressed(spot: TourSpot) {
        if (step?.spot != spot || done) return
        if (spot == TourSpot.Button) finish() else done = true
    }

    /** Goes on after a press, unless somebody already moved. */
    fun moveOn(from: Int) {
        if (index != from || !done) return
        next()
        settling = active
    }

    /** The bunny has arrived, so Next means this step. */
    fun settle() { settling = false }

    /** The lit button is not on this page: on to the next step that can be reached without it. */
    fun skipMissing(from: Int) {
        val here = page
        if (index != from || here == null) return
        go((from + 1..TourSteps.lastIndex).firstOrNull { applies(it) && (TourSteps[it].page == TourPage.Root || TourSteps[it].page == here) } ?: return)
    }

    /** Runs once the tour is over. */
    fun atEnd(action: () -> Unit) { undo += action }

    fun land() { if (isLast) landed = true }

    fun place(spot: TourSpot, where: () -> Rect?) { places[spot] = where }

    /** Forgets a button that left the screen, unless another one took its place already. */
    fun leave(spot: TourSpot, where: () -> Rect?) { if (places[spot] === where) places.remove(spot) }

    fun whereIs(spot: TourSpot): Rect? = places[spot]?.invoke()

    private fun applies(i: Int): Boolean = TourSteps[i].withPass.let { it == null || it == hasPass }

    private fun go(i: Int?) {
        index = i
        done = false
        landed = false
        settling = false
    }
}

// Tagging the real buttons

/** The tour, for the buttons it lights up. Null in previews. */
val LocalTour = staticCompositionLocalOf<Walkthrough?> { null }

/** Tells the tour where this button is, while the tour is about it. Put it before the button's own padding. */
@Composable
fun Modifier.tourSpot(spot: TourSpot?): Modifier {
    val tour = LocalTour.current ?: return this
    if (spot == null || tour.step?.spot != spot) return this
    val tag = remember(tour, spot) { TourTag() }
    DisposableEffect(tag) {
        tour.place(spot, tag.where)
        onDispose { tour.leave(spot, tag.where) }
    }
    return this.onGloballyPositioned { tag.at = it }
}

private class TourTag {
    var at: LayoutCoordinates? = null

    /** Asked anew every time, so a page that slides or scrolls never leaves the light behind. */
    val where: () -> Rect? = {
        at?.takeIf { it.isAttached }?.let {
            Rect(it.localToRoot(Offset.Zero), it.localToRoot(Offset(it.size.width.toFloat(), it.size.height.toFloat())))
        }
    }
}
