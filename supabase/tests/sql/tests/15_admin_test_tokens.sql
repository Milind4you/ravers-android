-- User & Admin access, admin Receive Tokens and test tokens (202611170005; spec "Addendum: User & Admin
-- access, test tokens"). test_tokens_enabled is switched on only inside the blocks that need it and is
-- left off at the end (run.sh turns it off for the suite after the seed turned it on).

-- Calls a public RPC as user p_user through role authenticated (like PostgREST), then switches back.
create function pg_temp.as_user(p_user uuid, p_sql text) returns jsonb language plpgsql as $$
declare j jsonb;
begin
    perform set_config('request.jwt.claim.sub', coalesce(p_user::text, ''), false);
    execute 'set role authenticated';
    execute p_sql into j;
    execute 'reset role';
    perform set_config('request.jwt.claim.sub', '', false);
    return j;
end;
$$;

create function pg_temp.mk_order(p_user uuid, p_product text, p_price int) returns uuid language sql as $$
    insert into public.orders (user_id, items, shipping_address, total, payment_method, checkout_source)
    values (p_user,
            jsonb_build_array(jsonb_build_object('id', 'line-' || p_product,
                                                 'product', jsonb_build_object('id', p_product, 'price', p_price),
                                                 'quantity', 1)),
            '{"city": "Bengaluru"}'::jsonb, p_price, 'upi', 'direct')
    returning id;
$$;

create function pg_temp.mk_ticket(p_user uuid, p_event text, p_tier text, p_price int) returns uuid language sql as $$
    insert into public.tickets (user_id, event_id, event, tier, quantity, total)
    values (p_user, p_event, jsonb_build_object('id', p_event, 'name', upper(p_event)),
            jsonb_build_object('id', p_tier, 'name', p_tier, 'price', p_price), 1, p_price)
    returning id;
$$;

-- Net ledger amount on (account_type, account_id) over the txns of (kind, ref).
create function pg_temp.net(p_kind text, p_ref uuid, p_type text, p_id text) returns bigint language sql stable as $$
    select coalesce(sum(e.amount), 0)::bigint
      from wallet.ledger_entries e join wallet.ledger_txns x on x.id = e.txn_id
     where x.kind = p_kind and x.ref_id = p_ref and e.account_type = p_type and e.account_id = p_id;
$$;

-- ---------------------------------------------------------------- schema, config, grants
do $$
declare
    f text;
begin
    perform tst.eq((select value from wallet.app_config where key = 'test_tokens_enabled'), 'false'::jsonb,
                   'test_tokens_enabled off for the suite');
    perform tst.eq(wallet_private.cfg_int('test_token_grant'), 10000::bigint, 'test_token_grant = 10000');
    perform tst.eq((select column_default from information_schema.columns
                     where table_schema = 'wallet' and table_name = 'lots' and column_name = 'is_test'), 'false',
                   'lots.is_test defaults to false');
    perform tst.eq(to_regclass('wallet.admin_receipts') is not null and to_regclass('wallet.admin_role_log') is not null
                   and to_regclass('wallet.test_grants') is not null, true, 'new tables exist');
    perform tst.eq(exists (select 1 from pg_constraint where conrelid = 'wallet.admin_receipts'::regclass and contype = 'u'
                            and pg_get_constraintdef(oid) = 'UNIQUE (kid, ctr)'), true, 'admin_receipts unique (kid, ctr)');
    perform tst.eq(exists (select 1 from pg_constraint where conrelid = 'wallet.admin_receipts'::regclass and contype = 'u'
                            and pg_get_constraintdef(oid) = 'UNIQUE (admin_user, order_id)'), true,
                   'admin_receipts unique (admin_user, order_id)');

    foreach f in array array['public.wallet_role()', 'public.wallet_assign_admin(uuid, boolean)'] loop
        perform tst.eq((select prosecdef from pg_proc where oid = f::regprocedure), true, f || ' security definer');
        perform tst.eq((select 'search_path=""' = any(proconfig) from pg_proc where oid = f::regprocedure), true, f || ' search_path');
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), true, 'authenticated executes ' || f);
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, 'anon cannot execute ' || f);
        perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), false, 'service_role cannot execute ' || f);
    end loop;
    perform tst.eq(has_function_privilege('authenticated',
                   'public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint, integer)', 'EXECUTE'),
                   false, 'admin_receive wrapper is service_role only');
    perform tst.eq((select count(*) from pg_proc p, aclexplode(p.proacl) a
                     where p.oid = 'wallet_private.test_reclass(text, uuid, integer, text, text)'::regprocedure
                       and a.grantee <> p.proowner), 0::bigint, 'test_reclass: granted to nobody but its owner');
end;
$$;

-- ---------------------------------------------------------------- (a) assign_admin
do $$
declare
    owner_u uuid := '0000000f-0000-4000-8000-000000000001';
    u       uuid := tst.mk_user('00000015-0000-4000-8000-000000000001', 'user15@test');
    t       uuid := tst.mk_user('00000015-0000-4000-8000-000000000002', 'target15@test');
    n0      bigint := (select count(*) from wallet.admin_role_log);
    j       jsonb;
