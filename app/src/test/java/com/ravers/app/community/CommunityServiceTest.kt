package com.ravers.app.community

import com.ravers.app.core.model.CommunityGroup
import com.ravers.app.core.model.CommunityPost
import com.ravers.app.core.model.GroupMessage
import com.ravers.app.core.model.GroupSummary
import com.ravers.app.core.model.HiddenPost
import com.ravers.app.core.model.RequestStatus
import com.ravers.app.core.model.Ride
import com.ravers.app.core.model.RideKind
import com.ravers.app.core.model.RideMode
import com.ravers.app.core.model.Topic
import com.ravers.app.services.CommunityJson
import com.ravers.app.services.CommunityOp
import com.ravers.app.services.CommunityResult
import com.ravers.app.services.communityMessage
import com.ravers.app.services.decodeList
import com.ravers.app.services.decodeWrapped
import com.ravers.app.services.exceptionCode
import com.ravers.app.services.failureCode
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.ravers.app.services.failureFrom
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertThrows

class CommunityServiceTest {
    private val person = """{"id":"c1eb","name":"Gourav","avatar_path":"c1eb/0E55.jpg"}"""

    @Test fun decodesFeed() {
        val body = """[
          {"id":"51cb","kind":"discussion","party_id":"evt-signal-depth-001","party_name":"SIGNAL DEPTH 001",
           "city":"Mumbai","category":"general","body":"Pooling","created_at":"2026-12-13T21:52:49.650085+00:00",
           "author":$person,"is_mine":true,"likes":0,"liked":false},
          {"id":"52cb","kind":"discussion","party_id":"evt-signal-depth-001","party_name":null,
           "category":"artist","body":"Who plays last?","created_at":"2026-12-13T20:00:00+00:00",
           "author":{"id":"x","name":"Raver","avatar_path":null},"is_mine":false,"likes":3,"liked":true}]"""
        val posts = decodeList<CommunityPost>(body)
        assertEquals(2, posts.size)
        assertTrue(posts[0].isMine)
        assertEquals(0, posts[0].likes)
        assertEquals("c1eb/0E55.jpg", posts[0].author.avatarPath)
        assertEquals(Topic.General, posts[0].topic)
        assertEquals(Topic.Artist, posts[1].topic)
        assertFalse(Topic.chips.contains(Topic.Artist))
        assertNull(posts[1].partyName)
        assertEquals(Instant.parse("2026-12-13T21:52:49.650085Z"), posts[0].createdAt)
    }

    @Test fun topicFromWireFallsBackToGeneral() {
        assertEquals(Topic.General, Topic.fromWire("nonsense"))
        assertEquals(Topic.Venue, Topic.fromWire("venue"))
    }

    @Test fun decodesRides() {
        val body = """[
          {"id":"6181","party_id":"mumbai-party-2026","party_name":"Mumbai Party","venue":"Mumbai","city":"Mumbai",
           "mode":"car","from_area":"Mumbai","depart_at":"2026-12-14T08:48:22+00:00","seats":2,"cost_share":1000,
           "note":"","status":"open","created_at":"2026-12-13T08:00:00+00:00","group_id":"51c9","is_mine":true,
           "driver":$person,"taken":1,"pending":0,"my_request":null},
          {"id":"6182","party_id":"mumbai-party-2026","party_name":"Mumbai Party","mode":"bike","from_area":"Pune",
           "depart_at":"2026-12-14T09:00:00+00:00","seats":3,"cost_share":500,"note":"x","status":"open",
           "created_at":"2026-12-13T08:00:00+00:00","group_id":null,"is_mine":false,
           "driver":$person,"taken":1,"pending":0,"my_request":null},
          {"id":"6183","party_id":"mumbai-party-2026","party_name":"Mumbai Party","mode":"train","from_area":"Delhi",
           "depart_at":"2026-12-14T09:00:00+00:00","seats":1,"cost_share":0,"note":"","status":"open",
           "created_at":"2026-12-13T08:00:00+00:00","group_id":"g","is_mine":false,
           "driver":$person,"taken":2,"pending":0,"my_request":"accepted"}]"""
        val rides = decodeList<Ride>(body)
        assertEquals(1, rides[0].seatsLeft)
        assertEquals(2, rides[1].seatsLeft)
        assertEquals(RideMode.Car, rides[0].rideMode)
        assertEquals(RideKind.Carpool, rides[0].rideMode.kind)
        assertNull(rides[0].myStatus)
        assertEquals(RideKind.Travel, rides[2].rideMode.kind)
        assertEquals(RequestStatus.Accepted, rides[2].myStatus)
        assertEquals(0, rides[2].seatsLeft)
    }

