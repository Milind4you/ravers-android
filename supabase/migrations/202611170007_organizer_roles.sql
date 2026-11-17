-- Organizer roles: party admins, super admin, party-tagged admin receipts
-- (docs/superpowers/specs/2026-11-17-organizer-roles-design.md, "Database").
--
-- Roles: a SUPER ADMIN is a user with a wallet.admins row (wallet_private.is_admin keeps that meaning). A
-- PARTY ADMIN is a user with a wallet.party_admins row for a party (= a wallet.events row, eid). Everyone else
-- is a user. public.wallet_role() answers 'super_admin' | 'admin' | 'user' (signed-in, non-anonymous callers
-- with the wallet on; role_caller_problem); every admin call re-checks on the server.
--
-- Receive Tokens: admin_receive takes the party (p_party). It is allowed for a super admin, or a party admin
-- of that party (else NOT_ADMIN); the party must exist and be open (else PARTY_CLOSED). The receipt stores
-- eid = p_party and its ledger txns carry the party eid, so takings are per party. Everything else (QR checks,
-- replay, lots, ledger to platform_revenue) is as in 202611170005. Older receipts keep eid null.
--
-- public.organizer_overview(): the caller's parties (every party for a super admin) with their totals and
-- the admins who can take or have taken payments there. public.party_admin_set(): a super admin adds or
-- removes a party admin by email; each change is logged in wallet.admin_role_log ('party_add' /
-- 'party_remove'). flags_for() gains party_admin (the edge gate: is_admin or party_admin).
--
-- Party admins also use the replay lookup (admin_find_replay) and their own receipts list (admin_receipts,
-- whose rows now carry eid and party_name). A retry of a committed receipt keeps its original approval even
-- if the party has closed since (the replay lookup runs before the party checks).
--
-- Replaced: wallet_private.admin_receive and public.wallet_svc_admin_receive (8 args -> 9 args, the 8-arg
-- versions dropped), wallet_private.admin_find_replay, wallet_private.admin_receipts, public.wallet_role,
-- wallet_private.flags_for, the admin_role_log action check.
-- Reverse with 202611170007_organizer_roles.down.sql.

-- ===========================================================================
-- Schema
-- ===========================================================================

create table wallet.party_admins (
    eid      int not null references wallet.events (eid) on delete cascade,
    user_id  uuid not null references auth.users (id) on delete cascade,
    added_by uuid,
    added_at timestamptz not null default now(),
    primary key (eid, user_id)
);
create index party_admins_user_idx on wallet.party_admins (user_id);

alter table wallet.party_admins enable row level security;
revoke all on wallet.party_admins from public, anon, authenticated, service_role;
grant select on wallet.party_admins to service_role;

alter table wallet.admin_receipts add column eid int null references wallet.events (eid);
create index admin_receipts_eid_admin_idx on wallet.admin_receipts (eid, admin_user);

alter table wallet.admin_role_log drop constraint admin_role_log_action_check;
alter table wallet.admin_role_log add constraint admin_role_log_action_check check
    (action in ('grant', 'revoke', 'party_add', 'party_remove'));

-- ===========================================================================
-- Roles
-- ===========================================================================

-- Whether p_user may take payments at party p_eid: a super admin (any party) or a party admin of it.
create function wallet_private.is_party_admin(p_user uuid, p_eid int)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select p_user is not null and p_eid is not null
           and (wallet_private.is_admin(p_user)
                or exists (select 1 from wallet.party_admins pa where pa.eid = p_eid and pa.user_id = p_user));
$$;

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
        'is_admin', wallet_private.is_admin(p_user),
        -- admin of at least one party (super admins are is_admin)
        'party_admin', p_user is not null and exists (select 1 from wallet.party_admins pa where pa.user_id = p_user));
$$;

-- ===========================================================================
-- Receive Tokens (party)
-- ===========================================================================