begin
    perform tst.eq(wallet_private.is_admin(owner_u), true, 'owner is admin (seed)');

    -- non-admin cannot grant or revoke; nothing logged
    perform tst.code(wallet_private.assign_admin(u, t, true), 'NOT_ADMIN', 'non-admin grant');
    perform tst.code(wallet_private.assign_admin(u, owner_u, false), 'NOT_ADMIN', 'non-admin revoke');
    perform tst.code(wallet_private.assign_admin(null, t, true), 'NOT_ADMIN', 'no actor');
    perform tst.eq(wallet_private.is_admin(t), false, 'target not admin');
    perform tst.eq((select count(*) from wallet.admin_role_log), n0, 'refusals not logged');

    -- admin grants, then revokes; each change logged
    j := wallet_private.assign_admin(owner_u, t, true);
    perform tst.ok(j, 'admin grants');
    perform tst.eq((j->>'role'), 'admin', 'grant: role admin');
    perform tst.eq(wallet_private.is_admin(t), true, 'target is admin');
    perform tst.eq((select count(*) from wallet.admin_role_log where actor = owner_u and target = t and action = 'grant'),
                   1::bigint, 'grant logged');
    -- granting again is a no-op (no second log row)
    perform tst.ok(wallet_private.assign_admin(owner_u, t, true), 'grant again');
    perform tst.eq((select count(*) from wallet.admin_role_log where target = t), 1::bigint, 'repeat grant not logged');
    -- the new admin can manage roles too
    perform tst.ok(wallet_private.assign_admin(t, u, true), 'new admin grants');
    perform tst.ok(wallet_private.assign_admin(t, u, false), 'new admin revokes');
    perform tst.eq(wallet_private.is_admin(u), false, 'u revoked');
    j := wallet_private.assign_admin(owner_u, t, false);
    perform tst.ok(j, 'admin revokes');
    perform tst.eq((j->>'role'), 'user', 'revoke: role user');
    perform tst.eq(wallet_private.is_admin(t), false, 'target revoked');
    perform tst.eq((select string_agg(action, ',' order by id) from wallet.admin_role_log where target = t), 'grant,revoke',
                   'grant + revoke logged in order');
    perform tst.eq((select count(*) from wallet.admin_role_log where target = u), 2::bigint, 'u grant + revoke logged');

    -- unknown target
    perform tst.code(wallet_private.assign_admin(owner_u, gen_random_uuid(), true), 'NOT_FOUND', 'unknown target');
    perform tst.code(wallet_private.assign_admin(owner_u, null, true), 'BAD_REQUEST', 'null target');

    -- an admin may remove themself while another admin remains
    perform tst.ok(wallet_private.assign_admin(owner_u, t, true), 'grant t again');
    perform tst.ok(wallet_private.assign_admin(t, t, false), 't revokes self (others remain)');
    perform tst.eq(wallet_private.is_admin(t), false, 't no longer admin');

    -- the last admin cannot revoke themself (checked with every other admin removed; rolled back)
    begin
        delete from wallet.admins where user_id <> owner_u;
        perform tst.code(wallet_private.assign_admin(owner_u, owner_u, false), 'LAST_ADMIN', 'last admin cannot revoke self');
        perform tst.eq(wallet_private.is_admin(owner_u), true, 'last admin kept');
        raise exception using errcode = 'RVT01', message = 'rollback';
    exception when sqlstate 'RVT01' then null;
    end;
    perform tst.eq((select count(*) from wallet.admins) > 1, true, 'other admins restored by the rollback');

    -- public wrappers use auth.uid(); u and t are not in the beta list, so the wallet is off for them
    perform tst.eq(pg_temp.as_user(owner_u, 'select to_jsonb(public.wallet_role())'), '"super_admin"'::jsonb, 'wallet_role super admin');
    perform tst.code(pg_temp.as_user(u, format('select public.wallet_assign_admin(%L, true)', t)), 'WALLET_DISABLED',
                     'wallet_assign_admin with the wallet off');
    perform tst.cfg('wallet_enabled', 'true');
    perform tst.eq(pg_temp.as_user(u, 'select to_jsonb(public.wallet_role())'), '"user"'::jsonb, 'wallet_role user');
    perform tst.code(pg_temp.as_user(u, format('select public.wallet_assign_admin(%L, true)', t)), 'NOT_ADMIN',
                     'wallet_assign_admin by a user');
    perform tst.ok(pg_temp.as_user(owner_u, format('select public.wallet_assign_admin(%L, true)', t)), 'wallet_assign_admin by admin');
    perform tst.eq(pg_temp.as_user(t, 'select to_jsonb(public.wallet_role())'), '"super_admin"'::jsonb, 'wallet_role after grant');
    perform tst.cfg('wallet_enabled', 'false');
    perform tst.eq(pg_temp.as_user(t, 'select to_jsonb(public.wallet_role())'), '"user"'::jsonb, 'wallet_role: wallet off for t');
    perform tst.ok(pg_temp.as_user(owner_u, format('select public.wallet_assign_admin(%L, false)', t)), 'wallet_assign_admin revoke');
    perform tst.eq((select actor from wallet.admin_role_log where target = t order by id desc limit 1), owner_u,
                   'log actor is auth.uid()');
end;
$$;

-- ---------------------------------------------------------------- (a2) role RPCs: wallet flag, anonymous callers, eligible targets
do $$
declare
    owner_u uuid := '0000000f-0000-4000-8000-000000000001';
    anon_c  uuid := '00000015-0000-4000-8000-000000000041';
    unconf  uuid := '00000015-0000-4000-8000-000000000042';
    off_adm uuid := tst.mk_user('00000015-0000-4000-8000-000000000043', 'offadmin15@test');
    tgt     uuid := tst.mk_user('00000015-0000-4000-8000-000000000044', 'target15b@test');
    n0      bigint;
