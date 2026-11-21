-- Editable parties, step 2: pass capacity and sold out, ticket payment gated on the party, and cancel
-- refunds as Rave Tokens (docs/superpowers/specs/2026-11-21-editable-parties-design.md, "Builder's calls").
--
-- Booking gate: a BEFORE INSERT trigger on public.tickets (tickets_party_gate). For a ticket whose
-- event_id is a public.parties id it takes the party row FOR UPDATE (so concurrent bookings of the last pass
-- serialise) and refuses, raising
--   PARTY_UNAVAILABLE (SQLSTATE RVR04) when the party is not published, its wallet.events row is not open,
--                     or tier.id is not one of its passes;
--   SOLD_OUT (SQLSTATE RVR03) when paid quantity + pending quantity booked in the last 30 minutes
--                     (status not Cancelled) + the new quantity is over the pass capacity.
-- The message is the code and the detail is wallet_private.err(code). Tickets for events with no parties
-- row (legacy / other events) are not checked.
--
-- spend_tokens_for_ticket (202611170003) runs the same check before it charges: {ok:false, code:
-- PARTY_UNAVAILABLE | SOLD_OUT} (its own ticket excluded from the count). A ticket already Cancelled is no
-- longer answered as a paid replay (BAD_REQUEST, like any ticket that is not pending).
--
-- Lock order: the parties row FOR UPDATE first everywhere (the insert trigger, spend_tokens_for_ticket,
-- party_save and party_set_status, which already took it first), then the ticket rows, then the wallet
-- (FOR SHARE) and its lots (FOR UPDATE), as before.
--
-- Cancel: party_set_status(id, 'cancelled'), in the same transaction, after closing wallet.events, cancels
-- every ticket of the party that is not Cancelled yet. Each paid ticket is refunded once
-- (wallet_private.refund_ticket, wallet.ticket_refunds.ticket_id is unique):
--   tokens - a ticket paid with tokens (it has 'ticket' lot_spends) gets back exactly the lots it drew
--            (restore_lots, 'reversal' lot_spends under the refund id) and the spend's test reclass is
--            undone (test_reclass, as reverse_payment does). Like a load, the refund keeps the balance
--            valid token_lot_months (12) from now: the wallet's expired lots are forfeited first
--            (expire_lots, so nothing that ran out before is revived), then after the restore every open
--            lot of the wallet gets expires_at = greatest(expires_at, now() + 12 months), so a restored lot
--            that had expired is not forfeited by the next sweep;
--   card   - any other paid ticket (card / UPI, or a test-mode ticket marked paid that never posted
--            revenue; ticket_revenue may go negative in the sandbox) gets a new lot of the ticket total
--            (token_lot_months = 12; the 202611210009 trigger extends the rest of the balance to it), in a
--            wallet made for the buyer when they have none.
-- Ledger: one 'refund' txn per ticket, ticket_revenue ('ravers') -> the buyer's purse, ref = the refund id.
-- Pending tickets become Cancelled with no credit.
-- Refunded tickets keep payment_status = 'paid' and get status = 'Cancelled' (decision, 21 Nov review):
-- the payment did happen, the refund is recorded in wallet.ticket_refunds and the ledger, and the app reads
-- a Cancelled ticket as not valid. Anything that counts paid tickets as sold or valid must also exclude
-- status = 'Cancelled' (pass_sold and party_pass_remaining still count them; harmless only because they
-- exist only on a cancelled party, which is final).
--
-- get_wallet (202611170005) history gains type 'refund': id = the refund id, amount = tokens refunded,
-- label 'Party cancelled'. The app shows it as "Party cancelled · N tokens refunded" (N with Indian
-- grouping).
--
-- Replaced (create or replace, same signatures): spend_tokens_for_ticket (202611170003), get_wallet
-- (202611170005), party_set_status (202611210010). Ledger txn kind 'refund' added.
-- Reverse with 202611210011_party_capacity_cancel.down.sql.

-- ===========================================================================
-- Schema
-- ===========================================================================

