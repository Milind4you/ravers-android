-- Extra payments go back to the bank by themselves (2026-12-20).
--
-- A buyer can pay twice: they leave a UPI payment open, pay again with Rave Tokens or a new payment, and then the
-- first one goes through as well. credit_gateway_order keeps the pass or order as it is, marks the extra payment
-- 'needs_refund' and raises the alert gateway_payment_unapplied. Until now a person had to send that money back. Now
-- the 5-minute job of 202612200033 has Cashfree return all of it to the card, bank account or UPI ID it came from.
--
-- Only with proof in our own records that the payment bought nothing (plan_bank_refund, when the money arrives):
--   * another Cashfree payment or Rave Tokens paid for that pass or order, or
--   * the order was cancelled, or the pass or order no longer exists.
-- Without it the alert is all that happens, as before: an order that somebody marked paid, confirmed or shipped by
-- hand can be waiting for exactly this payment, so a person has to look. A payment that arrives after a party sold
-- out or was cancelled still becomes Rave Tokens ('refunded_as_tokens').
--
-- wallet.gateway_orders.refund_check_at is the next time to do something (empty = nothing to do), refund_status is
-- where the refund stands. One run:
--   1. claim_gateway_checks also hands out the refunds that are due, each held until its next try: 4 minutes in the
--      first hour after the payment, an hour in the first day, then a day. Cashfree takes refunds for 6 months after
--      a payment; the first try after that is the last.
--   2. /check asks Cashfree for the refund, or how it is going when Cashfree already has it, and reports the answer to
--      gateway_refund_result. No answer: nothing is reported, and the next try comes by itself.
--   3. gateway_refund_result: 'done' books the money out again (ledger kind 'refund', once); 'pending' is asked about
--      again; 'cancelled' (Cashfree stopped it) ends it and 'refused' (Cashfree said no) is tried again, both with the
--      alert gateway_refund_failed, once each.
--
-- Money cannot go back twice: a payment has one refund number, and Cashfree refuses the same number again and
-- refuses to return more than was paid. A payment that did buy something can never be marked for a refund (the check
-- gateway_orders_refund_check).
--
-- To stop it at once: update wallet.gateway_orders set refund_check_at = null where refund_check_at is not null;
-- and drop the trigger gateway_orders_bank_refund. Public wrapper (service_role only): wallet_svc_gateway_refund_result.
-- Reverse with 202612200034_bank_refunds.down.sql.

alter table wallet.gateway_orders
    add column refund_status   text null check (refund_status in ('pending', 'done', 'cancelled')),
    add column refund_check_at timestamptz null,
    add constraint gateway_orders_refund_check
        check (outcome is not distinct from 'needs_refund' or (refund_status is null and refund_check_at is null));
comment on column wallet.gateway_orders.refund_status is
    'Where the refund stands: pending = Cashfree has it, done = the money is back, cancelled = Cashfree stopped it. Empty = Cashfree has no refund.';
comment on column wallet.gateway_orders.refund_check_at is
    'When the server next asks the gateway for, or about, the refund. Empty = nothing to do.';

create index gateway_orders_refund_check_idx on wallet.gateway_orders (refund_check_at)
    where refund_check_at is not null;

-- One gateway_refund_failed alert per payment and answer (wallet_private.gateway_alert inserts with on conflict do nothing).
create unique index alerts_gateway_refund_once on wallet.alerts (kind, subject, (detail->>'status'))
    where kind = 'gateway_refund_failed';

-- ===========================================================================
-- Functions
-- ===========================================================================

-- The payment has just been marked 'needs_refund' (in credit_gateway_order, which holds the pass or order row, so two
-- payments for the same one are decided one after the other). Due at once when it is proved to have bought nothing.
create function wallet_private.plan_bank_refund()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if exists (select 1 from wallet.gateway_orders g
                where g.kind = new.kind and g.ref_id = new.ref_id and g.id <> new.id
                  and g.outcome in ('paid', 'refunded_as_tokens'))
       or exists (select 1 from wallet.ledger_txns x where x.kind = new.kind and x.ref_id = new.ref_id)
       or (new.kind = 'order' and not exists (select 1 from public.orders o
                                               where o.id = new.ref_id and o.status is distinct from 'Cancelled'))
       or (new.kind = 'ticket' and not exists (select 1 from public.tickets t where t.id = new.ref_id)) then
        new.refund_check_at := now();
    end if;
    return new;
end;
$$;

