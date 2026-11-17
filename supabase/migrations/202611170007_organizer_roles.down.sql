-- Reverses 202611170007_organizer_roles.sql: drops party admins, organizer_overview, party_admin_set,
-- is_party_admin, the party column on admin receipts and the 9-arg admin_receive / wallet_svc_admin_receive;
-- restores admin_receive and wallet_svc_admin_receive (8 args), admin_find_replay, admin_receipts,
-- wallet_role (202611170005), flags_for
-- (202611050002) and the admin_role_log action check exactly as they were. Refuses while party admins,
-- party role changes or party-tagged receipts exist (the old schema cannot hold them; the audit trail and
-- per-party takings are not thrown away).

do $$
begin
    if exists (select 1 from wallet.party_admins)
       or exists (select 1 from wallet.admin_role_log l where l.action in ('party_add', 'party_remove'))
       or exists (select 1 from wallet.admin_receipts a where a.eid is not null) then
        raise exception 'cannot reverse: party admins, party role changes or party receipts exist';
    end if;
end $$;

drop function if exists public.organizer_overview();
drop function if exists public.party_admin_set(int, text, boolean);
drop function if exists public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint, int);
drop function if exists wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint, int);

-- The edge layer has already checked format, signature, the QR time window and amt == amount.
--   {ok:true, status:'APPROVED', receipt_id, amount, balance, replay}
--   {ok:false, status:'DECLINED', code: BAD_REQUEST | NOT_ADMIN | WRONG_EVENT | WALLET_FROZEN | AMOUNT_MISMATCH
--                                       | CODE_USED | ORDER_ALREADY_PAID | INSUFFICIENT_FUNDS}
-- balance is the payer's spendable balance after the receipt.
create function wallet_private.admin_receive(
    p_admin uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid bigint,
    p_amount bigint, p_order_id text, p_signed_ts bigint)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    c_declined constant jsonb := jsonb_build_object('status', 'DECLINED');
    v_wstatus  text;
    r_key      record;
    r_rec      record;
    v_balance  bigint;
    v_rid      uuid;
    v_new_rid  uuid;
    v_code     text;
    v_result   jsonb;