alter table wallet.ledger_txns drop constraint ledger_txns_kind_check;
alter table wallet.ledger_txns add constraint ledger_txns_kind_check check
    (kind in ('topup', 'payment', 'reversal', 'forfeit', 'payout', 'adjustment', 'order', 'ticket',
              'admin_receipt', 'test_grant', 'test_reclass', 'refund'));

-- One row per refunded ticket. ticket_id has no foreign key: a deleted account takes its tickets with it,
-- the refund (like the ledger) stays.
create table wallet.ticket_refunds (
    id         uuid primary key default gen_random_uuid(),
    ticket_id  uuid not null unique,
    party_id   text not null,
    wallet_id  uuid not null references wallet.wallets (id),
    amount     bigint not null check (amount > 0),
    method     text not null check (method in ('tokens', 'card')),
    lot_id     uuid references wallet.lots (id),  -- the new lot of a card refund; null for tokens
    created_at timestamptz not null default now(),
    constraint ticket_refunds_lot_check check ((method = 'card') = (lot_id is not null))
);
create index ticket_refunds_wallet_idx on wallet.ticket_refunds (wallet_id, created_at desc);
create index ticket_refunds_party_idx on wallet.ticket_refunds (party_id);

alter table wallet.ticket_refunds enable row level security;
revoke all on wallet.ticket_refunds from public, anon, authenticated, service_role;
grant select on wallet.ticket_refunds to service_role;

-- ===========================================================================
-- Booking gate
-- ===========================================================================

-- null when a ticket of p_qty x pass p_pass may be booked or paid for p_party, else 'PARTY_UNAVAILABLE' or
-- 'SOLD_OUT' (rules in the header). p_ticket (the ticket itself) is left out of the count. Takes the party
-- row FOR UPDATE; null when p_party is no party.
create function wallet_private.party_ticket_problem(p_party text, p_pass text, p_qty int, p_ticket uuid)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
    r      record;
    v_cap  int;
    v_held int;
begin
    select pt.status, pt.passes into r from public.parties pt where pt.id = p_party for update;
    if not found then
        return null;
    end if;
    if r.status <> 'published'
       or not exists (select 1 from wallet.events e where e.event_ref = p_party and e.status = 'open') then
        return 'PARTY_UNAVAILABLE';
    end if;
    select (x->>'capacity')::int into v_cap from jsonb_array_elements(r.passes) x where x->>'id' = p_pass;
    if v_cap is null then
        return 'PARTY_UNAVAILABLE';
    end if;
    select coalesce(sum(t.quantity), 0)::int into v_held
      from public.tickets t
     where t.event_id = p_party and t.tier->>'id' = p_pass and t.id is distinct from p_ticket
       and (t.payment_status = 'paid'
            or (t.payment_status = 'pending' and t.status <> 'Cancelled'
                and t.booked_at > now() - interval '30 minutes'));
    if v_held + coalesce(p_qty, 0) > v_cap then
        return 'SOLD_OUT';
    end if;
    return null;
end;
$$;

create function wallet_private.ticket_party_gate()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_code text;
begin
    v_code := wallet_private.party_ticket_problem(new.event_id, new.tier->>'id', new.quantity, new.id);
    if v_code = 'SOLD_OUT' then
        raise exception using errcode = 'RVR03', message = 'SOLD_OUT', detail = wallet_private.err('SOLD_OUT')::text;
    elsif v_code is not null then
        raise exception using errcode = 'RVR04', message = 'PARTY_UNAVAILABLE',
                              detail = wallet_private.err('PARTY_UNAVAILABLE')::text;
    end if;
    return new;
end;
$$;

create trigger tickets_party_gate
    before insert on public.tickets
    for each row execute function wallet_private.ticket_party_gate();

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

-- ===========================================================================
-- Cancel refunds
-- ===========================================================================

-- Refunds a paid ticket as Rave Tokens and marks it Cancelled; payment_status stays 'paid' (see the header:
-- counts of paid tickets must exclude status = 'Cancelled'). Returns false, writing
-- nothing, when the ticket is unknown, not paid or refunded already. The caller holds the party row lock.
create function wallet_private.refund_ticket(p_ticket uuid)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
    r       record;
    v_rid   uuid := gen_random_uuid();
    v_wid   uuid;
    v_spent bigint;
    v_lot   uuid;
