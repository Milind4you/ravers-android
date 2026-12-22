-- Payment alerts in the app (2026-12-20).
--
-- The server writes an alert (wallet.alerts) when something goes wrong with a payment. Until now nobody saw them
-- without opening the table. Super admins now get them in the app, one entry per payment, and mark them as sorted.
--
-- public.payment_alerts(): {ok, alerts: [{id, kind, state, refund, retrying, bought, items, party, amount, paid_amount,
--   currency, gateway_order_id, payment_id, created_at, closed_at}]} (empty fields are left out), else NOT_ADMIN or
--   WALLET_DISABLED. Everything that needs a person first, newest first, then the latest 50 of the rest. Nothing
--   about the buyer. The names in items and party are as the buyer's app sent them, so they are cut to 80 characters.
--     kind     the payment's newest alert: the six gateway_* kinds of 202611220012 and 202612200034, or
--              topup_duplicate_payment / topup_payment_reused
--     state    needs_you | on_its_way (the server sends it back by itself) | returned | sorted (a person did it)
--     refund   refused | cancelled: what Cashfree said (gateway_refund_failed)
--     retrying the server will ask Cashfree for this refused refund again
-- public.payment_alert_set(id, sorted): {ok, changed}, else NOT_ADMIN | WALLET_DISABLED | BAD_REQUEST | NOT_FOUND |
--   REFUND_ON_ITS_WAY (the server is sending it back or already did, so there is nothing to sort).
--   Marks every alert of that payment, or undoes that. When Cashfree refused the refund, sorted also stops the
--   5-minute job from asking again: the buyer may have been paid back another way, and would be paid twice. Undo has
--   it ask again. A refund that was never planned stays that way.
--
-- gateway_refund_result keeps following a refund that Cashfree accepts in the moment somebody sorts it.
-- Reverse with 202612200035_payment_alerts.down.sql.

alter table wallet.alerts
    add column sorted_at timestamptz null,
    add column sorted_by uuid null references auth.users (id) on delete set null;
comment on column wallet.alerts.sorted_at is 'When a super admin marked it as sorted in the app. Empty = not sorted.';
comment on column wallet.alerts.sorted_by is 'The super admin who did. Empty once their account is deleted.';
create index alerts_sorted_by_idx on wallet.alerts (sorted_by);

-- The alerts about a payment, with the payment they are about.
create view wallet_private.payment_alerts as
select a.id, a.kind, a.detail, a.created_at, a.sorted_at,
       a.detail->>'gateway_order_id' as gateway_order_id,
       coalesce(a.detail->>'payment_id', a.detail->>'duplicate_payment_id', a.detail->>'gateway_payment_id') as payment_id
  from wallet.alerts a
 where a.kind like 'gateway\_%' or a.kind in ('topup_duplicate_payment', 'topup_payment_reused');

create function public.payment_alerts()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if not wallet_private.is_admin(v_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    return jsonb_build_object('ok', true, 'alerts', coalesce((
        with payments as (
            select min(a.id) as id, min(a.created_at) as created_at, a.gateway_order_id, a.payment_id,
                   (array_agg(a.kind order by a.id desc))[1] as kind,
                   (array_agg(a.detail order by a.id desc))[1] as detail,
                   bool_or(a.kind = 'gateway_refund_failed') as refused,
                   case when bool_and(a.sorted_at is not null) then max(a.sorted_at) end as sorted_at
              from wallet_private.payment_alerts a
             group by a.gateway_order_id, a.payment_id
        ), cards as (
            select p.*, g.kind as bought, g.ref_id, r.id as refund_id, r.refund_check_at, s.state,
                   row_number() over (partition by s.state = 'needs_you' order by p.created_at desc, p.id desc) as nr
              from payments p
              left join wallet.gateway_orders g on g.gateway_order_id = p.gateway_order_id
              -- this payment's own refund: an order can have had other payments
              left join wallet.gateway_orders r on r.id = g.id and r.paid_payment_id = p.payment_id
                                               and r.outcome = 'needs_refund'
              cross join lateral (
                  select case
                      when r.refund_status = 'done' then 'returned'
                      when r.refund_status = 'pending' and r.refund_check_at is not null then 'on_its_way'
                      when p.sorted_at is not null then 'sorted'
                      when r.refund_check_at is not null and not p.refused then 'on_its_way'
                      else 'needs_you' end as state) s
        )
        select jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
                   'id', c.id, 'kind', c.kind, 'state', c.state,
                   'refund', case when c.kind = 'gateway_refund_failed' then c.detail->>'status' end,
                   'retrying', c.state = 'needs_you' and c.refund_check_at is not null,
                   'bought', coalesce(c.bought, 'topup'),
                   'items', case c.bought
                       when 'ticket' then (
                           select jsonb_build_array(jsonb_build_object('name', left(t.tier->>'name', 80), 'quantity', t.quantity))
                             from public.tickets t where t.id = c.ref_id)
                       when 'order' then (
                           select jsonb_agg(jsonb_build_object('name', left(i.line->'product'->>'name', 80), 'size', left(i.line->>'size', 20),
                                                               'quantity', (i.line->>'quantity')::numeric::int) order by i.nr)
                             from public.orders o, jsonb_array_elements(o.items) with ordinality i(line, nr)
                            where o.id = c.ref_id) end,
                   'party', case c.bought when 'ticket' then (
                       select left(t.event->>'name', 80) from public.tickets t where t.id = c.ref_id) end,
                   'amount', c.detail->'amount', 'paid_amount', c.detail->'paid_amount', 'currency', c.detail->>'currency',
                   'gateway_order_id', c.gateway_order_id, 'payment_id', c.payment_id, 'created_at', c.created_at,
                   'closed_at', case c.state
                       when 'returned' then (
                           select max(x.created_at) from wallet.ledger_txns x where x.kind = 'refund' and x.ref_id = c.refund_id)
                       when 'sorted' then c.sorted_at end))
               order by c.state = 'needs_you' desc, c.created_at desc, c.id desc)
          from cards c
         where c.state = 'needs_you' or c.nr <= 50), '[]'::jsonb));
