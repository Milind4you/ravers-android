-- Universal Rave Tokens, step 2: wallet functions on one universal balance per wallet
-- (docs/superpowers/specs/2026-11-16-universal-rave-tokens-design.md, "Server functions").
--
-- The purse ledger account is now '<wallet_id>' (universal_purse_account) and the spendable balance is
-- the sum of the wallet's open, unexpired lots. Spends draw lots FIFO by expiry (consume_lots, recorded
-- in lot_spends), reversals put back exactly what a payment drew (restore_lots), and expire_lots forfeits
-- what is left in a lot once it expires (lazily from get_wallet, nightly via pg_cron in 202611170004).
--
-- Lock order everywhere: wallet row FOR SHARE, then lots FOR UPDATE ordered by (expires_at, created_at, id).
--
-- Replaced (create or replace, same signatures): get_wallet (now VOLATILE), create_topup (5-arg legacy
-- overload, ignores eid), credit_topup, redeem, reverse_payment, close_event, settlement.
-- New: universal_purse_account, lot_balance, expire_lots, consume_lots, restore_lots, create_topup (4-arg);
-- public wrappers wallet_svc_create_topup (4-arg) and wallet_svc_expire_lots. consume_lots / restore_lots
-- move tokens without a ledger txn of their own, so they get no public wrapper.
-- balance_drift loses its legacy per-event branch: nothing posts to '<wallet_id>:<eid>' any more.
-- Reverse with 202611170002_universal_tokens_functions.down.sql.

-- ===========================================================================
-- Lot primitives
-- ===========================================================================

create function wallet_private.universal_purse_account(p_wallet uuid)
returns text
language sql
immutable
security definer
set search_path = ''
as $$
    select p_wallet::text;
$$;

-- Spendable balance: open lots that have not reached expires_at.
create function wallet_private.lot_balance(p_wallet uuid)
returns bigint
language sql
stable
security definer
set search_path = ''
as $$
    select coalesce(sum(l.remaining), 0)::bigint
      from wallet.lots l
     where l.wallet_id = p_wallet and l.status = 'open' and l.expires_at > now();
$$;

-- Forfeits every open lot (of p_wallet, or of every wallet when null) whose expires_at has passed and that
-- still holds tokens: one 'forfeit' txn per lot ('<wid>' -> forfeited_revenue, ref = lot id, no event),
-- and remaining = 0 / status = 'expired' in the same statement. Returns the number of lots expired.
create function wallet_private.expire_lots(p_wallet uuid default null)
returns int
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_n int;
begin
    -- Lock order: the wallets first (FOR SHARE, like redeem / credit_topup), then their lots.
    perform 1
       from wallet.wallets w
      where w.id in (select l.wallet_id from wallet.lots l
                      where l.status = 'open' and l.remaining > 0 and l.expires_at <= now()
                        and (p_wallet is null or l.wallet_id = p_wallet))
      order by w.id
        for share of w;

    with due as (
        select l.id, l.wallet_id, l.remaining
          from wallet.lots l
         where l.status = 'open' and l.remaining > 0 and l.expires_at <= now()
           and (p_wallet is null or l.wallet_id = p_wallet)
         order by l.wallet_id, l.expires_at, l.created_at, l.id
           for update of l
    ), expired as (
        update wallet.lots l
           set remaining = 0, status = 'expired'
          from due
         where l.id = due.id
        returning due.id, due.wallet_id, due.remaining
    )
    select count(wallet_private.ledger_post('forfeit', x.id, null,
                                            'purse', wallet_private.universal_purse_account(x.wallet_id),
                                            'forfeited_revenue', 'ravers', x.remaining))::int
      into v_n
      from expired x;
    return v_n;
end;
$$;

-- Draws p_amount from the wallet's open, unexpired lots, soonest expiry first, recording one negative
-- lot_spends row (p_kind, p_ref) per lot touched. The lots are locked FOR UPDATE in spend order as they
-- are read (one pass). Raises INSUFFICIENT_FUNDS (SQLSTATE RVR02, detail = wallet_private.err(...)) when
-- they do not cover p_amount; the raise undoes this call's writes (callers catch it in a subtransaction).
-- The caller holds the wallet row FOR SHARE and posts the ledger txn. Returns the spendable balance after.
create function wallet_private.consume_lots(p_wallet uuid, p_amount bigint, p_kind text, p_ref uuid)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_left bigint := p_amount;
    v_take bigint;
    r      record;
