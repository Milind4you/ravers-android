# Community and offline mesh: design

Date: 2026-12-16. Status: approved by the owner, 2026-12-16. Platform: Android first (`Ravers-android`); iOS follows in a later stage.

## Why

Ravers go to parties in groups, and they need to sort out rides, trips and spare passes before the night. At the venue the network often drops (warehouses, basements, crowds), so chat and Partner stop working exactly when people want them. The owner wants RAVERS to keep working with no internet, the way BitChat does: messages hop phone to phone over Bluetooth, end-to-end encrypted, with no phone number, email or server needed to carry them.

## Goals

1. A Community area in the Partner tab, per party: a "Going with friends?" card into the party group, Carpools, Travel, a spare-pass board (Tickets), and a discussion board with topic filters (All, General, Tickets, Venue, Pricing). Layout follows the owner's reference screenshot, restyled in the RAVERS dark theme.
2. Spare passes change hands through an in-app pass transfer at face value or less. The buyer gets a real QR and the seller's QR stops working.
3. With no internet, ravers at the same venue can:
   - see the cards of strangers nearby who switched on "Visible nearby",
   - swipe on them; chat opens only after a mutual right swipe,
   - keep chatting with existing matches,
   - use their private friends group chat.
4. Messages travel over a Bluetooth mesh, hop by hop, end-to-end encrypted.

## Non-goals

- An open marketplace for passes, or prices above what was paid.
- Open messaging to strangers without a mutual swipe.
- Storing offline messages on the server.
- iOS mesh in the first release (it is a later stage, same protocol).
- Talking to the public BitChat network. RAVERS runs its own mesh.

## Anti-goals (a failure even if it works)

- Anyone can follow one person from party to party, or find where someone is standing.
- A stranger can message someone who did not swipe right on them.
- A fake or copied QR gets someone into a party, or a pass sells above face value.
- The mesh drains the battery when the person is not at a party.
- Someone can pose as a RAVERS member on the mesh without a real account.

## Constraints

- Bluetooth Low Energy reaches about 10 to 30 m per hop. The mesh only works where enough people have RAVERS open, which a packed venue provides.
- The Android emulator has no Bluetooth. Mesh testing needs 2 or 3 physical Android phones.
- Android 12+ needs `BLUETOOTH_SCAN` (with `neverForLocation`), `BLUETOOTH_ADVERTISE` and `BLUETOOTH_CONNECT`. Android 8 to 11 (minSdk is 26) needs `ACCESS_FINE_LOCATION` for scanning. Background scanning needs a foreground service (type `connectedDevice`) with a visible notification.
- Online data uses the existing Supabase project and its patterns: definer RPCs for anything that crosses users, RLS for owned rows, rate limits as in `202611...security` migrations.
- The app is 18+ already; cards must never show minors (not possible today, but the attestation carries an over-18 flag).
- All user-facing text goes through the humanizer rules (no dashes as connectors, plain words).

## Approaches considered

| Approach | Trade-off | Decision |
|---|---|---|
| Base the mesh on BitChat's open-source Android code (MIT; the iOS app is Unlicense) | Proven at events, multi-hop with store and forward, Noise encryption already done, iOS twin exists. Largest code drop to fit in. | **Chosen** |
| Google Nearby Connections | Quickest. Direct range only (no hops), Android only, needs Play Services. | Rejected |
| Write our own BLE mesh | Full control. Months of work, and hand-rolled crypto is where holes come from. | Rejected |

For Tickets, the owner chose a spare-pass board with in-app transfer at face value or less, over an open marketplace and over leaving it out. For offline reach, the owner chose to include strangers nearby, with chat gated by a mutual right swipe.

## The design

### 1. Partner tab layout

A segmented switch under the Partner top bar: **Swipe**, **Nearby**, **Community**.

- **Swipe**: today's online deck, unchanged.
- **Nearby**: the offline deck (section 4). With the mesh off it shows one card explaining the feature and a "Turn on Visible nearby" button.
- **Community**: section 2.

The switch remembers the last choice. If the phone has no internet and the person holds a pass for a party happening now, Partner opens on Nearby.

### 2. Community (online)

Top: a party picker chip. It defaults to the next party the person holds an active pass for, else the next upcoming party; it can switch to any upcoming party. Below, in this order (matching the screenshot):

