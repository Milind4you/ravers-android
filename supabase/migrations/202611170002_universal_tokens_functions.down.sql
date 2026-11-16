-- Reverses 202611170002_universal_tokens_functions.sql: drops the new wrappers and lot functions, puts
-- back the 202611050002 definitions of every replaced function (create or replace keeps their grants),
-- and restores the 202611170001 balance_drift view (universal + legacy per-event branches).
-- Lots, lot_spends and any null-eid top-ups stay as they are; 202611170001's down decides whether they
-- can go back to per-event purses.

drop function if exists public.wallet_svc_expire_lots(uuid);
drop function if exists public.wallet_svc_create_topup(uuid, bigint, text, text);

create or replace function wallet_private.get_wallet(p_user uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r_wallet  record;
    v_purses  jsonb;
    v_history jsonb;
begin
    if p_user is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select w.id, w.status into r_wallet from wallet.wallets w where w.user_id = p_user;
    if not found then
        return jsonb_build_object('ok', true, 'wallet_id', null, 'status', 'active',
                                  'purses', '[]'::jsonb, 'history', '[]'::jsonb,
                                  'server_time_ms', wallet_private.now_ms());
    end if;

    select coalesce(jsonb_agg(jsonb_build_object(
               'eid', e.eid, 'event_ref', e.event_ref, 'name', e.name, 'ends_at', e.ends_at,
               'balance', p.balance, 'status', p.status, 'forfeited', p.forfeited)
             order by e.ends_at desc, e.eid desc), '[]'::jsonb)
      into v_purses
      from wallet.purses p
      join wallet.events e on e.eid = p.eid
     where p.wallet_id = r_wallet.id;

    -- Payment rows also carry (kid, ctr) so clients can match pending local payments (CONTRACT
    -- section 6). Other row types have null kid/ctr, which jsonb_strip_nulls leaves out.
    with h as (
        select 'topup'::text as h_type, t.id as h_id, t.eid as h_eid, t.amount as h_amount,
               t.credited_at as h_at, null::text as h_vendor, null::bigint as h_kid, null::bigint as h_ctr
          from wallet.topups t
         where t.wallet_id = r_wallet.id and t.status = 'credited'
        union all
        select 'payment', p.id, p.eid, p.amount, p.accepted_at, v.name, p.kid, p.ctr
          from wallet.payments p
          join wallet.vendors v on v.id = p.vendor_id
         where p.wallet_id = r_wallet.id
        union all
        select 'reversal', r.id, p.eid, p.amount, r.created_at, v.name, null, null
          from wallet.reversals r
          join wallet.payments p on p.id = r.payment_id
          join wallet.vendors v on v.id = p.vendor_id
         where p.wallet_id = r_wallet.id
        union all
        select 'forfeit', x.id, x.eid, -le.amount, x.created_at, null, null, null
          from wallet.ledger_txns x
          join wallet.ledger_entries le on le.txn_id = x.id and le.account_type = 'purse'
         where x.kind = 'forfeit' and x.ref_id = r_wallet.id
    ), latest as (
        select * from h order by h.h_at desc, h.h_id desc limit 50
    )
    select coalesce(jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
               'type', l.h_type, 'id', l.h_id, 'eid', l.h_eid, 'amount', l.h_amount,
               'at', l.h_at, 'vendor_name', l.h_vendor, 'kid', l.h_kid, 'ctr', l.h_ctr))
             order by l.h_at desc, l.h_id desc), '[]'::jsonb)
      into v_history
      from latest l;

    return jsonb_build_object('ok', true, 'wallet_id', r_wallet.id, 'status', r_wallet.status,
                              'purses', v_purses, 'history', v_history,
                              'server_time_ms', wallet_private.now_ms());
end;
$$;

