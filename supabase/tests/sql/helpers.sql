-- Test helpers (schema tst). TEST ONLY; dropped by run.sh before the down scripts run.
create schema tst;

-- Deterministic 65-byte fake SEC1 public key (0x04 || 64 bytes).
create function tst.pubkey(p_seed text) returns bytea language sql immutable as $$
    select decode('04' || md5(p_seed || ':1') || md5(p_seed || ':2') || md5(p_seed || ':3') || md5(p_seed || ':4'), 'hex');
$$;

create function tst.mk_user(p_id uuid, p_email text) returns uuid language sql as $$
    insert into auth.users (id, email, email_confirmed_at) values (p_id, p_email, now())
    on conflict (id) do nothing;
    select p_id;
$$;

-- An event that is live now (started 1 h ago, ends in 6 h).
create function tst.mk_event(p_ref text) returns int language sql as $$
    insert into wallet.events (event_ref, name, starts_at, ends_at)
    values (p_ref, upper(p_ref), now() - interval '1 hour', now() + interval '6 hours')
    returning eid;
$$;

create function tst.mk_org(p_name text) returns uuid language sql as $$
    insert into wallet.organizers (name) values (p_name) returning id;
$$;

create function tst.mk_vendor(p_eid int, p_org uuid, p_name text) returns uuid language sql as $$
    insert into wallet.vendors (eid, organizer_id, name) values (p_eid, p_org, p_name) returning id;
$$;

create function tst.mk_staff(p_user uuid, p_eid int, p_role text, p_org uuid default null,
                             p_vendor uuid default null, p_pin text default null)
returns void language sql as $$
    insert into wallet.staff (user_id, eid, role, organizer_id, vendor_id, pin_hash)
    values (p_user, p_eid, p_role, p_org, p_vendor,
            case when p_pin is not null then extensions.crypt(p_pin, extensions.gen_salt('bf')) end);
$$;

-- Registers a till through the real function and returns its id.
create function tst.mk_till(p_user uuid, p_eid int, p_vendor uuid, p_device text) returns uuid
language plpgsql as $$
declare j jsonb;
begin
    j := public.wallet_svc_register_till(p_user, p_eid, p_vendor, p_device, tst.pubkey('till:' || p_device));
    perform tst.ok(j, 'mk_till ' || p_device);
    return (j->>'till_id')::uuid;
end;
$$;

-- Registers a payer key, returns kid.
create function tst.mk_key(p_user uuid, p_seed text) returns bigint language plpgsql as $$
declare j jsonb;
begin
    j := public.wallet_svc_register_key(p_user, tst.pubkey(p_seed), 'android');
    perform tst.ok(j, 'mk_key ' || p_seed);
    return (j->>'kid')::bigint;
end;
$$;

-- create + credit a universal topup (4-arg create_topup); returns the wallet balance after.
create function tst.topup(p_user uuid, p_amount bigint) returns bigint language plpgsql as $$
declare j jsonb; v_order text := 'tst_order_' || gen_random_uuid();
begin
    j := public.wallet_svc_create_topup(p_user, p_amount, 'dummy', v_order);
    perform tst.ok(j, 'create_topup');
    j := public.wallet_svc_credit_topup(v_order, 'tst_pay_' || (j->>'topup_id'), p_amount);
    perform tst.ok(j, 'credit_topup');
    return (j->>'balance')::bigint;
end;
$$;

-- A legacy per-event purse balance ('<wid>:<eid>'), as the pre-universal functions left it: a credited
-- topup row for the event, the purse row and the topup ledger txn. Used to exercise the purse -> lot
-- migration now that the per-event functions are gone.
create function tst.legacy_purse(p_user uuid, p_eid int, p_amount bigint) returns bigint language plpgsql as $$
declare v_wid uuid; v_tid uuid; v_bal bigint;
begin
    v_wid := wallet_private.ensure_wallet(p_user);
    insert into wallet.topups (wallet_id, eid, amount, gateway, gateway_order_id, gateway_payment_id, status, credited_at)
    values (v_wid, p_eid, p_amount, 'dummy', 'tst_legacy_' || gen_random_uuid(), 'tst_legacy_pay_' || gen_random_uuid(),
            'credited', now())
    returning id into v_tid;
    insert into wallet.purses as p (wallet_id, eid, balance) values (v_wid, p_eid, p_amount)
    on conflict (wallet_id, eid) do update set balance = p.balance + excluded.balance
    returning p.balance into v_bal;
    perform wallet_private.ledger_post('topup', v_tid, p_eid, 'gateway_clearing', 'ravers',
                                       'purse', wallet_private.purse_account(v_wid, p_eid), p_amount);
    return v_bal;