create trigger gateway_orders_bank_refund before update on wallet.gateway_orders
    for each row when (old.outcome is null and new.outcome = 'needs_refund' and new.gateway = 'cashfree')
    execute function wallet_private.plan_bank_refund();

-- As in 202612200033, and it also runs when only a refund is due.
create or replace function wallet_private.run_gateway_checks(p_url text)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_key text;
begin
    if not exists (select 1 from wallet.gateway_orders
                    where gateway = 'cashfree' and status <> 'paid' and next_check_at <= now())
       and not exists (select 1 from wallet.gateway_orders where refund_check_at <= now()) then
        return null;
    end if;
    select decrypted_secret into v_key from vault.decrypted_secrets where name = 'gateway_check_key';
    if v_key is null then
        raise exception 'gateway_check_key is missing from Vault';
    end if;
    return net.http_post(
        url := p_url,
        body := '{}'::jsonb,
        headers := jsonb_build_object('Content-Type', 'application/json', 'x-check-key', v_key),
        timeout_milliseconds := 60000);
end;
$$;

-- As in 202612200033, with the refunds that are due: {ok, orders: [gateway_order_id, ...],
-- refunds: [{order_id, amount, sent}, ...]}, or UNAUTHENTICATED. sent = Cashfree already has this refund.
create or replace function wallet_private.claim_gateway_checks(p_key text, p_limit int)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_key     text;
    v_orders  jsonb;
    v_refunds jsonb;
begin
    select decrypted_secret into v_key from vault.decrypted_secrets where name = 'gateway_check_key';
    if v_key is null or p_key is null
       or extensions.digest(p_key, 'sha256') <> extensions.digest(v_key, 'sha256') then
        return wallet_private.err('UNAUTHENTICATED');
    end if;

    with due as (
        select g.id, g.next_check_at
          from wallet.gateway_orders g
         where g.gateway = 'cashfree' and g.status <> 'paid' and g.next_check_at <= now()
         order by g.next_check_at
         limit least(p_limit, 100)
           for update skip locked
    ), held as (
        update wallet.gateway_orders g
           set next_check_at = case when g.created_at > now() - interval '3 days'
                                    then now() + interval '4 minutes' end
          from due
         where g.id = due.id
        returning g.gateway_order_id, due.next_check_at as was_due
    )
    select coalesce(jsonb_agg(gateway_order_id order by was_due), '[]'::jsonb) into v_orders from held;

    with due as (
        select g.id, g.refund_check_at
          from wallet.gateway_orders g
         where g.refund_check_at <= now()
         order by g.refund_check_at
         limit least(p_limit, 100)
           for update skip locked
    ), held as (
        update wallet.gateway_orders g
           set refund_check_at = case
                   when g.paid_at > now() - interval '1 hour'   then now() + interval '4 minutes'
                   when g.paid_at > now() - interval '1 day'    then now() + interval '1 hour'
                   when g.paid_at > now() - interval '6 months' then now() + interval '1 day'
               end
          from due
         where g.id = due.id
        returning g.gateway_order_id, g.amount, g.refund_status, due.refund_check_at as was_due
    )
    select coalesce(jsonb_agg(jsonb_build_object('order_id', gateway_order_id, 'amount', amount,
                                                 'sent', refund_status is not null) order by was_due), '[]'::jsonb)
      into v_refunds from held;

    return jsonb_build_object('ok', true, 'orders', v_orders, 'refunds', v_refunds);
end;
$$;

-- What Cashfree said about a refund: pending | done | cancelled | refused. {ok, replay}; replay = it had ended before
-- (done or cancelled) and nothing was changed.
create function wallet_private.gateway_refund_result(p_gateway_order_id text, p_status text)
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
               refund_check_at = case when p_status = 'pending' then g.refund_check_at end
         where g.id = r.id;
    end if;
    return jsonb_build_object('ok', true, 'replay', false);
end;
$$;

create function public.wallet_svc_gateway_refund_result(p_gateway_order_id text, p_status text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.gateway_refund_result(p_gateway_order_id, p_status); $$;

-- ===========================================================================
-- Privileges (run_gateway_checks and claim_gateway_checks keep theirs: create or replace)
-- ===========================================================================

revoke all on function wallet_private.plan_bank_refund()                          from public, anon, authenticated, service_role;
revoke all on function wallet_private.gateway_refund_result(text, text)           from public, anon, authenticated, service_role;
revoke all on function public.wallet_svc_gateway_refund_result(text, text)        from public, anon, authenticated;
grant execute on function public.wallet_svc_gateway_refund_result(text, text)     to service_role;