-- The edge layer has already checked format, signature, the QR time window and amt == amount.
--   {ok:true, status:'APPROVED', receipt_id, amount, balance, replay}
--   {ok:false, status:'DECLINED', code: BAD_REQUEST | NOT_ADMIN | PARTY_CLOSED | WRONG_EVENT | WALLET_FROZEN
--                                       | AMOUNT_MISMATCH | CODE_USED | ORDER_ALREADY_PAID | INSUFFICIENT_FUNDS}
-- balance is the payer's spendable balance after the receipt. p_eid is the QR's event (must be 0, the
-- universal Pay QR); p_party is the party the payment is taken for (PARTY_CLOSED when unknown or not open).
create function wallet_private.admin_receive(
    p_admin uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid bigint,
    p_amount bigint, p_order_id text, p_signed_ts bigint, p_party int)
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
       or p_amount is null or p_signed_ts is null or p_party is null
       or p_order_id is null or p_order_id !~ '^[A-Za-z0-9_-]{1,64}$'
       or p_kid < 1 or p_ctr < 0 or p_signed_ts < 0 then
        return wallet_private.err('BAD_REQUEST') || c_declined;
    end if;

    -- 2. The normal Pay QR is universal (eid 0); a QR signed for an event belongs to that event's tills.
    if p_eid <> 0 then
        return wallet_private.err('WRONG_EVENT') || c_declined;
    end if;

    -- 3. A retry of a committed receipt keeps its original approval, even if the wallet or key has been
    --    blocked, the party closed or the admin's role changed since (only the same admin, order and amount;
    --    anything else is checked below).
    select a.id, a.amount, a.balance_after into r_rec
      from wallet.admin_receipts a
     where a.kid = p_kid and a.ctr = p_ctr and a.admin_user = p_admin and a.order_id = p_order_id
       and a.amount = p_amount;
    if found then
        return jsonb_build_object('ok', true, 'status', 'APPROVED', 'receipt_id', r_rec.id,
                                  'amount', r_rec.amount, 'balance', r_rec.balance_after, 'replay', true);
    end if;

    -- 3a. Super admins (any party) and this party's admins only.
    if not wallet_private.is_party_admin(p_admin, p_party) then
        return wallet_private.err('NOT_ADMIN') || c_declined;
    end if;

    -- 3c. The party exists and is open.
    if not exists (select 1 from wallet.events e where e.eid = p_party and e.status = 'open') then
        return wallet_private.err('PARTY_CLOSED') || c_declined;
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
                                               balance_after, eid)
            values (v_new_rid, p_admin, p_kid, p_ctr, p_wid, p_order_id, p_amount, p_signed_ts, v_balance, p_party)
            on conflict do nothing
            returning id into v_rid;
            if v_rid is null then
                v_code := 'ORDER_ALREADY_PAID';
                raise exception using errcode = 'RVR01', message = 'admin_receive rollback';
            end if;

            -- 9. Ledger (txns carry the party): universal purse -amount / platform_revenue +amount; the
            --    test part is no revenue.
            perform wallet_private.ledger_post('admin_receipt', v_rid, p_party,
                                               'purse', wallet_private.universal_purse_account(p_wid),
                                               'platform_revenue', 'ravers', p_amount);
            perform wallet_private.test_reclass('admin_receipt', v_rid, p_party, 'platform_revenue', 'ravers');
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

drop function public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint);
drop function wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint);

-- Read-only replay lookup for the edge (as find_replay for tills): before declining a signature-valid QR
-- as EXPIRED or WALLET_FROZEN, the edge asks whether this exact receipt (same admin, kid, ctr, order and
-- amount) was already taken, so a late retry gets its original approval. Open to super admins and party
-- admins (any party): the lookup only ever returns the caller's own receipt.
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
    if not (wallet_private.is_admin(p_admin)
            or exists (select 1 from wallet.party_admins pa where pa.user_id = p_admin)) then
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

-- The caller's own receipts, newest 50, for super admins and party admins (any party). Each row carries the
-- party (eid, party_name; null for receipts taken before parties).
create or replace function wallet_private.admin_receipts(p_admin uuid)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
begin
    if not (wallet_private.is_admin(p_admin)
            or exists (select 1 from wallet.party_admins pa where pa.user_id = p_admin)) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    return jsonb_build_object('ok', true, 'receipts', coalesce((
        select jsonb_agg(jsonb_build_object('id', x.id, 'amount', x.amount, 'order_id', x.order_id,
                                            'accepted_at', x.accepted_at, 'eid', x.eid, 'party_name', x.party_name)
                         order by x.accepted_at desc, x.id desc)
          from (select a.id, a.amount, a.order_id, a.accepted_at, a.eid, e.name as party_name
                  from wallet.admin_receipts a
                  left join wallet.events e on e.eid = a.eid
                 where a.admin_user = p_admin
                 order by a.accepted_at desc, a.id desc
                 limit 50) x), '[]'::jsonb));
end;
$$;

-- ===========================================================================
-- Organizer overview and party admin management
-- ===========================================================================