end;
$$;

create function tst.wallet_of(p_user uuid) returns uuid language sql stable as $$
    select id from wallet.wallets where user_id = p_user;
$$;

-- Legacy per-event purse balance.
create function tst.balance(p_user uuid, p_eid int) returns bigint language sql stable as $$
    select p.balance from wallet.purses p join wallet.wallets w on w.id = p.wallet_id
     where w.user_id = p_user and p.eid = p_eid;
$$;

-- Universal (spendable) balance: open, unexpired lots.
create function tst.balance(p_user uuid) returns bigint language sql stable as $$
    select coalesce(sum(l.remaining), 0)::bigint from wallet.lots l join wallet.wallets w on w.id = l.wallet_id
     where w.user_id = p_user and l.status = 'open' and l.expires_at > now();
$$;

-- A wallet's lots (universal tokens), soonest expiry first.
create function tst.lots_of(p_wallet uuid) returns table (remaining bigint, expires_at timestamptz, status text)
language sql stable as $$
    select l.remaining, l.expires_at, l.status from wallet.lots l
     where l.wallet_id = p_wallet order by l.expires_at, l.created_at;
$$;

create function tst.eq(p_actual anyelement, p_expected anyelement, p_msg text) returns void
language plpgsql as $$
begin
    if p_actual is distinct from p_expected then
        raise exception 'ASSERT FAILED: % (expected %, got %)', p_msg, p_expected, p_actual;
    end if;
end;
$$;

create function tst.ok(p_res jsonb, p_msg text) returns void language plpgsql as $$
begin
    if p_res is null or (p_res->>'ok') is distinct from 'true' then
        raise exception 'ASSERT FAILED: % expected ok, got %', p_msg, p_res;
    end if;
end;
$$;

-- Asserts a declined/failed result with the given code.
create function tst.code(p_res jsonb, p_code text, p_msg text) returns void language plpgsql as $$
begin
    if p_res is null or (p_res->>'code') is distinct from p_code or (p_res->>'ok') = 'true' then
        raise exception 'ASSERT FAILED: % expected code %, got %', p_msg, p_code, p_res;
    end if;
end;
$$;

create function tst.approved(p_res jsonb, p_replay boolean, p_msg text) returns void language plpgsql as $$
begin
    if p_res is null or (p_res->>'ok') <> 'true' or (p_res->>'status') <> 'APPROVED'
       or (p_res->>'replay')::boolean is distinct from p_replay then
        raise exception 'ASSERT FAILED: % expected APPROVED replay=%, got %', p_msg, p_replay, p_res;
    end if;
end;
$$;

-- Global ledger invariants; run.sh calls this after every test file.
create function tst.check_ledger() returns void language plpgsql as $$
declare n bigint;
begin
    select count(*) into n from wallet_private.balance_drift;
    if n > 0 then raise exception 'ASSERT FAILED: balance_drift has % rows', n; end if;
    select count(*) into n from (
        select t.id from wallet.ledger_txns t left join wallet.ledger_entries e on e.txn_id = t.id
         group by t.id having count(e.id) < 2 or coalesce(sum(e.amount), 0) <> 0) x;
    if n > 0 then raise exception 'ASSERT FAILED: % unbalanced ledger txns', n; end if;
    select count(*) into n from wallet.purses where balance < 0;
    if n > 0 then raise exception 'ASSERT FAILED: % negative purses', n; end if;
    select count(*) into n from wallet.lots where remaining < 0 or (status = 'expired' and remaining <> 0);
    if n > 0 then raise exception 'ASSERT FAILED: % negative lots or expired lots holding tokens', n; end if;
end;
$$;

-- Sets wallet.app_config numeric value.
create function tst.cfg(p_key text, p_value jsonb) returns void language sql as $$
    update wallet.app_config set value = p_value where key = p_key;
$$;

grant usage on schema tst to anon, authenticated, service_role;
grant execute on all functions in schema tst to anon, authenticated, service_role;
