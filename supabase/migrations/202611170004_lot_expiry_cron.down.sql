-- Reverses 202611170004_lot_expiry_cron.sql: unschedules the nightly job when present. The pg_cron
-- extension itself is left installed (other jobs may use it). A no-op when pg_cron or the job is absent.

do $$
begin
    if exists (select 1 from pg_extension where extname = 'pg_cron') then
        -- Nested so cron.job is only parsed when the extension exists.
        if exists (select 1 from cron.job where jobname = 'wallet_expire_lots') then
            perform cron.unschedule('wallet_expire_lots');
        end if;
    end if;
end $$;
