# RAVERS Android app: project prompt

Paste this whole file as the first message in a new session, opened in this folder
(`RAVERS-app-source`). It tells you everything you need to work on the app.

## How to work with me

- I own this app. Nothing in it is locked. Any screen, colour, word, component or rule can change
  if I ask. The design docs in `docs/` describe how things are today. They are not law.
- Do exactly what I ask, and nothing extra. If a request is unclear, ask one short question first.
- Before a big change, tell me in plain words what you will change and which files. Wait for my yes.
- After a change, build and run the tests (commands below) and tell me honestly what passed and what
  you could not check. Never claim a screen looks right unless you actually saw it.
- Keep changes small and visible. Do not restyle or rename things I did not mention.
- Do not git commit unless I ask.
- User-facing text: plain words, no em or en dashes, no "not X but Y" phrasing.

## What the app is

RAVERS is a rave and techno party app for India (website: ravers.in). People find parties, buy
passes (one QR admits a group), shop merch drops, pay at the bar with Rave Tokens (a universal
wallet that works at every party), find a party partner, and talk with other ravers in a Community
board per party. Organizers and staff use the same app to run parties, check people in at the door
and take payments at the till.

## Tech stack

- Kotlin 2.1, Jetpack Compose (BOM 2024.12.01), Material3 used only for primitives. AGP 8.9.1, JVM 17.
- `applicationId` `com.ravers.android`, minSdk 26, targetSdk/compileSdk 36. Package `com.ravers.app`.
- Supabase (supabase-kt 3.0.3: auth, postgrest, storage) over Ktor OkHttp. kotlinx serialization,
  datetime, coroutines. Coil for images. CameraX + ML Kit for QR scanning. Cashfree SDK for payments.
- Backend is a Supabase project shared with the ravers.in website and an iOS app.

## Build and run

1. Android Studio (or command line with the Android SDK). Open this folder.
2. `local.properties` holds `sdk.dir`, `SUPABASE_URL`, `SUPABASE_ANON_KEY` (publishable key only)
   and `WALLET_ENABLED`. It is already filled in this copy. Never put the service_role key in the app.
3. Commands:
   - Tests: `./gradlew :app:testDebugUnitTest`
   - Debug APK: `./gradlew :app:assembleDebug` (output `app/build/outputs/apk/debug/app-debug.apk`)
   - Both, showing only failures: `./gradlew :app:testDebugUnitTest :app:assembleDebug -q 2>&1 | grep -E "FAILED|^e:"`
4. About 535 unit tests under `app/src/test`. Compose `@Preview`s exist for most screens
   (files named `*Previews.kt`), which you can check without signing in.

## Code map

`app/src/main/java/com/ravers/app/`
- `MainActivity.kt`, `RaversApplication.kt`: entry, deep links (`raverse://group/<code>` invites).
- `app/`: `RootView.kt` (tabs, navigation host, bottom bar wiring), `AppViewModel.kt` (`AppTab`
  enum: Partner, Party, Home (shown as "Shop"), Vault, Profile; Party is the launch tab),
  `Routes.kt`, `Environment.kt` (CompositionLocals), `FluidTabBar.kt` (floating icon-only bottom bar
  with a "waterline" animation), `Waterline.kt`, `IntroVideo.kt`.
- `core/theme/Theme.kt`: all design tokens. `Rv` (colours), `RvType` (type styles), `RvSpace`,
  `RvRadius`, `RvFonts`. `VenueTheme.kt` (`RvVenue`, venue map colours).
- `core/components/`: shared UI. `Buttons.kt` (`RvButton`, variants Primary, Secondary, Outline, Ghost,
  Destructive), `Components.kt` (`RvRootTopBar`, `RvTopBar`, `RvCard`, `RvTokenPill`...),
  `Brand2b.kt` (`RvEyebrow`, `RvSectionHeader`, `RvHeaderIconButton`, `RvOutlinedPill`, `RvTag`,
  `RvFeatureRow`, `RvShareCard`, `RvSignOff`, `RvWordmark`, `SignOffCopy`, `ShareCopy`), `Cards.kt`
  (party, pass ticket, door ticket, product, order, membership cards), `Containers.kt` (dialogs,
  sheets, toasts), `Controls.kt` (segmented, tabs, list rows, switch, text fields), `States.kt`
  (loading, empty, error), `RvIcons.kt`, `Ticket.kt`, `Interaction.kt` (`pressable`).
