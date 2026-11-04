-- Wallet phase 1: core schema (docs/wallet/CONTRACT.md section 2).
-- Creates schemas wallet + wallet_private, every table, RLS, grants and the ledger invariants.
-- Nothing existing is altered. Reverse with 202611050001_wallet_core.down.sql.
-- Money is integer tokens (bigint). 1 token = 1 INR. No floats anywhere.

create schema wallet;
create schema wallet_private;

revoke all on schema wallet from public;
revoke all on schema wallet_private from public;

-- ---------------------------------------------------------------------------
-- wallet.* tables
-- ---------------------------------------------------------------------------

create table wallet.app_config (
    key   text primary key,
    value jsonb not null
);

insert into wallet.app_config (key, value) values
    ('wallet_enabled',      'false'::jsonb),
    ('wallet_beta_users',   '[]'::jsonb),
    ('min_topup',           '100'::jsonb),
    ('max_topup',           '10000'::jsonb),
    ('max_payment',         '5000'::jsonb),
    ('close_grace_minutes', '120'::jsonb),
    ('redeem_rate_per_min', '60'::jsonb),
    ('platform_fee_bps',    '0'::jsonb),
    ('qr_max_age_s',        '180'::jsonb),
    ('qr_max_future_s',     '60'::jsonb);

create table wallet.admins (
    user_id uuid primary key references auth.users (id) on delete cascade
);

create table wallet.events (
    eid              int generated always as identity primary key,
    event_ref        text not null unique,
    name             text not null,
    starts_at        timestamptz not null,
    ends_at          timestamptz not null,
    status           text not null default 'open' check (status in ('open', 'closed')),
    platform_fee_bps int null check (platform_fee_bps between 0 and 10000),
    closed_at        timestamptz,
    constraint events_ends_after_starts check (ends_at > starts_at)
);

create table wallet.organizers (
    id         uuid primary key default gen_random_uuid(),
    name       text not null,
    payout_ref text
);

create table wallet.vendors (
    id           uuid primary key default gen_random_uuid(),
    eid          int not null references wallet.events (eid),
    organizer_id uuid not null references wallet.organizers (id),
    name         text not null,
    status       text not null default 'active' check (status in ('active', 'disabled'))
);
create index vendors_eid_idx on wallet.vendors (eid);
create index vendors_organizer_idx on wallet.vendors (organizer_id);

create table wallet.menu_items (
    id        uuid primary key default gen_random_uuid(),
    vendor_id uuid not null references wallet.vendors (id),
    name      text not null,
    price     bigint not null check (price > 0),
    sort      int not null default 0,
    active    boolean not null default true
);
create index menu_items_vendor_idx on wallet.menu_items (vendor_id);

create table wallet.staff (
    user_id      uuid not null references auth.users (id) on delete cascade,
    eid          int not null references wallet.events (eid),
    role         text not null check (role in ('staff', 'supervisor', 'organizer')),
    organizer_id uuid null references wallet.organizers (id),
    vendor_id    uuid null references wallet.vendors (id),
    pin_hash     text null,
    primary key (user_id, eid),
    -- An organizer row must name its organizer: a NULL here would read as "every organizer"
    -- in settlement and reversal scoping.
    constraint staff_organizer_has_org check (role <> 'organizer' or organizer_id is not null)
);
create index staff_eid_idx on wallet.staff (eid);

create table wallet.tills (
    id            uuid primary key default gen_random_uuid(),
    device_id     text not null unique,
    public_key    bytea not null check (octet_length(public_key) = 65),
    eid           int not null references wallet.events (eid),
    vendor_id     uuid not null references wallet.vendors (id),
    status        text not null default 'active' check (status in ('active', 'disabled')),
    registered_by uuid null references auth.users (id) on delete set null,
    created_at    timestamptz not null default now()
);
create index tills_eid_idx on wallet.tills (eid);

create table wallet.wallets (
    id            uuid primary key default gen_random_uuid(),
    user_id       uuid null unique references auth.users (id) on delete set null,  -- account deletion anonymises the wallet; ledger stays intact
    status        text not null default 'active' check (status in ('active', 'frozen')),
    frozen_reason text,
    created_at    timestamptz not null default now()
);

create table wallet.purses (
    wallet_id uuid not null references wallet.wallets (id),
    eid       int not null references wallet.events (eid),
    balance   bigint not null default 0 check (balance >= 0),
    status    text not null default 'open' check (status in ('open', 'closed')),
    forfeited bigint not null default 0 check (forfeited >= 0),
    primary key (wallet_id, eid)
);
create index purses_eid_idx on wallet.purses (eid);

create table wallet.device_keys (
    kid        bigint generated always as identity primary key,
    wallet_id  uuid not null references wallet.wallets (id),
    public_key bytea not null unique check (octet_length(public_key) = 65),
    platform   text not null check (platform in ('android', 'ios')),
    attested   boolean not null default false,
    offline_ok boolean not null default false,
    status     text not null default 'active' check (status in ('active', 'revoked')),
    created_at timestamptz not null default now()
);
create index device_keys_wallet_idx on wallet.device_keys (wallet_id);