begin
    insert into auth.users (id, email, is_anonymous) values (anon_c, null, true);
    insert into auth.users (id, email, email_confirmed_at) values (unconf, 'unconfirmed15@test', null);
    insert into wallet.admins (user_id) values (off_adm);   -- an admin outside the beta list
    n0 := (select count(*) from wallet.admin_role_log);

    -- wallet flag off for the caller: role 'user', assign declined
    perform tst.eq(pg_temp.as_user(off_adm, 'select to_jsonb(public.wallet_role())'), '"user"'::jsonb,
                   'wallet_role is user while the wallet is off for the caller');
    perform tst.code(pg_temp.as_user(off_adm, format('select public.wallet_assign_admin(%L, true)', tgt)), 'WALLET_DISABLED',
                     'assign declined while the wallet is off for the caller');
    perform tst.eq(wallet_private.is_admin(tgt), false, 'flag off: nothing granted');

    -- anonymous callers: never admin, never assign (even when listed as an admin)
    insert into wallet.admins (user_id) values (anon_c);
    perform tst.cfg('wallet_enabled', 'true');
    perform tst.eq(pg_temp.as_user(anon_c, 'select to_jsonb(public.wallet_role())'), '"user"'::jsonb, 'anonymous caller is a user');
    perform tst.code(pg_temp.as_user(anon_c, format('select public.wallet_assign_admin(%L, true)', tgt)), 'NOT_ADMIN',
                     'anonymous caller cannot assign');
    perform tst.eq(pg_temp.as_user(off_adm, 'select to_jsonb(public.wallet_role())'), '"super_admin"'::jsonb,
                   'wallet on for everyone: the admin reads super_admin');
    perform tst.cfg('wallet_enabled', 'false');
    delete from wallet.admins where user_id = anon_c;

    -- anonymous or unconfirmed targets are refused
    perform tst.code(wallet_private.assign_admin(owner_u, anon_c, true), 'NOT_ELIGIBLE', 'anonymous target');
    perform tst.code(wallet_private.assign_admin(owner_u, unconf, true), 'NOT_ELIGIBLE', 'unconfirmed target');
    perform tst.eq(wallet_private.is_admin(unconf), false, 'unconfirmed target not granted');
    perform tst.eq((select count(*) from wallet.admin_role_log), n0, 'refusals not logged');
    delete from wallet.admins where user_id = off_adm;
end;
$$;

-- ---------------------------------------------------------------- (b)-(e) admin_receive
do $$
declare
    adm     uuid := '0000000f-0000-4000-8000-000000000001';
    payer   uuid := tst.mk_user('00000015-0000-4000-8000-000000000011', 'payer15@test');
    poor    uuid := tst.mk_user('00000015-0000-4000-8000-000000000012', 'poor15@test');
    rando   uuid := tst.mk_user('00000015-0000-4000-8000-000000000013', 'rando15@test');
    staff   uuid := tst.mk_user('00000015-0000-4000-8000-000000000014', 'staff15@test');
    adm2    uuid := tst.mk_user('00000015-0000-4000-8000-000000000015', 'admin15b@test');
    e       int  := tst.mk_event('t15');
    org     uuid := tst.mk_org('Org 15');
    v       uuid;
    till    uuid;
    v_kid   bigint;
    kid_p   bigint;
    wid     uuid;
    ts      bigint := extract(epoch from now())::bigint;
    j       jsonb;
    rid     uuid;
    adm_bal bigint;
    rev0    bigint;
    h       jsonb;
