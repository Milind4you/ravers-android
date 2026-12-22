package com.ravers.app.features.checkout

import com.ravers.app.services.CommerceException
import io.github.jan.supabase.exceptions.HttpRequestException
import java.io.IOException

/**
 * What a raver reads when saving or paying fails. Messages written for people pass through, network
 * trouble says to check the connection, and anything technical becomes [fallback].
 */
fun plainError(e: Throwable, fallback: String): String = when (e) {
    is CommerceException, is PaymentPreferenceException -> e.message ?: fallback
    is HttpRequestException, is IOException -> CommerceException.CONNECT_FAILED
    else -> fallback
}
