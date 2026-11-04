package com.ravers.app.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import com.ravers.app.features.ProfileViewModel
import com.ravers.app.features.WishlistStore
import com.ravers.app.features.auth.AuthViewModel
import com.ravers.app.features.checkout.PaymentMethodStore
import com.ravers.app.features.match.MatchStore
import com.ravers.app.features.vault.VaultStore

// SwiftUI `.environment(...)` equivalents.
val LocalAuth = staticCompositionLocalOf<AuthViewModel> { error("AuthViewModel not provided") }
val LocalVault = staticCompositionLocalOf<VaultStore> { error("VaultStore not provided") }
val LocalWishlist = staticCompositionLocalOf<WishlistStore> { error("WishlistStore not provided") }
val LocalMatches = staticCompositionLocalOf<MatchStore> { error("MatchStore not provided") }
val LocalProfile = staticCompositionLocalOf<ProfileViewModel> { error("ProfileViewModel not provided") }
val LocalPayments = staticCompositionLocalOf<PaymentMethodStore> { error("PaymentMethodStore not provided") }

/** `\.showVaultPasses` — jumps to the Vault tab's PASSES section. */
val LocalShowVaultPasses = staticCompositionLocalOf<(() -> Unit)?> { null }

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("Navigator not provided") }

/** A `NavigationStack` path: push routes, pop with back. */
class Navigator {
    val stack = mutableStateListOf<Route>()

    fun push(route: Route) {
        stack.add(route)
    }

    fun pop() {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
    }

    fun popToRoot() = stack.clear()
}

/**
 * Hosts one tab's navigation stack. [root] is the tab's first screen; pushed
 * [Route]s render on top via [RouteContent] with an iOS-like slide.
 */
@Composable
fun NavigationStack(navigator: Navigator = remember { Navigator() }, root: @Composable () -> Unit) {
    val holder = rememberSaveableStateHolder()
    CompositionLocalProvider(LocalNavigator provides navigator) {
        BackHandler(enabled = navigator.stack.isNotEmpty()) { navigator.pop() }
        val top = navigator.stack.lastOrNull()
        val depth = navigator.stack.size
        AnimatedContent(
            targetState = depth to top,
            transitionSpec = {
                if (targetState.first > initialState.first) {
                    slideInHorizontally { it } + fadeIn() togetherWith slideOutHorizontally { -it / 3 } + fadeOut()
                } else {
                    slideInHorizontally { -it / 3 } + fadeIn() togetherWith slideOutHorizontally { it } + fadeOut()
                }
            },
            label = "nav",
        ) { (level, route) ->
            holder.SaveableStateProvider(level) {
                if (route == null) root() else RouteContent(route)
            }
        }
    }
}