begin
    select t.id, t.user_id, t.event_id, t.total, t.payment_status into r
      from public.tickets t where t.id = p_ticket for update;
    if not found or r.payment_status is distinct from 'paid'
       or exists (select 1 from wallet.ticket_refunds x where x.ticket_id = p_ticket) then
        return false;
    end if;

    select l.wallet_id, -sum(s.amount)::bigint into v_wid, v_spent
      from wallet.lot_spends s join wallet.lots l on l.id = s.lot_id
     where s.kind = 'ticket' and s.ref_id = p_ticket
     group by l.wallet_id;

    if v_spent is not null and v_spent > 0 then
        -- Paid with tokens: exactly the lots it drew go back (restore_lots locks the wallet, then the lots).
        -- Lots that ran out before the refund are forfeited first, so the extension below revives only the
        -- restored ones.
        perform wallet_private.expire_lots(v_wid);
        insert into wallet.ticket_refunds (id, ticket_id, party_id, wallet_id, amount, method)
        values (v_rid, p_ticket, r.event_id, v_wid, v_spent, 'tokens');
        if wallet_private.restore_lots('ticket', p_ticket, v_rid) is null then
            raise exception 'refund_ticket: ticket % drew no lot', p_ticket;
        end if;
        -- Like a load: the balance (restored lots included) stays valid token_lot_months from now.
        perform 1 from wallet.lots l
         where l.wallet_id = v_wid and l.status = 'open'
         order by l.expires_at, l.created_at, l.id
           for update;
        update wallet.lots l
           set expires_at = greatest(l.expires_at,
                                     now() + make_interval(months => wallet_private.cfg_int('token_lot_months')::int))
         where l.wallet_id = v_wid and l.status = 'open';
        perform wallet_private.ledger_post('refund', v_rid, null, 'ticket_revenue', 'ravers',
                                           'purse', wallet_private.universal_purse_account(v_wid), v_spent);
        -- Undo the spend's test reclass for the test tokens put back.
        perform wallet_private.test_reclass('reversal', v_rid, null, 'ticket_revenue', 'ravers');
    else
        if r.total is null or r.total <= 0 then
            return false;
        end if;
        -- Paid by card / UPI: a new lot of the ticket total (the lots trigger extends the balance).
        v_wid := wallet_private.ensure_wallet(r.user_id);
        perform 1 from wallet.wallets w where w.id = v_wid for share;
        insert into wallet.lots (wallet_id, topup_id, amount, remaining, expires_at)
        values (v_wid, null, r.total, r.total,
                now() + make_interval(months => wallet_private.cfg_int('token_lot_months')::int))
        returning id into v_lot;
        insert into wallet.ticket_refunds (id, ticket_id, party_id, wallet_id, amount, method, lot_id)
        values (v_rid, p_ticket, r.event_id, v_wid, r.total, 'card', v_lot);
        perform wallet_private.ledger_post('refund', v_rid, null, 'ticket_revenue', 'ravers',
                                           'purse', wallet_private.universal_purse_account(v_wid), r.total);
    end if;

    update public.tickets t set status = 'Cancelled' where t.id = p_ticket;
    return true;
end;
$$;

