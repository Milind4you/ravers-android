-- The server's own payment check (202612200033): unpaid Cashfree orders are asked about again, so a payment is
-- found even when the phone and Cashfree's message both missed it.
--   * next_check_at: a minute after an order opens; null = no more checks.
--   * run_gateway_checks (the 5-minute job) calls the gateway-webhook /check route only while an order is due.
--   * claim_gateway_checks hands the due orders out, only with the Vault key, and holds each for 4 minutes: a
--     check that gets no answer is tried again by the next run.
--   * gateway_check_done sets the next check: every run in the first hour, then at 3 hours and at 1 day.
-- bootstrap.sql stubs vault.decrypted_secrets; pg_net and pg_cron are not available locally.

-- Orders and refunds (202612200034) left by earlier tests are not part of these.
update wallet.gateway_orders set next_check_at = null where next_check_at is not null;
update wallet.gateway_orders set refund_check_at = null where refund_check_at is not null;

-- An order of any age and state: opened p_age ago, next check p_due from now (null = none).
create function pg_temp.mk(p_order text, p_age interval, p_due interval, p_status text default 'created',
                           p_gateway text default 'cashfree')
returns void language sql as $$
    insert into wallet.gateway_orders (kind, ref_id, amount, gateway, gateway_order_id, status, outcome,
                                       paid_payment_id, paid_at, created_at, expires_at, next_check_at)
    values ('order', gen_random_uuid(), 499, p_gateway, p_order, p_status,
            case when p_status = 'paid' then 'paid' end, case when p_status = 'paid' then 'pay_' || p_order end,
            case when p_status = 'paid' then now() end, now() - p_age, now() - p_age + interval '30 minutes',
            now() + p_due);
$$;

create function pg_temp.next(p_order text) returns timestamptz language sql stable as $$
    select next_check_at from wallet.gateway_orders where gateway_order_id = p_order;
$$;

create function pg_temp.claim(p_key text default 'key-25', p_limit int default 50) returns jsonb language sql as $$
    select public.wallet_svc_claim_gateway_checks(p_key, p_limit);
$$;

-- ---------------------------------------------------------------- privileges
do $$
declare
    f text;
begin
    foreach f in array array['public.wallet_svc_claim_gateway_checks(text, int)',
                             'public.wallet_svc_gateway_check_done(text)'] loop
        perform tst.eq(has_function_privilege('service_role', f, 'EXECUTE'), true, 'service_role executes ' || f);
        perform tst.eq(has_function_privilege('authenticated', f, 'EXECUTE'), false, 'authenticated cannot run ' || f);
        perform tst.eq(has_function_privilege('anon', f, 'EXECUTE'), false, 'anon cannot run ' || f);
    end loop;
    foreach f in array array['anon', 'authenticated', 'service_role'] loop
        perform tst.eq(has_function_privilege(f, 'wallet_private.run_gateway_checks(text)', 'EXECUTE'), false,
                       f || ' cannot start the job');
    end loop;
end;
$$;

-- ---------------------------------------------------------------- the key
do $$
begin
    perform pg_temp.mk('t25_key', interval '10 minutes', interval '-1 minute');

    -- no key made yet: nobody gets in, not even with no key or an empty one
    perform tst.eq((select count(*) from vault.decrypted_secrets where name = 'gateway_check_key'), 0::bigint, 'no key yet');
    perform tst.code(pg_temp.claim(null), 'UNAUTHENTICATED', 'no key made, none given');
    perform tst.code(pg_temp.claim(''), 'UNAUTHENTICATED', 'no key made, empty one given');

    insert into vault.decrypted_secrets (name, decrypted_secret) values ('gateway_check_key', 'key-25'), ('other', 'x');
    perform tst.code(pg_temp.claim(null), 'UNAUTHENTICATED', 'no key given');
    perform tst.code(pg_temp.claim(''), 'UNAUTHENTICATED', 'empty key');
    perform tst.code(pg_temp.claim('key-26'), 'UNAUTHENTICATED', 'wrong key');
    perform tst.code(pg_temp.claim('x'), 'UNAUTHENTICATED', 'another secret');
    perform tst.eq(pg_temp.next('t25_key'), now() - interval '1 minute', 'refused: the order is still due');

    perform tst.eq(pg_temp.claim()->'orders', '["t25_key"]'::jsonb, 'the right key gets the due order');
    update wallet.gateway_orders set next_check_at = null where gateway_order_id = 't25_key';