1. **Going with friends?** card. Creates or opens your private friends group for that party (owner decision 1). Text: "Make a group for this party. Message and find each other at the venue, even when the network drops."
2. **Three tiles**: Carpools (count of open rides, "1 open"), Tickets (count of spare passes, "None yet"), Travel ("Plan a trip" or the count of open trips).
3. **Community discussion** heading with a red "Comment" button, then filter chips All, General, Tickets, Venue, Pricing, then the post list (newest first, paged 20 at a time).

**Who can do what**: reading needs sign-in. Posting, commenting, offering rides and listing passes need a completed profile (name and photo), same rule as Partner. Each post and comment has Report; three reports from distinct users hide it pending review (super admins see hidden items in the organizer Organizers tab).

**Discussion**: a post has a topic, body (up to 1,000 characters) and optional single-level replies. Authors can delete their own. Organizers and super admins of that party can hide any post.

**Carpools**: a ride has pickup area (free text, e.g. "Indiranagar metro"), departure time, free seats (1 to 6), and a note. Others tap "Ask to join"; the driver accepts or declines. Accepted riders and the driver share a small ride chat. Free seats count down on accept. Rides close at the party's start time.

**Travel**: same mechanics as carpools, for trips to out-of-town parties: from city, leaving date, return date, mode (train, bus, flight, car), people wanted. Shares the same tables with a `kind` column.

**Tickets tile**: opens the spare-pass board (section 3).

### 3. Spare-pass board and pass transfer

