-- Party sales dashboard (2026-12-15): one read-only call for a party's ticket sales, for its admins and super
-- admins. Organizers can't read other people's tickets (tickets_select_own), so this runs as definer and checks
-- the caller the same way party_check_in_stats does. Buyers are never named: only tier, quantity, amount, time.
--
-- Sold      = paid tickets that are Confirmed or Used.
-- Pending   = unpaid tickets under 30 minutes old (the same hold party_pass_remaining counts).
-- Refunded  = Cancelled tickets (refunded through wallet.ticket_refunds).
-- Days are counted in India time.

create or replace function public.party_sales(p_eid int)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
    v_ref     text;
    v_passes  jsonb;
    v_result  jsonb;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if p_eid is null or not wallet_private.is_party_admin(v_actor, p_eid) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    select e.event_ref into v_ref from wallet.events e where e.eid = p_eid and e.deleted_at is null;
    if v_ref is null then
        return wallet_private.err('NOT_FOUND');
    end if;
    select coalesce(p.passes, '[]'::jsonb) into v_passes from public.parties p where p.id = v_ref;
    v_passes := coalesce(v_passes, '[]'::jsonb);

    with t as (
        select tk.tier->>'id' as tier_id, tk.tier->>'name' as tier_name, tk.quantity, tk.total, tk.status,
               tk.payment_status, tk.booked_at
          from public.tickets tk
         where tk.event_id = v_ref
    ), sold as (
        select * from t where payment_status = 'paid' and status in ('Confirmed', 'Used')
    ), pass as (
        select pp->>'id' as id, pp->>'name' as name, (pp->>'price')::numeric::int as price,
               (pp->>'capacity')::numeric::int as capacity, ord
          from jsonb_array_elements(v_passes) with ordinality as x(pp, ord)
    ), per_tier as (
        select coalesce(p.id, s.tier_id) as id,
               coalesce(p.name, max(s.tier_name)) as name,
               p.price, p.capacity, coalesce(p.ord, 1000) as ord,
               coalesce(sum(s.quantity), 0)::int as sold,
               coalesce(sum(s.total), 0)::bigint as revenue,
               coalesce(sum(s.quantity) filter (where s.status = 'Used'), 0)::int as checked_in
          from pass p
          full join sold s on s.tier_id = p.id
         group by coalesce(p.id, s.tier_id), p.name, p.price, p.capacity, p.ord
    ), pending as (
        select tier_id, sum(quantity)::int as held
          from t
         where payment_status = 'pending' and status = 'Pending' and booked_at > now() - interval '30 minutes'
         group by 1
    ), days as (
        select (booked_at at time zone 'Asia/Kolkata')::date as day,
               sum(quantity)::int as tickets, sum(total)::bigint as revenue, count(*)::int as orders
          from sold
         group by 1
    ), recent as (
        select tier_name, quantity, total, booked_at, status
          from sold
         order by booked_at desc
         limit 10
    )
    select jsonb_build_object(
        'ok', true,
        'party', v_ref,
        'orders', (select count(*) from sold),
        'tickets', (select coalesce(sum(quantity), 0) from sold),
        'revenue', (select coalesce(sum(total), 0) from sold),
        'checked_in', (select coalesce(sum(quantity), 0) from sold where status = 'Used'),
        'pending_tickets', (select coalesce(sum(held), 0) from pending),
        'refunded_tickets', (select coalesce(sum(quantity), 0) from t where status = 'Cancelled'),
        'refunded_amount', (select coalesce(sum(total), 0) from t where status = 'Cancelled'),
        'tiers', coalesce((
            select jsonb_agg(jsonb_build_object(
                       'id', pt.id, 'name', pt.name, 'price', pt.price, 'capacity', pt.capacity,
                       'sold', pt.sold, 'revenue', pt.revenue, 'checked_in', pt.checked_in,
                       'held', coalesce(pe.held, 0))
                   order by pt.ord, pt.name)
              from per_tier pt left join pending pe on pe.tier_id = pt.id
             where pt.id is not null), '[]'::jsonb),
        'days', coalesce((
            select jsonb_agg(jsonb_build_object('day', d.day, 'tickets', d.tickets, 'revenue', d.revenue,
                                                'orders', d.orders) order by d.day)
              from days d), '[]'::jsonb),
        'recent', coalesce((
            select jsonb_agg(jsonb_build_object('tier', r.tier_name, 'quantity', r.quantity, 'total', r.total,
                                                'at', r.booked_at, 'used', r.status = 'Used') order by r.booked_at desc)
              from recent r), '[]'::jsonb))
      into v_result;
    return v_result;
end;
$$;

revoke all on function public.party_sales(int) from public, anon, authenticated, service_role;
grant execute on function public.party_sales(int) to authenticated;
