# Offline friends groups: wire protocol (v2)

How RAVERS friends groups chat over Bluetooth with no internet. Android implements this in the `:mesh` module
(`mesh/src/main/java/com/ravers/mesh`) and `app/.../features/community/offline`. The iOS app must produce and accept
exactly the same bytes. Section 9 has fixed test vectors to check against. iPhone: `Ravers-ios/Features/Groups/Offline*.swift`.

Carried: text (plaintext version 1), and photos, voice notes, stickers and pins (plaintext version 2, section 6a). App
builds from before version 2 pass version 2 messages on without showing them, and ignore the packets that carry files
(section 6b). Text did not change, so old and new builds keep reading each other's text. CryptoKit's signatures differ
each time, so on iPhone the test vectors are checked by verifying them.

All integers are big-endian unless a line says otherwise. "||" means byte concatenation. UUIDs are written as their
16 bytes in RFC 4122 order (the hex digits of the text form, left to right).

## 1. Base

The mesh layer is BitChat's (`permissionlesstech/bitchat-android`, MIT, commit
`2516244b222014cc32f35dbffc7cf5afb30cb865`, licence in `docs/licenses/bitchat-android-LICENSE.txt`). The packet
format, fragmentation, compression and BLE GATT roles are BitChat's unchanged, so BitChat's iOS code for those parts
can be reused. RAVERS differences:

- its own BLE service and characteristic UUIDs, so RAVERS phones never talk to public BitChat phones;
- only packet types `0x25` (GROUP_MESSAGE), `0x26` (file piece), `0x27` (file request), `0x2A` (Nearby Partner, section
  11) and `0x20` (FRAGMENT, carrying one of those) are sent. No ANNOUNCE, nicknames, public channels, Nostr or sync requests. Any other type is dropped
  unread;
- group messages are kept and re-sent for 12 hours (BitChat uses 6).

Noise XX (`Noise_XX_25519_ChaChaPoly_SHA256`) is vendored and tested but not used by group chat in v1; it is kept
for offline direct messages (stage 4 of the community design).

## 2. Bluetooth LE

| Item | Value |
|---|---|
| Service UUID | `54706F32-30DF-476B-8766-B86B061FF57B` |
| Characteristic UUID | `86ABEA39-66C7-4391-AFEB-AB3458FD878F` (read, write, write without response, notify) |
| Descriptor | `00002902-0000-1000-8000-00805f9b34fb` (CCCD, enable notifications) |

Every phone is both a GATT server (advertises the service UUID, sends packets as notifications) and a GATT client
(scans for the service UUID, connects, subscribes, writes packets to the characteristic). One BLE write or
notification carries one encoded packet (section 3). Android advertises its 8-byte mesh peer id as service data;
receivers may use it to avoid duplicate links, but must not trust it for anything else.

## 3. Packet (BitChat binary format, version 1)

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | version = `0x01` (accept `0x02` too, see below) |
| 1 | 1 | type: `0x25` GROUP_MESSAGE, `0x26` file piece, `0x27` file request, `0x2A` Nearby Partner or `0x20` FRAGMENT |
| 2 | 1 | TTL, hops left (sender sets 7) |
| 3 | 8 | timestamp, milliseconds since 1970 UTC, unsigned |
| 11 | 1 | flags: bit0 hasRecipient, bit1 hasSignature, bit2 isCompressed, bit3 hasRoute (v2 only) |
| 12 | 2 | payload length (v1). Version 2 uses 4 bytes here, so later offsets move by 2 |
| 14 | 8 | sender id: random per app launch, never the account id |
| 22 | 8 | recipient id, present when bit0 is set. RAVERS always sets it to `FF FF FF FF FF FF FF FF` (broadcast) |
| .. | n | payload (section 4). If isCompressed: first the original size (2 bytes in v1, 4 in v2), then raw DEFLATE data |
| .. | 64 | packet signature, present when bit1 is set. RAVERS never sets it; the message inside is signed instead |

RAVERS group packets: version 1, flags `0x01` (or `0x05` when compressed), no route, no packet signature.

