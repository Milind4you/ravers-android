-- Local stand-in for the bits of Supabase the wallet migrations rely on. TEST ONLY.
-- Roles anon / authenticated / service_role, auth.users, auth.uid(), pgcrypto in schema extensions,
-- and (worst case) default privileges that grant every new table/function to the API roles, the way
-- Supabase does for schema public. The migrations must revoke what they don't want exposed.

do $$
begin
    if not exists (select 1 from pg_roles where rolname = 'anon') then
        create role anon nologin noinherit;
    end if;
    if not exists (select 1 from pg_roles where rolname = 'authenticated') then
        create role authenticated nologin noinherit;
    end if;
    if not exists (select 1 from pg_roles where rolname = 'service_role') then
        create role service_role nologin noinherit bypassrls;
    end if;
end;
$$;

create schema if not exists extensions;
create extension if not exists pgcrypto with schema extensions;
grant usage on schema extensions to anon, authenticated, service_role;

create schema if not exists auth;
create table if not exists auth.users (
    id                 uuid primary key,
    email              text,
    email_confirmed_at timestamptz,
    is_anonymous       boolean not null default false
);

create or replace function auth.uid()
returns uuid
language sql
stable
as $$
    select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid;
$$;

grant usage on schema auth to anon, authenticated, service_role;
grant execute on function auth.uid() to anon, authenticated, service_role;
grant usage on schema public to anon, authenticated, service_role;

-- Supabase-style default privileges, applied database-wide (stricter test than schema public only).
alter default privileges for role postgres grant all on tables    to anon, authenticated, service_role;
alter default privileges for role postgres grant all on sequences to anon, authenticated, service_role;
alter default privileges for role postgres grant all on functions to anon, authenticated, service_role;

-- ---------------------------------------------------------------------------------------------------
-- public.orders / public.tickets: stubs of the live app tables (columns, checks, indexes, RLS policies and
-- grants as on the real project, re-checked read-only on 23 Nov 2026). They are not created by any wallet
-- migration. Deliberate differences from live:
--   * orders_payment_method_check is the ORIGINAL ('upi','card') so 202611170003's widening is exercised
--     (live already has 'tokens' from it);
--   * id has default gen_random_uuid() (live has no default; the app sends the id) so tests can insert
--     without one;
--   * live's app trigger ticket_creates_event_room (chat rooms, outside the wallet) is not stubbed.
-- tickets.payment_method and its check exist on live before 202611220012 (null, upi, card, tokens).
create table if not exists public.orders (
    id               uuid primary key default gen_random_uuid(),
    user_id          uuid not null references auth.users (id) on delete cascade,
    items            jsonb not null,
    shipping_address jsonb not null,
    total            integer not null,
    currency         text not null default 'INR',
    payment_method   text not null,
    payment_status   text not null default 'pending',
    status           text not null default 'Placed',
    checkout_source  text not null,
    placed_at        timestamptz not null default now(),
    constraint orders_checkout_source_check check (checkout_source in ('direct', 'vault')),
    constraint orders_currency_check check (currency = 'INR'),
    constraint orders_items_check check (jsonb_typeof(items) = 'array' and jsonb_array_length(items) between 1 and 100),
    constraint orders_payment_method_check check (payment_method in ('upi', 'card')),
    constraint orders_payment_status_check check (payment_status in ('pending', 'paid', 'failed', 'refunded')),
    constraint orders_shipping_address_check check (jsonb_typeof(shipping_address) = 'object'),
    constraint orders_status_check check (status in ('Placed', 'Confirmed', 'Shipped', 'Delivered', 'Cancelled')),
    constraint orders_total_check check (total between 0 and 1000000000)
);
create index if not exists orders_user_placed_at on public.orders (user_id, placed_at desc);
alter table public.orders enable row level security;
drop policy if exists orders_insert_own_pending on public.orders;
create policy orders_insert_own_pending on public.orders for insert to authenticated
    with check (user_id = (select auth.uid()) and payment_status = 'pending' and status = 'Placed');
drop policy if exists orders_select_own on public.orders;
create policy orders_select_own on public.orders for select to authenticated using (user_id = (select auth.uid()));
revoke all on public.orders from public, anon, authenticated;
grant select on public.orders to authenticated;
grant all on public.orders to service_role;

