-- 0027 · Security hardening (from the 2026-11-27 security review).
--
-- Plain words:
--   1. Booking a pass: the server now uses ITS price, pass name and perks (never the phone's), and refuses
--      when the pass is sold out. Before, a changed app could store a fake pass name/price on its booking.
--   2. Shop orders: every item's price must match the server price list (wallet.catalog_prices).
--   3. Rate limits: one person can't flood chat, swipes, reports, bookings, orders or saved payments.
--   4. Permissions: app users lose TRUNCATE/TRIGGER/REFERENCES rights they never needed.
--   5. Profile photos: images only (JPEG/PNG/WebP/HEIC), 5 MB max.
--   6. Saved payment preferences: the stricter table + checkout function the apps were written for
--      (from Ravers-ios/supabase/migrations/202610310002, never applied). Replaces 0026's table (empty).

-- ── 1. Saved payment preferences ──────────────────────────────────────────────────────────
drop table if exists public.payment_methods cascade;
create table public.payment_methods (
    id uuid primary key,
    user_id uuid not null references auth.users(id) on delete cascade,
    kind text not null check (kind in ('upi', 'card')),
    upi_id text,
    cardholder_name text,
    card_brand text,
    card_last_four text,
    expiry_month integer,
    expiry_year integer,
    created_at timestamptz not null default now(),
    check (
        (kind = 'upi' and upi_id is not null and length(split_part(upi_id, '@', 1)) between 1 and 256
         and upi_id ~ '^[a-zA-Z0-9._-]+@[a-zA-Z][a-zA-Z0-9.-]{1,63}$'
         and cardholder_name is null and card_brand is null and card_last_four is null
         and expiry_month is null and expiry_year is null)
        or
        (kind = 'card' and upi_id is null and length(btrim(cardholder_name)) between 1 and 100
         and card_brand in ('Visa', 'Mastercard', 'RuPay', 'Amex', 'Other')
         and card_last_four ~ '^[0-9]{4}$' and expiry_month between 1 and 12
         and expiry_year between 2026 and 2100)
    )
);
comment on table public.payment_methods is 'Saved payment preferences: a UPI ID or card brand + last 4 digits. Never a full card number, CVV or PIN.';
create index payment_methods_owner on public.payment_methods(user_id, created_at desc);
alter table public.payment_methods enable row level security;
create policy payment_methods_own_select on public.payment_methods for select to authenticated
    using (user_id = (select auth.uid()));
create policy payment_methods_own_insert on public.payment_methods for insert to authenticated
    with check (user_id = (select auth.uid()));
create policy payment_methods_own_update on public.payment_methods for update to authenticated
    using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
create policy payment_methods_own_delete on public.payment_methods for delete to authenticated
    using (user_id = (select auth.uid()));
revoke all on public.payment_methods from public, anon, authenticated;
grant select, delete on public.payment_methods to authenticated;
grant insert (id, user_id, kind, upi_id, cardholder_name, card_brand, card_last_four, expiry_month, expiry_year),
      update (id, user_id, kind, upi_id, cardholder_name, card_brand, card_last_four, expiry_month, expiry_year)
      on public.payment_methods to authenticated;

alter table public.orders add column if not exists payment_method_id uuid
    references public.payment_methods(id) on delete set null;

-- ── 2. Shop orders: prices must match the server's list ───────────────────────────────────
-- Now SECURITY DEFINER (it reads the private price list); every read and write is filtered by the caller.
create or replace function public.place_product_order(p_id uuid, p_items jsonb, p_address jsonb, p_payment_method text, p_from_vault boolean)
 returns setof public.orders
 language plpgsql
 security definer
 set search_path to ''
as $function$
declare
    owner_id uuid := auth.uid();
    line jsonb;
    cart public.vault_items%rowtype;
    quantity_value integer;
    price_value integer;
    server_price bigint;
    total_value bigint := 0;
begin
    if owner_id is null then
        raise exception 'Sign in before placing an order.' using errcode = '42501';
    end if;
    if p_id is null or p_from_vault is null then
        raise exception 'Missing checkout request.' using errcode = '22023';
    end if;
    -- Serialize retries of this request, including concurrent responses lost in transit.
    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(owner_id::text || p_id::text, 0));
    if exists (select 1 from public.orders where id = p_id and user_id = owner_id) then
        return query select * from public.orders where id = p_id and user_id = owner_id;
        return;
    end if;
    if exists (select 1 from public.orders where id = p_id) then
        raise exception 'Check the order request.' using errcode = '22023';
    end if;
    if p_items is null or jsonb_typeof(p_items) <> 'array' then
        raise exception 'Select items to order.' using errcode = '22023';
    end if;
    if jsonb_array_length(p_items) not between 1 and 100 or
       (select count(distinct value->>'id') from jsonb_array_elements(p_items)) <> jsonb_array_length(p_items) then
        raise exception 'Check the selected order items.' using errcode = '22023';
    end if;
    if p_payment_method is null or p_payment_method not in ('upi', 'card') or
       p_address is null or jsonb_typeof(p_address) <> 'object' or
       exists (select 1 from unnest(array['name','phone','line','city','pincode']) as field
               where length(btrim(coalesce(p_address->>field, ''))) not between 1 and 500) then
        raise exception 'Check the delivery address and payment method.' using errcode = '22023';
    end if;

    for line in select value from jsonb_array_elements(p_items) order by value->>'id' loop
        if coalesce(length(line->>'id'), 0) = 0 or
           coalesce(length(line->'product'->>'id'), 0) = 0 or
           coalesce(jsonb_typeof(line->'quantity'), '') <> 'number' or
           coalesce(jsonb_typeof(line->'product'->'price'), '') <> 'number' then
            raise exception 'Invalid order item.' using errcode = '22023';
        end if;
        if (line->>'quantity')::numeric <> trunc((line->>'quantity')::numeric) or
           (line->'product'->>'price')::numeric <> trunc((line->'product'->>'price')::numeric) then
            raise exception 'Invalid quantity or price.' using errcode = '22023';
        end if;
        quantity_value := (line->>'quantity')::integer;
        price_value := (line->'product'->>'price')::integer;
        if quantity_value not between 1 and 99 or price_value not between 0 and 10000000 then
            raise exception 'Invalid quantity or price.' using errcode = '22023';
        end if;
        -- The server's price is the only price.
        select c.price into server_price from wallet.catalog_prices c
         where c.kind = 'product' and c.ref = line->'product'->>'id';
        if server_price is null then
            raise exception 'This item is no longer available.' using errcode = '22023';
        end if;
        if server_price <> price_value then
            raise exception 'Prices changed. Refresh and try checkout again.' using errcode = '22023';
        end if;
        total_value := total_value + quantity_value::bigint * server_price;
        if total_value > 1000000000 then
            raise exception 'Order total is too large.' using errcode = '22023';
        end if;
        if p_from_vault then
            select * into cart from public.vault_items
            where user_id = owner_id and id = line->>'id' for update;
            if not found or cart.quantity <> quantity_value or cart.product <> line->'product'
               or cart.size is distinct from (line->>'size') then
                raise exception 'Your Vault changed. Refresh it and try checkout again.' using errcode = '22023';
            end if;
        end if;
    end loop;

    insert into public.orders(id, user_id, items, shipping_address, total, payment_method, checkout_source)
    values(p_id, owner_id, p_items, p_address, total_value::integer, p_payment_method,
           case when p_from_vault then 'vault' else 'direct' end);
    if p_from_vault then
        delete from public.vault_items
        where user_id = owner_id and id in (select value->>'id' from jsonb_array_elements(p_items));
    end if;
    return query select * from public.orders where id = p_id and user_id = owner_id;
