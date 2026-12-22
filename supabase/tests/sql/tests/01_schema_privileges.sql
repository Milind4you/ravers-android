-- Structure, RLS, grants and function attributes.
do $$
declare
    n int;
    r record;
    v_role text;
    v_readable text[] := array['wallets', 'purses', 'device_keys', 'topups', 'payments'];
begin
    select count(*) into n from pg_tables where schemaname = 'wallet';
    perform tst.eq(n, 26, 'wallet has 26 tables (gateway_orders, 202611220012)');
    select count(*) into n from pg_class c where c.relnamespace = 'wallet'::regnamespace and c.relkind = 'r' and not c.relrowsecurity;
    perform tst.eq(n, 0, 'RLS enabled on every wallet.* table');
    select count(*) into n from pg_class c where c.relnamespace = 'wallet_private'::regnamespace and c.relkind = 'r' and not c.relrowsecurity;
    perform tst.eq(n, 0, 'RLS enabled on every wallet_private table');

    select count(*) into n from wallet.app_config;
    perform tst.eq(n, 14, 'app_config rows (token_loads_enabled, 202611220012)');
    perform tst.eq(wallet_private.cfg_int('min_topup'), 100::bigint, 'min_topup');
    perform tst.eq(wallet_private.cfg_int('max_topup'), 10000::bigint, 'max_topup');
    perform tst.eq(wallet_private.cfg_int('max_payment'), 5000::bigint, 'max_payment');
    perform tst.eq(wallet_private.cfg_int('close_grace_minutes'), 120::bigint, 'close_grace_minutes');
    perform tst.eq(wallet_private.cfg_int('redeem_rate_per_min'), 60::bigint, 'redeem_rate_per_min');
    perform tst.eq(wallet_private.cfg_int('platform_fee_bps'), 0::bigint, 'platform_fee_bps');
    perform tst.eq(wallet_private.cfg_int('qr_max_age_s'), 180::bigint, 'qr_max_age_s');
    perform tst.eq(wallet_private.cfg_int('qr_max_future_s'), 60::bigint, 'qr_max_future_s');
    perform tst.eq(wallet_private.cfg_int('test_token_grant'), 10000::bigint, 'test_token_grant');

    -- Table privileges.
    for r in select c.oid, c.relname, n2.nspname
               from pg_class c join pg_namespace n2 on n2.oid = c.relnamespace
              where n2.nspname in ('wallet', 'wallet_private') and c.relkind in ('r', 'v')
    loop
        foreach v_role in array array['anon', 'authenticated'] loop
            if has_table_privilege(v_role, r.oid, 'INSERT') or has_table_privilege(v_role, r.oid, 'UPDATE')
               or has_table_privilege(v_role, r.oid, 'DELETE') or has_table_privilege(v_role, r.oid, 'TRUNCATE')
               or has_table_privilege(v_role, r.oid, 'REFERENCES') or has_table_privilege(v_role, r.oid, 'TRIGGER') then
                raise exception 'ASSERT FAILED: % has write privilege on %.%', v_role, r.nspname, r.relname;
            end if;
        end loop;
        perform tst.eq(has_table_privilege('anon', r.oid, 'SELECT'), false, 'anon select ' || r.relname);
        perform tst.eq(has_table_privilege('authenticated', r.oid, 'SELECT'),
                       r.nspname = 'wallet' and r.relname = any(v_readable), 'authenticated select ' || r.relname);
        perform tst.eq(has_table_privilege('service_role', r.oid, 'SELECT'), true, 'service_role select ' || r.relname);
        perform tst.eq(has_table_privilege('service_role', r.oid, 'INSERT') or has_table_privilege('service_role', r.oid, 'UPDATE')
                       or has_table_privilege('service_role', r.oid, 'DELETE'), false, 'service_role no direct writes ' || r.relname);
    end loop;

    -- wallet_private: no ACL entry for anyone but the owner and service_role.
    select count(*) into n
      from pg_class c, aclexplode(c.relacl) a
     where c.relnamespace = 'wallet_private'::regnamespace
       and a.grantee not in ('postgres'::regrole::oid, 'service_role'::regrole::oid);
    perform tst.eq(n, 0, 'wallet_private relations granted only to service_role');
    select count(*) into n
      from pg_proc p, aclexplode(coalesce(p.proacl, acldefault('f', p.proowner))) a
     where p.pronamespace = 'wallet_private'::regnamespace
       and a.grantee not in ('postgres'::regrole::oid, 'service_role'::regrole::oid);
    perform tst.eq(n, 0, 'wallet_private functions granted only to service_role (not PUBLIC)');

    -- Schema usage.
    perform tst.eq(has_schema_privilege('anon', 'wallet', 'USAGE'), false, 'anon no usage on wallet');
    perform tst.eq(has_schema_privilege('authenticated', 'wallet', 'USAGE'), true, 'authenticated usage on wallet');
    perform tst.eq(has_schema_privilege('anon', 'wallet_private', 'USAGE'), false, 'anon no usage on wallet_private');
    perform tst.eq(has_schema_privilege('authenticated', 'wallet_private', 'USAGE'), false, 'authenticated no usage on wallet_private');
    perform tst.eq(has_schema_privilege('service_role', 'wallet_private', 'USAGE'), true, 'service_role usage on wallet_private');
    perform tst.eq(has_schema_privilege('authenticated', 'wallet', 'CREATE'), false, 'authenticated cannot create in wallet');

    -- wallet_private functions: SECURITY DEFINER with search_path=''.
    select count(*) into n from pg_proc p
     where p.pronamespace = 'wallet_private'::regnamespace
       and p.proname not in ('ledger_append_only', 'ledger_check_balanced')
       and (not p.prosecdef or p.proconfig is null or not ('search_path=""' = any(p.proconfig)));
    perform tst.eq(n, 0, 'wallet_private functions are security definer with empty search_path');
    select count(*) into n from pg_proc p where p.pronamespace = 'wallet_private'::regnamespace;
    perform tst.eq(n, 85, 'wallet_private function count (52 + 4 trigger functions, incl. 0009 extend_wallet_lots, + 9 party helpers of 0010 + 3 of 0011: party_ticket_problem, ticket_party_gate, refund_ticket + 7 of 0012: order_catalog_price, pass_catalog_price, open_gateway_order, credit_gateway_order, gateway_order_status, expire_gateway_orders, gateway_alert + 5 of 0013: gateway_ref_total, checkout_customer, fail_gateway_order, gateway_amount_alert, payment_config + 3 of 202612200033: run_gateway_checks, claim_gateway_checks, gateway_check_done + 2 of 202612200034: plan_bank_refund, gateway_refund_result)');
    -- get_wallet runs expire_lots first, so it (and its wrapper) must be VOLATILE.
    perform tst.eq((select provolatile from pg_proc where oid = 'wallet_private.get_wallet(uuid)'::regprocedure), 'v'::"char",
                   'get_wallet is volatile');
    perform tst.eq((select provolatile from pg_proc where oid = 'public.wallet_svc_get_wallet(uuid)'::regprocedure), 'v'::"char",
                   'wallet_svc_get_wallet is volatile');
    -- the ledger-less lot primitives are not exposed through public wrappers
    perform tst.eq(exists (select 1 from pg_proc where pronamespace = 'public'::regnamespace
                            and proname in ('wallet_svc_consume_lots', 'wallet_svc_restore_lots')), false,
                   'consume_lots / restore_lots have no public wrapper');

    -- public wrappers.
    select count(*) into n from pg_proc p where p.pronamespace = 'public'::regnamespace and p.proname like 'wallet\_svc\_%';
    perform tst.eq(n, 36, '36 wallet_svc_* wrappers (5 of 0013, 2 of 202612200033, 1 of 202612200034)');
    for r in select p.oid, p.proname, p.prosecdef, p.proconfig from pg_proc p
              where p.pronamespace = 'public'::regnamespace and p.proname like 'wallet\_svc\_%'
    loop
        perform tst.eq(r.prosecdef, true, r.proname || ' security definer');
        perform tst.eq('search_path=""' = any(r.proconfig), true, r.proname || ' search_path');
        perform tst.eq(has_function_privilege('anon', r.oid, 'EXECUTE'), false, 'anon cannot execute ' || r.proname);
        perform tst.eq(has_function_privilege('authenticated', r.oid, 'EXECUTE'), false, 'authenticated cannot execute ' || r.proname);
        perform tst.eq(has_function_privilege('service_role', r.oid, 'EXECUTE'), true, 'service_role executes ' || r.proname);
        -- the wrapper's private twin has the same argument types
        perform tst.eq(exists (select 1 from pg_proc q
                                where q.pronamespace = 'wallet_private'::regnamespace
                                  and q.proname = substr(r.proname, 12)
                                  and q.proargtypes = (select proargtypes from pg_proc where oid = r.oid)),
                       true, r.proname || ' matches wallet_private signature');
    end loop;
    perform tst.eq(has_function_privilege('authenticated', 'public.get_wallet_flags()', 'EXECUTE'), true, 'authenticated get_wallet_flags');
    perform tst.eq(has_function_privilege('anon', 'public.get_wallet_flags()', 'EXECUTE'), false, 'anon get_wallet_flags');

    -- Ledger triggers in place.
    select count(*) into n from pg_trigger t
     where t.tgrelid in ('wallet.ledger_entries'::regclass, 'wallet.ledger_txns'::regclass) and not t.tgisinternal;
    perform tst.eq(n, 6, 'ledger triggers (2 append-only, 2 no-truncate, 2 balanced)');
    select count(*) into n from pg_trigger t
     where t.tgrelid in ('wallet.ledger_entries'::regclass, 'wallet.ledger_txns'::regclass)
       and t.tgdeferrable and t.tginitdeferred;
    perform tst.eq(n, 2, 'balanced triggers are deferrable initially deferred');

    -- Payment uniqueness.
    perform tst.eq(exists (select 1 from pg_indexes where schemaname = 'wallet' and indexname = 'payments_till_order'
                            and indexdef like 'CREATE UNIQUE INDEX%'), true, 'payments_till_order unique index');
    perform tst.eq(exists (select 1 from pg_constraint where conname = 'payments_kid_ctr_key' and contype = 'u'), true,
                   'unique (kid, ctr)');
end;
$$;