- **Compression**: a payload of 100 bytes or more may be compressed with raw DEFLATE (no zlib header), only if the
  result is smaller. Receivers must inflate raw DEFLATE, and should also accept zlib-wrapped data.
- **Padding**: before sending over BLE, the encoded packet may be padded up to the next of 256, 512, 1024 or 2048
  bytes (counting 16 bytes of headroom), PKCS#7 style: every pad byte holds the pad length, only when the pad is 1 to
  255 bytes. Receivers first try the bytes as they are, then strip PKCS#7 padding.
- **Relays re-encode**: TTL changes per hop, so a relay rebuilds the packet. It must keep the original compressed bytes
  when it has them, but receivers must not assume any byte of the frame except the decoded fields is stable.

## 4. Fragmentation

An encoded packet over 512 bytes is split. Each fragment is a packet of type `0x20` with the same sender id,
recipient, timestamp and TTL as the original, whose payload is:

| Size | Field |
|---|---|
| 8 | fragment set id, random |
| 2 | index, from 0 |
| 2 | total number of fragments |
| 1 | original type (`0x25`, `0x26`, `0x27` or `0x2A`) |
| n | slice of the original encoded packet, at most 469 bytes, fewer when the link takes smaller writes |

Receivers collect fragments by set id in any order, give up after 30 seconds without a new fragment (5 minutes at
most per set), and decode the joined bytes as a packet. Relaying is done on the rebuilt packet, which is split again
for the next hop.

## 5. GROUP_MESSAGE payload: the envelope

A list of TLV fields: type (1 byte), length (2 bytes), value. Each of the four fields appears exactly once; any other
type, a repeated type, a wrong length or trailing bytes makes the envelope invalid. Android writes them in this order.

| Type | Length | Value |
|---|---|---|
| `0x01` | 16 | group id (the `community_groups.id` UUID) |
| `0x02` | 4 | key epoch, unsigned |
| `0x03` | 12 | nonce, random for every message |
| `0x04` | n ≥ 16 | AES-256-GCM ciphertext followed by its 16-byte tag |

Encryption: AES-256-GCM, key = the group key for that epoch (32 bytes, section 8), 12-byte nonce, 128-bit tag,
additional data = ASCII `RAVERS-GROUP-v1` (15 bytes) || group id (16) || epoch (4).

## 6. Plaintext and signature

The decrypted bytes are:

| Size | Field |
|---|---|
| 1 | plaintext version = `0x01` (text) or `0x02` (section 6a) |
| 16 | message id, a random UUID |
| 16 | sender's account user id (`auth.users.id`) |
| 8 | sent at, milliseconds since 1970 UTC |
| 32 | sender's account Ed25519 public key |
| 2 | body length L in bytes, at most 8000 |
| L | body, UTF-8 text, at most 2000 characters, trimmed |
| 64 | Ed25519 signature |

The signature is plain Ed25519 (RFC 8032, as CryptoKit `Curve25519.Signing`) by the sender's account key over:

`ASCII "RAVERS-GROUP-SIG-v1" (19 bytes) || group id (16) || epoch (4) || every plaintext byte before the signature`

So a member who holds the group key still cannot change someone else's message, and a message cannot be moved to
another group or epoch.

Phone key: each phone makes a random 32-byte Ed25519 seed once, keeps it encrypted on the phone, and registers the
public key online with `community_set_device_key` (section 8). An account can have 5 phones, each with its own key.
A new phone or reinstall makes a new key. Signing out removes the key.

### 6a. Plaintext version 2: photos, voice notes, stickers and pins

| Size | Field |
|---|---|
| 1 | plaintext version = `0x02` |
| 1 | kind: 1 photo, 2 voice note, 3 sticker, 4 location |
| 16, 16, 8, 32 | message id, sender, sent at, public key, as in version 1 |
| 2 + L | body length and body, as in version 1 (may be empty) |
| 2 + M | details length and details |
| 64 | Ed25519 signature, over the same prefix and every plaintext byte before it |

