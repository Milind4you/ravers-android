package com.ravers.app.walletcore

import com.ravers.app.core.wallet.CheckInReply
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.features.organizer.CheckInLook
import com.ravers.app.features.organizer.checkInLook
import com.ravers.app.features.organizer.peopleLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Door check-in (202611260021 ticket_check_in). */
class CheckInTest {
    @Test fun anOkScanLetsInThePassQuantity() {
        val reply = WalletJson.decodeFromString(CheckInReply.serializer(),
            """{"ok":true,"pass":"Phase 1","holder":"Romii","quantity":3,"admitted":3,"expected":7}""")
        assertEquals(CheckInLook.Admit(3, "Phase 1", "Romii"), checkInLook(reply))
        assertEquals(7, reply.expected)
    }

    @Test fun refusalsSayWhy() {
        val used = checkInLook(CheckInReply(ok = false, code = "ALREADY_USED", quantity = 2, pass = "GA", usedAt = "2026-11-26T15:30:00Z"))
        assertTrue(used is CheckInLook.Refuse && used.title == "ALREADY USED" && used.detail!!.contains("admits 2 people"))
        assertEquals("WRONG PARTY", (checkInLook(CheckInReply(ok = false, code = "WRONG_PARTY", party = "Void")) as CheckInLook.Refuse).title)
        assertEquals("NOT PAID", (checkInLook(CheckInReply(ok = false, code = "NOT_PAID")) as CheckInLook.Refuse).title)
        assertEquals("NOT A PASS", (checkInLook(CheckInReply(ok = false, code = "NOT_FOUND")) as CheckInLook.Refuse).title)
    }

    @Test fun peopleLabels() {
        assertEquals("1 PERSON", peopleLabel(1))
        assertEquals("4 PEOPLE", peopleLabel(4))
    }
}
