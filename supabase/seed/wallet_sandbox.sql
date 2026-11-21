-- Wallet sandbox seed (docs/wallet/CONTRACT.md section 2). Dummy money only.
--
-- Usage:
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v owner_email='you@example.com' -f supabase/seed/wallet_sandbox.sql
--
-- Maps the 3 curated events (evt-void-frequency, evt-bassment-004, evt-bassment-005) into wallet.events
-- with start/end times in the future, creates 1 organizer and 2 vendors (bar + food stall) with menus
-- for each event, and makes owner_email an admin plus organizer (supervisor PIN 1234) for all 3 events.
-- Adds the owner to wallet_beta_users. wallet_enabled stays as it is (false by default).
-- Seeds wallet.catalog_prices (token checkout prices) from the app catalog.
-- Keeps public.parties (202611210010) dates in step with the seeded events; never touches the pass prices of
-- a party in public.parties.
-- Turns test tokens on (wallet.app_config test_tokens_enabled = true) and grants every existing user their
-- one-off 10,000 test tokens: this seed is for the sandbox-gateway project only, never production.
-- Re-runnable: fixed ids and ON CONFLICT everywhere.

\if :{?owner_email}
\else
    \echo 'wallet_sandbox.sql: pass -v owner_email=<email of an existing auth.users row>'
    \quit
\endif

select set_config('wallet_seed.owner_email', :'owner_email', false);

do $$
declare
    v_owner uuid;
    v_org   uuid := 'a0000000-0000-4000-8000-000000000001';
    v_eid   int;
    v_bar   uuid;
    v_stall uuid;
    r       record;
begin
    select u.id into v_owner
      from auth.users u
     where lower(u.email) = lower(current_setting('wallet_seed.owner_email'));
    if v_owner is null then
        raise exception 'wallet_sandbox.sql: no auth.users row with email %', current_setting('wallet_seed.owner_email');
    end if;

    insert into wallet.organizers (id, name, payout_ref)
    values (v_org, 'RAVERS Sandbox Organizer', 'sandbox-manual-transfer')
    on conflict (id) do update set name = excluded.name;

    for r in
        select * from (values
            ('evt-void-frequency', 'VOID FREQUENCY', 8, 1),
            ('evt-bassment-004',   'BASSMENT 004',   9, 2),
            ('evt-bassment-005',   'BASSMENT 005',   9, 3)
        ) as t(event_ref, name, days_ahead, n)
    loop
        -- Doors 21:00 (IST) days_ahead from today, ending 7 hours later.
        insert into wallet.events (event_ref, name, starts_at, ends_at)
        values (r.event_ref, r.name,
                ((now() at time zone 'Asia/Kolkata')::date + r.days_ahead + time '21:00') at time zone 'Asia/Kolkata',
                ((now() at time zone 'Asia/Kolkata')::date + r.days_ahead + time '21:00') at time zone 'Asia/Kolkata'
                    + interval '7 hours')
        on conflict (event_ref) do update
            set name = excluded.name, starts_at = excluded.starts_at, ends_at = excluded.ends_at
          where wallet.events.status = 'open';
        select e.eid into strict v_eid from wallet.events e where e.event_ref = r.event_ref;

        v_bar   := ('b0000000-0000-4000-8000-00000000000' || r.n)::uuid;
        v_stall := ('c0000000-0000-4000-8000-00000000000' || r.n)::uuid;

        insert into wallet.vendors (id, eid, organizer_id, name) values
            (v_bar,   v_eid, v_org, 'Main Bar'),
            (v_stall, v_eid, v_org, 'Food Stall')
        on conflict (id) do update set name = excluded.name, eid = excluded.eid, organizer_id = excluded.organizer_id;

        insert into wallet.menu_items (id, vendor_id, name, price, sort) values
            (('d' || r.n || '000000-0000-4000-8000-000000000001')::uuid, v_bar,   'Water',    100, 1),
            (('d' || r.n || '000000-0000-4000-8000-000000000002')::uuid, v_bar,   'Red Bull', 500, 2),
            (('d' || r.n || '000000-0000-4000-8000-000000000003')::uuid, v_bar,   'Beer',    1000, 3),
            (('d' || r.n || '000000-0000-4000-8000-000000000004')::uuid, v_bar,   'Cocktail', 2000, 4),
            (('e' || r.n || '000000-0000-4000-8000-000000000001')::uuid, v_stall, 'Fries',    100, 1),
            (('e' || r.n || '000000-0000-4000-8000-000000000002')::uuid, v_stall, 'Momos',    500, 2),
            (('e' || r.n || '000000-0000-4000-8000-000000000003')::uuid, v_stall, 'Burger',  1000, 3)
        on conflict (id) do update set name = excluded.name, price = excluded.price, sort = excluded.sort,
                                      vendor_id = excluded.vendor_id, active = true;

        insert into wallet.staff (user_id, eid, role, organizer_id, vendor_id, pin_hash)
        values (v_owner, v_eid, 'organizer', v_org, null, extensions.crypt('1234', extensions.gen_salt('bf')))
        on conflict (user_id, eid) do update
            set role = 'organizer', organizer_id = excluded.organizer_id, vendor_id = null,
                pin_hash = excluded.pin_hash;
    end loop;

    insert into wallet.admins (user_id) values (v_owner) on conflict (user_id) do nothing;

    update wallet.app_config c
       set value = c.value || jsonb_build_array(v_owner::text)
     where c.key = 'wallet_beta_users'
       and not (c.value ? v_owner::text);

    raise notice 'wallet sandbox seeded for % (%)', current_setting('wallet_seed.owner_email'), v_owner;
