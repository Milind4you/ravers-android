# Who can edit a party, and a clear split between super admin and organizer

Date: 2026-12-23. Apps: Android and iPhone, one Supabase backend shared with the live website.
Status: approved by the owner on 2026-12-23.

## Why

Super admins control everything on RAVERS.IN. Organizers and their team should only run their own party.
Two things break that today:

1. Everyone on a party's team has full organizer power on the server. A person added only to take payments can
   edit and unpublish the party, see its sales, and remove the organizer from the team.
2. Super admin tools sit inside "Organizer tools", next to the tools for running a party.

## What the owner decided

- "Organizers" in Profile is for super admins only.
- "Organizer tools" is for party admins, organizers and super admins.
- An admin can edit only their own party.
- The organizer can always edit, and decides which team members can edit too.
- The server stores and enforces the choice.

## Who can do what

| | Super admin | Organizer | Member, edit on | Member, edit off |
|---|---|---|---|---|
| Check in guests, take payments | Yes | Yes | Yes | Yes |
| See the party total and the team list | Yes | Yes | Yes | Yes |
| Edit, publish, unpublish, see ticket sales | Yes | Yes | Yes | No |
| Add or remove team members, set the switch | Yes | Yes | No | No |
| Remove the organizer | Yes | No | No | No |
| Cancel or delete the party | Yes | No | No | No |

Everything in the organizer and member columns applies to their own parties only.

The **organizer** of a party is the person on its team who asked to host it, or who created it with a party
pass. A party made by a super admin has no organizer, so super admins set the switches there. Seven of the
eight parties are like that today.

## Goals

- The rule holds on the server, so an older app or the website can't get around it.
- Nobody who can work today loses access. The only person on any team now is that party's organizer.

## Non-goals

- No change to how passes, payments, refunds, check-in or hiding community posts work.
- No website change. The website keeps working, but it may show an Edit or team button that the server refuses.
- No way to make someone else the organizer.
- "Party requests" stays its own row in Profile for super admins.

## Approaches considered

1. **A switch stored on the server (chosen).** Works against every app version. Needs a database change.
2. **Hide the button in the apps only.** Quicker, but an older app or the website could still edit.

## Calls made while writing this (correct any of them)

- New team members start with editing off.
- Members with editing off can't see ticket sales.
- Members with editing on can't manage the team or give others edit rights.
- The limit of 4 team members besides the organizer stays, whatever their switch says.
- Turning the switch on or off needs no confirmation, because it can be flipped back.
- If someone is removed and added again, editing starts off again.

## Screens

### One party, Team list (both apps)

What the organizer and super admins see:

    Team
    1  Asha   Organizer
       12 entries, 3 payments
    2  Rohan                                   [remove]
       40 entries, 9 payments
       Can edit party                          [ on ]

- The switch shows only to people who can manage the team, and never on the organizer's own row.
- A member who can't manage the team sees a small "Can edit" tag in place of the switch.
- While a change is saving, that switch can't be tapped. If saving fails, it goes back and the reason shows.
- The remove button is hidden on the organizer's row for everyone except super admins.
- "Edit party page" and "Ticket sales" are hidden from members with editing off, on the party screen and cards.
- "Add to team" (Android) and "Add a payment receiver" (iPhone) show only to people who can manage the team.
  Their hint adds: "They can check in guests and take payments. Turn on Can edit party to let them change it too."

### Organizer tools (everyone who runs parties)

Create party (super admins and pass holders), the parties, and Host a Party. A super admin sees every party and
keeps "Delete" on each one. The Parties / Organizers tabs on Android go away.

### Organizers (super admins only)

Everything that is about all of RAVERS.IN moves here from Organizer tools, in this order:

1. Payment alerts
2. Organizer earnings, with the total of all parties
3. Party passes: let someone create one party, and take back an unused pass
4. Search and the list of organizers, as now
5. Android only, as now: the list of people who run parties, with Remove
6. Hidden posts

The "Host a Party requests" card in Organizer tools is dropped, because Profile already has "Party requests".

## Database change

One new migration, `202612230038_party_edit_rights.sql`, with a `.down.sql` that puts the old rules back.

New things (nothing existing uses them):

