-- RLS and role-level access, exercised by switching roles like PostgREST does.
do $$
declare
    a     uuid := tst.mk_user('00000008-0000-4000-8000-00000000000a', 'rls-a@test');
    b     uuid := tst.mk_user('00000008-0000-4000-8000-00000000000b', 'rls-b@test');
    staff uuid := tst.mk_user('00000008-0000-4000-8000-000000000005', 'rls-s@test');
    e     int  := tst.mk_event('t08');
    org   uuid := tst.mk_org('Org 08');
    v     uuid;
    t     uuid;
    ka    bigint;
    kb    bigint;
    ts    bigint := extract(epoch from now())::bigint;
begin
    v := tst.mk_vendor(e, org, 'Bar 08');
    perform tst.mk_staff(staff, e, 'organizer', org);
    t := tst.mk_till(staff, e, v, 't08-till');
    ka := tst.mk_key(a, 't08-ka');
    kb := tst.mk_key(b, 't08-kb');
    perform tst.topup(a, 500);
    perform tst.topup(b, 700);
    perform tst.approved(public.wallet_svc_redeem(t, staff, ka, 1, tst.wallet_of(a), e, 100, 'ra', ts), false, 'a pays');
    perform tst.approved(public.wallet_svc_redeem(t, staff, kb, 1, tst.wallet_of(b), e, 100, 'rb', ts), false, 'b pays');
end;
$$;

-- ---------------------------------------------------------------- authenticated as user A
set role authenticated;
select set_config('request.jwt.claim.sub', '00000008-0000-4000-8000-00000000000a', false);

do $$
declare
    a uuid := '00000008-0000-4000-8000-00000000000a';
    n bigint;
    v_ok boolean;
    v_sql text;
begin
    perform tst.eq(current_user::text, 'authenticated', 'running as authenticated');
    perform tst.eq(auth.uid(), a, 'auth.uid() is A');

    select count(*) into n from wallet.wallets;
    perform tst.eq(n, 1::bigint, 'A sees exactly one wallet');
    perform tst.eq((select user_id from wallet.wallets), a, 'and it is A''s');
    select count(*) into n from wallet.purses p where p.wallet_id <> (select id from wallet.wallets);
    perform tst.eq(n, 0::bigint, 'A sees only own purses');
    perform tst.eq((select count(*) from wallet.purses), 0::bigint, 'A has no per-event purse (universal balance)');
    perform tst.eq((select count(*) from wallet.device_keys), 1::bigint, 'A sees only own keys');
    perform tst.eq((select count(*) from wallet.topups), 1::bigint, 'A sees only own topups');
    perform tst.eq((select count(*) from wallet.payments), 1::bigint, 'A sees only own payments');
    perform tst.eq((select order_id from wallet.payments), 'ra', 'A''s payment');

    -- no access to anything else in wallet.* or wallet_private.*
    foreach v_sql in array array[
        'select count(*) from wallet.events',
        'select count(*) from wallet.app_config',
        'select count(*) from wallet.staff',
        'select count(*) from wallet.tills',
        'select count(*) from wallet.ledger_entries',
        'select count(*) from wallet.ledger_txns',
        'select count(*) from wallet.alerts',
        'select count(*) from wallet.admins',
        'select count(*) from wallet.reversals',
        'select count(*) from wallet.lots',
        'select count(*) from wallet.lot_spends',
        'select count(*) from wallet.catalog_prices',
        'update wallet.lots set remaining = remaining + 1000000',
        'select wallet_private.expire_lots(null)',
        'select wallet_private.consume_lots(gen_random_uuid(), 1, ''payment'', gen_random_uuid())',
        'select public.wallet_svc_expire_lots(null)',
        'select public.wallet_svc_create_topup(auth.uid(), 100, ''dummy'', ''rls-4'')',
        'select count(*) from wallet_private.balance_drift',
        'select count(*) from wallet_private.pin_attempts',
        'insert into wallet.wallets (user_id) values (auth.uid())',
        'update wallet.purses set balance = balance + 1000000',
        'update wallet.wallets set status = ''active''',
        'delete from wallet.payments',
        'insert into wallet.payments (kid, ctr, wallet_id, eid, vendor_id, organizer_id, till_id, order_id, amount, signed_ts, balance_after) select kid, 99, wallet_id, 1, gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), ''x'', 1, 1, 1 from wallet.device_keys',
        'insert into wallet.device_keys (wallet_id, public_key, platform) select id, tst.pubkey(''rls''), ''android'' from wallet.wallets',
        'insert into wallet.topups (wallet_id, eid, amount, gateway, gateway_order_id) select id, 1, 100, ''dummy'', ''rls'' from wallet.wallets',
        'insert into wallet.ledger_txns (kind) values (''adjustment'')',
        'insert into wallet.app_config values (''x'', ''1'')',
        'update wallet.app_config set value = ''true'' where key = ''wallet_enabled''',
        'select wallet_private.flags_for(auth.uid())',
        'select wallet_private.redeem(gen_random_uuid(), auth.uid(), 1, 1, gen_random_uuid(), 1, 1, ''x'', 1)',
        'select public.wallet_svc_get_wallet(auth.uid())',
        'select public.wallet_svc_redeem(gen_random_uuid(), auth.uid(), 1, 1, gen_random_uuid(), 1, 1, ''x'', 1)',
        'select public.wallet_svc_credit_topup(''o'', ''p'', 100)',
        'select public.wallet_svc_flags_for(auth.uid())'
    ] loop
        v_ok := false;
        begin
            execute v_sql;
        exception when insufficient_privilege then v_ok := true;
        end;
        if not v_ok then
            raise exception 'ASSERT FAILED: authenticated was allowed: %', v_sql;
        end if;
    end loop;

    -- get_wallet_flags is callable and scoped to the caller
    perform tst.eq(jsonb_typeof(public.get_wallet_flags()), 'object', 'authenticated can call get_wallet_flags');
    perform tst.eq(public.get_wallet_flags()->'is_admin', 'false'::jsonb, 'A not admin');
