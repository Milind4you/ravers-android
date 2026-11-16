-- Universal Rave Tokens: nightly lot expiry sweep (owner-approved 16 Nov). 21:30 UTC = 03:00 IST.
-- expire_lots() also runs lazily per wallet from get_wallet; this catches everyone else.
-- Guarded: where pg_cron is not available (local test Postgres) this migration does nothing.
-- Reverse with 202611170004_lot_expiry_cron.down.sql.

do $$
begin
    if exists (select 1 from pg_available_extensions where name = 'pg_cron') then
        create extension if not exists pg_cron;
        perform cron.schedule('wallet_expire_lots', '30 21 * * *', 'select wallet_private.expire_lots()');
    end if;
end $$;
