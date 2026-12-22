-- Reverses 202612200034_bank_refunds.sql: the 5-minute job stops sending extra payments back and they wait for a person
-- again (the alert gateway_payment_unapplied). Money that went back stays back, and its ledger entries stay.
-- It refuses while a refund is on its way, because nothing else remembers it. The job runs on as in 202612200033; the
-- gateway-webhook function works with and without this.

do $$
begin
    if exists (select 1 from wallet.gateway_orders where refund_status = 'pending') then
        raise exception 'cannot reverse: refunds are still on their way to the bank';
    end if;
end $$;

drop trigger if exists gateway_orders_bank_refund on wallet.gateway_orders;
drop function if exists wallet_private.plan_bank_refund();
drop function if exists public.wallet_svc_gateway_refund_result(text, text);
drop function if exists wallet_private.gateway_refund_result(text, text);

-- run_gateway_checks and claim_gateway_checks as in 202612200033.
create or replace function wallet_private.run_gateway_checks(p_url text)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_key text;
begin
    if not exists (select 1 from wallet.gateway_orders
                    where gateway = 'cashfree' and status <> 'paid' and next_check_at <= now()) then
        return null;
    end if;
    select decrypted_secret into v_key from vault.decrypted_secrets where name = 'gateway_check_key';
    if v_key is null then
        raise exception 'gateway_check_key is missing from Vault';
    end if;
    return net.http_post(
        url := p_url,
        body := '{}'::jsonb,
        headers := jsonb_build_object('Content-Type', 'application/json', 'x-check-key', v_key),
        timeout_milliseconds := 60000);
end;
$$;

create or replace function wallet_private.claim_gateway_checks(p_key text, p_limit int)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_key    text;
    v_orders jsonb;
begin
    select decrypted_secret into v_key from vault.decrypted_secrets where name = 'gateway_check_key';
    if v_key is null or p_key is null
       or extensions.digest(p_key, 'sha256') <> extensions.digest(v_key, 'sha256') then
        return wallet_private.err('UNAUTHENTICATED');
    end if;

    with due as (
        select g.id, g.next_check_at
          from wallet.gateway_orders g
         where g.gateway = 'cashfree' and g.status <> 'paid' and g.next_check_at <= now()
         order by g.next_check_at
         limit least(p_limit, 100)
           for update skip locked
    ), held as (
        update wallet.gateway_orders g
           set next_check_at = case when g.created_at > now() - interval '3 days'
                                    then now() + interval '4 minutes' end
          from due
         where g.id = due.id
        returning g.gateway_order_id, due.next_check_at as was_due
    )
    select coalesce(jsonb_agg(gateway_order_id order by was_due), '[]'::jsonb) into v_orders from held;
    return jsonb_build_object('ok', true, 'orders', v_orders);
end;
$$;

drop index if exists wallet.alerts_gateway_refund_once;
drop index if exists wallet.gateway_orders_refund_check_idx;
alter table wallet.gateway_orders
    drop constraint if exists gateway_orders_refund_check,
    drop column if exists refund_status,
    drop column if exists refund_check_at;
