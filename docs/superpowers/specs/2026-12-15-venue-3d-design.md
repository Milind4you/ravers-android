# 3D venue: map, ticket views and party themes

Status: draft for approval, 15 Dec 2026.

## Why

The venue map on a party's Venue tab looked basic and AI generated: a flat plan of coloured tiles, and a hand-drawn "3D" view made of dots. Milind wants it to look like a real room, with more motion, and wants it customizable for two people:

- Organizers set up how their room looks.
- Ravers explore it from where their ticket would put them before they buy.

## What we tested first

A throwaway build (15 Dec) replaced the map and the old stage view with one three.js scene inside a WebView. It shipped as `RAVERS-void-frequency-venue-v2.apk` and runs on the emulator and on Milind's phone.

- The overview is the map: a tilted view of the whole room with each zone outlined in its colour and labelled with its price. Drag turns the room and pinch zooms.
- Tapping a zone flies the camera to the back of that zone, just above head height. Drag looks around, pinch zooms, and tapping your own zone's floor moves you within it. "Whole venue" flies back up.
- The facts and the Book button below the scene still come from Compose and follow the zone the scene is showing.
- VOID FREQUENCY got its own theme: red haze, narrow red beams, an LED wall that is black except for one red line that swells on the kick, the lineup crawling across the wall, a red laser fan over the crowd, and "WAREHOUSE 7 / PEENYA INDUSTRIAL AREA" stencilled on the side wall.

Three things the test taught us:

1. The WebView needs explicit MATCH_PARENT layout params. With the default wrap-content height the page gets a 0 px viewport and draws nothing.
2. The scene should take only sideways drags and pinches. Vertical swipes have to reach the page, or the Venue tab can't scroll past the scene.
3. The 3D view makes a bad plan obvious. VOID FREQUENCY's saved plan puts the Front pit against the left wall beside the stage and the Main floor beside the stage on the right, so its "Front pit" view looks sideways. The editor needs to show the 3D preview while zones are being placed.

## Goals

- One 3D scene is both the map and every ticket's view, on the party page and as the live preview in the party editor.
- Each party can have its own look, picked and tuned by the organizer in the party editor and saved with the party.
- Ravers can stand anywhere inside a zone, look around, zoom, and switch zones from the scene.
- It runs smoothly on a mid-range Android phone and still works on older ones.

## Non-goals

- The iOS app and the website. The scene is plain web code so they can reuse it later, but this project is Android only.
- Seat-level maps. Zones stay standing areas.
- Live data in the scene (crowd counts, the real set times). The crowd is decoration sized by each zone's capacity and density.
- Uploading custom 3D models. Stage pieces come from a fixed kit.

## What would make this a failure

- It still reads as generic or AI made: every party looking the same, or effects for their own sake.
- The Venue tab gets slower to open or stutters while scrolling.
- An organizer can make a room that looks broken (zones inside the stage, a camera looking at a wall) without the editor warning them.
- Strobe or flashing effects that ignore reduced motion.

## Approaches considered

| | How | Gave up |
|---|---|---|
| A | Keep the hand-drawn Compose canvas, add AGSL shader effects | Still fake 3D; shaders only on Android 13+ |
| B | Native 3D with Filament (SceneView) | 5 to 10 MB more app size, every stage piece built as geometry, custom work for beams |
| C, picked | three.js scene bundled in the app's assets, shown in a WebView | A WebView inside the page and a second language to maintain |

Milind picked C because it gave the biggest jump in looks for the work and can later be shared with iOS and the website. The test build backs that up.

## Design

Everything in this section that is not listed under "Decided by Milind" is my proposal.

### The scene

- Source in `Ravers-android/venue3d/` (three.js r170, bundled with esbuild into `app/src/main/assets/venue/`). The bundle is about 540 KB and loads from `file:///android_asset`, so it works offline.
- The bridge stays the one from the test: Kotlin calls `RaversVenue.load(plan, offers, heldZone, selectedZone, theme)` and `RaversVenue.select(zoneId)`, and the page calls `RaversBridge.onReady()` and `RaversBridge.onZone(zoneId)`, where "" means the whole venue.
- One scene per screen. The WebView pauses rendering when it is off screen or the app is in the background (`RaversVenue.pause`), and the render loop stays idle while nothing moves.
- Quality tiers: full (bloom, beams, about 1,000 people) on devices that hold 50 fps or more; reduced (no bloom, half the crowd, fewer beams) otherwise; a still frame under reduced motion. The tier is picked from a two-second frame-time sample on first load and remembered.
- The old Compose map and `StageView` stay as the fallback when WebGL is unavailable.