begin
    if p_admin is null or p_kid is null or p_ctr is null or p_wid is null or p_eid is null
       or p_amount is null or p_signed_ts is null
       or p_order_id is null or p_order_id !~ '^[A-Za-z0-9_-]{1,64}$'
       or p_kid < 1 or p_ctr < 0 or p_signed_ts < 0 then
        return wallet_private.err('BAD_REQUEST') || c_declined;
    end if;

    -- 1. Admins only.
    if not wallet_private.is_admin(p_admin) then
        return wallet_private.err('NOT_ADMIN') || c_declined;
    end if;

    -- 2. The normal Pay QR is universal (eid 0); a QR signed for an event belongs to that event's tills.
    if p_eid <> 0 then
        return wallet_private.err('WRONG_EVENT') || c_declined;
    end if;

    -- 3. A retry of a committed receipt keeps its original approval, even if the wallet or key has been
    --    blocked since (only the same admin, order and amount; anything else is checked below).
    select a.id, a.amount, a.balance_after into r_rec
      from wallet.admin_receipts a
     where a.kid = p_kid and a.ctr = p_ctr and a.admin_user = p_admin and a.order_id = p_order_id
       and a.amount = p_amount;
    if found then
        return jsonb_build_object('ok', true, 'status', 'APPROVED', 'receipt_id', r_rec.id,
                                  'amount', r_rec.amount, 'balance', r_rec.balance_after, 'replay', true);
    end if;

    -- 3b. Wallet active (FOR SHARE serialises with freeze; lots are locked after it), key active and
    --    belongs to the wid.
    select w.status into v_wstatus from wallet.wallets w where w.id = p_wid for share;
    if v_wstatus is distinct from 'active' then
        return wallet_private.err('WALLET_FROZEN') || c_declined;
    end if;
    select k.wallet_id, k.status into r_key from wallet.device_keys k where k.kid = p_kid;
    if not found or r_key.status <> 'active' or r_key.wallet_id <> p_wid then
        return wallet_private.err('WALLET_FROZEN') || c_declined;
    end if;

    -- 4. Amount within max_payment.
    if p_amount < 1 or p_amount > wallet_private.cfg_int('max_payment') then
        return wallet_private.err('AMOUNT_MISMATCH') || c_declined;
    end if;

    -- 5. Code already used? One (kid, ctr) space with till payments, under the same per-key lock as redeem.
    perform pg_advisory_xact_lock(1381388853 /* QR key */, hashtext(p_kid::text));
    select a.id, a.admin_user, a.order_id, a.amount, a.balance_after into r_rec
      from wallet.admin_receipts a
     where a.kid = p_kid and a.ctr = p_ctr;
    if found then
        -- A replay is the same signed QR taken by the same admin for the same order and amount.
        if r_rec.admin_user = p_admin and r_rec.order_id = p_order_id and r_rec.amount = p_amount then
            return jsonb_build_object('ok', true, 'status', 'APPROVED', 'receipt_id', r_rec.id,
                                      'amount', r_rec.amount, 'balance', r_rec.balance_after, 'replay', true);
        end if;
        return wallet_private.err('CODE_USED') || c_declined;
    end if;
    if exists (select 1 from wallet.payments p where p.kid = p_kid and p.ctr = p_ctr) then
        return wallet_private.err('CODE_USED') || c_declined;
    end if;

    -- 6. This admin's order id already used for another code?
    if exists (select 1 from wallet.admin_receipts a where a.admin_user = p_admin and a.order_id = p_order_id) then
        return wallet_private.err('ORDER_ALREADY_PAID') || c_declined;
    end if;

    -- 7-9 in a subtransaction so a lost race rolls back the debit.
    begin
        -- 7. Draw the lots (FIFO by expiry) only if they cover it.
        v_new_rid := gen_random_uuid();
        begin
            v_balance := wallet_private.consume_lots(p_wid, p_amount, 'admin_receipt', v_new_rid);
        exception
            when sqlstate 'RVR02' then
                v_code := 'INSUFFICIENT_FUNDS';
        end;
        if v_code is null then
            -- 8. Insert. (kid, ctr) is serialised by the key lock, so only a concurrent insert of the
            --    same (admin, order) can win.
            insert into wallet.admin_receipts (id, admin_user, kid, ctr, wallet_id, order_id, amount, signed_ts,
                                               balance_after)
            values (v_new_rid, p_admin, p_kid, p_ctr, p_wid, p_order_id, p_amount, p_signed_ts, v_balance)
            on conflict do nothing
            returning id into v_rid;
            if v_rid is null then
                v_code := 'ORDER_ALREADY_PAID';
                raise exception using errcode = 'RVR01', message = 'admin_receive rollback';
            end if;

            -- 9. Ledger: universal purse -amount / platform_revenue +amount; the test part is no revenue.
            perform wallet_private.ledger_post('admin_receipt', v_rid, null,
                                               'purse', wallet_private.universal_purse_account(p_wid),
                                               'platform_revenue', 'ravers', p_amount);
            perform wallet_private.test_reclass('admin_receipt', v_rid, null, 'platform_revenue', 'ravers');
            v_result := jsonb_build_object('ok', true, 'status', 'APPROVED', 'receipt_id', v_rid,
                                           'amount', p_amount, 'balance', v_balance, 'replay', false);
        end if;
    exception
        when sqlstate 'RVR01' then
            null; -- debit rolled back; v_code carries the outcome
    end;

    if v_code is not null then
        return wallet_private.err(v_code) || c_declined;
    end if;
    return v_result;
end;
$$;


-- The signed-in user's role, for the app's admin UI: 'admin' only for a non-anonymous admin with the
-- wallet on. The server re-checks on every admin call.
create or replace function public.wallet_role()
returns text
language sql
stable
security definer
set search_path = ''
as $$
    select case when wallet_private.role_caller_problem(auth.uid()) is null and wallet_private.is_admin(auth.uid())
                then 'admin' else 'user' end;
$$;

create function public.wallet_svc_admin_receive(
    p_admin uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid bigint,
    p_amount bigint, p_order_id text, p_signed_ts bigint)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.admin_receive(p_admin, p_kid, p_ctr, p_wid, p_eid, p_amount, p_order_id, p_signed_ts); $$;

