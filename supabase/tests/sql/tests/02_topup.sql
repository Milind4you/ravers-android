-- Top-ups (universal): create, credit into a lot, idempotent replay, amount mismatch, legacy eid overload,
-- no dependence on events.
do $$
declare
    u      uuid := tst.mk_user('00000002-0000-4000-8000-000000000001', 'topup1@test');
    u2     uuid := tst.mk_user('00000002-0000-4000-8000-000000000002', 'topup2@test');
    nobody uuid := '00000002-0000-4000-8000-0000000000ff';
    e      int  := tst.mk_event('t02-live');
    j      jsonb;
    v_tid  uuid;
    v_wid  uuid;
    n      int;
begin
    -- user without a wallet
    j := public.wallet_svc_get_wallet(u);
    perform tst.ok(j, 'get_wallet without wallet');
    perform tst.eq(j->'wallet_id', 'null'::jsonb, 'no wallet yet');
    perform tst.eq((j->>'balance')::bigint, 0::bigint, 'no wallet: balance 0');
    perform tst.eq(j->'lots', '[]'::jsonb, 'no lots yet');
    perform tst.eq(j->'next_expiry', 'null'::jsonb, 'no next_expiry yet');
    perform tst.eq(j->'history', '[]'::jsonb, 'no history yet');
    perform tst.eq((j->>'server_time_ms')::bigint > 1700000000000, true, 'server_time_ms present');

    -- validation
    perform tst.code(public.wallet_svc_create_topup(u, 99, 'dummy', 'dummy_order_t02_low'), 'TOPUP_INVALID', 'below min_topup');
    perform tst.code(public.wallet_svc_create_topup(u, 10001, 'dummy', 'dummy_order_t02_high'), 'TOPUP_INVALID', 'above max_topup');
    perform tst.code(public.wallet_svc_create_topup(u, 500, 'dummy', ''), 'BAD_REQUEST', 'empty order id');
    perform tst.code(public.wallet_svc_create_topup(u, null::bigint, 'dummy', 'dummy_order_t02_null'), 'BAD_REQUEST', 'null amount');
    perform tst.code(public.wallet_svc_create_topup(nobody, 500, 'dummy', 'dummy_order_t02_nobody'), 'UNAUTHENTICATED', 'unknown user');
    perform tst.code(public.wallet_svc_create_topup(u, e, 99, 'dummy', 'dummy_order_t02_low5'), 'TOPUP_INVALID', 'legacy overload validates too');
    perform tst.eq((select count(*) from wallet.topups t join wallet.wallets w on w.id = t.wallet_id where w.user_id = u), 0::bigint,
                   'declined top-ups wrote nothing');

    -- create (boundaries are inclusive)
    perform tst.ok(public.wallet_svc_create_topup(u, 100, 'dummy', 'dummy_order_t02_min'), 'min_topup inclusive');
    perform tst.ok(public.wallet_svc_create_topup(u, 10000, 'dummy', 'dummy_order_t02_max'), 'max_topup inclusive');
    j := public.wallet_svc_create_topup(u, 500, 'dummy', 'dummy_order_t02_1');
    perform tst.ok(j, 'create_topup');
    v_tid := (j->>'topup_id')::uuid;
    v_wid := tst.wallet_of(u);
    perform tst.eq(v_wid is not null, true, 'create_topup created the wallet');
    perform tst.eq((select eid from wallet.topups where id = v_tid), null::int, 'universal topup has no event');
    -- same order id + same request is idempotent; a different request is not
    perform tst.eq((public.wallet_svc_create_topup(u, 500, 'dummy', 'dummy_order_t02_1')->>'topup_id')::uuid, v_tid,
                   'create_topup replay returns the same topup');
    perform tst.eq((public.wallet_svc_create_topup(u, e, 500, 'dummy', 'dummy_order_t02_1')->>'topup_id')::uuid, v_tid,
                   'legacy overload replay (eid ignored) returns the same topup');
    perform tst.code(public.wallet_svc_create_topup(u, 600, 'dummy', 'dummy_order_t02_1'), 'TOPUP_INVALID', 'order id reuse, other amount');
    perform tst.eq(tst.wallet_of(u2), null::uuid, 'u2 has no wallet yet');
    perform tst.code(public.wallet_svc_create_topup(u2, 500, 'dummy', 'dummy_order_t02_1'), 'TOPUP_INVALID', 'order id reuse, other user');
    -- regression: the decline must not leave a wallet behind (it would also block account deletion)
    perform tst.eq(tst.wallet_of(u2), null::uuid, 'TOPUP_INVALID decline created no wallet');

    -- topup_owner
    j := public.wallet_svc_topup_owner(v_tid);
    perform tst.ok(j, 'topup_owner');
    perform tst.eq((j->>'user_id')::uuid, u, 'topup_owner user');
    perform tst.eq(j->>'gateway_order_id', 'dummy_order_t02_1', 'topup_owner order');
    perform tst.eq((j->>'amount')::bigint, 500::bigint, 'topup_owner amount');
    perform tst.eq(j->>'status', 'created', 'topup_owner status');
    perform tst.code(public.wallet_svc_topup_owner(gen_random_uuid()), 'NOT_FOUND', 'topup_owner unknown');

    -- amount mismatch credits nothing
    perform tst.code(public.wallet_svc_credit_topup('dummy_order_t02_1', 'dummy_pay_t02_1', 499), 'TOPUP_INVALID', 'credit amount mismatch');
    perform tst.eq((select count(*) from wallet.lots where wallet_id = v_wid), 0::bigint, 'mismatch: no lot created');
    perform tst.code(public.wallet_svc_credit_topup('dummy_order_nope', 'dummy_pay_nope', 500), 'NOT_FOUND', 'credit unknown order');

    -- credit
    j := public.wallet_svc_credit_topup('dummy_order_t02_1', 'dummy_pay_t02_1', 500);
    perform tst.ok(j, 'credit_topup');
    perform tst.eq(j->>'status', 'credited', 'credit status');
    perform tst.eq((j->>'balance')::bigint, 500::bigint, 'credit balance');
    perform tst.eq((j->>'topup_id')::uuid, v_tid, 'credit topup_id');
    perform tst.eq(tst.balance(u), 500::bigint, 'balance after credit');
    perform tst.eq((select count(*) from wallet.lots where wallet_id = v_wid), 1::bigint, 'one lot');
    perform tst.eq((select l.topup_id from wallet.lots l where l.wallet_id = v_wid), v_tid, 'lot belongs to the topup');
    perform tst.eq((select l.amount || '/' || l.remaining || '/' || l.status from wallet.lots l where l.wallet_id = v_wid), '500/500/open',
                   'lot amount/remaining/status');
    perform tst.eq((select l.expires_at = t.credited_at + interval '12 months'
                      from wallet.lots l join wallet.topups t on t.id = l.topup_id where l.topup_id = v_tid), true,
                   'lot expires 12 months after credited_at');
    perform tst.eq((select count(*) from wallet.purses where wallet_id = v_wid), 0::bigint, 'no per-event purse');

    -- idempotent replay of the same gateway_payment_id
    j := public.wallet_svc_credit_topup('dummy_order_t02_1', 'dummy_pay_t02_1', 500);
    perform tst.ok(j, 'credit replay');
    perform tst.eq(j->>'status', 'already_credited', 'credit replay status');
    perform tst.eq((j->>'balance')::bigint, 500::bigint, 'credit replay balance');
    perform tst.eq(tst.balance(u), 500::bigint, 'replay did not credit twice');
    perform tst.eq((select count(*) from wallet.lots where wallet_id = v_wid), 1::bigint, 'replay: still one lot');
    -- replay with a mismatched amount
    perform tst.code(public.wallet_svc_credit_topup('dummy_order_t02_1', 'dummy_pay_t02_1', 5000), 'TOPUP_INVALID', 'replay amount mismatch');
    -- a second, different payment id for an already-credited order: no double credit, alert raised
    j := public.wallet_svc_credit_topup('dummy_order_t02_1', 'dummy_pay_t02_other', 500);
    perform tst.eq(j->>'status', 'already_credited', 'second payment id is not credited');
    perform tst.eq(tst.balance(u), 500::bigint, 'still 500');
    perform tst.eq(exists (select 1 from wallet.alerts where kind = 'topup_duplicate_payment' and subject = v_tid::text), true,
                   'duplicate payment alert');
    -- a payment id that already credited another order cannot credit this one
    perform tst.code(public.wallet_svc_credit_topup('dummy_order_t02_min', 'dummy_pay_t02_1', 100), 'TOPUP_INVALID',
                     'payment id reused across orders');

    select count(*) into n from wallet.ledger_txns where kind = 'topup' and ref_id = v_tid;
    perform tst.eq(n, 1, 'exactly one topup txn');
    perform tst.eq((select amount from wallet.ledger_entries le join wallet.ledger_txns t on t.id = le.txn_id
                     where t.ref_id = v_tid and le.account_type = 'gateway_clearing' and le.account_id = 'ravers'), -500::bigint,
                   'gateway_clearing -500');
    perform tst.eq((select amount from wallet.ledger_entries le join wallet.ledger_txns t on t.id = le.txn_id
                     where t.ref_id = v_tid and le.account_type = 'purse' and le.account_id = v_wid::text), 500::bigint,
                   'universal purse +500');
    perform tst.eq(wallet_private.universal_purse_account(v_wid), v_wid::text, 'universal_purse_account = wallet id');
    perform tst.eq((select status from wallet.topups where id = v_tid), 'credited', 'topup row credited');
    perform tst.eq((select credited_at is not null from wallet.topups where id = v_tid), true, 'credited_at set');

    -- a second top-up adds up
    perform tst.eq(tst.topup(u, 250), 750::bigint, 'second top-up accumulates');
    perform tst.eq((select count(*) from wallet.lots where wallet_id = v_wid), 2::bigint, 'one lot per top-up');
    -- Both lots were credited in this transaction (same now()), so give the second a later expiry: spend /
    -- display order (expires_at, created_at, id) is then fixed instead of decided by the random lot id.
    update wallet.lots set expires_at = expires_at + interval '1 day' where wallet_id = v_wid and amount = 250;

    -- get_wallet
    j := public.wallet_svc_get_wallet(u);
    perform tst.ok(j, 'get_wallet');
    perform tst.eq((j->>'wallet_id')::uuid, v_wid, 'get_wallet wallet_id');
    perform tst.eq(j->>'status', 'active', 'get_wallet status');
    perform tst.eq((j->>'balance')::bigint, 750::bigint, 'get_wallet balance');
    perform tst.eq(jsonb_array_length(j->'lots'), 2, 'two lots');
    perform tst.eq((j->'lots'->0->>'remaining')::bigint, 500::bigint, 'soonest lot first');
    perform tst.eq((j->'next_expiry'->>'amount')::bigint, 500::bigint, 'next_expiry amount');
    perform tst.eq(j ? 'purses', false, 'no per-event purses');
    perform tst.eq(jsonb_array_length(j->'history'), 2, 'two credited top-ups in history');
    perform tst.eq(j->'history'->0->>'type', 'topup', 'history type');
    perform tst.eq(j->'history'->0->'eid', null::jsonb, 'topup history has no eid');
    perform tst.eq(j->'history'->0 ? 'vendor_name', false, 'topup history has no vendor_name');

    -- legacy 5-arg overload: the eid (even an unknown or ended one) is ignored
    j := public.wallet_svc_create_topup(u, -1, 300, 'dummy', 'dummy_order_t02_legacy');
    perform tst.ok(j, 'legacy overload with unknown eid');
    perform tst.eq((select eid from wallet.topups where id = (j->>'topup_id')::uuid), null::int, 'legacy overload stores no eid');
    perform tst.eq((public.wallet_svc_credit_topup('dummy_order_t02_legacy', 'dummy_pay_t02_legacy', 300)->>'balance')::bigint,
                   1050::bigint, 'legacy top-up credits the universal balance');

    -- open_events lists live events only
    perform tst.eq(exists (select 1 from jsonb_array_elements(public.wallet_svc_open_events()->'events') x
                            where (x->>'eid')::int = e), true, 'open_events includes live event');
