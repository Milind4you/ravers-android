# Community (stage 1, online) Implementation Plan

> **Revision 2026-12-16.** Task 1's first run found that the live Supabase project already has a full community backend used by the ravers.in website: 8 `community_*` tables, 25 `security definer` RPCs (feed, posts, likes, squads and crews, group chat, rides with seat requests, ticket listings) and helpers in `community_private`. None of it is in this repo's migrations. The app now becomes a client of that backend, so app and website share one community. Existing objects are never dropped or altered. The old Tasks 1 to 3, which created new board, ride and friend-group tables, are replaced by: Task 1, one additive migration for the only real gaps (reports with auto-hide at 3, admin hide and unhide, the hidden-posts list, a moderator check); and Task 2, Kotlin models and `CommunityService` against the existing RPCs. The old Task 3 is folded into these, and later tasks are renumbered (8 tasks become 7). Replies are dropped from stage 1 (the backend has likes, not replies) and likes are added. Friends groups are the backend's private `squad` groups with its 6-character invite codes. Rides use its modes, its 1 to 8 seats and `cost_share`, and ride chat runs in each ride's own group. The exact backend shapes are in `.superpowers/sdd/2026-12-16-community-stage1/backend-contract.md`.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add the online Community area to the Partner tab: party picker, private friends groups, discussion board, carpools and travel.

**Architecture:** The app is a client of the existing community backend on Supabase (tables locked by RLS, every write through `security definer` RPCs), shared with the ravers.in website. One additive migration fills the moderation gaps. One Kotlin `CommunityService` (interface + Supabase implementation) feeds a `CommunityStore` and Compose screens under `features/community/`. Pure decision logic lives in small top-level functions with JVM unit tests.

**Tech Stack:** Kotlin, Jetpack Compose, supabase-kt 3.0.3 (postgrest), kotlinx.serialization, JUnit4; Postgres (Supabase project `kxbvrkociwrhfiifkvru`).

**Spec:** `docs/superpowers/specs/2026-12-16-community-and-mesh-design.md` (sections 1, 2 and owner decision 1). **Backend contract:** `.superpowers/sdd/2026-12-16-community-stage1/backend-contract.md` (source of truth for RPC names, arguments, JSON shapes and codes). Stages 2 to 5 get their own plans later.

## Global Constraints

- Party ids are `public.parties.id` (text), the same value `tickets.event_id`, `event_chat_rooms.event_id` and `wallet.events.event_ref` use.
- **Shared backend.** Never drop, alter or `create or replace` any existing `community_*` object or `community_private` helper. Only add objects whose names were checked free: `community_reports`, `community_report`, `community_hide`, `community_hidden`, `community_moderator`.
- Reading needs sign-in. Writing needs sign-in and 18+; the server enforces both (`42501`, hint `NOT_ADULT`) and the app's AgeGate already sets the age. The app also requires a display name and a photo before posting, offering a ride or creating a group. This is an app-only gate: no existing RPC checks it, and the website lets any 18+ user post.
- Post body 1 to 1,000 characters after trim. Chat message 1 to 2,000. Ride pickup or from-city 1 to 80, ride note up to 300, seat-request note up to 200, group name 1 to 40, report reason up to 200. The server silently truncates longer text, so the app blocks over-limit input itself.
- Board writes use `kind = 'discussion'` and a party. Category wire values: `general`, `tickets`, `venue`, `pricing`, `artist`, `travel`. UI chips and the composer offer only All, General, Tickets, Venue, Pricing; website posts tagged `artist` or `travel` show under All with their own label.
- Likes: one per person per post, toggled. No replies in stage 1.
- Three reports from distinct users hide a post (`hidden = true`). A reporter counts once per post; reporting your own post is rejected (`OWN_POST`). When an admin unhides a post, its reports are cleared.
- Rides: `mode` `car`/`bike`/`cab` = carpool, `train`/`bus`/`flight` = travel. Seats 1 to 8, `cost_share` 0 to 50,000 (whole rupees), departure between now minus 1 h and the party's end. The server stops taking requests when the driver closes the ride or the party ends. The app also shows Closed once the departure time has passed. Free seats = `seats - taken`, never below 0. Each ride's chat is its own `kind = 'ride'` group.
- Friends groups = `community_groups` with `kind = 'squad'`: private, up to 30 members, one party each in the app. Invite codes are 6 characters `[0-9A-F]` and never rotate. Joining is refused once the party has ended (`PARTY_CLOSED`, shown as "expired").
- Existing rate limits (raise `54000`, hint `RATE_LIMITED`): posts 10 per 600 s, likes 120 per 600 s, groups (squads and every offered ride) 15 per 3,600 s, rides 10 per 3,600 s, seat requests 20 per 600 s, chat messages 30 per 60 s. New: reports 20 per 600 s.
- One migration only: `202612160029_community_moderation.sql` with a matching `.down.sql`. The local suite (`supabase/tests/sql/run.sh`) has no website community tables, so the migration uses `plpgsql` function bodies only (SQL-language bodies are checked at create time) and adds the foreign key to `community_posts` in a guarded `do` block.
- No git commits (the controller snapshots between tasks).
- User-facing copy follows the humanizer rules: no em or en dashes, no "not X but Y", plain words.
- Use existing Rv components and tokens (`RvSegmented`, `RvCard`, `RvButton`, `Chip`, `RvTopBar`, `SectionHeader`, `RvBanner`, `pressable`, `RvIcons`). No new colours.
- APKs are about 35 MB: copy to `/Users/milindsharma/Desktop/ravers.in REA/RAVERS-<name>.apk`, they open only in the desktop app.

