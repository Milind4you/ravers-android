-- Reverses 202611210011_party_capacity_cancel.sql: drops the tickets booking gate, refund_ticket and
-- wallet.ticket_refunds, restores spend_tokens_for_ticket (202611170003), party_set_status (202611210010),
-- get_wallet (202611170005) and the ledger txn kinds (202611170005). Refuses while any ticket has been
-- refunded (the refund rows and their 'refund' ledger txns cannot fit the old checks).

do $$
begin
    if exists (select 1 from wallet.ticket_refunds) or exists (select 1 from wallet.ledger_txns x where x.kind = 'refund') then
        raise exception 'cannot reverse: party cancel refunds exist';
    end if;
end $$;

drop trigger if exists tickets_party_gate on public.tickets;

create or replace function public.spend_tokens_for_ticket(p_ticket uuid)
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
    end if;
    return jsonb_build_object('ok', true, 'id', p_id, 'status', p_status, 'changed', true);
end;
$$;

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
    -- test token grants are 'test_grant' ("Test tokens"). Nulls are stripped.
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

drop function if exists wallet_private.refund_ticket(uuid);
drop function if exists wallet_private.ticket_party_gate();
drop function if exists wallet_private.party_ticket_problem(text, text, int, uuid);
drop table if exists wallet.ticket_refunds;

alter table wallet.ledger_txns drop constraint ledger_txns_kind_check;
alter table wallet.ledger_txns add constraint ledger_txns_kind_check check
    (kind in ('topup', 'payment', 'reversal', 'forfeit', 'payout', 'adjustment', 'order', 'ticket',
              'admin_receipt', 'test_grant', 'test_reclass'));
