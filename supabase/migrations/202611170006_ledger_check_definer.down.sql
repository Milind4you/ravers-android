-- Reverses 202611170006_ledger_check_definer.sql: the commit-time ledger balance check runs as the caller again.
alter function wallet_private.ledger_check_balanced() security invoker;