| Kind | Details |
|---|---|
| photo | SHA-256 of the JPEG (32), size in bytes (4) |
| voice note | SHA-256 of the .m4a (32), size in bytes (4), length in ms (4, at most 61000) |
| sticker | id, 1 to 32 characters of `a-z 0-9 _` |
| location | latitude (4) and longitude (4), signed, in millionths of a degree |

A file is 1 byte to 150 KB (153,600 bytes). Voice notes are AAC, one channel, 16 kHz, about 16 kbit/s, up to 60 seconds.
Anything outside these limits is refused.

### 6b. Files, piece by piece

The message comes first and names the file by its SHA-256. A phone that shows the message then asks its neighbours for
the file in pieces of 4096 bytes (the last one shorter), at most 64. Both packets start with a version byte of `0x01`.

`0x26` file piece, TTL 1 (it only answers a request, one hop at a time):
`version (1) || group id (16) || epoch (4) || message id (16) || index (2) || total (2) || nonce (12) || ciphertext and tag`.
AES-256-GCM with the group key of that epoch, additional data = ASCII `RAVERS-MEDIA-v1` (15) || group id || epoch ||
message id || index || total.

`0x27` file request, TTL 7 from the phone that wants the file:
`version (1) || group id (16) || message id (16) || total (2) || wanted pieces (8, bit n = piece n)`.

- A phone asks one neighbour for 8 pieces at a time, and again after 6 seconds for those that did not come (every 30
  seconds after 6 requests with no answer). Only missing pieces are asked for again, also after a restart.
- A neighbour with the file answers. One without it asks its own neighbours with TTL - 1 and passes the sealed pieces
  back, also when it is not in the group. It keeps at most 32 files and 4 MB of them, in memory only.
- When all pieces are in, the size and SHA-256 must match the signed message. If not, everything is thrown away and
  asked for again.
- No new piece for 60 seconds shows as stopped, with a retry. Messages go before pieces on every link.
- A phone gives out a file only under the group its message belongs to.

## 7. Acceptance rules (in this order)

A phone shows a message only if all of these pass:

1. The packet decodes, its type is `0x25` (after reassembly), and its TTL is 0 to 7.
2. The packet timestamp is no more than 2 minutes in the future and no more than 12 hours in the past.
3. The packet id (section 7a) was not seen before. Duplicates are dropped silently and not relayed again.
4. The envelope is valid (section 5).
5. The phone has the group, and a key for that exact epoch (current, or retired less than 12 hours ago).
6. AES-GCM decryption succeeds and the plaintext is well formed (version 1 or 2, lengths exact, valid UTF-8).
7. The sender user id is a member in the phone's latest member list for the group, and the public key in the plaintext
   is one of that member's registered phones.
8. The signature verifies.
9. The sent at time is no more than 2 minutes in the future and no more than 12 hours in the past.
10. The message id was not shown before.

Relaying uses rules 1 to 4 only, so phones relay groups they are not in. A relay sends the packet on with TTL - 1
when that is at least 1, and never back over the link it came from.

### 7a. Packet id (duplicate suppression)

First 16 bytes of SHA-256( type (1) || sender id (8) || timestamp (8) || decoded, uncompressed payload ), as lower-case
hex. TTL is left out so every relayed copy has the same id.

### 7b. Store and forward

Each phone keeps every accepted or relayed group packet (at most 1,000) until 12 hours after its timestamp, and sends
all of them again to each phone that connects. Receivers drop the repeats by packet id.

## 8. Keys from the server

`supabase/migrations/202612220037_offline_chat_v2.sql` (applied to the live database on 22 Dec 2026) adds a key per phone:

- `community_set_device_key(p_key, p_name)`: up to 5 phones per account, the longest unused one drops out.
  `{ok:false, code:'DEVICE_REMOVED'}` on a phone its owner removed, until it signs in again.
- `community_my_devices()` and `community_remove_device(p_key, p_lost)`. Removing a lost phone also makes a new key for
  every group of the account, as when someone leaves.
- `community_group_key` answers as below, and each member also has `public_keys`, one for each phone. Builds from before
  this know one key per member, the phone used last.

