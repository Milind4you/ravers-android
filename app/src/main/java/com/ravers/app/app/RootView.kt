package com.ravers.app.app

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import com.ravers.app.features.onboarding.TourSpot
import com.ravers.app.features.onboarding.TourPage
import com.ravers.app.features.onboarding.LocalTour
import com.ravers.app.features.onboarding.WalkthroughOverlay
import com.ravers.app.features.community.offline.BluetoothAccess
import com.ravers.app.features.community.offline.rememberBluetoothOn
import com.ravers.app.features.partner.nearby.NearbyAccess
import com.ravers.app.features.partner.nearby.nearbyCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.collectAsState
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import com.ravers.app.features.community.offline.rememberOnline
import com.ravers.app.features.community.offline.OfflineChatControl
import com.ravers.app.features.community.offline.OfflineGroupRepository
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import com.ravers.app.core.components.LocalPushedInset
import kotlin.math.roundToInt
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ravers.app.BuildConfig
import com.ravers.app.core.components.FullScreenCover
import com.ravers.app.core.components.LocalSharedTransitionScope
import com.ravers.app.core.components.OverlayHost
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
import com.ravers.app.features.onboarding.WelcomeView
import com.ravers.app.features.partner.PartnerView
import com.ravers.app.features.party.PartyView
import com.ravers.app.features.party.scheduledDate
import com.ravers.app.features.planner.PLANNER_TABS
import com.ravers.app.features.planner.PlannerHost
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
 * The app's traffic cop. Watches auth state and shows the signed-in app, or the same tabs for a guest:
 * Party and Shop are open to everyone, the rest asks for a sign-in ([GuestGate]).
 * All state lives in [AppViewModel], so rotation never resets the app.
 */
@Composable
fun RootView(vm: AppViewModel) {
    val auth = vm.auth
    LaunchedEffect(Unit) { auth.start() }
    val context = LocalContext.current
    val phonePrefs = remember { context.getSharedPreferences("raverse", Context.MODE_PRIVATE) }
    var welcomeSeen by remember { mutableStateOf(phonePrefs.getBoolean(WELCOME_SEEN_KEY, false)) }

    CompositionLocalProvider(LocalAuth provides auth) {
      OverlayHost {
        val fade = RvMotion.tween<Float>(RvMotion.SLOW)
        AnimatedContent(
            targetState = rootState(auth.step, auth.userID, welcomeSeen),
            transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) },
            modifier = Modifier.fillMaxSize().background(Rv.Background),
            label = "root",
        ) { state ->
            when {
                state == "launch" -> LoadingScreen()
                state == WELCOME -> WelcomeView(onDone = {
                    phonePrefs.edit().putBoolean(WELCOME_SEEN_KEY, true).apply()
                    welcomeSeen = true
                })
                // Read the user from the transition state, not live auth, so the outgoing
                // app keeps rendering through the crossfade on sign-out.
                else -> state.removePrefix("app:").takeIf { it != "null" }?.let { id ->
                    key(id) {
                        // Remembered, so the outgoing side keeps its own session while the next one starts.
                        val session = remember { vm.sessionFor(id) }
                        if (session.guest != null) GuestAppView(session, session.guest) else AuthenticatedAppView(session)
                    }
                }
            }
        }
      }
    }
}

internal const val WELCOME = "welcome"

/** Per phone, not per account: the welcome pages come before anybody has signed in. */
private const val WELCOME_SEEN_KEY = "onboarding.seen"

/** Which screen the app shows: the loader, the welcome pages (once, signed out only), or the tabs of a user. */
internal fun rootState(step: AuthViewModel.Step, userID: String?, welcomeSeen: Boolean): String = when (step) {
    AuthViewModel.Step.Launching -> "launch"
    AuthViewModel.Step.Email -> if (welcomeSeen) "app:$GUEST_ID" else WELCOME
    AuthViewModel.Step.Code -> "app:$GUEST_ID"
    AuthViewModel.Step.SignedIn -> "app:$userID"
}