create table wallet.topups (
    id                 uuid primary key default gen_random_uuid(),
    wallet_id          uuid not null references wallet.wallets (id),
    eid                int not null references wallet.events (eid),
    amount             bigint not null check (amount > 0),
    gateway            text not null,
    gateway_order_id   text not null unique,
    gateway_payment_id text null unique,
    status             text not null default 'created' check (status in ('created', 'credited', 'failed')),
    created_at         timestamptz not null default now(),
    credited_at        timestamptz
);
create index topups_wallet_idx on wallet.topups (wallet_id);

create table wallet.payments (
    id            uuid primary key default gen_random_uuid(),
    kid           bigint not null references wallet.device_keys (kid),
    ctr           bigint not null,
    wallet_id     uuid not null references wallet.wallets (id),
    eid           int not null references wallet.events (eid),
    vendor_id     uuid not null references wallet.vendors (id),
    organizer_id  uuid not null references wallet.organizers (id),
    till_id       uuid not null references wallet.tills (id),
    staff_user    uuid,
    order_id      text not null,
    amount        bigint not null check (amount > 0),
    mode          text not null default 'online' check (mode in ('online', 'offline')),
    signed_ts     bigint not null,
    accepted_at   timestamptz not null default now(),
    balance_after bigint not null,
    status        text not null default 'posted' check (status in ('posted', 'reversed')),
    constraint payments_kid_ctr_key unique (kid, ctr)
);
create unique index payments_till_order on wallet.payments (till_id, order_id);
create index payments_wallet_idx on wallet.payments (wallet_id, accepted_at desc);
create index payments_eid_org_idx on wallet.payments (eid, organizer_id);

create table wallet.reversals (
    id              uuid primary key default gen_random_uuid(),
    payment_id      uuid not null unique references wallet.payments (id),
    supervisor_user uuid,
    reason          text,
    created_at      timestamptz not null default now()
);

create table wallet.ledger_txns (
    id         uuid primary key default gen_random_uuid(),
    kind       text not null check (kind in ('topup', 'payment', 'reversal', 'forfeit', 'payout', 'adjustment')),
    ref_id     uuid,
    eid        int references wallet.events (eid),
    created_at timestamptz not null default now()
);
create index ledger_txns_ref_idx on wallet.ledger_txns (kind, ref_id);

create table wallet.ledger_entries (
    id           bigint generated always as identity primary key,
    txn_id       uuid not null references wallet.ledger_txns (id),
    account_type text not null check (account_type in
                     ('purse', 'organizer_payable', 'gateway_clearing', 'forfeited_revenue', 'platform_fee', 'payout_clearing')),
    -- purse: '<wallet_id>:<eid>'; organizer_payable: organizer_id; others: 'ravers'
    account_id   text not null,
    -- credit to the account > 0, debit < 0
    amount       bigint not null check (amount <> 0),
    created_at   timestamptz not null default now()
);
create index ledger_entries_txn_idx on wallet.ledger_entries (txn_id);
create index ledger_entries_account_idx on wallet.ledger_entries (account_type, account_id);

create table wallet.alerts (
    id         bigint generated always as identity primary key,
    kind       text not null,
    subject    text,
    detail     jsonb,
    created_at timestamptz not null default now()
);
create index alerts_kind_subject_idx on wallet.alerts (kind, subject, created_at);

-- ---------------------------------------------------------------------------
-- wallet_private.* tables
-- ---------------------------------------------------------------------------

create table wallet_private.till_rate (
    till_id      uuid not null,
    window_start timestamptz not null,
    count        int not null default 0,
    primary key (till_id, window_start)
);

create table wallet_private.pin_attempts (
    till_id      uuid primary key,
    failures     int not null default 0,
    locked_until timestamptz
);

-- PIN failures per staff user per event, across every till they use (registering fresh tills
-- must not reset the lockout).
create table wallet_private.pin_user_attempts (
    eid          int not null,
    user_id      uuid not null,
    failures     int not null default 0,
    locked_until timestamptz,
    primary key (eid, user_id)
);

create table wallet_private.decline_log (
    id      bigint generated always as identity primary key,
    till_id uuid,
    code    text not null,
    at      timestamptz not null default now()
);
create index decline_log_till_at_idx on wallet_private.decline_log (till_id, at);

-- ---------------------------------------------------------------------------
-- Ledger invariants
-- ---------------------------------------------------------------------------

-- Append-only: no UPDATE / DELETE / TRUNCATE on the ledger, for anyone.
create function wallet_private.ledger_append_only()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
    raise exception 'wallet ledger is append-only: % on %.% rejected', tg_op, tg_table_schema, tg_table_name
        using errcode = '42501';
