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

// Partner previews (direction 3 on 2b). Black, 360dp wide.

private const val BLACK = 0xFF000000

/** Partner top: the bar, the Swipe / Community switch under it, and the quiet Nearby Soon line that sits under the deck. */
@Preview(name = "Partner switch and Nearby line", widthDp = 360, heightDp = 400, showBackground = true, backgroundColor = BLACK)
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
        NearbySoonRow(Modifier.padding(horizontal = RvSpace.gutter, vertical = RvSpace.m))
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
