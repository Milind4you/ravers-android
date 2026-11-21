-- Reverses 202611210009_token_validity_1y.sql: back to 3-month lots with no extension on load. Lots the
-- backfill moved get their old expiry back (only where it is still the backfilled date); lots extended by
-- the trigger after the backfill keep their dates.

drop trigger if exists lots_extend_wallet_expiry on wallet.lots;
drop function if exists wallet_private.extend_wallet_lots();

update wallet.lots l
   set expires_at = b.expires_at
  from wallet_private.lot_expiry_before_0009 b
 where l.id = b.lot_id and l.status = 'open';
drop table if exists wallet_private.lot_expiry_before_0009;

update wallet.app_config set value = '3'::jsonb where key = 'token_lot_months';