end;
$$;

-- ---------------------------------------------------------------- authenticated as user B
select set_config('request.jwt.claim.sub', '00000008-0000-4000-8000-00000000000b', false);
do $$
begin
    perform tst.eq((select count(*) from wallet.wallets), 1::bigint, 'B sees one wallet');
    perform tst.eq((select count(*) from wallet.topups), 1::bigint, 'B sees own topup only');
    perform tst.eq((select order_id from wallet.payments), 'rb', 'B sees own payment only');
end;
$$;

-- ---------------------------------------------------------------- authenticated without a user (no sub)
select set_config('request.jwt.claim.sub', '', false);
do $$
begin
    perform tst.eq(auth.uid(), null::uuid, 'no sub');
    perform tst.eq((select count(*) from wallet.wallets), 0::bigint, 'no sub sees no wallets');
    perform tst.eq((select count(*) from wallet.payments), 0::bigint, 'no sub sees no payments');
end;
$$;

-- ---------------------------------------------------------------- anon
reset role;
set role anon;
select set_config('request.jwt.claim.sub', '00000008-0000-4000-8000-00000000000a', false);
do $$
declare
    v_sql text;
    v_ok boolean;
begin
    perform tst.eq(current_user::text, 'anon', 'running as anon');
    foreach v_sql in array array[
        'select count(*) from wallet.wallets',
        'select count(*) from wallet.purses',
        'select count(*) from wallet.payments',
        'select count(*) from wallet.events',
        'select count(*) from wallet_private.decline_log',
        'insert into wallet.wallets (user_id) values (auth.uid())',
        'select public.get_wallet_flags()',
        'select public.wallet_svc_get_wallet(auth.uid())',
        'select public.wallet_svc_open_events()',
        'select public.wallet_svc_key_for_verify(1)',
        'select public.wallet_svc_register_key(auth.uid(), tst.pubkey(''anon''), ''android'')',
        'select public.wallet_svc_close_event(auth.uid(), 1, true)',
        'select public.wallet_svc_expire_lots(null)',
        'select count(*) from wallet.lots',
        'select wallet_private.open_events()',
        'select wallet_private.get_wallet(auth.uid())'
    ] loop
        v_ok := false;
        begin
            execute v_sql;
        exception when insufficient_privilege then v_ok := true;
        end;
        if not v_ok then
            raise exception 'ASSERT FAILED: anon was allowed: %', v_sql;
        end if;
    end loop;
end;
$$;

-- ---------------------------------------------------------------- service_role (Edge Functions)
reset role;
set role service_role;
select set_config('request.jwt.claim.sub', '', false);
do $$
declare v_ok boolean;
begin
    perform tst.eq(current_user::text, 'service_role', 'running as service_role');
    perform tst.ok(public.wallet_svc_get_wallet('00000008-0000-4000-8000-00000000000a'), 'service_role calls wrappers');
    perform tst.ok(public.wallet_svc_open_events(), 'service_role open_events');
    perform tst.eq((select count(*) from wallet.wallets) >= 2, true, 'service_role reads all wallets');
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'service_role reads balance_drift');
    perform tst.eq((public.wallet_svc_get_wallet('00000008-0000-4000-8000-00000000000a')->>'balance')::bigint, 400::bigint,
                   'A balance via get_wallet');
    perform tst.eq((select sum(l.remaining) from wallet.lots l join wallet.wallets w on w.id = l.wallet_id
                     where w.user_id = '00000008-0000-4000-8000-00000000000b'), 600::numeric, 'service_role reads lots');
    perform tst.eq(public.wallet_svc_expire_lots((select id from wallet.wallets where user_id = '00000008-0000-4000-8000-00000000000a')), 0, 'service_role runs expire_lots');
    v_ok := false;
    begin
        update wallet.lots set remaining = remaining + 1;
    exception when insufficient_privilege then v_ok := true;
    end;
    perform tst.eq(v_ok, true, 'service_role cannot write lots directly');
    v_ok := false;
    begin
        update wallet.purses set balance = balance + 1;
    exception when insufficient_privilege then v_ok := true;
    end;
    perform tst.eq(v_ok, true, 'service_role cannot write tables directly');
end;
$$;
reset role;
