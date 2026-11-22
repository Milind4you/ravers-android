-- Cashfree payments, step 1: gateway orders and an idempotent credit for Rave Token top-ups, store orders
-- and party passes (docs/superpowers/specs/2026-11-21-cashfree-payments-design.md, "Server" and
-- "Builder's calls").
--
-- wallet.gateway_orders: one row per gateway (Cashfree) order, kind topup | order | ticket, ref_id = the
-- wallet.topups / public.orders / public.tickets id. At most one 'created' row per (kind, ref_id)
-- (gateway_orders_one_open). status created -> paid | expired | failed; a payment that lands on an expired
-- or failed order is still credited (the money was captured). outcome records what the credit did:
--   paid               - the top-up was credited / the order or ticket was marked paid;
--   refunded_as_tokens - the ticket's party no longer takes it (cancelled, sold out, the ticket Cancelled):
--                        the ticket is marked paid, then refunded as Rave Tokens exactly like a party-cancel
--                        refund (wallet_private.refund_ticket: a new token_lot_months lot, ledger 'refund'
--                        ticket_revenue -> purse, history type 'refund');
--   needs_refund       - the order / ticket was already paid (tokens, or another gateway order) or no longer
--                        exists: the revenue is posted and a 'gateway_payment_unapplied' alert asks for a
--                        refund in the gateway dashboard (refunds through the app are a non-goal).
--
-- open_gateway_order(user, kind, ref, amount, gateway, gateway_order_id, expires_at): the ref must be the
-- user's (else NOT_FOUND) and payable (else BAD_REQUEST); the amount must equal the server's price (else
-- PRICE_MISMATCH): a top-up's own amount (create_topup already applied min/max_topup; the gateway order id
-- must be the top-up's), an order's Σ catalog product price × quantity (order_catalog_price), a ticket's
-- catalog pass price '<party_id>:<pass_id>' × quantity (pass_catalog_price), and a ticket must pass the
-- party gate (party_ticket_problem: PARTY_UNAVAILABLE | SOLD_OUT). An open 'created' row for the ref is
-- reused ({reused: true} with ITS gateway_order_id) while it has more than 5 minutes left and the same
-- amount, user and gateway; otherwise it is marked 'expired' and a new row is made.
--
-- credit_gateway_order(gateway_order_id, payment_id, amount, method): NOT_FOUND | AMOUNT_MISMATCH |
-- BAD_REQUEST (bad arguments, method not upi | card | netbanking | wallet, or the payment id already paid
-- another gateway order: 'gateway_payment_reused' alert), else {ok, replay, id, kind, ref_id, status =
-- outcome [, balance for a top-up]}. Idempotent on the gateway order: a paid row answers {replay: true} with
-- its stored outcome and writes nothing (a different payment id is alerted, 'gateway_duplicate_payment').
-- A top-up goes through credit_topup (lot valid token_lot_months = 12, the 202611210009 trigger extends the
-- rest of the balance). An order / ticket posts one 'gateway_payment' txn (ref = the gateway order id)
-- gateway_clearing -> store_revenue / ticket_revenue, never through a purse, and gets payment_method; a
-- ticket becomes Confirmed.
--
-- Lock order: party row FOR UPDATE (a ticket of a party) -> ticket / order / top-up row FOR UPDATE ->
-- gateway_orders row FOR UPDATE -> wallet FOR SHARE -> lots (credit_topup, refund_ticket), as in
-- 202611210011.
--
-- expire_gateway_orders() marks 'created' rows 5 minutes past expires_at 'expired' (Cashfree orders get a
-- 30-minute order_expiry_time; the cron job runs every 10 minutes as wallet_expire_gateway_orders, skipped
-- where pg_cron is missing). Tickets and orders stay pending, so they can be paid again.
--
-- Also: orders_payment_method_check gains netbanking and wallet; public.tickets.payment_method (nullable,
-- already on live; added if missing) gets the same methods in tickets_payment_method_check; ledger txn kind 'gateway_payment'; app_config token_loads_enabled =
-- true (the edge reads it; the owner keeps it off in cashfree_production until the RBI question is cleared).
-- The catalog price sums move into order_catalog_price / pass_catalog_price, shared with
-- spend_tokens_for_order (202611170003) and spend_tokens_for_ticket (202611210011), which are replaced
-- (create or replace, same behaviour).
-- Alerts (wallet.alerts, subject = the gateway order id, detail carries gateway_order_id and payment_id):
--   gateway_amount_mismatch   - AMOUNT_MISMATCH: amount = ours, paid_amount = theirs; nothing else changes;
--   gateway_topup_refused     - credit_topup refused the top-up (TOPUP_INVALID; code in the detail);
--   gateway_payment_reused    - the payment id already paid another gateway order;
--   gateway_duplicate_payment - another payment id on an order that is paid already;
--   gateway_payment_unapplied - needs_refund (above).
-- Each (kind, gateway order, payment id) is alerted once (alerts_gateway_once; wallet_private.gateway_alert
-- inserts with on conflict do nothing), so webhook retries and replays add no rows.
--
-- For Task 3 (the edge), which must handle:
--   * payment groups: map every Cashfree payment group onto upi | card | netbanking | wallet (unknown groups
--     -> wallet); anything else is BAD_REQUEST here and the webhook would be retried forever;
--   * reused rows ({reused: true}): GET /orders/{gateway_order_id} for the payment_session_id (not stored
--     here); on a 404 (the Cashfree order was never created) POST /orders again with the same order_id;
--   * replays ({replay: true}) and the refusals above: answer the webhook 200 so Cashfree stops retrying.
--
-- Public wrappers (service_role only): wallet_svc_open_gateway_order, wallet_svc_credit_gateway_order,
-- wallet_svc_gateway_order_status. Reverse with 202611220012_gateway_orders.down.sql.