- A pass holder can list a whole ticket (all its admits) as spare. Splitting a group ticket is out of scope for v1.
- Asking price is capped at what the seller paid for that ticket (`tickets.total`). The server enforces it.
- Not listable: tickets already checked in, cancelled, pending payment, or for a party that has started. Listings close automatically at party start.
- People can also post "Looking for one", which appears in the board's Wanted list. A pass holder can tap "I have one", which opens a short thread between the two (the same thread table rides use, generalised as `community_threads` with a kind). Neither side's contact details are shown. *(Builder's call, recorded.)*
- **Buying**: the buyer taps Buy and pays through the existing checkout (Cashfree). On payment success a server function `transfer_pass` runs in one transaction:
  1. checks the listing is still open and the ticket still valid,
  2. marks the seller's ticket row `Transferred` (a new status the door check rejects) and creates a new ticket row for the buyer with a new id. The door check (`ticket_check_in`) accepts the ticket id as the code, so a new row is what makes a screenshot of the old QR fail,
  3. if the seller is in that party's offline group, rotates the group key (section 4),
  4. closes the listing and records the transfer (seller, buyer, price, time).
  If any step fails the payment is refunded.
- While a buyer is paying, the listing is reserved for 10 minutes so two people can't buy it.
- Organizers can switch transfers off per party (party flag `allow_pass_transfer`, default on).
- The seller is paid in Rave Tokens (owner decision 2).

### 4. Offline mesh

**Base**: vendor the mesh layer of `permissionlesstech/bitchat-android` (MIT licence, pinned to one known commit, with its copyright notice kept in `docs/licenses`) into a new Gradle module `:mesh`: BLE GATT transport, packet format, fragmentation, TTL-limited relaying (max 7 hops), duplicate suppression, store and forward, and the Noise XX handshake for end-to-end encryption. Keep its wire format so the iOS port can reuse BitChat's iOS code. Change the BLE service UUID to a RAVERS one so we never mix with the public BitChat network. Strip BitChat's public channels and nickname UI.

**When it runs**: only while "Visible nearby" is on, or while an offline chat or group is open with no internet. It runs as a foreground service with a notification ("RAVERS is connecting to ravers nearby"), and stops on its own at the party's end time plus 2 hours, or after 8 hours at most.

**Night identity**: each night the phone makes a fresh key pair. While online (at any time that day) it asks the server for a **night pass**: the server signs `{night public key, card hash, over 18, valid from, valid until}` without the account id. Other phones verify the signature offline with the server's public key built into the app. No night pass, no card on the mesh. This stops fake accounts posing as members and means nobody can link one phone across nights. If a person never came online that day, they can still chat with existing matches (whose keys they saved earlier) but can't be seen as a stranger.

**Card**: first name, age, up to 3 vibe tags, one photo as a small thumbnail (about 96 by 96 WebP, under 6 KB). No surname, city, distance or account id. The UI says "nearby", never metres. Signal strength is used only to sort, closest first.

**Who gets a night pass** *(builder's call, recorded)*: a signed-in member who passes the Partner checks and holds an active pass for a party whose window covers now. The window runs from 6 hours before the party starts to 2 hours after it ends, so a night that crosses midnight is one window. That party's end time drives the auto-stop. No party tonight, no night pass, no Nearby.

**Visible nearby**: off by default. Turned on from the Nearby tab or a prompt on the party page during the party. Ghost mode forces it off. Turning it off stops broadcasting at once; phones that already saw the card drop it after 10 minutes without a fresh announce.

**Swiping and matching offline**: a right swipe sends an encrypted "like" to that night key. The receiving app keeps it hidden and only reveals the match if its owner also swipes right; then both see "It's a match" and chat opens. Known limit: a tampered app could read incoming likes before swiping. Accepted for v1; online matching keeps the server-side guarantee.

**Chat**: Noise-encrypted direct messages over the mesh, store and forward for up to 12 hours. Offline messages stay on the two phones only and are never uploaded. **Finding existing matches offline** *(builder's call, recorded)*: there are no long-term keys on the air. When a phone gets its night pass, it posts its night key, encrypted for each current match, through the server; a match's phone downloads these whenever it is online. Offline, a phone announces only its night key; strangers see an unknown key with no card, and only matches who downloaded it recognise it. So matches can reach you for chat even with Visible nearby off, but only on nights you were online beforehand, and unmatching stops the sharing from the next night. Nobody can link your phone across nights.

**Syncing back**: when either phone gets internet, an offline match is registered with the server using both signed likes, so it shows in Matches with the normal online chat from then on. Offline message history stays local.

**Friends group offline**: the friends group from owner decision 1. The server hands its key to members when they join online, and rotates it when someone leaves the group or transfers their pass. Offline group messages are encrypted with it and broadcast on the mesh; only key holders can read them. They stay on device.

**Online history applies offline** *(builder's call, recorded)*: with the night pass the server also hands back the night keys already issued tonight to people you blocked or who blocked you, and the phone refreshes that list whenever it is online. Those keys are hidden both ways. People you passed online are not hidden offline (night keys don't carry identity), but the offline deck never shows existing matches as strangers. The online chat delay (`partner_chat_delay_minutes`) does not apply offline. On sync back, an offline match is dropped if either side has since blocked the other.

**Report and block offline**: block is immediate and local (the night key is hidden and its packets dropped). Report is queued and sent when online with the reported night pass; the server keeps the night key to account mapping for 30 days only for this purpose and acts as with online reports.

### 5. Server pieces (Supabase)

New tables: `community_posts` (with parent id for replies, topic, hidden flag), `community_reports`, `rides` (kind carpool or travel), `ride_requests`, `ride_messages`, `pass_listings`, `pass_wanted`, `pass_transfers`, `mesh_night_passes` (night key, account, expiry, kept 30 days), `party_group_keys`. New RPCs: `community_feed`, `community_post`, `community_report`, `ride_*`, `pass_list`, `pass_reserve`, `transfer_pass`, `mesh_night_pass`, `mesh_register_match`, `party_group_key`. A new signing key for night passes lives in the server only (Supabase Vault); its public half ships in the app. Each migration has a `.down.sql`, following the repo convention.

### 6. Stages

1. Community online: Partner switch, party picker, group card, discussion board, carpools, travel.
2. Spare-pass board and `transfer_pass` with checkout.
3. Mesh foundation: `:mesh` module, permissions flow, foreground service, night passes, Visible nearby, Nearby cards.
4. Offline swipe, match, chat, report and block, sync back.
5. Offline friends group chat.
6. iOS mesh (separate project, same protocol).

Each stage ships as its own APK for the owner to try. Stages 3 to 5 need 2 or 3 physical Android phones to test.

## Owner decisions (2026-12-16)

1. **"Going with friends?" makes a private friends group.** A member creates a group for one party and invites friends by link or QR (invites expire at party end; up to 30 members). The group has its own chat, online and offline; its key goes only to members and rotates when someone leaves or transfers their pass. The existing party-wide chat stays as it is, online only. New tables: `friend_groups`, `friend_group_members`, `friend_group_invites`, `friend_group_messages` (online copy only; offline messages stay on device).
2. **Spare-pass money moves in Rave Tokens.** The buyer pays through the existing checkout; on success the seller is credited the price in Rave Tokens. If the transfer fails after payment, the buyer is refunded in Rave Tokens, following `refund_ticket`. Bank or UPI payouts are out of scope.

## Left to the builder

Exact component layout and motion (use existing Rv components and tokens), pagination details, polling vs realtime for the board, the BLE scan and advertise duty cycle, thumbnail compression settings, and how much of BitChat's code to keep vs rewrite inside `:mesh`, as long as the wire format and Noise handshake stay intact.
