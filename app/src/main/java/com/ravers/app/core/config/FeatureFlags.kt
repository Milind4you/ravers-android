package com.ravers.app.core.config

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ravers.app.BuildConfig
import com.ravers.app.core.supabase.SupabaseProvider
import com.ravers.app.core.wallet.StaffAssignment
import com.ravers.app.core.wallet.WalletFlags
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Loads `public.get_wallet_flags()` for the signed-in user. */
fun interface WalletFlagsSource {
    suspend fun fetch(): WalletFlags
}

/** get_wallet_flags through the app's existing supabase-kt client (PostgREST RPC). */
object SupabaseWalletFlagsSource : WalletFlagsSource {
    override suspend fun fetch(): WalletFlags =
        SupabaseProvider.client().postgrest.rpc("get_wallet_flags").decodeAs<WalletFlags>()
}

/**
 * Wallet feature flags as Compose state.
 *
 * Wallet visibility = `BuildConfig.WALLET_ENABLED && get_wallet_flags().wallet_enabled`.
 * With the compile flag off, [refresh] returns immediately: no network call, no Supabase access,
 * and every flag stays false / empty. [refresh] never throws (except cancellation); a failed load
 * keeps the last known flags.
 */
class FeatureFlags(
    private val compileEnabled: Boolean = BuildConfig.WALLET_ENABLED,
    private val source: () -> WalletFlagsSource = { SupabaseWalletFlagsSource },
    /** Last flags saved on this phone, so the wallet still shows on an offline cold start (in the club). */
    initial: WalletFlags? = null,
    private val persist: (WalletFlags?) -> Unit = {},
) {
    var server by mutableStateOf(if (compileEnabled) initial ?: WalletFlags() else WalletFlags())
        private set
    var hasLoaded by mutableStateOf(false)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set

    private val gate = Mutex()

    /** Wallet UI visible: compile flag AND server flag (global or beta list). */
    val walletEnabled: Boolean get() = compileEnabled && server.walletEnabled

    /** The user's staff rows (including closed events); empty when the compile flag is off. */
    val staff: List<StaffAssignment> get() = if (compileEnabled) server.staff else emptyList()

    val isAdmin: Boolean get() = compileEnabled && server.isAdmin

    /**
     * Profile shows "Staff till" only when the wallet is enabled for this user AND they have a staff
     * row; every till route is refused with WALLET_DISABLED otherwise.
     */
    val showStaffTill: Boolean get() = walletEnabled && staff.isNotEmpty()

    suspend fun refresh() {
        if (!compileEnabled) return
        if (!gate.tryLock()) return // a refresh is already running
        try {
            val flags = source().fetch()
            server = flags
            lastError = null
            runCatching { persist(flags) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e.message ?: e.javaClass.simpleName
        } finally {
            hasLoaded = true
            gate.unlock()
        }
    }

    /** Forgets the server flags (sign-out). */
    suspend fun reset() = gate.withLock {
        server = WalletFlags()
        hasLoaded = false
        runCatching { persist(null) }
    }
}