    @Test fun decodesMyGroups() {
        val body = """[
          {"id":"e44d","kind":"squad","name":"Mann","party_id":null,"party_name":null,"invite_code":"537598",
           "is_open":false,"is_owner":true,"max_members":30,"created_at":"2026-12-10T10:00:00+00:00",
           "last_message_at":"2026-12-15T09:09:00.694871+00:00","members":2,"last_message":"Sticker"},
          {"id":"51c9","kind":"ride","name":"Car from Mumbai","party_id":"mumbai-party-2026","party_name":"Mumbai Party",
           "invite_code":"EC80F4","is_open":false,"is_owner":false,"max_members":3,
           "created_at":"2026-12-10T10:00:00+00:00","last_message_at":null,"members":1,"last_message":null}]"""
        val groups = decodeList<GroupSummary>(body)
        assertNull(groups[0].partyId)
        assertEquals("537598", groups[0].inviteCode)
        assertEquals(2, groups[0].members)
        assertEquals("Sticker", groups[0].lastMessage)
        assertEquals("ride", groups[1].kind)
        assertNull(groups[1].lastMessageAt)
    }

    @Test fun decodesGroupDetail() {
        val body = """{"ok":true,"group":{"id":"e44d","kind":"squad","name":"Mann","party_id":null,"party_name":null,
          "invite_code":"537598","is_open":false,"is_owner":true,"max_members":30,
          "members":[{"id":"a","name":"Gourav","avatar_path":"a/1.jpg","role":"owner"},
                     {"id":"b","name":"Raver","avatar_path":null,"role":"member"}]}}"""
        val r = decodeWrapped<CommunityGroup>(CommunityOp.Group, body, "group") as CommunityResult.Ok
        assertEquals(2, r.value.members.size)
        assertEquals("owner", r.value.members[0].role)
        assertNull(r.value.members[1].avatarPath)
    }

    @Test fun decodesMessages() {
        val body = """[
          {"id":"2696","body":"Hi","created_at":"2026-12-15T09:09:00.694871+00:00","is_mine":true,
           "sender":$person,"kind":"text","media_path":null,"sticker":null,"lat":null,"lng":null,
           "sent_at":"2026-12-15T09:09:00+00:00","pk":"BHtq=","sig":"9KSy=="},
          {"id":"2697","body":"","created_at":"2026-12-15T09:10:00+00:00","is_mine":false,
           "sender":$person,"kind":"sticker","media_path":null,"sticker":"bass","lat":null,"lng":null,
           "sent_at":"2026-12-15T09:10:00+00:00","pk":null,"sig":null}]"""
        val m = decodeList<GroupMessage>(body)
        assertEquals("Hi", m[0].preview)
        assertEquals("Sticker", m[1].preview)
        assertEquals("bass", m[1].sticker)
    }

    @Test fun decodesHiddenPostsAndScalars() {
        val body = """{"ok":true,"items":[{"id":"p","party_id":"x","party_name":null,"kind":"discussion",
          "category":"general","body":"b","created_at":"2026-12-13T21:52:49+00:00","author":$person,
          "report_count":3,"reasons":["spam"]}]}"""
        val r = decodeWrapped<List<HiddenPost>>(CommunityOp.Hidden, body, "items") as CommunityResult.Ok
        assertEquals(3, r.value[0].reportCount)
        val liked = decodeWrapped<Boolean>(CommunityOp.Like, """{"ok":true,"liked":true}""", "liked")
        assertEquals(CommunityResult.Ok(true), liked)
        val failed = decodeWrapped<Boolean>(CommunityOp.Like, """{"ok":false,"code":"NOT_FOUND"}""", "liked")
        assertEquals(CommunityResult.Failed("NOT_FOUND", "That's no longer here."), failed)
    }

    @Test fun failureCode_joinMapsCodes() {
        assertEquals("INVITE_INVALID", failureCode(CommunityOp.Join, "NOT_FOUND"))
        assertEquals("INVITE_EXPIRED", failureCode(CommunityOp.Join, "PARTY_CLOSED"))
        assertEquals("GROUP_FULL", failureCode(CommunityOp.Join, "FULL"))
    }

    @Test fun failureCode_answerSeatFull() = assertEquals("RIDE_FULL", failureCode(CommunityOp.AnswerSeat, "FULL"))

    @Test fun failureCode_requestSeatClosed() =
        assertEquals("RIDE_CLOSED", failureCode(CommunityOp.RequestSeat, "CLOSED"))

