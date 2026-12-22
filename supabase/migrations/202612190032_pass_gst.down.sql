-- Undo 202612190032_pass_gst.sql: passes cost their price again, with no GST on top.
-- The GST saved on each booking goes with the column, so refunds of passes already paid with GST would give
-- back the pass price only. Refund those first, or keep a copy of tickets (id, gst).

do $mig$
declare
    r     record;
    v_def text;
begin
    for r in select * from (values
        ('public.book_ticket_promo(uuid,jsonb,jsonb,integer,text)',
$o$v_res->>'source', 'payable', wallet_private.ticket_payable(p_id))$o$,
$n$v_res->>'source', 'payable', v_price - (v_res->>'amount')::bigint)$n$),
        ('public.book_ticket_promo(uuid,jsonb,jsonb,integer,text)',
$o$'payable', wallet_private.ticket_payable(p_id), 'promo_skipped'$o$,
$n$'payable', t.total, 'promo_skipped'$n$),
        ('public.book_ticket_promo(uuid,jsonb,jsonb,integer,text)',
$o$(v_res->>'amount')::bigint);
    update public.tickets x set gst = wallet_private.gst_on(v_price - (v_res->>'amount')::bigint) where x.id = p_id;
    if v_res->>'source' = 'referral' then$o$,
$n$(v_res->>'amount')::bigint);
    if v_res->>'source' = 'referral' then$n$),
        ('wallet_private.refund_ticket(uuid)',
$o$v_paid := wallet_private.ticket_payable(p_ticket);$o$,
$n$v_paid := r.total - v_discount;$n$),
        ('public.spend_tokens_for_ticket(uuid)',
$o$v_charge := wallet_private.ticket_payable(r_ticket.id);$o$,
$n$v_charge := v_price - coalesce((select d.amount from wallet.ticket_discounts d where d.ticket_id = r_ticket.id), 0);$n$),
        ('wallet_private.open_gateway_order(uuid,text,uuid,bigint,text,text,timestamptz)',
$o$            return wallet_private.err('PRICE_MISMATCH');
        end if;
        v_price := wallet_private.ticket_payable(r.id);
    end if;
    if v_price is distinct from p_amount then$o$,
$n$            return wallet_private.err('PRICE_MISMATCH');
        end if;
    end if;
    if v_price is distinct from p_amount then$n$),
        ('wallet_private.gateway_ref_total(uuid,text,uuid)',
$o$select t.total + t.gst - coalesce($o$,
$n$select t.total - coalesce($n$),
        ('wallet_private.ticket_payable(uuid)',
$o$select t.total + t.gst - coalesce($o$,
$n$select t.total - coalesce($n$)
    ) as x(fn, old, new) loop
        v_def := replace(pg_get_functiondef(r.fn::regprocedure), chr(13), '');
        if (length(v_def) - length(replace(v_def, r.old, ''))) <> length(r.old) then
            raise exception 'pass_gst: % is not the version this script expects', r.fn;
        end if;
        execute replace(v_def, r.old, r.new);
    end loop;
end
$mig$;

drop trigger ticket_set_gst on public.tickets;
drop function wallet_private.ticket_set_gst();
drop function wallet_private.gst_on(bigint);
alter table public.tickets drop column gst;