create or replace function public.party_set_status(p_id text, p_status text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := wallet_private.party_editor();
    r         public.parties%rowtype;
    v_problem jsonb;
    v_eid     int;
    r_ticket  record;
begin
    if v_actor is null then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if p_id is null or p_status is null or p_status not in ('draft', 'published', 'cancelled') then
        return wallet_private.party_bad('status');
    end if;
    select * into r from public.parties pt where pt.id = p_id for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if r.status = p_status then
        return jsonb_build_object('ok', true, 'id', p_id, 'status', p_status, 'changed', false);
    end if;
    if r.status = 'cancelled' then
        return wallet_private.party_bad('status');
    end if;

    if p_status = 'published' then
        v_problem := coalesce(wallet_private.party_problem(to_jsonb(r)),
                              wallet_private.party_sold_problem(p_id, r.passes, r.passes));
        if v_problem is not null then
            return v_problem;
        end if;
        update public.parties pt set status = 'published', updated_by = v_actor, updated_at = now() where pt.id = p_id;
        perform wallet_private.party_sync(p_id);
    elsif p_status = 'draft' then
        -- Pass holders keep the party from their ticket snapshot; wallet.events stays as it is.
        update public.parties pt set status = 'draft', updated_by = v_actor, updated_at = now() where pt.id = p_id;
    else
        select e.eid into v_eid from wallet.events e where e.event_ref = p_id;
        if v_eid is null then
            return wallet_private.party_bad('status');  -- never published: nothing to cancel
        end if;
        update public.parties pt set status = 'cancelled', updated_by = v_actor, updated_at = now() where pt.id = p_id;
        v_problem := wallet_private.close_event(v_actor, v_eid, true);
        if (v_problem->>'ok') is distinct from 'true' then
            raise exception 'party_set_status: close_event failed for %: %', p_id, v_problem;
        end if;
        -- Every ticket not Cancelled yet: paid ones are refunded as Rave Tokens (once each), pending ones
        -- are cancelled with no credit. Tickets are locked in wallet order (then id), as expire_lots
        -- locks wallets, so two cancels or a cancel and the sweep cannot deadlock on lots.
        for r_ticket in
            select t.id, t.payment_status
              from public.tickets t
              left join wallet.wallets w on w.user_id = t.user_id
             where t.event_id = p_id and t.status <> 'Cancelled' and t.payment_status in ('paid', 'pending')
             order by w.id nulls last, t.user_id, t.id
               for update of t
        loop
            -- refund_ticket also marks the ticket Cancelled; false (pending, or refunded already) refunds nothing.
            if r_ticket.payment_status <> 'paid' or not wallet_private.refund_ticket(r_ticket.id) then
                update public.tickets t set status = 'Cancelled' where t.id = r_ticket.id;
            end if;
        end loop;
    end if;
    return jsonb_build_object('ok', true, 'id', p_id, 'status', p_status, 'changed', true);
end;
$$;

-- ===========================================================================
-- get_wallet: refunds in the history
-- ===========================================================================

create or replace function wallet_private.get_wallet(p_user uuid)
returns jsonb
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
    r_wallet  record;
    v_lots    jsonb;
    v_balance bigint;
    v_next    jsonb;
    v_history jsonb;
begin
    if p_user is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select w.id, w.status into r_wallet from wallet.wallets w where w.user_id = p_user;
    if not found then
        return jsonb_build_object('ok', true, 'wallet_id', null, 'status', 'active', 'balance', 0,
                                  'next_expiry', null, 'lots', '[]'::jsonb, 'history', '[]'::jsonb,
                                  'server_time_ms', wallet_private.now_ms());
    end if;

    -- Exact expiry without waiting for the nightly sweep.
    perform wallet_private.expire_lots(r_wallet.id);

    select coalesce(jsonb_agg(jsonb_build_object('id', l.id, 'amount', l.amount, 'remaining', l.remaining,
                                                 'expires_at', l.expires_at)
                              order by l.expires_at, l.created_at, l.id), '[]'::jsonb),
           coalesce(sum(l.remaining), 0)::bigint
      into v_lots, v_balance
      from wallet.lots l
     where l.wallet_id = r_wallet.id and l.status = 'open' and l.remaining > 0 and l.expires_at > now();
    v_next := case when jsonb_array_length(v_lots) = 0 then null
                   else jsonb_build_object('amount', v_lots->0->'remaining', 'expires_at', v_lots->0->'expires_at') end;

    -- eid only on payment / reversal rows; label = vendor name (payment, reversal), event name (legacy
    -- per-event forfeits). Order / ticket rows come from lot_spends (their labels arrive with the token
    -- checkout migration). Payment rows also carry (kid, ctr) so clients can match pending local payments
    -- (CONTRACT section 6). Admin receipts ('admin_receipt', "Paid to RAVERS.IN") carry (kid, ctr) too;
    -- test token grants are 'test_grant' ("Test tokens"). Party cancel refunds are 'refund' ("Party
    -- cancelled", amount = tokens refunded; the app shows "Party cancelled · N tokens refunded"). Nulls are
    -- stripped.
    with h as (
        select 'topup'::text as h_type, t.id as h_id, null::int as h_eid, t.amount as h_amount,
               t.credited_at as h_at, null::text as h_label, null::text as h_vendor,
               null::bigint as h_kid, null::bigint as h_ctr
          from wallet.topups t
         where t.wallet_id = r_wallet.id and t.status = 'credited'
        union all
        select 'payment', p.id, p.eid, p.amount, p.accepted_at, v.name, v.name, p.kid, p.ctr
          from wallet.payments p
          join wallet.vendors v on v.id = p.vendor_id
         where p.wallet_id = r_wallet.id
        union all
        select 'reversal', r.id, p.eid, p.amount, r.created_at, v.name, v.name, null, null
          from wallet.reversals r
          join wallet.payments p on p.id = r.payment_id
          join wallet.vendors v on v.id = p.vendor_id
         where p.wallet_id = r_wallet.id
        union all
        -- lot expiries: forfeit txns reference the lot (ledger_txns_ref_idx + lots_wallet_status_expiry_idx)
        select 'expired', x.id, null, -le.amount, x.created_at, null, null, null, null
          from wallet.ledger_txns x
          join wallet.ledger_entries le on le.txn_id = x.id and le.account_type = 'purse'
         where x.kind = 'forfeit'
           and x.ref_id in (select l.id from wallet.lots l where l.wallet_id = r_wallet.id)
        union all
        -- legacy per-event forfeits (close_event / top-up after close): ref = the wallet id
        select 'expired', x.id, null, -le.amount, x.created_at, e.name, null, null, null
          from wallet.ledger_txns x
          join wallet.ledger_entries le on le.txn_id = x.id and le.account_type = 'purse'
          left join wallet.events e on e.eid = x.eid
         where x.kind = 'forfeit' and x.ref_id = r_wallet.id
        union all
        select s.kind, s.ref_id, null, -sum(s.amount)::bigint, min(s.created_at), null, null, null, null
          from wallet.lot_spends s
          join wallet.lots l on l.id = s.lot_id
         where l.wallet_id = r_wallet.id and s.kind in ('order', 'ticket')
         group by s.kind, s.ref_id
        union all
        select 'admin_receipt', a.id, null, a.amount, a.accepted_at, 'Paid to RAVERS.IN', null, a.kid, a.ctr
          from wallet.admin_receipts a
         where a.wallet_id = r_wallet.id
        union all
        select 'test_grant', g.lot_id, null, l.amount, g.granted_at, 'Test tokens', null, null, null
          from wallet.test_grants g
          join wallet.lots l on l.id = g.lot_id
         where g.wallet_id = r_wallet.id
        union all
        select 'refund', r.id, null, r.amount, r.created_at, 'Party cancelled', null, null, null
          from wallet.ticket_refunds r
         where r.wallet_id = r_wallet.id
    ), latest as (
        select * from h order by h.h_at desc, h.h_id desc limit 50
    )
    select coalesce(jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
               'type', l.h_type, 'id', l.h_id, 'eid', l.h_eid, 'amount', l.h_amount, 'at', l.h_at,
               'label', l.h_label, 'vendor_name', l.h_vendor, 'kid', l.h_kid, 'ctr', l.h_ctr))
             order by l.h_at desc, l.h_id desc), '[]'::jsonb)
      into v_history
      from latest l;

    return jsonb_build_object('ok', true, 'wallet_id', r_wallet.id, 'status', r_wallet.status,
                              'balance', v_balance, 'next_expiry', v_next, 'lots', v_lots,
                              'history', v_history, 'server_time_ms', wallet_private.now_ms());
end;
$$;

-- ===========================================================================
-- Privileges
-- ===========================================================================

revoke all on function wallet_private.party_ticket_problem(text, text, int, uuid) from public, anon, authenticated, service_role;
revoke all on function wallet_private.ticket_party_gate()                          from public, anon, authenticated, service_role;
revoke all on function wallet_private.refund_ticket(uuid)                          from public, anon, authenticated, service_role;
-- refund_ticket moves tokens for a ticket of a party its caller has locked: only party_set_status calls it.
-- spend_tokens_for_ticket, party_set_status and get_wallet keep their grants (create or replace).
