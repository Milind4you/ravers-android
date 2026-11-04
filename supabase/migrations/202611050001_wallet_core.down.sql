-- Reverses 202611050001_wallet_core.sql. Run 202611050002_wallet_functions.down.sql first.
-- Drops only what the up script created; no CASCADE, so anything else that depends on
-- these objects makes this fail loudly instead of being dropped silently.

drop view if exists wallet_private.balance_drift;

drop table if exists wallet_private.decline_log;
drop table if exists wallet_private.pin_user_attempts;
drop table if exists wallet_private.pin_attempts;
drop table if exists wallet_private.till_rate;

drop table if exists wallet.alerts;
drop table if exists wallet.ledger_entries;
drop table if exists wallet.ledger_txns;
drop table if exists wallet.reversals;
drop table if exists wallet.payments;
drop table if exists wallet.topups;
drop table if exists wallet.device_keys;
drop table if exists wallet.purses;
drop table if exists wallet.wallets;
drop table if exists wallet.tills;
drop table if exists wallet.staff;
drop table if exists wallet.menu_items;
drop table if exists wallet.vendors;
drop table if exists wallet.organizers;
drop table if exists wallet.events;
drop table if exists wallet.admins;
drop table if exists wallet.app_config;

drop function if exists wallet_private.ledger_check_balanced();
drop function if exists wallet_private.ledger_append_only();

drop schema if exists wallet_private;
drop schema if exists wallet;
