package com.ravers.app.features.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.services.AuthService
import com.ravers.app.services.AuthServicing
import com.ravers.app.services.AuthState
import io.github.jan.supabase.exceptions.HttpRequestException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.math.ceil
import kotlin.math.max

/** Home requires a verified Supabase email session and a persisted profile. */
class AuthViewModel(
    private val scope: CoroutineScope,
    private val service: AuthServicing = AuthService(),
    private val now: () -> Long = { System.currentTimeMillis() },
    /** Runs while still signed in, before the sign-in goes: clears offline chat from this phone. */
    private val beforeSignOut: suspend () -> Unit = {},
) {
    enum class Step { Launching, Email, Code, SignedIn }

    var step by mutableStateOf(Step.Launching)
        private set
    private var _emailAddress by mutableStateOf("")
    var emailAddress: String
        get() = _emailAddress
        set(value) {
            _emailAddress = value
            errorMessage = null
        }
    private var _otp by mutableStateOf("")
    var otp: String
        get() = _otp
        set(value) {
            _otp = value
            errorMessage = null
        }
    var pendingEmail by mutableStateOf<String?>(null)
        private set
    var isSendingCode by mutableStateOf(false)
        private set
    private val resendDates = mutableMapOf<String, Long>()
    var errorMessage by mutableStateOf<String?>(null)
    var userID by mutableStateOf<String?>(null)
        private set
    var isSigningIn by mutableStateOf(false)
        private set
    var showLoginSuccess by mutableStateOf(false)
    private var isSigningOut by mutableStateOf(false)
    private var listenJob: Job? = null

    val isLoading: Boolean get() = isSendingCode || isSigningIn || isSigningOut

    fun start() {
        if (listenJob != null) return
        try {
            val changes = service.authStateChanges()
            listenJob = scope.launch {
                changes.collect { state -> if (!isLoading) apply(state) }
            }
        } catch (e: Exception) {
            step = Step.Email
            errorMessage = message(e)
        }
    }

    private fun apply(state: AuthState) {
        when (state) {
            is AuthState.SignedIn -> {
                userID = state.userID
                pendingEmail = null
                _otp = ""
                errorMessage = null
                step = Step.SignedIn
            }
            is AuthState.Failed -> {
                showLoginSuccess = false
                userID = null
                pendingEmail = null
                _otp = ""
                step = Step.Email
                errorMessage = state.message
            }
            AuthState.SignedOut -> {
                showLoginSuccess = false
                userID = null
                if (step != Step.Code) step = Step.Email
            }
        }
    }

    val normalizedEmail: String get() = emailAddress.trim().lowercase()

    val isEmailValid: Boolean
        get() {
            val email = normalizedEmail
            if (email.toByteArray().size > 254) return false
            val parts = email.split("@")
            if (parts.size != 2) return false
            val (local, domain) = parts
            val allowed = "abcdefghijklmnopqrstuvwxyz0123456789.!#$%&'*+-/=?^_`{|}~"
            if (local.isEmpty() || local.toByteArray().size > 64 || local.startsWith(".") ||
                local.endsWith(".") || local.contains("..") || !local.all { it in allowed }
            ) return false
            val labels = domain.split(".")
            return labels.size >= 2 && labels.all { label ->
                label.isNotEmpty() && label.length <= 63 && !label.startsWith("-") && !label.endsWith("-") &&
                    label.all { it.code < 128 && (it.isLetterOrDigit() || it == '-') }
            } && labels.last().length >= 2 && labels.last().any { it.isLetter() }
        }

    val isCodeValid: Boolean get() = otp.length == 6 && otp.all { it in '0'..'9' }

    fun resendSecondsRemaining(at: Long? = null): Int {
        val email = pendingEmail ?: normalizedEmail
        val resendAt = resendDates[email] ?: return 0
        return max(0, ceil((resendAt - (at ?: now())) / 1000.0).toInt())
    }

    fun login() {
        if (step != Step.Email || isLoading) return
        if (!isEmailValid) {
            errorMessage = "Enter a valid email address."
            return
        }
        // Returning to the same address preserves its cooldown and code entry.
        if (resendSecondsRemaining() > 0) {
            pendingEmail = normalizedEmail
            _otp = ""
            step = Step.Code
            return
        }
        scope.launch { sendCode(normalizedEmail) }
    }

    fun resendCode() {
        val email = pendingEmail ?: return
        if (step != Step.Code || isLoading || resendSecondsRemaining() != 0) return
        scope.launch { sendCode(email) }
    }

    private suspend fun sendCode(email: String) {
        errorMessage = null
        isSendingCode = true
        try {
            service.sendOTP(email)
            pendingEmail = email
            _otp = ""
            resendDates[email] = now() + 60_000
            step = Step.Code
        } catch (e: Exception) {
            errorMessage = message(e)
        } finally {
            isSendingCode = false
        }
    }

    fun verifyCode() {
        val email = pendingEmail ?: return
        if (step != Step.Code || isLoading) return
        if (!isCodeValid) {
            errorMessage = "Enter the six-digit code from your email."
            return
        }
        errorMessage = null
        isSigningIn = true
        scope.launch {
            try {
                val id = service.verifyOTP(email, otp)
                apply(AuthState.SignedIn(id))
                showLoginSuccess = true
            } catch (e: Exception) {
                errorMessage = message(e)
            } finally {
                isSigningIn = false
            }
        }
    }

    fun changeEmail() {
        if (isLoading) return
        pendingEmail = null
        _otp = ""
        errorMessage = null
        step = Step.Email
    }

    fun signOut() {
        if (isLoading) return
        isSigningOut = true
        scope.launch {
            runCatching { beforeSignOut() }
            // Removes the sign-in saved on this phone even when the server can't be reached.
            runCatching { service.signOut() }
            com.ravers.app.services.DjApplicationService.reset()
            userID = null
            showLoginSuccess = false
            _emailAddress = ""
            pendingEmail = null
            _otp = ""
            errorMessage = null
            step = Step.Email
            isSigningOut = false
        }
    }

    private fun message(error: Throwable): String {
        val cause = (error as? HttpRequestException)?.cause ?: error
        return when (cause) {
            is UnknownHostException, is ConnectException -> "Can't reach RAVERS.IN. Check your internet and try again."
            is SocketTimeoutException -> "This is taking too long. Check your internet and try again."
            is SSLException -> "Couldn't connect safely. Check your phone's date and time, or try another network."
            else -> if (error is HttpRequestException) "Can't reach RAVERS.IN. Check your internet and try again."
            else error.message ?: "Sign-in is temporarily unavailable. Please try again."
        }
    }
}
