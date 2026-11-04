package com.ravers.app

import com.ravers.app.app.Navigator
import com.ravers.app.app.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigatorTest {
    @Test fun pushAndPop() {
        val nav = Navigator()
        nav.push(Route.HelpSupport)
        nav.push(Route.AccountSettings)
        assertEquals(listOf(Route.HelpSupport, Route.AccountSettings), nav.stack)
        nav.pop()
        assertEquals(listOf(Route.HelpSupport), nav.stack)
        nav.popToRoot()
        assertTrue(nav.stack.isEmpty())
        nav.pop() // popping an empty stack is a no-op
        assertTrue(nav.entries.isEmpty())
    }

    @Test fun reopeningTheSameRouteGetsAFreshEntry() {
        // Saved screen state is keyed by entry id, so the same route pushed again
        // must not inherit the popped entry's state.
        val nav = Navigator()
        nav.push(Route.EditProfile)
        val first = nav.entries.last().id
        nav.pop()
        nav.push(Route.EditProfile)
        assertNotEquals(first, nav.entries.last().id)
    }
}