```sql
alter table wallet.party_admins add column if not exists can_edit boolean not null default false;

-- On the party's team, and asked to host it or created it.
create or replace function wallet_private.is_party_organizer(p_user uuid, p_eid int)
returns boolean language sql stable security definer set search_path = '' as $$
    select p_user is not null and p_eid is not null
           and exists (select 1 from wallet.party_admins pa
                         join wallet.events e on e.eid = pa.eid
                        where pa.eid = p_eid and pa.user_id = p_user
                          and (exists (select 1 from public.parties p
                                        where p.id = e.event_ref and p.created_by = p_user)
                               or exists (select 1 from public.host_party_requests q
                                           where q.party_id = e.event_ref and q.user_id = p_user)));
$$;

-- Who may change a party's team and its switches.
create or replace function wallet_private.can_manage_team(p_user uuid, p_eid int)
returns boolean language sql stable security definer set search_path = '' as $$
    select wallet_private.is_admin(p_user) or wallet_private.is_party_organizer(p_user, p_eid);
$$;

-- The switch.
create or replace function public.party_member_edit_set(p_eid int, p_user uuid, p_can_edit boolean)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
    v_now     boolean;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if p_eid is null or p_user is null or p_can_edit is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    if not wallet_private.can_manage_team(v_actor, p_eid) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    -- The organizer can always edit.
    if wallet_private.is_party_organizer(p_user, p_eid) then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select pa.can_edit into v_now from wallet.party_admins pa
     where pa.eid = p_eid and pa.user_id = p_user for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if v_now is distinct from p_can_edit then
        update wallet.party_admins pa set can_edit = p_can_edit where pa.eid = p_eid and pa.user_id = p_user;
        insert into wallet.admin_role_log (actor, target, action)
        values (v_actor, p_user, case when p_can_edit then 'edit_give' else 'edit_revoke' end);
    end if;
    return jsonb_build_object('ok', true, 'can_edit', p_can_edit);
end;
$$;

revoke all on function wallet_private.is_party_organizer(uuid, int) from public, anon, authenticated;
revoke all on function wallet_private.can_manage_team(uuid, int) from public, anon, authenticated;
revoke all on function public.party_member_edit_set(int, uuid, boolean) from public, anon;
grant execute on function public.party_member_edit_set(int, uuid, boolean) to authenticated;
```

Existing things that change. The website and both apps use these, so this is the part that needs a clear yes:

| Existing rule | Change |
|---|---|
| `wallet.admin_role_log` allowed actions | Also allows `edit_give` and `edit_revoke`. The six it has now stay. |
| `wallet_private.can_edit_party` | A team member needs `can_edit`, or must be the organizer. Saving, publishing, unpublishing, seeing the draft and changing the poster all follow this one rule. |
| `public.party_admin_set` | The caller must pass `can_manage_team`. Before, any team member could. Only a super admin can remove the organizer. |
| `public.party_sales` | The caller must also pass `can_edit_party`. Before, any team member could see sales. |
| `public.organizer_overview` | Answers four more things: `can_edit` and `can_manage` for the caller on each party, and `can_edit` and `is_organizer` for each team member. Nothing it answers now changes. |

```sql
create or replace function wallet_private.can_edit_party(p_user uuid, p_id text)
returns boolean language sql stable security definer set search_path = '' as $$
    select p_user is not null and p_id is not null
           and (wallet_private.is_admin(p_user)
                or exists (select 1 from wallet.party_admins pa
                             join wallet.events e on e.eid = pa.eid
                            where pa.user_id = p_user and e.event_ref = p_id
                              and (pa.can_edit or wallet_private.is_party_organizer(p_user, pa.eid))));
$$;

alter table wallet.admin_role_log drop constraint admin_role_log_action_check;
alter table wallet.admin_role_log add constraint admin_role_log_action_check
    check (action in ('grant', 'revoke', 'party_add', 'party_remove', 'pass_give', 'pass_revoke',
                      'edit_give', 'edit_revoke'));

-- party_admin_set: replaces the is_party_admin check.
if not wallet_private.can_manage_team(v_actor, p_eid) then
    return wallet_private.err('NOT_ADMIN');
end if;
-- party_admin_set: new, before the delete.
if not p_add and not wallet_private.is_admin(v_actor)
   and wallet_private.is_party_organizer(v_target, p_eid) then
    return wallet_private.err('NOT_ADMIN');
end if;

-- party_sales: the is_party_admin check stays first; this is added after v_ref is read.
if not wallet_private.can_edit_party(v_actor, v_ref) then
    return wallet_private.err('NOT_ADMIN');
end if;

-- organizer_overview: added to each team member, and to each party.
'can_edit',     coalesce(p2.can_edit, false) or wallet_private.is_party_organizer(m.user_id, m.eid),
'is_organizer', wallet_private.is_party_organizer(m.user_id, m.eid)
'can_edit',     wallet_private.can_edit_party(v_user, e.event_ref),
'can_manage',   wallet_private.can_manage_team(v_user, e.eid)
```

No rows are changed or deleted. Checking in guests and taking payments keep using `is_party_admin`, which does
not change.

## Order of release

1. Apply the database change. Apps already installed keep working. In those versions a member with editing off
   still sees Edit and Sales, and the server refuses them.
2. Release both apps with the switch.

Until step 2, only a new app version can turn editing on. No current team member needs it.

## Known limit

If a super admin removes an organizer and the party is later unpublished and published again, the server adds the
organizer back. That is how it works today and the app says so before a removal. A member with editing on could
cause it by republishing.

## Checks

- Database, on a local copy first: every cell of the table above, for the right party and for another party;
  the switch on, off and twice; removing the organizer as organizer, member and super admin; a removed member
  added again; a stranger and a signed-out caller; the down migration.
- Existing database tests all pass. Any test that expects a plain team member to edit is updated on purpose and
  named in the report.
- Apps: tests for which buttons and switches show for each of the four roles, and a failed switch going back.
- iPhone screens in the simulator as super admin. Organizer and member screens are checked with test data,
  because the real accounts belong to other people. No real switch, team or party is changed as a test.