end;
$$;

-- Top-ups no longer depend on any event: credit after an event ended or closed posts normally.
do $$
declare
    u   uuid := tst.mk_user('00000002-0000-4000-8000-000000000003', 'topup3@test');
    adm uuid := tst.mk_user('00000002-0000-4000-8000-000000000004', 'topup-admin@test');
    e   int  := tst.mk_event('t02-ending');
    j   jsonb;
begin
    insert into wallet.admins (user_id) values (adm);
    perform tst.ok(public.wallet_svc_create_topup(u, e, 300, 'dummy', 'dummy_order_t02_e1'), 'legacy topup naming the event');
    perform tst.ok(public.wallet_svc_create_topup(u, 200, 'dummy', 'dummy_order_t02_e2'), 'universal topup');

    -- the event ends: top-ups are still accepted (no EVENT_CLOSED)
    update wallet.events set starts_at = now() - interval '5 hours', ends_at = now() - interval '1 minute' where eid = e;
    perform tst.ok(public.wallet_svc_create_topup(u, e, 300, 'dummy', 'dummy_order_t02_e3'), 'top-up after ends_at');
    perform tst.eq(exists (select 1 from jsonb_array_elements(public.wallet_svc_open_events()->'events') x
                            where (x->>'eid')::int = e), false, 'ended event not in open_events');
    j := public.wallet_svc_credit_topup('dummy_order_t02_e1', 'dummy_pay_t02_e1', 300);
    perform tst.eq(j->>'status', 'credited', 'credit after ends_at posts');
    perform tst.eq(tst.balance(u), 300::bigint, 'balance 300');

    -- admin force-closes: nothing forfeited, balance untouched
    perform tst.ok(public.wallet_svc_close_event(adm, e, true), 'force close');
    perform tst.eq(tst.balance(u), 300::bigint, 'close does not touch the balance');

    -- money received after close: credited, never forfeited
    j := public.wallet_svc_credit_topup('dummy_order_t02_e2', 'dummy_pay_t02_e2', 200);
    perform tst.ok(j, 'credit after close');
    perform tst.eq(j->>'status', 'credited', 'credit after close status');
    perform tst.eq((j->>'balance')::bigint, 500::bigint, 'credit after close balance 500');
    perform tst.eq(exists (select 1 from wallet.alerts where kind = 'topup_after_close'), false, 'no topup_after_close alert');
    perform tst.eq((select count(*) from wallet.ledger_txns t join wallet.ledger_entries le on le.txn_id = t.id
                     where t.kind = 'forfeit' and le.account_id = tst.wallet_of(u)::text), 0::bigint, 'nothing forfeited');
    j := public.wallet_svc_get_wallet(u);
    perform tst.eq((select count(*) from jsonb_array_elements(j->'history') x where x->>'type' in ('expired', 'forfeit'))::int, 0,
                   'no expiry rows in history');
end;
$$;
