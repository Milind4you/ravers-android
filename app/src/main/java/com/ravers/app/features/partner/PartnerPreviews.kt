package com.ravers.app.features.partner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.ravers.app.core.components.RvHeaderIconButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvRootTopBar
import com.ravers.app.core.components.RvSegmented
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.model.RaverProfile
import com.ravers.app.features.partner.nearby.NearbyAccess
import com.ravers.app.features.partner.nearby.NearbyAction
import com.ravers.app.features.partner.nearby.NearbyPartnerCard
import com.ravers.app.features.partner.nearby.NearbyRaver

// Partner previews (direction 3 on 2b). Black, 360dp wide.

private const val BLACK = 0xFF000000

/** Partner top: the bar, the Swipe / Community switch under it, and the Nearby card that sits under the deck. */
@Preview(name = "Partner switch and Nearby line", widthDp = 360, heightDp = 560, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewPartnerSwitch() {
    Column(Modifier.fillMaxWidth().background(Rv.Background).statusBarsPadding()) {
        RvRootTopBar("Partner", logo = true) {
            CrewPill(4) {}
            RvHeaderIconButton(RvIcons.Profile, "Your profile", onClick = {})
        }
        RvSegmented(
            PartnerSection.labels,
            selectedIndex = PartnerSection.Swipe,
            onSelect = {},
            modifier = Modifier.padding(horizontal = RvSpace.gutter).padding(bottom = RvSpace.s),
        )
        val raver = RaverProfile("1", "Asha", 0, 0.0, "", listOf("Techno", "House"), emptyList(), "", "")
        NearbyPartnerCard(
            visible = true, online = false, access = NearbyAccess.Ready, problem = null,
            ravers = listOf(NearbyRaver(raver, true, 0, true), NearbyRaver(raver.copy(id = "2", name = "Bo"), false, 0, false)),
            action = { if (it.verified) NearbyAction.Chat else NearbyAction.Like },
            onVisible = {}, accessButton = "Allow", onAccess = {}, onLike = {}, onChat = {},
            modifier = Modifier.padding(horizontal = RvSpace.gutter, vertical = RvSpace.m),
        )
    }
}

/** The profile nudge above the deck, outlined like a 2b card. */
@Preview(name = "Partner nudge", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewPartnerNudge() {
    Column(Modifier.fillMaxWidth().background(Rv.Background).padding(RvSpace.gutter)) {
        GlassNudge(
            "Complete your profile so other members can swipe on you.",
            symbol = "person",
            actionTitle = "Open profile",
            onAction = {},
        )
    }
}
