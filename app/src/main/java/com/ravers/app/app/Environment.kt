package com.ravers.app.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.LocalPushedInset
import com.ravers.app.core.components.LocalTabBarInset
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntOffset
import com.ravers.app.core.components.LocalNavAnimatedScope
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.features.auth.AuthViewModel
import com.ravers.app.features.checkout.PaymentMethodStore
import com.ravers.app.features.community.CommunityStore
import com.ravers.app.features.match.MatchStore
import com.ravers.app.features.party.BookmarkStore
import com.ravers.app.features.profile.ProfileViewModel
import com.ravers.app.features.vault.VaultStore
import com.ravers.app.features.vault.VaultTab
import com.ravers.app.features.wishlist.WishlistStore

// SwiftUI `.environment(...)` equivalents.
val LocalAuth = staticCompositionLocalOf<AuthViewModel> { error("AuthViewModel not provided") }
val LocalVault = staticCompositionLocalOf<VaultStore> { error("VaultStore not provided") }
val LocalWishlist = staticCompositionLocalOf<WishlistStore> { error("WishlistStore not provided") }
val LocalBookmarks = staticCompositionLocalOf<BookmarkStore> { error("BookmarkStore not provided") }
val LocalMatches = staticCompositionLocalOf<MatchStore> { error("MatchStore not provided") }
val LocalCommunity = staticCompositionLocalOf<CommunityStore> { error("CommunityStore not provided") }
val LocalProfile = staticCompositionLocalOf<ProfileViewModel> { error("ProfileViewModel not provided") }
val LocalPayments = staticCompositionLocalOf<PaymentMethodStore> { error("PaymentMethodStore not provided") }
val LocalSession = staticCompositionLocalOf<AppSession> { error("AppSession not provided") }

/** `\.showVaultPasses` — jumps to the Vault tab's PASSES section. */
val LocalShowVaultPasses = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Cross-tab navigation: switch tabs or open a Vault segment from anywhere. */
interface AppNavigator {
    fun selectTab(tab: AppTab)
    fun showVault(tab: VaultTab)
}

val LocalAppNavigator = staticCompositionLocalOf<AppNavigator> { error("AppNavigator not provided") }

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("Navigator not provided") }

/**
 * A `NavigationStack` path: push routes, pop with back. Each push gets a unique entry id. A route [allow]
 * turns down is not pushed (signed-out people are asked to sign in instead).
 */
class Navigator(private val allow: (Route) -> Boolean = { true }) {
    data class Entry(val id: Long, val route: Route)

    val entries = mutableStateListOf<Entry>()
    // Seeded from the clock so ids never repeat after process death: the restored
    // SaveableStateHolder still holds the old ids, and a reused id would inherit
    // a dead screen's state (including a checkout idempotency key).
    private var nextID = System.currentTimeMillis() * 1000

    /** The routes on the stack, bottom to top. */
    val stack: List<Route> get() = entries.map { it.route }

    fun push(route: Route) {
        if (!allow(route)) return
        entries.add(Entry(nextID++, route))
    }

    fun pop() {
        if (entries.isNotEmpty()) entries.removeAt(entries.lastIndex)
    }

    fun popToRoot() = entries.clear()
}

private const val ROOT_KEY = 0L

/**
 * Hosts one tab's navigation stack. [root] is the tab's first screen; pushed
 * [Route]s render on top via [RouteContent] with a parallax slide. Each entry
 * keeps its own saved state (scroll, selections) and drops it when popped.
 */
@Composable
fun NavigationStack(navigator: Navigator = remember { Navigator() }, root: @Composable () -> Unit) {
    val holder = rememberSaveableStateHolder()
    val reduced = LocalReducedMotion.current
    val slide = RvMotion.tween<IntOffset>(RvMotion.SLOW, RvMotion.Emphasized)
    val fade = RvMotion.tween<Float>(RvMotion.BASE)
    CompositionLocalProvider(LocalNavigator provides navigator) {
        BackHandler(enabled = navigator.entries.isNotEmpty()) { navigator.pop() }
        val top = navigator.entries.lastOrNull()
        AnimatedContent(
            targetState = top,
            transitionSpec = {
                val forward = (targetState?.id ?: ROOT_KEY) > (initialState?.id ?: ROOT_KEY)
                val transform: ContentTransform = if (reduced) {
                    fadeIn(fade) togetherWith fadeOut(fade)
                } else if (forward) {
                    slideInHorizontally(slide) { it } + fadeIn(fade) togetherWith slideOutHorizontally(slide) { -it / 4 } + fadeOut(fade)
                } else {
                    slideInHorizontally(slide) { -it / 4 } + fadeIn(fade) togetherWith slideOutHorizontally(slide) { it } + fadeOut(fade)
                }
                transform.apply { targetContentZIndex = if (forward) 1f else 0f }.using(SizeTransform(clip = false))
            },
            contentKey = { it?.id ?: ROOT_KEY },
            label = "nav",
        ) { entry ->
            CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                holder.SaveableStateProvider(entry?.id ?: ROOT_KEY) {
                    // Roots scroll under the floating tab bar (they pad their own content). Pushed screens
                    // hide it and end above the gesture inset, which they must not add a second time.
                    if (entry == null) root() else {
                        val bottom = LocalPushedInset.current
                        Box(Modifier.fillMaxSize().padding(bottom = bottom).consumeWindowInsets(PaddingValues(bottom = bottom))) {
                            CompositionLocalProvider(LocalTabBarInset provides 0.dp) { RouteContent(entry.route) }
                        }
                    }
                }
            }
        }
        // Forget saved state for entries that are no longer on the stack, so a
        // re-opened screen starts fresh instead of inheriting a popped one's state.
        val known = remember { mutableSetOf<Long>() }
        val live = navigator.entries.map { it.id }.toSet()
        SideEffect {
            (known - live).forEach { holder.removeState(it) }
            known.clear()
            known.addAll(live)
        }
    }
}