## Review Focus

1. **No party to show** (no upcoming parties at all): Community shows an empty state, not a crash or a blank picker. Test in Task 3 (`defaultParty_noneUpcoming_returnsNull`).
2. **Incomplete profile tries to post**, offer a ride or create a group: the app blocks it with "Add your name and photo to post." and an Open profile action. The server does not check this. Tests: `profileReady_*` in Task 3, `PROFILE_INCOMPLETE` copy in Task 2.
3. **Ride after departure, closed, or full**: Ask to join is disabled with a reason. If the app is stale, the server answers `CLOSED` (driver closed it or party ended) and the driver's accept answers `FULL`; the app shows them as `RIDE_CLOSED` / `RIDE_FULL`. Tests: `rideJoinState_*` in Task 3, `failureCode_*` in Task 2.
4. **Wrong invite code, party over, or group full (30)**: join maps `NOT_FOUND` → `INVITE_INVALID`, `PARTY_CLOSED` → `INVITE_EXPIRED`, `FULL` → `GROUP_FULL`, each with its own message. Test in Task 2, emulator check in Task 6.
5. **Same person reports twice, reports own post, third reporter, non-admin hides**: counts once, `OWN_POST`, auto-hide, `NOT_ADMIN`. SQL checks in Task 1.
6. **Shared data with the website**: the app only writes values the website accepts, and website-made content decodes without crashing (`artist`/`travel` categories, image/sticker/location messages, party-less squads, `pk`/`sig` fields). Decode tests in Task 2.

---

### Task 1: Moderation gaps (additive migration)

**Files:**
- Create: `supabase/migrations/202612160029_community_moderation.sql`, `supabase/migrations/202612160029_community_moderation.down.sql`