- `core/model`, `core/net`, `core/supabase`, `core/storage`, `core/wallet`, `core/util` (`Fmt`).
- `services/`: one service per backend area (Auth, Party, Commerce, Community, Organizer, Profile,
  Social, Till, Wallet, PaymentMethod, DjApplication).
- `features/`: `party` (feed, detail with Night/Venue/Passes/Group tabs, pass chooser, 3D venue
  preview), `partner` (Swipe / Nearby / Community switch), `community` (discussion board, friends
  groups, group chat, carpools), `match` (swipe deck, matches, chat), `home` (Shop, product detail),
  `checkout` (Cashfree, saved payment methods, ticket checkout), `vault` (passes, orders, cart),
  `wallet` (Rave Tokens, bar pay, admin receive), `profile` (profile, settings, edit, DJ apply, host a
  rave), `organizer` (organizer board, party editor, sales, venue editor, check-in), `till`, `auth`
  (email OTP sign-in, age gate), `wishlist`.

Other folders:
- `supabase/`: migrations (additive SQL, each with a `.down.sql`), edge functions (`wallet`, `till`,
  `gateway-webhook`), seed, tests. See `.env.example` for function env vars.
- `venue3d/`: a small web project for the 3D venue scene (run `npm install` before using it).
- `docs/`: design systems, specs and plans for every past feature (`docs/superpowers/specs`,
  `docs/superpowers/plans`), security review, wallet docs, legal.

## Current look (design direction "2b")

Described fully in `docs/design-system-2b.md`. In short:
- Always dark. Black page, bone text (#F5F2EA), red accent (Signal #F2051F, button red #F20002).
  No purple, no gradients.
- Fonts: Bricolage Grotesque (display, Title Case, sizes 48/34/26, sign-off 40) and Geist for
  everything else.
- Cards are outlined: black fill with a thin 12% white ring, radius 24, padding 20. Cards inside
  sheets and dialogs are filled grey.
- Buttons are pills. Red Primary for the one main action on a screen, bone Secondary, Outline, Ghost.
  Red never marks a selection; selected things are bone.
- Tab root header: Title case title, optional context line under it (red pin + city or party +
  chevron), round outlined icon buttons on the right.
- Small red-dot eyebrow labels in spaced capitals. Outlined tags (SOON, NEW).
- Floating capsule bottom bar, icons only (labels are read by TalkBack).
- A closing block ("Find your night. / Find your people. / Dance till sunrise." + tagline + wordmark)
  at the end of Party, Partner and Shop, and a "Bring your crew" share card on Community.
- The door pass ticket and QR block keep their own look: bone, cut corners, uppercase 40sp title.

The previous look ("2a") is in `docs/design-system-2a.md` for reference.

## Backend rules (important)

- The Supabase database is shared with the live website and the iOS app. Only make additive changes
  (new tables, columns, functions). Never drop or alter existing objects they use.
- The app only ever uses the publishable (anon) key. Security-sensitive work runs in SQL functions or
  edge functions.
- Payments go through Cashfree; the wallet gateway is in "dummy" mode.

## State of this copy

- Copied on 17 Dec 2026 from `Ravers-android`, on git branch `organizer-roles`. It includes about
  120 uncommitted changes: earlier organizer work, Community stage 1, and the full 2b restyle.
  These are all mixed in the working tree (not committed), so there is no single commit to undo
  just the restyle. Use `git diff` to see everything that changed since the last commit.
- Tests and the debug build pass in this copy.
- Not yet checked on a signed-in device: the restyled screens with real data, TalkBack on the bottom
  bar, QR scanning, share sheet and group invite deep links.

## Known small open items

- The quieter button in a pair uses different variants on different screens (Ghost, Outline,
  Secondary). A single rule would be cleaner.
- Status labels use two styles (`RvTag` outlined vs filled `Chip` in Community, Rides, DJs).
- `PassRow` in `PassChooser.kt` uses radius 16 while page cards use 24.
- The share card has no app store link to share yet.
- Party and product names saved in capitals still show in capitals.
- Later Community stages (spare-pass board, Bluetooth mesh offline chat, iOS) are designed in
  `docs/superpowers/specs/2026-12-16-community-and-mesh-design.md` but not built.