begin
    insert into wallet.admins (user_id) values (adm2);
    v := tst.mk_vendor(e, org, 'Bar 15');
    perform tst.mk_staff(staff, e, 'organizer', org);
    till := tst.mk_till(staff, e, v, 't15-till');
    v_kid := tst.mk_key(payer, 't15-payer');
    wid := tst.wallet_of(payer);
    perform tst.eq(tst.topup(payer, 1000), 1000::bigint, 'payer has 1000');
    perform tst.eq(tst.topup(rando, 500), 500::bigint, 'rando has 500');
    adm_bal := tst.balance(adm);
    rev0 := (select coalesce(sum(e2.amount), 0)::bigint from wallet.ledger_entries e2 where e2.account_type = 'platform_revenue');

    -- (b) non-admin -> NOT_ADMIN, nothing debited
    perform tst.code(public.wallet_svc_admin_receive(rando, v_kid, 1, wid, 0, 300, 'adm-o1', ts, e), 'NOT_ADMIN', 'non-admin receive');
    perform tst.code(public.wallet_svc_admin_receive(null, v_kid, 1, wid, 0, 300, 'adm-o1', ts, e), 'BAD_REQUEST', 'no admin id');
    perform tst.eq(tst.balance(payer), 1000::bigint, 'non-admin: payer untouched');
    perform tst.eq((select count(*) from wallet.admin_receipts where kid = v_kid), 0::bigint, 'non-admin: no receipt');

    -- (c) admin receives 300 from a payer with 1000
    j := public.wallet_svc_admin_receive(adm, v_kid, 1, wid, 0, 300, 'adm-o1', ts, e);
    perform tst.approved(j, false, 'admin receive 300');
    perform tst.eq((j->>'amount')::bigint, 300::bigint, 'receive: amount');
    perform tst.eq((j->>'balance')::bigint, 700::bigint, 'receive: payer balance in reply');
    rid := (j->>'receipt_id')::uuid;
    perform tst.eq(tst.balance(payer), 700::bigint, 'payer 700');
    perform tst.eq(tst.balance(adm), adm_bal, 'admin balance unchanged');
    perform tst.eq((select row(admin_user, kid, ctr, wallet_id, order_id, amount, signed_ts, balance_after)::text
                      from wallet.admin_receipts where id = rid),
                   row(adm, v_kid, 1::bigint, wid, 'adm-o1'::text, 300::bigint, ts, 700::bigint)::text, 'receipt row');
    perform tst.eq((select string_agg(le.account_type || ':' || le.account_id || ':' || le.amount, ',' order by le.amount)
                      from wallet.ledger_entries le join wallet.ledger_txns x on x.id = le.txn_id
                     where x.kind = 'admin_receipt' and x.ref_id = rid),
                   'purse:' || wid || ':-300,platform_revenue:ravers:300', 'receipt ledger purse -> platform_revenue');
    perform tst.eq((select coalesce(sum(e2.amount), 0)::bigint from wallet.ledger_entries e2 where e2.account_type = 'platform_revenue'),
                   rev0 + 300, 'platform_revenue +300');
    perform tst.eq((select -sum(amount)::bigint from wallet.lot_spends where kind = 'admin_receipt' and ref_id = rid), 300::bigint,
                   'lot_spends record the receipt');
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'drift empty');
    h := (select x from jsonb_array_elements(public.wallet_svc_get_wallet(payer)->'history') x where (x->>'id')::uuid = rid);
    perform tst.eq(h->>'type', 'admin_receipt', 'payer history: admin_receipt');
    perform tst.eq(h->>'label', 'Paid to RAVERS.IN', 'payer history label');
    perform tst.eq((h->>'amount')::bigint, 300::bigint, 'payer history amount');
    perform tst.eq((h->>'kid')::bigint || ':' || (h->>'ctr'), v_kid || ':1', 'payer history carries (kid, ctr)');
    perform tst.eq((select count(*) from jsonb_array_elements(public.wallet_svc_get_wallet(adm)->'history') x
                     where (x->>'id')::uuid = rid), 0::bigint, 'not in the admin''s own balance history');
    j := public.wallet_svc_admin_receipts(adm);
    perform tst.ok(j, 'admin_receipts');
    perform tst.eq((j->'receipts'->0->>'id')::uuid, rid, 'admin_receipts lists the receipt newest first');
    perform tst.eq((j->'receipts'->0->>'amount')::bigint, 300::bigint, 'admin_receipts amount');
    perform tst.code(public.wallet_svc_admin_receipts(rando), 'NOT_ADMIN', 'admin_receipts by non-admin');
    perform tst.eq(jsonb_array_length(public.wallet_svc_admin_receipts(adm2)->'receipts'), 0, 'other admin has no receipts');

    -- (d) replay: same admin + order + amount + (kid, ctr) -> APPROVED replay, no second debit
    j := public.wallet_svc_admin_receive(adm, v_kid, 1, wid, 0, 300, 'adm-o1', ts, e);
    perform tst.approved(j, true, 'receive replay');
    perform tst.eq((j->>'receipt_id')::uuid, rid, 'replay: same receipt');
    perform tst.eq(tst.balance(payer), 700::bigint, 'replay: no second debit');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'admin_receipt' and ref_id = rid), 1::bigint, 'replay: one txn');
    -- same (kid, ctr) otherwise -> CODE_USED
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 1, wid, 0, 300, 'adm-o2', ts, e), 'CODE_USED', 'used code, other order');
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 1, wid, 0, 200, 'adm-o1', ts, e), 'CODE_USED', 'used code, other amount');
    perform tst.code(public.wallet_svc_admin_receive(adm2, v_kid, 1, wid, 0, 300, 'adm-o1', ts, e), 'CODE_USED', 'used code, other admin');
    -- late retry lookup (edge, after the QR window): the original approval for the same admin, order and amount
    j := public.wallet_svc_admin_find_replay(adm, v_kid, 1, 'adm-o1', 300);
    perform tst.eq(j->>'status' || ':' || (j->>'receipt_id') || ':' || (j->>'replay'), 'APPROVED:' || rid || ':true',
                   'find_replay: original approval');
    perform tst.eq(public.wallet_svc_admin_find_replay(adm, v_kid, 1, 'adm-o9', 300)->>'status', 'CODE_USED', 'find_replay: other order');
    perform tst.eq(public.wallet_svc_admin_find_replay(adm, v_kid, 1, 'adm-o1', 200)->>'status', 'CODE_USED', 'find_replay: other amount');
    perform tst.eq(public.wallet_svc_admin_find_replay(adm2, v_kid, 1, 'adm-o1', 300)->>'status', 'CODE_USED', 'find_replay: other admin');
    perform tst.eq((public.wallet_svc_admin_find_replay(adm, v_kid, 99, 'adm-o1', 300)->>'found')::boolean, false, 'find_replay: unknown code');
    perform tst.code(public.wallet_svc_admin_find_replay(rando, v_kid, 1, 'adm-o1', 300), 'NOT_ADMIN', 'find_replay: non-admin');
    -- a frozen wallet still replays a committed receipt (SQL checks the replay before wallet state)
    update wallet.wallets set status = 'frozen' where id = wid;
    perform tst.approved(public.wallet_svc_admin_receive(adm, v_kid, 1, wid, 0, 300, 'adm-o1', ts, e), true, 'replay while frozen');
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 1, wid, 0, 300, 'adm-o9', ts, e), 'WALLET_FROZEN', 'frozen, not a replay');
    update wallet.wallets set status = 'active' where id = wid;
    -- a code used at an admin receive is CODE_USED at a till
    perform tst.code(public.wallet_svc_redeem(till, staff, v_kid, 1, wid, 0, 300, 'till-o1', ts), 'CODE_USED',
                     'admin-used code at a till');
    perform tst.eq(tst.balance(payer), 700::bigint, 'till refusal: no debit');
    -- a till-used code at an admin receive is CODE_USED
    perform tst.approved(public.wallet_svc_redeem(till, staff, v_kid, 2, wid, 0, 100, 'till-o2', ts), false, 'till pays ctr 2');
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 2, wid, 0, 100, 'adm-o3', ts, e), 'CODE_USED', 'till-used code at admin');
    perform tst.eq(tst.balance(payer), 600::bigint, 'payer 600 after the till payment');
    -- the same admin order id with another code -> ORDER_ALREADY_PAID
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 3, wid, 0, 300, 'adm-o1', ts, e), 'ORDER_ALREADY_PAID',
                     'admin order id reused');
    -- another admin may use the same order id
    perform tst.approved(public.wallet_svc_admin_receive(adm2, v_kid, 3, wid, 0, 50, 'adm-o1', ts, e), false, 'other admin, same order id');
    perform tst.eq(tst.balance(payer), 550::bigint, 'payer 550');

    -- (e) declines, none of which writes anything
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 4, wid, 7, 100, 'adm-e1', ts, e), 'WRONG_EVENT', 'eid <> 0');
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 4, wid, 3000000000, 100, 'adm-e1', ts, e), 'WRONG_EVENT', 'eid > int4');
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 4, wid, 0, 600, 'adm-e1', ts, e), 'INSUFFICIENT_FUNDS', 'insufficient');
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 4, wid, 0, 0, 'adm-e1', ts, e), 'AMOUNT_MISMATCH', 'amount 0');
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 4, wid, 0, 5001, 'adm-e1', ts, e), 'AMOUNT_MISMATCH', 'above max_payment');
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 4, gen_random_uuid(), 0, 100, 'adm-e1', ts, e), 'WALLET_FROZEN',
                     'key does not belong to the wid');
    perform tst.code(public.wallet_svc_admin_receive(adm, 999999999, 4, wid, 0, 100, 'adm-e1', ts, e), 'WALLET_FROZEN', 'unknown kid');
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 4, wid, 0, 100, 'bad order!', ts, e), 'BAD_REQUEST', 'bad order id');
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, -1, wid, 0, 100, 'adm-e1', ts, e), 'BAD_REQUEST', 'negative ctr');
    update wallet.wallets set status = 'frozen' where id = wid;
    perform tst.code(public.wallet_svc_admin_receive(adm, v_kid, 4, wid, 0, 100, 'adm-e1', ts, e), 'WALLET_FROZEN', 'frozen wallet');
    update wallet.wallets set status = 'active' where id = wid;
    perform tst.eq(tst.balance(payer), 550::bigint, 'declines: no debit');
    perform tst.eq((select count(*) from wallet.admin_receipts where ctr = 4 and kid = v_kid), 0::bigint, 'declines: no receipt');
    -- a payer with nothing at all
    kid_p := tst.mk_key(poor, 't15-poor');
    perform tst.code(public.wallet_svc_admin_receive(adm, kid_p, 1, tst.wallet_of(poor), 0, 100, 'adm-p1', ts, e),
                     'INSUFFICIENT_FUNDS', 'empty wallet');
    perform tst.eq((select count(*) from wallet.lot_spends s join wallet.lots l on l.id = s.lot_id
                     where l.wallet_id = tst.wallet_of(poor)), 0::bigint, 'empty wallet: no lot_spends');
