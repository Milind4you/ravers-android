-- Deleting an auth user (delete_my_account) must not be blocked by a wallet; the wallet is anonymised, ledger intact.
do $$
declare
    u   uuid := tst.mk_user('00000011-0000-4000-8000-000000000001', 'delete1@test');
    e   int  := tst.mk_event('t11-live');
    w   uuid;
    k   bigint;
    n_entries bigint;
begin
    perform tst.topup(u, 700);
    k := tst.mk_key(u, 't11-key');
    w := tst.wallet_of(u);
    select count(*) into n_entries from wallet.ledger_entries;

    delete from auth.users where id = u;   -- what delete_my_account() ends with

    perform tst.eq((select user_id from wallet.wallets where id = w), null::uuid, 'wallet anonymised (user_id null)');
    perform tst.eq((select sum(remaining) from wallet.lots where wallet_id = w and status = 'open'), 700::numeric,
                   'lot kept (expires on schedule)');
    perform tst.eq((select count(*) from wallet.ledger_entries), n_entries, 'ledger untouched');
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'no drift after deletion');
    perform tst.eq((public.wallet_svc_get_wallet(u)->'wallet_id'), 'null'::jsonb, 'deleted user has no wallet');
end $$;
