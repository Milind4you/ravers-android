# Rave Bunny Tour and Feedback Implementation Plan

**Goal:** the approved tour, Send feedback and Feedback inbox in both apps.
**Spec:** docs/superpowers/specs/2026-12-23-bunny-tour-feedback-design.md
**Constraints:** no database change, no new library, no real feedback sent as a test, plain words, no dashes in copy, no commits.

Same names on both platforms:
- `Walkthrough`: `index, opened, night, done, landed, section, buttonShown, start(), next(), back(), finish(), openTab(), pick(night), complete(), land()`
- `TourStep`: `kind, tab, move, title, body, doneMove, doneTitle, doneBody`
- `FeedbackStore`: `topic, rating, message, mine, submit(), loadMine()`; `FeedbackInboxStore`: `status, items, counts, refresh(), update(item, status, reply)`

1. [ ] Bunny frames: `mascot/scripts/tour.py`, WebP into `Resources/Tour` and `assets/tour`.
2. [ ] iPhone: tour tests, `Walkthrough.swift`, `TourBunny.swift`, `TourPractice.swift`, tab host hooks.
3. [ ] iPhone: feedback tests, `Features/Feedback/*`, Profile rows.
4. [ ] Android: the same tour. 5. [ ] Android: the same feedback.
6. [ ] All tests, both builds, version 37 / 1.37, screens, APK.

**Review focus:** Next pressed during the automatic move (must not skip a step); Back to Party (pass picked again); swipe left on
the practice card; very large text; a feedback list that fails to refresh; a slow old answer landing after a newer one.
