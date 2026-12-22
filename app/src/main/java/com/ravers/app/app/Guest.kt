package com.ravers.app.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The user id of the signed-out session. Real ids are UUIDs, so it never clashes with one. */
internal const val GUEST_ID = "guest"

/** The tabs anyone can look around in. The others hold something of your own, so they ask for a sign-in. */
internal fun guestCanOpen(tab: AppTab): Boolean = tab == AppTab.Party || tab == AppTab.Home

/** The pages anyone can open. A new route asks for a sign-in until it is listed here. */
internal fun guestCanOpen(route: Route): Boolean = route is Route.EventDetail || route is Route.ProductDetail

/** Asks a signed-out person to sign in, and remembers what they were trying to open. */
class GuestGate {
    /** True while the sign-in screen is up. */
    var asked by mutableStateOf(false)
        private set
    private var resume: ((AppSession) -> Unit)? = null

    /** Shows the sign-in screen. [resume] runs on the new session once they are in. */
    fun ask(resume: ((AppSession) -> Unit)? = null) {
        this.resume = resume
        asked = true
    }

    /** "Back" on the sign-in screen: stay signed out and forget what was asked for. */
    fun dismiss() {
        asked = false
        resume = null
    }

    fun resumeOn(session: AppSession) {
        resume?.invoke(session)
        resume = null
    }
}
