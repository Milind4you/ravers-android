-- 0025 · Speed up: no N+1 queries, indexes for what the apps search and sort by.
--
-- Plain words:
--   * Before, these functions looked things up once PER ROW (one extra lookup per raver, per party,
--     per team member). Now each one reads every table once and joins the results ("set based").
--   * Two helper views do the shared work:
--       social_private.eligible_users  – who may use Partner (adult, confirmed email, purchase rule)
--       social_private.profile_cards   – the card the apps show for a raver
--   * New indexes match the columns the apps filter and sort by.
-- Replies are the same shape as before, so the apps don't need to change for this.

-- ── Indexes ───────────────────────────────────────────────────────────────────────────────
-- Partner deck: discoverable, complete profiles, oldest first.
create index if not exists profiles_deck_idx on public.profiles (created_at, id)
    where is_discoverable and is_profile_complete;
-- Party list sorted by date.
create index if not exists parties_status_starts_idx on public.parties (status, starts_at);
-- Door scans per team member.
create index if not exists tickets_used_by_event_idx on public.tickets (event_id, used_by)
    where status = 'Used';
-- Cart, in the order items were added.
create index if not exists vault_items_user_created_idx on public.vault_items (user_id, created_at);
-- Partner chat: newest first, ties broken by id (matches the apps' sort exactly).
create index if not exists partner_messages_match_created_id_idx
    on public.partner_messages (match_id, created_at desc, id desc);
drop index if exists public.partner_messages_thread;

-- ── Shared views (only the functions below use them) ──────────────────────────────────────
create or replace view social_private.eligible_users with (security_invoker = true) as
select u.id
  from auth.users u
  join public.profile_age a on a.user_id = u.id
                           and a.birth_date <= (current_date - interval '18 years')::date
 where u.email_confirmed_at is not null
   and coalesce(u.email, '') <> ''
   and not coalesce(u.is_anonymous, false)
   and (
        (select coalesce(wallet_private.cfg('partner_requires_purchase') = 'true'::jsonb, true)) is false
        or exists (select 1 from public.orders o where o.user_id = u.id
                    and o.payment_status = 'paid' and o.status <> 'Cancelled'
                    and jsonb_array_length(o.items) > 0)
        or exists (select 1 from public.tickets t where t.user_id = u.id
                    and t.payment_status = 'paid' and t.status in ('Confirmed', 'Used')));

create or replace view social_private.profile_cards with (security_invoker = true) as
select p.id,
       jsonb_build_object('id', p.id, 'name', p.display_name,
           'age', coalesce(extract(year from age(current_date, a.birth_date))::int, 0),
           'distanceKm', 0, 'imageName', coalesce(p.avatar_path, ''),
           'genres', coalesce(pr.genres, '{}'), 'artists', coalesce(pr.favorite_artists, '{}'),
           'anthem', p.personality, 'bio', p.personality,
           'city', case when coalesce(pr.show_my_area, true) then p.city else null end) as card
  from public.profiles p
  left join public.profile_preferences pr on pr.user_id = p.id
  left join public.profile_age a on a.user_id = p.id;

revoke all on social_private.eligible_users, social_private.profile_cards from public, anon, authenticated;

-- ── Partner deck ──────────────────────────────────────────────────────────────────────────
create or replace function public.get_partner_candidates()
 returns setof jsonb
 language plpgsql
 stable security definer
 set search_path to ''
as $function$
declare
    v_me uuid := auth.uid();
begin
    if not social_private.partner_eligible(v_me) then
        raise exception 'Partner access requires an eligible purchase.' using errcode = '42501';
    end if;
    return query
    select c.card
      from public.profiles p
      join social_private.eligible_users e on e.id = p.id
      join social_private.profile_cards c on c.id = p.id
     where p.id <> v_me and p.is_discoverable and p.is_profile_complete
       and btrim(p.display_name) <> ''
       and not exists (select 1 from public.partner_blocks b
                        where (b.blocker_id = v_me and b.blocked_id = p.id)
                           or (b.blocker_id = p.id and b.blocked_id = v_me))
       and not exists (select 1 from public.partner_swipes s
                        where s.swiper_id = v_me and s.target_id = p.id)
     order by p.created_at, p.id
     limit 40;
end;
$function$;

-- ── Partner matches ───────────────────────────────────────────────────────────────────────
create or replace function public.get_partner_matches()
 returns table(id uuid, matched_at timestamp with time zone, chat_unlocks_at timestamp with time zone, raver jsonb)
 language sql
 stable security definer
 set search_path to ''
as $function$
    select m.id, m.matched_at, m.chat_unlocks_at, c.card
      from public.partner_matches m
      join social_private.profile_cards c
        on c.id = case when m.user_a = (select auth.uid()) then m.user_b else m.user_a end
     where (select auth.uid()) in (m.user_a, m.user_b)
       and m.ended_at is null
       and not exists (select 1 from public.partner_blocks b
                        where (b.blocker_id = m.user_a and b.blocked_id = m.user_b)
                           or (b.blocker_id = m.user_b and b.blocked_id = m.user_a))
       and m.user_a in (select e.id from social_private.eligible_users e)
       and m.user_b in (select e.id from social_private.eligible_users e)
     order by m.matched_at desc;
$function$;

-- ── Seats left per pass ───────────────────────────────────────────────────────────────────
create or replace function public.party_pass_remaining()
 returns jsonb
 language sql
 stable security definer
 set search_path to ''
as $function$
    with live as (
        select p.id, p.passes from public.parties p where p.status in ('published', 'cancelled')
    ), sold as (
        select t.event_id, t.tier->>'id' as tier_id, sum(t.quantity)::int as n
          from public.tickets t
         where t.event_id in (select id from live)
           and (t.payment_status = 'paid'
                or (t.payment_status = 'pending' and t.status <> 'Cancelled'
                    and t.booked_at > now() - interval '30 minutes'))
         group by 1, 2
    )
    select coalesce(jsonb_object_agg(l.id, coalesce((
               select jsonb_object_agg(x->>'id', greatest(0, (x->>'capacity')::int - coalesce(s.n, 0)))
                 from jsonb_array_elements(l.passes) x
                 left join sold s on s.event_id = l.id and s.tier_id = x->>'id'), '{}'::jsonb)), '{}'::jsonb)
      from live l;
$function$;

-- ── Organizer overview ────────────────────────────────────────────────────────────────────
create or replace function public.organizer_overview()
 returns jsonb
 language plpgsql
 stable security definer
 set search_path to ''
as $function$
declare
    v_user    uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_user);
    v_super   boolean;
    v_pass    boolean;
    v_parties jsonb;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    v_super := wallet_private.is_admin(v_user);
    v_pass := not v_super and wallet_private.has_party_pass(v_user);
    if not v_super and not v_pass
       and not exists (select 1 from wallet.party_admins pa where pa.user_id = v_user) then
        return wallet_private.err('NOT_ADMIN');
    end if;

    with ev as (                                   -- the parties this person may see
        select e.eid, e.event_ref, e.name, e.starts_at, e.status
          from wallet.events e
         where e.deleted_at is null
           and (v_super or exists (select 1 from wallet.party_admins pa
                                    where pa.eid = e.eid and pa.user_id = v_user))
    ), rc as (                                     -- token payments per team member
        select r.eid, r.admin_user, sum(r.amount)::bigint as total, count(*)::int as receipts,
               max(r.accepted_at) as last_at
          from wallet.admin_receipts r
         where r.eid in (select eid from ev)
         group by 1, 2
    ), tk as (                                     -- door scans per team member
        select t.event_id, t.used_by, sum(t.quantity)::int as checked_in, count(*)::int as check_ins
          from public.tickets t
         where t.status = 'Used' and t.used_by is not null
           and t.event_id in (select event_ref from ev)
         group by 1, 2
    ), ct as (                                     -- people inside / expected per party
        select t.event_id,
               coalesce(sum(t.quantity) filter (where t.status = 'Used'), 0)::int as admitted,
               coalesce(sum(t.quantity) filter (where t.payment_status = 'paid'
                                                  and t.status in ('Confirmed', 'Used')), 0)::int as expected
          from public.tickets t
         where t.event_id in (select event_ref from ev)
         group by 1
    ), pa as (
        select pa.eid, pa.user_id from wallet.party_admins pa where pa.eid in (select eid from ev)
    ), mem as (                                    -- everyone who belongs on the team list
        select eid, user_id from pa
        union select eid, admin_user from rc
        union select e.eid, tk.used_by from tk join ev e on e.event_ref = tk.event_id
    ), adm as (
        select m.eid,
               jsonb_agg(jsonb_build_object(
                   'user_id', m.user_id, 'email', u.email,
                   'name', nullif(btrim(pr.display_name), ''),
                   'total', coalesce(rc.total, 0), 'receipts', coalesce(rc.receipts, 0),
                   'last_at', rc.last_at,
                   'checked_in', coalesce(tk.checked_in, 0), 'check_ins', coalesce(tk.check_ins, 0),
                   'is_party_admin', p2.user_id is not null)
                   order by coalesce(rc.total, 0) desc, coalesce(tk.checked_in, 0) desc, u.email, m.user_id) as admins
          from mem m
          join ev e on e.eid = m.eid
          left join rc on rc.eid = m.eid and rc.admin_user is not distinct from m.user_id
          left join tk on tk.event_id = e.event_ref and tk.used_by = m.user_id
          left join pa p2 on p2.eid = m.eid and p2.user_id = m.user_id
          left join auth.users u on u.id = m.user_id
          left join public.profiles pr on pr.id = m.user_id
         group by m.eid
    ), tot as (
        select eid, sum(total)::bigint as total from rc group by eid
    )
    select jsonb_agg(jsonb_build_object(
               'eid', e.eid, 'event_ref', e.event_ref, 'name', e.name, 'starts_at', e.starts_at,
               'status', e.status,
               'total', coalesce(tot.total, 0),
               'admitted', coalesce(ct.admitted, 0),
               'expected', coalesce(ct.expected, 0),
               'admins', coalesce(adm.admins, '[]'::jsonb))
               order by e.starts_at, e.eid)
      into v_parties
      from ev e
      left join tot on tot.eid = e.eid
      left join ct on ct.event_id = e.event_ref
      left join adm on adm.eid = e.eid;

    return jsonb_build_object(
        'ok', true,
        'role', case when v_super then 'super_admin' else 'admin' end,
        'has_party_pass', v_pass,
        'parties', coalesce(v_parties, '[]'::jsonb));
end;
$function$;