Before that, `supabase/migrations/202612210036_offline_group_keys.sql` (applied the same day):

- `community_set_member_key(p_key text)`: base64 of the 32-byte Ed25519 public key. Returns `{ok:true}` or
  `{ok:false, code:'BAD_KEY'}`.
- `community_group_key(p_group uuid)`: members only (raises hint `NOT_MEMBER` otherwise). Returns
  `{ok, group_id, epoch, key, previous:[{epoch, key, retired_at}], members:[{user_id, name, public_key}]}`. `key` is
  base64 of 32 random bytes. `previous` lists keys retired in the last 12 hours. `public_key` is base64 or null for a
  member who has not registered yet (their offline messages cannot be accepted until they do). People blocked either
  way are left out of `members`.
- Epoch 1 is made the first time any member asks. Whenever someone leaves or is removed from the group, the current
  key is retired and epoch + 1 is made, so they cannot read anything sent after.

Phones fetch the key every time a group chat opens with internet, and keep the latest answer encrypted on the phone
(Android Keystore; on iOS use the Keychain). Offline, they send with the newest epoch they hold.

## 9. Test vector

| Input | Value |
|---|---|
| group id | `11111111-2222-3333-4444-555555555555` |
| epoch | 3 |
| group key | bytes `00 01 02 … 1f` |
| message id | `01234567-89ab-cdef-0123-456789abcdef` |
| sender user id | `aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee` |
| sent at | 1800000000000 |
| body | `Meet at the bar` |
| signing seed | bytes `64 65 66 … 83` (byte i = 100 + i) |
| nonce | bytes `07 08 … 12` |

Expected public key: `0bbc346a57667c380120bd9c7fd7e51d2c5fdfea37cd2f5bf405b2c6bf6f2d78`

Expected envelope (the GROUP_MESSAGE payload), 214 bytes:

```
010010111111112222333344445555555555550200040000000303000c0708090a0b0c0d0e0f1011120400aa516208d94fdbba
5ded2ae33ad301e8feeef52d367c62dd2e8137d02605a2dbd8b14d134274a2d9e608ae875106bde5e59f65d0ece5b43dcc45c7
19483e2b9993da67986c77c3792e04229bccbc6f1943f1ceb306bf3c78e98fd0674dfe0690a1e6b7f185e353afccfbf65c2e70
fcf16b096158b9a8ca81e8a211c90deffc7cfbc5405a30443548cceb33aec3ffcfe40bd19a66e1ec872e21abe167d0b4062841
a02ab4357f7982bf500b
```

Ed25519 is deterministic, so the signature and the whole envelope must match exactly. Android checks this in
`mesh/src/test/java/com/ravers/mesh/OfflineGroupProtocolTest.kt` (`fixedVectorForIos`).

### Version 2

Same group, epoch, key, message id, sender, sent at, seed and nonce. The file is 5000 bytes, byte i = i mod 251. The
expected bytes of a photo ("Front left"), voice note (4200 ms), sticker (`drop_fire`), location (19.076090, -72.877426,
"within 8 m") and file piece (index 1 of 2) are in the iPhone test `Raverse-iosTests/OfflineMediaTests.swift`. Android
writes the same lines to `mesh/build/iphone-media-bytes.txt` in `MeshMediaTest.printBytesForTheIPhoneTest`. A request for pieces 0, 9
and 11 of 38:

`01111111112222333344445555555555550123456789abcdef0123456789abcdef00260000000000000a01`

## 10. Privacy

- A received offline message is never uploaded by the phone that received it. Its author's phone uploads it, with the
  same message id, once it has internet; apps show such a message once.
- Android keeps the latest 500 offline messages per group, encrypted, with their files. iPhone keeps them with the
  group's chat. Signing out deletes them, also those not sent yet.
- The mesh sender id is random per app launch. The account id and public key are inside the encrypted part, so only
  group members see who sent a message.
