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
