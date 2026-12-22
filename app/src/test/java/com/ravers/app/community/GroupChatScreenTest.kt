package com.ravers.app.community

import android.media.AudioManager
import com.ravers.app.core.components.RvIcons
import com.ravers.app.features.community.ChatBanner
import com.ravers.app.features.community.LOCATION_SYMBOL
import com.ravers.app.features.community.chatBanners
import com.ravers.app.features.community.groupWarning
import com.ravers.app.features.community.offline.SharedPhoto
import com.ravers.app.features.community.offline.recordingInterrupted
import com.ravers.app.features.community.pinNote
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the group chat shows above the messages, and icons that must not be mistaken for each other. */
class GroupChatScreenTest {
    @Test fun anOlderNoticeNeverHidesANewProblem() {
        assertEquals(
            listOf(ChatBanner.Notice("stopped"), ChatBanner.Problem("microphone")),
            chatBanners(notice = "stopped", problem = "microphone", loadError = null),
        )
        assertEquals(
            listOf(ChatBanner.Notice("stopped"), ChatBanner.LoadError("no signal")),
            chatBanners("stopped", null, "no signal"),
        )
    }

    @Test fun aProblemIsShownBeforeALoadError() {
        assertEquals(listOf(ChatBanner.Problem("microphone")), chatBanners(null, "microphone", "no signal"))
        assertEquals(listOf(ChatBanner.LoadError("no signal")), chatBanners(null, null, "no signal"))
        assertEquals(emptyList<ChatBanner>(), chatBanners(null, null, null))
    }

    @Test fun locationDoesNotLookLikeSend() {
        assertNotEquals(RvIcons.of("paperplane.fill"), RvIcons.of(LOCATION_SYMBOL))
    }

    @Test fun aPhoneInTheListIsNotTheCallIcon() {
        assertNotEquals(RvIcons.of("phone"), RvIcons.of("iphone"))
        assertNotEquals("the dot for unknown names", RvIcons.of("no such symbol"), RvIcons.of("iphone"))
    }

    @Test fun onlyTicketChatsWarnAboutPaying() {
        assertEquals("Check the ticket before you pay. Never pay a stranger in advance.", groupWarning("ticket"))
        for (kind in listOf("ride", "crew", "squad", "")) assertNull(kind, groupWarning(kind))
    }

    @Test fun aPinSaysHowCloseItIs() {
        assertEquals("within 8 m", pinNote("within 8 m"))
        assertEquals("Tap to see on the map", pinNote(""))
    }

    @Test fun aCallStopsTheRecording() {
        val normal = AudioManager.MODE_NORMAL
        assertFalse(recordingInterrupted(normal, normal, silenced = false))
        for (call in listOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION))
            assertTrue("mode $call", recordingInterrupted(normal, call, silenced = false))
        assertTrue("another app took the microphone", recordingInterrupted(normal, normal, silenced = true))
        assertTrue("answered while it rang", recordingInterrupted(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, silenced = false))
        // A mode another app left on, or a call that ends, is no reason to stop.
        assertFalse(recordingInterrupted(AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_IN_COMMUNICATION, silenced = false))
        assertFalse(recordingInterrupted(AudioManager.MODE_IN_CALL, normal, silenced = false))
    }

    @get:Rule val folder = TemporaryFolder()

    @Test fun sharingAPhotoKeepsOneCopyAtMost() {
        val dir = java.io.File(folder.root, "shared")
        SharedPhoto.write(dir, "a", byteArrayOf(1, 2))
        val second = SharedPhoto.write(dir, "b", byteArrayOf(3))
        assertEquals(listOf(second), dir.listFiles()!!.toList())
        assertArrayEquals(byteArrayOf(3), second.readBytes())
        SharedPhoto.clear(dir)
        assertEquals(0, dir.listFiles()!!.size)
    }
}
