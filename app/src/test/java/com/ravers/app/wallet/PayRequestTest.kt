package com.ravers.app.wallet

import com.ravers.app.features.wallet.PayRequestAction.Drop
import com.ravers.app.features.wallet.PayRequestAction.Push
import com.ravers.app.features.wallet.PayRequestAction.Wait
import com.ravers.app.features.wallet.payRequestAction
import org.junit.Assert.assertEquals
import org.junit.Test

class PayRequestTest {
    @Test fun `no request waits`() = assertEquals(Wait, payRequestAction(false, true, true, false))

    @Test fun `visible wallet pushes pay`() = assertEquals(Push, payRequestAction(true, true, true, false))

    @Test fun `never pushes pay twice`() = assertEquals(Drop, payRequestAction(true, true, true, true))

    @Test fun `waits for flags then drops when wallet is off`() {
        assertEquals(Wait, payRequestAction(true, false, false, false))
        assertEquals(Drop, payRequestAction(true, false, true, false))
    }
}
