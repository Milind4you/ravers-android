-- Regression (202611170006): token payments must COMMIT as the calling role. The deferred ledger balance
-- check fires at commit, after the definer RPC returned; earlier suites reset the role before commit, so a
-- check running as `authenticated` (no SELECT on wallet.ledger_entries) was never exercised. Here each RPC is
-- its own autocommit statement while the session role is still `authenticated`, as through PostgREST.
-- Note: Postgres 18 (local suite) runs deferred triggers as the role that queued them, so the commit path
-- only fails on older servers such as the live project; the security-definer assertion guards it everywhere.

do $$ begin
    perform tst.eq((select prosecdef from pg_proc where oid = 'wallet_private.ledger_check_balanced()'::regprocedure),
                   true, 'ledger_check_balanced is security definer');
    perform tst.eq(has_function_privilege('authenticated', 'wallet_private.ledger_check_balanced()', 'EXECUTE'), false,
                   'authenticated cannot execute ledger_check_balanced');
end $$;

select tst.mk_user('00000016-0000-4000-8000-000000000001', 'commit16@test');
select tst.topup('00000016-0000-4000-8000-000000000001', 7000);

insert into public.orders (user_id, items, shipping_address, total, payment_method, checkout_source)
values ('00000016-0000-4000-8000-000000000001',
        jsonb_build_array(jsonb_build_object('id', 'line-sin-1', 'quantity', 1,
                          'product', jsonb_build_object('id', 'sin-1', 'name', 'SIN-1', 'price', 4999))),
        '{"city": "Bengaluru"}'::jsonb, 4999, 'upi', 'direct')
returning id as order_id \gset
insert into public.tickets (user_id, event_id, event, tier, quantity, total)
values ('00000016-0000-4000-8000-000000000001', 'evt-void-frequency', '{"id": "evt-void-frequency"}'::jsonb,
        '{"id": "pit", "name": "pit", "price": 1299}'::jsonb, 1, 1299)
returning id as ticket_id \gset

select set_config('request.jwt.claim.sub', '00000016-0000-4000-8000-000000000001', false);
set role authenticated;
select public.spend_tokens_for_order(:'order_id') as order_res \gset
select public.spend_tokens_for_ticket(:'ticket_id') as ticket_res \gset
reset role;
select set_config('request.jwt.claim.sub', '', false);

select tst.ok(:'order_res'::jsonb, 'order paid, committed as authenticated');
select tst.ok(:'ticket_res'::jsonb, 'ticket paid, committed as authenticated');
select tst.eq((select payment_status || '/' || payment_method from public.orders where id = :'order_id'), 'paid/tokens',
              'order stays paid after commit');
select tst.eq((select payment_status from public.tickets where id = :'ticket_id'), 'paid', 'ticket stays paid after commit');
select tst.eq(tst.balance('00000016-0000-4000-8000-000000000001'), 702::bigint, 'balance 7000 - 4999 - 1299');
