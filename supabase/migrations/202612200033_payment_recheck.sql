-- The server asks Cashfree about unpaid payments itself (2026-12-20).
--
-- Until now a payment reached us in two ways: the buyer's phone asked after paying, or Cashfree's message (the
-- webhook) arrived. When both were missed, the money was taken and no pass appeared. Now a job asks Cashfree about
-- recent unpaid orders, and one that was paid goes through the same credit as before
-- (wallet_private.credit_gateway_order: once per order, also for an order already marked 'expired' or 'failed').
--
-- When an order is asked about: on every run in its first hour, then 3 hours and 1 day after it was opened, then no
-- more. wallet.gateway_orders.next_check_at is the next time (null = no more checks); a new order starts at
-- 1 minute. Unpaid Cashfree orders from before this are asked about on the first run.
--
-- One run:
--   1. The cron job wallet_check_gateway_orders (every 5 minutes) calls run_gateway_checks(url). Nothing due: it
--      stops there. Otherwise pg_net posts to the gateway-webhook function's /check route, with the key in the
--      x-check-key header.
--   2. /check calls claim_gateway_checks(key, limit): the due orders, longest waiting first, each held for 4 minutes
--      so that two runs never take the same one. UNAUTHENTICATED without the right key.
--   3. For each order /check asks Cashfree, credits it when it was paid, then calls gateway_check_done, which sets
--      the next time. When something fails, gateway_check_done is not called and the next run tries again; an order
--      older than 3 days is tried once only, so nothing is asked about for ever.
--
-- The key is random, made below and kept in Supabase Vault as 'gateway_check_key'; nobody has to see or set it.
-- The key, pg_net and the job are only made where Vault, pg_net and pg_cron exist (so not in the local test
-- Postgres). The address in the job is this project's own; another project needs its own address there.
--
-- Public wrappers (service_role only): wallet_svc_claim_gateway_checks, wallet_svc_gateway_check_done.
-- Reverse with 202612200033_payment_recheck.down.sql.

-- Two steps, so the default is for new orders only and the old ones are set by the update.
alter table wallet.gateway_orders add column next_check_at timestamptz;
alter table wallet.gateway_orders alter column next_check_at set default (now() + interval '1 minute');
comment on column wallet.gateway_orders.next_check_at is
    'When the server next asks the gateway whether this order was paid. Empty = no more checks.';

update wallet.gateway_orders set next_check_at = now() where gateway = 'cashfree' and status <> 'paid';

create index gateway_orders_next_check_idx on wallet.gateway_orders (next_check_at)
    where gateway = 'cashfree' and status <> 'paid' and next_check_at is not null;

-- ===========================================================================
-- Functions
-- ===========================================================================

-- The job. Returns pg_net's request id, or null when nothing was due. It sends the key to the address it is given,
-- so nobody but the owner may call it (not even service_role).
create function wallet_private.run_gateway_checks(p_url text)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_key text;
begin
    if not exists (select 1 from wallet.gateway_orders
                    where gateway = 'cashfree' and status <> 'paid' and next_check_at <= now()) then
        return null;
    end if;
    select decrypted_secret into v_key from vault.decrypted_secrets where name = 'gateway_check_key';
    if v_key is null then
        raise exception 'gateway_check_key is missing from Vault';
    end if;
    return net.http_post(
        url := p_url,
        body := '{}'::jsonb,
        headers := jsonb_build_object('Content-Type', 'application/json', 'x-check-key', v_key),
        timeout_milliseconds := 60000);
end;
$$;

-- {ok, orders: [gateway_order_id, ...]}, or UNAUTHENTICATED. The keys are compared as hashes, so the time it takes
-- says nothing about the key.
create function wallet_private.claim_gateway_checks(p_key text, p_limit int)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_key    text;
    v_orders jsonb;
begin
    select decrypted_secret into v_key from vault.decrypted_secrets where name = 'gateway_check_key';
    if v_key is null or p_key is null
       or extensions.digest(p_key, 'sha256') <> extensions.digest(v_key, 'sha256') then
        return wallet_private.err('UNAUTHENTICATED');
    end if;

    with due as (
        select g.id, g.next_check_at
          from wallet.gateway_orders g
         where g.gateway = 'cashfree' and g.status <> 'paid' and g.next_check_at <= now()
         order by g.next_check_at
         limit least(p_limit, 100)
           for update skip locked
    ), held as (
        update wallet.gateway_orders g
           set next_check_at = case when g.created_at > now() - interval '3 days'
                                    then now() + interval '4 minutes' end
          from due
         where g.id = due.id
        returning g.gateway_order_id, due.next_check_at as was_due
    )
    select coalesce(jsonb_agg(gateway_order_id order by was_due), '[]'::jsonb) into v_orders from held;
    return jsonb_build_object('ok', true, 'orders', v_orders);
end;
$$;

-- The gateway answered for this order: when to ask next (4 minutes = the next 5-minute run).
create function wallet_private.gateway_check_done(p_gateway_order_id text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
begin
    update wallet.gateway_orders
       set next_check_at = case
               when created_at > now() - interval '1 hour'  then now() + interval '4 minutes'
               when created_at > now() - interval '3 hours' then created_at + interval '3 hours'
               when created_at > now() - interval '1 day'   then created_at + interval '1 day'
           end
     where gateway_order_id = p_gateway_order_id;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    return jsonb_build_object('ok', true);
end;
$$;

create function public.wallet_svc_claim_gateway_checks(p_key text, p_limit int)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.claim_gateway_checks(p_key, p_limit); $$;

create function public.wallet_svc_gateway_check_done(p_gateway_order_id text)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.gateway_check_done(p_gateway_order_id); $$;

-- ===========================================================================
-- Privileges
-- ===========================================================================

revoke all on function wallet_private.run_gateway_checks(text)               from public, anon, authenticated, service_role;
revoke all on function wallet_private.claim_gateway_checks(text, int)        from public, anon, authenticated, service_role;
revoke all on function wallet_private.gateway_check_done(text)               from public, anon, authenticated, service_role;

revoke all on function public.wallet_svc_claim_gateway_checks(text, int)     from public, anon, authenticated;
revoke all on function public.wallet_svc_gateway_check_done(text)            from public, anon, authenticated;
grant execute on function public.wallet_svc_claim_gateway_checks(text, int)  to service_role;
grant execute on function public.wallet_svc_gateway_check_done(text)         to service_role;

-- ===========================================================================
-- The key and the 5-minute job (skipped where Vault, pg_net or pg_cron is missing)
-- ===========================================================================

do $$
begin
    if exists (select 1 from pg_extension where extname = 'supabase_vault')
       and exists (select 1 from pg_available_extensions where name = 'pg_net')
       and exists (select 1 from pg_available_extensions where name = 'pg_cron') then
        create extension if not exists pg_net with schema extensions;
        create extension if not exists pg_cron;
        if not exists (select 1 from vault.secrets where name = 'gateway_check_key') then
            perform vault.create_secret(encode(extensions.gen_random_bytes(32), 'hex'), 'gateway_check_key',
                                        'Lets the 5-minute payment check call the gateway-webhook function.');
        end if;
        perform cron.schedule('wallet_check_gateway_orders', '*/5 * * * *',
            $job$select wallet_private.run_gateway_checks('https://kxbvrkociwrhfiifkvru.supabase.co/functions/v1/gateway-webhook/check')$job$);
    end if;
end $$;