end;
$function$;
revoke all on function public.place_product_order(uuid, jsonb, jsonb, text, boolean) from public, anon, authenticated;
grant execute on function public.place_product_order(uuid, jsonb, jsonb, text, boolean) to authenticated;

create or replace function public.place_product_order_with_payment(
    p_id uuid, p_items jsonb, p_address jsonb, p_from_vault boolean, p_method uuid
) returns setof public.orders language plpgsql security definer set search_path = '' as $$
declare chosen public.payment_methods; actor uuid := auth.uid();
begin
    if actor is null or not exists (select 1 from auth.users u where u.id = actor
        and u.email_confirmed_at is not null and not coalesce(u.is_anonymous, false)) then
        raise exception 'Sign in with a verified account.' using errcode = '42501';
    end if;
    select * into chosen from public.payment_methods where id = p_method and user_id = actor;
    if not found then raise exception 'Choose one of your saved payment preferences.' using errcode = '42501'; end if;
    if chosen.kind = 'card' and chosen.expiry_year * 12 + chosen.expiry_month <
        extract(year from current_date)::integer * 12 + extract(month from current_date)::integer then
        raise exception 'This card preference has expired. Update it before checkout.' using errcode = '22023';
    end if;
    perform public.place_product_order(p_id, p_items, p_address, chosen.kind, p_from_vault);
    update public.orders set payment_method_id = chosen.id, payment_method = chosen.kind
        where id = p_id and user_id = actor and payment_method_id is null
        and payment_status = 'pending' and status = 'Placed';
    return query select * from public.orders where id = p_id and user_id = actor;
