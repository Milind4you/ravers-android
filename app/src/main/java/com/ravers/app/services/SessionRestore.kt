package com.ravers.app.services

import com.ravers.app.features.checkout.plainError
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withTimeout
import java.io.IOException

/** What the saved sign-in is doing, as far as the app cares. */
internal sealed interface SavedSignIn {
    /** Being read, or renewed with the server. */
    data object Waiting : SavedSignIn

    /** It ran out and the server couldn't be reached to renew it. The library keeps trying. */
    data object NoConnection : SavedSignIn

    /** [userID] is null when the account has no confirmed email. [isNew] right after a code was entered. */
    data class Ready(val userID: String?, val isNew: Boolean) : SavedSignIn
    data object None : SavedSignIn
}

/** How long opening the app waits for the server before it goes on with the sign-in saved on the phone. */
internal const val RESTORE_WAIT_MS = 3_000L

/**
 * Turns the saved sign-in into what the app shows. Someone already signed in stays signed in when there is no
 * internet, so saved passes open at the door. Only the server saying no, or signing out, ends it.
 *
 * [storedUser] reads the user saved on the phone, [prepare] repairs the profile on the server, and [isCurrent]
 * says whether that user is still the signed-in one after a wait.
 */
internal fun authStates(
    signIn: Flow<SavedSignIn>,
    storedUser: suspend () -> String?,
    prepare: suspend () -> Unit,
    isCurrent: (String) -> Boolean,
    waitMs: Long = RESTORE_WAIT_MS,
): Flow<AuthState> = channelFlow {
    var shown: String? = null
    suspend fun signedIn(id: String) {
        shown = id
        send(AuthState.SignedIn(id))
    }
    suspend fun openFromPhone() {
        if (shown == null) storedUser()?.let { signedIn(it) }
    }
    signIn.collectLatest { now ->
        when (now) {
            SavedSignIn.Waiting -> {
                delay(waitMs)
                openFromPhone()
            }
            SavedSignIn.NoConnection -> openFromPhone()
            SavedSignIn.None -> {
                shown = null
                send(AuthState.SignedOut)
            }
            is SavedSignIn.Ready -> {
                val id = now.userID
                if (id == null) {
                    shown = null
                    send(AuthState.SignedOut)
                    return@collectLatest
                }
                try {
                    // Also repairs an interrupted save. The profile screen repeats it, so a restored sign-in
                    // never has to wait long for it here.
                    if (now.isNew) prepare() else withTimeout(waitMs) { prepare() }
                } catch (e: Exception) {
                    if (e is CancellationException && e !is TimeoutCancellationException) throw e
                    if (now.isNew || !isConnectionTrouble(e)) {
                        if (isCurrent(id)) {
                            shown = null
                            send(AuthState.Failed(plainError(e, "We couldn't open your account. Please sign in again.")))
                        }
                        return@collectLatest
                    }
                }
                // A sign-out may have happened during the wait.
                if (isCurrent(id)) signedIn(id)
            }
        }
    }
}

/** No internet, a slow connection or a server that is down: nothing that says the sign-in is bad. */
internal fun isConnectionTrouble(e: Exception): Boolean = when (e) {
    is TimeoutCancellationException, is HttpRequestException, is IOException -> true
    is RestException -> e.statusCode >= 500
    else -> false
}