-- ===========================================================================
-- Schema
-- ===========================================================================

alter table public.orders drop constraint orders_payment_method_check;
alter table public.orders add constraint orders_payment_method_check
    check (payment_method in ('upi', 'card', 'tokens', 'netbanking', 'wallet'));

-- Live already has tickets.payment_method (nullable) with tickets_payment_method_check = null or
-- ('upi','card','tokens'); a fresh database may not. Keep the column, widen the check.
alter table public.tickets add column if not exists payment_method text null;
alter table public.tickets drop constraint if exists tickets_payment_method_check;
alter table public.tickets add constraint tickets_payment_method_check
    check (payment_method is null or payment_method in ('upi', 'card', 'tokens', 'netbanking', 'wallet'));

alter table wallet.ledger_txns drop constraint ledger_txns_kind_check;
alter table wallet.ledger_txns add constraint ledger_txns_kind_check check
    (kind in ('topup', 'payment', 'reversal', 'forfeit', 'payout', 'adjustment', 'order', 'ticket',
              'admin_receipt', 'test_grant', 'test_reclass', 'refund', 'gateway_payment'));

insert into wallet.app_config (key, value) values ('token_loads_enabled', 'true'::jsonb);

-- ref_id has no foreign key (three target tables; a deleted account takes its orders and tickets with it,
-- the gateway order, like the ledger, stays).
create table wallet.gateway_orders (
    id               uuid primary key default gen_random_uuid(),
    kind             text not null check (kind in ('topup', 'order', 'ticket')),
    ref_id           uuid not null,
    user_id          uuid null references auth.users (id) on delete set null,
    amount           bigint not null check (amount > 0),
    gateway          text not null check (gateway <> '' and length(gateway) <= 32),
    gateway_order_id text not null unique check (gateway_order_id <> '' and length(gateway_order_id) <= 128),
    status           text not null default 'created' check (status in ('created', 'paid', 'failed', 'expired')),
    outcome          text null check (outcome in ('paid', 'refunded_as_tokens', 'needs_refund')),
    paid_payment_id  text null unique,
    payment_method   text null check (payment_method in ('upi', 'card', 'netbanking', 'wallet')),
    created_at       timestamptz not null default now(),
    paid_at          timestamptz null,
    expires_at       timestamptz not null,
    constraint gateway_orders_paid_check
        check ((status = 'paid') = (paid_payment_id is not null and paid_at is not null and outcome is not null))
);
create unique index gateway_orders_one_open on wallet.gateway_orders (kind, ref_id) where (status = 'created');
create index gateway_orders_ref_idx on wallet.gateway_orders (kind, ref_id);
create index gateway_orders_user_idx on wallet.gateway_orders (user_id, created_at desc);
create index gateway_orders_open_expiry_idx on wallet.gateway_orders (expires_at) where (status = 'created');

