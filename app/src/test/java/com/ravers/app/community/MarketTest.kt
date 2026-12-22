package com.ravers.app.community

import com.ravers.app.core.model.CommunityPerson
import com.ravers.app.core.model.CommunityPost
import com.ravers.app.features.community.listingLine
import com.ravers.app.features.community.lostFoundShown
import com.ravers.app.services.CommunityOp
import com.ravers.app.services.CommunityResult
import com.ravers.app.services.LostKind
import com.ravers.app.services.TicketListing
import com.ravers.app.services.decodeList
import com.ravers.app.services.decodeWrapped
import com.ravers.app.services.listingProblem
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketTest {

    @Test fun validListingPasses() {
        assertNull(listingProblem("General", 2, 1200))
        assertNull(listingProblem("General", 1, 0))
    }

    @Test fun listingProblemsMatchServerLimits() {
        assertEquals("tier", listingProblem("  ", 1, 100)?.first)
        assertEquals("tier", listingProblem("x".repeat(41), 1, 100)?.first)
        assertEquals("quantity", listingProblem("GA", null, 100)?.first)
        assertEquals("quantity", listingProblem("GA", 0, 100)?.first)
        assertEquals("quantity", listingProblem("GA", 11, 100)?.first)
        assertEquals("price", listingProblem("GA", 1, null)?.first)
        assertEquals("price", listingProblem("GA", 1, 200_001)?.first)
        assertNull(listingProblem("GA", 10, 200_000))
    }

    @Test fun listingLineReadsNaturally() {
        assertTrue(listingLine(1, 0).startsWith("1 ticket · Free"))
        assertTrue(listingLine(2, 1200).startsWith("2 tickets · "))
        assertTrue(listingLine(2, 1200).endsWith(" each"))
    }

    @Test fun decodesServerListing() {
        val body = """[{"id":"l1","party_id":"p1","party_name":"SIN-1","venue":"V","city":"Mumbai",
            "party_starts_at":"2026-12-20T16:00:00+00:00","tier_name":"GA","quantity":2,"price_each":900,
            "note":"","status":"active","created_at":"2026-12-18T07:00:00.123456+00:00","is_mine":true,
            "seller":{"id":"u1","name":"Asha","avatar_path":null}}]"""
        val l = decodeList<TicketListing>(body).single()
        assertEquals("GA", l.tierName)
        assertEquals(900, l.priceEach)
        assertTrue(l.isMine)
        assertEquals("Asha", l.seller.name)
    }

    @Test fun ownListingMessageIsFriendly() {
        val r = decodeWrapped<String>(CommunityOp.ContactSeller, """{"ok":false,"code":"OWN_LISTING"}""", "id")
        assertEquals("This is your listing.", (r as CommunityResult.Failed).message)
    }

    @Test fun lostFoundFilter() {
        val me = CommunityPerson("u1")
        val t = Instant.parse("2026-12-18T07:00:00Z")
        val posts = listOf(
            CommunityPost(id = "a", kind = "lost", body = "wallet", createdAt = t, author = me),
            CommunityPost(id = "b", kind = "found", body = "phone", createdAt = t, author = me),
        )
        assertEquals(2, lostFoundShown(posts, null).size)
        assertEquals(listOf("a"), lostFoundShown(posts, LostKind.Lost).map { it.id })
        assertEquals(listOf("b"), lostFoundShown(posts, LostKind.Found).map { it.id })
    }
}