end;
$$;

-- ---------------------------------------------------------------- (f) test token grants
do $$
declare
    off_u  uuid := tst.mk_user('00000015-0000-4000-8000-000000000021', 'off15@test');
    on_u   uuid := tst.mk_user('00000015-0000-4000-8000-000000000022', 'on15@test');
    old_u  uuid := tst.mk_user('00000015-0000-4000-8000-000000000023', 'old15@test');
    bare_u uuid := tst.mk_user('00000015-0000-4000-8000-000000000024', 'bare15@test');
    anon_u uuid := '00000015-0000-4000-8000-000000000025';
    lot    record;
    h      jsonb;
    n      int;
    v_users bigint;
begin
    insert into auth.users (id, email, is_anonymous) values (anon_u, null, true);

    -- switch off: a new wallet gets nothing
    perform tst.eq(tst.topup(off_u, 500), 500::bigint, 'off: plain top-up');
    perform tst.eq((select count(*) from wallet.lots where wallet_id = tst.wallet_of(off_u) and is_test), 0::bigint, 'off: no test lot');
    perform tst.eq(wallet_private.grant_test_tokens(tst.wallet_of(off_u)), false, 'off: grant_test_tokens refuses');
    perform tst.eq(wallet_private.grant_test_tokens_all(), 0, 'off: grant_test_tokens_all grants nothing');
    perform tst.eq(tst.topup(old_u, 700), 700::bigint, 'old_u has 700 real tokens');

    perform tst.cfg('test_tokens_enabled', 'true');

    -- switch on: a new wallet gets 10,000 in one is_test lot
    perform tst.mk_key(on_u, 't15-on');
    perform tst.eq(tst.balance(on_u), 10000::bigint, 'on: new wallet has 10,000');
    perform tst.eq((select count(*) from wallet.lots where wallet_id = tst.wallet_of(on_u)), 1::bigint, 'on: one lot');
    select * into lot from wallet.lots where wallet_id = tst.wallet_of(on_u);
    perform tst.eq(lot.is_test, true, 'on: lot is_test');
    perform tst.eq(lot.topup_id, null::uuid, 'on: lot has no top-up');
    perform tst.eq(lot.expires_at between now() + interval '12 months' - interval '1 minute' and now() + interval '12 months', true,
                   'on: 12-month expiry like any lot');
    perform tst.eq((select lot_id from wallet.test_grants where wallet_id = tst.wallet_of(on_u)), lot.id, 'on: test_grants row');
    perform tst.eq((select string_agg(le.account_type || ':' || le.amount, ',' order by le.amount)
                      from wallet.ledger_entries le join wallet.ledger_txns x on x.id = le.txn_id
                     where x.kind = 'test_grant' and x.ref_id = lot.id), 'test_funding:-10000,purse:10000',
                   'on: grant funded from test_funding');
    perform tst.eq((select count(*) from wallet.ledger_entries where account_type = 'gateway_clearing' and txn_id in
                     (select id from wallet.ledger_txns where kind = 'test_grant')), 0::bigint, 'never gateway_clearing');
    h := (select x from jsonb_array_elements(public.wallet_svc_get_wallet(on_u)->'history') x where x->>'type' = 'test_grant');
    perform tst.eq(h->>'label', 'Test tokens', 'history label Test tokens');
    perform tst.eq((h->>'amount')::bigint, 10000::bigint, 'history amount');
    perform tst.eq((public.wallet_svc_get_wallet(on_u)->>'balance')::bigint, 10000::bigint, 'get_wallet balance');
    perform tst.eq(wallet_private.grant_test_tokens(tst.wallet_of(on_u)), false, 'on: a second grant is refused');
    perform tst.eq(tst.balance(on_u), 10000::bigint, 'on: still 10,000');

    -- backfill: every non-anonymous user exactly once, wallets created where missing, balances kept
    v_users := (select count(*) from auth.users u where not u.is_anonymous
               and not exists (select 1 from wallet.test_grants g join wallet.wallets w on w.id = g.wallet_id where w.user_id = u.id));
    n := wallet_private.grant_test_tokens_all();
    perform tst.eq(n::bigint, v_users, 'backfill grants every user without a grant');
    perform tst.eq(tst.balance(old_u), 10700::bigint, 'backfill keeps the earlier balance');
    perform tst.eq(tst.balance(bare_u), 10000::bigint, 'backfill creates a missing wallet');
    perform tst.eq((select count(*) from wallet.wallets where user_id = anon_u), 0::bigint, 'anonymous users skipped');
    perform tst.eq((select count(*) from auth.users u where not u.is_anonymous
                     and (select count(*) from wallet.test_grants g join wallet.wallets w on w.id = g.wallet_id
                           where w.user_id = u.id) <> 1), 0::bigint, 'every user has exactly one grant');
    perform tst.eq(wallet_private.grant_test_tokens_all(), 0, 'backfill twice -> no second grant');
    perform tst.eq(tst.balance(old_u), 10700::bigint, 'second backfill changes nothing');

    perform tst.cfg('test_tokens_enabled', 'false');
