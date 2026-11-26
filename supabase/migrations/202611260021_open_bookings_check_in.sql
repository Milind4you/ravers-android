-- Any number of bookings per party, and door check-in by organizers.
--
-- * A user may book a party as often as they like (each booking its own ticket and QR, 1-20 passes each).
--   The (user_id, event_id) unique key goes (a plain index stays). book_ticket now always creates the
--   booking (the same id again is a retry); it no longer reuses or changes an earlier unpaid booking.
-- * public.ticket_check_in(p_code, p_eid): a super admin or a party admin of party p_eid scans a pass QR
--   (the ticket id, or its code). A paid, confirmed pass of that party is marked Used (used_at, used_by)
--   once; the reply says how many people it lets in.
--     {ok:true, ticket_id, quantity, pass, holder, used_at, admitted, expected}
--     {ok:false, code: NOT_ADMIN | NOT_FOUND | WRONG_PARTY | NOT_PAID | CANCELLED | ALREADY_USED
--                      [, quantity, pass, holder, used_at, party]}
--   admitted / expected: people checked in so far / people on paid passes of the party.
-- * public.party_check_in_stats(p_eid) -> {ok, admitted, expected, scans} for the same callers.
-- Reverse with 202611260021_open_bookings_check_in.down.sql.

alter table public.tickets drop constraint tickets_user_id_event_id_key;
create index tickets_user_event_idx on public.tickets (user_id, event_id);
create index tickets_event_status_idx on public.tickets (event_id, status);

alter table public.tickets add column used_at timestamptz;
alter table public.tickets add column used_by uuid references auth.users (id) on delete set null;
create index tickets_used_by_idx on public.tickets (used_by);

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
    -- A retry of this booking (lost reply, double tap): the same id, so nothing new is created.
    if exists (select 1 from public.tickets t where t.id = p_id) then
        if exists (select 1 from public.tickets t where t.id = p_id and t.user_id = v_user and t.event_id = v_event) then
            return jsonb_build_object('ok', true, 'id', p_id);
        end if;
        return wallet_private.err('BAD_REQUEST');
    end if;
    insert into public.tickets (id, user_id, event_id, event, tier, quantity, total, payment_status, status)
    values (p_id, v_user, v_event, p_event, p_tier, p_quantity, v_price * p_quantity, 'pending', 'Pending');
    return jsonb_build_object('ok', true, 'id', p_id);
end;
$$;

-- People checked in / people on paid passes of party p_ref.
create function wallet_private.check_in_counts(p_ref text)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select jsonb_build_object(
        'admitted', coalesce(sum(t.quantity) filter (where t.status = 'Used'), 0),
        'expected', coalesce(sum(t.quantity) filter (where t.payment_status = 'paid' and t.status in ('Confirmed', 'Used')), 0),
        'scans', count(*) filter (where t.status = 'Used'))
      from public.tickets t
     where t.event_id = p_ref;
$$;

create function public.ticket_check_in(p_code text, p_eid int)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
    v_ref     text;
    v_code    text := btrim(coalesce(p_code, ''));
    r         public.tickets%rowtype;
    v_info    jsonb;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if p_eid is null or not wallet_private.is_party_admin(v_actor, p_eid) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    select e.event_ref into v_ref from wallet.events e where e.eid = p_eid;
    if v_ref is null or v_code = '' or length(v_code) > 200 then
        return wallet_private.err('NOT_FOUND');
    end if;
    if v_code ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' then
        select * into r from public.tickets t where t.id = v_code::uuid for update;
    else
        select * into r from public.tickets t where t.code = v_code for update;
    end if;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;

    v_info := jsonb_build_object(
        'ticket_id', r.id, 'quantity', r.quantity, 'pass', r.tier->>'name',
        'holder', (select nullif(btrim(pr.display_name), '') from public.profiles pr where pr.id = r.user_id),
        'used_at', r.used_at);
    if r.event_id <> v_ref then
        return wallet_private.err('WRONG_PARTY') || v_info || jsonb_build_object('party', r.event->>'name');
    end if;
    if r.status = 'Cancelled' then
        return wallet_private.err('CANCELLED') || v_info;
    end if;
    if r.status = 'Used' then
        return wallet_private.err('ALREADY_USED') || v_info || wallet_private.check_in_counts(v_ref);
    end if;
    if r.payment_status <> 'paid' or r.status <> 'Confirmed' then
        return wallet_private.err('NOT_PAID') || v_info;
    end if;

    update public.tickets t set status = 'Used', used_at = now(), used_by = v_actor where t.id = r.id;
    return jsonb_build_object('ok', true) || v_info || jsonb_build_object('used_at', now())
           || wallet_private.check_in_counts(v_ref);
end;
$$;

create function public.party_check_in_stats(p_eid int)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
    v_ref     text;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if p_eid is null or not wallet_private.is_party_admin(v_actor, p_eid) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    select e.event_ref into v_ref from wallet.events e where e.eid = p_eid;
    if v_ref is null then
        return wallet_private.err('NOT_FOUND');
    end if;
    return jsonb_build_object('ok', true) || wallet_private.check_in_counts(v_ref);
end;
$$;

revoke all on function wallet_private.check_in_counts(text)    from public, anon, authenticated, service_role;
revoke all on function public.ticket_check_in(text, int)        from public, anon, authenticated, service_role;
revoke all on function public.party_check_in_stats(int)         from public, anon, authenticated, service_role;
grant execute on function public.ticket_check_in(text, int)     to authenticated;
grant execute on function public.party_check_in_stats(int)      to authenticated;
