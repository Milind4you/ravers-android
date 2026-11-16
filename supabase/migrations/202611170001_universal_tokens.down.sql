-- Reverses 202611170001_universal_tokens.sql. Lot balances go back to per-event purses (the
-- latest-ending purse the migration closed for that wallet) via adjustment txns; exactly the purses
-- the migration closed (migrated_to_lots) are reopened. Refuses if a null-eid top-up or a store/ticket
-- revenue ledger entry exists (they cannot be represented in the old schema).

do $$
declare
    r record;
    v_eid int;
begin
    if exists (select 1 from wallet.topups where eid is null) then
        raise exception 'cannot reverse: topups without an event exist';
    end if;
    if exists (select 1 from wallet.ledger_entries where account_type in ('store_revenue', 'ticket_revenue')) then
        raise exception 'cannot reverse: store_revenue/ticket_revenue ledger entries exist';
    end if;

    for r in
        select l.wallet_id, sum(l.remaining)::bigint as total
          from wallet.lots l
         where l.status = 'open' and l.remaining > 0
         group by l.wallet_id
    loop
        select pu.eid into v_eid
          from wallet.purses pu
          join wallet.events ev on ev.eid = pu.eid
         where pu.wallet_id = r.wallet_id and pu.migrated_to_lots
         order by ev.ends_at desc, pu.eid desc
         limit 1;
        if v_eid is null then
            raise exception 'cannot reverse: wallet % has lot balance but no purse closed by the migration to return it to', r.wallet_id;
        end if;
        perform wallet_private.ledger_post('adjustment', null, v_eid,
            'purse', r.wallet_id::text, 'purse', wallet_private.purse_account(r.wallet_id, v_eid), r.total);
        update wallet.purses set balance = balance + r.total
         where wallet_id = r.wallet_id and eid = v_eid;
    end loop;

    update wallet.purses set status = 'open' where migrated_to_lots;
end;
$$;

alter table wallet.purses drop column migrated_to_lots;

-- The legacy-only view (as created by 202611050001_wallet_core).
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
         where e.account_type = 'purse'
         group by e.account_id
       ) l
    on l.account_id = p.wallet_id::text || ':' || p.eid::text
 where coalesce(p.balance, 0) <> coalesce(l.ledger_balance, 0);

drop function if exists wallet_private.migrate_purses_to_lots();

drop table wallet.catalog_prices;
drop table wallet.lot_spends;
drop table wallet.lots;

delete from wallet.app_config where key = 'token_lot_months';

alter table wallet.ledger_entries drop constraint ledger_entries_account_type_check;
alter table wallet.ledger_entries add constraint ledger_entries_account_type_check check (account_type in
    ('purse', 'organizer_payable', 'gateway_clearing', 'forfeited_revenue', 'platform_fee', 'payout_clearing'));

alter table wallet.topups alter column eid set not null;
