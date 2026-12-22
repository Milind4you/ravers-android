-- 18% GST on party passes (2026-12-19). Passes only: shop orders and token loads are not changed.
--
-- tickets.total stays the pass price x quantity, so organizer sales figures stay without GST.
-- tickets.gst is the GST on top, in whole rupees (nearest rupee), always worked out here and never taken from
-- the app. What the buyer pays is total + gst - discount (wallet_private.ticket_payable), by Cashfree or by Rave
-- Tokens, and a refund gives the same amount back. GST is charged on the price after any discount.
-- Bookings made before this have gst 0 and do not change.
--
-- The functions below are edited in place: each edit must match exactly once, or nothing is applied.

alter table public.tickets add column gst integer not null default 0 check (gst >= 0);

-- GST on an amount in whole rupees, to the nearest rupee: 899 -> 162.
create function wallet_private.gst_on(p_amount bigint)
returns integer
language sql
immutable
set search_path = ''
as $$ select ((greatest(coalesce(p_amount, 0), 0) * 18 + 50) / 100)::integer $$;

create function wallet_private.ticket_set_gst()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    new.gst := wallet_private.gst_on(new.total);
    return new;
end;
$$;

revoke all on function wallet_private.gst_on(bigint) from public, anon, authenticated;
revoke all on function wallet_private.ticket_set_gst() from public, anon, authenticated;

create trigger ticket_set_gst before insert on public.tickets
    for each row execute function wallet_private.ticket_set_gst();

do $mig$
declare
    r     record;
    v_def text;
begin
    for r in select * from (values
        ('wallet_private.ticket_payable(uuid)',
$o$select t.total - coalesce($o$,
$n$select t.total + t.gst - coalesce($n$),
        ('wallet_private.gateway_ref_total(uuid,text,uuid)',
$o$select t.total - coalesce($o$,
$n$select t.total + t.gst - coalesce($n$),
        ('wallet_private.open_gateway_order(uuid,text,uuid,bigint,text,text,timestamptz)',
$o$            return wallet_private.err('PRICE_MISMATCH');
        end if;
    end if;
    if v_price is distinct from p_amount then$o$,
$n$            return wallet_private.err('PRICE_MISMATCH');
        end if;
        v_price := wallet_private.ticket_payable(r.id);
    end if;
    if v_price is distinct from p_amount then$n$),
        ('public.spend_tokens_for_ticket(uuid)',
$o$v_charge := v_price - coalesce((select d.amount from wallet.ticket_discounts d where d.ticket_id = r_ticket.id), 0);$o$,
$n$v_charge := wallet_private.ticket_payable(r_ticket.id);$n$),
        ('wallet_private.refund_ticket(uuid)',
$o$v_paid := r.total - v_discount;$o$,
$n$v_paid := wallet_private.ticket_payable(p_ticket);$n$),
        ('public.book_ticket_promo(uuid,jsonb,jsonb,integer,text)',
$o$(v_res->>'amount')::bigint);
    if v_res->>'source' = 'referral' then$o$,
$n$(v_res->>'amount')::bigint);
    update public.tickets x set gst = wallet_private.gst_on(v_price - (v_res->>'amount')::bigint) where x.id = p_id;
    if v_res->>'source' = 'referral' then$n$),
        ('public.book_ticket_promo(uuid,jsonb,jsonb,integer,text)',
$o$'payable', t.total, 'promo_skipped'$o$,
$n$'payable', wallet_private.ticket_payable(p_id), 'promo_skipped'$n$),
        ('public.book_ticket_promo(uuid,jsonb,jsonb,integer,text)',
$o$v_res->>'source', 'payable', v_price - (v_res->>'amount')::bigint)$o$,
$n$v_res->>'source', 'payable', wallet_private.ticket_payable(p_id))$n$)
    ) as x(fn, old, new) loop
        v_def := replace(pg_get_functiondef(r.fn::regprocedure), chr(13), '');
        if (length(v_def) - length(replace(v_def, r.old, ''))) <> length(r.old) then
            raise exception 'pass_gst: % is not the version this script expects', r.fn;
        end if;
        execute replace(v_def, r.old, r.new);
    end loop;
end
$mig$;