end;
$$;

create trigger ledger_entries_append_only
    before update or delete on wallet.ledger_entries
    for each row execute function wallet_private.ledger_append_only();
create trigger ledger_entries_no_truncate
    before truncate on wallet.ledger_entries
    for each statement execute function wallet_private.ledger_append_only();
create trigger ledger_txns_append_only
    before update or delete on wallet.ledger_txns
    for each row execute function wallet_private.ledger_append_only();
create trigger ledger_txns_no_truncate
    before truncate on wallet.ledger_txns
    for each statement execute function wallet_private.ledger_append_only();

-- Balanced: checked at commit. Every txn must have >= 2 entries summing to 0.
create function wallet_private.ledger_check_balanced()
returns trigger
language plpgsql
set search_path = ''
as $$
declare
    v_txn uuid;
    v_sum numeric;
    v_n   bigint;
begin
    if tg_table_name = 'ledger_txns' then
        v_txn := new.id;
    else
        v_txn := new.txn_id;
    end if;
    select coalesce(sum(e.amount), 0), count(*)
      into v_sum, v_n
      from wallet.ledger_entries e
     where e.txn_id = v_txn;
    if v_n < 2 or v_sum <> 0 then
        raise exception 'wallet ledger txn % is unbalanced (entries=%, sum=%)', v_txn, v_n, v_sum
            using errcode = '23514';
    end if;
    return null;
end;
$$;

create constraint trigger ledger_entries_balanced
    after insert on wallet.ledger_entries
    deferrable initially deferred
    for each row execute function wallet_private.ledger_check_balanced();
create constraint trigger ledger_txns_balanced
    after insert on wallet.ledger_txns
    deferrable initially deferred
    for each row execute function wallet_private.ledger_check_balanced();

-- Drift: purses whose balance differs from the sum of their ledger entries. Must stay empty.
create view wallet_private.balance_drift as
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

-- ---------------------------------------------------------------------------
-- RLS
-- ---------------------------------------------------------------------------

alter table wallet.app_config     enable row level security;
alter table wallet.admins         enable row level security;
alter table wallet.events         enable row level security;
alter table wallet.organizers     enable row level security;
alter table wallet.vendors        enable row level security;
alter table wallet.menu_items     enable row level security;
alter table wallet.staff          enable row level security;
alter table wallet.tills          enable row level security;
alter table wallet.wallets        enable row level security;
alter table wallet.purses         enable row level security;
alter table wallet.device_keys    enable row level security;
alter table wallet.topups         enable row level security;
alter table wallet.payments       enable row level security;
alter table wallet.reversals      enable row level security;
alter table wallet.ledger_txns    enable row level security;
alter table wallet.ledger_entries enable row level security;
alter table wallet.alerts         enable row level security;

alter table wallet_private.till_rate    enable row level security;
alter table wallet_private.pin_attempts enable row level security;
alter table wallet_private.pin_user_attempts enable row level security;
alter table wallet_private.decline_log  enable row level security;

create policy wallets_select_own on wallet.wallets
    for select to authenticated
    using (user_id = (select auth.uid()));

create policy purses_select_own on wallet.purses
    for select to authenticated
    using (exists (select 1 from wallet.wallets w
                    where w.id = purses.wallet_id and w.user_id = (select auth.uid())));

create policy device_keys_select_own on wallet.device_keys
    for select to authenticated
    using (exists (select 1 from wallet.wallets w
                    where w.id = device_keys.wallet_id and w.user_id = (select auth.uid())));

create policy topups_select_own on wallet.topups
    for select to authenticated
    using (exists (select 1 from wallet.wallets w
                    where w.id = topups.wallet_id and w.user_id = (select auth.uid())));

create policy payments_select_own on wallet.payments
    for select to authenticated
    using (exists (select 1 from wallet.wallets w
                    where w.id = payments.wallet_id and w.user_id = (select auth.uid())));

-- ---------------------------------------------------------------------------
-- Grants. Revoke everything first (Supabase default privileges may have granted some),
-- then grant only what the contract allows.
-- ---------------------------------------------------------------------------

revoke all on all tables    in schema wallet         from public, anon, authenticated, service_role;
revoke all on all sequences in schema wallet         from public, anon, authenticated, service_role;
revoke all on all tables    in schema wallet_private from public, anon, authenticated, service_role;
revoke all on all sequences in schema wallet_private from public, anon, authenticated, service_role;
revoke all on function wallet_private.ledger_append_only()    from public, anon, authenticated, service_role;
revoke all on function wallet_private.ledger_check_balanced() from public, anon, authenticated, service_role;

grant usage on schema wallet to authenticated, service_role;
grant select on wallet.wallets, wallet.purses, wallet.device_keys, wallet.topups, wallet.payments to authenticated;
grant select on all tables in schema wallet to service_role;

grant usage on schema wallet_private to service_role;
grant select on all tables in schema wallet_private to service_role;
