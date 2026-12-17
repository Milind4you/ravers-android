package com.ravers.app.core.components

import androidx.compose.ui.graphics.Color
import com.ravers.app.core.theme.Rv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Components2bTest {

    // ── Segmented control: wrap at spaces, shrink a word rather than break it ──

    @Test fun segmentOneLineFits() {
        assertFalse(segmentLabelNeedsShrink("Community", listOf(9), overflow = false))
    }

    @Test fun segmentWrapAtSpaceIsFine() {
        // "This " | "weekend": the first line ends after the space.
        assertFalse(segmentLabelNeedsShrink("This weekend", listOf(5, 12), overflow = false))
    }

    @Test fun segmentWordBrokenMidWayShrinks() {
        // "Commu" | "nity"
        assertTrue(segmentLabelNeedsShrink("Community", listOf(5, 9), overflow = false))
    }

    @Test fun segmentOverflowShrinks() {
        assertTrue(segmentLabelNeedsShrink("Passes", listOf(6), overflow = true))
    }

    // ── Buttons ──

    @Test fun primaryIsRedPillWithInkLabel() {
        val c = buttonColors(RvButtonVariant.Primary, pressed = false)
        assertEquals(Rv.ButtonRed, c.fill)
        assertEquals(Rv.Ink, c.label)
        assertNull(c.ring)
    }

    @Test fun secondaryIsBonePillWithInkLabel() {
        val c = buttonColors(RvButtonVariant.Secondary, pressed = false)
        assertEquals(Rv.Bone, c.fill)
        assertEquals(Rv.Ink, c.label)
    }

    @Test fun secondaryPressedDimsToMuted() {
        assertEquals(Rv.Muted, buttonColors(RvButtonVariant.Secondary, pressed = true).fill)
    }

    @Test fun outlineIsTransparentWithHairline14Ring() {
        val c = buttonColors(RvButtonVariant.Outline, pressed = false)
        assertEquals(Color.Transparent, c.fill)
        assertEquals(Rv.Hairline14, c.ring)
        assertEquals(Rv.Bone, c.label)
    }

    @Test fun noVariantUsesRedForSelectionOrFillExceptPrimary() {
        RvButtonVariant.entries.filter { it != RvButtonVariant.Primary }.forEach {
            val fill = buttonColors(it, pressed = false).fill
            assertTrue("$it must not fill red", fill != Rv.ButtonRed && fill != Rv.Red)
        }
    }

    // ── Press scale ──

    @Test fun pressScaleIs098WhenPressed() = assertEquals(0.98f, pressScale(pressed = true, reduced = false))

    @Test fun pressScaleIsStaticUnderReducedMotion() = assertEquals(1f, pressScale(pressed = true, reduced = true))

    @Test fun pressScaleIsOneAtRest() = assertEquals(1f, pressScale(pressed = false, reduced = false))

    // ── Copy ──

    private val allCopy: List<String>
        get() = SignOffCopy.lines + SignOffCopy.tagline +
            listOf(ShareCopy.eyebrow, ShareCopy.headline, ShareCopy.body, ShareCopy.prompt)

    @Test fun signOffHasThreeLines() = assertEquals(3, SignOffCopy.lines.size)

    @Test fun copyHasNoEmOrEnDashes() {
        allCopy.forEach {
            assertFalse("em dash in \"$it\"", it.contains('—'))
            assertFalse("en dash in \"$it\"", it.contains('–'))
        }
    }

    @Test fun shareCopyMatchesSpecDraft() {
        assertEquals("RAVERS.IN", ShareCopy.eyebrow)
        assertEquals("Bring your crew", ShareCopy.headline)
    }

    // ── Icons ──

    @Test fun newIconsAreOnThe24Grid() {
        listOf(
            RvIcons.Settings, RvIcons.Cart, RvIcons.Heart,
            RvIcons.PartyFilled, RvIcons.PartnerFilled, RvIcons.ShopFilled, RvIcons.VaultFilled, RvIcons.ProfileFilled,
        ).forEach {
            assertEquals(24f, it.viewportWidth)
            assertEquals(24f, it.viewportHeight)
        }
    }
}
