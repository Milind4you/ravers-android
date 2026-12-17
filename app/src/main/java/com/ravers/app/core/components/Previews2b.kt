package com.ravers.app.core.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType

// Dark, 360dp-wide previews of every 2b component (docs/design-system-2b.md).

private const val BLACK = 0xFF000000

@Composable
private fun Frame(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Rv.Background)
            .padding(RvSpace.gutter),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
        content = content,
    )
}

@Preview(name = "Buttons", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewButtons() = Frame {
    RvButton("Get passes", {})
    RvButton("Share", {}, variant = RvButtonVariant.Secondary, leadingSymbol = "rv.share")
    RvButton("View lineup", {}, variant = RvButtonVariant.Outline)
    RvButton("Not now", {}, variant = RvButtonVariant.Ghost)
    RvButton("Cancel pass", {}, variant = RvButtonVariant.Destructive)
    RvButton("Get passes", {}, enabled = false, disabledReason = "Choose a pass first")
    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        RvButton("Share", {}, variant = RvButtonVariant.Secondary, size = RvButtonSize.Small, leadingSymbol = "rv.share", fillWidth = false)
        RvButton("Follow", {}, variant = RvButtonVariant.Outline, size = RvButtonSize.Small, fillWidth = false)
        RvButton("Book", {}, size = RvButtonSize.Small, fillWidth = false)
    }
}

@Preview(name = "Cards", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewCards() = Frame {
    RvCard(Modifier.fillMaxWidth(), onClick = {}) {
        RvEyebrow("Tonight")
        Text("Void Frequency", style = RvType.displayM, color = Rv.Text, modifier = Modifier.padding(top = RvSpace.s))
        Text("Kitty Su, Bengaluru", style = RvType.label, color = Rv.TextMuted)
    }
    RvCard(Modifier.fillMaxWidth(), filled = true) {
        Text("Filled card", style = RvType.title, color = Rv.Text)
        Text("For sheets, dialogs, the membership card and the next-pass strip.", style = RvType.label, color = Rv.TextMuted)
    }
}

@Preview(name = "Eyebrow and section header", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewHeads() = Frame {
    RvEyebrow("RAVERS.IN")
    RvEyebrow("This weekend", dot = false)
    RvSectionHeader("Our crew", actionLabel = "See all", onAction = {})
    RvSectionHeader("A section title long enough to need a second line before the action", actionLabel = "See all", onAction = {})
    RvSectionHeader("Team", subtitle = "Payments taken and guests let in by each member.")
    RvEyebrow("Pending", dot = false, color = Rv.TextMuted)
}

@Preview(name = "Segmented and live tag, 200% font", widthDp = 360, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewSegmentedLarge() = Frame {
    RvSegmented(listOf("Swipe", "Nearby", "Community"), selectedIndex = 2, onSelect = {})
    RvSegmented(listOf("Cart", "Passes", "Orders", "Tokens"), selectedIndex = 1, onSelect = {})
    RvSegmented(listOf("Today", "Tomorrow", "This weekend"), selectedIndex = 0, onSelect = {})
    RvTag("Tonight", dot = true, contentDescription = "Tonight, on now")
}

@Preview(name = "Header controls and tags", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewHeaderControls() = Frame {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        RvOutlinedPill("1,240", onClick = {}, contentDescription = "1,240 Rave Tokens left")
        RvHeaderIconButton(RvIcons.Save, "Saved", {})
        RvHeaderIconButton(RvIcons.Cart, "Cart", {}, dot = true, dotDescription = "2 items")
        RvHeaderIconButton(RvIcons.Settings, "Settings", {})
    }
    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        RvTag("Beta")
        RvTag("New")
        RvTag("Soon")
    }
}

@Composable
private fun FeatureRows() = Frame {
    RvFeatureRow(RvIcons.SendNearby, "Nearby", "See who is at the same party right now.", {}, tag = "Soon")
    RvFeatureRow(RvIcons.Party, "Host a rave", "Run your own night on RAVERS.", {})
    RvFeatureRow(RvIcons.Qr, "Your passes", "Every pass you hold, ready at the door.", {})
}

@Preview(name = "Feature rows", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewFeatureRows() = FeatureRows()

@Preview(name = "Feature rows, 200% font", widthDp = 360, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewFeatureRowsLargeFont() = FeatureRows()

@Preview(name = "Share card", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewShareCard() = Frame {
    RvShareCard(ShareCopy.eyebrow, ShareCopy.headline, ShareCopy.body, ShareCopy.prompt, onShare = {})
}

@Preview(name = "Sign-off, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewSignOff() {
    Column(
        Modifier
            .fillMaxSize()
            .background(Rv.Background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = RvSpace.gutter),
    ) {
        RvShareCard(ShareCopy.eyebrow, ShareCopy.headline, ShareCopy.body, ShareCopy.prompt, onShare = {}, modifier = Modifier.padding(top = RvSpace.l))
        RvSignOff(SignOffCopy.lines, SignOffCopy.tagline)
    }
}

@Preview(name = "Icons, outline and filled", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewIcons() = Frame {
    IconRow(listOf(RvIcons.Party, RvIcons.Partner, RvIcons.Shop, RvIcons.Vault, RvIcons.Profile), Rv.TextDim)
    IconRow(listOf(RvIcons.PartyFilled, RvIcons.PartnerFilled, RvIcons.ShopFilled, RvIcons.VaultFilled, RvIcons.ProfileFilled), Rv.Text)
    IconRow(listOf(RvIcons.Settings, RvIcons.Cart, RvIcons.Save, RvIcons.Heart), Rv.Text)
}

@Composable
private fun IconRow(icons: List<ImageVector>, tint: androidx.compose.ui.graphics.Color) =
    Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.xl)) {
        icons.forEach { Icon(it, null, tint = tint, modifier = Modifier.size(24.dp)) }
    }

@Composable
private fun RootTopBars() = Column(Modifier.fillMaxWidth().background(Rv.Background)) {
    // A 40-character city: the context line ends in an ellipsis, the pill keeps its 48 touch.
    RvRootTopBar(
        "Parties",
        contextLine = ContextLine("Thiruvananthapuram and Kanyakumari Coast", onClick = {}, clickLabel = "Change city"),
    ) { RvTokenPill(1240) }
    RvRootTopBar("Shop") {
        RvHeaderIconButton(RvIcons.Save, "Wishlist", {})
        RvHeaderIconButton(RvIcons.Cart, "Cart", {}, dot = true, dotDescription = "2 items")
    }
    RvRootTopBar("Partner") { RvHeaderIconButton(RvIcons.Profile, "Your profile", {}) }
    RvRootTopBar("Profile") { RvHeaderIconButton(RvIcons.Settings, "Accounts and settings", {}) }
}

@Preview(name = "Root top bars", widthDp = 360, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewRootTopBars() = RootTopBars()

@Preview(name = "Root top bars, 200% font", widthDp = 360, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewRootTopBarsLargeFont() = RootTopBars()
