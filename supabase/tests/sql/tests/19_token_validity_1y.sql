-- Rave Tokens stay valid 1 year after the last load: new lots get 12 months, a new load extends the
-- wallet's older unexpired lots (never shortens, never revives an expired lot), other wallets untouched.
do $$
declare
    u     uuid := tst.mk_user('00000019-0000-4000-8000-000000000001', 'valid19@test');
    u2    uuid := tst.mk_user('00000019-0000-4000-8000-000000000002', 'valid19b@test');
    wid   uuid;
    wid2  uuid;
    old_l uuid;
    late  uuid;
    dead  uuid;
    other uuid;
    newest timestamptz;
begin
    perform tst.eq(wallet_private.cfg_int('token_lot_months'), 12::bigint, 'token_lot_months = 12');

    perform tst.topup(u, 500);
    wid := tst.wallet_of(u);
    select id into old_l from wallet.lots where wallet_id = wid;
    perform tst.eq((select abs(extract(epoch from (expires_at - (created_at + interval '12 months')))) < 5
                      from wallet.lots where id = old_l), true, 'a load is valid 12 months');

    -- pretend that load is older: it expires in 2 months
    update wallet.lots set expires_at = now() + interval '2 months' where id = old_l;
    -- a lot that already expired (not yet swept) and one valid beyond 12 months
    insert into wallet.lots (wallet_id, amount, remaining, expires_at, status)
    values (wid, 50, 50, now() - interval '1 day', 'open') returning id into dead;
    -- (inserting the expired lot must not extend anything: its expiry is in the past)
    perform tst.eq((select expires_at < now() + interval '3 months' from wallet.lots where id = old_l), true,
                   'an expired insert extends nothing');
    -- (inserted with a near expiry, then pushed out, so its own insert extends nothing past 2 months)
    insert into wallet.lots (wallet_id, amount, remaining, expires_at, status)
    values (wid, 10, 10, now() + interval '1 month', 'open') returning id into late;
    update wallet.lots set expires_at = now() + interval '20 months' where id = late;

    -- another wallet's lot must not move
    perform tst.topup(u2, 100);
    wid2 := tst.wallet_of(u2);
    select id into other from wallet.lots where wallet_id = wid2;
    update wallet.lots set expires_at = now() + interval '1 month' where id = other;

    -- new load
    perform tst.topup(u, 300);
    select max(expires_at) into newest from wallet.lots
     where wallet_id = wid and id not in (late, dead);
    perform tst.eq((select expires_at from wallet.lots where id = old_l) = newest, true,
                   'older lot extended to the new load''s expiry');
    perform tst.eq(abs(extract(epoch from (newest - (now() + interval '12 months')))) < 60, true,
                   'whole balance valid 12 months from the last load');
    perform tst.eq((select expires_at > now() + interval '19 months' from wallet.lots where id = late), true,
                   'a later expiry is never shortened');
    perform tst.eq((select expires_at < now() from wallet.lots where id = dead), true, 'an expired lot is not revived');
    perform tst.eq((select expires_at < now() + interval '2 months' from wallet.lots where id = other), true,
                   'another wallet is untouched');
    perform tst.eq(wallet_private.lot_balance(wid), 810::bigint, 'balance = 500 + 300 + 10 (expired 50 excluded)');

    -- tidy up the hand-made lots so the ledger drift check stays clean for later tests
    delete from wallet.lots where id in (late, dead);
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'no drift');
end $$;