/** The tabs while signed out, and the sign-in screen over them when something needs an account. */
@Composable
private fun GuestAppView(session: AppSession, guest: GuestGate) {
    val auth = LocalAuth.current
    // A sign-in that could not be restored at launch says why.
    LaunchedEffect(Unit) { if (auth.errorMessage != null) guest.ask() }
    SessionLocals(session) { MainTabView(session) }
    // Gone the moment they are in, so it never covers the app fading in.
    FullScreenCover(guest.asked && auth.step != AuthViewModel.Step.SignedIn, onDismiss = guest::dismiss) {
        EmailLoginView(onClose = guest::dismiss)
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

    // Offline chat: this phone's key, every group's key, and my offline messages, kept up to date with internet.
    val online by rememberOnline()
    val context = LocalContext.current
    LaunchedEffect(lifecycle, session, online) {
        if (!online) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                OfflineGroupRepository.get(context).sync()
                delay(60_000)
            }
        }
    }

    // "Keep offline chat on": turned back on after the phone closed it, and a word about why it stopped.
    val offlineChat = remember { OfflineChatControl.get(context) }
    DisposableEffect(lifecycle, session) {
        val watch = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) offlineChat.appOpened()
            if (event == Lifecycle.Event.ON_PAUSE) offlineChat.appClosed()
        }
        lifecycle.addObserver(watch)
        onDispose { lifecycle.removeObserver(watch) }
    }

    // 18+ gate before anything else (Play's adult rating; the server also enforces it for Partner).
    LaunchedEffect(session) { session.ageGate.refresh() }
    if (session.ageGate.state != AgeGateStore.State.Adult) {
        val auth = LocalAuth.current
        AgeGateView(session.ageGate, onSignOut = { auth.signOut() })
        return
    }

    NearbyPartner(session, online)
    SessionLocals(session) { MainTabView(session) }
}

/** Runs Nearby Partner while the app is on screen: Bluetooth, my card, and catching up with the server. */
@Composable
private fun NearbyPartner(session: AppSession, online: Boolean) {
    if (session.guest != null) return
    LaunchedEffect(session) { session.openNearby() }
    val nearby = session.nearby ?: return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    val bluetoothOn by rememberBluetoothOn()
    LaunchedEffect(nearby, online) { nearby.online(online) }
    // An observer, because Compose is already paused when the app leaves the screen. It also asks about the
    // permission again whenever the app comes back to the front.
    DisposableEffect(nearby, lifecycle, bluetoothOn) {
        val observer = LifecycleEventObserver { _, _ ->
            nearby.update(
                active = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
                access = when {
                    !BluetoothAccess.granted(context) -> NearbyAccess.NotAllowed
                    !bluetoothOn -> NearbyAccess.Off
                    else -> NearbyAccess.Ready
                },
            )
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            nearby.update(active = false, access = nearby.access)
        }
    }
    LaunchedEffect(nearby, online, state == Lifecycle.State.RESUMED) {
        if (online && state == Lifecycle.State.RESUMED) session.matches.syncNearby()
    }
    val profile = session.profile.profile
    LaunchedEffect(nearby, profile) {
        if (profile != null) nearby.setCard(withContext(Dispatchers.Default) { nearbyCard(profile, session.nearbyFiles) })
    }
}

