-- Edge Function integration test seed (TEST ONLY; applied by pg_setup.ts after the migrations).
-- One live event, one organizer with a bar and a stall, an organizer user (supervisor PIN 1234),
-- a cashier, payers, an admin (Receive Tokens) and an outsider who is not in the beta list (wallet flag off for them).

insert into auth.users (id, email, email_confirmed_at) values
    ('0e000000-0000-4000-8000-0000000000a1', 'organizer@edge.test', now()),
    ('0e000000-0000-4000-8000-0000000000c1', 'cashier@edge.test',   now()),
    ('0e000000-0000-4000-8000-0000000000f1', 'outsider@edge.test',  now()),
    ('0e000000-0000-4000-8000-0000000000d1', 'admin@edge.test',     now());
insert into wallet.admins (user_id) values ('0e000000-0000-4000-8000-0000000000d1');
insert into auth.users (id, email, email_confirmed_at)
select ('0e000000-0000-4000-8000-0000000001' || lpad(i::text, 2, '0'))::uuid, 'payer' || i || '@edge.test', now()
  from generate_series(1, 14) i;

insert into wallet.events (event_ref, name, starts_at, ends_at)
values ('evt-edge-live', 'EDGE LIVE', now() - interval '1 hour', now() + interval '6 hours');

insert into wallet.organizers (id, name) values ('0e000000-0000-4000-8000-00000000000a', 'Edge Org');
insert into wallet.vendors (id, eid, organizer_id, name)
select '0e000000-0000-4000-8000-0000000000b1', eid, '0e000000-0000-4000-8000-00000000000a', 'Edge Bar'
  from wallet.events where event_ref = 'evt-edge-live';
insert into wallet.vendors (id, eid, organizer_id, name)
select '0e000000-0000-4000-8000-0000000000b2', eid, '0e000000-0000-4000-8000-00000000000a', 'Edge Stall'
  from wallet.events where event_ref = 'evt-edge-live';
insert into wallet.menu_items (vendor_id, name, price, sort) values
    ('0e000000-0000-4000-8000-0000000000b1', 'Cocktail', 450, 1),
    ('0e000000-0000-4000-8000-0000000000b1', 'Shot', 45, 2);

insert into wallet.staff (user_id, eid, role, organizer_id, vendor_id, pin_hash)
select '0e000000-0000-4000-8000-0000000000a1', eid, 'organizer', '0e000000-0000-4000-8000-00000000000a', null,
       extensions.crypt('1234', extensions.gen_salt('bf'))
  from wallet.events where event_ref = 'evt-edge-live';
insert into wallet.staff (user_id, eid, role, organizer_id, vendor_id)
select '0e000000-0000-4000-8000-0000000000c1', eid, 'staff', null, '0e000000-0000-4000-8000-0000000000b1'
  from wallet.events where event_ref = 'evt-edge-live';

-- Global flag stays off; everyone except the outsider is in the beta list.
update wallet.app_config
   set value = (select jsonb_agg(id::text order by id) from auth.users where email <> 'outsider@edge.test')
 where key = 'wallet_beta_users';
-- The parallel test fires far more than 60 redeems a minute.
update wallet.app_config set value = '100000'::jsonb where key = 'redeem_rate_per_min';
