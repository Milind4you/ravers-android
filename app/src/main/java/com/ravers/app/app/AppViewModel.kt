package com.ravers.app.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ravers.app.core.storage.LocalPrefs
import com.ravers.app.features.auth.AuthViewModel
import com.ravers.app.features.checkout.PaymentMethodStore
import com.ravers.app.features.match.MatchStore
import com.ravers.app.features.party.BookmarkStore
import com.ravers.app.features.profile.ProfileViewModel
import com.ravers.app.features.vault.VaultStore
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.wishlist.WishlistStore
import com.ravers.app.services.FilePurchaseHistoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Activity-scoped owner of everything that must survive rotation and other
 * configuration changes: auth state, the signed-in session's stores, the
 * selected tab and every tab's navigation stack.
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    val auth = AuthViewModel(viewModelScope)

    /** The signed-in user's stores. Rebuilt when the user changes, torn down on sign-out. */
    var session: AppSession? by mutableStateOf(null)
        private set

    fun sessionFor(userID: String): AppSession {
        session?.let { if (it.userID == userID) return it }
        session?.close()
        return AppSession(userID, getApplication(), CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[kotlinx.coroutines.Job])))
            .also { session = it }
    }

    fun endSession() {
        session?.close()
        session = null
    }

    override fun onCleared() {
        session?.close()
    }
}

enum class AppTab(val label: String, val symbol: String, val selectedSymbol: String) {
    Partner("Partner", "person.2", "person.2.fill"),
    Party("Party", "waveform", "waveform"),
    Home("Home", "house", "house.fill"),
    Vault("Vault", "lock.square", "lock.fill"),
    Profile("Profile", "person.circle", "person.crop.circle.fill"),
}

class AppSession(val userID: String, context: Context, val scope: CoroutineScope) {
    private val prefs = LocalPrefs(context, userID)
    val localPrefs: LocalPrefs get() = prefs

    val vault = VaultStore(userID, cache = FilePurchaseHistoryCache(context))
    val wishlist = WishlistStore(prefs)
    val bookmarks = BookmarkStore(prefs)
    val matches = MatchStore(userID, scope, defaults = context.getSharedPreferences("raverse", Context.MODE_PRIVATE))
    val payments = PaymentMethodStore(userID)
    val profile = ProfileViewModel(scope)

    var selectedTab by mutableStateOf(AppTab.Home)
    /** A Vault segment another screen asked to open; VaultView consumes and clears it. */
    var requestedVaultTab by mutableStateOf<VaultTab?>(null)
    val navigators: Map<AppTab, Navigator> = AppTab.entries.associateWith { Navigator() }

    fun showVault(tab: VaultTab) {
        requestedVaultTab = tab
        navigators.getValue(AppTab.Vault).popToRoot()
        selectedTab = AppTab.Vault
    }

    /** Removes every trace of this user from the device (after account deletion). */
    fun clearLocalData(context: Context) {
        prefs.clearUser()
        FilePurchaseHistoryCache(context).delete(userID)
        context.getSharedPreferences("raverse", Context.MODE_PRIVATE).edit()
            .remove("raverse.demo-social.${userID.lowercase()}")
            .remove("raverse.blocked.${userID.lowercase()}")
            .apply()
    }

    fun close() = scope.cancel()
}