/** Hands [session]'s stores to every screen inside. */
@Composable
private fun SessionLocals(session: AppSession, content: @Composable () -> Unit) {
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
        LocalCommunity provides session.community,
        LocalProfile provides session.profile,
        LocalPayments provides session.payments,
        LocalAppNavigator provides appNavigator,
        LocalTour provides session.tour,
        LocalShowVaultPasses provides { session.showVault(VaultTab.Passes) },
        content = content,
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun MainTabView(session: AppSession) {
    val vault = session.vault
    val holder = rememberSaveableStateHolder()
    val selection = session.selectedTab

    // Back from a tab's root returns to the start tab (Shop) before leaving the app.
    BackHandler(enabled = selection != START_TAB && session.navigators.getValue(selection).entries.isEmpty()) {
        session.selectedTab = START_TAB
    }
    val toaster = remember(session) { RvToastState() }

    // The tab bar (and the LIVE pay bar above it) float over a tab's first screen, which clears them with
    // [LocalTabBarInset]. A pushed screen slides the tab bar away and clears only [LocalPushedInset].
    val density = LocalDensity.current
    var livePx by remember { mutableIntStateOf(0) }
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val live = with(density) { livePx.toDp() }
    val barInset = tabBarInset(navInset) + live
    val pushedInset = navInset + live
    val tour = session.tour
    val atRoot = session.navigators.getValue(selection).entries.isEmpty()
    val barShare by animateFloatAsState(if (atRoot) 1f else 0f, RvMotion.tween(RvMotion.BASE), label = "tabBarShown")

    // Right after a sign-in (and the 18+ check), say so once without stopping anyone.
    val auth = LocalAuth.current
    LaunchedEffect(Unit) {
        if (auth.showLoginSuccess) {
            auth.showLoginSuccess = false
            toaster.show("You're in")
        }
    }

    // The app tour starts by itself once after the first sign-in, when nothing else is open. Each step opens its own
    // section and page, also when somebody taps Next instead of the real button; Skip and Finish land on Shop.
    val calm = atRoot && !session.planner.isOpen && !session.pendingPay && session.pendingGroupCode == null && session.pendingOpenGroup == null
    LaunchedEffect(tour, calm) {
        if (session.guest == null && calm && tour.due) {
            delay(700)
            tour.start()
        }
    }
    val holdsPass = vault.tickets.any { it.qr != null }
    SideEffect { tour.hasPass = holdsPass }
    var touring by remember(session) { mutableStateOf<AppTab?>(null) }
    LaunchedEffect(tour.index) {
        val step = tour.step
        if (step != null) {
            touring = step.tab
            session.planner.buttonHidden[step.tab] = false
            session.selectedTab = step.tab
            val nav = session.navigators.getValue(step.tab)
            fun open(route: Route) {
                if (nav.entries.lastOrNull()?.route == route) return
                nav.popToRoot()
                nav.push(route)
            }
            when (step.page) {
                TourPage.Root, TourPage.Qr -> nav.popToRoot()
                TourPage.Offline -> open(Route.OfflineGroups)
                TourPage.Feedback -> open(Route.Feedback)
                // The Party page knows which party.
                TourPage.Event -> Unit
            }
        } else {
            touring?.let { last ->
                touring = null
                session.navigators.getValue(last).popToRoot()
                session.selectedTab = START_TAB
            }
        }
    }

    CompositionLocalProvider(LocalToaster provides toaster) {
    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        // While the planner covers the tabs, screen readers skip what is behind it.
        val behind = if (session.planner.isOpen || tour.active) Modifier.clearAndSetSemantics { } else Modifier
        Box(Modifier.fillMaxSize().then(behind).holdStill(tour.active)) {
        CompositionLocalProvider(LocalTabBarInset provides barInset, LocalPushedInset provides pushedInset) {
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                val fade = RvMotion.tween<Float>(RvMotion.BASE)
                AnimatedContent(selection, transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) }, label = "tabs") { tab ->
                    // A replayed tour opens every section fresh, from the top.
                    holder.SaveableStateProvider("${tab.name}${tour.runs}") {
                        val nav = session.navigators.getValue(tab)
                        when (tab) {
                            // Open to everyone signed in, with or without internet.
                            AppTab.Partner -> NavigationStack(nav) { PartnerView(goToProfile = { session.selectedTab = AppTab.Profile }) }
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
        // glass and the gesture handle never fight a busy poster. It ends at the bars' top edge
        // and leaves with the tab bar on a pushed screen.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(barInset)
                .graphicsLayer { alpha = barShare }
                .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Rv.Background.copy(alpha = 0.8f))),
        )
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(behind)) {
            GroupInviteLink(session)
            OfflineMessageLink(session)
            Box(Modifier.fillMaxWidth().onSizeChanged { livePx = it.height }) {
                if (BuildConfig.WALLET_ENABLED) LiveWallet(session, selection)
            }
            RvTabBar(
                // Slides down out of the screen on a pushed screen; only the gesture inset keeps its place.
                modifier = Modifier.clipToBounds().layout { measurable, constraints ->
                    val bar = measurable.measure(constraints)
                    val gap = navInset.roundToPx()
                    layout(bar.width, gap + ((bar.height - gap) * barShare).roundToInt()) {
                        if (barShare > 0f) bar.placeWithLayer(0, 0) { alpha = barShare }
                    }
                },
                selection = selection,
                vaultCount = vault.count,
                passTonight = vault.tickets.any { it.isActive && it.event.scheduledDate.isToday() },
                onSelect = select@{ tab ->
                    // During the tour only the lit tab answers.
                    if (tour.active && tour.step?.spot?.tab != tab) return@select
                    tour.pressed(TourSpot.of(tab))
                    // Re-selecting a tab pops it to root, like UITabBarController.
                    if (selection == tab) session.navigators.getValue(tab).popToRoot()
                    session.selectedTab = tab
                },
            )
        }
        // While the tour runs, screen readers read only its card.
        Box(if (tour.active) Modifier.fillMaxSize().clearAndSetSemantics { } else Modifier.fillMaxSize()) {
        // The AI planner: one button for Party, Shop and Vault, and the panel it opens into. Above the tab bar.
        // During the tour the button waits until the tour's bunny has jumped into it.
        PlannerHost(session, onTabRoot = selection in PLANNER_TABS && atRoot && tour.buttonShown)
        }
        // App-wide toasts float just above the nav (and the LIVE pay bar), over the content.
        RvToastHost(toaster, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = if (atRoot) barInset else pushedInset))
        WalkthroughOverlay(tour)
    }
    }
}

