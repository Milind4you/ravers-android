package com.ravers.app.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.core.components.LocalSharedTransitionScope
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvFrostedBar
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.auth.AuthViewModel
import com.ravers.app.features.auth.EmailLoginView
import com.ravers.app.features.auth.LoadingScreen
import com.ravers.app.features.home.HomeView
import com.ravers.app.features.partner.PartnerLockedView
import com.ravers.app.features.partner.PartnerView
import com.ravers.app.features.party.PartyView
import com.ravers.app.features.profile.ProfileView
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.vault.VaultView
import kotlinx.coroutines.launch

/**
 * The app's traffic cop. Watches auth state and shows EITHER the auth flow
 * (Email → OTP → verified Supabase session) OR the main tab bar.
 * All state lives in [AppViewModel], so rotation never resets the app.
 */
@Composable
fun RootView(vm: AppViewModel) {
    val auth = vm.auth
    LaunchedEffect(Unit) { auth.start() }
    LaunchedEffect(auth.step) { if (auth.step != AuthViewModel.Step.SignedIn) vm.endSession() }

    CompositionLocalProvider(LocalAuth provides auth) {
        val fade = RvMotion.tween<Float>(RvMotion.SLOW)
        AnimatedContent(
            targetState = when (auth.step) {
                AuthViewModel.Step.Launching -> "launch"
                AuthViewModel.Step.Email, AuthViewModel.Step.Code -> "auth"
                AuthViewModel.Step.SignedIn -> "app:${auth.userID}"
            },
            transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) },
            modifier = Modifier.fillMaxSize().background(Rv.Background),
            label = "root",
        ) { state ->
            when {
                state == "launch" -> LoadingScreen()
                state == "auth" -> EmailLoginView()
                // Read the user from the transition state, not live auth, so the outgoing
                // app keeps rendering through the crossfade on sign-out.
                else -> state.removePrefix("app:").takeIf { it != "null" }?.let { id ->
                    key(id) { vm.session?.takeIf { it.userID == id }?.let { AuthenticatedAppView(it) } ?: AuthenticatedAppView(vm.sessionFor(id)) }
                }
            }
        }
        if (auth.showLoginSuccess) {
            RvAlert(
                title = "You're in",
                message = "Your email is verified and your profile has been saved.",
                onDismiss = { auth.showLoginSuccess = false },
            )
        }
    }
}

@Composable
private fun AuthenticatedAppView(session: AppSession) {
    LaunchedEffect(session) { launch { session.profile.load() } }
    // `.onChange(of: scenePhase)` — refresh Vault and matches whenever the app becomes active.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, session) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch { session.vault.load() }
            launch { session.matches.load() }
        }
    }

    val appNavigator = remember(session) {
        object : AppNavigator {
            override fun selectTab(tab: AppTab) {
                session.selectedTab = tab
            }

            override fun showVault(tab: VaultTab) = session.showVault(tab)
        }
    }

    CompositionLocalProvider(
        LocalSession provides session,
        LocalVault provides session.vault,
        LocalWishlist provides session.wishlist,
        LocalBookmarks provides session.bookmarks,
        LocalMatches provides session.matches,
        LocalProfile provides session.profile,
        LocalPayments provides session.payments,
        LocalAppNavigator provides appNavigator,
        LocalShowVaultPasses provides { session.showVault(VaultTab.Passes) },
    ) {
        MainTabView(session)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun MainTabView(session: AppSession) {
    val vault = session.vault
    val holder = rememberSaveableStateHolder()
    val selection = session.selectedTab

    // Back from a tab's root returns to Home before leaving the app.
    BackHandler(enabled = selection != AppTab.Home && session.navigators.getValue(selection).entries.isEmpty()) {
        session.selectedTab = AppTab.Home
    }

    Column(Modifier.fillMaxSize().background(Rv.Background)) {
        SharedTransitionLayout(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                val fade = RvMotion.tween<Float>(RvMotion.BASE)
                AnimatedContent(selection, transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) }, label = "tabs") { tab ->
                    holder.SaveableStateProvider(tab.name) {
                        val nav = session.navigators.getValue(tab)
                        when (tab) {
                            // Partner (Rave Sync) is gated behind a purchase or a booked pass.
                            AppTab.Partner -> NavigationStack(nav) {
                                when {
                                    vault.hasPartnerAccess -> PartnerView(goToProfile = { session.selectedTab = AppTab.Profile })
                                    vault.isLoading && !vault.ordersAreCurrent -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { RvLoader() }
                                    else -> PartnerLockedView(
                                        goToStore = { session.selectedTab = AppTab.Home },
                                        goToParties = { session.selectedTab = AppTab.Party },
                                    )
                                }
                            }
                            AppTab.Party -> NavigationStack(nav) { PartyView() }
                            AppTab.Home -> NavigationStack(nav) { HomeView() }
                            AppTab.Vault -> NavigationStack(nav) {
                                VaultView(requestedTab = session.requestedVaultTab, onRequestConsumed = { session.requestedVaultTab = null })
                            }
                            AppTab.Profile -> NavigationStack(nav) { ProfileView() }
                        }
                    }
                }
            }
        }
        RvTabBar(
            selection = selection,
            vaultCount = vault.count,
            onSelect = { tab ->
                // Re-selecting a tab pops it to root, like UITabBarController.
                if (selection == tab) session.navigators.getValue(tab).popToRoot()
                session.selectedTab = tab
            },
        )
    }
}

/** Frosted tab bar: a red signal line rides above the selected tab. */
@Composable
private fun RvTabBar(selection: AppTab, vaultCount: Int, onSelect: (AppTab) -> Unit) {
    val haptics = rememberHaptics()
    // Content never scrolls under the tab bar, so it uses the glass tint without a blur source.
    RvFrostedBar(hazeState = null) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            AppTab.entries.forEach { tab ->
                val selected = tab == selection
                val tint by animateColorAsState(if (selected) Rv.Red else Rv.TextDim, RvMotion.tween(RvMotion.FAST), label = "tabTint")
                val lineWidth by animateDpAsState(if (selected) 22.dp else 0.dp, RvMotion.tween(RvMotion.BASE), label = "tabLine")
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .semantics(mergeDescendants = true) {
                            this.selected = selected
                            contentDescription = if (tab == AppTab.Vault && vaultCount > 0) "${tab.label}, $vaultCount ${if (vaultCount == 1) "item" else "items"}" else tab.label
                        }
                        .pressable(role = Role.Tab, pressedScale = 0.92f) {
                            if (!selected) haptics.tick()
                            onSelect(tab)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.align(Alignment.TopCenter).width(lineWidth).height(2.dp).clip(CircleShape).background(Rv.Red))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box {
                            Icon(RvIcons.of(if (selected) tab.selectedSymbol else tab.symbol), null, tint = tint, modifier = Modifier.size(24.dp))
                            if (tab == AppTab.Vault && vaultCount > 0) {
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 10.dp, y = (-6).dp)
                                        .sizeIn(minWidth = 18.dp, minHeight = 18.dp)
                                        .clip(CircleShape)
                                        .background(Rv.Red)
                                        .padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(if (vaultCount > 99) "99+" else "$vaultCount", style = RvType.monoS, color = Rv.OnRed)
                                }
                            }
                        }
                        Text(tab.label.uppercase(), style = RvType.monoS, color = tint, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
}
