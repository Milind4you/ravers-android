package com.ravers.app.features.wallet

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.ravers.app.core.wallet.PayerAuthMode
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.Signature
import kotlin.coroutines.resume

/** Outcome of one BiometricPrompt run. */
sealed interface WalletAuthResult {
    /** Authenticated. [signature] is the unlocked CryptoObject signature (null in window mode). */
    class Success(val signature: Signature?) : WalletAuthResult
    /** The user backed out; nothing to show. */
    data object Cancelled : WalletAuthResult
    data class Error(val message: String) : WalletAuthResult
}

/** Walks the context chain to the hosting [FragmentActivity] (MainActivity). */
fun Context.findFragmentActivity(): FragmentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}

/**
 * Runs the system biometric / screen-lock prompt for [mode]. In [PayerAuthMode.CryptoObject] mode the
 * Keystore key is unlocked for exactly one signature ([signature]); in window mode the lock-screen
 * credential unlocks the key for a few seconds and the caller signs straight after.
 */
suspend fun FragmentActivity.authenticateWallet(
    mode: PayerAuthMode,
    signature: Signature?,
    title: String,
    subtitle: String,
): WalletAuthResult = suspendCancellableCoroutine { cont ->
    val callback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            if (cont.isActive) cont.resume(WalletAuthResult.Success(result.cryptoObject?.signature ?: signature))
        }

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            if (!cont.isActive) return
            val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                errorCode == BiometricPrompt.ERROR_CANCELED
            cont.resume(if (cancelled) WalletAuthResult.Cancelled else WalletAuthResult.Error(errString.toString()))
        }
        // onAuthenticationFailed: a single non-matching finger; the prompt stays up and retries.
    }
    val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback)
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(mode.authenticators)
        .setConfirmationRequired(false)
        .apply { if (mode.authenticators and DEVICE_CREDENTIAL == 0) setNegativeButtonText("Cancel") }
        .build()
    try {
        if (mode is PayerAuthMode.CryptoObject && signature != null) {
            prompt.authenticate(info, BiometricPrompt.CryptoObject(signature))
        } else {
            prompt.authenticate(info)
        }
    } catch (e: Exception) {
        if (cont.isActive) cont.resume(WalletAuthResult.Error(e.message ?: "This phone can't confirm it's you right now."))
    }
    cont.invokeOnCancellation { runCatching { prompt.cancelAuthentication() } }
}

/**
 * Asks for the phone's screen lock (biometric or PIN / pattern / password) to confirm a purchase.
 * No Keystore signature is involved. True only when the user authenticated.
 */
suspend fun FragmentActivity.confirmDeviceCredential(title: String, subtitle: String): Boolean =
    suspendCancellableCoroutine { cont ->
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (cont.isActive) cont.resume(true)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (cont.isActive) cont.resume(false)
            }
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback)
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .setConfirmationRequired(false)
            .build()
        try {
            prompt.authenticate(info)
        } catch (e: Exception) {
            if (cont.isActive) cont.resume(false)
        }
        cont.invokeOnCancellation { runCatching { prompt.cancelAuthentication() } }
    }
