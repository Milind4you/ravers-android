package com.ravers.app.feedback

import com.ravers.app.core.wallet.FailureKind
import com.ravers.app.core.wallet.WalletJson
import com.ravers.app.core.wallet.WalletResult
import com.ravers.app.features.feedback.FeedbackChange
import com.ravers.app.features.feedback.FeedbackDraft
import com.ravers.app.features.feedback.FeedbackInbox
import com.ravers.app.features.feedback.FeedbackInboxStore
import com.ravers.app.features.feedback.FeedbackItem
import com.ravers.app.features.feedback.FeedbackMine
import com.ravers.app.features.feedback.FeedbackReply
import com.ravers.app.features.feedback.FeedbackServicing
import com.ravers.app.features.feedback.FeedbackStatus
import com.ravers.app.features.feedback.FeedbackStore
import com.ravers.app.features.feedback.FeedbackTopic
import com.ravers.app.features.feedback.feedbackRowLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Send feedback and the super admins' inbox. The same rules as iOS FeedbackTests. */
class FeedbackTest {
    private val down = WalletResult.Failure(FailureKind.Network)

    private class Fake : FeedbackServicing {
        val sent = mutableListOf<FeedbackDraft>()
        val changes = mutableListOf<FeedbackChange>()
        val asked = mutableListOf<String>()
        var answer: WalletResult<FeedbackReply> = WalletResult.Approved(FeedbackReply(ok = true))
        var past: WalletResult<FeedbackMine> = WalletResult.Approved(FeedbackMine(ok = true))
        var inbox: suspend (String) -> WalletResult<FeedbackInbox> = { WalletResult.Approved(FeedbackInbox(ok = true)) }
        override suspend fun submit(draft: FeedbackDraft) = answer.also { sent += draft }
        override suspend fun mine() = past
        override suspend fun list(status: String): WalletResult<FeedbackInbox> { asked += status; return inbox(status) }
        override suspend fun update(change: FeedbackChange) = answer.also { changes += change }
    }

    private fun item(id: String, status: String = "new") = FeedbackItem(id = id, category = "app", message = "Made up", status = status)
    private fun inbox(new: Int, vararg items: FeedbackItem) =
        WalletResult.Approved(FeedbackInbox(ok = true, counts = mapOf("new" to new, "in_progress" to 2, "resolved" to 3), items = items.toList()))
    private fun store(fake: Fake) = FeedbackStore(fake, appVersion = "Android 1.37", device = "Test phone")

    @Test fun asksForATopicAndARealMessage() = runBlocking {
        val fake = Fake()
        val s = store(fake)
        assertFalse(s.submit())
        assertEquals("Pick a topic first.", s.problem)
        s.topic = FeedbackTopic.App
        s.message = "  hey "
        assertFalse(s.submit())
        assertEquals("Write at least 5 characters.", s.problem)
        s.message = "a".repeat(2001)
        assertFalse(s.submit())
        assertEquals("Keep it under 2,000 characters.", s.problem)
        assertTrue(fake.sent.isEmpty())
    }

    @Test fun sendsTheTrimmedMessageAndClearsTheForm() = runBlocking {
        val fake = Fake()
        val s = store(fake).apply { topic = FeedbackTopic.Party; rating = 5; message = "  Great lights  " }
        assertTrue(s.submit())
        assertEquals(FeedbackDraft("party", "Great lights", 5, "Android 1.37", "Test phone"), fake.sent.single())
        assertEquals("", s.message)
        assertNull(s.topic)
        assertNull(s.rating)
        assertNull(s.problem)
    }

    @Test fun keepsTheMessageWhenItCannotBeSent() = runBlocking {
        val fake = Fake().apply { answer = WalletResult.Approved(FeedbackReply(ok = false, code = "RATE_LIMITED")) }
        val s = store(fake).apply { topic = FeedbackTopic.App; message = "Hello there" }
        assertFalse(s.submit())
        assertEquals("Hello there", s.message)
        assertEquals("You've sent 10 messages today. Try again tomorrow.", s.problem)
        fake.answer = down
        assertFalse(s.submit())
        assertEquals("Hello there", s.message)
        assertEquals("Couldn't send it. Check your connection and try again.", s.problem)
    }

