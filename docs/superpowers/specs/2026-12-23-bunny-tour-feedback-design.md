# Rave Bunny tour, Send feedback and Feedback inbox (approved 23 Dec 2026)

**Why:** the text cards tell people about the app; the owner wants Rave Bunny to walk them through it by doing things.
Feedback has a server already (`feedback_*`, migration `20261220112046`), and no app uses it.

## Tour (both apps, same steps and words)
- The full-body bunny stands on the card (a speech bubble) over the lit tab and hops from step to step.
- Steps: Welcome (tap the bunny), Party (open the tab, pick a practice night, get a practice pass), Vault (drag the pass to
  the scanner), Partner (swipe right, "It's a Match"), Offline chat (send a message with no signal), Shop (tap the heart),
  Profile (where App tour and Send feedback are), Finish (the bunny jumps into the Rave Bunny button; tap it).
- Practice only: nothing is booked, sent or saved. Skip, Back and Next are always there.
- After a practice the bunny cheers and the tour goes on by itself, except with a screen reader or reduced motion.
- One bunny at a time: the Rave Bunny button hides during the tour and comes back when the bunny lands in it.
- Moves are rendered from the 3D file (`mascot/scripts/tour.py`) as WebP frames. No new libraries. Fonts stay.
- Starts by itself once per account, as before. Accounts that saw the old tour find this one in Profile, App tour.

## Send feedback (everyone signed in)
Last row group in Profile, under App tour. Topic (required), stars (optional), message (5 to 2000 characters), past feedback
with status and reply. The server allows 10 a day. App version and phone model go along, and the screen says so.

## Feedback inbox (super admins)
Row in Profile with the number of new messages. New, In progress, Resolved; name, email, app version; reply, change status.
A reply to a new message moves it to In progress. Replies show in the app only.

## Approaches
Rendered frames (picked: real mascot, small, no library), live 3D body (needs a new model and shader), Lottie/Rive (new
library, redraw the mascot).

## Not included
Database changes, phone notifications for replies, photos in feedback.