**Interfaces:**
- Consumes (existing, unchanged): `public.community_posts` (`id`, `author_id`, `party_id`, `kind`, `category`, `body`, `hidden`, `created_at`), `community_private.actor()` (raises sign-in / `NOT_ADULT`), `community_private.person(uuid)`, `social_private.blocked_between`, `wallet_private.is_admin(uuid)`, `wallet_private.is_party_admin(uuid, int)`, `wallet.events(eid, event_ref, deleted_at)`, `wallet_private.rate_limit` trigger, `wallet_private.err(code)`.
- Table `public.community_reports(post_id uuid not null, reporter_id uuid not null references auth.users(id) on delete cascade, reason text not null default '' check (char_length(reason) <= 200), created_at timestamptz not null default now(), primary key (post_id, reporter_id))`, index `(reporter_id, created_at)`. FK `post_id → public.community_posts(id) on delete cascade` added inside `do $$ … if to_regclass('public.community_posts') is not null … $$`. RLS on, no policies, `revoke all … from anon, authenticated`. Trigger `rate_limit before insert … wallet_private.rate_limit('reporter_id', 'created_at', '20', '600')`.
- RPCs (all `plpgsql`, `security definer`, `set search_path = ''`, return `jsonb`, `revoke execute … from public, anon`, `grant execute … to authenticated`):
  - `community_report(p_post uuid, p_reason text default null) → {ok:true, hidden:bool}`. Caller: `community_private.actor()`. Locks the post (`for update`); `NOT_FOUND` if missing, already hidden or blocked; `OWN_POST` if the author reports; insert `on conflict do nothing`; when the post has 3 or more report rows, set `hidden = true`.
  - `community_hide(p_post uuid, p_hidden boolean) → {ok:true, hidden:bool}`. Caller: actor who is `wallet_private.is_admin` or `is_party_admin(uid, e.eid)` for the `wallet.events` row with `event_ref = post.party_id and deleted_at is null`; else `NOT_ADMIN`. `NOT_FOUND` if missing. Unhiding deletes the post's report rows.
  - `community_hidden(p_party text default null) → {ok:true, items:[{id, party_id, party_name, kind, category, body, created_at, author:{id,name,avatar_path}, report_count:int, reasons:[text]}]}`, newest 100 hidden posts. Super admins see every party (or only `p_party`). Party admins see only parties they admin; `p_party` they don't admin → `NOT_ADMIN`. Anyone else → `NOT_ADMIN`.
  - `community_moderator(p_party text) → {ok:true, moderator:bool}`. Signed in; true for super admins and that party's admins.
- Error codes added: `OWN_POST`, `NOT_ADMIN` (plus the existing `NOT_FOUND`).
- Down file: drop the four functions and `community_reports`. Before the drop, set `hidden = false` on posts that have 3 or more report rows (inside the same `to_regclass` guard), so reversal does not leave auto-hidden posts stuck. Admin hides with no reports stay as they are. Touch nothing else.

