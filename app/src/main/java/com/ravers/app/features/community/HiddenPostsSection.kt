package com.ravers.app.features.community

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.ravers.app.app.LocalCommunity
import com.ravers.app.core.components.RvBanner
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonSize
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.model.HiddenPost
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.services.CommunityResult
import kotlinx.coroutines.launch

/**
 * Super admin: posts that were hidden (by reports or by a moderator) across every party, with a button to put
 * each one back. Putting a post back clears its reports.
 */
@Composable
fun HiddenPostsSection(modifier: Modifier = Modifier) {
    val store = LocalCommunity.current
    val scope = rememberCoroutineScope()
    var posts by remember { mutableStateOf<List<HiddenPost>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        when (val r = store.hiddenPosts()) {
            is CommunityResult.Ok -> { posts = r.value; loadError = null }
            is CommunityResult.Failed -> loadError = r.message
        }
    }

    Column(modifier.fillMaxWidth()) {
      // The section head brings its own space (about 32 above, 16 below); the body keeps 12 between items.
      RvSectionHeader("Hidden posts")
      Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        loadError?.let { RvBanner("Couldn't load the hidden posts. $it", actionTitle = "Retry", onAction = { attempt++ }) }
        actionError?.let { RvInlineError(it) }
        val list = posts
        when {
            list == null && loadError == null -> Skeleton(Modifier.fillMaxWidth().height(96.dp), RvRadius.shapeCard)
            list != null && list.isEmpty() -> Text("No hidden posts.", style = RvType.label, color = Rv.TextMuted)
            list != null -> list.forEach { post ->
                key(post.id) {
                    HiddenPostCard(post, busy = busyId == post.id) {
                        if (busyId != null) return@HiddenPostCard
                        busyId = post.id
                        actionError = null
                        scope.launch {
                            val problem = try { store.unhide(post.id) } finally { busyId = null }
                            if (problem == null) posts = posts?.filterNot { it.id == post.id } else actionError = problem
                        }
                    }
                }
            }
        }
      }
    }
}

@Composable
private fun HiddenPostCard(post: HiddenPost, busy: Boolean, onUnhide: () -> Unit) {
    RvCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            Text(
                post.partyName ?: "No party",
                style = RvType.caption, color = Rv.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(post.author.name, style = RvType.labelStrong, color = Rv.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(post.body, style = RvType.labelRegular, color = Rv.Text, maxLines = 6, overflow = TextOverflow.Ellipsis)
            Text(
                if (post.reportCount == 1) "1 report" else "${post.reportCount} reports",
                style = RvType.captionStrong, color = Rv.RedText,
            )
            post.reasons.filter { it.isNotBlank() }.take(5).forEach { reason ->
                Text("“${reason.trim()}”", style = RvType.caption, color = Rv.TextMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            RvButton(
                "Unhide",
                onClick = onUnhide,
                modifier = Modifier.padding(top = RvSpace.xs),
                variant = RvButtonVariant.Outline,
                size = RvButtonSize.Small,
                fillWidth = false,
                loading = busy,
                contentDescription = "Unhide the post by ${post.author.name}",
            )
        }
    }
}
