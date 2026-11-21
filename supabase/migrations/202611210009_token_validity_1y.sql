-- Rave Tokens stay valid for 1 year after the wallet's LAST load (owner, 21 Nov; RBI semi-closed PPI rule:
-- at least 1 year from the last load).
--
-- 1. token_lot_months 3 -> 12: every new lot (top-up, test grant, migrated balance) expires 12 months
--    after it is credited.
-- 2. A new lot extends the wallet's other unexpired open lots to its own expires_at (never shortens one),
--    so the whole balance expires 1 year after the last load. Done by an AFTER INSERT trigger on
--    wallet.lots, so credit_topup / grant_test_tokens / migrate_purses_to_lots stay unchanged. It takes the
--    usual lock order (wallet row FOR SHARE, then lots FOR UPDATE by expires_at, created_at, id).
-- 3. Backfill: each wallet's unexpired open lots move to 12 months after that wallet's last load. The old
--    dates are kept in wallet_private.lot_expiry_before_0009 so the down migration can put them back.
-- Lots already past expires_at are not revived. Reverse with 202611210009_token_validity_1y.down.sql.

update wallet.app_config set value = '12'::jsonb where key = 'token_lot_months';

create function wallet_private.extend_wallet_lots()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if new.status <> 'open' or new.expires_at <= now() then
        return null;
    end if;
    perform 1 from wallet.wallets w where w.id = new.wallet_id for share;
    perform 1 from wallet.lots l
     where l.wallet_id = new.wallet_id and l.id <> new.id and l.status = 'open'
       and l.expires_at > now() and l.expires_at < new.expires_at
     order by l.expires_at, l.created_at, l.id
       for update;
    update wallet.lots l
       set expires_at = new.expires_at
     where l.wallet_id = new.wallet_id and l.id <> new.id and l.status = 'open'
       and l.expires_at > now() and l.expires_at < new.expires_at;
    return null;
end;
$$;
revoke all on function wallet_private.extend_wallet_lots() from public, anon, authenticated, service_role;

create trigger lots_extend_wallet_expiry
    after insert on wallet.lots
    for each row execute function wallet_private.extend_wallet_lots();

-- Backfill (old dates kept for the down migration).
create table wallet_private.lot_expiry_before_0009 (
    lot_id     uuid primary key,
    expires_at timestamptz not null
);
alter table wallet_private.lot_expiry_before_0009 enable row level security;
revoke all on wallet_private.lot_expiry_before_0009 from public, anon, authenticated, service_role;
grant select on wallet_private.lot_expiry_before_0009 to service_role;

with last_load as (
    select l.wallet_id, max(l.created_at) + make_interval(months => 12) as valid_until
      from wallet.lots l
     group by l.wallet_id
), moved as (
    select l.id, l.expires_at as old_expiry, ll.valid_until
      from wallet.lots l
      join last_load ll on ll.wallet_id = l.wallet_id
     where l.status = 'open' and l.expires_at > now() and l.expires_at < ll.valid_until
), saved as (
    insert into wallet_private.lot_expiry_before_0009 (lot_id, expires_at)
    select m.id, m.old_expiry from moved m
    returning lot_id
)
update wallet.lots l
   set expires_at = m.valid_until
  from moved m
 where l.id = m.id;
