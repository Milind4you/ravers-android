# The walking app tour

Approved by the owner on 23 Dec 2026 ("Build it"). Both apps, same steps and words. No database change.

## Why
The first Rave Bunny tour kept its text on a card at the bottom and used practice widgets. The owner wants people to press the
real buttons, with the bunny walking across the screen from one to the next.

## Approaches
1. Card at the bottom with practice widgets (what 1.37 had). Safe, but people never touch the real app.
2. **Picked:** the real page under a dim, with one real button lit. The bunny walks to it and talks in a small bubble.
3. A recorded film of the app. Pretty, nothing to press.

## How it behaves
- The page dims. One real button shows through and only that button takes touches. Pressing it does what it always does.
- The bubble stands next to the bunny, above or below the button. Skip, Back and Next stay in the bubble.
- The bunny walks sideways, climbs up, hops down. It ducks when a page opens, cheers after the right press, and taps its foot
  after 8 seconds or after a press in the wrong place. A tap on the dim hurries it along.
- Reduced motion: it appears at each spot. Screen readers use the bubble; the page behind is hidden from them.

## Route
| Chapter | Steps |
|---|---|
| Shop | tap the bunny, heart a product, press Party |
| Party | open a party, pick a pass type, see the booking button, press Back, press Vault |
| Vault | open your pass and close it (with no pass: see where it will appear), press Partner |
| Partner | swipe a practice card, press Community, open Offline Groups, press Back, press Profile |
| Profile | open Send feedback, press Back, press Shop |
| Finish | the bunny jumps into its button at the top right; pressing it opens the real chat |

## Safety
- The swipe card is a practice card: a real swipe would send a like to a real person.
- The booking button is lit but covered. Nothing is booked.
- A product saved during the tour leaves the wishlist when the tour ends.
- A button that is not there after 3.5 seconds (no parties, no internet) is skipped.

## Code
- `Walkthrough`: the steps and rules. `TourSpot` tags the real buttons and reports where they are.
- `TourPath`: where the bunny and the bubble go. Plain functions with tests.
- `TourBunny`, `WalkthroughOverlay`, `TourPractice`: drawing. Pictures come from `mascot/scripts/tour.py`.
