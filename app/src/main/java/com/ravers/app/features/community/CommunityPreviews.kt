package com.ravers.app.features.community

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.ravers.app.app.AppTab
import com.ravers.app.app.BarBottomGap
import com.ravers.app.app.BarHeight
import com.ravers.app.app.FluidTabBar
import com.ravers.app.core.components.LocalTabBarInset
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvShareCard
import com.ravers.app.core.components.ShareCopy
import com.ravers.app.core.model.CommunityPerson
import com.ravers.app.core.model.CommunityPost
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import kotlinx.datetime.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

// Community previews (direction 3 on 2b). Black, 360dp wide.

private const val BLACK = 0xFF000000

private fun previewPosts(): List<CommunityPost> {
    val now = Clock.System.now()
    return listOf(
        CommunityPost(
            id = "p1", category = "venue", createdAt = now - 25.minutes, likes = 4, liked = true,
            body = "Is there a cloakroom at the venue? Coming straight from work with a backpack.",
            author = CommunityPerson("a1", "Aanya Mehra"),
        ),
        CommunityPost(
            id = "p2", category = "general", createdAt = now - 3.hours, likes = 1,
            body = "Anyone driving from Indiranagar around 9? Happy to split fuel.",
            author = CommunityPerson("a2", "Kabir"),
        ),
    )
}

private fun previewParty(): Event = Event(
    id = "e1",
    name = "Void Frequency",
    venue = "Warehouse 9",
    city = "Bengaluru",
    date = Clock.System.now() + 72.hours,
    genres = listOf("Techno"),
    fromPrice = 1499,
    imageName = "",
    passes = emptyList(),
)

/**
 * The end of Community on a 360 x 640 phone, scrolled to the bottom: the last post, the share card
 * and the sign-off, which must sit fully above the floating bar (the list pads its end by
 * [LocalTabBarInset], as CommunityView does).
 */
@Preview(name = "Community end, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewCommunityEnd() {
    val posts = previewPosts()
    val clock = Clock.System.now()
    val gutter = Modifier.padding(horizontal = RvSpace.gutter)
    // Items: head, posts, share, sign-off. Start on the share card so the list settles at its end.
    val state = rememberLazyListState(initialFirstVisibleItemIndex = posts.size + 1)
    CompositionLocalProvider(LocalTabBarInset provides BarHeight + BarBottomGap) {
        Box(Modifier.fillMaxSize().background(Rv.Background)) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = state,
                contentPadding = PaddingValues(bottom = LocalTabBarInset.current),
            ) {
                item(key = "header") { RvSectionHeader("The board", gutter, actionLabel = "Post", onAction = {}) }
                itemsIndexed(posts, key = { _, p -> p.id }) { index, post ->
                    PostCard(
                        post, clock,
                        gutter.padding(top = if (index == 0) RvSpace.l else RvSpace.m),
                        onLike = {}, onMenu = {},
                    )
                }
                item(key = "share") {
                    RvShareCard(
                        ShareCopy.eyebrow, ShareCopy.headline, ShareCopy.body, ShareCopy.prompt,
                        onShare = {},
                        modifier = gutter.padding(top = RvSpace.section),
                    )
                }
                item(key = "sign-off") { CommunitySignOff() }
            }
            FluidTabBar(
                tabs = AppTab.entries,
                selection = AppTab.Partner,
                onSelect = {},
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/**
 * Top of Community (direction 3): the promise card holding the party picker (with the Your pass tag on
 * its own line), the Rides and travel row, the friends row and the board head. Static: play
 * is off so the preview shows the final state.
 */
@Preview(name = "Community top", widthDp = 360, heightDp = 900, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewCommunityTop() {
    val gutter = Modifier.padding(horizontal = RvSpace.gutter)
    Column(Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding().verticalScroll(rememberScrollState()).padding(top = RvSpace.xs)) {
        CommunityPromise(previewParty(), held = true, play = false, modifier = gutter, onChoose = {})
        RidesRow(open = 3, modifier = gutter.padding(top = RvSpace.m)) {}
        FriendsRow(
            "Going with friends?",
            "Make a group for this party. Message and find each other at the venue, even when the network drops.",
            gutter.padding(top = RvSpace.m),
        ) {}
        RvSectionHeader("The board", gutter, actionLabel = "Post", onAction = {})
        PostCard(previewPosts().first(), Clock.System.now(), gutter.padding(top = RvSpace.l), onLike = {}, onMenu = {})
    }
}

/** The promise card when no party is listed yet: the same card, with the plain note in place of the picker. */
@Preview(name = "Community promise, no party", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewCommunityNoParty() {
    Column(Modifier.fillMaxWidth().background(Rv.Background).padding(vertical = RvSpace.l)) {
        CommunityPromise(null, held = false, play = false, modifier = Modifier.padding(horizontal = RvSpace.gutter), onChoose = {})
    }
}

/** A Travel post (feature tag with the pin) and an empty board that points to writing the first post. */
@Preview(name = "Community travel post and empty board", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewCommunityTravelAndEmpty() {
    val gutter = Modifier.padding(horizontal = RvSpace.gutter)
    Column(Modifier.fillMaxWidth().background(Rv.Background).padding(top = RvSpace.l)) {
        PostCard(
            CommunityPost(
                id = "t1", category = "travel", createdAt = Clock.System.now() - 40.minutes, likes = 2,
                body = "Taking the Friday night train from Pune. Two of us, anyone else?",
                author = CommunityPerson("a3", "Rhea"),
            ),
            Clock.System.now(), gutter, onLike = {}, onMenu = {},
        )
        RvEmptyState(
            "bubble.left.and.bubble.right",
            "Start the chat for this party",
            "Ask about the venue, pricing or meeting up. Everyone going to Void Frequency can see it.",
            actionTitle = "Write a post",
            onAction = {},
        )
    }
}

/** Community pieces at 200% font: the promise card, Rides and travel row, friends row and a post must wrap, not clip. */
@Preview(name = "Community, 200% font", widthDp = 360, heightDp = 1200, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewCommunityLargeFont() {
    val gutter = Modifier.padding(horizontal = RvSpace.gutter)
    Column(Modifier.fillMaxWidth().background(Rv.Background).statusBarsPadding().padding(vertical = RvSpace.l)) {
        CommunityPromise(previewParty(), held = true, play = false, modifier = gutter, onChoose = {})
        RidesRow(open = 14, modifier = gutter.padding(top = RvSpace.m)) {}
        FriendsRow("Going with friends?", "Make a group for this party.", gutter.padding(top = RvSpace.m)) {}
        PostCard(previewPosts().first(), Clock.System.now(), gutter.padding(top = RvSpace.l), onLike = {}, onMenu = {})
    }
}
