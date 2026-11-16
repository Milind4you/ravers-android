-- Universal Rave Tokens, step 3: pay store orders and party passes with tokens
-- (docs/superpowers/specs/2026-11-16-universal-rave-tokens-design.md, "Server functions" and "Existing tables").
--
-- public.spend_tokens_for_order(order_id) / public.spend_tokens_for_ticket(ticket_id), called by the signed-in
-- user (auth.uid()). The price comes only from wallet.catalog_prices, never from the client's row: the order /
-- ticket total must equal Σ catalog price × quantity, else PRICE_MISMATCH. The row is locked FOR UPDATE, must
-- belong to auth.uid() (else NOT_FOUND, so other users' ids are not revealed) and be pending; the wallet's
-- expired lots are forfeited first, then consume_lots draws the price FIFO and one ledger txn moves it
-- '<wid>' -> store_revenue (orders) or ticket_revenue (passes; RAVERS.IN sells passes, so no wallet event
-- is involved). A row already paid with tokens returns ok without a second debit (idempotent on the row id).
--
-- Results: {ok: true, balance, paid_at} or {ok: false, code} with code
--   NOT_FOUND | PRICE_MISMATCH | INSUFFICIENT_FUNDS | FROZEN | BAD_REQUEST.
--
-- Lock order: order/ticket row FOR UPDATE, then wallet FOR SHARE, then lots FOR UPDATE (as redeem). Till
-- payments never lock orders/tickets, so the extra leading lock cannot deadlock with them.
--
-- Also: orders_payment_method_check widened to ('upi','card','tokens'); ledger txn kinds 'order' and 'ticket'.
-- public.orders / public.tickets themselves are the app's tables and are not created here.
-- Reverse with 202611170003_token_checkout.down.sql.

alter table public.orders drop constraint orders_payment_method_check;
alter table public.orders add constraint orders_payment_method_check check (payment_method in ('upi', 'card', 'tokens'));

alter table wallet.ledger_txns drop constraint ledger_txns_kind_check;
alter table wallet.ledger_txns add constraint ledger_txns_kind_check check
    (kind in ('topup', 'payment', 'reversal', 'forfeit', 'payout', 'adjustment', 'order', 'ticket'));

-- Charges p_amount from p_user's universal balance for an order / ticket (p_kind, p_ref): wallet must exist
-- and be active, expired lots are forfeited first, lots are drawn FIFO and one ledger txn posts
-- '<wid>' -> p_revenue_type ('ravers'). Returns {ok, balance, paid_at} or {ok: false, code}. A refusal
-- writes nothing except the lot expiries. The caller holds the order / ticket row FOR UPDATE.
create function wallet_private.charge_tokens(
    p_user uuid, p_amount bigint, p_kind text, p_ref uuid, p_revenue_type text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_wid     uuid;
    v_wstatus text;
    v_balance bigint;
begin
    if p_user is null or p_amount is null or p_amount <= 0 or p_ref is null
       or p_kind not in ('order', 'ticket') or p_revenue_type not in ('store_revenue', 'ticket_revenue') then
        return wallet_private.err('BAD_REQUEST');
    end if;

    -- FOR SHARE serialises with freeze; lots are locked after it (consume_lots).
    select w.id, w.status into v_wid, v_wstatus from wallet.wallets w where w.user_id = p_user for share;
    if v_wid is null then
        return wallet_private.err('INSUFFICIENT_FUNDS'); -- never loaded tokens
    end if;
    if v_wstatus is distinct from 'active' then
        return wallet_private.err('FROZEN');
    end if;

    perform wallet_private.expire_lots(v_wid);

    begin
        v_balance := wallet_private.consume_lots(v_wid, p_amount, p_kind, p_ref);
    exception
        when sqlstate 'RVR02' then
            return wallet_private.err('INSUFFICIENT_FUNDS');
    end;

    perform wallet_private.ledger_post(p_kind, p_ref, null,
                                       'purse', wallet_private.universal_purse_account(v_wid),
                                       p_revenue_type, 'ravers', p_amount);
    return jsonb_build_object('ok', true, 'balance', v_balance, 'paid_at', now(), 'replay', false);
end;
$$;

-- Already paid with tokens: ok with the current balance and the original txn time, no debit.
create function wallet_private.token_paid_result(p_user uuid, p_kind text, p_ref uuid)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select jsonb_build_object(
        'ok', true,
        'balance', coalesce((select wallet_private.lot_balance(w.id) from wallet.wallets w where w.user_id = p_user), 0),
        'paid_at', (select min(x.created_at) from wallet.ledger_txns x where x.kind = p_kind and x.ref_id = p_ref),
        'replay', true);
$$;

create function public.spend_tokens_for_order(p_order uuid)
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

create function public.spend_tokens_for_ticket(p_ticket uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user   uuid := auth.uid();
    r_ticket record;
    v_unit   bigint;
    v_res    jsonb;
begin
    if v_user is null or p_ticket is null then
        return wallet_private.err('BAD_REQUEST');
    end if;

    select t.id, t.user_id, t.event_id, t.tier, t.quantity, t.total, t.payment_status, t.status into r_ticket
      from public.tickets t
     where t.id = p_ticket
       for update;
    if not found or r_ticket.user_id is distinct from v_user then
        return wallet_private.err('NOT_FOUND');
    end if;

    if r_ticket.payment_status = 'paid'
       and exists (select 1 from wallet.ledger_txns x where x.kind = 'ticket' and x.ref_id = r_ticket.id) then
        return wallet_private.token_paid_result(v_user, 'ticket', r_ticket.id);
    end if;
    if r_ticket.payment_status is distinct from 'pending' or r_ticket.status is distinct from 'Pending'
       or r_ticket.quantity is null or r_ticket.quantity < 1 or r_ticket.quantity > 20 then
        return wallet_private.err('BAD_REQUEST');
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

revoke all on function wallet_private.charge_tokens(uuid, bigint, text, uuid, text) from public, anon, authenticated, service_role;
revoke all on function wallet_private.token_paid_result(uuid, text, uuid)           from public, anon, authenticated, service_role;
-- charge_tokens moves tokens for an order / ticket the caller has locked and checked: only the definer RPCs
-- above call it (as the owner), so nobody gets EXECUTE.
grant execute on function wallet_private.token_paid_result(uuid, text, uuid)           to service_role;

revoke all on function public.spend_tokens_for_order(uuid)  from public, anon, authenticated, service_role;
revoke all on function public.spend_tokens_for_ticket(uuid) from public, anon, authenticated, service_role;
grant execute on function public.spend_tokens_for_order(uuid)  to authenticated;
grant execute on function public.spend_tokens_for_ticket(uuid) to authenticated;
