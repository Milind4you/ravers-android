# Party edit rights Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** The organizer decides who on the team can edit the party, the server enforces it, and super admin tools live only in Organizers.

**Architecture:** One flag on `wallet.party_admins`, checked by the existing server functions. `organizer_overview()` tells the apps what the caller may do; the apps only show or hide controls.

**Tech Stack:** Postgres (Supabase), Kotlin and Compose, Swift and SwiftUI.

**Spec:** `docs/superpowers/specs/2026-12-23-party-edit-rights-design.md`

## Global Constraints

- Paths: Android `/Users/milindsharma/Desktop/RAVERS-apps/android`, iPhone `/Users/milindsharma/Desktop/RAVERS-apps/ios`.
- No git commits or pushes unless the owner asks. No new dependencies. The website is not edited.
- Text people read: plain words, no em or en dashes, no "not X but Y".
- No real party, team or switch is changed as a test.

## Review Focus

1. The new app talks to a server without the change: missing `can_edit` / `can_manage` counts as no for admins and yes for super admins.
2. The organizer opens an old draft made with a party pass: they can still save it.
3. A switch is flipped just as the member is removed: "That person isn't on the team any more."
4. A 5 second refresh lands while a switch is saving: the switch keeps the new value until the server answers.
5. A person who took payments but has left the team: no switch and no tag.

### Task 1: Database

**Files:** create `supabase/migrations/202612230038_party_edit_rights.sql` and `.down.sql`, `supabase/tests/sql/edit_rights/{run.sh,test.sql}`.
**Produces:** `public.party_member_edit_set(p_eid int, p_user uuid, p_can_edit boolean) -> {ok, can_edit}` or `{ok:false, code}` with `NOT_ADMIN`, `NOT_FOUND`, `BAD_REQUEST`; `organizer_overview()` parties gain `can_edit`, `can_manage`; members gain `can_edit`, `is_organizer`.

- [ ] Write `test.sql` with every cell of the spec's table, for the right party and another party. Run it: it fails, because the function doesn't exist.
- [ ] Write the migration exactly as the spec has it. Run `run.sh`: PASS, and the down script restores the old rules.
- [ ] Run `supabase/tests/sql/run.sh`: 227 passed, 0 failed.
- [ ] Apply to the live project, compare the live rules with the local ones, and check that all parties, team rows and tickets are unchanged.

### Task 2: Android rules and store

**Files:** modify `core/wallet/OrganizerModels.kt`, `services/OrganizerService.kt`, `features/organizer/{OrganizerStore,OrganizerView}.kt`, test fakes; create `features/organizer/PartyRights.kt`, test `walletcore/PartyRightsTest.kt`.
**Produces:** `PartyTotals.canEdit/canManage`, `AdminTotal.canEdit/isOrganizer`, `canEditParty(role, party)`, `canManageTeam(role, party)`, `editControl(admin, manage): EditControl` (`None`, `Tag`, `Switch`), `OrganizerStore.setCanEdit(eid, userId, on): String?`, `OrganizerStore.canEditShown(eid, admin): Boolean`, `OrganizerStore.savingEdit(eid, userId): Boolean`.

- [ ] Write tests for the four roles, for a server without the new fields, for a refused switch going back, and for a refresh during a save. See them fail.
- [ ] Implement, see them pass.

### Task 3: Android screens

**Files:** modify `features/organizer/{OrganizerView,HostAdminViews,OrganizerPreviews}.kt`.

- [ ] Party screen: hide Ticket sales and Edit without the right; Organizer tag, switch or "Can edit" tag; "Add to team" only for managers.
- [ ] Organizer tools: drop tabs, alerts, requests, earnings, all-parties total.
- [ ] Organizers: payment alerts, earnings with the total, passes, search and list, people with Remove, hidden posts.

### Task 4: iPhone rules, store and screens

**Files:** modify `Features/Organizer/{OrganizerStore,OrganizerView,OrganizersView}.swift`; create `Features/Organizer/PartyRights.swift`, `Raverse-iosTests/PartyRightsTests.swift`.

- [ ] Same rules, names and tests as Task 2, then the same screens as Task 3 (without the people list, which is Android only).

### Task 5: Check

- [ ] Android: `./gradlew --parallel :app:testDebugUnitTest :mesh:testDebugUnitTest :app:assembleRelease`. iPhone: full test suite.
- [ ] Look at the iPhone screens as super admin. Organizer and member screens with test data.
