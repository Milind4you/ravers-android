-- Reverses 202611170003_token_checkout.sql: drops the token checkout functions, restores
-- orders_payment_method_check to ('upi','card') and the ledger txn kinds. Refuses while any order or ticket
-- has been paid with tokens (those rows and their 'order' / 'ticket' ledger txns cannot fit the old checks).

do $$
begin
    if exists (select 1 from public.orders o where o.payment_method = 'tokens')
       or exists (select 1 from wallet.ledger_txns x where x.kind in ('order', 'ticket')) then
        raise exception 'cannot reverse: orders or tickets paid with tokens exist';
    end if;
end $$;

drop function if exists public.spend_tokens_for_order(uuid);
drop function if exists public.spend_tokens_for_ticket(uuid);
drop function if exists wallet_private.charge_tokens(uuid, bigint, text, uuid, text);
drop function if exists wallet_private.token_paid_result(uuid, text, uuid);

alter table wallet.ledger_txns drop constraint ledger_txns_kind_check;
alter table wallet.ledger_txns add constraint ledger_txns_kind_check check
    (kind in ('topup', 'payment', 'reversal', 'forfeit', 'payout', 'adjustment'));

alter table public.orders drop constraint orders_payment_method_check;
alter table public.orders add constraint orders_payment_method_check check (payment_method in ('upi', 'card'));