- [ ] **Step 1: Write the migration and its down file** to the Interfaces above.
- [ ] **Step 2: Local suite** (if the local Postgres in `run.sh`'s header is running): `supabase/tests/sql/run.sh`. Expect the new up and down to apply cleanly on a database without community tables, and no new failures.
- [ ] **Step 3: Apply** with the Supabase `apply_migration` tool (name `community_moderation`).
- [ ] **Step 4: Verify as real users, every check inside `begin; … rollback;`.** Set `request.jwt.claims` (`sub` = a real adult profile id from `public.profile_age`, `role` authenticated) and `set local role authenticated`, as done for `party_sales`. Use four adult users A to D, one `wallet.admins` user S, and a published party. Create the test post as A with `community_post(gen_random_uuid(), 'discussion', <party>, null, 'venue', 'test')`. Expected:
  - A reports own post → `OWN_POST`.
  - B reports twice → 1 row, `hidden:false`.
  - C → `hidden:false`; D → `hidden:true`.
  - The post is then missing from `community_feed('discussion', <party>)` for B.
  - Report on a random uuid → `NOT_FOUND`.
  - B: `community_hide` → `NOT_ADMIN`; `community_hidden()` → `NOT_ADMIN`; `community_moderator(<party>)` → `false`.
  - S: `community_hidden()` lists the post with `report_count 3`; `community_hide(id, false)` → the feed shows it again and its report rows are gone.
  - A `wallet.party_admins` user of that party's `eid` can hide it; an admin of another party → `NOT_ADMIN`. If no such rows exist, insert them as postgres inside the same rolled-back transaction.
  - `set local role anon` → permission denied on all four RPCs. Authenticated `select` from `community_reports` → permission denied.
  - `community_feed`, `community_post`, `community_toggle_like` behave the same as before the migration.

### Task 2: Community models and service

**Files:**
- Create: `app/src/main/java/com/ravers/app/core/model/CommunityModels.kt`
- Create: `app/src/main/java/com/ravers/app/services/CommunityService.kt`
- Test: `app/src/test/java/com/ravers/app/community/CommunityServiceTest.kt`

**Interfaces:**
- Consumes: the RPCs in `backend-contract.md` sections 3 to 5 plus Task 1's four; `SwiftDateSerializer` for every timestamp; `profile-images` public URL as in `SocialService` (line 74); `isTransientNetworkError()` from `SocialService.kt`.
- Models (all `@Serializable`, snake_case via `@SerialName`, defaults on optional fields; `pk`/`sig`/`city`/`venue` extras ignored by `ignoreUnknownKeys`):
  - `CommunityPerson(id, name, avatarPath: String?)`.
  - `CommunityPost(id, kind, partyId, partyName?, category: String, body, createdAt, author, isMine, likes: Int, liked)` with `val topic: Topic`.
  - `enum class Topic(val wire: String, val label: String) { General, Tickets, Venue, Pricing, Artist, Travel }`, `Topic.fromWire(s)` (unknown → General), `Topic.chips = listOf(General, Tickets, Venue, Pricing)`.
  - `enum class RideKind { Carpool, Travel }`. `enum class RideMode(val wire: String, val kind: RideKind) { Car, Bike, Cab, Train, Bus, Flight }`.
  - `enum class RequestStatus(val wire: String) { Pending, Accepted, Declined, Cancelled }`.
  - `Ride(id, partyId, partyName, mode: String, fromArea, departAt, seats, costShare, note, status, createdAt, groupId?, isMine, driver, taken, pending, myRequest: String?)` with `rideMode`, `seatsLeft = max(0, seats - taken)`, `myStatus: RequestStatus?`.
  - `RideRequest(riderId, status, note, createdAt, rider)`.
  - `RideCreated(id, groupId)`.
  - `GroupSummary(id, kind, name, partyId?, partyName?, inviteCode, isOpen, isOwner, maxMembers, createdAt, lastMessageAt?, members: Int, lastMessage?)`.
  - `CommunityGroup(id, kind, name, partyId?, partyName?, inviteCode?, isOpen, isOwner, maxMembers, members: List<GroupMember>)`. `GroupMember(id, name, avatarPath?, role)`.
  - `GroupMessage(id, body, createdAt, isMine, sender, kind, mediaPath?, sticker?, sentAt)` with `preview` (`body` for text, else "Photo" / "Sticker" / "Location").
  - `SquadCreated(id, inviteCode)`. `JoinedGroup(id, kind)`.
  - `HiddenPost(id, partyId, partyName?, kind, category, body, createdAt, author, reportCount, reasons)`.
- `sealed interface CommunityResult<out T> { data class Ok<T>(val value: T); data class Failed(val code: String, val message: String) }`.
- `enum class CommunityOp { Feed, Post, Delete, Like, Report, Hide, Hidden, Moderator, Rides, OfferRide, RequestSeat, AnswerSeat, CloseRide, RideRequests, MyGroups, Group, CreateSquad, Join, Leave, Messages, Send }`.
- `fun failureCode(op: CommunityOp, serverCode: String?): String`: `Join`: `NOT_FOUND`→`INVITE_INVALID`, `PARTY_CLOSED`→`INVITE_EXPIRED`, `FULL`→`GROUP_FULL`. `AnswerSeat`: `FULL`→`RIDE_FULL`. `RequestSeat`: `CLOSED`→`RIDE_CLOSED`. Null code → `UNKNOWN`. Anything else passes through.
- `fun exceptionCode(sqlState: String?, hint: String?): String`: hint `NOT_ADULT` / `NOT_MEMBER` / `RATE_LIMITED` pass through; `42501` with no hint → `NOT_SIGNED_IN`; else `UNKNOWN`. The service reads these from `PostgrestRestException.code` / `.hint`; transient network errors → `NETWORK`.
- `fun communityMessage(code: String): String`:
  - `NOT_SIGNED_IN` → "Sign in to join in."
  - `NOT_ADULT` → "Confirm you're 18 or older to use Community."
  - `PROFILE_INCOMPLETE` → "Add your name and photo to post."
  - `BAD_REQUEST` → "Check the details and try again."
  - `NOT_FOUND` → "That's no longer here."
  - `PARTY_CLOSED` → "This party has ended."
  - `INVITE_INVALID` → "That code doesn't match a group."
  - `INVITE_EXPIRED` → "This party is over, so the invite has expired."
  - `GROUP_FULL` → "This group already has 30 people."
  - `RIDE_FULL` → "This ride is full."
  - `RIDE_CLOSED` → "This ride has closed."
  - `OWN_RIDE` → "This is your ride."
  - `OWN_POST` → "You can't report your own post."
  - `NOT_MEMBER` → "You're not in this group."
  - `NOT_ADMIN` → "Only this party's organizers can do that."
  - `RATE_LIMITED` → "Slow down a little and try again in a minute."
  - `NETWORK` → "No connection. Try again when you have signal."
  - Anything else → "Something went wrong. Try again."
- `internal object CommunityJson { val json = Json { ignoreUnknownKeys = true; explicitNulls = false } }` plus pure decoders the tests call directly: `decodeList<T>(body: String)` for bare-array RPCs, and `decodeWrapped(op, body, key)` for `{ok, …}` RPCs that returns `Failed(failureCode(op, code), communityMessage(…))` on `ok:false`.
- `interface CommunityServicing`, every method `suspend` and returning `CommunityResult<…>`:
  - Board: `feed(partyId, topic: Topic?, before: Instant?)` (`community_feed`, `p_kind='discussion'`, `p_limit=20`) → `List<CommunityPost>`; `post(id: String, partyId, topic, body)` → `String`; `deletePost(id)`; `toggleLike(postId)` → `Boolean`.
  - Moderation (Task 1): `report(postId, reason)` → `Boolean`; `hide(postId, hidden)` → `Boolean`; `hiddenPosts(partyId?)` → `List<HiddenPost>`; `isModerator(partyId)` → `Boolean`.
  - Rides: `rides(partyId)` → `List<Ride>`; `offerRide(partyId, mode: RideMode, from, departAt: Instant, seats, costShare, note)` → `RideCreated`; `requestSeat(rideId, note)`; `cancelSeat(rideId)` (`p_cancel = true`); `answerSeat(rideId, riderId, accept)`; `closeRide(rideId, open: Boolean)`; `rideRequests(rideId)` → `List<RideRequest>`.
  - Groups: `myGroups()` → `List<GroupSummary>`; `group(groupId)` → `CommunityGroup`; `createSquad(name, partyId)` → `SquadCreated`; `joinGroup(code)` (sends `p_code` only) → `JoinedGroup`; `leaveGroup(groupId)`; `messages(groupId, before: Instant?)` → `List<GroupMessage>`; `send(groupId, id: String, body)` (`community_send`).
- `class CommunityService : CommunityServicing` calls `client.postgrest.rpc(name, buildJsonObject { … })`, decodes `.data` with `CommunityJson`, rewrites every `avatarPath` to its public URL after decoding, and turns `{ok:false}` without a code (delete, close ride, someone else's post id) into `UNKNOWN`.

- [ ] **Step 1: Write failing tests** in `CommunityServiceTest`. Build each fixture from the JSON samples in `backend-contract.md`.
  - `decodesFeed`: one post with `is_mine:true`, `likes:0`, `author.avatar_path` set, plus one with `category:"artist"` → `Topic.Artist`, not in `Topic.chips`.
  - `decodesRides`: the two-ride sample → `seatsLeft` 1 and 2, `rideMode` Car → Carpool, `myStatus` null. Plus one `mode:"train"`, `my_request:"accepted"` → Travel, Accepted.
  - `decodesMyGroups`: the squad with `party_id:null` and `invite_code:"537598"`, and a ride group.
  - `decodesGroupDetail`: members with `role` and a null `avatar_path`.
  - `decodesMessages`: text plus sticker, with `pk`/`sig` present; sticker `preview` is "Sticker".
  - `failureCode_joinMapsCodes` (NOT_FOUND / PARTY_CLOSED / FULL → INVITE_INVALID / INVITE_EXPIRED / GROUP_FULL).
  - `failureCode_answerSeatFull` (→ RIDE_FULL); `failureCode_requestSeatClosed` (→ RIDE_CLOSED).
  - `wrappedOkFalseWithoutCode_isUnknown` (`{"ok":false}` → `Failed("UNKNOWN","Something went wrong. Try again.")`).
  - `exceptionCode_hints` (`42501`+`NOT_ADULT`, `42501`+null → NOT_SIGNED_IN, `54000`+`RATE_LIMITED`).
  - `everyCodeHasCopy`: loops every code listed under `communityMessage` except the fallback and asserts none returns the fallback text.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*CommunityServiceTest*'`; expect FAIL (unresolved references).
- [ ] **Step 3: Implement** models, `failureCode`, `exceptionCode`, `communityMessage`, `CommunityJson` and `CommunityService`.
- [ ] **Step 4: Run** the same command; expect PASS.

### Task 3: Community logic and store

**Files:**
- Create: `app/src/main/java/com/ravers/app/features/community/CommunityLogic.kt`, `CommunityStore.kt`
- Test: `app/src/test/java/com/ravers/app/community/CommunityLogicTest.kt`

**Interfaces:**
- Consumes: Task 2 models and `CommunityServicing`; `Event` (id, date); `VaultStore.ticket(eventId): Ticket?`; `Ticket.isActive`; the signed-in profile's display name and avatar path (from the store the Profile tab already uses).
- Produces:
  - `fun defaultParty(events: List<Event>, heldEventIds: Set<String>, now: Instant): Event?`: the soonest upcoming event the person holds an active pass for, else the soonest upcoming event, else null. "Upcoming" = not ended, using `partyPhase`'s default 12 h length when no end is known.
  - `fun visiblePosts(posts: List<CommunityPost>, topic: Topic?): List<CommunityPost>` (null = All, which includes `Artist` and `Travel`).
  - `enum class RideJoin { Ask, Pending, Accepted, Full, Closed, Mine }` and `fun rideJoinState(ride: Ride, now: Instant): RideJoin`, checked in this order: Mine (`isMine`), Accepted, Pending (`myStatus`), Closed (`status == "closed"` or `now >= departAt`), Full (`seatsLeft == 0`), else Ask.
  - `fun tileCounts(rides: List<Ride>, now: Instant): Pair<Int, Int>` (open carpools, open travel: rides whose `rideJoinState` for a non-owner would not be Closed).
  - `fun parseInviteCode(raw: String): String?`: accepts `raverse://group/EC80F4`, `EC80F4`, lower case, inner spaces; returns the upper-case 6-character `[0-9A-F]` code or null.
  - `fun profileReady(displayName: String?, avatarPath: String?): Boolean` (both non-blank).
  - `class CommunityStore(service: CommunityServicing, scope: CoroutineScope)` with Compose state `party`, `topic`, `posts`, `rides`, `squad: GroupSummary?` (my `squad` for this party), `moderator`, `loading`, `error`. Methods:
    - Board: `load(partyId)` (feed, rides, my groups and moderator in parallel), `loadMore()` (`before` = oldest `createdAt`), `post(topic, body)`, `toggleLike(id)`, `delete(id)`, `report(id, reason)`, `hide(id, hidden)`.
    - Rides: `offerRide(…)`, `askToJoin(rideId)`, `cancelRequest(rideId)`, `answer(rideId, riderId, accept)`, `closeRide(rideId, open)`.
    - Groups: `createSquad(name)`, `join(code)`, `leave(groupId)`.
    - Optimistic writes: likes (count and heart flip, rolled back on failure) and chat sends (reuse `OutgoingMessage`/`SendState`).
- [ ] **Step 1: Failing tests:**
  - Party: `defaultParty_prefersHeldPass`, `defaultParty_fallsBackToNextUpcoming`, `defaultParty_skipsEnded`, `defaultParty_noneUpcoming_returnsNull`.
  - Posts: `visiblePosts_filtersTopic`, `visiblePosts_allIncludesArtist`.
  - Rides: `rideJoinState_full`, `rideJoinState_closedAtDeparture` (now == departAt → Closed), `rideJoinState_closedByDriver`, `rideJoinState_mine`, `rideJoinState_pending`, `rideJoinState_acceptedBeatsFull`, `tileCounts_splitsByMode`.
  - Invite codes: `parseInviteCode_link`, `parseInviteCode_messy` (" ec 80f4 " → "EC80F4"), `parseInviteCode_rejectsWrongShape` ("ABCD2345" → null, "GHIJKL" → null).
  - Profile: `profileReady_needsNameAndPhoto`.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*CommunityLogicTest*'`; expect FAIL.
- [ ] **Step 3: Implement** logic and store; provide `LocalCommunity` in `app/Environment.kt` next to `LocalMatches`, constructed where `MatchStore` is.
- [ ] **Step 4: Run**; expect PASS.

### Task 4: Partner switch and the Community screen

**Files:**
- Modify: `app/src/main/java/com/ravers/app/features/partner/PartnerViews.kt` (`PartnerView`, top of the header column)
- Create: `app/src/main/java/com/ravers/app/features/community/CommunityView.kt`, `ComposePostSheet.kt`
- Modify: `app/src/main/java/com/ravers/app/app/Routes.kt` (routes below)
- Modify: the organizer "Organizers" tab (super admin) in `features/organizer/OrganizerView.kt`

**Interfaces:**
- Consumes: `LocalCommunity`, Task 3 logic, `communityMessage`.
- Produces routes: `Route.CommunityRides(partyId: String, kind: RideKind)`, `Route.GroupChat(groupId: String, title: String)` (ride chats), `Route.FriendGroup(groupId: String)`, `Route.JoinGroup(code: String?)`. Task 4 points them at stub composables that Tasks 5 and 6 replace.
- `PartnerView`: `RvSegmented(listOf("Swipe", "Nearby", "Community"))` under `RvRootTopBar("Partner")`, selection saved with `rememberSaveable`. Swipe = today's content unchanged. Nearby = one `RvCard`: title "Nearby", body "Soon you'll see ravers around you at the party, even with no signal.", no button (stage 3 replaces it). Community = `CommunityView()`.
- `CommunityView` order (spec section 2):
  1. Party picker chip: bottom sheet listing upcoming events, held ones first with a "Your pass" tag.
  2. "Going with friends?" card: `RvIcons.Partner`, body "Make a group for this party. Message and find each other at the venue, even when the network drops.", chevron. Opens `Route.FriendGroup(squad.id)` if the store has a squad for this party, else a create-or-join sheet.
  3. Three tiles: Carpools / Tickets / Travel. Tickets shows "Soon" and is disabled until stage 2. Carpools shows "N open" or "None yet"; Travel shows "N open" or "Plan a trip".
  4. "Community discussion" `SectionHeader` with a red "Comment" `RvButton` (leading "plus").
  5. Topic chips (`Topic.chips` plus All).
  6. Post list, paged 20 at a time. Each row: author avatar, name, relative time, topic chip (label of any `Topic`), body, a like button with count (filled when `liked`), and an overflow menu with Report / Delete (own) / Hide (when `moderator`).
  - Empty board copy: "No posts yet. Ask about the venue, pricing or meeting up."
- Report opens a short reason sheet (optional text up to 200), then a toast "Thanks. We'll take a look." If the reply is `hidden: true`, the post leaves the list.
- The organizer "Organizers" tab (super admin) gains a "Hidden posts" section listing `hiddenPosts(null)` (party, author, body, "N reports", reasons) with an Unhide action (`hide(id, false)`).
- Not signed in, or `!profileReady`: Comment (and the like button when signed out) opens a banner "Add your name and photo to post." with "Open profile" (`Route.EditProfile`).
- [ ] **Step 1: Implement** the switch, `CommunityView`, `ComposePostSheet` (the four topic chips + text field with a live `n/1000` counter; Post disabled when blank or over 1,000) and the Hidden posts section.
- [ ] **Step 2: Build** `./gradlew :app:assembleDebug`; expect BUILD SUCCESSFUL.
- [ ] **Step 3: Check on the emulator** (signed in, complete profile). Screenshot each:
  - Partner → Community shows the picker on the next party.
  - A new Venue post shows under All and Venue but not General.
  - Like toggles the count.
  - Report on someone else's post shows the toast.
  - The same post appears on the website's community feed for that party, if reachable.

Deferred to stage 3 (needs the mesh): opening Partner on Nearby automatically when there's no internet during a party you hold a pass for.

### Task 5: Carpools and travel

**Files:**
- Create: `app/src/main/java/com/ravers/app/features/community/RidesView.kt`, `RideFormSheet.kt`, `GroupChatView.kt`

**Interfaces:**
- Consumes: `Route.CommunityRides`, `Route.GroupChat`, `rideJoinState`, store ride methods, `rideRequests`, `messages` / `send`.
- `RidesView(partyId, kind)`: rides from the store filtered by `rideMode.kind`.
  - Carpool row: mode icon, `fromArea`, departure time, "1 of 2 seats left", "₹500 each" when `costShare > 0`, driver.
  - Travel row: `fromArea` (from city), departure date, mode, people wanted, cost share.
  - Primary action per row from `RideJoin`:
    - Ask → "Ask to join".
    - Pending → disabled "Asked", plus "Cancel" (`cancelRequest`).
    - Accepted → "Open chat" (`Route.GroupChat(groupId, …)`).
    - Full → disabled "Full". Closed → disabled "Closed".
    - Mine → "Requests (n)" from `pending`, which lists `rideRequests` with Accept / Decline, plus "Open chat" and "Close ride" / "Reopen".
  - Top button "Offer a ride" / "Post a trip" opens `RideFormSheet`.
- `RideFormSheet`:
  - Carpool: mode chips Car / Bike / Cab; pickup (1 to 80); departure time (defaults to 2 h before the party start, limited to now minus 1 h through the party's end); seats stepper 1 to 8; cost share per person (0 to 50,000, optional); note (up to 300).
  - Travel: mode chips Train / Bus / Flight; from city (1 to 80); leaving date and time (same limits); people wanted 1 to 8; cost share; note with the hint "Add your return date here". The backend has no return date field.
- `GroupChatView(groupId, title)`: chat screen reusing the look and send-state handling of `EventChatView` (polls every 8 s while resumed), backed by `messages` / `send`. Non-text messages from the website or iOS render as a one-line "Photo" / "Sticker" / "Location" bubble. Expose the list as a shared `ChatThread(messages, onSend, …)` composable for Task 6.
- [ ] **Step 1: Implement** the three files.
- [ ] **Step 2: Build**; expect success. Run all unit tests `./gradlew :app:testDebugUnitTest`; expect no FAILED lines.
- [ ] **Step 3: Check on the emulator:** offer a carpool and see it counted on the tile as "1 open"; the driver's own row shows "Requests (0)" and "Open chat" opens an empty ride chat. Accepting needs a second account. Confirm that path once with `execute_sql` as two real adult users inside `begin; … rollback;`: rider requests (`ok`), driver accepts (`ok`), a third rider is accepted on a 1-seat ride (`FULL`), and the rider then appears in `community_group(<group_id>)` members.

### Task 6: Friends groups in the app

**Files:**
- Create: `app/src/main/java/com/ravers/app/features/community/FriendGroupView.kt`, `JoinGroupView.kt`
- Modify: `app/src/main/AndroidManifest.xml` (add `raverse://group/<code>` to the existing `raverse` intent filter's handling) and the deep-link handler that already serves `raverse://` auth links, routing `group/<code>` to `Route.JoinGroup(code)`.

**Interfaces:**
- Consumes: `parseInviteCode`, `QrScanner(active, onCode, modifier)` from `features/till/QrScanner.kt`, store group methods, `group(groupId)`, `ChatThread` from Task 5.
- Create-or-join sheet (from the "Going with friends?" card): "Name your group" field (defaults to "<party name> crew", 1 to 40 characters) + Create (`createSquad(name)` with the current party). Or "Have a code?" → `JoinGroupView`.
- `FriendGroupView(groupId)`:
  - Header with the name and member avatars from `group(groupId)`.
  - "Invite" button showing the 6-character code large, a QR of `raverse://group/<code>`, the line "Works until the party ends", and a Share action with the text "Join my RAVERS group for <party>: raverse://group/<code> (or enter code <code> in Partner, Community)".
  - Body: group chat via `ChatThread`.
  - Overflow: Leave group (`leave`; the server hands ownership on or deletes an empty group).
- `JoinGroupView(code?)`: if a code was passed, join at once and open `Route.FriendGroup(id)`. Otherwise show a code field (auto upper-case, 6 characters) and a "Scan QR" button using `QrScanner`. Errors show `communityMessage(code)`. Joining a group you're already in succeeds and opens it.
- [ ] **Step 1: Implement** the views, deep-link routing and the QR (use the QR generator the Vault pass already uses).
- [ ] **Step 2: Build and run all tests**; expect success and no FAILED lines.
- [ ] **Step 3: Check on the emulator:**
  - Create a group and see the code and QR.
  - `adb shell am start -a android.intent.action.VIEW -d "raverse://group/<code>"` opens that same group (already a member).
  - Typing `000000` shows "That code doesn't match a group."

### Task 7: Copy pass and handover build

- [ ] **Step 1:** Run every new user-facing string through the humanizer rules; fix dashes and staged phrasing.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest :app:assembleDebug`; expect success, no FAILED lines.
- [ ] **Step 3:** Copy the APK to `/Users/milindsharma/Desktop/ravers.in REA/RAVERS-community.apk` and send it with SendUserFile.