end;
$$;
revoke all on function public.place_product_order_with_payment(uuid, jsonb, jsonb, boolean, uuid) from public, anon, authenticated;
grant execute on function public.place_product_order_with_payment(uuid, jsonb, jsonb, boolean, uuid) to authenticated;

-- ── 3. Booking a pass: server price, server pass details, seat limit ──────────────────────
create or replace function public.book_ticket(p_id uuid, p_event jsonb, p_tier jsonb, p_quantity integer)
 returns jsonb
 language plpgsql
 security definer
 set search_path to ''
as $function$
declare
    v_user   uuid := auth.uid();
    v_event  text := p_event->>'id';
    v_pass   text := nullif(p_tier->>'id', '');
    v_status text;
    v_passes jsonb;
    v_tier   jsonb;
    v_price  bigint;
    v_cap    integer;
    v_sold   integer;
begin
    if v_user is null or p_id is null or v_event is null or v_event = '' or v_pass is null
       or jsonb_typeof(p_event) is distinct from 'object' or jsonb_typeof(p_tier) is distinct from 'object'
       or p_quantity is null or p_quantity < 1 or p_quantity > 20 then
        return wallet_private.err('BAD_REQUEST');
    end if;
    -- A retry with the same id returns that booking.
    if exists (select 1 from public.tickets t where t.id = p_id) then
        if exists (select 1 from public.tickets t where t.id = p_id and t.user_id = v_user and t.event_id = v_event) then
            return jsonb_build_object('ok', true, 'id', p_id);
        end if;
        return wallet_private.err('BAD_REQUEST');
    end if;

    select p.status, p.passes into v_status, v_passes from public.parties p where p.id = v_event;
    if v_status is distinct from 'published' then
        return wallet_private.err('NOT_FOUND');
    end if;
    select x into v_tier from jsonb_array_elements(coalesce(v_passes, '[]'::jsonb)) x where x->>'id' = v_pass limit 1;
    if v_tier is null then
        return wallet_private.err('NOT_FOUND');
    end if;
    -- Same price the payment step charges.
    v_price := coalesce(wallet_private.pass_catalog_price(v_event, v_pass, 1), (v_tier->>'price')::bigint);
    if v_price is null or v_price < 0 then
        return wallet_private.err('NOT_FOUND');
    end if;

    -- One booking at a time per pass, so two phones can't both take the last seats.
    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended('book:' || v_event || ':' || v_pass, 0));
    v_cap := case when jsonb_typeof(v_tier->'capacity') = 'number' then (v_tier->>'capacity')::int end;
    if v_cap is not null then
        select coalesce(sum(t.quantity), 0)::int into v_sold
          from public.tickets t
         where t.event_id = v_event and t.tier->>'id' = v_pass
           and (t.payment_status = 'paid'
                or (t.payment_status = 'pending' and t.status <> 'Cancelled'
                    and t.booked_at > now() - interval '30 minutes'));
        if v_sold + p_quantity > v_cap then
            return wallet_private.err('SOLD_OUT');
        end if;
    end if;

    -- The phone's extra display fields are kept, but name, perks, price and capacity come from the server.
    v_tier := p_tier || v_tier || jsonb_build_object('price', v_price);
    insert into public.tickets (id, user_id, event_id, event, tier, quantity, total, payment_status, status)
    values (p_id, v_user, v_event, p_event, v_tier, p_quantity, v_price * p_quantity, 'pending', 'Pending');
    return jsonb_build_object('ok', true, 'id', p_id);
