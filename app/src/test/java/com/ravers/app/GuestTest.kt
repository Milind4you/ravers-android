package com.ravers.app

import com.ravers.app.app.AppTab
import com.ravers.app.app.GuestGate
import com.ravers.app.app.Navigator
import com.ravers.app.app.Route
import com.ravers.app.app.guestCanOpen
import com.ravers.app.features.party.curatedEvents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestTest {
    private val party = Route.EventDetail(curatedEvents().first())

    @Test fun onlyPartyAndShopAreOpenSignedOut() {
        assertEquals(listOf(AppTab.Party, AppTab.Home), AppTab.entries.filter { guestCanOpen(it) })
    }

    @Test fun partyPagesOpenAndPrivatePagesDoNot() {
        assertTrue(guestCanOpen(party))
        listOf(Route.Vault(), Route.WalletPay, Route.EditProfile, Route.MatchesInbox, Route.Crews("p"), Route.JoinGroup("c"), Route.PartyEditor(null))
            .forEach { assertFalse("$it", guestCanOpen(it)) }
    }

    @Test fun aRefusedPageIsNotPushed() {
        val asked = mutableListOf<Route>()
        val nav = Navigator { route -> guestCanOpen(route).also { if (!it) asked += route } }
        nav.push(party)
        nav.push(Route.WalletPay)
        assertEquals(listOf<Route>(party), nav.stack)
        assertEquals(listOf<Route>(Route.WalletPay), asked)
    }

    @Test fun askingOpensSignInAndBackClosesIt() {
        val gate = GuestGate()
        assertFalse(gate.asked)
        gate.ask()
        assertTrue(gate.asked)
        gate.dismiss()
        assertFalse(gate.asked)
    }
}