- With no internet, the mesh runs while a group chat is open on Android, or the app is on screen on iPhone. With "Keep
  offline chat on" it also runs in the background for up to 12 hours: on Android in a foreground service with a visible
  notification and a Stop button, on iPhone in the Bluetooth background modes, which are slower and which iOS can pause.

## 11. Nearby Partner (type `0x2A`)

Finds, likes and messages ravers close by. It uses the same radio as group chat; either can be on without the other.
Android: `NearbyChannel.kt` (`:mesh`) and `features/partner/nearby`. iPhone: `NearbyChannel.swift` and
`NearbyPartnerService.swift`. iPhones also reach each other over Apple's MultipeerConnectivity, which this does not
cover.

A Nearby packet is for the phone at the other end of the link. TTL is 1; a packet that arrives with more is dropped. It
is never relayed or stored. It waits behind group messages, in the same queue as file pieces, so its own order is kept.
Phones without Nearby on, and builds from before it, drop the type unread.

### 11a. The link

Each Bluetooth connection gets its own keys. Two phones may have two connections; each is a link of its own.

| Frame | Bytes |
|---|---|
| KEY | `01`, flags (bit0: "I don't have your key, send it"), 65-byte P-256 public key (`04`, x, y), made fresh for this link |
| DATA | `02`, counter (8 bytes, from 1), AES-256-GCM ciphertext and 16-byte tag. At most 40,000 bytes of plaintext |

`low` and `high` are the two public keys in byte order.

- `bind` = SHA-256(ASCII `RVNEARBLE1` || low || high)
- key = HKDF-SHA256(secret = ECDH x coordinate, salt = bind, info = ASCII `rvnear lo` or `rvnear hi`, 32 bytes). The phone
  with the low key sends with `rvnear lo`, the other with `rvnear hi`
- nonce = 4 zero bytes || counter; additional data = bind
- the counter must be higher than the last one accepted

A phone sends KEY with bit0 set when a link opens, then every 4 seconds, 5 times more at most, until it has the other key.
KEY with bit0 set is answered with KEY without it. A new key from the other side on an open link means it started
again: make a new own key, answer, and start a new session. The same key again with bit0 set: answer, and send the
hello again. Ignore your own key and points that are not on the curve. An empty DATA message means the other phone turned
Nearby off; the link can stay for group chat.

### 11b. What it carries

Each DATA message is one JSON object: `kind` is `hello`, `like` or `message`. Fields without a value are left out.
`photo` is base64 JPEG, at most 12 KB here. `at` is seconds since 1970, whole.

Each is signed with the account's Nearby key (P-256, registered with `nearby_key_register`): `sig` is base64 of the raw
64-byte r || s, `pk` base64 of the 65-byte key. The signed text is `RVNEAR2`, then for each field `|`, its UTF-8
byte count, `:`, and the field:

- hello: `hello`, uid, pk, proof, name, city, bio, genres (a signed text of its own), artists (the same), base64 SHA-256 of
  the photo or nothing. `proof` is base64 of `bind`, so a hello cannot be used on another link
- like: `like`, uid, to
- message: `message`, uid, to, id in lower case, at, text

A hello whose key is not one the server has for that account is refused. For an account the server has not been asked
about yet, the first key seen is kept, and the card says "Not verified yet".

### 11c. Test vector

Private keys: A = bytes `01` to `20` (hex), B = bytes `21` to `40`.

- A public `04515c3d6eb9e396b904d3feca7f54fdcd0cc1e997bf375dca515ad0a6c3b4035f4536be3a50f318fbf9a5475902a221502bef0d57e08c53b2cc0a56f17d9f9354` (the high key)
- B public `041f140146bfb1b251f84f4ddbe0d4cdcfd77afd984a9520e35794021f8312bb9eec995a08b1fa7704df3dcc0b50a9665263fb7711f95f9f8a449c5096e47c892b`
- proof `hvDpvLPA56WsGFLPmX5FdOlqtY4ByH7pzn0sM5xjZOU=`
- first DATA frame from A, `meet at the bar`: `020000000000000001bdf950f4e919378207d9ecca71613e2b98f0a351de7049a4043bd2094850de`