end;
$$;

-- ---------------------------------------------------------------- which orders, and the 4-minute hold
do $$
begin
    perform pg_temp.mk('t25_created', interval '10 minutes', interval '-3 minutes');
    perform pg_temp.mk('t25_expired', interval '50 minutes', interval '-2 minutes', 'expired');
    perform pg_temp.mk('t25_failed', interval '40 minutes', interval '-1 minute', 'failed');
    perform pg_temp.mk('t25_paid', interval '10 minutes', interval '-9 minutes', 'paid');
    perform pg_temp.mk('t25_later', interval '10 minutes', interval '1 second');
    perform pg_temp.mk('t25_never', interval '2 days', null);
    perform pg_temp.mk('t25_dummy', interval '10 minutes', interval '-9 minutes', 'created', 'dummy');

    perform tst.eq(pg_temp.claim(p_limit => 1), '{"ok": true, "orders": ["t25_created"], "refunds": []}'::jsonb, 'longest waiting first');
    perform tst.eq(pg_temp.claim()->'orders', '["t25_expired", "t25_failed"]'::jsonb,
                   'the other unpaid Cashfree orders; not paid, later, finished or dummy ones');
    perform tst.eq(pg_temp.claim()->'orders', '[]'::jsonb, 'held: a second call gets nothing');
    perform tst.eq(pg_temp.next('t25_failed'), now() + interval '4 minutes', 'due again before the next 5-minute run');
    perform tst.eq((select status from wallet.gateway_orders where gateway_order_id = 't25_failed'), 'failed',
                   'asking changes nothing else');
end;
$$;

-- No answer (Cashfree down, the check cut off): tried again, but not for ever.
do $$
begin
    perform pg_temp.mk('t25_lost_day', interval '25 hours', interval '-1 minute', 'expired');
    perform pg_temp.mk('t25_lost_old', interval '73 hours', interval '-1 minute', 'expired');
    perform pg_temp.claim();
    perform tst.eq(pg_temp.next('t25_lost_day'), now() + interval '4 minutes', 'last check got no answer: tried again');
    perform tst.eq(pg_temp.next('t25_lost_old'), null, 'older than 3 days: asked once, then left');
end;
$$;

-- ---------------------------------------------------------------- when the next check is
do $$
declare
    j jsonb;
begin
    perform pg_temp.mk('t25_59m', interval '59 minutes', interval '4 minutes');
    perform pg_temp.mk('t25_61m', interval '61 minutes', interval '4 minutes', 'expired');
    perform pg_temp.mk('t25_3h', interval '181 minutes', interval '4 minutes', 'expired');
    perform pg_temp.mk('t25_1d', interval '1441 minutes', interval '4 minutes', 'expired');
    j := public.wallet_svc_gateway_check_done('t25_59m');
    perform tst.ok(j, 'done');
    perform tst.eq(pg_temp.next('t25_59m'), now() + interval '4 minutes', 'first hour: the next run asks again');
    perform public.wallet_svc_gateway_check_done('t25_61m');
    perform tst.eq(pg_temp.next('t25_61m'), now() - interval '61 minutes' + interval '3 hours', 'then 3 hours after it opened');
    perform public.wallet_svc_gateway_check_done('t25_3h');
    perform tst.eq(pg_temp.next('t25_3h'), now() - interval '181 minutes' + interval '1 day', 'then a day after it opened');
    perform public.wallet_svc_gateway_check_done('t25_1d');
    perform tst.eq(pg_temp.next('t25_1d'), null, 'then no more');
    perform tst.code(public.wallet_svc_gateway_check_done('t25_nope'), 'NOT_FOUND', 'unknown order');
end;
$$;

update wallet.gateway_orders set next_check_at = null where next_check_at is not null;

-- ---------------------------------------------------------------- the job (pg_net stubbed: it records the call)
begin;
create schema net;
create table net.calls (url text, body jsonb, params jsonb, headers jsonb, timeout_ms int);
create function net.http_post(url text, body jsonb default '{}', params jsonb default '{}',
                              headers jsonb default '{"Content-Type": "application/json"}',
                              timeout_milliseconds int default 2000)
returns bigint language sql as $$
    insert into net.calls values (url, body, params, headers, timeout_milliseconds) returning 7::bigint;
$$;

do $$
declare
    v_failed boolean := false;