create or replace function wallet_private.flags_for(p_user uuid)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select jsonb_build_object(
        'wallet_enabled',
            coalesce(wallet_private.cfg('wallet_enabled') = 'true'::jsonb, false)
            or (p_user is not null
                and coalesce(wallet_private.cfg('wallet_beta_users') ? lower(p_user::text), false)),
        'staff',
            coalesce((select jsonb_agg(jsonb_build_object('eid', s.eid, 'event_ref', e.event_ref,
                                                          'event_name', e.name, 'event_status', e.status,
                                                          'role', s.role, 'vendor_id', s.vendor_id,
                                                          -- vendors this user may register a till for
                                                          'vendors', coalesce((
                                                              select jsonb_agg(jsonb_build_object('id', v.id, 'name', v.name)
                                                                               order by v.name, v.id)
                                                                from wallet.vendors v
                                                               where v.eid = s.eid and v.status = 'active'
                                                                 and (s.vendor_id is null or v.id = s.vendor_id)), '[]'::jsonb))
                                       order by s.eid)
                        from wallet.staff s
                        join wallet.events e on e.eid = s.eid
                       where s.user_id = p_user), '[]'::jsonb),
        'is_admin', wallet_private.is_admin(p_user));
$$;

-- Read-only replay lookup for the edge (as find_replay for tills): before declining a signature-valid QR
-- as EXPIRED or WALLET_FROZEN, the edge asks whether this exact receipt (same admin, kid, ctr, order and
-- amount) was already taken, so a late retry gets its original approval.
--   {ok:true, found:false}
--   {ok:true, found:true, status:'APPROVED', receipt_id, amount, balance, replay:true}
--   {ok:true, found:true, status:'CODE_USED'}   (the code was charged otherwise: at a till or another receipt)
create or replace function wallet_private.admin_find_replay(
    p_admin uuid, p_kid bigint, p_ctr bigint, p_order_id text, p_amount bigint)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r_rec record;
begin
    if not wallet_private.is_admin(p_admin) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if p_kid is null or p_ctr is null or p_order_id is null or p_amount is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select a.id, a.admin_user, a.order_id, a.amount, a.balance_after into r_rec
      from wallet.admin_receipts a
     where a.kid = p_kid and a.ctr = p_ctr;
    if found then
        if r_rec.admin_user = p_admin and r_rec.order_id = p_order_id and r_rec.amount = p_amount then
            return jsonb_build_object('ok', true, 'found', true, 'status', 'APPROVED', 'receipt_id', r_rec.id,
                                      'amount', r_rec.amount, 'balance', r_rec.balance_after, 'replay', true);
        end if;
        return jsonb_build_object('ok', true, 'found', true, 'status', 'CODE_USED');
    end if;
    if exists (select 1 from wallet.payments p where p.kid = p_kid and p.ctr = p_ctr) then
        return jsonb_build_object('ok', true, 'found', true, 'status', 'CODE_USED');
    end if;
    return jsonb_build_object('ok', true, 'found', false);
end;
$$;

-- The admin's own receipts, newest 50.
create or replace function wallet_private.admin_receipts(p_admin uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
begin
    if not wallet_private.is_admin(p_admin) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    return jsonb_build_object('ok', true, 'receipts', coalesce((
        select jsonb_agg(jsonb_build_object('id', x.id, 'amount', x.amount, 'order_id', x.order_id,
                                            'accepted_at', x.accepted_at)
                         order by x.accepted_at desc, x.id desc)
          from (select a.id, a.amount, a.order_id, a.accepted_at
                  from wallet.admin_receipts a
                 where a.admin_user = p_admin
                 order by a.accepted_at desc, a.id desc
                 limit 50) x), '[]'::jsonb));
end;
$$;

drop function if exists wallet_private.is_party_admin(uuid, int);

drop index if exists wallet.admin_receipts_eid_admin_idx;
alter table wallet.admin_receipts drop column if exists eid;
drop table if exists wallet.party_admins;

alter table wallet.admin_role_log drop constraint admin_role_log_action_check;
alter table wallet.admin_role_log add constraint admin_role_log_action_check check (action in ('grant', 'revoke'));

revoke all on function wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint)
    from public, anon, authenticated, service_role;
grant execute on function wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint) to service_role;
revoke all on function public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint)
    from public, anon, authenticated;
grant execute on function public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint) to service_role;
