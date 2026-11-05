-- Wallet phase 1: functions (docs/wallet/CONTRACT.md section 2).
-- Implementation lives in wallet_private.* (SECURITY DEFINER, search_path = '', fully qualified names).
-- public.wallet_svc_<name> wrappers are service_role-only. public.get_wallet_flags() is for authenticated.
-- Every function returns jsonb. Business declines return {"ok":false,"code":...} and leave no partial writes.
-- Reverse with 202611050002_wallet_functions.down.sql.

-- ===========================================================================
-- Internal helpers
-- ===========================================================================

create function wallet_private.cfg(p_key text)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select c.value from wallet.app_config c where c.key = p_key;
$$;

create function wallet_private.cfg_int(p_key text)
returns bigint
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_value jsonb;
begin
    select c.value into v_value from wallet.app_config c where c.key = p_key;
    if v_value is null or jsonb_typeof(v_value) <> 'number' then
        raise exception 'wallet.app_config % is missing or not a number', p_key;
    end if;
    return (v_value #>> '{}')::bigint;
end;
$$;

create function wallet_private.now_ms()
returns bigint
language sql
volatile
security definer
set search_path = ''
as $$
    select floor(extract(epoch from clock_timestamp()) * 1000)::bigint;
$$;

create function wallet_private.err(p_code text)
returns jsonb
language sql
immutable
security definer
set search_path = ''
as $$
    select jsonb_build_object('ok', false, 'code', p_code);
$$;

-- encode(...,'base64') wraps at 76 chars; strip the newlines.
create function wallet_private.b64(p_bytes bytea)
returns text
language sql
immutable
security definer
set search_path = ''
as $$
    select translate(encode(p_bytes, 'base64'), E'\n\r', '');
$$;

create function wallet_private.purse_account(p_wallet uuid, p_eid int)
returns text
language sql
immutable
security definer
set search_path = ''
as $$
    select p_wallet::text || ':' || p_eid::text;
$$;

create function wallet_private.grace()
returns interval
language sql
stable
security definer
set search_path = ''
as $$
    select make_interval(mins => wallet_private.cfg_int('close_grace_minutes')::int);
$$;

create function wallet_private.is_admin(p_user uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select p_user is not null and exists (select 1 from wallet.admins a where a.user_id = p_user);
$$;

-- 65-byte uncompressed SEC1 point (0x04 || X || Y). Curve membership is checked by the edge layer.
create function wallet_private.is_valid_pubkey(p_key bytea)
returns boolean
language sql
immutable
security definer
set search_path = ''
as $$
    select p_key is not null and octet_length(p_key) = 65 and get_byte(p_key, 0) = 4;
$$;

-- Returns the user's wallet id, creating the wallet if missing. Caller must have checked the user exists.
create function wallet_private.ensure_wallet(p_user uuid)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_wid uuid;
begin
    insert into wallet.wallets (user_id) values (p_user)
    on conflict (user_id) do nothing;
    select w.id into strict v_wid from wallet.wallets w where w.user_id = p_user;
    return v_wid;
end;
$$;

-- Posts a two-legged balanced txn: p_from_* gets -p_amount, p_to_* gets +p_amount.
create function wallet_private.ledger_post(
    p_kind text, p_ref uuid, p_eid int,
    p_from_type text, p_from_id text,
    p_to_type text, p_to_id text,
    p_amount bigint)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_txn uuid;
begin
    if p_amount is null or p_amount <= 0 then
        raise exception 'ledger_post: amount must be > 0 (got %)', p_amount;
    end if;
    insert into wallet.ledger_txns (kind, ref_id, eid) values (p_kind, p_ref, p_eid)
    returning id into v_txn;
    insert into wallet.ledger_entries (txn_id, account_type, account_id, amount) values
        (v_txn, p_from_type, p_from_id, -p_amount),
        (v_txn, p_to_type,   p_to_id,    p_amount);
    return v_txn;
end;
$$;

-- Till authorisation: till active, vendor active, user is staff for the till's eid
-- (role 'staff' with a vendor_id must match the till's vendor). o_code is null when authorised.
create function wallet_private.till_auth(
    p_till uuid, p_user uuid,
    out o_code text, out o_eid int, out o_vendor uuid, out o_organizer uuid,
    out o_role text, out o_public_key bytea, out o_vendor_name text)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r_till record;
begin
    select t.eid as t_eid, t.vendor_id as t_vendor, t.status as t_status, t.public_key as t_key,
           v.organizer_id as v_org, v.status as v_status, v.name as v_name
      into r_till
      from wallet.tills t
      join wallet.vendors v on v.id = t.vendor_id
     where t.id = p_till;
    if not found or r_till.t_status <> 'active' or r_till.v_status <> 'active' then
        o_code := 'TILL_NOT_AUTHORISED';
        return;
    end if;
    o_eid := r_till.t_eid;
    o_vendor := r_till.t_vendor;
    o_organizer := r_till.v_org;
    o_public_key := r_till.t_key;
    o_vendor_name := r_till.v_name;
    select s.role into o_role
      from wallet.staff s
     where s.user_id = p_user
       and s.eid = r_till.t_eid
       and (s.role <> 'staff' or s.vendor_id is null or s.vendor_id = r_till.t_vendor);
    if not found then
        o_role := null;
        o_code := 'TILL_NOT_AUTHORISED';
    end if;
end;
$$;

-- Records a redeem decline (decline_log + deduplicated burst alert) and returns the decline body.
create function wallet_private.redeem_decline(p_till uuid, p_code text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_minute timestamptz := date_trunc('minute', now());
    v_count  bigint;
begin
    if p_till is not null then
        -- Serialise a till's decline accounting until commit: without it, concurrent declines (e.g. a
        -- burst of forged codes via log_decline) each count only their own uncommitted row plus the
        -- committed ones, so none may see > 10 and the burst alert is missed (or written twice).
        perform pg_advisory_xact_lock(1381388852 /* till declines */, hashtext(p_till::text));
        insert into wallet_private.decline_log (till_id, code) values (p_till, p_code);
        select count(*) into v_count
          from wallet_private.decline_log d
         where d.till_id = p_till and d.at >= v_minute;
        if v_count > 10 and not exists (
               select 1 from wallet.alerts a
                where a.kind = 'till_decline_burst'
                  and a.subject = p_till::text
                  and a.created_at >= v_minute) then
            insert into wallet.alerts (kind, subject, detail)
            values ('till_decline_burst', p_till::text,
                    jsonb_build_object('till_id', p_till, 'minute', v_minute, 'declines', v_count, 'last_code', p_code));
        end if;
    end if;
    return jsonb_build_object('ok', false, 'status', 'DECLINED', 'code', p_code);
end;
$$;

-- ===========================================================================
-- Wallet (payer) functions
-- ===========================================================================

create function wallet_private.register_key(p_user uuid, p_public_key bytea, p_platform text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_wid     uuid;
    v_wstatus text;
    v_kid     bigint;
    r_key     record;
    v_code    text;
    v_result  jsonb;
begin
    if p_user is null or not wallet_private.is_valid_pubkey(p_public_key)
       or p_platform is null or p_platform not in ('android', 'ios') then
        return wallet_private.err('BAD_REQUEST');
    end if;
    if not exists (select 1 from auth.users u where u.id = p_user) then
        return wallet_private.err('UNAUTHENTICATED');
    end if;
    -- Cheap pre-check: a key owned by another user is refused before any write.
    if exists (select 1 from wallet.device_keys k join wallet.wallets w on w.id = k.wallet_id
                where k.public_key = p_public_key and w.user_id <> p_user) then
        return wallet_private.err('FORBIDDEN');
    end if;

    -- Subtransaction: a decline (incl. a lost race on the key) rolls back the wallet ensure_wallet created.
    begin
        v_wid := wallet_private.ensure_wallet(p_user);
        -- Serialise key registration per wallet.
        select w.status into v_wstatus from wallet.wallets w where w.id = v_wid for update;
        if v_wstatus <> 'active' then
            v_code := 'WALLET_FROZEN';
            raise exception using errcode = 'RVR01', message = 'register_key decline';
        end if;

        insert into wallet.device_keys (wallet_id, public_key, platform)
        values (v_wid, p_public_key, p_platform)
        on conflict (public_key) do nothing
        returning kid into v_kid;

        if v_kid is null then
            select k.kid, k.wallet_id, k.status into r_key
              from wallet.device_keys k where k.public_key = p_public_key;
            -- Another user's key, or a revoked key (never reactivated; the client must generate a new key).
            if r_key.wallet_id <> v_wid or r_key.status <> 'active' then
                v_code := 'FORBIDDEN';
                raise exception using errcode = 'RVR01', message = 'register_key decline';
            end if;
            v_result := jsonb_build_object('ok', true, 'kid', r_key.kid, 'wallet_id', v_wid);
        else
            -- Keep at most 5 active keys: revoke the oldest beyond that.
            update wallet.device_keys k
               set status = 'revoked'
             where k.kid in (
                    select k2.kid from wallet.device_keys k2
                     where k2.wallet_id = v_wid and k2.status = 'active'
                     order by k2.kid desc
                    offset 5);
            v_result := jsonb_build_object('ok', true, 'kid', v_kid, 'wallet_id', v_wid);
        end if;
    exception
        when sqlstate 'RVR01' then
            null; -- rolled back; v_code carries the decline
    end;

    if v_code is not null then
        return wallet_private.err(v_code);
    end if;
    return v_result;
end;
$$;

create function wallet_private.get_wallet(p_user uuid)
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

create function wallet_private.open_events()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select jsonb_build_object('ok', true, 'events', coalesce(jsonb_agg(jsonb_build_object(
               'eid', e.eid, 'event_ref', e.event_ref, 'name', e.name,
               'starts_at', e.starts_at, 'ends_at', e.ends_at)
             order by e.starts_at, e.eid), '[]'::jsonb))
      from wallet.events e
     where e.status = 'open' and now() < e.ends_at;
$$;

create function wallet_private.create_topup(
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

create function wallet_private.credit_topup(p_gateway_order_id text, p_gateway_payment_id text, p_amount bigint)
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

create function wallet_private.topup_owner(p_topup uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r record;
begin
    select w.user_id, t.gateway_order_id, t.amount, t.status into r
      from wallet.topups t
      join wallet.wallets w on w.id = t.wallet_id
     where t.id = p_topup;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    return jsonb_build_object('ok', true, 'user_id', r.user_id, 'gateway_order_id', r.gateway_order_id,
                              'amount', r.amount, 'status', r.status);
end;
$$;

-- ===========================================================================
-- Till functions
-- ===========================================================================

create function wallet_private.register_till(
    p_user uuid, p_eid int, p_vendor uuid, p_device_id text, p_public_key bytea)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r_staff    record;
    r_vendor   record;
    r_existing record;
    v_id       uuid;
    v_recent   bigint;
begin
    if p_user is null or p_eid is null or p_vendor is null
       or coalesce(p_device_id, '') = '' or length(p_device_id) > 128
       or not wallet_private.is_valid_pubkey(p_public_key) then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select s.role, s.vendor_id into r_staff
      from wallet.staff s where s.user_id = p_user and s.eid = p_eid;
    if not found then
        return wallet_private.err('TILL_NOT_AUTHORISED');
    end if;
    select v.eid, v.status into r_vendor from wallet.vendors v where v.id = p_vendor;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if r_vendor.eid <> p_eid then
        return wallet_private.err('WRONG_EVENT');
    end if;
    if r_vendor.status <> 'active' then
        return wallet_private.err('TILL_NOT_AUTHORISED');
    end if;
    if r_staff.role = 'staff' and r_staff.vendor_id is not null and r_staff.vendor_id <> p_vendor then
        return wallet_private.err('TILL_NOT_AUTHORISED');
    end if;

    -- Serialise registrations of one device_id, so the takeover check below and the write that
    -- follows it see the same row (no check-then-upsert race on a brand-new device_id).
    perform pg_advisory_xact_lock(1381388851 /* till device */, hashtext(p_device_id));

    select t.id, t.registered_by, v.organizer_id into r_existing
      from wallet.tills t
      join wallet.vendors v on v.id = t.vendor_id
     where t.device_id = p_device_id
       for update of t;

    if found then
        -- Takeover guard (CONTRACT section 6): device_id is not a secret, so an existing device may be
        -- re-registered only by the user who registered it, an admin, or an organizer of the till's
        -- CURRENT organizer. Anyone else would silently disable the till and could read its history.
        if r_existing.registered_by is distinct from p_user
           and not wallet_private.is_admin(p_user)
           and not exists (select 1 from wallet.staff s
                            where s.user_id = p_user and s.role = 'organizer'
                              and s.organizer_id = r_existing.organizer_id) then
            return wallet_private.err('TILL_NOT_AUTHORISED');
        end if;
        -- Re-registering updates eid/vendor/key. Status is kept: a disabled till stays disabled.
        update wallet.tills t
           set public_key = p_public_key,
               eid = p_eid,
               vendor_id = p_vendor,
               registered_by = p_user
         where t.id = r_existing.id;
        return jsonb_build_object('ok', true, 'till_id', r_existing.id);
    end if;

    -- Cap new devices per user per event per rolling hour (5 for role staff, 50 otherwise), so a
    -- cashier cannot mint throwaway tills. Re-registering an existing device_id is not counted.
    perform pg_advisory_xact_lock(1381388850 /* till registration */, hashtext(p_user::text || ':' || p_eid::text));
    select count(*) into v_recent
      from wallet.tills t
     where t.registered_by = p_user and t.eid = p_eid and t.created_at > now() - interval '1 hour';
    if v_recent >= (case when r_staff.role = 'staff' then 5 else 50 end) then
        if not exists (select 1 from wallet.alerts a
                        where a.kind = 'till_registration_limit' and a.subject = p_user::text
                          and a.created_at > now() - interval '1 hour') then
            insert into wallet.alerts (kind, subject, detail)
            values ('till_registration_limit', p_user::text,
                    jsonb_build_object('user_id', p_user, 'eid', p_eid, 'role', r_staff.role,
                                       'recent_tills', v_recent));
        end if;
        return wallet_private.err('RATE_LIMITED');
    end if;

    -- Plain insert: the device lock above means a conflict here is a bug, and it must raise rather
    -- than overwrite someone else's till.
    insert into wallet.tills (device_id, public_key, eid, vendor_id, registered_by)
    values (p_device_id, p_public_key, p_eid, p_vendor, p_user)
    returning id into v_id;

    return jsonb_build_object('ok', true, 'till_id', v_id);
end;
$$;

create function wallet_private.till_context(p_till uuid, p_user uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r_auth record;
begin
    if p_till is null or p_user is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select * into r_auth from wallet_private.till_auth(p_till, p_user);
    if r_auth.o_code is not null then
        -- Staff of some other event but not this till's event: WRONG_EVENT.
        if r_auth.o_eid is not null
           and exists (select 1 from wallet.staff s where s.user_id = p_user)
           and not exists (select 1 from wallet.staff s where s.user_id = p_user and s.eid = r_auth.o_eid) then
            return wallet_private.err('WRONG_EVENT');
        end if;
        return wallet_private.err(r_auth.o_code);
    end if;
    return jsonb_build_object('ok', true, 'till_id', p_till, 'eid', r_auth.o_eid,
                              'vendor_id', r_auth.o_vendor, 'organizer_id', r_auth.o_organizer,
                              'role', r_auth.o_role, 'public_key_b64', wallet_private.b64(r_auth.o_public_key));
end;
$$;

create function wallet_private.till_sync(p_till uuid, p_user uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r_auth  record;
    r_event record;
    v_menu  jsonb;
begin
    if p_till is null or p_user is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select * into r_auth from wallet_private.till_auth(p_till, p_user);
    if r_auth.o_code is not null then
        return wallet_private.err(r_auth.o_code);
    end if;
    select e.eid, e.name, e.ends_at, e.status into r_event from wallet.events e where e.eid = r_auth.o_eid;
    select coalesce(jsonb_agg(jsonb_build_object('id', m.id, 'name', m.name, 'price', m.price)
                              order by m.sort, m.name, m.id), '[]'::jsonb)
      into v_menu
      from wallet.menu_items m
     where m.vendor_id = r_auth.o_vendor and m.active;
    return jsonb_build_object(
        'ok', true,
        'till', jsonb_build_object('id', p_till, 'eid', r_auth.o_eid, 'vendor_id', r_auth.o_vendor,
                                   'vendor_name', r_auth.o_vendor_name, 'organizer_id', r_auth.o_organizer),
        'event', jsonb_build_object('eid', r_event.eid, 'name', r_event.name,
                                    'ends_at', r_event.ends_at, 'status', r_event.status),
        'menu', v_menu,
        'role', r_auth.o_role,
        'server_time_ms', wallet_private.now_ms());
end;
$$;

-- The edge layer has already checked format, signature, time window and order_total == amt.
create function wallet_private.redeem(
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

create function wallet_private.till_payments(p_till uuid, p_user uuid, p_limit int)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r_auth     record;
    v_limit    int := least(greatest(coalesce(p_limit, 20), 1), 100);
    v_show_wid boolean;
    v_rows     jsonb;
begin
    if p_till is null or p_user is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select * into r_auth from wallet_private.till_auth(p_till, p_user);
    if r_auth.o_code is not null then
        return wallet_private.err(r_auth.o_code);
    end if;
    v_show_wid := r_auth.o_role in ('supervisor', 'organizer');
    select coalesce(jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
               'payment_id', x.id, 'order_id', x.order_id, 'amount', x.amount,
               'accepted_at', x.accepted_at, 'status', x.status,
               'wallet_id', case when v_show_wid then x.wallet_id end))
             order by x.accepted_at desc, x.id desc), '[]'::jsonb)
      into v_rows
      from (select p.id, p.order_id, p.amount, p.accepted_at, p.status, p.wallet_id
              from wallet.payments p
             where p.till_id = p_till
             order by p.accepted_at desc, p.id desc
             limit v_limit) x;
    return jsonb_build_object('ok', true, 'payments', v_rows);
end;
$$;

create function wallet_private.reverse_payment(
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

-- ===========================================================================
-- Organizer / admin functions
-- ===========================================================================

create function wallet_private.freeze_wallet(p_user uuid, p_wallet uuid, p_reason text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_found   boolean;
    v_revoked int;
begin
    if p_user is null or p_wallet is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    if not (wallet_private.is_admin(p_user)
            or exists (select 1 from wallet.staff s
                        where s.user_id = p_user and s.role = 'organizer' and s.organizer_id is not null)) then
        return wallet_private.err('FORBIDDEN');
    end if;
    update wallet.wallets w
       set status = 'frozen', frozen_reason = left(p_reason, 500)
     where w.id = p_wallet;
    v_found := found;
    if not v_found then
        return wallet_private.err('NOT_FOUND');
    end if;
    update wallet.device_keys k set status = 'revoked' where k.wallet_id = p_wallet and k.status = 'active';
    get diagnostics v_revoked = row_count;
    insert into wallet.alerts (kind, subject, detail)
    values ('wallet_frozen', p_wallet::text,
            jsonb_build_object('wallet_id', p_wallet, 'actor', p_user, 'reason', left(p_reason, 500),
                               'keys_revoked', v_revoked));
    return jsonb_build_object('ok', true, 'status', 'frozen');
end;
$$;

create function wallet_private.unfreeze_wallet(p_user uuid, p_wallet uuid, p_reason text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
begin
    if p_user is null or p_wallet is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    if not (wallet_private.is_admin(p_user)
            or exists (select 1 from wallet.staff s
                        where s.user_id = p_user and s.role = 'organizer' and s.organizer_id is not null)) then
        return wallet_private.err('FORBIDDEN');
    end if;
    -- Keys stay revoked: the payer registers a fresh key.
    update wallet.wallets w set status = 'active', frozen_reason = null where w.id = p_wallet;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    insert into wallet.alerts (kind, subject, detail)
    values ('wallet_unfrozen', p_wallet::text,
            jsonb_build_object('wallet_id', p_wallet, 'actor', p_user, 'reason', left(p_reason, 500)));
    return jsonb_build_object('ok', true, 'status', 'active');
end;
$$;

create function wallet_private.close_event(p_user uuid, p_eid int, p_force boolean default false)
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

create function wallet_private.settlement(p_user uuid, p_eid int)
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

-- Non-negative integer app_config value of at most 6 digits (0..999999), or null when missing /
-- not a usable number. Used for values the edge layer has its own fallback for (the QR window), so a
-- bad row never breaks redeem. The bound is the edge's own (MAX_QR_WINDOW_S in till/handler.ts and
-- its 1-6 digit env values): every value returned here is one the edge accepts.
create function wallet_private.cfg_int_or_null(p_key text)
returns bigint
language sql
stable
security definer
set search_path = ''
as $$
    select case when jsonb_typeof(v) = 'number' and (v #>> '{}') ~ '^[0-9]{1,6}$' then (v #>> '{}')::bigint end
      from (select wallet_private.cfg(p_key) as v) c;
$$;

-- Key lookup for QR verification. Also returns the QR time window from wallet.app_config
-- (qr_max_age_s / qr_max_future_s; CONTRACT section 6), so app_config is the source of truth and
-- the edge env values are only a fallback. A missing/invalid config value is returned as null.
create function wallet_private.key_for_verify(p_kid bigint)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r record;
begin
    select k.public_key, k.wallet_id, k.status, w.status as wallet_status into r
      from wallet.device_keys k
      join wallet.wallets w on w.id = k.wallet_id
     where k.kid = p_kid;
    if not found then
        return wallet_private.err('WALLET_FROZEN');
    end if;
    return jsonb_build_object('ok', true, 'public_key_b64', wallet_private.b64(r.public_key),
                              'wallet_id', r.wallet_id, 'status', r.status, 'wallet_status', r.wallet_status,
                              'qr_max_age_s', wallet_private.cfg_int_or_null('qr_max_age_s'),
                              'qr_max_future_s', wallet_private.cfg_int_or_null('qr_max_future_s'));
end;
$$;

-- Read-only replay lookup for the edge layer (CONTRACT section 6, "Retries after commit"): before
-- the edge declines a signature-valid QR as EXPIRED or WALLET_FROZEN it asks whether this exact
-- signed QR (kid, ctr, amount) was already paid at this till for this order. Scoped to the
-- authorised till/user: an unknown/disabled till or a user who is not staff for it gets
-- {found:false}, never a payment.
--   {ok:true, found:false}
--   {ok:true, found:true, status:'APPROVED', payment_id, amount, balance, replay:true}
--   {ok:true, found:true, status:'REVERSED'}            (the edge declines ALREADY_REVERSED)
--   {ok:true, found:true, status:'CODE_USED'}           (same kid/ctr/till/order, another amount:
--                                                         not this QR, so never "Already paid")
create function wallet_private.find_replay(
    p_till uuid, p_user uuid, p_kid bigint, p_ctr bigint, p_order_id text, p_amount bigint)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r_auth record;
    r_pay  record;
begin
    if p_till is null or p_user is null or p_kid is null or p_ctr is null
       or p_order_id is null or p_order_id !~ '^[A-Za-z0-9_-]{1,64}$'
       or p_amount is null or p_amount < 1 then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select * into r_auth from wallet_private.till_auth(p_till, p_user);
    if r_auth.o_code is not null then
        return jsonb_build_object('ok', true, 'found', false);
    end if;
    select p.id, p.amount, p.balance_after, p.status into r_pay
      from wallet.payments p
     where p.kid = p_kid and p.ctr = p_ctr and p.till_id = p_till and p.order_id = p_order_id;
    if not found then
        return jsonb_build_object('ok', true, 'found', false);
    end if;
    if r_pay.amount <> p_amount then
        return jsonb_build_object('ok', true, 'found', true, 'status', 'CODE_USED');
    end if;
    if r_pay.status = 'reversed' then
        return jsonb_build_object('ok', true, 'found', true, 'status', 'REVERSED');
    end if;
    return jsonb_build_object('ok', true, 'found', true, 'status', 'APPROVED', 'payment_id', r_pay.id,
                              'amount', r_pay.amount, 'balance', r_pay.balance_after, 'replay', true);
end;
$$;

-- Records a decline the edge layer decided on its own (BAD_QR, BAD_SIGNATURE, EXPIRED,
-- AMOUNT_MISMATCH, edge WALLET_FROZEN, ...) in decline_log, so the per-till burst alert sees
-- them too (CONTRACT section 6). Only shared redeem decline codes, only for an existing till.
create function wallet_private.log_decline(p_till uuid, p_code text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
begin
    if p_till is null or p_code is null or p_code not in (
           'BAD_QR', 'BAD_SIGNATURE', 'EXPIRED', 'AMOUNT_MISMATCH', 'WALLET_FROZEN', 'WRONG_EVENT',
           'ALREADY_REVERSED', 'TILL_NOT_AUTHORISED', 'EVENT_CLOSED', 'INSUFFICIENT_BALANCE',
           'CODE_USED', 'ORDER_ALREADY_PAID', 'RATE_LIMITED') then
        return wallet_private.err('BAD_REQUEST');
    end if;
    if not exists (select 1 from wallet.tills t where t.id = p_till) then
        return wallet_private.err('NOT_FOUND');
    end if;
    perform wallet_private.redeem_decline(p_till, p_code);
    return jsonb_build_object('ok', true);
end;
$$;

create function wallet_private.flags_for(p_user uuid)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select jsonb_build_object(
        'wallet_enabled',
            coalesce(wallet_private.cfg('wallet_enabled') = 'true'::jsonb, false)
            or (p_user is not null
                and coalesce(wallet_private.cfg('wallet_beta_users') ? lower(p_user::text), false)),
        'staff',
            coalesce((select jsonb_agg(jsonb_build_object('eid', s.eid, 'event_ref', e.event_ref,
                                                          'event_name', e.name, 'event_status', e.status,
                                                          'role', s.role, 'vendor_id', s.vendor_id,
                                                          -- vendors this user may register a till for
                                                          'vendors', coalesce((
                                                              select jsonb_agg(jsonb_build_object('id', v.id, 'name', v.name)
                                                                               order by v.name, v.id)
                                                                from wallet.vendors v
                                                               where v.eid = s.eid and v.status = 'active'
                                                                 and (s.vendor_id is null or v.id = s.vendor_id)), '[]'::jsonb))
                                       order by s.eid)
                        from wallet.staff s
                        join wallet.events e on e.eid = s.eid
                       where s.user_id = p_user), '[]'::jsonb),
        'is_admin', wallet_private.is_admin(p_user));
$$;

-- ===========================================================================
-- public wrappers (service_role only) and get_wallet_flags (authenticated)
-- ===========================================================================

create function public.wallet_svc_register_key(p_user uuid, p_public_key bytea, p_platform text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.register_key(p_user, p_public_key, p_platform); $$;

create function public.wallet_svc_get_wallet(p_user uuid)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.get_wallet(p_user); $$;

create function public.wallet_svc_open_events()
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.open_events(); $$;

create function public.wallet_svc_create_topup(
    p_user uuid, p_eid int, p_amount bigint, p_gateway text, p_gateway_order_id text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.create_topup(p_user, p_eid, p_amount, p_gateway, p_gateway_order_id); $$;

create function public.wallet_svc_credit_topup(p_gateway_order_id text, p_gateway_payment_id text, p_amount bigint)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.credit_topup(p_gateway_order_id, p_gateway_payment_id, p_amount); $$;

create function public.wallet_svc_topup_owner(p_topup uuid)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.topup_owner(p_topup); $$;

create function public.wallet_svc_register_till(
    p_user uuid, p_eid int, p_vendor uuid, p_device_id text, p_public_key bytea)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.register_till(p_user, p_eid, p_vendor, p_device_id, p_public_key); $$;

create function public.wallet_svc_till_context(p_till uuid, p_user uuid)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.till_context(p_till, p_user); $$;

create function public.wallet_svc_till_sync(p_till uuid, p_user uuid)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.till_sync(p_till, p_user); $$;

create function public.wallet_svc_redeem(
    p_till uuid, p_user uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid int,
    p_amount bigint, p_order_id text, p_signed_ts bigint)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.redeem(p_till, p_user, p_kid, p_ctr, p_wid, p_eid, p_amount, p_order_id, p_signed_ts); $$;

create function public.wallet_svc_till_payments(p_till uuid, p_user uuid, p_limit int)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.till_payments(p_till, p_user, p_limit); $$;

create function public.wallet_svc_reverse_payment(
    p_till uuid, p_user uuid, p_payment uuid, p_pin text, p_reason text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.reverse_payment(p_till, p_user, p_payment, p_pin, p_reason); $$;

create function public.wallet_svc_freeze_wallet(p_user uuid, p_wallet uuid, p_reason text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.freeze_wallet(p_user, p_wallet, p_reason); $$;

create function public.wallet_svc_unfreeze_wallet(p_user uuid, p_wallet uuid, p_reason text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.unfreeze_wallet(p_user, p_wallet, p_reason); $$;

create function public.wallet_svc_close_event(p_user uuid, p_eid int, p_force boolean default false)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.close_event(p_user, p_eid, p_force); $$;

create function public.wallet_svc_settlement(p_user uuid, p_eid int)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.settlement(p_user, p_eid); $$;

create function public.wallet_svc_key_for_verify(p_kid bigint)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.key_for_verify(p_kid); $$;

create function public.wallet_svc_find_replay(
    p_till uuid, p_user uuid, p_kid bigint, p_ctr bigint, p_order_id text, p_amount bigint)
returns jsonb language sql stable security definer set search_path = ''
as $$ select wallet_private.find_replay(p_till, p_user, p_kid, p_ctr, p_order_id, p_amount); $$;

create function public.wallet_svc_log_decline(p_till uuid, p_code text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.log_decline(p_till, p_code); $$;

create function public.wallet_svc_flags_for(p_user uuid)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.flags_for(p_user); $$;

create function public.get_wallet_flags()
returns jsonb language sql stable security definer set search_path = ''
as $$ select wallet_private.flags_for(auth.uid()); $$;

-- ===========================================================================
-- Privileges
-- ===========================================================================

revoke all on all functions in schema wallet_private from public, anon, authenticated, service_role;
grant execute on all functions in schema wallet_private to service_role;
-- Trigger functions from the core migration are not callable by anyone.
revoke all on function wallet_private.ledger_append_only()    from service_role;
revoke all on function wallet_private.ledger_check_balanced() from service_role;

revoke all on function public.wallet_svc_register_key(uuid, bytea, text)                              from public, anon, authenticated;
revoke all on function public.wallet_svc_get_wallet(uuid)                                             from public, anon, authenticated;
revoke all on function public.wallet_svc_open_events()                                                from public, anon, authenticated;
revoke all on function public.wallet_svc_create_topup(uuid, int, bigint, text, text)                  from public, anon, authenticated;
revoke all on function public.wallet_svc_credit_topup(text, text, bigint)                             from public, anon, authenticated;
revoke all on function public.wallet_svc_topup_owner(uuid)                                            from public, anon, authenticated;
revoke all on function public.wallet_svc_register_till(uuid, int, uuid, text, bytea)                  from public, anon, authenticated;
revoke all on function public.wallet_svc_till_context(uuid, uuid)                                     from public, anon, authenticated;
revoke all on function public.wallet_svc_till_sync(uuid, uuid)                                        from public, anon, authenticated;
revoke all on function public.wallet_svc_redeem(uuid, uuid, bigint, bigint, uuid, int, bigint, text, bigint) from public, anon, authenticated;
revoke all on function public.wallet_svc_till_payments(uuid, uuid, int)                               from public, anon, authenticated;
revoke all on function public.wallet_svc_reverse_payment(uuid, uuid, uuid, text, text)                from public, anon, authenticated;
revoke all on function public.wallet_svc_freeze_wallet(uuid, uuid, text)                              from public, anon, authenticated;
revoke all on function public.wallet_svc_unfreeze_wallet(uuid, uuid, text)                            from public, anon, authenticated;
revoke all on function public.wallet_svc_close_event(uuid, int, boolean)                              from public, anon, authenticated;
revoke all on function public.wallet_svc_settlement(uuid, int)                                        from public, anon, authenticated;
revoke all on function public.wallet_svc_key_for_verify(bigint)                                       from public, anon, authenticated;
revoke all on function public.wallet_svc_flags_for(uuid)                                              from public, anon, authenticated;
revoke all on function public.wallet_svc_find_replay(uuid, uuid, bigint, bigint, text, bigint)                 from public, anon, authenticated;
revoke all on function public.wallet_svc_log_decline(uuid, text)                                       from public, anon, authenticated;

grant execute on function public.wallet_svc_register_key(uuid, bytea, text)                              to service_role;
grant execute on function public.wallet_svc_get_wallet(uuid)                                             to service_role;
grant execute on function public.wallet_svc_open_events()                                                to service_role;
grant execute on function public.wallet_svc_create_topup(uuid, int, bigint, text, text)                  to service_role;
grant execute on function public.wallet_svc_credit_topup(text, text, bigint)                             to service_role;
grant execute on function public.wallet_svc_topup_owner(uuid)                                            to service_role;
grant execute on function public.wallet_svc_register_till(uuid, int, uuid, text, bytea)                  to service_role;
grant execute on function public.wallet_svc_till_context(uuid, uuid)                                     to service_role;
grant execute on function public.wallet_svc_till_sync(uuid, uuid)                                        to service_role;
grant execute on function public.wallet_svc_redeem(uuid, uuid, bigint, bigint, uuid, int, bigint, text, bigint) to service_role;
grant execute on function public.wallet_svc_till_payments(uuid, uuid, int)                               to service_role;
grant execute on function public.wallet_svc_reverse_payment(uuid, uuid, uuid, text, text)                to service_role;
grant execute on function public.wallet_svc_freeze_wallet(uuid, uuid, text)                              to service_role;
grant execute on function public.wallet_svc_unfreeze_wallet(uuid, uuid, text)                            to service_role;
grant execute on function public.wallet_svc_close_event(uuid, int, boolean)                              to service_role;
grant execute on function public.wallet_svc_settlement(uuid, int)                                        to service_role;
grant execute on function public.wallet_svc_key_for_verify(bigint)                                       to service_role;
grant execute on function public.wallet_svc_flags_for(uuid)                                              to service_role;
grant execute on function public.wallet_svc_find_replay(uuid, uuid, bigint, bigint, text, bigint)                 to service_role;
grant execute on function public.wallet_svc_log_decline(uuid, text)                                       to service_role;

revoke all on function public.get_wallet_flags() from public, anon;
grant execute on function public.get_wallet_flags() to authenticated, service_role;