create or replace function wallet_private.create_topup(
    p_user uuid, p_eid int, p_amount bigint, p_gateway text, p_gateway_order_id text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r_event   record;
    v_wid     uuid;
    v_wstatus text;
    v_id      uuid;
    r_existing record;
    v_code    text;
begin
    if p_user is null or p_eid is null or p_amount is null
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
    select e.status, e.ends_at into r_event from wallet.events e where e.eid = p_eid;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if r_event.status <> 'open' or now() >= r_event.ends_at then
        return wallet_private.err('EVENT_CLOSED');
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
        values (v_wid, p_eid, p_amount, p_gateway, p_gateway_order_id)
        on conflict (gateway_order_id) do nothing
        returning id into v_id;

        if v_id is null then
            -- Same order id replayed: idempotent only if it is the same request.
            select t.id, t.wallet_id, t.eid, t.amount into r_existing
              from wallet.topups t where t.gateway_order_id = p_gateway_order_id;
            if not (r_existing.wallet_id = v_wid and r_existing.eid = p_eid and r_existing.amount = p_amount) then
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

create or replace function wallet_private.credit_topup(p_gateway_order_id text, p_gateway_payment_id text, p_amount bigint)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r_topup   record;
    r_event   record;
    v_balance bigint;
    v_account text;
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
        select p.balance into v_balance from wallet.purses p
         where p.wallet_id = r_topup.wallet_id and p.eid = r_topup.eid;
        return jsonb_build_object('ok', true, 'topup_id', r_topup.id, 'status', 'already_credited',
                                  'balance', coalesce(v_balance, 0));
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
         where t.id = r_topup.id;
    exception
        when unique_violation then
            insert into wallet.alerts (kind, subject, detail)
            values ('topup_payment_reused', r_topup.id::text,
                    jsonb_build_object('topup_id', r_topup.id, 'gateway_order_id', p_gateway_order_id,
                                       'gateway_payment_id', p_gateway_payment_id, 'amount', p_amount));
            return wallet_private.err('TOPUP_INVALID');
    end;

    -- Serialise with close_event.
    select e.status into r_event from wallet.events e where e.eid = r_topup.eid for share;
    v_account := wallet_private.purse_account(r_topup.wallet_id, r_topup.eid);

    insert into wallet.purses as p (wallet_id, eid, balance)
    values (r_topup.wallet_id, r_topup.eid, r_topup.amount)
    on conflict (wallet_id, eid) do update set balance = p.balance + excluded.balance
    returning p.balance into v_balance;

    perform wallet_private.ledger_post('topup', r_topup.id, r_topup.eid,
                                       'gateway_clearing', 'ravers', 'purse', v_account, r_topup.amount);

    if r_event.status = 'closed' then
        -- Money received after the event closed: it is forfeited straight away.
        update wallet.purses p
           set balance = 0, forfeited = p.forfeited + r_topup.amount, status = 'closed'
         where p.wallet_id = r_topup.wallet_id and p.eid = r_topup.eid;
        perform wallet_private.ledger_post('forfeit', r_topup.wallet_id, r_topup.eid,
                                           'purse', v_account, 'forfeited_revenue', 'ravers', r_topup.amount);
        insert into wallet.alerts (kind, subject, detail)
        values ('topup_after_close', r_topup.id::text,
                jsonb_build_object('topup_id', r_topup.id, 'eid', r_topup.eid, 'amount', r_topup.amount));
        v_balance := 0;
    end if;

    return jsonb_build_object('ok', true, 'topup_id', r_topup.id, 'status', 'credited', 'balance', v_balance);
end;
$$;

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

    -- 2. Till active and user is staff for the till's eid; QR event must be the till's event.
    select * into r_auth from wallet_private.till_auth(p_till, p_user);
    if r_auth.o_code is not null then
        return wallet_private.redeem_decline(p_till, r_auth.o_code);
    end if;
    if p_eid <> r_auth.o_eid then
        return wallet_private.redeem_decline(p_till, 'WRONG_EVENT');
    end if;

    -- 3. Event open and not past ends_at + grace. FOR SHARE serialises with close_event.
    select e.status, e.ends_at into r_event from wallet.events e where e.eid = r_auth.o_eid for share;
    if r_event.status <> 'open' or now() >= r_event.ends_at + wallet_private.grace() then
        return wallet_private.redeem_decline(p_till, 'EVENT_CLOSED');
    end if;

    -- 4. Wallet active (FOR SHARE serialises with freeze), key active and belongs to the wid.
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
        -- 8. Debit only if the balance covers it.
        update wallet.purses p
           set balance = p.balance - p_amount
         where p.wallet_id = p_wid and p.eid = p_eid and p.status = 'open' and p.balance >= p_amount
        returning p.balance into v_balance;
        if not found then
            v_code := 'INSUFFICIENT_BALANCE';
        else
            -- 9. Insert; a concurrent winner on (kid,ctr) or (till_id,order_id) makes this a no-op.
            insert into wallet.payments (kid, ctr, wallet_id, eid, vendor_id, organizer_id, till_id, staff_user,
                                         order_id, amount, mode, signed_ts, balance_after)
            values (p_kid, p_ctr, p_wid, p_eid, r_auth.o_vendor, r_auth.o_organizer, p_till, p_user,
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

            -- 10. Ledger: purse -amt / organizer_payable +amt.
            perform wallet_private.ledger_post('payment', v_pid, p_eid,
                                               'purse', wallet_private.purse_account(p_wid, p_eid),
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

    -- Lock order: event (share), payment, purse.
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

    update wallet.purses pu
       set balance = pu.balance + r_pay.amount
     where pu.wallet_id = r_pay.wallet_id and pu.eid = r_pay.eid and pu.status = 'open'
    returning pu.balance into v_balance;
    if not found then
        return wallet_private.err('REVERSAL_NOT_ALLOWED');
    end if;

    update wallet.payments p set status = 'reversed' where p.id = r_pay.id;
    insert into wallet.reversals (payment_id, supervisor_user, reason)
    values (r_pay.id, v_sup, left(p_reason, 500))
    returning id into v_rid;
    perform wallet_private.ledger_post('reversal', v_rid, r_pay.eid,
                                       'organizer_payable', r_pay.organizer_id::text,
                                       'purse', wallet_private.purse_account(r_pay.wallet_id, r_pay.eid),
                                       r_pay.amount);
    insert into wallet.alerts (kind, subject, detail)
    values ('payment_reversed', r_pay.id::text,
            jsonb_build_object('payment_id', r_pay.id, 'reversal_id', v_rid, 'amount', r_pay.amount,
                               'till_id', p_till, 'payment_till_id', r_pay.till_id, 'staff_user', p_user,
                               'supervisor_user', v_sup, 'reason', left(p_reason, 500)));

    return jsonb_build_object('ok', true, 'payment_id', r_pay.id, 'status', 'reversed', 'balance', v_balance);
end;
$$;

create or replace function wallet_private.close_event(p_user uuid, p_eid int, p_force boolean default false)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r_event     record;
    v_admin     boolean;
    r_purse     record;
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

    for r_purse in
        select p.wallet_id, p.balance
          from wallet.purses p
         where p.eid = p_eid and p.status = 'open'
         order by p.wallet_id
           for update
    loop
        if r_purse.balance > 0 then
            perform wallet_private.ledger_post('forfeit', r_purse.wallet_id, p_eid,
                                               'purse', wallet_private.purse_account(r_purse.wallet_id, p_eid),
                                               'forfeited_revenue', 'ravers', r_purse.balance);
        end if;
        update wallet.purses p
           set forfeited = p.forfeited + p.balance, balance = 0, status = 'closed'
         where p.wallet_id = r_purse.wallet_id and p.eid = p_eid;
    end loop;

    if v_was_open then
        update wallet.events e set status = 'closed', closed_at = now() where e.eid = p_eid;
    end if;

    select count(*), coalesce(sum(p.forfeited), 0)::bigint into v_closed, v_forfeited
      from wallet.purses p where p.eid = p_eid and p.status = 'closed';

    if v_was_open then
        insert into wallet.alerts (kind, subject, detail)
        values ('event_closed', p_eid::text,
                jsonb_build_object('eid', p_eid, 'actor', p_user, 'forced', v_admin and coalesce(p_force, false),
                                   'purses_closed', v_closed, 'forfeited_total', v_forfeited));
    end if;

    -- Cumulative figures, so a repeated call returns the same answer.
    return jsonb_build_object('ok', true, 'purses_closed', v_closed, 'forfeited_total', v_forfeited,
                              'already_closed', not v_was_open);
end;
$$;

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

drop function if exists wallet_private.create_topup(uuid, bigint, text, text);
drop function if exists wallet_private.restore_lots(text, uuid, uuid);
drop function if exists wallet_private.consume_lots(uuid, bigint, text, uuid);
drop function if exists wallet_private.expire_lots(uuid);
drop function if exists wallet_private.lot_balance(uuid);
drop function if exists wallet_private.universal_purse_account(uuid);

-- The 202611170001 view.
create or replace view wallet_private.balance_drift as
select coalesce(p.wallet_id::text || ':' || p.eid::text, l.account_id) as account_id,
       p.wallet_id,
       p.eid,
       p.balance,
       coalesce(l.ledger_balance, 0) as ledger_balance
  from wallet.purses p
  full join (
        select e.account_id, sum(e.amount)::bigint as ledger_balance
          from wallet.ledger_entries e
         where e.account_type = 'purse' and position(':' in e.account_id) > 0
         group by e.account_id
       ) l
    on l.account_id = p.wallet_id::text || ':' || p.eid::text
 where coalesce(p.balance, 0) <> coalesce(l.ledger_balance, 0)
union all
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