    @Test fun failureCode_nullAndPassThrough() {
        assertEquals("UNKNOWN", failureCode(CommunityOp.Feed, null))
        assertEquals("OWN_RIDE", failureCode(CommunityOp.RequestSeat, "OWN_RIDE"))
        assertEquals("NOT_FOUND", failureCode(CommunityOp.Like, "NOT_FOUND"))
    }

    @Test fun wrappedOkFalseWithoutCode_isUnknown() {
        val r = decodeWrapped<Boolean>(CommunityOp.Delete, """{"ok":false}""", null)
        assertEquals(CommunityResult.Failed("UNKNOWN", "Something went wrong. Try again."), r)
    }

    @Test fun exceptionCode_hints() {
        assertEquals("NOT_ADULT", exceptionCode("42501", "NOT_ADULT"))
        assertEquals("NOT_SIGNED_IN", exceptionCode("42501", null))
        assertEquals("RATE_LIMITED", exceptionCode("54000", "RATE_LIMITED"))
        assertEquals("NOT_MEMBER", exceptionCode("42501", "NOT_MEMBER"))
        assertEquals("UNKNOWN", exceptionCode("23505", null))
    }

    @Test fun everyCodeHasCopy() {
        val fallback = communityMessage("SOMETHING_ELSE")
        assertEquals("Something went wrong. Try again.", fallback)
        listOf(
            "NOT_SIGNED_IN", "NOT_ADULT", "PROFILE_INCOMPLETE", "BAD_REQUEST", "NOT_FOUND", "PARTY_CLOSED",
            "INVITE_INVALID", "INVITE_EXPIRED", "GROUP_FULL", "RIDE_FULL", "RIDE_CLOSED", "OWN_RIDE",
            "OWN_POST", "NOT_MEMBER", "NOT_ADMIN", "RATE_LIMITED", "NETWORK",
        ).forEach { assertNotEquals(it, fallback, communityMessage(it)) }
    }

    @Test fun jsonIgnoresUnknownKeys() {
        assertTrue(CommunityJson.json.configuration.ignoreUnknownKeys)
    }

    private fun rest(status: Int, message: String, hint: String?) = RestException(message, hint, status, message)

    @Test fun failureFrom_notAdult() = assertEquals(
        CommunityResult.Failed("NOT_ADULT", "Confirm you're 18 or older to use Community."),
        failureFrom(rest(403, "Confirm you are 18 or older to use Community.", "NOT_ADULT"), CommunityOp.Post),
    )

    @Test fun failureFrom_notMember() =
        assertEquals("NOT_MEMBER", failureFrom(rest(403, "Join this group to read it.", "NOT_MEMBER"), CommunityOp.Messages).code)

    @Test fun failureFrom_rateLimitedByHint() =
        assertEquals("RATE_LIMITED", failureFrom(rest(400, "Too many requests.", "RATE_LIMITED"), CommunityOp.Send).code)

    @Test fun failureFrom_rateLimitedByMessageWhenHintMissing() = assertEquals(
        "RATE_LIMITED",
        failureFrom(rest(400, "Too many requests. Please wait a moment and try again.", null), CommunityOp.Send).code,
    )

    @Test fun failureFrom_signedOut() =
        assertEquals("NOT_SIGNED_IN", failureFrom(rest(403, "Sign in again.", null), CommunityOp.Feed).code)

    @Test fun failureFrom_otherServerError() =
        assertEquals("UNKNOWN", failureFrom(rest(500, "boom", null), CommunityOp.Feed).code)

    @Test fun failureFrom_genericExceptionIsNetwork() =
        assertEquals("NETWORK", failureFrom(java.io.IOException("no route"), CommunityOp.Feed).code)

    @Test fun failureFrom_serializationIsUnknown() =
        assertEquals("UNKNOWN", failureFrom(SerializationException("bad"), CommunityOp.Feed).code)

    @Test fun failureFrom_rethrowsCancellation() {
        assertThrows(CancellationException::class.java) { failureFrom(CancellationException("x"), CommunityOp.Feed) }
    }

    @Test fun nullNoteDoesNotFailTheList() {
        val body = """[{"id":"r","party_id":"p","mode":"car","from_area":"A","depart_at":"2026-12-14T08:48:22+00:00",
          "seats":2,"cost_share":0,"note":null,"status":"open","created_at":"2026-12-13T08:00:00+00:00",
          "is_mine":false,"driver":$person,"taken":0,"pending":0,"my_request":null}]"""
        assertEquals("", decodeList<Ride>(body)[0].note)
    }
}
