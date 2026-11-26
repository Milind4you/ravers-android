-- Undo 0021 (fails if a user holds two bookings for one party).
drop function public.party_check_in_stats(int);
drop function public.ticket_check_in(text, int);
drop function wallet_private.check_in_counts(text);
drop index if exists public.tickets_used_by_idx;
alter table public.tickets drop column used_by;
alter table public.tickets drop column used_at;
drop index if exists public.tickets_event_status_idx;
drop index if exists public.tickets_user_event_idx;
alter table public.tickets add constraint tickets_user_id_event_id_key unique (user_id, event_id);
create or replace function public.book_ticket(p_id uuid, p_event jsonb, p_tier jsonb, p_quantity int)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user  uuid := auth.uid();
    v_event text := p_event->>'id';
    v_price numeric;
    v_code  text;
    r       public.tickets%rowtype;
begin
    if v_user is null or p_id is null or v_event is null or v_event = ''
       or jsonb_typeof(p_event) is distinct from 'object' or jsonb_typeof(p_tier) is distinct from 'object'
       or jsonb_typeof(p_tier->'price') is distinct from 'number' or nullif(p_tier->>'id', '') is null
       or p_quantity is null or p_quantity < 1 or p_quantity > 20 then
        return wallet_private.err('BAD_REQUEST');
    end if;
    v_price := (p_tier->>'price')::numeric;
    if v_price < 0 or v_price <> trunc(v_price) then
        return wallet_private.err('BAD_REQUEST');
    end if;

    select * into r from public.tickets t where t.user_id = v_user and t.event_id = v_event for update;
    if not found then
        insert into public.tickets (id, user_id, event_id, event, tier, quantity, total, payment_status, status)
        values (p_id, v_user, v_event, p_event, p_tier, p_quantity, v_price * p_quantity, 'pending', 'Pending');
        return jsonb_build_object('ok', true, 'id', p_id);
    end if;
    if r.id = p_id then
        return jsonb_build_object('ok', true, 'id', r.id);
    end if;
    if r.payment_status = 'paid' or r.status in ('Confirmed', 'Used') then
        return wallet_private.err('ALREADY_BOOKED') || jsonb_build_object('id', r.id);
    end if;
    -- Changing the amount under an open card/UPI payment could confirm more passes than were paid for.
    if exists (select 1 from wallet.gateway_orders g
                where g.kind = 'ticket' and g.ref_id = r.id and g.status = 'created' and g.expires_at > now()) then
        return wallet_private.err('PAYMENT_OPEN') || jsonb_build_object('id', r.id);
    end if;
    v_code := wallet_private.party_ticket_problem(v_event, p_tier->>'id', p_quantity, r.id);
    if v_code is not null then
        return wallet_private.err(v_code);
    end if;
    update public.tickets t
       set event = p_event, tier = p_tier, quantity = p_quantity, total = v_price * p_quantity,
           payment_status = 'pending', status = 'Pending', payment_method = null, booked_at = now()
     where t.id = r.id;
    return jsonb_build_object('ok', true, 'id', r.id);
end;
$$;

