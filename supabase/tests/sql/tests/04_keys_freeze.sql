-- register_key, key_for_verify, freeze / unfreeze.
do $$
declare
    u      uuid := tst.mk_user('00000004-0000-4000-8000-000000000001', 'keys4@test');
    other  uuid := tst.mk_user('00000004-0000-4000-8000-000000000002', 'keys4b@test');
    staff  uuid := tst.mk_user('00000004-0000-4000-8000-000000000003', 'staff4@test');
    orgu   uuid := tst.mk_user('00000004-0000-4000-8000-000000000004', 'org4@test');
    adm    uuid := tst.mk_user('00000004-0000-4000-8000-000000000005', 'admin4@test');
    nobody uuid := '00000004-0000-4000-8000-0000000000ff';
    e      int  := tst.mk_event('t04');
    org    uuid := tst.mk_org('Org 04');
    v      uuid;
    t      uuid;
    j      jsonb;
    v_kid  bigint;
    v_first bigint;
    v_second bigint;
    v_wid  uuid;
    v_new  bigint;
    ts     bigint := extract(epoch from now())::bigint;
    i      int;
    n      int;
begin
    v := tst.mk_vendor(e, org, 'Bar 04');
    perform tst.mk_staff(staff, e, 'staff', null, v);
    perform tst.mk_staff(orgu, e, 'organizer', org);
    insert into wallet.admins (user_id) values (adm);
    t := tst.mk_till(staff, e, v, 't04-till');

    -- validation
    perform tst.code(public.wallet_svc_register_key(u, decode('04' || repeat('00', 63), 'hex'), 'android'), 'BAD_REQUEST', '64-byte key');
    perform tst.code(public.wallet_svc_register_key(u, decode('05' || repeat('00', 64), 'hex'), 'android'), 'BAD_REQUEST', 'not uncompressed');
    perform tst.code(public.wallet_svc_register_key(u, tst.pubkey('k4-x'), 'windows'), 'BAD_REQUEST', 'bad platform');
    perform tst.code(public.wallet_svc_register_key(nobody, tst.pubkey('k4-x'), 'android'), 'UNAUTHENTICATED', 'unknown user');
    perform tst.eq(tst.wallet_of(u), null::uuid, 'declines created no wallet');

    -- first key creates the wallet
    j := public.wallet_svc_register_key(u, tst.pubkey('k4-1'), 'android');
    perform tst.ok(j, 'register first key');
    v_first := (j->>'kid')::bigint;
    v_wid := (j->>'wallet_id')::uuid;
    perform tst.eq(tst.wallet_of(u), v_wid, 'wallet created');
    -- idempotent
    j := public.wallet_svc_register_key(u, tst.pubkey('k4-1'), 'android');
    perform tst.eq((j->>'kid')::bigint, v_first, 'same key same user -> same kid');
    perform tst.eq((j->>'wallet_id')::uuid, v_wid, 'same wallet');
    perform tst.eq((select count(*) from wallet.device_keys where wallet_id = v_wid), 1::bigint, 'no duplicate key row');
    -- another user presenting the same public key
    perform tst.eq(tst.wallet_of(other), null::uuid, 'other has no wallet yet');
    perform tst.code(public.wallet_svc_register_key(other, tst.pubkey('k4-1'), 'android'), 'FORBIDDEN', 'foreign key reuse');
    -- regression: the decline must not leave a wallet behind
    perform tst.eq(tst.wallet_of(other), null::uuid, 'FORBIDDEN decline created no wallet');

    -- key_for_verify
    j := public.wallet_svc_key_for_verify(v_first);
    perform tst.ok(j, 'key_for_verify');
    perform tst.eq(decode(j->>'public_key_b64', 'base64'), tst.pubkey('k4-1'), 'key_for_verify key round-trips');
    perform tst.eq(position(E'\n' in j->>'public_key_b64'), 0, 'base64 has no line breaks');
    perform tst.eq(length(j->>'public_key_b64'), 88, 'base64 of 65 bytes, padded');
    perform tst.eq((j->>'wallet_id')::uuid, v_wid, 'key_for_verify wallet');
    perform tst.eq(j->>'status', 'active', 'key_for_verify status');
    perform tst.code(public.wallet_svc_key_for_verify(987654321), 'WALLET_FROZEN', 'key_for_verify missing');

    -- 6th key revokes the oldest
    for i in 2..5 loop
        perform tst.ok(public.wallet_svc_register_key(u, tst.pubkey('k4-' || i), case when i % 2 = 0 then 'ios' else 'android' end), 'key ' || i);
    end loop;
    perform tst.eq((select count(*) from wallet.device_keys where wallet_id = v_wid and status = 'active'), 5::bigint, '5 active keys');
    j := public.wallet_svc_register_key(u, tst.pubkey('k4-6'), 'android');
    perform tst.ok(j, 'key 6');
    perform tst.eq((select count(*) from wallet.device_keys where wallet_id = v_wid and status = 'active'), 5::bigint, 'still 5 active');
    perform tst.eq((select status from wallet.device_keys where kid = v_first), 'revoked', 'oldest key revoked');
    perform tst.eq((select status from wallet.device_keys where kid = (j->>'kid')::bigint), 'active', 'newest active');
    select min(kid) into v_second from wallet.device_keys where wallet_id = v_wid and status = 'active';
    perform tst.ok(public.wallet_svc_register_key(u, tst.pubkey('k4-7'), 'android'), 'key 7');
    perform tst.eq((select status from wallet.device_keys where kid = v_second), 'revoked', 'next oldest revoked by key 7');
    -- replaying an active key does not revoke anything
    perform tst.ok(public.wallet_svc_register_key(u, tst.pubkey('k4-7'), 'android'), 'key 7 replay');
    perform tst.eq((select count(*) from wallet.device_keys where wallet_id = v_wid and status = 'active'), 5::bigint, 'replay keeps 5');
    -- a revoked key is never reactivated
    perform tst.code(public.wallet_svc_register_key(u, tst.pubkey('k4-1'), 'android'), 'FORBIDDEN', 'revoked key re-register');
    perform tst.eq((select status from wallet.device_keys where kid = v_first), 'revoked', 'still revoked');
    -- revoked key cannot pay
    perform tst.eq(tst.topup(u, e, 1000), 1000::bigint, 'topup');
    perform tst.code(public.wallet_svc_redeem(t, staff, v_first, 1, v_wid, e, 10, 'k1', ts), 'WALLET_FROZEN', 'revoked key cannot pay');
    j := public.wallet_svc_key_for_verify(v_first);
    perform tst.eq(j->>'status', 'revoked', 'key_for_verify reports revoked');

    select max(kid) into v_kid from wallet.device_keys where wallet_id = v_wid and status = 'active';
    perform tst.approved(public.wallet_svc_redeem(t, staff, v_kid, 1, v_wid, e, 100, 'k2', ts), false, 'active key pays');

    -- freeze: actor must be admin or an organizer
    perform tst.code(public.wallet_svc_freeze_wallet(staff, v_wid, 'nope'), 'FORBIDDEN', 'staff cannot freeze');
    perform tst.code(public.wallet_svc_freeze_wallet(other, v_wid, 'nope'), 'FORBIDDEN', 'random user cannot freeze');
    perform tst.code(public.wallet_svc_freeze_wallet(orgu, gen_random_uuid(), 'x'), 'NOT_FOUND', 'freeze unknown wallet');
    j := public.wallet_svc_freeze_wallet(orgu, v_wid, 'lost phone');
    perform tst.ok(j, 'organizer freezes');
    perform tst.eq(j->>'status', 'frozen', 'freeze status');
    perform tst.eq((select status from wallet.wallets where id = v_wid), 'frozen', 'wallet frozen');
    perform tst.eq((select frozen_reason from wallet.wallets where id = v_wid), 'lost phone', 'frozen_reason');
    perform tst.eq((select count(*) from wallet.device_keys where wallet_id = v_wid and status = 'active'), 0::bigint, 'all keys revoked');
    perform tst.eq(exists (select 1 from wallet.alerts where kind = 'wallet_frozen' and subject = v_wid::text), true, 'freeze alert');
    -- immediately WALLET_FROZEN, even for a replay of an approved code
    perform tst.code(public.wallet_svc_redeem(t, staff, v_kid, 2, v_wid, e, 10, 'k3', ts), 'WALLET_FROZEN', 'frozen: new payment');
    perform tst.code(public.wallet_svc_redeem(t, staff, v_kid, 1, v_wid, e, 100, 'k2', ts), 'WALLET_FROZEN', 'frozen: replay');
    perform tst.eq(tst.balance(u, e), 900::bigint, 'frozen: nothing debited');
    perform tst.code(public.wallet_svc_create_topup(u, e, 500, 'dummy', 'dummy_order_t04_frozen'), 'WALLET_FROZEN', 'frozen: no top-up');
    perform tst.code(public.wallet_svc_register_key(u, tst.pubkey('k4-8'), 'android'), 'WALLET_FROZEN', 'frozen: no new key');
    perform tst.eq(public.wallet_svc_get_wallet(u)->>'status', 'frozen', 'get_wallet shows frozen');
    -- freezing twice is fine
    perform tst.ok(public.wallet_svc_freeze_wallet(adm, v_wid, 'again'), 'admin re-freeze');

    -- unfreeze: keys stay revoked
    perform tst.code(public.wallet_svc_unfreeze_wallet(staff, v_wid, 'x'), 'FORBIDDEN', 'staff cannot unfreeze');
    j := public.wallet_svc_unfreeze_wallet(adm, v_wid, 'found phone');
    perform tst.ok(j, 'admin unfreezes');
    perform tst.eq(j->>'status', 'active', 'unfreeze status');
    perform tst.eq((select count(*) from wallet.device_keys where wallet_id = v_wid and status = 'active'), 0::bigint, 'keys stay revoked');
    perform tst.eq(exists (select 1 from wallet.alerts where kind = 'wallet_unfrozen' and subject = v_wid::text), true, 'unfreeze alert');
    perform tst.code(public.wallet_svc_redeem(t, staff, v_kid, 3, v_wid, e, 10, 'k4', ts), 'WALLET_FROZEN', 'old key still refused');
    perform tst.code(public.wallet_svc_register_key(u, tst.pubkey('k4-7'), 'android'), 'FORBIDDEN', 'old key cannot be re-registered');
    v_new := tst.mk_key(u, 'k4-9');
    perform tst.approved(public.wallet_svc_redeem(t, staff, v_new, 1, v_wid, e, 10, 'k5', ts), false, 'new key pays after unfreeze');
    perform tst.eq(tst.balance(u, e), 890::bigint, 'balance 890');
    perform tst.ok(public.wallet_svc_create_topup(u, e, 500, 'dummy', 'dummy_order_t04_after'), 'top-up after unfreeze');
end;
$$;