begin
    if p_wallet is null or p_amount is null or p_amount <= 0 or p_kind is null then
        raise exception 'consume_lots: bad arguments (wallet %, amount %, kind %)', p_wallet, p_amount, p_kind;
    end if;

    for r in
        select l.id, l.remaining
          from wallet.lots l
         where l.wallet_id = p_wallet and l.status = 'open' and l.remaining > 0 and l.expires_at > now()
         order by l.expires_at, l.created_at, l.id
           for update of l
    loop
        v_take := least(r.remaining, v_left);
        update wallet.lots l set remaining = l.remaining - v_take where l.id = r.id;
        insert into wallet.lot_spends (lot_id, kind, ref_id, amount) values (r.id, p_kind, p_ref, -v_take);
        v_left := v_left - v_take;
        exit when v_left = 0;
    end loop;

    if v_left > 0 then
        raise exception using errcode = 'RVR02', message = 'INSUFFICIENT_FUNDS',
                              detail = wallet_private.err('INSUFFICIENT_FUNDS')::text;
    end if;
    return wallet_private.lot_balance(p_wallet);
end;
$$;

-- Puts back exactly what the (p_kind, p_ref) spend drew from each lot, as 'reversal' lot_spends rows
-- referencing p_reversal_ref. A lot that has expired since is reopened with the restored tokens; the next
-- expire_lots forfeits them. Returns the wallet's spendable balance, or null when the spend drew from no
-- lot (e.g. a payment made before the universal migration). The caller posts the ledger txn.
create function wallet_private.restore_lots(p_kind text, p_ref uuid, p_reversal_ref uuid)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_wid uuid;
    r     record;
begin
    if p_kind is null or p_ref is null or p_reversal_ref is null then
        raise exception 'restore_lots: bad arguments (kind %, ref %, reversal %)', p_kind, p_ref, p_reversal_ref;
    end if;
    select l.wallet_id into v_wid
      from wallet.lot_spends s join wallet.lots l on l.id = s.lot_id
     where s.kind = p_kind and s.ref_id = p_ref
     limit 1;
    if v_wid is null then
        return null;
    end if;

    perform 1 from wallet.wallets w where w.id = v_wid for share;
    perform 1
       from wallet.lots l
      where l.id in (select s.lot_id from wallet.lot_spends s where s.kind = p_kind and s.ref_id = p_ref)
      order by l.expires_at, l.created_at, l.id
        for update of l;

    for r in
        select s.lot_id, -sum(s.amount)::bigint as amount
          from wallet.lot_spends s join wallet.lots l on l.id = s.lot_id
         where s.kind = p_kind and s.ref_id = p_ref
         group by s.lot_id, l.expires_at, l.created_at
        having sum(s.amount) < 0
         order by l.expires_at, l.created_at, s.lot_id
    loop
        update wallet.lots l
           set remaining = l.remaining + r.amount, status = 'open'
         where l.id = r.lot_id;
        insert into wallet.lot_spends (lot_id, kind, ref_id, amount) values (r.lot_id, 'reversal', p_reversal_ref, r.amount);
    end loop;

    return wallet_private.lot_balance(v_wid);
end;
$$;

-- ===========================================================================
-- Payer functions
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
    -- (CONTRACT section 6). Nulls are stripped.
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

