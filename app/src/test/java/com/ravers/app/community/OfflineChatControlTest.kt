package com.ravers.app.community

import com.ravers.app.features.community.offline.GroupLink
import com.ravers.app.features.community.offline.KeepOn
import com.ravers.app.features.community.offline.MeshPlan
import com.ravers.app.features.community.offline.StopReason
import com.ravers.app.features.community.offline.groupLink
import com.ravers.app.features.community.offline.meshPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When Bluetooth runs, how long the switch lasts and what the chat says about it. */
class OfflineChatControlTest {
    private fun plan(keep: Boolean, chat: Boolean, online: Boolean, ready: Boolean = true, allowed: Boolean = true) =
        meshPlan(keep, chat, online, ready, allowed)

    @Test fun switchKeepsBluetoothOnWithTheChatClosed() {
        assertEquals(MeshPlan.On, plan(keep = true, chat = false, online = false))
        assertEquals(MeshPlan.Waiting, plan(keep = true, chat = false, online = true))
        assertEquals(MeshPlan.Waiting, plan(keep = true, chat = true, online = true))
    }

    @Test fun withoutTheSwitchOnlyAnOpenChatUsesBluetooth() {
        assertEquals(MeshPlan.On, plan(keep = false, chat = true, online = false))
        assertEquals(MeshPlan.Off, plan(keep = false, chat = false, online = false))
        assertEquals(MeshPlan.Off, plan(keep = false, chat = true, online = true))
    }

    @Test fun nothingRunsWithoutAKeyOrPermission() {
        assertEquals(MeshPlan.Off, plan(true, true, false, ready = false))
        assertEquals(MeshPlan.Off, plan(true, true, false, allowed = false))
    }

    @Test fun theSwitchLastsTwelveHours() {
        val on = KeepOn(untilMs = 1_000 + KeepOn.LASTS_MS, running = true)
        assertTrue(on.active(1_000))
        assertFalse(on.active(1_000 + KeepOn.LASTS_MS))
        assertEquals(StopReason.TimeUp, on.reopened(1_000 + KeepOn.LASTS_MS, alive = false))
    }

    @Test fun saysWhenThePhoneClosedIt() {
        val on = KeepOn(untilMs = 5_000, running = true)
        assertEquals(StopReason.Closed, on.reopened(1_000, alive = false))
        assertEquals(StopReason.None, on.reopened(1_000, alive = true))
        // Turned on but never started, or turned off: nothing to say.
        assertEquals(StopReason.None, KeepOn(untilMs = 5_000).reopened(1_000, alive = false))
        assertEquals(StopReason.None, KeepOn().reopened(1_000, alive = false))
    }

    @Test fun theChatSaysHowMessagesTravel() {
        fun link(online: Boolean = false, removed: Boolean = false, key: Boolean = true, allowed: Boolean = true, on: Boolean = true, phones: Int = 0) =
            groupLink(online, removed, key, allowed, on, phones)
        assertEquals("Online", link(online = true, key = false).title)
        assertEquals(GroupLink.Removed, link(removed = true, key = false))
        assertEquals(GroupLink.NoKey, link(key = false, allowed = false))
        assertEquals(GroupLink.NotAllowed, link(allowed = false, on = false))
        assertEquals(GroupLink.BluetoothOff, link(on = false))
        assertEquals("1 phone nearby · Bluetooth", link(phones = 1).detail)
        assertEquals("3 phones nearby · Bluetooth", link(phones = 3).detail)
        assertEquals("Messages send when a member is in range or internet is back", link().detail)
    }
}
