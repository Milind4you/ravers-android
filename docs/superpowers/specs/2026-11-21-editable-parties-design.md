# Editable parties: design

## Why
Parties are hard-coded today: `PartyStore.curatedEvents()` and `CatalogDoors` in the app, three rows in
`wallet.events`, and pass prices seeded into `wallet.catalog_prices` by hand. Changing a poster, a date, the
lineup or a price needs a new APK and a migration. The owner wants to create parties and change their
posters, details and 3D venue view without shipping an app update.

## Decisions (owner, 21 Nov)
- The editor lives **in the app**, inside Organizer, for **super admins only**. Party admins and users never
  see it.
- The 3D view is **built from zones drawn on a floor map**: room size plus rectangular zones (name, colour,
  capacity, ticket tier). The existing renderer (`VenuePlan` → `VenuePreview` / `StageCamera`) draws it, as it
  does today for the built-in room.

## Goals / non-goals / anti-goals
- Goals: create, edit, publish, unpublish and cancel parties from the phone; upload a poster; edit name,
  venue, city, address, start and end, genres, about text, lineup, passes (name, price, capacity, perks) and the
  venue plan; the app shows published parties from the server; ticket prices used by token checkout and
  Cashfree come from the same data; a newly published party can take payments without a migration.
- Non-goals: organizers editing their own parties (only super admins for now); seat maps; uploading 3D
  models; multiple stages per party; scheduled publishing; iOS.
- Anti-goals: a user or party admin able to change a party; a price in the app that differs from the price
  the server charges; a published party disappearing from people who hold a pass for it; an edit that breaks
  passes already sold.

## Approaches considered
1. **One `public.parties` table read by the app, written only through super-admin RPCs (chosen).** Publishing
   keeps `wallet.events` and `wallet.catalog_prices` in step in the same transaction.
2. A headless CMS (e.g. Sanity, Strapi): a nicer editor, but a second system with its own auth, and prices would
   have to be synced into Supabase. Rejected: it was the owner's call to edit in the app.
3. Remote JSON file in Storage: no write rules, no validation, nothing keeps prices in sync. Rejected.

## Design

### Database (migration `2026112100xx_parties.sql` + `.down.sql`)
- **`public.parties`**:
  - Columns: `id text pk` (the event ref, e.g. `evt-void-frequency`, `^[a-z0-9-]{3,64}$`), `name`, `venue`,
    `city`, `address`, `starts_at`, `ends_at`, `genres text[]`, `about`, `about_title`, `poster_path` (Storage
    object path), `lineup jsonb`, `passes jsonb`, `venue_plan jsonb`, `status`, `created_by`, `updated_at`.
  - `lineup` holds `[{time, artist, is_headline}]`.
  - `passes` holds `[{id, name, price, capacity, perks[], zone_id}]`. Prices are whole rupees ≥ 1, and pass
    ids are unique within the party.
  - `venue_plan` matches `VenuePlan`: `{min_x, max_x, min_z, max_z, stage:{x0,z0,x1,z1}, zones:[{id, name,
    color, area, elevation, capacity, view, entry, includes[]}], landmarks:[{label,x,z}], default_zone}`.
  - `status` is `draft | published | cancelled`.
  - RLS: `select` for `anon` and `authenticated` only where `status in ('published','cancelled')`. There are
    no direct writes.