-- Universal top-up: no event.
create function wallet_private.create_topup(
    p_user uuid, p_amount bigint, p_gateway text, p_gateway_order_id text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_wid      uuid;
    v_wstatus  text;
    v_id       uuid;
    r_existing record;
    v_code     text;
begin
    if p_user is null or p_amount is null
       or coalesce(p_gateway, '') = '' or coalesce(p_gateway_order_id, '') = ''
       or length(p_gateway_order_id) > 128 or length(p_gateway) > 32 then
        return wallet_private.err('BAD_REQUEST');
    end if;
    if p_amount < wallet_private.cfg_int('min_topup') or p_amount > wallet_private.cfg_int('max_topup') then
        return wallet_private.err('TOPUP_INVALID');
    end if;
    if not exists (select 1 from auth.users u where u.id = p_user) then
        return wallet_private.err('UNAUTHENTICATED');
    end if;

    -- Cheap pre-check: an order id already used by another user is refused before any write.
    if exists (select 1 from wallet.topups t join wallet.wallets w on w.id = t.wallet_id
                where t.gateway_order_id = p_gateway_order_id and w.user_id <> p_user) then
        return wallet_private.err('TOPUP_INVALID');
    end if;

    -- Subtransaction: a decline rolls back the wallet ensure_wallet may have created.
    begin
        v_wid := wallet_private.ensure_wallet(p_user);
        select w.status into v_wstatus from wallet.wallets w where w.id = v_wid;
        if v_wstatus <> 'active' then
            v_code := 'WALLET_FROZEN';
            raise exception using errcode = 'RVR01', message = 'create_topup decline';
        end if;

        insert into wallet.topups (wallet_id, eid, amount, gateway, gateway_order_id)
        values (v_wid, null, p_amount, p_gateway, p_gateway_order_id)
        on conflict (gateway_order_id) do nothing
        returning id into v_id;

        if v_id is null then
            -- Same order id replayed: idempotent only if it is the same request (wallet + amount; a
            -- top-up created before the universal migration may still carry an eid, which is ignored).
            select t.id, t.wallet_id, t.amount into r_existing
              from wallet.topups t where t.gateway_order_id = p_gateway_order_id;
            if not (r_existing.wallet_id = v_wid and r_existing.amount = p_amount) then
                v_code := 'TOPUP_INVALID';
                raise exception using errcode = 'RVR01', message = 'create_topup decline';
            end if;
            v_id := r_existing.id;
        end if;
    exception
        when sqlstate 'RVR01' then
            null; -- rolled back; v_code carries the decline
    end;

    if v_code is not null then
        return wallet_private.err(v_code);
    end if;
    return jsonb_build_object('ok', true, 'topup_id', v_id);
end;
$$;

-- Deprecated overload kept for v1.0 clients: p_eid is ignored.
create or replace function wallet_private.create_topup(
    p_user uuid, p_eid int, p_amount bigint, p_gateway text, p_gateway_order_id text)
returns jsonb
language sql
security definer
set search_path = ''
as $$
    select wallet_private.create_topup(p_user, p_amount, p_gateway, p_gateway_order_id);
$$;

create or replace function wallet_private.credit_topup(p_gateway_order_id text, p_gateway_payment_id text, p_amount bigint)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r_topup   record;
    v_credited timestamptz;
begin
    if coalesce(p_gateway_order_id, '') = '' or coalesce(p_gateway_payment_id, '') = '' or p_amount is null then
        return wallet_private.err('BAD_REQUEST');
    end if;

    select t.id, t.wallet_id, t.eid, t.amount, t.status, t.gateway_payment_id into r_topup
      from wallet.topups t
     where t.gateway_order_id = p_gateway_order_id
       for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if p_amount <> r_topup.amount then
        return wallet_private.err('TOPUP_INVALID');
    end if;

    if r_topup.status = 'credited' then
        if r_topup.gateway_payment_id is distinct from p_gateway_payment_id then
            insert into wallet.alerts (kind, subject, detail)
            values ('topup_duplicate_payment', r_topup.id::text,
                    jsonb_build_object('topup_id', r_topup.id, 'gateway_order_id', p_gateway_order_id,
                                       'credited_payment_id', r_topup.gateway_payment_id,
                                       'duplicate_payment_id', p_gateway_payment_id, 'amount', p_amount));
        end if;
        return jsonb_build_object('ok', true, 'topup_id', r_topup.id, 'status', 'already_credited',
                                  'balance', wallet_private.lot_balance(r_topup.wallet_id));
    end if;
    if r_topup.status <> 'created' then
        return wallet_private.err('TOPUP_INVALID');
    end if;
    -- Serialise credits that carry the same gateway payment id on different orders, so the
    -- check below sees a concurrent winner (READ COMMITTED) instead of hitting the unique index.
    perform pg_advisory_xact_lock(1381388849 /* 'RVR1' */, hashtext(p_gateway_payment_id));
    if exists (select 1 from wallet.topups t
                where t.gateway_payment_id = p_gateway_payment_id and t.id <> r_topup.id) then
        insert into wallet.alerts (kind, subject, detail)
        values ('topup_payment_reused', r_topup.id::text,
                jsonb_build_object('topup_id', r_topup.id, 'gateway_order_id', p_gateway_order_id,
                                   'gateway_payment_id', p_gateway_payment_id, 'amount', p_amount));
        return wallet_private.err('TOPUP_INVALID');
    end if;

    -- Mark credited first; the unique index on gateway_payment_id is the last line of defence.
    begin
        update wallet.topups t
           set status = 'credited', gateway_payment_id = p_gateway_payment_id, credited_at = now()
         where t.id = r_topup.id
        returning t.credited_at into v_credited;
    exception
        when unique_violation then
            insert into wallet.alerts (kind, subject, detail)
            values ('topup_payment_reused', r_topup.id::text,
                    jsonb_build_object('topup_id', r_topup.id, 'gateway_order_id', p_gateway_order_id,
                                       'gateway_payment_id', p_gateway_payment_id, 'amount', p_amount));
            return wallet_private.err('TOPUP_INVALID');
    end;

    -- Lock order: wallet FOR SHARE (as redeem / expire_lots), then the new lot.
    perform 1 from wallet.wallets w where w.id = r_topup.wallet_id for share;
    insert into wallet.lots (wallet_id, topup_id, amount, remaining, expires_at)
    values (r_topup.wallet_id, r_topup.id, r_topup.amount, r_topup.amount,
            v_credited + make_interval(months => wallet_private.cfg_int('token_lot_months')::int));

    perform wallet_private.ledger_post('topup', r_topup.id, r_topup.eid,
                                       'gateway_clearing', 'ravers',
                                       'purse', wallet_private.universal_purse_account(r_topup.wallet_id),
                                       r_topup.amount);

    return jsonb_build_object('ok', true, 'topup_id', r_topup.id, 'status', 'credited',
                              'balance', wallet_private.lot_balance(r_topup.wallet_id));
end;
$$;

-- ===========================================================================
-- Till functions
-- ===========================================================================

-- The edge layer has already checked format, signature, time window and order_total == amt.
-- p_eid is the QR's signed event: 0 (universal) or the till's own event; the till decides the event.
create or replace function wallet_private.redeem(
    p_till uuid, p_user uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid int,
    p_amount bigint, p_order_id text, p_signed_ts bigint)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_count   int;
    r_auth    record;
    r_event   record;
    v_wstatus text;
    r_key     record;
    r_pay     record;
    v_balance bigint;
    v_pid     uuid;
    v_new_pid uuid;
    v_code    text;
    v_result  jsonb;
begin
    if p_till is null or p_user is null or p_kid is null or p_ctr is null or p_wid is null
       or p_eid is null or p_amount is null or p_signed_ts is null
       or p_order_id is null or p_order_id !~ '^[A-Za-z0-9_-]{1,64}$'
       or p_kid < 1 or p_ctr < 0 or p_signed_ts < 0 then
        return jsonb_build_object('ok', false, 'status', 'DECLINED', 'code', 'BAD_REQUEST');
    end if;

    -- 1. Rate limit per till per minute (the counter row also serialises a till's redeems).
    insert into wallet_private.till_rate as r (till_id, window_start, count)
    values (p_till, date_trunc('minute', now()), 1)
    on conflict (till_id, window_start) do update set count = r.count + 1
    returning r.count into v_count;
    if v_count = 1 then
        -- First redeem of a new minute for this till: drop its stale windows.
        delete from wallet_private.till_rate r
         where r.till_id = p_till and r.window_start < date_trunc('minute', now()) - interval '10 minutes';
    end if;
    if v_count > wallet_private.cfg_int('redeem_rate_per_min') then
        return wallet_private.redeem_decline(p_till, 'RATE_LIMITED');
    end if;

    -- 2. Till active and user is staff for the till's eid; a non-zero QR event must be the till's event.
    select * into r_auth from wallet_private.till_auth(p_till, p_user);
    if r_auth.o_code is not null then
        return wallet_private.redeem_decline(p_till, r_auth.o_code);
    end if;
    if p_eid <> 0 and p_eid <> r_auth.o_eid then
        return wallet_private.redeem_decline(p_till, 'WRONG_EVENT');
    end if;

    -- 3. Event open and not past ends_at + grace. FOR SHARE serialises with close_event.
    select e.status, e.ends_at into r_event from wallet.events e where e.eid = r_auth.o_eid for share;
    if r_event.status <> 'open' or now() >= r_event.ends_at + wallet_private.grace() then
        return wallet_private.redeem_decline(p_till, 'EVENT_CLOSED');
    end if;

    -- 4. Wallet active (FOR SHARE serialises with freeze; lots are locked after it), key active and
    --    belongs to the wid.
    select w.status into v_wstatus from wallet.wallets w where w.id = p_wid for share;
    if v_wstatus is distinct from 'active' then
        return wallet_private.redeem_decline(p_till, 'WALLET_FROZEN');
    end if;
    select k.wallet_id, k.status into r_key from wallet.device_keys k where k.kid = p_kid;
    if not found or r_key.status <> 'active' or r_key.wallet_id <> p_wid then
        return wallet_private.redeem_decline(p_till, 'WALLET_FROZEN');
    end if;

    -- 5. Amount within max_payment.
    if p_amount < 1 or p_amount > wallet_private.cfg_int('max_payment') then
        return wallet_private.redeem_decline(p_till, 'AMOUNT_MISMATCH');
    end if;

    -- 6. Code already used?
    select p.id, p.till_id, p.order_id, p.amount, p.balance_after, p.status into r_pay
      from wallet.payments p
     where p.kid = p_kid and p.ctr = p_ctr
       for update;
    if found then
        -- A replay is the same signed QR: same till, same order AND the same amount. A (kid, ctr)
        -- stored with another amount is CODE_USED, never "Already paid" for a different sum.
        if r_pay.till_id = p_till and r_pay.order_id = p_order_id and r_pay.amount = p_amount then
            -- A refunded payment must never read as "Already paid".
            if r_pay.status = 'reversed' then
                return wallet_private.redeem_decline(p_till, 'ALREADY_REVERSED');
            end if;
            return jsonb_build_object('ok', true, 'status', 'APPROVED', 'payment_id', r_pay.id,
                                      'amount', r_pay.amount, 'balance', r_pay.balance_after, 'replay', true);
        end if;
        return wallet_private.redeem_decline(p_till, 'CODE_USED');
    end if;

    -- 7. Order already paid at this till? (the unique index covers every status)
    if exists (select 1 from wallet.payments p where p.till_id = p_till and p.order_id = p_order_id) then
        return wallet_private.redeem_decline(p_till, 'ORDER_ALREADY_PAID');
    end if;

    -- 8-10 run in a subtransaction so a lost race rolls back the debit.
    begin
        -- 8. Draw the lots (FIFO by expiry) only if they cover it. The payment id is fixed up front
        --    so lot_spends can reference it.
        v_new_pid := gen_random_uuid();
        begin
            v_balance := wallet_private.consume_lots(p_wid, p_amount, 'payment', v_new_pid);
        exception
            when sqlstate 'RVR02' then
                -- consume_lots' INSUFFICIENT_FUNDS; the till contract's code for it is INSUFFICIENT_BALANCE.
                v_code := 'INSUFFICIENT_BALANCE';
        end;
        if v_code is null then
            -- 9. Insert; a concurrent winner on (kid,ctr) or (till_id,order_id) makes this a no-op.
            insert into wallet.payments (id, kid, ctr, wallet_id, eid, vendor_id, organizer_id, till_id, staff_user,
                                         order_id, amount, mode, signed_ts, balance_after)
            values (v_new_pid, p_kid, p_ctr, p_wid, r_auth.o_eid, r_auth.o_vendor, r_auth.o_organizer, p_till, p_user,
                    p_order_id, p_amount, 'online', p_signed_ts, v_balance)
            on conflict do nothing
            returning id into v_pid;

            if v_pid is null then
                -- Lost the race: re-run steps 6/7 against the committed winner, then undo the debit.
                select p.id, p.till_id, p.order_id, p.amount, p.balance_after, p.status into r_pay
                  from wallet.payments p
                 where p.kid = p_kid and p.ctr = p_ctr;
                if found then
                    if r_pay.till_id is distinct from p_till or r_pay.order_id is distinct from p_order_id
                       or r_pay.amount is distinct from p_amount then
                        v_code := 'CODE_USED';
                    elsif r_pay.status = 'reversed' then
                        v_code := 'ALREADY_REVERSED';
                    else
                        v_result := jsonb_build_object('ok', true, 'status', 'APPROVED', 'payment_id', r_pay.id,
                                                       'amount', r_pay.amount, 'balance', r_pay.balance_after,
                                                       'replay', true);
                    end if;
                elsif exists (select 1 from wallet.payments p where p.till_id = p_till and p.order_id = p_order_id) then
                    v_code := 'ORDER_ALREADY_PAID';
                else
                    raise exception 'redeem: unresolved insert conflict (kid=%, ctr=%)', p_kid, p_ctr;
                end if;
                raise exception using errcode = 'RVR01', message = 'redeem rollback';
            end if;

            -- 10. Ledger: universal purse -amt / organizer_payable +amt, on the till's event.
            perform wallet_private.ledger_post('payment', v_pid, r_auth.o_eid,
                                               'purse', wallet_private.universal_purse_account(p_wid),
                                               'organizer_payable', r_auth.o_organizer::text, p_amount);
            v_result := jsonb_build_object('ok', true, 'status', 'APPROVED', 'payment_id', v_pid,
                                           'amount', p_amount, 'balance', v_balance, 'replay', false);
        end if;
    exception
        when sqlstate 'RVR01' then
            null; -- debit rolled back; v_code / v_result carry the outcome
    end;

    -- 11. Return.
    if v_code is not null then
        return wallet_private.redeem_decline(p_till, v_code);
    end if;
    return v_result;
end;
$$;

create or replace function wallet_private.reverse_payment(
    p_till uuid, p_user uuid, p_payment uuid, p_pin text, p_reason text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r_auth       record;
    r_att        record;
    r_uatt       record;
    v_failures   int;
    v_ufailures  int;
    v_sup        uuid;
    r_event      record;
    r_pay        record;
    v_balance    bigint;
    v_rid        uuid;
begin
    if p_till is null or p_user is null or p_payment is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select * into r_auth from wallet_private.till_auth(p_till, p_user);
    if r_auth.o_code is not null then
        return wallet_private.err(r_auth.o_code);
    end if;

    -- PIN lockout state, per till AND per (event, staff user) so that registering fresh tills does
    -- not reset the count. Row locks serialise attempts; lock order is till row, then user row.
    insert into wallet_private.pin_attempts (till_id) values (p_till) on conflict (till_id) do nothing;
    select a.failures, a.locked_until into r_att
      from wallet_private.pin_attempts a where a.till_id = p_till for update;
    insert into wallet_private.pin_user_attempts (eid, user_id) values (r_auth.o_eid, p_user)
    on conflict (eid, user_id) do nothing;
    select a.failures, a.locked_until into r_uatt
      from wallet_private.pin_user_attempts a where a.eid = r_auth.o_eid and a.user_id = p_user for update;
    if (r_att.locked_until is not null and r_att.locked_until > now())
       or (r_uatt.locked_until is not null and r_uatt.locked_until > now()) then
        return wallet_private.err('PIN_LOCKED');
    end if;
    if r_att.locked_until is not null then
        update wallet_private.pin_attempts a set failures = 0, locked_until = null where a.till_id = p_till;
    end if;
    if r_uatt.locked_until is not null then
        update wallet_private.pin_user_attempts a set failures = 0, locked_until = null
         where a.eid = r_auth.o_eid and a.user_id = p_user;
    end if;

    -- The approving PIN must belong to a supervisor/organizer of this event who answers for the
    -- till's organizer (staff.organizer_id, or the organizer of staff.vendor_id), or to an admin.
    if p_pin is not null and length(p_pin) between 1 and 64 then
        select s.user_id into v_sup
          from wallet.staff s
          left join wallet.vendors sv on sv.id = s.vendor_id
         where s.eid = r_auth.o_eid
           and s.role in ('supervisor', 'organizer')
           and s.pin_hash is not null
           and (coalesce(s.organizer_id, sv.organizer_id) = r_auth.o_organizer
                or wallet_private.is_admin(s.user_id))
           and s.pin_hash = extensions.crypt(p_pin, s.pin_hash)
         order by (s.user_id = p_user) desc, s.user_id
         limit 1;
    end if;
    if v_sup is null then
        update wallet_private.pin_attempts a
           set failures = a.failures + 1,
               locked_until = case when a.failures + 1 >= 5 then now() + interval '15 minutes' end
         where a.till_id = p_till
        returning a.failures into v_failures;
        update wallet_private.pin_user_attempts a
           set failures = a.failures + 1,
               locked_until = case when a.failures + 1 >= 5 then now() + interval '15 minutes' end
         where a.eid = r_auth.o_eid and a.user_id = p_user
        returning a.failures into v_ufailures;
        if v_failures >= 5 then
            insert into wallet.alerts (kind, subject, detail)
            values ('pin_locked', p_till::text,
                    jsonb_build_object('scope', 'till', 'till_id', p_till, 'user_id', p_user, 'eid', r_auth.o_eid));
        end if;
        if v_ufailures >= 5 then
            insert into wallet.alerts (kind, subject, detail)
            values ('pin_locked', p_user::text,
                    jsonb_build_object('scope', 'user', 'till_id', p_till, 'user_id', p_user, 'eid', r_auth.o_eid));
        end if;
        if v_failures >= 5 or v_ufailures >= 5 then
            return wallet_private.err('PIN_LOCKED');
        end if;
        return wallet_private.err('PIN_INVALID');
    end if;
    update wallet_private.pin_attempts a set failures = 0, locked_until = null where a.till_id = p_till;
    update wallet_private.pin_user_attempts a set failures = 0, locked_until = null
     where a.eid = r_auth.o_eid and a.user_id = p_user;

    -- Lock order: event (share), payment, then (in restore_lots) wallet (share) and lots.
    select e.status, e.ends_at into r_event from wallet.events e where e.eid = r_auth.o_eid for share;
    select p.id, p.eid, p.wallet_id, p.amount, p.status, p.organizer_id, p.till_id into r_pay
      from wallet.payments p where p.id = p_payment for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    -- Only the payee's own tills may refund: same event and same organizer as this till.
    if r_pay.eid <> r_auth.o_eid or r_pay.organizer_id <> r_auth.o_organizer then
        return wallet_private.err('REVERSAL_NOT_ALLOWED');
    end if;
    if r_pay.status = 'reversed' then
        return wallet_private.err('ALREADY_REVERSED');
    end if;
    if r_event.status <> 'open' or now() >= r_event.ends_at + wallet_private.grace() then
        return wallet_private.err('REVERSAL_NOT_ALLOWED');
    end if;

    -- Back into exactly the lots the payment drew from (even an expired one; the next expire_lots
    -- forfeits it). A payment that drew from no lot (made on a per-event purse before the universal
    -- migration) cannot be reversed here.
    v_rid := gen_random_uuid();
    v_balance := wallet_private.restore_lots('payment', r_pay.id, v_rid);
    if v_balance is null then
        return wallet_private.err('REVERSAL_NOT_ALLOWED');
    end if;

    update wallet.payments p set status = 'reversed' where p.id = r_pay.id;
    insert into wallet.reversals (id, payment_id, supervisor_user, reason)
    values (v_rid, r_pay.id, v_sup, left(p_reason, 500));
    perform wallet_private.ledger_post('reversal', v_rid, r_pay.eid,
                                       'organizer_payable', r_pay.organizer_id::text,
                                       'purse', wallet_private.universal_purse_account(r_pay.wallet_id),
                                       r_pay.amount);
    insert into wallet.alerts (kind, subject, detail)
    values ('payment_reversed', r_pay.id::text,
            jsonb_build_object('payment_id', r_pay.id, 'reversal_id', v_rid, 'amount', r_pay.amount,
                               'till_id', p_till, 'payment_till_id', r_pay.till_id, 'staff_user', p_user,
                               'supervisor_user', v_sup, 'reason', left(p_reason, 500)));

    return jsonb_build_object('ok', true, 'payment_id', r_pay.id, 'status', 'reversed', 'balance', v_balance);
end;
$$;

-- ===========================================================================
-- Organizer / admin functions
-- ===========================================================================

-- Closes the event for till payments only. Balances are universal and are not touched. purses_closed /
-- forfeited_total are kept in the response for existing clients and report the event's legacy
-- (pre-universal) per-event purses, which no longer change.
create or replace function wallet_private.close_event(p_user uuid, p_eid int, p_force boolean default false)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r_event     record;
    v_admin     boolean;
    v_was_open  boolean;
    v_closed    bigint;
    v_forfeited bigint;
begin
    if p_user is null or p_eid is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select e.eid, e.status, e.ends_at into r_event from wallet.events e where e.eid = p_eid for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    v_admin := wallet_private.is_admin(p_user);
    if not (v_admin or exists (select 1 from wallet.staff s
                                where s.user_id = p_user and s.eid = p_eid and s.role = 'organizer'
                                  and s.organizer_id is not null)) then
        return wallet_private.err('FORBIDDEN');
    end if;
    v_was_open := r_event.status = 'open';
    if v_was_open and now() < r_event.ends_at + wallet_private.grace()
       and not (v_admin and coalesce(p_force, false)) then
        return wallet_private.err('BAD_REQUEST'); -- too early; only an admin may force
    end if;

    if v_was_open then
        update wallet.events e set status = 'closed', closed_at = now() where e.eid = p_eid;
    end if;

    select count(*) filter (where p.status = 'closed' and not p.migrated_to_lots),
           coalesce(sum(p.forfeited), 0)::bigint
      into v_closed, v_forfeited
      from wallet.purses p where p.eid = p_eid;

    if v_was_open then
        insert into wallet.alerts (kind, subject, detail)
        values ('event_closed', p_eid::text,
                jsonb_build_object('eid', p_eid, 'actor', p_user, 'forced', v_admin and coalesce(p_force, false)));
    end if;

    return jsonb_build_object('ok', true, 'purses_closed', v_closed, 'forfeited_total', v_forfeited,
                              'already_closed', not v_was_open);
end;
$$;

-- forfeited_total is the event's legacy (pre-universal) purse forfeits only; lot expiries are not per
-- event. Kept in the response so existing clients still parse it.
create or replace function wallet_private.settlement(p_user uuid, p_eid int)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r_event     record;
    v_admin     boolean;
    v_only_org  uuid;
    v_bps       int;
    v_orgs      jsonb;
    v_totals    jsonb;
    v_forfeited bigint;
begin
    if p_user is null or p_eid is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select e.eid, e.platform_fee_bps into r_event from wallet.events e where e.eid = p_eid;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    v_admin := wallet_private.is_admin(p_user);
    if not v_admin then
        select s.organizer_id into v_only_org
          from wallet.staff s where s.user_id = p_user and s.eid = p_eid and s.role = 'organizer';
        -- A non-admin always sees exactly one organizer; a NULL organizer_id must never mean "all".
        if not found or v_only_org is null then
            return wallet_private.err('FORBIDDEN');
        end if;
    end if;
    v_bps := coalesce(r_event.platform_fee_bps, wallet_private.cfg_int('platform_fee_bps')::int);

    with pay as (
        select p.organizer_id,
               sum(p.amount)::bigint as gross,
               coalesce(sum(p.amount) filter (where p.status = 'reversed'), 0)::bigint as reversed,
               count(*) filter (where p.status = 'posted') as n_posted
          from wallet.payments p
         where p.eid = p_eid
         group by p.organizer_id
    ), orgs as (
        select o.id, o.name
          from wallet.organizers o
         where (o.id in (select v.organizer_id from wallet.vendors v where v.eid = p_eid)
                or o.id in (select pay.organizer_id from pay))
           and (v_only_org is null or o.id = v_only_org)
    ), org_rows as (
        select o.id, o.name,
               coalesce(pay.gross, 0) as gross,
               coalesce(pay.reversed, 0) as reversed,
               coalesce(pay.gross, 0) - coalesce(pay.reversed, 0) as net,
               coalesce(pay.n_posted, 0) as n_posted
          from orgs o
          left join pay on pay.organizer_id = o.id
    ), calc as (
        select r.*, (r.net * v_bps) / 10000 as fee from org_rows r
    )
    select coalesce(jsonb_agg(jsonb_build_object(
               'organizer_id', c.id, 'name', c.name, 'gross', c.gross, 'reversed', c.reversed,
               'net_collected', c.net, 'fee', c.fee, 'payable', c.net - c.fee, 'payments', c.n_posted)
             order by c.name, c.id), '[]'::jsonb),
           jsonb_build_object(
               'gross', coalesce(sum(c.gross), 0)::bigint,
               'reversed', coalesce(sum(c.reversed), 0)::bigint,
               'net_collected', coalesce(sum(c.net), 0)::bigint,
               'fee', coalesce(sum(c.fee), 0)::bigint,
               'payable', coalesce(sum(c.net - c.fee), 0)::bigint,
               'payments', coalesce(sum(c.n_posted), 0)::bigint)
      into v_orgs, v_totals
      from calc c;

    select coalesce(sum(p.forfeited), 0)::bigint into v_forfeited from wallet.purses p where p.eid = p_eid;

    return jsonb_build_object('ok', true, 'eid', p_eid, 'fee_bps', v_bps, 'organizers', v_orgs,
                              'totals', v_totals, 'forfeited_total', v_forfeited);
end;
$$;

-- ===========================================================================
-- Drift: universal purses only ('<wallet_id>': open lots vs ledger). Must stay empty.
-- ===========================================================================

create or replace view wallet_private.balance_drift as
select coalesce(w.id::text, l.account_id) as account_id,
       w.id as wallet_id,
       null::int as eid,
       coalesce(w.lot_balance, 0)::bigint as balance,
       coalesce(l.ledger_balance, 0) as ledger_balance
  from (
        select x.id, coalesce(sum(lt.remaining) filter (where lt.status = 'open'), 0)::bigint as lot_balance
          from wallet.wallets x
          left join wallet.lots lt on lt.wallet_id = x.id
         group by x.id
       ) w
  full join (
        select e.account_id, sum(e.amount)::bigint as ledger_balance
          from wallet.ledger_entries e
         where e.account_type = 'purse' and position(':' in e.account_id) = 0
         group by e.account_id
       ) l
    on l.account_id = w.id::text
 where coalesce(w.lot_balance, 0) <> coalesce(l.ledger_balance, 0);

-- ===========================================================================
-- public wrappers (service_role only)
-- ===========================================================================

create function public.wallet_svc_create_topup(
    p_user uuid, p_amount bigint, p_gateway text, p_gateway_order_id text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.create_topup(p_user, p_amount, p_gateway, p_gateway_order_id); $$;

create function public.wallet_svc_expire_lots(p_wallet uuid default null)
returns int language sql security definer set search_path = ''
as $$ select wallet_private.expire_lots(p_wallet); $$;

-- ===========================================================================
-- Privileges
-- ===========================================================================

revoke all on function wallet_private.universal_purse_account(uuid)            from public, anon, authenticated, service_role;
revoke all on function wallet_private.lot_balance(uuid)                        from public, anon, authenticated, service_role;
revoke all on function wallet_private.expire_lots(uuid)                        from public, anon, authenticated, service_role;
revoke all on function wallet_private.consume_lots(uuid, bigint, text, uuid)   from public, anon, authenticated, service_role;
revoke all on function wallet_private.restore_lots(text, uuid, uuid)           from public, anon, authenticated, service_role;
revoke all on function wallet_private.create_topup(uuid, bigint, text, text)   from public, anon, authenticated, service_role;
grant execute on function wallet_private.universal_purse_account(uuid)          to service_role;
grant execute on function wallet_private.lot_balance(uuid)                      to service_role;
grant execute on function wallet_private.expire_lots(uuid)                      to service_role;
grant execute on function wallet_private.consume_lots(uuid, bigint, text, uuid) to service_role;
grant execute on function wallet_private.restore_lots(text, uuid, uuid)         to service_role;
grant execute on function wallet_private.create_topup(uuid, bigint, text, text) to service_role;

revoke all on function public.wallet_svc_create_topup(uuid, bigint, text, text) from public, anon, authenticated;
revoke all on function public.wallet_svc_expire_lots(uuid)                      from public, anon, authenticated;
grant execute on function public.wallet_svc_create_topup(uuid, bigint, text, text) to service_role;
grant execute on function public.wallet_svc_expire_lots(uuid)                      to service_role;
