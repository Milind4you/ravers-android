-- Ledger invariants: append-only, balanced at commit (checked here with SET CONSTRAINTS IMMEDIATE;
-- concurrency.sh also checks real commits), lots <-> ledger drift.
do $$
declare
    v_txn   uuid;
    v_entry bigint;
    v_state text;
    v_ok    boolean;
begin
    select le.txn_id, le.id into v_txn, v_entry from wallet.ledger_entries le order by le.id limit 1;
    perform tst.eq(v_txn is not null, true, 'ledger has rows from earlier tests');

    v_ok := false;
    begin
        update wallet.ledger_entries set amount = amount * 2 where id = v_entry;
    exception when others then
        get stacked diagnostics v_state = returned_sqlstate;
        v_ok := v_state = '42501' and sqlerrm like '%append-only%';
    end;
    perform tst.eq(v_ok, true, 'UPDATE ledger_entries rejected');

    v_ok := false;
    begin
        delete from wallet.ledger_entries where id = v_entry;
    exception when others then v_ok := sqlerrm like '%append-only%';
    end;
    perform tst.eq(v_ok, true, 'DELETE ledger_entries rejected');

    v_ok := false;
    begin
        update wallet.ledger_txns set kind = 'adjustment' where id = v_txn;
    exception when others then v_ok := sqlerrm like '%append-only%';
    end;
    perform tst.eq(v_ok, true, 'UPDATE ledger_txns rejected');

    v_ok := false;
    begin
        delete from wallet.ledger_txns where id = v_txn;
    exception when others then v_ok := sqlerrm like '%append-only%';
    end;
    perform tst.eq(v_ok, true, 'DELETE ledger_txns rejected');

    v_ok := false;
    begin
        truncate wallet.ledger_entries;
    exception when others then v_ok := sqlerrm like '%append-only%';
    end;
    perform tst.eq(v_ok, true, 'TRUNCATE ledger_entries rejected');

    v_ok := false;
    begin
        truncate wallet.ledger_txns cascade;
    exception when others then v_ok := sqlerrm like '%append-only%';
    end;
    perform tst.eq(v_ok, true, 'TRUNCATE ledger_txns rejected');

    -- unbalanced txn: rejected when the deferred trigger fires
    v_ok := false;
    begin
        insert into wallet.ledger_txns (kind) values ('adjustment') returning id into v_txn;
        insert into wallet.ledger_entries (txn_id, account_type, account_id, amount) values
            (v_txn, 'platform_fee', 'ravers', 10), (v_txn, 'payout_clearing', 'ravers', -9);
        set constraints all immediate;
    exception when others then
        get stacked diagnostics v_state = returned_sqlstate;
        v_ok := v_state = '23514' and sqlerrm like '%unbalanced%';
    end;
    perform tst.eq(v_ok, true, 'unbalanced txn (+10/-9) rejected');
    set constraints all deferred;

    -- txn without entries
    v_ok := false;
    begin
        insert into wallet.ledger_txns (kind) values ('adjustment');
        set constraints all immediate;
    exception when others then v_ok := sqlerrm like '%unbalanced%';
    end;
    perform tst.eq(v_ok, true, 'txn with no entries rejected');
    set constraints all deferred;

    -- zero-amount entries are refused by CHECK
    v_ok := false;
    begin
        insert into wallet.ledger_txns (kind) values ('adjustment') returning id into v_txn;
        insert into wallet.ledger_entries (txn_id, account_type, account_id, amount) values (v_txn, 'platform_fee', 'ravers', 0);
    exception when check_violation then v_ok := true;
    end;
    perform tst.eq(v_ok, true, 'zero-amount entry rejected');

    -- unknown account type refused
    v_ok := false;
    begin
        insert into wallet.ledger_txns (kind) values ('adjustment') returning id into v_txn;
        insert into wallet.ledger_entries (txn_id, account_type, account_id, amount) values
            (v_txn, 'cash', 'ravers', 1), (v_txn, 'platform_fee', 'ravers', -1);
    exception when check_violation then v_ok := true;
    end;
    perform tst.eq(v_ok, true, 'unknown account type rejected');

    -- a lot can never go negative, even for the owner
    v_ok := false;
    begin
        update wallet.lots set remaining = -1 where id = (select id from wallet.lots order by created_at limit 1);
    exception when check_violation then v_ok := true;
    end;
    perform tst.eq(v_ok, true, 'negative lot remaining rejected by CHECK');

    -- drift view catches a lot changed outside the ledger
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'no drift');
    begin
        update wallet.lots set remaining = remaining + 1
         where id = (select id from wallet.lots where status = 'open' and remaining < amount order by created_at limit 1);
        perform tst.eq((select count(*) from wallet_private.balance_drift), 1::bigint, 'drift detected');
        raise exception using errcode = 'RVR99';
    exception when sqlstate 'RVR99' then null;
    end;
    perform tst.eq((select count(*) from wallet_private.balance_drift), 0::bigint, 'drift rolled back');

    -- every txn sums to 0 and has >= 2 entries
    perform tst.eq((select count(*) from (select t.id from wallet.ledger_txns t join wallet.ledger_entries e on e.txn_id = t.id
                                           group by t.id having sum(e.amount) <> 0 or count(*) < 2) x), 0::bigint, 'all txns balanced');
    -- whole ledger sums to 0
    perform tst.eq((select coalesce(sum(amount), 0) from wallet.ledger_entries), 0::numeric, 'ledger total is 0');
    -- open lots (plus any legacy purse) equal the ledger purse total
    perform tst.eq((select coalesce(sum(balance), 0) from wallet.purses)
                   + (select coalesce(sum(remaining), 0) from wallet.lots where status = 'open'),
                   (select coalesce(sum(amount), 0) from wallet.ledger_entries where account_type = 'purse'), 'purse totals reconcile');
    -- top-ups in (+ test tokens out of test_funding) = purses + organizer payable + forfeited + store / ticket /
    -- platform revenue
    perform tst.eq((select -coalesce(sum(amount), 0) from wallet.ledger_entries where account_type in ('gateway_clearing', 'test_funding')),
                   (select coalesce(sum(amount), 0) from wallet.ledger_entries
                     where account_type in ('purse', 'organizer_payable', 'forfeited_revenue', 'store_revenue', 'ticket_revenue',
                                            'platform_revenue')),
                   'money in = money held');
    perform tst.eq((select coalesce(sum(amount), 0) from wallet.topups where status = 'credited'),
                   (select -coalesce(sum(amount), 0) from wallet.ledger_entries where account_type = 'gateway_clearing'),
                   'credited top-ups = gateway_clearing');
end;
$$;
