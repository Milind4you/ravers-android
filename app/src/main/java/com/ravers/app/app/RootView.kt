package com.ravers.app.app

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import com.ravers.app.core.components.LocalTabBarInset
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.BuildConfig
import com.ravers.app.core.components.LocalSharedTransitionScope
import com.ravers.app.core.components.OverlayHost
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RvToastHost
import com.ravers.app.core.components.RvToastState
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.features.auth.AgeGateStore
import com.ravers.app.features.auth.AgeGateView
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
import com.ravers.app.features.wallet.LivePayBar
import com.ravers.app.features.wallet.LivePayShortcut
import com.ravers.app.features.wallet.PayRequestAction
import com.ravers.app.features.wallet.payRequestAction
import com.ravers.app.features.wallet.rememberLiveEvent
import com.ravers.app.features.wallet.walletVisible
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
      OverlayHost {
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
            // Card / UPI: the gateway mode, and any payment whose result was lost (app killed, callback missed).
            launch { session.gatewayConfig.refresh() }
            launch { session.confirmPendingPayments() }
            // Wallet flags: only when the wallet is compiled in; otherwise no call is made. With the
            // wallet on, refresh the cached snapshot once per start/resume for the LIVE pay bar (no polling).
            if (BuildConfig.WALLET_ENABLED) launch {
                session.flags.refresh()
                if (session.flags.walletEnabled) session.wallet.refresh()
            }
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

    // 18+ gate before anything else (Play's adult rating; the server also enforces it for Partner).
    LaunchedEffect(session) { session.ageGate.refresh() }
    if (session.ageGate.state != AgeGateStore.State.Adult) {
        val auth = LocalAuth.current
        AgeGateView(session.ageGate, onSignOut = { auth.signOut() })
        return
    }

    CompositionLocalProvider(
        LocalSession provides session,
        LocalVault provides session.vault,
        LocalWishlist provides session.wishlist,
        LocalBookmarks provides session.bookmarks,
        LocalMatches provides session.matches,
        LocalCommunity provides session.community,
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

    // Back from a tab's root returns to the start tab (Party) before leaving the app.
    BackHandler(enabled = selection != AppTab.Party && session.navigators.getValue(selection).entries.isEmpty()) {
        session.selectedTab = AppTab.Party
    }
    val toaster = remember(session) { RvToastState() }

    // The tab bar (and the LIVE pay bar above it) float over the content. Their measured height
    // (capsule + gap + gesture inset, plus the pay bar when shown) is handed down as
    // [LocalTabBarInset], the one source of bottom clearance for every tab root and pushed screen.
    // Until the first measure, estimate it from the gesture inset and the bar's own constants.
    val density = LocalDensity.current
    var overlayPx by remember { mutableIntStateOf(0) }
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val barInset = if (overlayPx > 0) with(density) { overlayPx.toDp() } else tabBarInsetEstimate(navInset)

    CompositionLocalProvider(LocalToaster provides toaster) {
    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalTabBarInset provides barInset) {
        SharedTransitionLayout(Modifier.fillMaxSize()) {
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
                                        goToProfile = { session.selectedTab = AppTab.Profile },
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
        }
        }
        // Scroll-edge fade: content passing under the floating bars dims toward the bottom edge, so the
        // glass and the gesture handle never fight a busy poster. It ends at the bars' top edge, so it
        // never covers a pushed screen (those are laid out above the bars).
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(barInset)
                .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Rv.Background.copy(alpha = 0.8f))),
        )
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { overlayPx = it.height }) {
            GroupInviteLink(session)
            if (BuildConfig.WALLET_ENABLED) LiveWallet(session, selection)
            RvTabBar(
                selection = selection,
                vaultCount = vault.count,
                passTonight = vault.tickets.any { it.isActive && it.event.date.isToday() },
                onSelect = { tab ->
                    // Re-selecting a tab pops it to root, like UITabBarController.
                    if (selection == tab) session.navigators.getValue(tab).popToRoot()
                    session.selectedTab = tab
                },
            )
        }
        // App-wide toasts float just above the nav (and the LIVE pay bar), over the content.
        RvToastHost(toaster, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = barInset))
    }
    }
}

/** Bottom clearance before the overlay is measured: gesture inset + gap + capsule ([BarHeight]). */
internal fun tabBarInsetEstimate(navInset: Dp): Dp = navInset + BarBottomGap + BarHeight

/** True when this instant falls on today's date in the device's time zone. */
private fun kotlinx.datetime.Instant.isToday(): Boolean {
    val zone = java.time.ZoneId.systemDefault()
    val day = java.time.Instant.ofEpochMilli(toEpochMilliseconds()).atZone(zone).toLocalDate()
    return day == java.time.LocalDate.now(zone)
}

/**
 * A1 + A6: the LIVE pay bar (a sibling between the tab content and the tab bar, so the content's
 * weighted height shrinks by exactly the bar and nothing scrollable is covered), the app-icon pay
 * shortcut, and the shortcut's pending pay request. Only called when the wallet is compiled in;
 * with the server flag off the bar composes nothing (zero height) and the shortcut is removed.
 */
@Composable
private fun LiveWallet(session: AppSession, selection: AppTab) {
    val live = rememberLiveEvent()
    val nav = session.navigators.getValue(selection)
    val top = nav.entries.lastOrNull()?.route
    // Hidden on Pay itself, during the till and in the party editor.
    val hidden = top == Route.WalletPay || top == Route.Till || top is Route.OrganizerTake || top is Route.OrganizerCheckIn || top is Route.PartyEditor
    LivePayBar(live, hidden = hidden, onPay = { nav.push(Route.WalletPay) })
    LivePayShortcut(live?.event)

    // Shortcut launch: open Pay once the session is up and the wallet is visible. Dropped if the
    // flags load and the wallet turns out to be off for this user (a failed load keeps it waiting).
    val visible = walletVisible()
    val flagsLoaded = session.flags.hasLoaded && session.flags.lastError == null
    LaunchedEffect(session.pendingPay, visible, flagsLoaded) {
        val current = session.navigators.getValue(session.selectedTab)
        val onTop = current.entries.lastOrNull()?.route == Route.WalletPay
        when (payRequestAction(session.pendingPay, visible, flagsLoaded, onTop)) {
            PayRequestAction.Push -> { session.pendingPay = false; current.push(Route.WalletPay) }
            PayRequestAction.Drop -> session.pendingPay = false
            PayRequestAction.Wait -> Unit
        }
    }
}

/** A `raverse://group/<code>` link opens the join screen on the tab you are on, then forgets the code. */
@Composable
private fun GroupInviteLink(session: AppSession) {
    val code = session.pendingGroupCode ?: return
    LaunchedEffect(code) {
        session.navigators.getValue(session.selectedTab).push(Route.JoinGroup(code))
        session.pendingGroupCode = null
    }
}

/** The app's bottom navigation, in [AppTab] order. See [FluidTabBar]. */
@Composable
private fun RvTabBar(selection: AppTab, vaultCount: Int, passTonight: Boolean, onSelect: (AppTab) -> Unit) {
    FluidTabBar(
        tabs = AppTab.entries,
        selection = selection,
        onSelect = onSelect,
        badgeFor = { if (it == AppTab.Vault) vaultCount else 0 },
        dotFor = { it == AppTab.Vault && passTonight },
    )
}