alter table wallet.gateway_orders enable row level security;
revoke all on wallet.gateway_orders from public, anon, authenticated, service_role;
grant select on wallet.gateway_orders to service_role;

-- ===========================================================================
-- Catalog prices (shared by the token spends and the gateway orders)
-- ===========================================================================

-- Σ catalog product price × quantity over an order's items. o_code = 'BAD_REQUEST' when a line has no
-- whole quantity 1..1000 (JSON number) or there are no lines; o_price is null when a product has no
-- catalog price.
create function wallet_private.order_catalog_price(p_items jsonb, out o_code text, out o_price bigint)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_bad boolean;
begin
    select bool_or(case when jsonb_typeof(i->'quantity') is distinct from 'number' then true
                        else (i->>'quantity')::numeric < 1 or (i->>'quantity')::numeric > 1000
                             or (i->>'quantity')::numeric <> trunc((i->>'quantity')::numeric) end)
      into v_bad
      from jsonb_array_elements(case when jsonb_typeof(p_items) = 'array' then p_items else '[]'::jsonb end) i;
    if v_bad is distinct from false then
        o_code := 'BAD_REQUEST';
        return;
    end if;

    select case when bool_and(p.price is not null) then sum(p.price * (i->>'quantity')::bigint) end
      into o_price
      from jsonb_array_elements(p_items) i
      left join wallet.catalog_prices p on p.kind = 'product' and p.ref = i->'product'->>'id';
end;
$$;

-- Catalog pass price '<event_id>:<pass_id>' × quantity; null when the pass has no catalog price.
create function wallet_private.pass_catalog_price(p_event text, p_pass text, p_qty int)
returns bigint
language sql
stable
security definer
set search_path = ''
as $$
    select p.price * p_qty
      from wallet.catalog_prices p
     where p.kind = 'pass' and p.ref = p_event || ':' || p_pass;
$$;

