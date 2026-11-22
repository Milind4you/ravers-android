-- Reverses 202611220012_gateway_orders.sql: unschedules wallet_expire_gateway_orders, drops the gateway
-- order functions, wrappers and wallet.gateway_orders, restores spend_tokens_for_order (202611170003) and
-- spend_tokens_for_ticket (202611210011) without the shared price helpers, drops the helpers and
-- token_loads_enabled, and restores orders_payment_method_check, the ledger txn kinds (202611210011) and the
-- live tickets_payment_method_check (null, upi, card, tokens). tickets.payment_method itself predates this
-- migration on live and is kept. Refuses while any gateway order exists or anything was paid by netbanking /
-- wallet or through a gateway order (those rows cannot fit the old checks, and the gateway orders are the
-- record of captured money).

do $$
begin
    if exists (select 1 from wallet.gateway_orders)
       or exists (select 1 from wallet.ledger_txns x where x.kind = 'gateway_payment')
       or exists (select 1 from public.orders o where o.payment_method in ('netbanking', 'wallet'))
       or exists (select 1 from public.tickets t where t.payment_method in ('netbanking', 'wallet')) then
        raise exception 'cannot reverse: gateway orders or gateway payments exist';
    end if;
end $$;

do $$
begin
    if exists (select 1 from pg_extension where extname = 'pg_cron') then
        -- Nested so cron.job is only parsed when the extension exists.
        if exists (select 1 from cron.job where jobname = 'wallet_expire_gateway_orders') then
            perform cron.unschedule('wallet_expire_gateway_orders');
        end if;
    end if;
end $$;

drop function if exists public.wallet_svc_open_gateway_order(uuid, text, uuid, bigint, text, text, timestamptz);
drop function if exists public.wallet_svc_credit_gateway_order(text, text, bigint, text);
drop function if exists public.wallet_svc_gateway_order_status(text);
drop function if exists wallet_private.open_gateway_order(uuid, text, uuid, bigint, text, text, timestamptz);
drop function if exists wallet_private.credit_gateway_order(text, text, bigint, text);
drop function if exists wallet_private.gateway_order_status(text);
drop function if exists wallet_private.expire_gateway_orders();
drop function if exists wallet_private.gateway_alert(text, uuid, jsonb);
drop index if exists wallet.alerts_gateway_once;
drop table if exists wallet.gateway_orders;

-- spend_tokens_for_order as in 202611170003.
create or replace function public.spend_tokens_for_order(p_order uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user  uuid := auth.uid();
    r_order record;
    v_price bigint;
    v_bad   boolean;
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

    -- Every line needs a whole quantity >= 1 (JSON number), then a catalog price for its product id.
    select bool_or(case when jsonb_typeof(i->'quantity') is distinct from 'number' then true
                        else (i->>'quantity')::numeric < 1 or (i->>'quantity')::numeric > 1000
                             or (i->>'quantity')::numeric <> trunc((i->>'quantity')::numeric) end)
      into v_bad
      from jsonb_array_elements(case when jsonb_typeof(r_order.items) = 'array' then r_order.items else '[]'::jsonb end) i;
    if v_bad is distinct from false then
        return wallet_private.err('BAD_REQUEST');
    end if;

    select case when bool_and(p.price is not null) then sum(p.price * (i->>'quantity')::bigint) end
      into v_price
      from jsonb_array_elements(r_order.items) i
      left join wallet.catalog_prices p on p.kind = 'product' and p.ref = i->'product'->>'id';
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

-- spend_tokens_for_ticket as in 202611210011.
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
    v_unit    bigint;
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

    select p.price into v_unit
      from wallet.catalog_prices p
     where p.kind = 'pass' and p.ref = r_ticket.event_id || ':' || (r_ticket.tier->>'id');
    if v_unit is null or v_unit * r_ticket.quantity <> r_ticket.total then
        return wallet_private.err('PRICE_MISMATCH');
    end if;

    v_res := wallet_private.charge_tokens(v_user, v_unit * r_ticket.quantity, 'ticket', r_ticket.id, 'ticket_revenue');
    if (v_res->>'ok')::boolean then
        update public.tickets t set payment_status = 'paid', status = 'Confirmed' where t.id = r_ticket.id;
    end if;
    return v_res;
end;
$$;

drop function if exists wallet_private.order_catalog_price(jsonb);
drop function if exists wallet_private.pass_catalog_price(text, text, int);

delete from wallet.app_config where key = 'token_loads_enabled';

alter table wallet.ledger_txns drop constraint ledger_txns_kind_check;
alter table wallet.ledger_txns add constraint ledger_txns_kind_check check
    (kind in ('topup', 'payment', 'reversal', 'forfeit', 'payout', 'adjustment', 'order', 'ticket',
              'admin_receipt', 'test_grant', 'test_reclass', 'refund'));

alter table public.tickets drop constraint if exists tickets_payment_method_check;
alter table public.tickets add constraint tickets_payment_method_check
    check (payment_method is null or payment_method in ('upi', 'card', 'tokens'));

alter table public.orders drop constraint orders_payment_method_check;
alter table public.orders add constraint orders_payment_method_check check (payment_method in ('upi', 'card', 'tokens'));
