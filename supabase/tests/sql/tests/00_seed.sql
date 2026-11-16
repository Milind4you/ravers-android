-- Sandbox seed (run twice by run.sh before this file).
do $$
declare
    v_owner uuid := '0000000f-0000-4000-8000-000000000001';
    n int;
    r record;
begin
    select count(*) into n from wallet.events
     where event_ref in ('evt-void-frequency', 'evt-bassment-004', 'evt-bassment-005')
       and status = 'open' and starts_at > now() and ends_at > starts_at;
    perform tst.eq(n, 3, 'seed: 3 curated events, open, in the future');

    select count(*) into n from wallet.organizers;
    perform tst.eq(n, 1, 'seed: 1 organizer');

    select count(*) into n from wallet.vendors v join wallet.events e on e.eid = v.eid
     where e.event_ref like 'evt-%' and v.status = 'active';
    perform tst.eq(n, 6, 'seed: 2 vendors per event (bar + stall), not duplicated by the re-run');

    select count(*) into n from wallet.menu_items m where m.active and m.price > 0;
    perform tst.eq(n, 21, 'seed: menus (4 bar + 3 stall items per event)');

    perform tst.eq(wallet_private.is_admin(v_owner), true, 'seed: owner is admin');

    for r in select s.*, e.event_ref from wallet.staff s join wallet.events e on e.eid = s.eid where s.user_id = v_owner loop
        perform tst.eq(r.role, 'organizer', 'seed: owner role for ' || r.event_ref);
        perform tst.eq(r.pin_hash = extensions.crypt('1234', r.pin_hash), true, 'seed: PIN 1234 for ' || r.event_ref);
        perform tst.eq(r.pin_hash = extensions.crypt('0000', r.pin_hash), false, 'seed: wrong PIN rejected');
        perform tst.eq(r.organizer_id is not null, true, 'seed: organizer_id set');
    end loop;
    select count(*) into n from wallet.staff where user_id = v_owner;
    perform tst.eq(n, 3, 'seed: owner staff on all 3 events');

    perform tst.eq((select value from wallet.app_config where key = 'wallet_beta_users'),
                   jsonb_build_array(v_owner::text), 'seed: owner in beta list exactly once');
    perform tst.eq((select value from wallet.app_config where key = 'wallet_enabled'), 'false'::jsonb,
                   'seed: wallet_enabled stays false');

    perform tst.eq((wallet_private.flags_for(v_owner)->>'wallet_enabled')::boolean, true, 'seed: owner sees wallet');
    perform tst.eq(jsonb_array_length(wallet_private.flags_for(v_owner)->'staff'), 3, 'seed: owner staff flags');

    -- Test tokens: the seed granted the owner exactly once (it ran twice), 10,000 in one is_test lot.
    perform tst.eq((select count(*) from wallet.test_grants g join wallet.wallets w on w.id = g.wallet_id
                     where w.user_id = v_owner), 1::bigint, 'seed: owner has one test grant');
    perform tst.eq((select l.amount from wallet.test_grants g join wallet.wallets w on w.id = g.wallet_id
                      join wallet.lots l on l.id = g.lot_id where w.user_id = v_owner and l.is_test), 10000::bigint,
                   'seed: owner test lot 10,000');

    -- The seeded events show up for top-up.
    select count(*) into n from jsonb_array_elements(public.wallet_svc_open_events()->'events') x
     where x->>'event_ref' like 'evt-%';
    perform tst.eq(n, 3, 'seed: events listed by open_events');
end;
$$;
