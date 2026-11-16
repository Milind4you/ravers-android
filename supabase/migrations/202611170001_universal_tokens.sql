-- Universal Rave Tokens, step 1: lots schema + balance migration (docs/superpowers/specs/2026-11-16-universal-rave-tokens-design.md).
-- Adds wallet.lots / lot_spends / catalog_prices, widens the ledger account types, makes topups.eid
-- nullable, rewrites balance_drift per wallet, and moves every open per-event purse balance into one
-- lot per wallet (ledger '<wallet_id>:<eid>' -> '<wallet_id>').
-- No 202611050002 function is changed here. Reverse with 202611170001_universal_tokens.down.sql.

-- ---------------------------------------------------------------------------
-- Tables
-- ---------------------------------------------------------------------------

create table wallet.lots (
    id         uuid primary key default gen_random_uuid(),
    wallet_id  uuid not null references wallet.wallets (id),
    topup_id   uuid null unique references wallet.topups (id),  -- null for migrated purse balances
    amount     bigint not null check (amount > 0),
    remaining  bigint not null check (remaining >= 0),
    expires_at timestamptz not null,
    status     text not null default 'open' check (status in ('open', 'expired')),
    created_at timestamptz not null default now(),
    constraint lots_remaining_le_amount check (remaining <= amount)
);
create index lots_wallet_status_expiry_idx on wallet.lots (wallet_id, status, expires_at);

create table wallet.lot_spends (
    id         bigint generated always as identity primary key,
    lot_id     uuid not null references wallet.lots (id),
    kind       text not null check (kind in ('payment', 'order', 'ticket', 'reversal')),
    ref_id     uuid,
    amount     bigint not null check (amount <> 0),
    created_at timestamptz not null default now()
);
create index lot_spends_lot_idx on wallet.lot_spends (lot_id);
create index lot_spends_ref_idx on wallet.lot_spends (kind, ref_id);

create table wallet.catalog_prices (
    kind  text not null check (kind in ('product', 'pass')),
    ref   text not null,
    price bigint not null check (price > 0),
    primary key (kind, ref)
);

alter table wallet.lots           enable row level security;
alter table wallet.lot_spends     enable row level security;
alter table wallet.catalog_prices enable row level security;

revoke all on wallet.lots, wallet.lot_spends, wallet.catalog_prices from public, anon, authenticated, service_role;
revoke all on sequence wallet.lot_spends_id_seq from public, anon, authenticated, service_role;
grant select on wallet.lots, wallet.lot_spends, wallet.catalog_prices to service_role;

insert into wallet.app_config (key, value) values ('token_lot_months', '3'::jsonb);

-- Top-ups no longer belong to an event.
alter table wallet.topups alter column eid drop not null;

-- New ledger accounts: merch revenue and token-paid pass revenue.
alter table wallet.ledger_entries drop constraint ledger_entries_account_type_check;
alter table wallet.ledger_entries add constraint ledger_entries_account_type_check check (account_type in
    ('purse', 'organizer_payable', 'gateway_clearing', 'forfeited_revenue', 'platform_fee', 'payout_clearing',
     'store_revenue', 'ticket_revenue'));

-- ---------------------------------------------------------------------------
-- Drift: universal purses ('<wallet_id>': open lots vs ledger) plus the legacy per-event purses
-- ('<wallet_id>:<eid>': purses.balance vs ledger). Must stay empty.
-- ---------------------------------------------------------------------------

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
         where e.account_type = 'purse' and position(':' in e.account_id) > 0
         group by e.account_id
       ) l
    on l.account_id = p.wallet_id::text || ':' || p.eid::text
 where coalesce(p.balance, 0) <> coalesce(l.ledger_balance, 0)
union all
select coalesce(w.id::text, l.account_id) as account_id,
       w.id as wallet_id,
       null::int as eid,
       coalesce(w.lot_balance, 0)::bigint as balance,
       coalesce(l.ledger_balance, 0) as ledger_balance
  from (
        select x.id, coalesce(sum(lt.remaining) filter (where lt.status = 'open'), 0)::bigint as lot_balance
          from wallet.wallets x
          left join wallet.lots lt on lt.wallet_id = x.id
         group by x.id
       ) w
  full join (
        select e.account_id, sum(e.amount)::bigint as ledger_balance
          from wallet.ledger_entries e
         where e.account_type = 'purse' and position(':' in e.account_id) = 0
         group by e.account_id
       ) l
    on l.account_id = w.id::text
 where coalesce(w.lot_balance, 0) <> coalesce(l.ledger_balance, 0);

-- ---------------------------------------------------------------------------
-- Data move. Idempotent: purses already closed with balance 0 are untouched; repeat calls add
-- to the wallet's open migrated lot (topup_id null) when one exists. Returns lots created/updated.
-- ---------------------------------------------------------------------------

create function wallet_private.migrate_purses_to_lots()
returns int
language plpgsql
security definer
set search_path = ''
as $$
declare
    w       record;
    p       record;
    v_total bigint;
    v_lot   uuid;
    v_n     int := 0;
begin
    for w in
        select distinct pu.wallet_id
          from wallet.purses pu
         where pu.status = 'open' and pu.balance > 0
         order by pu.wallet_id
    loop
        v_total := 0;
        for p in
            select pu.eid, pu.balance
              from wallet.purses pu
             where pu.wallet_id = w.wallet_id and pu.status = 'open' and pu.balance > 0
             order by pu.eid
               for update
        loop
            perform wallet_private.ledger_post('adjustment', null, p.eid,
                'purse', wallet_private.purse_account(w.wallet_id, p.eid),
                'purse', w.wallet_id::text, p.balance);
            update wallet.purses
               set balance = 0, status = 'closed'
             where wallet_id = w.wallet_id and eid = p.eid;
            v_total := v_total + p.balance;
        end loop;

        if v_total > 0 then
            select l.id into v_lot
              from wallet.lots l
             where l.wallet_id = w.wallet_id and l.topup_id is null and l.status = 'open'
             order by l.created_at
             limit 1
               for update;
            if found then
                update wallet.lots set amount = amount + v_total, remaining = remaining + v_total where id = v_lot;
            else
                insert into wallet.lots (wallet_id, topup_id, amount, remaining, expires_at)
                values (w.wallet_id, null, v_total, v_total,
                        now() + make_interval(months => wallet_private.cfg_int('token_lot_months')::int));
            end if;
            v_n := v_n + 1;
        end if;
    end loop;
    return v_n;
end;
$$;

revoke all on function wallet_private.migrate_purses_to_lots() from public, anon, authenticated, service_role;
grant execute on function wallet_private.migrate_purses_to_lots() to service_role;

select wallet_private.migrate_purses_to_lots();
