package com.ravers.app.app

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsModifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bar is icon only, so each tab's TalkBack text carries its name and cart count, and its
 * semantics carry the Tab role and selected state (said once each by TalkBack).
 */
class TabBarTest {

    @Test fun tabWithBadgeReadsNameAndItemCount() {
        assertEquals("Vault, 1 item", tabContentDescription(AppTab.Vault, 1))
    }

    @Test fun badgeIsPluralisedAsItems() {
        assertEquals("Vault, 3 items", tabContentDescription(AppTab.Vault, 3))
    }

    @Test fun tabWithoutBadgeReadsNameOnly() {
        assertEquals("Party", tabContentDescription(AppTab.Party, 0))
    }

    @Test fun tonightDotIsSpoken() {
        assertEquals("Vault, pass tonight", tabContentDescription(AppTab.Vault, 0, tonight = true))
    }

    @Test fun shopTabReadsItsVisibleNameNotTheEnumName() {
        assertEquals("Shop", tabContentDescription(AppTab.Home, 0))
    }

    @Test fun descriptionNeverRepeatsRoleOrState() {
        AppTab.entries.forEach { tab ->
            val text = tabContentDescription(tab, 2, tonight = true).lowercase()
            assertFalse(text, Regex("\\b(tab|selected)\\b").containsMatchIn(text))
        }
    }

    @Suppress("DEPRECATION")
    @Test fun semanticsCarryTabRoleSelectedStateAndOneDescription() {
        val config = Modifier.tabSemantics(AppTab.Vault, selected = true, badge = 1, tonight = false)
            .foldIn<SemanticsConfiguration?>(null) { acc, e -> acc ?: (e as? SemanticsModifier)?.semanticsConfiguration }!!
        assertEquals(Role.Tab, config[SemanticsProperties.Role])
        assertTrue(config[SemanticsProperties.Selected])
        assertEquals(listOf("Vault, 1 item"), config[SemanticsProperties.ContentDescription])
        assertTrue(config.isClearingSemantics)
    }

    @Suppress("DEPRECATION")
    @Test fun unselectedTabSaysNotSelected() {
        val config = Modifier.tabSemantics(AppTab.Party, selected = false, badge = 0, tonight = false)
            .foldIn<SemanticsConfiguration?>(null) { acc, e -> acc ?: (e as? SemanticsModifier)?.semanticsConfiguration }!!
        assertFalse(config[SemanticsProperties.Selected])
    }

    @Test fun selectedTabsUseTheFilledIcon() {
        AppTab.entries.forEach { assertEquals("${it.symbol}.fill", it.selectedSymbol) }
    }

    @Test fun insetEstimateIsGestureInsetPlusGapPlus80Capsule() {
        assertEquals(24.dp + 8.dp + 80.dp, tabBarInsetEstimate(24.dp))
    }
}
