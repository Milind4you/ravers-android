-- Reverses 202612200033_payment_recheck.sql: stops the 5-minute payment check, deletes its key and drops its
-- functions, index and column. Payments it already credited stay. The pg_net extension is left installed.
-- The gateway-webhook function's /check route then fails and nothing calls it.

do $$
begin
    if exists (select 1 from pg_extension where extname = 'pg_cron') then
        -- Nested so cron.job is only parsed when the extension exists.
        if exists (select 1 from cron.job where jobname = 'wallet_check_gateway_orders') then
            perform cron.unschedule('wallet_check_gateway_orders');
        end if;
    end if;
    if exists (select 1 from pg_extension where extname = 'supabase_vault') then
        delete from vault.secrets where name = 'gateway_check_key';
    end if;
end $$;

drop function if exists public.wallet_svc_claim_gateway_checks(text, int);
drop function if exists public.wallet_svc_gateway_check_done(text);
drop function if exists wallet_private.run_gateway_checks(text);
drop function if exists wallet_private.claim_gateway_checks(text, int);
drop function if exists wallet_private.gateway_check_done(text);
drop index if exists wallet.gateway_orders_next_check_idx;
alter table if exists wallet.gateway_orders drop column if exists next_check_at;