end;
$$;

-- ---------------------------------------------------------------- (f2) grants at account creation (auth.users triggers)
do $$
declare
    new_u  uuid := '00000015-0000-4000-8000-000000000051';
    off_u  uuid := '00000015-0000-4000-8000-000000000052';
    anon_u uuid := '00000015-0000-4000-8000-000000000053';
    bad_u  uuid := '00000015-0000-4000-8000-000000000054';
begin
    -- switch off: a new account gets nothing (no wallet either)
    insert into auth.users (id, email, email_confirmed_at) values (off_u, 'trigoff15@test', now());
    perform tst.eq((select count(*) from wallet.wallets where user_id = off_u), 0::bigint, 'off: no wallet at sign-up');

    perform tst.cfg('test_tokens_enabled', 'true');
    -- switch on: 10,000 with no other action (even before the e-mail is confirmed)
    insert into auth.users (id, email) values (new_u, 'trignew15@test');
    perform tst.eq(tst.balance(new_u), 10000::bigint, 'on: new account has 10,000 at sign-up');
    perform tst.eq((select count(*) from wallet.test_grants g join wallet.wallets w on w.id = g.wallet_id where w.user_id = new_u),
                   1::bigint, 'on: one grant');
    -- anonymous: nothing until the account becomes a real one
    insert into auth.users (id, email, is_anonymous) values (anon_u, null, true);
    perform tst.eq((select count(*) from wallet.wallets where user_id = anon_u), 0::bigint, 'anonymous: no wallet');
    update auth.users set email = 'converted15@test', is_anonymous = false where id = anon_u;
    perform tst.eq(tst.balance(anon_u), 10000::bigint, 'converted anonymous account gets its grant');
    update auth.users set email = 'converted15b@test' where id = anon_u;
    perform tst.eq(tst.balance(anon_u), 10000::bigint, 'later updates grant nothing more');
    -- a failing grant never blocks sign-up
    perform tst.cfg('test_token_grant', '"not a number"');
    insert into auth.users (id, email) values (bad_u, 'trigbad15@test');
    perform tst.eq((select count(*) from auth.users where id = bad_u), 1::bigint, 'sign-up succeeds when the grant fails');
    perform tst.eq((select count(*) from wallet.wallets where user_id = bad_u), 0::bigint, 'failed grant left nothing behind');
    perform tst.cfg('test_token_grant', '10000');
    perform tst.cfg('test_tokens_enabled', 'false');