begin
    perform pg_temp.mk('t25_job_paid', interval '10 minutes', interval '-1 minute', 'paid');
    perform pg_temp.mk('t25_job_later', interval '10 minutes', interval '1 minute');
    perform pg_temp.mk('t25_job_dummy', interval '10 minutes', interval '-1 minute', 'created', 'dummy');
    perform tst.eq(wallet_private.run_gateway_checks('https://fn.test/check'), null, 'nothing due');
    perform tst.eq((select count(*) from net.calls), 0::bigint, 'nothing due: no call');

    perform pg_temp.mk('t25_job_due', interval '10 minutes', interval '-1 minute');
    perform tst.eq(wallet_private.run_gateway_checks('https://fn.test/check'), 7::bigint, 'one due: called');
    perform tst.eq((select jsonb_agg(to_jsonb(c)) from net.calls c),
                   '[{"url": "https://fn.test/check", "body": {}, "params": {}, "timeout_ms": 60000,
                      "headers": {"Content-Type": "application/json", "x-check-key": "key-25"}}]'::jsonb,
                   'one call, with the key');
    perform tst.eq(pg_temp.next('t25_job_due'), now() - interval '1 minute', 'still due until the check takes it');

    -- the key is gone: the run fails where the job history shows it, instead of calling without one
    delete from vault.decrypted_secrets where name = 'gateway_check_key';
    begin
        perform wallet_private.run_gateway_checks('https://fn.test/check');
    exception when others then
        v_failed := sqlerrm like '%gateway_check_key%';
    end;
    perform tst.eq(v_failed, true, 'no key: the run fails and says why');
    perform tst.eq((select count(*) from net.calls), 1::bigint, 'no key: no call');
end;
$$;
rollback;

-- ---------------------------------------------------------------- a pass payment that everyone missed
do $$
declare
    u  uuid := tst.mk_user('00000025-0000-4000-8000-000000000001', 'u1.25@test');
    t  uuid;
    j  jsonb;
begin
    insert into public.parties (id, name, venue, city, starts_at, ends_at, passes, status)
    values ('t25-party', 'T25', 'Hall 22', 'Pune', now() + interval '10 days', now() + interval '10 days 7 hours',
            '[{"id": "ga", "name": "GA", "price": 499, "capacity": 50}]'::jsonb, 'published');
    insert into wallet.events (event_ref, name, starts_at, ends_at)
    values ('t25-party', 'T25', now() + interval '10 days', now() + interval '10 days 7 hours');
    insert into wallet.catalog_prices (kind, ref, price) values ('pass', 't25-party:ga', 499);
    insert into public.tickets (user_id, event_id, event, tier, quantity, total)
    values (u, 't25-party', '{"id": "t25-party", "name": "T25"}', '{"id": "ga", "name": "GA", "price": 499}', 2, 998)
    returning id into t;
    j := public.wallet_svc_open_gateway_order(u, 'ticket', t, 998, 'cashfree', 't25_pass', now() + interval '30 minutes');
    perform tst.ok(j, 'open');
    perform tst.eq(pg_temp.next('t25_pass'), now() + interval '1 minute', 'a new order is first checked after a minute');

    -- 40 minutes on: the 10-minute job has given up on it, nobody has told the server about the payment
    update wallet.gateway_orders
       set created_at = now() - interval '40 minutes', expires_at = now() - interval '10 minutes', next_check_at = now()
     where gateway_order_id = 't25_pass';
    perform wallet_private.expire_gateway_orders();
    perform tst.eq((select status from wallet.gateway_orders where gateway_order_id = 't25_pass'), 'expired', 'given up on');
    perform tst.eq(pg_temp.claim()->'orders', '["t25_pass"]'::jsonb, 'the check still asks about it');

    -- Cashfree says it was paid: the same credit as ever
    perform tst.ok(public.wallet_svc_credit_gateway_order('t25_pass', 'pay_25_1', 998, 'upi'), 'credit');
    perform tst.ok(public.wallet_svc_gateway_check_done('t25_pass'), 'done');
    perform tst.eq((select payment_status || '/' || status from public.tickets where id = t), 'paid/Confirmed', 'the pass is there');
    update wallet.gateway_orders set next_check_at = now() where gateway_order_id = 't25_pass';
    perform tst.eq(pg_temp.claim()->'orders', '[]'::jsonb, 'a paid order is not asked about again');
end;
$$;

delete from vault.decrypted_secrets;