-- The caller's parties (every party for a super admin), by start time, each with its total and its admins
-- by collected tokens (the party's admins, plus anyone else, e.g. a super admin, who took payments there).
-- Totals are the admin receipts tagged with that party.
--   {ok:true, role:'super_admin'|'admin', parties:[{eid, event_ref, name, starts_at, status, total,
--                                                    admins:[{user_id, email, name, total, receipts, last_at}]}]}
--   | {ok:false, code: NOT_ADMIN | WALLET_DISABLED}
create function public.organizer_overview()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_user    uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_user);
    v_super   boolean;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    v_super := wallet_private.is_admin(v_user);
    if not v_super and not exists (select 1 from wallet.party_admins pa where pa.user_id = v_user) then
        return wallet_private.err('NOT_ADMIN');
    end if;

    return jsonb_build_object(
        'ok', true,
        'role', case when v_super then 'super_admin' else 'admin' end,
        'parties', coalesce((
            select jsonb_agg(jsonb_build_object(
                       'eid', e.eid, 'event_ref', e.event_ref, 'name', e.name, 'starts_at', e.starts_at,
                       'status', e.status,
                       'total', (select coalesce(sum(r.amount), 0)::bigint from wallet.admin_receipts r where r.eid = e.eid),
                       'admins', coalesce((
                           select jsonb_agg(jsonb_build_object(
                                      'user_id', a.user_id, 'email', u.email,
                                      'name', nullif(btrim(pr.display_name), ''),
                                      'total', a.total, 'receipts', a.receipts, 'last_at', a.last_at)
                                  order by a.total desc, u.email, a.user_id)
                             from (select m.user_id,
                                          coalesce(sum(r.amount), 0)::bigint as total,
                                          count(r.id)::int as receipts,
                                          max(r.accepted_at) as last_at
                                     from (select pa.user_id from wallet.party_admins pa where pa.eid = e.eid
                                           union
                                           select r2.admin_user from wallet.admin_receipts r2 where r2.eid = e.eid) m
                                     left join wallet.admin_receipts r on r.eid = e.eid and r.admin_user = m.user_id
                                    group by m.user_id) a
                             left join auth.users u on u.id = a.user_id
                             left join public.profiles pr on pr.id = a.user_id), '[]'::jsonb))
                   order by e.starts_at, e.eid)
              from wallet.events e
             where v_super
                or exists (select 1 from wallet.party_admins pa where pa.eid = e.eid and pa.user_id = v_user)),
            '[]'::jsonb));
end;
$$;

-- Super admins add (p_add) or remove a party admin by email (case-insensitive, non-anonymous accounts).
-- A change is logged in wallet.admin_role_log; an add / remove that changes nothing is ok and not logged.
--   {ok:true} | {ok:false, code: NOT_ADMIN | WALLET_DISABLED | BAD_REQUEST | NOT_FOUND (party) | NO_SUCH_USER}
create function public.party_admin_set(p_eid int, p_email text, p_add boolean)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_actor);
    v_target  uuid;
    v_changed boolean;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    if not wallet_private.is_admin(v_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if p_eid is null or p_add is null or nullif(btrim(p_email), '') is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    if not exists (select 1 from wallet.events e where e.eid = p_eid) then
        return wallet_private.err('NOT_FOUND');
    end if;
    select u.id into v_target
      from auth.users u
     where lower(u.email) = lower(btrim(p_email)) and not coalesce(u.is_anonymous, false)
     order by u.email_confirmed_at nulls last, u.id
     limit 1;
    if v_target is null then
        return wallet_private.err('NO_SUCH_USER');
    end if;

    if p_add then
        insert into wallet.party_admins (eid, user_id, added_by) values (p_eid, v_target, v_actor)
        on conflict (eid, user_id) do nothing;
        v_changed := found;
    else
        delete from wallet.party_admins pa where pa.eid = p_eid and pa.user_id = v_target;
        v_changed := found;
    end if;
    if v_changed then
        insert into wallet.admin_role_log (actor, target, action)
        values (v_actor, v_target, case when p_add then 'party_add' else 'party_remove' end);
    end if;
    return jsonb_build_object('ok', true);
end;
$$;

-- The signed-in user's role, for the app's organizer UI: 'super_admin' for a super admin, 'admin' for a
-- party admin, else 'user' (always 'user' for anonymous callers or with the wallet off). The server
-- re-checks on every admin call.
create or replace function public.wallet_role()
returns text
language sql
stable
security definer
set search_path = ''
as $$
    select case
        when wallet_private.role_caller_problem(auth.uid()) is not null then 'user'
        when wallet_private.is_admin(auth.uid()) then 'super_admin'
        when exists (select 1 from wallet.party_admins pa where pa.user_id = auth.uid()) then 'admin'
        else 'user' end;
$$;

create function public.wallet_svc_admin_receive(
    p_admin uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid bigint,
    p_amount bigint, p_order_id text, p_signed_ts bigint, p_party int)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.admin_receive(p_admin, p_kid, p_ctr, p_wid, p_eid, p_amount, p_order_id, p_signed_ts, p_party); $$;

-- ===========================================================================
-- Privileges
-- ===========================================================================

revoke all on function wallet_private.is_party_admin(uuid, int) from public, anon, authenticated, service_role;
revoke all on function wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint, int)
    from public, anon, authenticated, service_role;
grant execute on function wallet_private.is_party_admin(uuid, int) to service_role;
grant execute on function wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint, int) to service_role;

revoke all on function public.organizer_overview()                      from public, anon, authenticated, service_role;
revoke all on function public.party_admin_set(int, text, boolean)       from public, anon, authenticated, service_role;
grant execute on function public.organizer_overview()                    to authenticated;
grant execute on function public.party_admin_set(int, text, boolean)     to authenticated;

revoke all on function public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint, int)
    from public, anon, authenticated;
grant execute on function public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint, int) to service_role;
