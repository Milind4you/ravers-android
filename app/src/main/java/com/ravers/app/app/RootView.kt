package com.ravers.app.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.theme.Rv
import com.ravers.app.features.ProfileViewModel
import com.ravers.app.features.WishlistStore
import com.ravers.app.features.auth.AuthViewModel
import com.ravers.app.features.auth.EmailLoginView
import com.ravers.app.features.auth.LoadingScreen
import com.ravers.app.features.checkout.PaymentMethodStore
import com.ravers.app.features.home.HomeView
import com.ravers.app.features.match.MatchStore
import com.ravers.app.features.partner.PartnerLockedView
import com.ravers.app.features.partner.PartnerView
import com.ravers.app.features.party.PartyView
import com.ravers.app.features.profile.ProfileView
import com.ravers.app.features.vault.VaultStore
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.vault.VaultView
import com.ravers.app.services.FilePurchaseHistoryCache
import kotlinx.coroutines.launch

/**
 * The app's traffic cop. Watches auth state and shows EITHER the auth flow
 * (Email → OTP → verified Supabase session) OR the main tab bar.
 */
@Composable
fun RootView() {
    val scope = rememberCoroutineScope()
    val auth = remember { AuthViewModel(scope) }
    LaunchedEffect(Unit) { auth.start() }

    CompositionLocalProvider(LocalAuth provides auth) {
        Box(Modifier.fillMaxSize().background(Rv.Background)) {
            when (auth.step) {
                AuthViewModel.Step.Launching -> LoadingScreen()
                AuthViewModel.Step.Email, AuthViewModel.Step.Code -> EmailLoginView()
                AuthViewModel.Step.SignedIn -> auth.userID?.let { id ->
                    key(id) { AuthenticatedAppView(id) }
                }
            }
        }
        if (auth.showLoginSuccess) {
            AlertDialog(
                onDismissRequest = { auth.showLoginSuccess = false },
                confirmButton = { TextButton({ auth.showLoginSuccess = false }) { Text("OK") } },
                title = { Text("You're signed in") },
                text = { Text("Your email is verified and your profile has been saved.") },
            )
        }
    }
}

@Composable
private fun AuthenticatedAppView(userID: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault = remember { VaultStore(userID, cache = FilePurchaseHistoryCache(context)) }
    val wishlist = remember { WishlistStore() }
    val matches = remember {
        MatchStore(userID, scope, defaults = context.getSharedPreferences("raverse", Context.MODE_PRIVATE))
    }
    val payments = remember { PaymentMethodStore(userID) }
    val profile = remember { ProfileViewModel(scope) }

    LaunchedEffect(Unit) { launch { profile.load() } }
    // `.onChange(of: scenePhase)` — refresh Vault and matches whenever the app becomes active.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch { vault.load() }
            launch { matches.load() }
        }
    }

    CompositionLocalProvider(
        LocalVault provides vault,
        LocalWishlist provides wishlist,
        LocalMatches provides matches,
        LocalProfile provides profile,
        LocalPayments provides payments,
    ) {
        MainTabView()
    }
}

private enum class Tab(val label: String, val symbol: String) {
    Partner("Partner", "person.2"),
    Party("Party", "waveform"),
    Home("Home", "house"),
    Vault("Vault", "lock.square"),
    Profile("Profile", "person.circle"),
}

@Composable
fun MainTabView() {
    val vault = LocalVault.current
    var selection by remember { mutableStateOf(Tab.Home) }
    var requestedVaultTab by remember { mutableStateOf<VaultTab?>(null) }
    val holder = rememberSaveableStateHolder()
    val navigators = remember { Tab.entries.associateWith { Navigator() } }

    CompositionLocalProvider(
        LocalShowVaultPasses provides {
            requestedVaultTab = VaultTab.Passes
            selection = Tab.Vault
        },
    ) {
        Scaffold(
            containerColor = Rv.Background,
            bottomBar = {
                NavigationBar(containerColor = Color.Black.copy(alpha = 0.92f)) {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = selection == tab,
                            onClick = {
                                // Re-selecting a tab pops it to root, like UITabBarController.
                                if (selection == tab) navigators.getValue(tab).popToRoot()
                                selection = tab
                            },
                            icon = {
                                if (tab == Tab.Vault && vault.count > 0) {
                                    BadgedBox(badge = { Badge(containerColor = Rv.Red) { Text("${vault.count}") } }) {
                                        Icon(RvIcons.of(tab.symbol), tab.label, Modifier.size(24.dp))
                                    }
                                } else {
                                    Icon(RvIcons.of(tab.symbol), tab.label, Modifier.size(24.dp))
                                }
                            },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Rv.Red,
                                selectedTextColor = Rv.Red,
                                indicatorColor = Color.Transparent,
                                unselectedIconColor = Color.White.copy(alpha = 0.55f),
                                unselectedTextColor = Color.White.copy(alpha = 0.55f),
                            ),
                        )
                    }
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
                holder.SaveableStateProvider(selection.name) {
                    val nav = navigators.getValue(selection)
                    when (selection) {
                        // Partner (Rave Sync) is gated behind a purchase or a booked pass.
                        Tab.Partner -> NavigationStack(nav) {
                            if (vault.hasPartnerAccess) {
                                PartnerView(goToProfile = { selection = Tab.Profile })
                            } else {
                                PartnerLockedView(
                                    goToStore = { selection = Tab.Home },
                                    goToParties = { selection = Tab.Party },
                                )
                            }
                        }
                        Tab.Party -> NavigationStack(nav) { PartyView() }
                        Tab.Home -> NavigationStack(nav) { HomeView() }
                        Tab.Vault -> NavigationStack(nav) {
                            VaultView(requestedTab = requestedVaultTab, onRequestConsumed = { requestedVaultTab = null })
                        }
                        Tab.Profile -> NavigationStack(nav) { ProfileView() }
                    }
                }
            }
        }
    }
}