create or replace function public.spend_tokens_for_order(p_order uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user  uuid := auth.uid();
    r_order record;
    v_code  text;
    v_price bigint;
    v_res   jsonb;
begin
    if v_user is null or p_order is null then
        return wallet_private.err('BAD_REQUEST');
    end if;

    select o.id, o.user_id, o.items, o.total, o.payment_method, o.payment_status, o.status into r_order
      from public.orders o
     where o.id = p_order
       for update;
    if not found or r_order.user_id is distinct from v_user then
        return wallet_private.err('NOT_FOUND');
    end if;

    if r_order.payment_status = 'paid' and r_order.payment_method = 'tokens'
       and exists (select 1 from wallet.ledger_txns x where x.kind = 'order' and x.ref_id = r_order.id) then
        return wallet_private.token_paid_result(v_user, 'order', r_order.id);
    end if;
    if r_order.payment_status is distinct from 'pending' or r_order.status is distinct from 'Placed' then
        return wallet_private.err('BAD_REQUEST');
    end if;

    select c.o_code, c.o_price into v_code, v_price from wallet_private.order_catalog_price(r_order.items) c;
    if v_code is not null then
        return wallet_private.err(v_code);
    end if;
    if v_price is null or v_price <> r_order.total then
        return wallet_private.err('PRICE_MISMATCH');
    end if;

    v_res := wallet_private.charge_tokens(v_user, v_price, 'order', r_order.id, 'store_revenue');
    if (v_res->>'ok')::boolean then
        update public.orders o set payment_status = 'paid', payment_method = 'tokens' where o.id = r_order.id;
    end if;
    return v_res;
end;
$$;

create or replace function public.spend_tokens_for_ticket(p_ticket uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user    uuid := auth.uid();
    v_event   text;
    r_ticket  record;
    v_price   bigint;
    v_res     jsonb;
    v_problem text;
begin
    if v_user is null or p_ticket is null then
        return wallet_private.err('BAD_REQUEST');
    end if;

    -- Lock order: the party row first (as bookings, saves and cancel do), then the ticket.
    select t.event_id into v_event from public.tickets t where t.id = p_ticket;
    if v_event is not null then
        perform 1 from public.parties pt where pt.id = v_event for update;
    end if;

    select t.id, t.user_id, t.event_id, t.tier, t.quantity, t.total, t.payment_status, t.status into r_ticket
      from public.tickets t
     where t.id = p_ticket
       for update;
    if not found or r_ticket.user_id is distinct from v_user then
        return wallet_private.err('NOT_FOUND');
    end if;

    if r_ticket.payment_status = 'paid' and r_ticket.status <> 'Cancelled'
       and exists (select 1 from wallet.ledger_txns x where x.kind = 'ticket' and x.ref_id = r_ticket.id) then
        return wallet_private.token_paid_result(v_user, 'ticket', r_ticket.id);
    end if;
    if r_ticket.payment_status is distinct from 'pending' or r_ticket.status is distinct from 'Pending'
       or r_ticket.quantity is null or r_ticket.quantity < 1 or r_ticket.quantity > 20 then
        return wallet_private.err('BAD_REQUEST');
    end if;

    -- The party must still sell this pass, with room for the ticket (a stale pending booking may have lost
    -- its place).
    v_problem := wallet_private.party_ticket_problem(r_ticket.event_id, r_ticket.tier->>'id', r_ticket.quantity,
                                                     r_ticket.id);
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;

    v_price := wallet_private.pass_catalog_price(r_ticket.event_id, r_ticket.tier->>'id', r_ticket.quantity);
    if v_price is null or v_price <> r_ticket.total then
        return wallet_private.err('PRICE_MISMATCH');
    end if;

    v_res := wallet_private.charge_tokens(v_user, v_price, 'ticket', r_ticket.id, 'ticket_revenue');
    if (v_res->>'ok')::boolean then
        update public.tickets t set payment_status = 'paid', status = 'Confirmed' where t.id = r_ticket.id;
    end if;
    return v_res;
end;
$$;

-- ===========================================================================
-- Gateway orders
-- ===========================================================================

-- One alert per (kind, gateway order, payment id) for the gateway alert kinds.
create unique index alerts_gateway_once on wallet.alerts (kind, subject, (detail->>'payment_id'))
    where kind in ('gateway_amount_mismatch', 'gateway_topup_refused', 'gateway_payment_reused',
                   'gateway_duplicate_payment', 'gateway_payment_unapplied');

-- Inserts a gateway alert unless the same (kind, gateway order, payment id) is alerted already.
create function wallet_private.gateway_alert(p_kind text, p_gateway_order uuid, p_detail jsonb)
returns void
language sql
security definer
set search_path = ''
as $$
    insert into wallet.alerts (kind, subject, detail)
    values (p_kind, p_gateway_order::text, p_detail)
    on conflict do nothing;
$$;

create function wallet_private.open_gateway_order(
    p_user uuid, p_kind text, p_ref uuid, p_amount bigint, p_gateway text, p_gateway_order_id text,
    p_expires_at timestamptz)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r         record;
    r_open    record;
    v_event   text;
    v_code    text;
    v_price   bigint;
    v_id      uuid;
    v_expires timestamptz;
begin
    if p_user is null or p_kind is null or p_kind not in ('topup', 'order', 'ticket') or p_ref is null
       or p_amount is null or p_amount <= 0
       or coalesce(p_gateway, '') = '' or length(p_gateway) > 32
       or coalesce(p_gateway_order_id, '') = '' or length(p_gateway_order_id) > 128
       or p_expires_at is null or p_expires_at <= now() then
        return wallet_private.err('BAD_REQUEST');
    end if;

    -- The ref row first (party row before a ticket), then the gateway order rows.
    if p_kind = 'topup' then
        select t.id, t.amount, t.status, t.gateway_order_id, w.user_id into r
          from wallet.topups t join wallet.wallets w on w.id = t.wallet_id
         where t.id = p_ref
           for update of t;
        if not found or r.user_id is distinct from p_user then
            return wallet_private.err('NOT_FOUND');
        end if;
        if r.status <> 'created' or r.gateway_order_id <> p_gateway_order_id then
            return wallet_private.err('BAD_REQUEST');
        end if;
        v_price := r.amount;
    elsif p_kind = 'order' then
        select o.id, o.user_id, o.items, o.total, o.payment_status, o.status into r
          from public.orders o
         where o.id = p_ref
           for update;
        if not found or r.user_id is distinct from p_user then
            return wallet_private.err('NOT_FOUND');
        end if;
        if r.payment_status is distinct from 'pending' or r.status is distinct from 'Placed' then
            return wallet_private.err('BAD_REQUEST');
        end if;
        select c.o_code, c.o_price into v_code, v_price from wallet_private.order_catalog_price(r.items) c;
        if v_code is not null then
            return wallet_private.err(v_code);
        end if;
        if v_price is distinct from r.total::bigint then
            return wallet_private.err('PRICE_MISMATCH');
        end if;
    else
        select t.event_id into v_event from public.tickets t where t.id = p_ref;
        if v_event is not null then
            perform 1 from public.parties pt where pt.id = v_event for update;
        end if;
        select t.id, t.user_id, t.event_id, t.tier, t.quantity, t.total, t.payment_status, t.status into r
          from public.tickets t
         where t.id = p_ref
           for update;
        if not found or r.user_id is distinct from p_user then
            return wallet_private.err('NOT_FOUND');
        end if;
        if r.payment_status is distinct from 'pending' or r.status is distinct from 'Pending'
           or r.quantity is null or r.quantity < 1 or r.quantity > 20 then
            return wallet_private.err('BAD_REQUEST');
        end if;
        v_code := wallet_private.party_ticket_problem(r.event_id, r.tier->>'id', r.quantity, r.id);
        if v_code is not null then
            return wallet_private.err(v_code);
        end if;
        v_price := wallet_private.pass_catalog_price(r.event_id, r.tier->>'id', r.quantity);
        if v_price is distinct from r.total::bigint then
            return wallet_private.err('PRICE_MISMATCH');
        end if;
    end if;
    if v_price is distinct from p_amount then
        return wallet_private.err('PRICE_MISMATCH');
    end if;

    -- Reuse the ref's open order while it has time left; else retire it so the new one can be made.
    select g.id, g.user_id, g.amount, g.gateway, g.gateway_order_id, g.expires_at into r_open
      from wallet.gateway_orders g
     where g.kind = p_kind and g.ref_id = p_ref and g.status = 'created'
       for update;
    if found then
        if r_open.expires_at > now() + interval '5 minutes' and r_open.amount = p_amount
           and r_open.user_id = p_user and r_open.gateway = p_gateway then
            return jsonb_build_object('ok', true, 'id', r_open.id, 'reused', true,
                                      'gateway_order_id', r_open.gateway_order_id, 'amount', r_open.amount,
                                      'expires_at', r_open.expires_at);
        end if;
        update wallet.gateway_orders g set status = 'expired' where g.id = r_open.id;
    end if;

    insert into wallet.gateway_orders (kind, ref_id, user_id, amount, gateway, gateway_order_id, expires_at)
    values (p_kind, p_ref, p_user, p_amount, p_gateway, p_gateway_order_id, p_expires_at)
    on conflict (gateway_order_id) do nothing
    returning id, expires_at into v_id, v_expires;
    if v_id is null then
        -- the gateway order id is already used (another ref, or this ref's retired order)
        return wallet_private.err('BAD_REQUEST');
    end if;
    return jsonb_build_object('ok', true, 'id', v_id, 'reused', false, 'gateway_order_id', p_gateway_order_id,
                              'amount', p_amount, 'expires_at', v_expires);
end;
$$;

create function wallet_private.credit_gateway_order(
    p_gateway_order_id text, p_payment_id text, p_amount bigint, p_method text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r_peek    record;
    r_gw      record;
    r         record;
    v_event   text;
    v_problem text;
    v_res     jsonb;
    v_outcome text;
    v_balance bigint;
    v_revenue text;
begin
    if coalesce(p_gateway_order_id, '') = '' or coalesce(p_payment_id, '') = '' or length(p_payment_id) > 128
       or p_amount is null then
        return wallet_private.err('BAD_REQUEST');
    end if;

    select g.id, g.kind, g.ref_id into r_peek from wallet.gateway_orders g where g.gateway_order_id = p_gateway_order_id;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if p_method is not null and p_method not in ('upi', 'card', 'netbanking', 'wallet')
       or (p_method is null and r_peek.kind <> 'topup') then
        return wallet_private.err('BAD_REQUEST');
    end if;

    -- Lock order: party row -> ticket / order / top-up row -> this gateway order (-> wallet, lots below).
    if r_peek.kind = 'ticket' then
        select t.event_id into v_event from public.tickets t where t.id = r_peek.ref_id;
        if v_event is not null then
            perform 1 from public.parties pt where pt.id = v_event for update;
        end if;
        perform 1 from public.tickets t where t.id = r_peek.ref_id for update;
    elsif r_peek.kind = 'order' then
        perform 1 from public.orders o where o.id = r_peek.ref_id for update;
    else
        perform 1 from wallet.topups t where t.id = r_peek.ref_id for update;
    end if;
    select g.id, g.kind, g.ref_id, g.amount, g.status, g.outcome, g.paid_payment_id into r_gw
      from wallet.gateway_orders g
     where g.id = r_peek.id
       for update;

    if p_amount <> r_gw.amount then
        perform wallet_private.gateway_alert('gateway_amount_mismatch', r_gw.id,
            jsonb_build_object('gateway_order_id', p_gateway_order_id, 'payment_id', p_payment_id,
                               'amount', r_gw.amount, 'paid_amount', p_amount));
        return wallet_private.err('AMOUNT_MISMATCH');
    end if;

    if r_gw.status = 'paid' then
        if r_gw.paid_payment_id is distinct from p_payment_id then
            perform wallet_private.gateway_alert('gateway_duplicate_payment', r_gw.id,
                jsonb_build_object('gateway_order_id', p_gateway_order_id, 'payment_id', p_payment_id,
                                   'paid_payment_id', r_gw.paid_payment_id, 'amount', p_amount));
        end if;
        return jsonb_strip_nulls(jsonb_build_object(
            'ok', true, 'replay', true, 'id', r_gw.id, 'kind', r_gw.kind, 'ref_id', r_gw.ref_id,
            'status', r_gw.outcome,
            'balance', case when r_gw.kind = 'topup' then
                           (select wallet_private.lot_balance(t.wallet_id) from wallet.topups t where t.id = r_gw.ref_id) end));
    end if;

    -- Serialise credits carrying the same payment id (same key as credit_topup), then refuse a payment id
    -- that already paid another gateway order.
    perform pg_advisory_xact_lock(1381388849 /* 'RVR1' */, hashtext(p_payment_id));
    if exists (select 1 from wallet.gateway_orders g where g.paid_payment_id = p_payment_id and g.id <> r_gw.id) then
        perform wallet_private.gateway_alert('gateway_payment_reused', r_gw.id,
            jsonb_build_object('gateway_order_id', p_gateway_order_id, 'payment_id', p_payment_id, 'amount', p_amount));
        return wallet_private.err('BAD_REQUEST');
    end if;

    if r_gw.kind = 'topup' then
        v_res := wallet_private.credit_topup(p_gateway_order_id, p_payment_id, p_amount);
        if (v_res->>'ok') is distinct from 'true' then
            perform wallet_private.gateway_alert('gateway_topup_refused', r_gw.id,
                jsonb_build_object('gateway_order_id', p_gateway_order_id, 'payment_id', p_payment_id,
                                   'amount', r_gw.amount, 'paid_amount', p_amount, 'code', v_res->>'code'));
            return v_res;
        end if;
        v_outcome := 'paid';
        v_balance := (v_res->>'balance')::bigint;
    else
        v_revenue := case r_gw.kind when 'order' then 'store_revenue' else 'ticket_revenue' end;
        v_outcome := 'needs_refund';
        if r_gw.kind = 'order' then
            select o.id, o.payment_status, o.status into r from public.orders o where o.id = r_gw.ref_id;
            if found and r.payment_status = 'pending' and r.status = 'Placed' then
                update public.orders o set payment_status = 'paid', payment_method = p_method where o.id = r_gw.ref_id;
                v_outcome := 'paid';
            end if;
        else
            select t.id, t.event_id, t.tier, t.quantity, t.payment_status, t.status into r
              from public.tickets t where t.id = r_gw.ref_id;
            if found and r.payment_status <> 'paid' then
                -- The party must still take the ticket; else it is paid, then refunded as Rave Tokens.
                v_problem := case when r.payment_status = 'pending' and r.status = 'Pending'
                                  then wallet_private.party_ticket_problem(r.event_id, r.tier->>'id', r.quantity, r.id)
                                  else 'NOT_PAYABLE' end;
                update public.tickets t
                   set payment_status = 'paid', payment_method = p_method,
                       status = case when v_problem is null then 'Confirmed' else t.status end
                 where t.id = r.id;
                v_outcome := case when v_problem is null then 'paid' else 'refunded_as_tokens' end;
            end if;
        end if;

        perform wallet_private.ledger_post('gateway_payment', r_gw.id, null, 'gateway_clearing', 'ravers',
                                           v_revenue, 'ravers', r_gw.amount);
        if v_outcome = 'refunded_as_tokens' then
            if not wallet_private.refund_ticket(r_gw.ref_id) then
                raise exception 'credit_gateway_order: ticket % could not be refunded', r_gw.ref_id;
            end if;
        elsif v_outcome = 'needs_refund' then
            perform wallet_private.gateway_alert('gateway_payment_unapplied', r_gw.id,
                jsonb_build_object('gateway_order_id', p_gateway_order_id, 'payment_id', p_payment_id,
                                   'kind', r_gw.kind, 'ref_id', r_gw.ref_id, 'amount', p_amount));
        end if;
    end if;

    update wallet.gateway_orders g
       set status = 'paid', outcome = v_outcome, paid_payment_id = p_payment_id, payment_method = p_method,
           paid_at = now()
     where g.id = r_gw.id;

    return jsonb_strip_nulls(jsonb_build_object(
        'ok', true, 'replay', false, 'id', r_gw.id, 'kind', r_gw.kind, 'ref_id', r_gw.ref_id,
        'status', v_outcome, 'balance', v_balance));
end;
$$;

create function wallet_private.gateway_order_status(p_gateway_order_id text)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select coalesce(
        (select jsonb_strip_nulls(jsonb_build_object(
                    'ok', true, 'id', g.id, 'kind', g.kind, 'ref_id', g.ref_id, 'user_id', g.user_id,
                    'amount', g.amount, 'gateway', g.gateway, 'gateway_order_id', g.gateway_order_id,
                    'status', g.status, 'outcome', g.outcome, 'payment_method', g.payment_method,
                    'created_at', g.created_at, 'paid_at', g.paid_at, 'expires_at', g.expires_at))
           from wallet.gateway_orders g
          where g.gateway_order_id = p_gateway_order_id),
        wallet_private.err('NOT_FOUND'));
$$;

-- Marks 'created' gateway orders 5 minutes past expires_at 'expired'. Returns how many.
create function wallet_private.expire_gateway_orders()
returns int
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_n int;
begin
    with x as (
        update wallet.gateway_orders g
           set status = 'expired'
         where g.status = 'created' and g.expires_at <= now() - interval '5 minutes'
        returning 1
    )
    select count(*)::int into v_n from x;
    return v_n;
end;
$$;

-- ===========================================================================
-- public wrappers (service_role only)
-- ===========================================================================

create function public.wallet_svc_open_gateway_order(
    p_user uuid, p_kind text, p_ref uuid, p_amount bigint, p_gateway text, p_gateway_order_id text,
    p_expires_at timestamptz)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.open_gateway_order(p_user, p_kind, p_ref, p_amount, p_gateway, p_gateway_order_id, p_expires_at); $$;

create function public.wallet_svc_credit_gateway_order(
    p_gateway_order_id text, p_payment_id text, p_amount bigint, p_method text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.credit_gateway_order(p_gateway_order_id, p_payment_id, p_amount, p_method); $$;

create function public.wallet_svc_gateway_order_status(p_gateway_order_id text)
returns jsonb language sql stable security definer set search_path = ''
as $$ select wallet_private.gateway_order_status(p_gateway_order_id); $$;

-- ===========================================================================
-- Expiry sweep (guarded: a no-op where pg_cron is not available, e.g. the local test Postgres)
-- ===========================================================================

do $$
begin
    if exists (select 1 from pg_available_extensions where name = 'pg_cron') then
        create extension if not exists pg_cron;
        perform cron.schedule('wallet_expire_gateway_orders', '*/10 * * * *',
                              'select wallet_private.expire_gateway_orders()');
    end if;
end $$;

-- ===========================================================================
-- Privileges
-- ===========================================================================

revoke all on function wallet_private.order_catalog_price(jsonb)          from public, anon, authenticated, service_role;
revoke all on function wallet_private.pass_catalog_price(text, text, int) from public, anon, authenticated, service_role;
revoke all on function wallet_private.open_gateway_order(uuid, text, uuid, bigint, text, text, timestamptz)
    from public, anon, authenticated, service_role;
revoke all on function wallet_private.credit_gateway_order(text, text, bigint, text)
    from public, anon, authenticated, service_role;
revoke all on function wallet_private.gateway_order_status(text)          from public, anon, authenticated, service_role;
revoke all on function wallet_private.expire_gateway_orders()             from public, anon, authenticated, service_role;
revoke all on function wallet_private.gateway_alert(text, uuid, jsonb)    from public, anon, authenticated, service_role;
-- The price helpers and gateway_alert are only called by the definer RPCs (as the owner), so nobody gets EXECUTE.
grant execute on function wallet_private.open_gateway_order(uuid, text, uuid, bigint, text, text, timestamptz) to service_role;
grant execute on function wallet_private.credit_gateway_order(text, text, bigint, text) to service_role;
grant execute on function wallet_private.gateway_order_status(text) to service_role;
grant execute on function wallet_private.expire_gateway_orders() to service_role;

revoke all on function public.wallet_svc_open_gateway_order(uuid, text, uuid, bigint, text, text, timestamptz)
    from public, anon, authenticated;
revoke all on function public.wallet_svc_credit_gateway_order(text, text, bigint, text) from public, anon, authenticated;
revoke all on function public.wallet_svc_gateway_order_status(text)                    from public, anon, authenticated;
grant execute on function public.wallet_svc_open_gateway_order(uuid, text, uuid, bigint, text, text, timestamptz) to service_role;
grant execute on function public.wallet_svc_credit_gateway_order(text, text, bigint, text) to service_role;
grant execute on function public.wallet_svc_gateway_order_status(text) to service_role;
-- spend_tokens_for_order / spend_tokens_for_ticket keep their grants (create or replace).
