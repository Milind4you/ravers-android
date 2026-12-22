-- Reverses 202612200035_payment_alerts.sql: the app has no payment alerts any more, and who sorted what is forgotten.
-- A refund whose tries were stopped by sorting it stays stopped. The APK from 1.18 then says it cannot load the alerts.

drop function if exists public.payment_alert_set(bigint, boolean);
drop function if exists public.payment_alerts();
drop view if exists wallet_private.payment_alerts;

-- gateway_refund_result as in 202612200034.
create or replace function wallet_private.gateway_refund_result(p_gateway_order_id text, p_status text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r record;
begin
    if p_status is null or p_status not in ('pending', 'done', 'cancelled', 'refused') then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select g.id, g.kind, g.ref_id, g.amount, g.paid_payment_id, g.refund_status into r
      from wallet.gateway_orders g
     where g.gateway_order_id = p_gateway_order_id and g.outcome = 'needs_refund'
       for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if r.refund_status in ('done', 'cancelled') then
        return jsonb_build_object('ok', true, 'replay', true);
    end if;

    if p_status in ('cancelled', 'refused') then
        perform wallet_private.gateway_alert('gateway_refund_failed', r.id,
            jsonb_build_object('gateway_order_id', p_gateway_order_id, 'payment_id', r.paid_payment_id,
                               'kind', r.kind, 'ref_id', r.ref_id, 'amount', r.amount, 'status', p_status));
    elsif p_status = 'done' then
        -- credit_gateway_order's entry for this payment, the other way round.
        perform wallet_private.ledger_post('refund', r.id, null,
                                           case r.kind when 'order' then 'store_revenue' else 'ticket_revenue' end, 'ravers',
                                           'gateway_clearing', 'ravers', r.amount);
    end if;
    if p_status <> 'refused' then
        update wallet.gateway_orders g
           set refund_status = p_status,
               refund_check_at = case when p_status = 'pending' then g.refund_check_at end
         where g.id = r.id;
    end if;
    return jsonb_build_object('ok', true, 'replay', false);
end;
$$;

alter table wallet.alerts
    drop column if exists sorted_at,
    drop column if exists sorted_by;
