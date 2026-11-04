package com.ravers.app.core.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import com.ravers.app.core.theme.LocalReducedMotion

/** Provided by MainTabView's SharedTransitionLayout. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/** Provided by each NavigationStack page (the AnimatedContent scope of that page). */
val LocalNavAnimatedScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Morphs this element into the element with the same [key] on the next/previous
 * page (card image → detail hero). No-op outside a navigation transition or when
 * reduced motion is on. Keys: "event-image-<id>", "product-image-<id>".
 */
@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.rvSharedElement(key: Any, clip: Shape = RectangleShape): Modifier = composed {
    val shared = LocalSharedTransitionScope.current
    val page = LocalNavAnimatedScope.current
    if (shared == null || page == null || LocalReducedMotion.current) {
        Modifier
    } else {
        with(shared) {
            Modifier.sharedElement(
                state = rememberSharedContentState(key),
                animatedVisibilityScope = page,
                clipInOverlayDuringTransition = OverlayClip(clip),
            )
        }
    }
}
