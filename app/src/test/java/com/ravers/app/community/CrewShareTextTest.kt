package com.ravers.app.community

import com.ravers.app.core.components.ShareCopy
import com.ravers.app.features.community.crewShareText
import com.ravers.app.features.community.groupShareText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The "Bring your crew" share card: your group invite when you have one, the app line otherwise. */
class CrewShareTextTest {
    @Test fun withInvite_sendsTheGroupInvite() = assertEquals(
        groupShareText("Void Frequency", "EC80F4"),
        crewShareText("Void Frequency", "EC80F4", ShareCopy.message),
    )

    @Test fun noInvite_sendsTheAppLine() =
        assertEquals(ShareCopy.message, crewShareText("Void Frequency", null, ShareCopy.message))

    @Test fun blankInvite_sendsTheAppLine() =
        assertEquals(ShareCopy.message, crewShareText("Void Frequency", "  ", ShareCopy.message))

    @Test fun noParty_sendsTheAppLine() =
        assertEquals(ShareCopy.message, crewShareText(null, "EC80F4", ShareCopy.message))

    @Test fun appLine_hasNoDashesOrLink() {
        assertFalse(ShareCopy.message.contains('—') || ShareCopy.message.contains('–'))
        assertFalse(ShareCopy.message.contains("://"))
    }
}