    @Test fun aFailedRefreshKeepsPastFeedback() = runBlocking {
        val fake = Fake().apply { past = WalletResult.Approved(FeedbackMine(ok = true, items = listOf(item("a")))) }
        val s = store(fake)
        s.loadMine()
        assertEquals(1, s.mine?.size)
        fake.past = down
        s.loadMine()
        assertEquals(1, s.mine?.size)
        assertNotNull(s.loadProblem)
    }

    @Test fun inboxLoadsOneListAndTheCounts() = runBlocking {
        val fake = Fake().apply { inbox = { inbox(1, item("a")) } }
        val s = FeedbackInboxStore(fake)
        s.refresh()
        assertEquals(listOf("new"), fake.asked)
        assertEquals(1, s.newCount)
        s.show(FeedbackStatus.Resolved)
        assertNull(s.items)
        s.refresh()
        assertEquals(listOf("new", "resolved"), fake.asked)
    }

    /** Somebody switches the list while the old one is still loading. */
    @Test fun aLateAnswerForAnotherListIsDropped() = runBlocking {
        val fake = Fake().apply {
            inbox = { if (it == "new") { delay(100); inbox(1, item("old")) } else inbox(1, item("right", "resolved")) }
        }
        val s = FeedbackInboxStore(fake)
        val slow = launch { s.refresh() }
        delay(20)
        s.show(FeedbackStatus.Resolved)
        s.refresh()
        slow.join()
        assertEquals(listOf("right"), s.items?.map { it.id })
    }

    @Test fun aReplyMovesNewFeedbackToInProgress() = runBlocking {
        val fake = Fake().apply { inbox = { inbox(1, item("a")) } }
        val s = FeedbackInboxStore(fake)
        assertNull(s.reply(item("a"), "  Thanks! "))
        assertEquals(FeedbackChange("a", "in_progress", "Thanks!"), fake.changes.last())
        assertNull(s.reply(item("b", "resolved"), "Done"))
        assertEquals(FeedbackChange("b", "resolved", "Done"), fake.changes.last())
        assertNull(s.move(item("a"), FeedbackStatus.Resolved))
        assertEquals("the reply stays as it is", FeedbackChange("a", "resolved", null), fake.changes.last())
        assertEquals("Write a reply first.", s.reply(item("a"), "   "))
        assertEquals(3, fake.changes.size)
    }

    @Test fun aRefusedChangeSaysWhy() = runBlocking {
        val fake = Fake().apply { answer = WalletResult.Approved(FeedbackReply(ok = false, code = "NOT_ADMIN")) }
        assertEquals("Only super admins can use the feedback inbox.", FeedbackInboxStore(fake).move(item("a"), FeedbackStatus.Resolved))
        fake.answer = down
        assertEquals("Couldn't save it. Check your connection and try again.", FeedbackInboxStore(fake).move(item("a"), FeedbackStatus.Resolved))
    }

    @Test fun theProfileRowSaysHowManyAreNew() {
        assertEquals("What people told us", feedbackRowLine(null))
        assertEquals("Nothing new", feedbackRowLine(0))
        assertEquals("1 new message", feedbackRowLine(1))
        assertEquals("4 new messages", feedbackRowLine(4))
    }

    /** The answer looks the way the server's functions write it, with the names the server expects back. */
    @Test fun readsAndWritesTheServersWords() {
        val body = """{"ok":true,"counts":{"new":1,"in_progress":0,"resolved":0},"items":[{"id":"a","category":"ticket","message":"Hi all","rating":null,
            "status":"new","reply":null,"replied_at":null,"created_at":"2026-12-23T10:00:00.123456+00:00","app_version":"1.37","device":"Phone",
            "user_id":"u","user_name":"Test Person","user_email":"test@example.com","ticket_id":"t","ticket":{"party":"sunset party","pass":"GA",
            "quantity":1,"total":998,"status":"active","payment_status":"paid"},"order_id":null,"order":null}]}"""
        val it = WalletJson.decodeFromString(FeedbackInbox.serializer(), body).items.single()
        assertEquals("test@example.com", it.userEmail)
        assertEquals("GA, Sunset Party", it.about)
        assertNotNull(it.time)
        assertEquals(
            """{"p_category":"app","p_message":"Hello","p_app_version":"1","p_device":"d"}""",
            WalletJson.encodeToString(FeedbackDraft.serializer(), FeedbackDraft("app", "Hello", null, "1", "d")),
        )
        assertEquals(
            """{"p_id":"a","p_status":"resolved"}""",
            WalletJson.encodeToString(FeedbackChange.serializer(), FeedbackChange("a", "resolved", null)),
        )
    }
}
