package com.ravers.app.services

import com.ravers.app.core.supabase.SupabaseProvider
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** The id always belongs to a real Supabase session, never to the entered email. */
sealed interface AuthState {
    data class SignedIn(val userID: String) : AuthState
    data object SignedOut : AuthState
    data class Failed(val message: String) : AuthState
}

interface AuthServicing {
    suspend fun sendOTP(email: String)
    suspend fun verifyOTP(email: String, code: String): String
    suspend fun signOut()
    fun authStateChanges(): Flow<AuthState>
}

class EmailAuthException(val kind: Kind) : Exception() {
    enum class Kind {
        InvalidCode, InvalidEmail, RateLimited, DeliveryUnavailable,
        EmailDisabled, SignupsDisabled, UnverifiedSession, Unavailable,
    }

    override val message: String
        get() = when (kind) {
            Kind.InvalidCode -> "This code is incorrect or expired. Try again or request a new code."
            Kind.InvalidEmail -> "Enter a valid email address."
            Kind.RateLimited -> "Too many attempts. Wait at least a minute before trying again."
            Kind.DeliveryUnavailable -> "We couldn't send the email. Please try again later."
            Kind.EmailDisabled -> "Email sign-in is currently unavailable. Please contact support."
            Kind.SignupsDisabled -> "New registrations are currently unavailable. Please contact support."
            Kind.UnverifiedSession -> "We couldn't verify your email session. Please request a new code."
            Kind.Unavailable -> "Sign-in is temporarily unavailable. Please try again."
        }
}

class AuthService : AuthServicing {
    /** Supabase generates and emails the code using the hosted {{ .Token }} template. */
    override suspend fun sendOTP(email: String) {
        try {
            SupabaseProvider.client().auth.signInWith(OTP) {
                this.email = email
                createUser = true
            }
        } catch (e: Exception) {
            throw mapped(e)
        }
    }

    override suspend fun verifyOTP(email: String, code: String): String {
        try {
            val auth = SupabaseProvider.client().auth
            auth.verifyEmailOtp(type = OtpType.Email.EMAIL, email = email, token = code)
            val user = auth.currentSessionOrNull()?.user
            if (user == null || !SupabaseProvider.isVerifiedEmailUser(user) ||
                !user.email.equals(email, ignoreCase = true)
            ) {
                runCatching { auth.signOut(SignOutScope.LOCAL) }
                throw EmailAuthException(EmailAuthException.Kind.UnverifiedSession)
            }
            ProfileService().prepareProfile(user)
            return user.id
        } catch (e: Exception) {
            throw mapped(e)
        }
    }

    override suspend fun signOut() {
        SupabaseProvider.client().auth.signOut(SignOutScope.LOCAL)
    }

    override fun authStateChanges(): Flow<AuthState> {
        val auth = SupabaseProvider.client().auth
        return flow {
            auth.sessionStatus.collect { status ->
                when (status) {
                    is SessionStatus.Authenticated -> {
                        val user = status.session.user ?: auth.currentUserOrNull()
                        if (user == null || !SupabaseProvider.isVerifiedEmailUser(user)) {
                            emit(AuthState.SignedOut)
                            return@collect
                        }
                        try {
                            // Also repair interrupted saves before restoring Home.
                            ProfileService().prepareProfile(user)
                            // A sign-out may have happened while the save was awaiting.
                            if (auth.currentUserOrNull()?.id == user.id) emit(AuthState.SignedIn(user.id))
                        } catch (e: Exception) {
                            if (auth.currentUserOrNull()?.id == user.id) {
                                emit(AuthState.Failed(e.message ?: "Couldn't restore your profile."))
                            }
                        }
                    }
                    is SessionStatus.NotAuthenticated -> emit(AuthState.SignedOut)
                    is SessionStatus.RefreshFailure -> Unit // the SDK retries; keep current state
                    is SessionStatus.Initializing -> Unit
                }
            }
        }
    }

    private fun mapped(error: Exception): Exception {
        if (error is EmailAuthException || error is ProfileServiceException) return error
        val code = (error as? AuthRestException)?.error
        return when (code) {
            "otp_expired", "invalid_credentials" -> EmailAuthException(EmailAuthException.Kind.InvalidCode)
            "email_address_invalid", "email_address_not_valid", "validation_failed" ->
                EmailAuthException(EmailAuthException.Kind.InvalidEmail)
            "email_address_not_authorized", "unexpected_failure", "hook_timeout", "hook_timeout_after_retry" ->
                EmailAuthException(EmailAuthException.Kind.DeliveryUnavailable)
            "email_provider_disabled", "provider_disabled", "otp_disabled" ->
                EmailAuthException(EmailAuthException.Kind.EmailDisabled)
            "signup_disabled" -> EmailAuthException(EmailAuthException.Kind.SignupsDisabled)
            "over_request_rate_limit", "over_email_send_rate_limit", "over_sent_security_code_rate_limit" ->
                EmailAuthException(EmailAuthException.Kind.RateLimited)
            else -> when {
                (error as? RestException)?.statusCode == 429 -> EmailAuthException(EmailAuthException.Kind.RateLimited)
                error is RestException -> EmailAuthException(EmailAuthException.Kind.Unavailable)
                else -> error // network errors are mapped to friendly text by AuthViewModel
            }
        }
    }
}
