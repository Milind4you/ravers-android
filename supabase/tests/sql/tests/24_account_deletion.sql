-- Account deletion (202611240015): deleting the auth user keeps orders and tickets, without the user.

do $$
declare
    u   uuid := tst.mk_user('00000024-0000-4000-8000-000000000001', 'u1.24@test');
    ord uuid;
    tkt uuid;
begin
    insert into public.orders (user_id, items, shipping_address, total, payment_method, checkout_source)
    values (u, '[{"id":"l1","product":{"id":"sin-1"},"quantity":1}]', '{"city":"Pune"}', 999, 'upi', 'direct')
    returning id into ord;
    insert into public.tickets (user_id, event_id, event, tier, quantity, total)
    values (u, 'e24', '{"id":"e24"}', '{"price":500}', 1, 500) returning id into tkt;

    delete from auth.users where id = u;

    perform tst.eq((select count(*) from public.orders where id = ord)::int, 1, 'order kept');
    perform tst.eq((select user_id from public.orders where id = ord) is null, true, 'order unlinked');
    perform tst.eq((select count(*) from public.tickets where id = tkt)::int, 1, 'ticket kept');
    perform tst.eq((select user_id from public.tickets where id = tkt) is null, true, 'ticket unlinked');
end;
$$;