### Themes (organizer customization)

A theme is a small JSON object saved with the party, separate from the room geometry in `venue_plan`:

```json
{ "preset": "void", "accent": "#F2051F", "beams": ["#F2051F"], "haze": 0.7,
  "led": { "style": "blade", "text": "NULLPOINT · TREMOR KAUR · ARKA" },
  "lasers": true, "strobe": false, "wall_text": ["WAREHOUSE 7", "PEENYA INDUSTRIAL AREA"],
  "stage": { "speakers": true, "truss": true, "dj_booth": true } }
```

- The preset is a live base. The saved theme holds the preset name plus only the fields the organizer changed, and the app fills the rest from the preset when it draws. Retuning a preset in an app update changes every party that hasn't overridden that field. An app that doesn't know a preset name draws Standard with the overrides on top. (My call.)
- The room shell has its own keys, so presets can differ in more than lights: `roof` (`truss`, `low`, `none`), `walls` (`warehouse`, `concrete`, `none`) and `sky` (`none`, `night`). (My call.)
- Picking a preset never turns strobe on, Bunker included; its "white strobes" are white beams. Strobe is always the organizer's own choice. (My call.) Planned presets: Standard (today's look), Void (the VOID FREQUENCY look), Bunker (low ceiling, white strobes, concrete), Open air (no roof, night sky, sodium floodlights) and Neon (multi-colour beams).
- The LED wall has four styles: bars, blade, lineup only, and poster. Poster shows the party's existing poster (`poster_path`), so there is no new upload. (My call.)
- The lineup text defaults to the party's lineup, so organizers rarely type it.
- The server validates the theme the same way it validates `venue_plan`: known keys only, colours as `#RRGGBB`, `haze` between 0 and 1, text up to 80 characters, at most 6 beam colours.
- A party without a theme gets Standard.

### Party editor

- The Venue step gets a 3D preview at the top, using the same scene. It replaces the old `StageView` preview and follows the zone being edited.
- A new "Look" section below the zones has the preset picker, then the accent colour, beams, haze, LED wall style and text, lasers, strobe, wall text and stage pieces.
- Warnings in the editor's existing problem list, so they block nothing: a zone whose line to the stage centre is more than 60° off straight ahead (−z), measured from the zone's centre, a zone closer than 1 m to the stage, and a zone partly outside the room.

### Party page (raver side)

- The Venue tab shows the scene instead of the map. The facts and the Book button below it stay as they are.
- A row of zone chips under the scene (name and price) switches zones without hunting for small zones in the 3D view. The chips are also the accessible way to use the map.
- The zone camera keeps aiming at the stage centre. A badly placed zone shows a sideways view, which is honest; the editor warning is how it gets fixed. (My call.)
- "Your spot": if the raver holds a pass, the scene opens on their zone and marks it.
- "Compare": a second tap on another zone's chip while in a zone view splits the scene into two side-by-side views. Tapping either side opens it full width.

### Accessibility and motion

- Reduced motion: a still frame, no camera flights (cuts instead), no strobe, no fan sweep.
- Strobe is off by default and never faster than 3 flashes a second.
- The scene's content description names the zone, its price and distance to the stage; the chips carry the actions.

## Decided by Milind

- Approach C, three.js in a WebView.
- Customization for both organizers and ravers.
- Themes per party, starting with VOID FREQUENCY's look.

## Left to the builder

- Where the theme lives in the database (a `venue_theme` jsonb column on parties is the obvious choice) and the matching change to `party_save`.
- The frame-time thresholds for the quality tiers.
- How the Bunker, Open air and Neon presets look, inside the rules above.
- Whether the logo style downloads the party image or receives it from Kotlin as a data URL.
