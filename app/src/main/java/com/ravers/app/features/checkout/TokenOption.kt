package com.ravers.app.features.checkout

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.RaveTokens
import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.SpendResult
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.wallet.WalletMessages
import com.ravers.app.services.CommerceException
import com.ravers.app.features.wallet.walletVisible

/**
 * The "Rave Tokens" payment row at checkout. Tokens pay only when the wallet balance covers the
 * whole total (no split with card or UPI).
 */
data class TokenOption(val balance: Long, val total: Long) {
    val enabled: Boolean get() = balance >= total

    val hint: String
        get() = if (enabled) "Pay ${RaveTokens.number(total)} tokens"
        else "You have ${RaveTokens.number(balance)} tokens; this costs ${RaveTokens.number(total)}"
}

/** Shown when paying with tokens and there is no connection. */
const val TOKEN_PAY_OFFLINE = "Connect to pay with Rave Tokens."

/** User-facing message for a failed spend, or null when it succeeded. */
fun tokenSpendError(result: WalletResult<SpendResult>): String? = when (result) {
    is WalletResult.Approved -> null
    is WalletResult.Declined -> WalletMessages.forCode(result.code, result.message)
    is WalletResult.Failure ->
        if (result.kind == FailureKind.Network) TOKEN_PAY_OFFLINE else WalletMessages.forFailure(result.kind)
}

/** The tokens row for a checkout total in rupees, or null when the wallet isn't shown. */
@Composable
fun rememberTokenOption(total: Int): TokenOption? {
    if (!walletVisible()) return null
    val wallet = LocalSession.current.wallet
    LaunchedEffect(wallet) { wallet.load() }
    return TokenOption(balance = wallet.readiness().balance, total = total.toLong())
}

/** Outcome of the screen-lock confirmation before paying with tokens. */
sealed interface CredentialResult {
    data object Confirmed : CredentialResult
    /** The user backed out; stays silent. */
    data object Cancelled : CredentialResult
    data object NoScreenLock : CredentialResult
    data class Error(val message: String) : CredentialResult
}

const val TOKEN_PAY_NO_LOCK = "Set a screen lock to pay with Rave Tokens."
const val TOKEN_PAY_FAILED_TITLE = "Couldn't pay with Rave Tokens"

/** Message to show for a confirmation that didn't succeed; null for confirmed and cancelled. */
fun credentialMessage(result: CredentialResult): String? = when (result) {
    CredentialResult.Confirmed, CredentialResult.Cancelled -> null
    CredentialResult.NoScreenLock -> TOKEN_PAY_NO_LOCK
    is CredentialResult.Error -> result.message.ifBlank { "This phone can't confirm it's you right now." }
}

/** Message for a failure while saving the order or ticket on the tokens path. */
fun tokenSaveError(e: Exception, fallback: String): String =
    if (e is java.io.IOException || e.message == CommerceException.CONNECT_FAILED) TOKEN_PAY_OFFLINE
    else plainError(e, fallback)
