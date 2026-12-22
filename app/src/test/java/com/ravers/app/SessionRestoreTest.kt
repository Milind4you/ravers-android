package com.ravers.app

import com.ravers.app.services.AuthState
import com.ravers.app.services.SavedSignIn
import com.ravers.app.services.authStates
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException

/** Opening the app with no internet keeps people signed in, so a saved pass opens at the door. */
class SessionRestoreTest {
    private val signedIn = AuthState.SignedIn("u")
    private val restored = SavedSignIn.Ready("u", isNew = false)

    /**
     * Lets the app start its wait, then outlasts it. Everything runs on one thread and the yields let work that is
     * already queued go first, so a busy computer can't change the outcome.
     */
    private suspend fun settle() {
        repeat(20) { yield() }
        delay(150)
        repeat(20) { yield() }
    }

    /** Plays [steps] one after the other and returns everything the app was told. */
    private fun play(
        vararg steps: SavedSignIn,
        stored: String? = "u",
        isCurrent: Boolean = true,
        prepare: suspend () -> Unit = {},
    ): List<AuthState> = runBlocking {
        val status = MutableStateFlow(steps.first())
        val seen = mutableListOf<AuthState>()
        val job = launch { authStates(status, { stored }, prepare, { isCurrent }, waitMs = 40).collect { seen += it } }
        settle()
        steps.drop(1).forEach { status.value = it; settle() }
        job.cancel()
        seen
    }

    @Test
    fun `no internet keeps the saved sign-in`() {
        assertEquals(listOf(signedIn), play(restored, prepare = { throw UnknownHostException() }))
    }

    @Test
    fun `a connection that hangs does not hold the app up`() {
        assertEquals(listOf(signedIn), play(restored, prepare = { awaitCancellation() }))
    }

    @Test
    fun `a sign-in that ran out opens from the phone while offline`() {
        assertEquals(listOf(signedIn), play(SavedSignIn.Waiting))
        assertEquals("told once", listOf(signedIn), play(SavedSignIn.Waiting, SavedSignIn.NoConnection))
        assertEquals("nobody was signed in", emptyList<AuthState>(), play(SavedSignIn.NoConnection, stored = null))
    }

    @Test
    fun `the server ending the sign-in signs out, also after opening offline`() {
        assertEquals(listOf(signedIn, AuthState.SignedOut), play(SavedSignIn.NoConnection, SavedSignIn.None))
        assertEquals(listOf(AuthState.SignedOut), play(SavedSignIn.None))
        assertEquals("email not confirmed", listOf(AuthState.SignedOut), play(SavedSignIn.Ready(null, isNew = false)))
    }

    @Test
    fun `a refusal still asks to sign in, in plain words`() {
        val state = play(restored, prepare = { error("Bearer [url=https://x.supabase.co]") }).single()
        assertTrue(state is AuthState.Failed)
        assertFalse((state as AuthState.Failed).message.contains("url"))
    }

    @Test
    fun `a brand new sign-in is not waved through when its profile could not be saved`() {
        assertTrue(play(SavedSignIn.Ready("u", isNew = true), prepare = { throw UnknownHostException() }).single() is AuthState.Failed)
    }

    @Test
    fun `signing out during the wait wins`() {
        assertEquals(emptyList<AuthState>(), play(restored, isCurrent = false, prepare = { throw UnknownHostException() }))
    }
}