end;
$$;

create function public.payment_alert_set(p_id bigint, p_sorted boolean)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
    r         record;
    r_gw      record;
    v_refused boolean;
    v_changed boolean;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if not wallet_private.is_admin(v_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if p_id is null or p_sorted is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select a.gateway_order_id, a.payment_id into r from wallet_private.payment_alerts a where a.id = p_id;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;

    -- This payment's own refund, locked so that this and the 5-minute job take turns.
    select g.id, g.refund_status, g.refund_check_at into r_gw
      from wallet.gateway_orders g
     where g.gateway_order_id = r.gateway_order_id and g.paid_payment_id = r.payment_id and g.outcome = 'needs_refund'
       for update;
    v_refused := exists (select 1 from wallet_private.payment_alerts a
                          where a.kind = 'gateway_refund_failed' and a.gateway_order_id = r.gateway_order_id
                            and a.payment_id = r.payment_id);
    if p_sorted and (r_gw.refund_status = 'done'
                     or (r_gw.refund_check_at is not null and (r_gw.refund_status = 'pending' or not v_refused))) then
        return wallet_private.err('REFUND_ON_ITS_WAY');
    end if;

    update wallet.alerts a
       set sorted_at = case when p_sorted then now() end,
           sorted_by = case when p_sorted then v_actor end
     where a.id in (select x.id from wallet_private.payment_alerts x
                     where x.gateway_order_id is not distinct from r.gateway_order_id
                       and x.payment_id is not distinct from r.payment_id)
       and (a.sorted_at is null) = p_sorted;
    v_changed := found;

    if v_refused and r_gw.refund_status is null and (p_sorted or v_changed) then
        update wallet.gateway_orders g
           set refund_check_at = case when not p_sorted then now() end
         where g.id = r_gw.id;
    end if;
    return jsonb_build_object('ok', true, 'changed', v_changed);
end;
$$;

-- As in 202612200034, and a refund that Cashfree accepts is always asked about again: its next check is gone when a
-- super admin sorted the payment while the job was waiting for Cashfree.
create or replace function wallet_private.gateway_refund_result(p_gateway_order_id text, p_status text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r record;
begin
    if p_status is null or p_status not in ('pending', 'done', 'cancelled', 'refused') then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select g.id, g.kind, g.ref_id, g.amount, g.paid_payment_id, g.refund_status into r
      from wallet.gateway_orders g
     where g.gateway_order_id = p_gateway_order_id and g.outcome = 'needs_refund'
       for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if r.refund_status in ('done', 'cancelled') then
        return jsonb_build_object('ok', true, 'replay', true);
    end if;

    if p_status in ('cancelled', 'refused') then
        perform wallet_private.gateway_alert('gateway_refund_failed', r.id,
            jsonb_build_object('gateway_order_id', p_gateway_order_id, 'payment_id', r.paid_payment_id,
                               'kind', r.kind, 'ref_id', r.ref_id, 'amount', r.amount, 'status', p_status));
    elsif p_status = 'done' then
        -- credit_gateway_order's entry for this payment, the other way round.
        perform wallet_private.ledger_post('refund', r.id, null,
                                           case r.kind when 'order' then 'store_revenue' else 'ticket_revenue' end, 'ravers',
                                           'gateway_clearing', 'ravers', r.amount);
    end if;
    if p_status <> 'refused' then
        update wallet.gateway_orders g
           set refund_status = p_status,
               refund_check_at = case when p_status = 'pending' then coalesce(g.refund_check_at, now() + interval '1 day') end
         where g.id = r.id;
    end if;
    return jsonb_build_object('ok', true, 'replay', false);
end;
$$;

-- ===========================================================================
-- Privileges (gateway_refund_result keeps its own: create or replace)
-- ===========================================================================

revoke all on wallet_private.payment_alerts from public, anon, authenticated, service_role;
grant select on wallet_private.payment_alerts to service_role;
revoke all on function public.payment_alerts()                   from public, anon, authenticated, service_role;
revoke all on function public.payment_alert_set(bigint, boolean) from public, anon, authenticated, service_role;
grant execute on function public.payment_alerts()                   to authenticated;
grant execute on function public.payment_alert_set(bigint, boolean) to authenticated;