end;
$$;

-- ---------------------------------------------------------------- (g) test-funded spends never become real money
do $$
declare
    g      uuid := tst.mk_user('00000015-0000-4000-8000-000000000031', 'mixed15@test');
    hu     uuid := tst.mk_user('00000015-0000-4000-8000-000000000032', 'store15@test');
    staff  uuid := tst.mk_user('00000015-0000-4000-8000-000000000033', 'staff15g@test');
    adm    uuid := '0000000f-0000-4000-8000-000000000001';
    e      int  := tst.mk_event('t15g');
    org    uuid := tst.mk_org('Org 15g');
    v      uuid;
    till   uuid;
    v_kid  bigint;
    wid    uuid;
    hwid   uuid;
    test_lot uuid;
    real_lot uuid;
    ts     bigint := extract(epoch from now())::bigint;
    j      jsonb;
    pid    uuid;
    rid    uuid;
    o      uuid;
    t      uuid;
    s      jsonb;
begin
    v := tst.mk_vendor(e, org, 'Bar 15g');
    perform tst.mk_staff(staff, e, 'supervisor', org, null, '2468');
    till := tst.mk_till(staff, e, v, 't15g-till');

    -- g: 1,000 real (expires first) + 10,000 test (expires later)
    perform tst.eq(tst.topup(g, 1000), 1000::bigint, 'g: 1000 real');
    wid := tst.wallet_of(g);
    perform tst.cfg('test_tokens_enabled', 'true');
    perform tst.eq(wallet_private.grant_test_tokens(wid), true, 'g: granted');
    perform tst.cfg('test_tokens_enabled', 'false');
    test_lot := (select id from wallet.lots where wallet_id = wid and is_test);
    real_lot := (select id from wallet.lots where wallet_id = wid and not is_test);
    update wallet.lots set expires_at = now() + interval '4 months' where id = test_lot;
    update wallet.lots set expires_at = now() + interval '3 months' where id = real_lot;  -- real first (0009 aligns them)
    v_kid := tst.mk_key(g, 't15g-key');

    -- 4,000 at a till: 1,000 real + 3,000 test
    j := public.wallet_svc_redeem(till, staff, v_kid, 1, wid, 0, 4000, 'g-o1', ts);
    perform tst.approved(j, false, 'g pays 4000');
    pid := (j->>'payment_id')::uuid;
    perform tst.eq(tst.balance(g), 7000::bigint, 'g: 7000 left');
    perform tst.eq((select remaining from wallet.lots where id = real_lot), 0::bigint, 'real lot drawn first');
    perform tst.eq((select remaining from wallet.lots where id = test_lot), 7000::bigint, 'test lot drawn 3000');
    perform tst.eq(pg_temp.net('payment', pid, 'organizer_payable', org::text)
                   + pg_temp.net('test_reclass', pid, 'organizer_payable', org::text), 1000::bigint,
                   'organizer_payable gets only the real 1,000');
    perform tst.eq(pg_temp.net('test_reclass', pid, 'test_funding', 'ravers'), 3000::bigint, 'test_funding gets the test 3,000 back');
    perform tst.eq(pg_temp.net('test_grant', test_lot, 'test_funding', 'ravers')
                   + pg_temp.net('test_reclass', pid, 'test_funding', 'ravers'), -7000::bigint,
                   'test_funding net = only the test tokens still held');
    s := public.wallet_svc_settlement(adm, e);
    perform tst.eq((s->'totals'->>'gross')::bigint, 4000::bigint, 'settlement gross 4000');
    perform tst.eq((s->'totals'->>'test_funded')::bigint, 3000::bigint, 'settlement test_funded 3000');
    perform tst.eq((s->'totals'->>'net_collected')::bigint, 1000::bigint, 'settlement net counts real tokens only');
    perform tst.eq((s->'totals'->>'payable')::bigint, 1000::bigint, 'settlement payable 1000');

    -- reversal restores both lots and undoes the reclass
    j := public.wallet_svc_reverse_payment(till, staff, pid, '2468', 'test');
    perform tst.ok(j, 'g reversal');
    rid := (select id from wallet.reversals where payment_id = pid);
    perform tst.eq(tst.balance(g), 11000::bigint, 'g: 11000 back');
    perform tst.eq((select remaining from wallet.lots where id = real_lot), 1000::bigint, 'real lot restored');
    perform tst.eq((select remaining from wallet.lots where id = test_lot), 10000::bigint, 'test lot restored');
    perform tst.eq(pg_temp.net('payment', pid, 'organizer_payable', org::text)
                   + pg_temp.net('test_reclass', pid, 'organizer_payable', org::text)
                   + pg_temp.net('reversal', rid, 'organizer_payable', org::text)
                   + pg_temp.net('test_reclass', rid, 'organizer_payable', org::text), 0::bigint, 'organizer_payable back to 0');
    perform tst.eq(pg_temp.net('test_reclass', pid, 'test_funding', 'ravers')
                   + pg_temp.net('test_reclass', rid, 'test_funding', 'ravers'), 0::bigint, 'reclass undone');
    s := public.wallet_svc_settlement(adm, e);
    perform tst.eq((s->'totals'->>'test_funded')::bigint, 0::bigint, 'settlement: reversed payment not counted');
    perform tst.eq((s->'totals'->>'net_collected')::bigint, 0::bigint, 'settlement net 0 after reversal');

    -- a payment drawn only from real tokens posts no reclass
    update wallet.lots set expires_at = now() + interval '1 month' where id = real_lot;
    j := public.wallet_svc_redeem(till, staff, v_kid, 2, wid, 0, 500, 'g-o2', ts);
    perform tst.approved(j, false, 'g pays 500 real');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'test_reclass' and ref_id = (j->>'payment_id')::uuid),
                   0::bigint, 'real-only payment: no reclass');

    -- admin receipt from test tokens only: platform_revenue nets 0
    update wallet.lots set expires_at = now() + interval '5 months' where id = real_lot;
    j := public.wallet_svc_admin_receive(adm, v_kid, 3, wid, 0, 300, 'g-adm', ts, e);
    perform tst.approved(j, false, 'g admin receipt from test tokens');
    perform tst.eq(pg_temp.net('admin_receipt', (j->>'receipt_id')::uuid, 'platform_revenue', 'ravers')
                   + pg_temp.net('test_reclass', (j->>'receipt_id')::uuid, 'platform_revenue', 'ravers'), 0::bigint,
                   'test-funded admin receipt is no revenue');

    -- store order paid half with test tokens: store_revenue counts only the real part
    perform tst.eq(tst.topup(hu, 2500), 2500::bigint, 'hu: 2500 real');
    hwid := tst.wallet_of(hu);
    perform tst.cfg('test_tokens_enabled', 'true');
    perform tst.eq(wallet_private.grant_test_tokens(hwid), true, 'hu: granted');
    perform tst.cfg('test_tokens_enabled', 'false');
    -- one transaction, one now(): order the lots explicitly (real first)
    update wallet.lots set expires_at = now() + interval '4 months' where wallet_id = hwid and is_test;
    update wallet.lots set expires_at = now() + interval '3 months' where wallet_id = hwid and not is_test;
    o := pg_temp.mk_order(hu, 'sin-1', 4999);
    j := pg_temp.as_user(hu, format('select public.spend_tokens_for_order(%L)', o));
    perform tst.ok(j, 'hu pays SIN-1 with tokens');
    perform tst.eq(pg_temp.net('order', o, 'store_revenue', 'ravers') + pg_temp.net('test_reclass', o, 'store_revenue', 'ravers'),
                   2500::bigint, 'store_revenue counts only the real 2,500');
    perform tst.eq(pg_temp.net('test_reclass', o, 'test_funding', 'ravers'), 2499::bigint, 'test part 2,499 back to test_funding');
    -- a pass paid only with test tokens is no ticket revenue
    t := pg_temp.mk_ticket(hu, 'evt-void-frequency', 'p1', 799);
    perform tst.ok(pg_temp.as_user(hu, format('select public.spend_tokens_for_ticket(%L)', t)), 'hu pays a pass');
    perform tst.eq(pg_temp.net('ticket', t, 'ticket_revenue', 'ravers') + pg_temp.net('test_reclass', t, 'ticket_revenue', 'ravers'),
                   0::bigint, 'test-paid pass: ticket_revenue 0');
    -- idempotent replay of a paid order posts no second reclass
    perform tst.ok(pg_temp.as_user(hu, format('select public.spend_tokens_for_order(%L)', o)), 'order replay');
    perform tst.eq((select count(*) from wallet.ledger_txns where kind = 'test_reclass' and ref_id = o), 1::bigint, 'one reclass');

    -- an expiring test lot goes back to test_funding, not forfeited_revenue
    update wallet.lots set expires_at = now() - interval '1 second' where wallet_id = hwid and is_test;
    perform tst.eq(wallet_private.expire_lots(hwid), 1, 'test lot expired');
    perform tst.eq((select string_agg(le.account_type || ':' || le.amount, ',' order by le.amount)
                      from wallet.ledger_entries le join wallet.ledger_txns x on x.id = le.txn_id
                     where x.kind = 'forfeit' and x.ref_id = (select id from wallet.lots where wallet_id = hwid and is_test)),
                   'purse:-6702,test_funding:6702', 'test expiry returns to test_funding');
end;
$$;

-- ---------------------------------------------------------------- (h) the switch is left off
do $$
begin
    perform tst.eq((select value from wallet.app_config where key = 'test_tokens_enabled'), 'false'::jsonb, 'switch left off');
end;
$$;