/** While the app tour runs the page stays where the bunny points: drags are dropped, taps still reach the lit button. */
private fun Modifier.holdStill(on: Boolean): Modifier = if (!on) this else pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var dragging = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val finger = event.changes.firstOrNull { it.id == down.id } ?: break
            if ((finger.position - down.position).getDistance() > viewConfiguration.touchSlop) dragging = true
            if (dragging) event.changes.forEach { it.consume() }
            if (!finger.pressed) break
        }
    }
}

/** Bottom clearance for the tab bar: gesture inset + gap + capsule ([BarHeight]). */
internal fun tabBarInset(navInset: Dp): Dp = navInset + BarBottomGap + BarHeight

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

/** A tapped "new offline message" notification opens that chat, unless it is already open. */
@Composable
private fun OfflineMessageLink(session: AppSession) {
    val id = session.pendingOpenGroup ?: return
    val context = LocalContext.current
    LaunchedEffect(id) {
        OfflineGroupRepository.get(context).known().firstOrNull { it.id == id }?.let { group ->
            val nav = session.navigators.getValue(session.selectedTab)
            val route = if (group.kind == "squad") Route.FriendGroup(id) else Route.GroupChat(id, group.name, group.kind)
            if (nav.entries.lastOrNull()?.route != route) nav.push(route)
        }
        session.pendingOpenGroup = null
    }
}

/** The app's bottom navigation, in [AppTab] order. See [FluidTabBar]. */
@Composable
private fun RvTabBar(selection: AppTab, vaultCount: Int, passTonight: Boolean, modifier: Modifier = Modifier, onSelect: (AppTab) -> Unit) {
    FluidTabBar(
        tabs = AppTab.entries,
        selection = selection,
        onSelect = onSelect,
        modifier = modifier,
        badgeFor = { if (it == AppTab.Vault) vaultCount else 0 },
        dotFor = { it == AppTab.Vault && passTonight },
    )
}
