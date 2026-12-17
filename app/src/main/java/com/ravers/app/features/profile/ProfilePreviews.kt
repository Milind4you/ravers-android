package com.ravers.app.features.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Security
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.ravers.app.app.AppTab
import com.ravers.app.app.BarBottomGap
import com.ravers.app.app.BarHeight
import com.ravers.app.app.FluidTabBar
import com.ravers.app.core.components.LocalTabBarInset
import com.ravers.app.core.components.RvFeatureRow
import com.ravers.app.core.components.RvHeaderIconButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvListRow
import com.ravers.app.core.components.RvMenuCard
import com.ravers.app.core.components.RvRootTopBar
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.features.auth.AgeGateStore
import com.ravers.app.features.auth.AgeGateView
import com.ravers.app.features.auth.AgeResult
import com.ravers.app.features.auth.AgeServicing
import com.ravers.app.features.auth.AgeStatus
import kotlinx.coroutines.runBlocking

// Profile tab and age gate previews (direction 3 on the 2b look). Black, 360dp wide. Hand-built from the screen's
// own pieces: the real screen reads the session, vault and auth stores, which a preview has none of.

private const val BLACK = 0xFF000000

/**
 * Profile root on a 360 × 640 phone: "Profile" with the settings button, the filled membership
 * card, the outlined stats row, the Edit profile pill, the contact prompt (outlined, eyebrow), then
 * "Make the night" (Host a rave, DJ apply) above Upcoming, then the settings groups. The list pads its end by [LocalTabBarInset].
 */
@Preview(name = "Profile, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewProfile() {
    ProfilePreviewScreen()
}

/** The same screen at 200% font, tall enough to show every block. */
@Preview(name = "Profile, 200% font", widthDp = 360, heightDp = 2600, fontScale = 2f, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewProfileLargeFont() {
    ProfilePreviewScreen()
}

/** Scrolled to Make the night at 360 × 640: Host a rave (Live), DJ application (Pending), then Settings. */
@Preview(name = "Profile make the night, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewProfileFeatures() {
    ProfilePreviewScreen(firstItem = 3)
}

/** Scrolled to the end at 360 × 640: the last settings row clears the floating bar. */
@Preview(name = "Profile end, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewProfileEnd() {
    ProfilePreviewScreen(firstItem = 7)
}

@Composable
private fun ProfilePreviewScreen(firstItem: Int = 0) {
    // No gesture inset in a preview: the bar's inset is its height plus its bottom gap.
    CompositionLocalProvider(LocalTabBarInset provides BarHeight + BarBottomGap) {
        Box(Modifier.fillMaxSize().background(Rv.Background)) {
            val state = androidx.compose.foundation.lazy.rememberLazyListState(firstItem)
            LazyColumn(
                Modifier.fillMaxSize(),
                state = state,
                contentPadding = PaddingValues(bottom = RvSpace.xxxl + LocalTabBarInset.current),
            ) {
                item(key = "header") {
                    RvRootTopBar("Profile") {
                        RvHeaderIconButton(RvIcons.Settings, "Accounts and settings", onClick = {})
                    }
                }
                item(key = "identity") {
                    IdentityCard(
                        name = "Milind Sharma",
                        handle = "milind",
                        city = "Bengaluru",
                        memberSince = "Mar 2025",
                        photo = null,
                        genres = listOf("Techno", "Minimal", "Hard techno"),
                        stats = profileStats(parties = 14, items = 2, crew = 3),
                        onEdit = {},
                    )
                }
                item(key = "contact") {
                    ContactPrompt(
                        contactPromptTitle("me@example.com", "")!!,
                        Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.m),
                        onClick = {},
                    )
                }
                item(key = "make") {
                    Column(
                        Modifier.padding(horizontal = RvSpace.gutter),
                        verticalArrangement = Arrangement.spacedBy(RvSpace.m),
                    ) {
                        RvSectionHeader("Make the night", subtitle = "Throw your own party or play at ours.", bottom = RvSpace.xs)
                        HostRaveRow(isHosting = true, enabled = true, onClick = {})
                        DjApplyFeatureRow(status = "pending", enabled = true, onClick = {})
                    }
                }
                item(key = "settings") {
                    Column(Modifier.padding(horizontal = RvSpace.gutter)) {
                        RvSectionHeader("Settings")
                        RvMenuCard {
                            Disclosure(Icons.Outlined.Security, "Privacy", "Ghost mode, visibility and attendance", false, {}) {}
                            MenuDivider()
                            Disclosure(RvIcons.of("bell"), "Notifications", "Drops, party alerts and sync requests", false, {}) {}
                        }
                    }
                }
                item(key = "menu") {
                    RvMenuCard(Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.m)) {
                        MenuRow("questionmark.circle", "Help & support", "FAQs and how to reach us") {}
                        MenuDivider()
                        RvListRow(title = "Sign out", symbol = "rectangle.portrait.and.arrow.right", showChevron = false, onClick = {})
                    }
                }
            }
            FluidTabBar(
                tabs = AppTab.entries,
                selection = AppTab.Profile,
                onSelect = {},
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** Age gate, date of birth step: eyebrow, Title case Display XL, outlined fields, red Continue pill. */
@Preview(name = "Age gate, 360 x 640", widthDp = 360, heightDp = 640, showBackground = true, backgroundColor = BLACK)
@Composable
private fun PreviewAgeGate() {
    val store = remember {
        AgeGateStore(service = NeedsBirthDate).also { runBlocking { it.refresh() } }
    }
    AgeGateView(store, onSignOut = {})
}

/** A fake age service that has no birth date yet, so the gate shows its form. */
private object NeedsBirthDate : AgeServicing {
    override suspend fun status() = AgeStatus(set = false, adult = false)
    override suspend fun confirm(birthDate: kotlinx.datetime.LocalDate) = AgeResult(ok = false)
}