- **Writes**: `public.party_save(p jsonb)` and `public.party_set_status(p_id text, p_status text)`.
  - Both are SECURITY DEFINER and executable by `authenticated`. They require `wallet_private.is_admin(auth.uid())`
    (super admin), else `NOT_ADMIN`.
  - `party_save` validates every field (dates `ends_at > starts_at`, prices, ids, zone ids that `passes` refer to
    exist, the plan's zones inside the room) and returns `{ok, code}`.
- **Publish keeps the rest in step** (inside `party_save` / `party_set_status`, same transaction):
  - Upserts `wallet.events` (`event_ref = id`, name, `starts_at`, `ends_at`). A published party is open for
    payments, and a cancelled one is closed.
  - Upserts `wallet.catalog_prices` rows `kind='pass', ref='<id>:<pass_id>'` with the price. A pass removed
    from a party keeps its price row, so tickets already sold still validate.
  - A pass that has sales can't change price or be removed. Its capacity can rise but not fall below the
    number sold. Violations return `PASS_SOLD`.
- **Seed**: the three curated parties (VOID FREQUENCY, BASSMENT 004, BASSMENT 005) go into `parties` with
  their current posters, lineups, passes and the built-in warehouse plan, so nothing changes for users on day
  one.
- **Posters**: Storage bucket `party-posters`, public read. Insert, update and delete are allowed only for
  super admins (storage policy calling a definer helper). JPEG/PNG/WebP, max 5 MB, and the app downscales to
  1600 px before upload.

### App
- **Data**:
  - `PartyStore` loads published parties from `public.parties` into the existing `Event` model. The poster
    becomes a URL: `RvImage` gains URL support through the existing image loader; if there is none, a small
    loader is the builder's call, and it needs a new-dependency ask.
  - Parties are cached on disk for offline start. The bundled curated list is the fallback on first launch
    with no network.
  - `CatalogDoors` and hard-coded dates are removed, and `scheduledDate` comes from `starts_at`.
- **Venue plan**: `VenuePlan` becomes `@Serializable`, with colours as `#RRGGBB`. The party's `venue_plan`
  drives the map, the 3D view and zone tickets. A party with no plan uses the built-in warehouse room.
- **Editor** (Organizer → Parties → "Create party", or "Edit" on a party; super admins only):
  1. **Details**: name, poster (pick from gallery, crop to 4:5), venue, city, address, start and end, genres,
     about.
  2. **Lineup**: rows of time, artist and headline, which can be added, removed and reordered.
  3. **Passes**: name, price, capacity, perks and zone. Sold passes are locked as above.
  4. **Venue**: room width and depth. A top-down map where zones are rectangles you drag, resize and name, with a
     colour picker, capacity, elevation and an "include" list. A live 3D preview uses the existing renderer.
  5. **Review**: save as draft, publish, unpublish, or cancel the party.
  - All edits are validated in the app with the same rules as the server, and server errors are shown.
- **Organizer** lists drafts too (super admins only), with a status chip.

### Tests
- SQL:
  - Only super admins can save or change status.
  - Validation errors.
  - Publishing creates the `wallet.events` row and the catalog prices.
  - Sold-pass lock.
  - Cancel closes payments.
  - RLS: drafts are invisible to users.
  - The seed matches the old curated catalog.
  - Down migration.
- App:
  - Party JSON → `Event` / `VenuePlan` mapping.
  - Editor validation rules.
  - Plan geometry: zones clamp inside the room and must not overlap the stage.
- Emulator: the super admin creates a party with a poster and a two-zone plan and publishes it; a user sees it,
  views the 3D preview and buys a pass with tokens; the price is edited before any sale and locked after one.

## Left to the builder
Exact editor layout within the existing design system, the gestures on the map, crop UI, empty and error copy,
image loader choice (ask first if it is a new dependency), migration split.

## Builder's calls (after review, 21 Nov)
- **Sold** = tickets for that pass with `payment_status = 'paid'`, summed by quantity. Pending tickets older than
  30 minutes never count. **Capacity is enforced** at booking (`bookTicket` / pay routes refuse `SOLD_OUT` when
  paid + pending-under-30-min would exceed it).
- **Stable ids:** the seed reuses the existing `wallet.events` rows by `event_ref` (eids 1–3 keep their
  vendors, party admins, receipts and tickets). Publish upserts by `event_ref`; `eid` never changes.
- **Pass holders keep their party:** a pass holder whose party is unpublished or cancelled still sees it,
  built from the ticket's `event` snapshot (already stored in `tickets.event`), with a "Cancelled" or "No longer
  listed" chip.
- **Zones:** `passZones` is derived from `passes.zone_id`; `crowd_density` is added to the zone JSON
  (default 1.5).
- **Pass mapping:** `perks[]` joins to the existing `Pass.detail`; `remaining` = capacity − sold, from the
  server.
- **Times:** venues are in India; `startTimeText` / `endTimeText` derive from `starts_at` / `ends_at` in
  Asia/Kolkata.
- **Images:** Coil is already in the app and `RvImage` already loads URLs, so no new dependency.
- **Cancelling a party refunds pass buyers as Rave Tokens (owner, 21 Nov).** `party_set_status(..,'cancelled')`,
  in the same transaction, sets every paid ticket for the party to `Cancelled` and credits each buyer the
  ticket's paid total as a new token lot (valid 1 year, extending their balance like any load). Ledger:
  `ticket_revenue` → the buyer's purse (kind `refund`), once per ticket. A token-paid ticket gets its exact lots
  back via `restore_lots`, a card/UPI-paid one gets a new lot. Pending tickets become `Cancelled` with no credit.
  Buyers see "Party cancelled · N tokens refunded" in their history.
