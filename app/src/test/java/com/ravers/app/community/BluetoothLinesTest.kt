package com.ravers.app.community

import com.ravers.app.features.community.withBluetoothLines
import com.ravers.app.features.match.ChatLine
import com.ravers.app.features.match.Delivery
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BluetoothLinesTest {
    private fun line(id: String, at: Long, bt: Boolean = false) =
        ChatLine(id, "text $id", false, "Asha", Instant.fromEpochSeconds(at), delivery = if (bt) Delivery.Nearby else Delivery.Server)

    @Test fun aMessageTheServerAlsoHasIsShownOnce() {
        val shown = withBluetoothLines(listOf(line("a", 10), line("b", 30)), listOf(line("B", 29, true), line("c", 20, true)))
        assertEquals(listOf("a", "c", "b"), shown.map { it.id })
        assertFalse(shown.last().delivery == Delivery.Nearby)
    }

    @Test fun bluetoothOnlyMessagesStay() {
        assertEquals(listOf("c"), withBluetoothLines(emptyList(), listOf(line("c", 20, true))).map { it.id })
    }
}
