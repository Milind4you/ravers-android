# AI party planner

Approved 19 Dec 2026. The user asked for an in-app AI that suggests nearby parties with clothing, groups and
communities, opened from a 3D button at the top right that carries the RAVERS.IN logo, by chat or speech.

## Approaches for the button
1. Liquid metal orb. Previewed and turned down: it could belong to any app, and the logo would sit on top of it.
2. 3D turning letters of the full wordmark. Unreadable at 44dp.
3. **Picked:** the logo's two interlocking triangles as solid red lacquer. The logo is the 3D object. At
   rest a streak of light crosses it every few seconds. On opening, the halves split, turn once and lock with a
   flash. They open and send out outlines while listening, and turn against each other while thinking.

## Where it lives
One button for Party, Shop and Vault, fixed at the top right above the scrolling content. Each header keeps an empty
slot for it (`RvRootTopBar(plannerSlot = true)`), so tokens, wishlist and cart always sit to its left.

## Parts
- `core/components/LogoMark3d.kt`: the mark. Shader on Android 13+, the flat logo with a turn below that. Still when
  reduced motion is on.
- `features/planner/`: button and overlay, chat, voice, store, crews screen.
- `features/planner/IntentModel.kt`: the AI model. A small softmax classifier that trains on the phone at first use
  from the example sentences in the same file (English and Roman-script Hindi). To teach it something, add examples.
- `features/planner/PlannerSlots.kt`: reads city, music, dates, budget and clothing words.
- `features/planner/PlannerBrain.kt`: ranks real parties, shop items and crews, writes the answer, remembers the last one.
- `services/PlannerService.kt`: the request and reply types.
- The first version asked Claude through a `planner` Edge Function and a `planner_usage` table. Both were retired on
  19 Dec 2026 when the model moved on device.

## Rules
- The AI uses the message, city and music taste, on the phone. Only the crew lookup goes to the server, by party id.
- It only suggests. Buying, joining and starting a crew need the user's tap.
- The microphone is asked for on the first mic tap. Typing works without it.
- No key and no cost per message.