end;
$function$;

-- ── 4. Rate limits ────────────────────────────────────────────────────────────────────────
-- A trigger counts the same person's recent rows in that table. Args: who column, time column,
-- max rows, window in seconds. Table and column names come from the trigger definition, never from users.
create or replace function wallet_private.rate_limit() returns trigger
 language plpgsql
 security definer
 set search_path to ''
as $function$
declare
    v_who uuid;
    v_n   integer;
begin
    execute format('select ($1).%I', tg_argv[0]) into v_who using new;
    if v_who is null then
        return new;
    end if;
    execute format('select count(*) from %I.%I where %I = $1 and %I > now() - $2',
                   tg_table_schema, tg_table_name, tg_argv[0], tg_argv[1])
       into v_n using v_who, make_interval(secs => tg_argv[3]::int);
    if v_n >= tg_argv[2]::int then
        raise exception 'Too many requests. Please wait a moment and try again.'
            using errcode = '54000', hint = 'RATE_LIMITED';
    end if;
    return new;
end;
$function$;
revoke all on function wallet_private.rate_limit() from public, anon, authenticated;

drop trigger if exists rate_limit on public.partner_messages;
create trigger rate_limit before insert on public.partner_messages
    for each row execute function wallet_private.rate_limit('sender_id', 'created_at', '30', '60');
drop trigger if exists rate_limit on public.event_chat_messages;
create trigger rate_limit before insert on public.event_chat_messages
    for each row execute function wallet_private.rate_limit('sender_id', 'created_at', '20', '60');
drop trigger if exists rate_limit on public.partner_swipes;
create trigger rate_limit before insert on public.partner_swipes
    for each row execute function wallet_private.rate_limit('swiper_id', 'created_at', '120', '60');
drop trigger if exists rate_limit on public.partner_reports;
create trigger rate_limit before insert on public.partner_reports
    for each row execute function wallet_private.rate_limit('reporter_id', 'created_at', '10', '3600');
drop trigger if exists rate_limit on public.tickets;
create trigger rate_limit before insert on public.tickets
    for each row execute function wallet_private.rate_limit('user_id', 'booked_at', '20', '600');
drop trigger if exists rate_limit on public.orders;
create trigger rate_limit before insert on public.orders
    for each row execute function wallet_private.rate_limit('user_id', 'placed_at', '20', '600');
drop trigger if exists rate_limit on public.payment_methods;
create trigger rate_limit before insert on public.payment_methods
    for each row execute function wallet_private.rate_limit('user_id', 'created_at', '20', '3600');

-- ── 5. Permissions app users never needed ─────────────────────────────────────────────────
revoke truncate, trigger, references on all tables in schema public from anon, authenticated;
revoke truncate, trigger, references on all tables in schema wallet from anon, authenticated;
revoke truncate, trigger, references on all tables in schema social_private from anon, authenticated;
alter default privileges for role postgres in schema public revoke truncate, trigger, references on tables from anon, authenticated;
revoke execute on function public.touch_updated_at() from public, anon, authenticated;
revoke execute on function public.dj_applications_touch() from public, anon, authenticated;

-- ── 6. Profile photos: images only, 5 MB max ──────────────────────────────────────────────
update storage.buckets
   set file_size_limit = 5242880,
       allowed_mime_types = array['image/jpeg', 'image/png', 'image/webp', 'image/heic', 'image/heif']
 where id = 'profile-images';