end;
$$;

-- Parties (202611210010) keep their wallet.events row in step: a seeded party nobody has edited takes the
-- dates the loop above just gave its event; a party a super admin has saved keeps its own name and dates
-- (they win over the seed). Skipped on a database where 202611210010 has not been applied yet.
do $$
begin
    if to_regclass('public.parties') is null then
        raise notice 'public.parties missing: parties not synced';
        return;
    end if;
    update public.parties p
       set starts_at = e.starts_at, ends_at = e.ends_at
      from wallet.events e
     where e.event_ref = p.id and p.updated_by is null
       and p.id in ('evt-void-frequency', 'evt-bassment-004', 'evt-bassment-005')
       and (p.starts_at, p.ends_at) is distinct from (e.starts_at, e.ends_at);
    update wallet.events e
       set name = p.name, starts_at = p.starts_at, ends_at = p.ends_at
      from public.parties p
     where e.event_ref = p.id and p.updated_by is not null and p.status <> 'draft' and e.status = 'open'
       and (e.name, e.starts_at, e.ends_at) is distinct from (p.name, p.starts_at, p.ends_at);
end;
$$;

-- Token checkout prices (wallet.catalog_prices), from the app catalog: products in
-- features/home/HomeStore.kt, passes ('<event_ref>:<pass id>') in features/party/PartyStore.kt. The server
-- table is the source of truth for spend_tokens_for_order / _ticket; an app price change needs a matching row.
-- Skipped on a database where 202611170001 (which creates the table) has not been applied yet.
do $$
begin
    if to_regclass('wallet.catalog_prices') is null then
        raise notice 'wallet.catalog_prices missing: catalog prices not seeded';
        return;
    end if;
    create temp table seed_prices (kind text, ref text, price bigint) on commit drop;
    insert into seed_prices (kind, ref, price) values
        ('product', 'sin-1',     4999),
        ('product', 'drop-a',    4499),
        ('product', 'drop-b',    5499),
        ('product', 'drop-c',    7199),
        ('product', 'catalog-a', 1999),
        ('product', 'catalog-b', 2499),
        ('product', 'catalog-c', 3499),
        ('product', 'catalog-d', 5499),
        ('product', 'catalog-e', 3599),
        ('product', 'catalog-f', 7199),
        ('pass', 'evt-void-frequency:p1',    799),
        ('pass', 'evt-void-frequency:p2',    999),
        ('pass', 'evt-void-frequency:pit',  1299),
        ('pass', 'evt-void-frequency:deck', 2499),
        ('pass', 'evt-bassment-004:p1',      899),
        ('pass', 'evt-bassment-004:pit',    1399),
        ('pass', 'evt-bassment-004:deck',   2799),
        ('pass', 'evt-bassment-005:p1',      899),
        ('pass', 'evt-bassment-005:pit',    1399),
        ('pass', 'evt-bassment-005:deck',   2799);
    -- Once a party is in public.parties (202611210010) its pass prices belong to it (super admins edit them
    -- through party_save): the seed leaves them alone. Dynamic SQL, as the table may not exist yet.
    if to_regclass('public.parties') is not null then
        execute $q$delete from seed_prices s
                    where s.kind = 'pass'
                      and exists (select 1 from public.parties p where p.id = split_part(s.ref, ':', 1))$q$;
    end if;
    insert into wallet.catalog_prices (kind, ref, price)
    select s.kind, s.ref, s.price from seed_prices s
    on conflict (kind, ref) do update set price = excluded.price;
end;
$$;

-- Test tokens: on for this sandbox project, and every existing user gets their one-off grant (new users get
-- theirs when their wallet is created). Re-runnable: nobody is granted twice. Skipped on a database where
-- 202611170005 has not been applied yet.
do $$
begin
    if to_regprocedure('wallet_private.grant_test_tokens_all()') is null then
        raise notice 'wallet_private.grant_test_tokens_all missing: test tokens not enabled';
        return;
    end if;
    update wallet.app_config set value = 'true'::jsonb where key = 'test_tokens_enabled';
    raise notice 'test tokens granted to % users', wallet_private.grant_test_tokens_all();
end;
$$;