create table if not exists public.tickets (
    id             uuid primary key default gen_random_uuid(),
    user_id        uuid not null references auth.users (id) on delete cascade,
    event_id       text not null,
    event          jsonb not null,
    tier           jsonb not null,
    quantity       integer not null,
    total          integer not null,
    currency       text not null default 'INR',
    payment_status text not null default 'pending',
    status         text not null default 'Pending',
    code           text unique,
    booked_at      timestamptz not null default now(),
    payment_method text,
    constraint tickets_check check (coalesce(length(event->>'id'), 0) > 0 and event_id = event->>'id'),
    constraint tickets_check1 check (jsonb_typeof(tier->'price') = 'number'
                                     and (tier->>'price')::numeric * quantity::numeric = total::numeric),
    constraint tickets_currency_check check (currency = 'INR'),
    constraint tickets_event_check check (jsonb_typeof(event) = 'object'),
    constraint tickets_tier_check check (jsonb_typeof(tier) = 'object'),
    constraint tickets_payment_method_check check (payment_method is null or payment_method in ('upi', 'card', 'tokens')),
    constraint tickets_payment_status_check check (payment_status in ('pending', 'paid', 'failed', 'refunded')),
    constraint tickets_quantity_check check (quantity between 1 and 20),
    constraint tickets_status_check check (status in ('Pending', 'Confirmed', 'Used', 'Cancelled')),
    constraint tickets_total_check check (total between 0 and 1000000000),
    constraint tickets_user_id_event_id_key unique (user_id, event_id)
);
create index if not exists tickets_user_booked_at on public.tickets (user_id, booked_at desc);
alter table public.tickets enable row level security;
drop policy if exists tickets_insert_own_pending on public.tickets;
create policy tickets_insert_own_pending on public.tickets for insert to authenticated
    with check (user_id = (select auth.uid()) and payment_status = 'pending' and status = 'Pending' and code is null);
drop policy if exists tickets_select_own on public.tickets;
create policy tickets_select_own on public.tickets for select to authenticated using (user_id = (select auth.uid()));
revoke all on public.tickets from public, anon, authenticated;
grant select on public.tickets to authenticated;
grant all on public.tickets to service_role;

-- public.profiles: minimal stub of the live app table (only the columns the wallet reads: id = the auth user,
-- display_name, email, phone). organizer_overview (202611170007) reads the admins' display names from it;
-- checkout_customer (202611220013) reads email / phone and saves the checkout phone.
create table if not exists public.profiles (
    id           uuid primary key references auth.users (id) on delete cascade,
    display_name text,
    email        text not null default '',
    phone        text not null default ''
);
alter table public.profiles enable row level security;
revoke all on public.profiles from public, anon, authenticated;

-- vault.decrypted_secrets: minimal stub of Supabase Vault's view (only the columns 202612200033 reads). Empty: the
-- migration makes its key only where the supabase_vault extension exists, so tests add their own.
create schema if not exists vault;
create table if not exists vault.decrypted_secrets (name text, decrypted_secret text);
revoke all on vault.decrypted_secrets from public, anon, authenticated, service_role;

-- storage.buckets / storage.objects: minimal stubs of Supabase Storage's tables (only the columns the
-- migrations touch), so the party-posters bucket and its policies (202611210010) apply locally. Storage
-- itself (uploads, public URLs) is not exercised here.
create schema if not exists storage;
create table if not exists storage.buckets (
    id                 text primary key,
    name               text not null unique,
    owner              uuid,
    public             boolean default false,
    file_size_limit    bigint,
    allowed_mime_types text[],
    created_at         timestamptz default now(),
    updated_at         timestamptz default now()
);
create table if not exists storage.objects (
    id         uuid primary key default gen_random_uuid(),
    bucket_id  text references storage.buckets (id),
    name       text,
    owner      uuid,
    metadata   jsonb,
    created_at timestamptz default now(),
    updated_at timestamptz default now()
);
alter table storage.objects enable row level security;
grant usage on schema storage to anon, authenticated, service_role;
