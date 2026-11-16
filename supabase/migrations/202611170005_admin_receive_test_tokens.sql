-- User & Admin access, admin Receive Tokens and test tokens (Task 9;
-- docs/superpowers/specs/2026-11-16-universal-rave-tokens-design.md, "Addendum: User & Admin access, test tokens").
--
-- Roles: an ADMIN is a user with a wallet.admins row. Only an admin can grant or revoke admin
-- (assign_admin, logged in wallet.admin_role_log); the last admin cannot remove themself. The app asks
-- public.wallet_role() ('admin' | 'user'); every admin call re-checks on the server. The public role RPCs
-- answer only signed-in, non-anonymous callers with the wallet on (flags_for); admin is granted only to
-- confirmed, non-anonymous accounts.
--
-- Receive Tokens: admin_receive charges a payer's normal Pay QR (v1, eid 0; the edge has verified the
-- signature, QR window and amt == amount) for RAVERS.IN: lots FIFO (consume_lots, kind 'admin_receipt'),
-- wallet.admin_receipts, ledger '<wid>' -> platform_revenue. The admin's own balance never changes.
-- redeem and admin_receive share one (kid, ctr) space: both take the same per-key advisory lock before
-- their used-checks and treat a (kid, ctr) in the other table as CODE_USED.
--
-- Test tokens: with app_config test_tokens_enabled = true (false here; non-production projects only),
-- every wallet gets test_token_grant (10,000) tokens once, as one is_test lot funded from test_funding
-- (recorded in wallet.test_grants): new accounts at sign-up (AFTER INSERT trigger on auth.users, and when an
-- anonymous account becomes a real one; a failing grant never blocks sign-up), new wallets in
-- ensure_wallet, existing users through grant_test_tokens_all(). Spends draw test and real lots in the same FIFO order; the part of a spend drawn
-- from test lots is moved from the revenue / payable account to test_funding in the same transaction
-- (test_reclass), a reversal moves it back, and an expiring test lot is forfeited to test_funding, so
-- settlement and revenue count only real tokens.
--
-- Replaced (create or replace, same signatures; the rest of each body identical to its previous version):
-- ensure_wallet (202611050002), get_wallet, expire_lots, redeem, reverse_payment, settlement (202611170002),
-- charge_tokens (202611170003).
-- Reverse with 202611170005_admin_receive_test_tokens.down.sql.

-- ===========================================================================
-- Schema
-- ===========================================================================

alter table wallet.lots add column is_test boolean not null default false;

create table wallet.admin_receipts (
    id            uuid primary key default gen_random_uuid(),
    admin_user    uuid not null,
    kid           bigint not null references wallet.device_keys (kid),
    ctr           bigint not null,
    wallet_id     uuid not null references wallet.wallets (id),
    order_id      text not null,
    amount        bigint not null check (amount > 0),
    signed_ts     bigint not null,
    accepted_at   timestamptz not null default now(),
    balance_after bigint not null,
    constraint admin_receipts_kid_ctr_key unique (kid, ctr),
    constraint admin_receipts_admin_order_key unique (admin_user, order_id)
);
create index admin_receipts_wallet_idx on wallet.admin_receipts (wallet_id, accepted_at desc);
create index admin_receipts_admin_idx on wallet.admin_receipts (admin_user, accepted_at desc);

create table wallet.admin_role_log (
    id         bigint generated always as identity primary key,
    actor      uuid not null,
    target     uuid not null,
    action     text not null check (action in ('grant', 'revoke')),
    created_at timestamptz not null default now()
);

create table wallet.test_grants (
    wallet_id  uuid primary key references wallet.wallets (id),
    lot_id     uuid not null unique references wallet.lots (id),
    granted_at timestamptz not null default now()
);

alter table wallet.admin_receipts enable row level security;
alter table wallet.admin_role_log enable row level security;
alter table wallet.test_grants    enable row level security;

revoke all on wallet.admin_receipts, wallet.admin_role_log, wallet.test_grants from public, anon, authenticated, service_role;
revoke all on sequence wallet.admin_role_log_id_seq from public, anon, authenticated, service_role;
grant select on wallet.admin_receipts, wallet.admin_role_log, wallet.test_grants to service_role;

alter table wallet.lot_spends drop constraint lot_spends_kind_check;
alter table wallet.lot_spends add constraint lot_spends_kind_check check
    (kind in ('payment', 'order', 'ticket', 'reversal', 'admin_receipt'));

alter table wallet.ledger_entries drop constraint ledger_entries_account_type_check;
alter table wallet.ledger_entries add constraint ledger_entries_account_type_check check (account_type in
    ('purse', 'organizer_payable', 'gateway_clearing', 'forfeited_revenue', 'platform_fee', 'payout_clearing',
     'store_revenue', 'ticket_revenue', 'platform_revenue', 'test_funding'));

alter table wallet.ledger_txns drop constraint ledger_txns_kind_check;
alter table wallet.ledger_txns add constraint ledger_txns_kind_check check
    (kind in ('topup', 'payment', 'reversal', 'forfeit', 'payout', 'adjustment', 'order', 'ticket',
              'admin_receipt', 'test_grant', 'test_reclass'));

insert into wallet.app_config (key, value) values
    ('test_tokens_enabled', 'false'::jsonb),
    ('test_token_grant',    '10000'::jsonb);

-- ===========================================================================
-- Test tokens
-- ===========================================================================

-- Moves the part of a (p_kind, p_ref) lot movement that touched test lots between the revenue / payable
-- account (p_rev_type, p_rev_id) and test_funding, as one 'test_reclass' txn (ref p_ref, event p_eid):
-- a spend (negative lot_spends) moves it revenue -> test_funding, a reversal's restore (positive) moves it
-- back. Nothing is posted when no test lot was touched. Returns the signed lot movement on test lots.
-- Called by the spend / reversal functions right after their own ledger txn; never exposed.
create function wallet_private.test_reclass(p_kind text, p_ref uuid, p_eid int, p_rev_type text, p_rev_id text)
returns bigint
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_moved bigint;
begin
    if p_kind is null or p_ref is null or p_rev_type is null or p_rev_id is null then
        raise exception 'test_reclass: bad arguments (kind %, ref %, account %/%)', p_kind, p_ref, p_rev_type, p_rev_id;
    end if;
    select coalesce(sum(s.amount), 0)::bigint into v_moved
      from wallet.lot_spends s
      join wallet.lots l on l.id = s.lot_id
     where s.kind = p_kind and s.ref_id = p_ref and l.is_test;
    if v_moved < 0 then
        perform wallet_private.ledger_post('test_reclass', p_ref, p_eid, p_rev_type, p_rev_id,
                                           'test_funding', 'ravers', -v_moved);
    elsif v_moved > 0 then
        perform wallet_private.ledger_post('test_reclass', p_ref, p_eid, 'test_funding', 'ravers',
                                           p_rev_type, p_rev_id, v_moved);
    end if;
    return v_moved;
end;
$$;

-- Grants p_wallet its one-off test tokens: one is_test lot of test_token_grant tokens (usual lot expiry),
-- a wallet.test_grants row and a 'test_grant' txn test_funding -> '<wid>'. Returns false (and writes
-- nothing) when test_tokens_enabled is off, the wallet is unknown or it already had its grant.
create function wallet_private.grant_test_tokens(p_wallet uuid)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_amount bigint;
    v_lot    uuid;
begin
    if p_wallet is null or coalesce(wallet_private.cfg('test_tokens_enabled') = 'true'::jsonb, false) is false then
        return false;
    end if;
    -- Serialises grants for one wallet (a backfill racing a sign-up); the check below then sees a
    -- concurrent winner.
    perform pg_advisory_xact_lock(1381388854 /* test grants */, hashtext(p_wallet::text));
    if exists (select 1 from wallet.test_grants g where g.wallet_id = p_wallet) then
        return false;
    end if;
    -- Lock order: wallet FOR SHARE, then the new lot (as credit_topup).
    perform 1 from wallet.wallets w where w.id = p_wallet for share;
    if not found then
        return false;
    end if;
    v_amount := wallet_private.cfg_int('test_token_grant');
    if v_amount <= 0 then
        return false;
    end if;
    insert into wallet.lots (wallet_id, topup_id, amount, remaining, expires_at, is_test)
    values (p_wallet, null, v_amount, v_amount,
            now() + make_interval(months => wallet_private.cfg_int('token_lot_months')::int), true)
    returning id into v_lot;
    insert into wallet.test_grants (wallet_id, lot_id) values (p_wallet, v_lot);
    perform wallet_private.ledger_post('test_grant', v_lot, null, 'test_funding', 'ravers',
                                       'purse', wallet_private.universal_purse_account(p_wallet), v_amount);
    return true;
end;
$$;

-- Backfill: every non-anonymous user without a grant gets one (wallets created where missing; earlier
-- balances untouched). Returns the number of users granted. Re-runnable: a second run grants nobody.
-- A no-op returning 0 while test_tokens_enabled is off.
create function wallet_private.grant_test_tokens_all()
returns int
language plpgsql
security definer
set search_path = ''
as $$
declare
    r     record;
    v_wid uuid;
    v_n   int := 0;
begin
    if coalesce(wallet_private.cfg('test_tokens_enabled') = 'true'::jsonb, false) is false then
        return 0;
    end if;
    for r in
        select u.id
          from auth.users u
         where not coalesce(u.is_anonymous, false)
           and not exists (select 1 from wallet.wallets w join wallet.test_grants g on g.wallet_id = w.id
                            where w.user_id = u.id)
         order by u.id
    loop
        v_wid := wallet_private.ensure_wallet(r.id);  -- a new wallet gets its grant here
        perform wallet_private.grant_test_tokens(v_wid);
        if exists (select 1 from wallet.test_grants g where g.wallet_id = v_wid) then
            v_n := v_n + 1;
        end if;
    end loop;
    return v_n;
end;
$$;

-- Trigger on auth.users: a new non-anonymous account (AFTER INSERT), or an anonymous account that became a
-- real one (AFTER UPDATE OF is_anonymous), gets its wallet and test tokens at once while
-- test_tokens_enabled is on. Never blocks the auth write: any failure is logged as a WARNING and the
-- grant's own writes are rolled back (subtransaction); the wallet then gets its grant when it is set up.
create function wallet_private.grant_test_tokens_on_signup()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_wid uuid;
begin
    if coalesce(new.is_anonymous, false) then
        return null;
    end if;
    if tg_op = 'UPDATE' and not coalesce(old.is_anonymous, false) then
        return null;
    end if;
    if coalesce(wallet_private.cfg('test_tokens_enabled') = 'true'::jsonb, false) is false then
        return null;
    end if;
    begin
        v_wid := wallet_private.ensure_wallet(new.id);   -- a new wallet gets its grant here
        perform wallet_private.grant_test_tokens(v_wid); -- an existing one (converted account) here
    exception
        when others then
            raise warning 'wallet: test token grant for new account % failed: % (%)', new.id, sqlerrm, sqlstate;
    end;
    return null;
end;
$$;

create trigger wallet_test_tokens_on_signup
    after insert on auth.users
    for each row execute function wallet_private.grant_test_tokens_on_signup();
create trigger wallet_test_tokens_on_convert
    after update of is_anonymous on auth.users
    for each row
    when (old.is_anonymous is true and new.is_anonymous is false)
    execute function wallet_private.grant_test_tokens_on_signup();

-- ===========================================================================
-- Roles
-- ===========================================================================

-- Whether p_user may use the public role RPCs: a signed-in, non-anonymous account with the wallet on
-- (flags_for: global flag or beta list). Returns null when allowed, else the decline code
-- (NOT_ADMIN for no / anonymous caller, WALLET_DISABLED when the wallet is off for them).
create function wallet_private.role_caller_problem(p_user uuid)
returns text
language sql
stable
security definer
set search_path = ''
as $$
    select case
        when p_user is null
          or coalesce((select u.is_anonymous from auth.users u where u.id = p_user), true) then 'NOT_ADMIN'
        when coalesce((wallet_private.flags_for(p_user)->>'wallet_enabled')::boolean, false) is false then 'WALLET_DISABLED'
    end;
$$;

-- Grants (p_grant) or revokes admin for p_target. Only an admin may; the last admin cannot remove
-- themself. Each change is logged; a grant / revoke that changes nothing is ok and not logged.
-- Only a confirmed, non-anonymous account can be made admin (NOT_ELIGIBLE otherwise).
--   {ok:true, user_id, role:'admin'|'user', changed}
--   | {ok:false, code: NOT_ADMIN | BAD_REQUEST | NOT_FOUND | NOT_ELIGIBLE | LAST_ADMIN}
create function wallet_private.assign_admin(p_actor uuid, p_target uuid, p_grant boolean)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_changed boolean := false;
    r_target  record;
begin
    if not wallet_private.is_admin(p_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    if p_target is null or p_grant is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    -- Serialise role changes, so two admins removing each other cannot leave none.
    perform pg_advisory_xact_lock(1381388855 /* admin roles */, 0);
    if not wallet_private.is_admin(p_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    select u.is_anonymous, u.email_confirmed_at into r_target from auth.users u where u.id = p_target;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    if p_grant and (coalesce(r_target.is_anonymous, false) or r_target.email_confirmed_at is null) then
        return wallet_private.err('NOT_ELIGIBLE');
    end if;

    if p_grant then
        insert into wallet.admins (user_id) values (p_target) on conflict (user_id) do nothing;
        v_changed := found;
    else
        if wallet_private.is_admin(p_target) and (select count(*) from wallet.admins) <= 1 then
            return wallet_private.err('LAST_ADMIN');
        end if;
        delete from wallet.admins a where a.user_id = p_target;
        v_changed := found;
    end if;
    if v_changed then
        insert into wallet.admin_role_log (actor, target, action)
        values (p_actor, p_target, case when p_grant then 'grant' else 'revoke' end);
    end if;
    return jsonb_build_object('ok', true, 'user_id', p_target,
                              'role', case when wallet_private.is_admin(p_target) then 'admin' else 'user' end,
                              'changed', v_changed);
end;
$$;

-- ===========================================================================
-- Receive Tokens (admin, no party)
-- ===========================================================================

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

-- Read-only replay lookup for the edge (as find_replay for tills): before declining a signature-valid QR
-- as EXPIRED or WALLET_FROZEN, the edge asks whether this exact receipt (same admin, kid, ctr, order and
-- amount) was already taken, so a late retry gets its original approval.
--   {ok:true, found:false}
--   {ok:true, found:true, status:'APPROVED', receipt_id, amount, balance, replay:true}
--   {ok:true, found:true, status:'CODE_USED'}   (the code was charged otherwise: at a till or another receipt)
create function wallet_private.admin_find_replay(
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
create function wallet_private.admin_receipts(p_admin uuid)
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

-- ===========================================================================
-- Replaced functions
-- ===========================================================================

create or replace function wallet_private.ensure_wallet(p_user uuid)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_wid uuid;
begin
    insert into wallet.wallets (user_id) values (p_user)
    on conflict (user_id) do nothing
    returning id into v_wid;
    if v_wid is not null then
        -- A new wallet: its one-off test tokens when test_tokens_enabled is on (non-production only).
        perform wallet_private.grant_test_tokens(v_wid);
        return v_wid;
    end if;
    select w.id into strict v_wid from wallet.wallets w where w.user_id = p_user;
    return v_wid;
end;
$$;

create or replace function wallet_private.get_wallet(p_user uuid)
returns jsonb
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
    r_wallet  record;
    v_lots    jsonb;
    v_balance bigint;
    v_next    jsonb;
    v_history jsonb;
begin
    if p_user is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select w.id, w.status into r_wallet from wallet.wallets w where w.user_id = p_user;
    if not found then
        return jsonb_build_object('ok', true, 'wallet_id', null, 'status', 'active', 'balance', 0,
                                  'next_expiry', null, 'lots', '[]'::jsonb, 'history', '[]'::jsonb,
                                  'server_time_ms', wallet_private.now_ms());
    end if;

    -- Exact expiry without waiting for the nightly sweep.
    perform wallet_private.expire_lots(r_wallet.id);

    select coalesce(jsonb_agg(jsonb_build_object('id', l.id, 'amount', l.amount, 'remaining', l.remaining,
                                                 'expires_at', l.expires_at)
                              order by l.expires_at, l.created_at, l.id), '[]'::jsonb),
           coalesce(sum(l.remaining), 0)::bigint
      into v_lots, v_balance
      from wallet.lots l
     where l.wallet_id = r_wallet.id and l.status = 'open' and l.remaining > 0 and l.expires_at > now();
    v_next := case when jsonb_array_length(v_lots) = 0 then null
                   else jsonb_build_object('amount', v_lots->0->'remaining', 'expires_at', v_lots->0->'expires_at') end;

    -- eid only on payment / reversal rows; label = vendor name (payment, reversal), event name (legacy
    -- per-event forfeits). Order / ticket rows come from lot_spends (their labels arrive with the token
    -- checkout migration). Payment rows also carry (kid, ctr) so clients can match pending local payments
    -- (CONTRACT section 6). Admin receipts ('admin_receipt', "Paid to RAVERS.IN") carry (kid, ctr) too;
    -- test token grants are 'test_grant' ("Test tokens"). Nulls are stripped.
    with h as (
        select 'topup'::text as h_type, t.id as h_id, null::int as h_eid, t.amount as h_amount,
               t.credited_at as h_at, null::text as h_label, null::text as h_vendor,
               null::bigint as h_kid, null::bigint as h_ctr
          from wallet.topups t
         where t.wallet_id = r_wallet.id and t.status = 'credited'
        union all
        select 'payment', p.id, p.eid, p.amount, p.accepted_at, v.name, v.name, p.kid, p.ctr
          from wallet.payments p
          join wallet.vendors v on v.id = p.vendor_id
         where p.wallet_id = r_wallet.id
        union all
        select 'reversal', r.id, p.eid, p.amount, r.created_at, v.name, v.name, null, null
          from wallet.reversals r
          join wallet.payments p on p.id = r.payment_id
          join wallet.vendors v on v.id = p.vendor_id
         where p.wallet_id = r_wallet.id
        union all
        -- lot expiries: forfeit txns reference the lot (ledger_txns_ref_idx + lots_wallet_status_expiry_idx)
        select 'expired', x.id, null, -le.amount, x.created_at, null, null, null, null
          from wallet.ledger_txns x
          join wallet.ledger_entries le on le.txn_id = x.id and le.account_type = 'purse'
         where x.kind = 'forfeit'
           and x.ref_id in (select l.id from wallet.lots l where l.wallet_id = r_wallet.id)
        union all
        -- legacy per-event forfeits (close_event / top-up after close): ref = the wallet id
        select 'expired', x.id, null, -le.amount, x.created_at, e.name, null, null, null
          from wallet.ledger_txns x
          join wallet.ledger_entries le on le.txn_id = x.id and le.account_type = 'purse'
          left join wallet.events e on e.eid = x.eid
         where x.kind = 'forfeit' and x.ref_id = r_wallet.id
        union all
        select s.kind, s.ref_id, null, -sum(s.amount)::bigint, min(s.created_at), null, null, null, null
          from wallet.lot_spends s
          join wallet.lots l on l.id = s.lot_id
         where l.wallet_id = r_wallet.id and s.kind in ('order', 'ticket')
         group by s.kind, s.ref_id
        union all
        select 'admin_receipt', a.id, null, a.amount, a.accepted_at, 'Paid to RAVERS.IN', null, a.kid, a.ctr
          from wallet.admin_receipts a
         where a.wallet_id = r_wallet.id
        union all
        select 'test_grant', g.lot_id, null, l.amount, g.granted_at, 'Test tokens', null, null, null
          from wallet.test_grants g
          join wallet.lots l on l.id = g.lot_id
         where g.wallet_id = r_wallet.id
    ), latest as (
        select * from h order by h.h_at desc, h.h_id desc limit 50
    )
    select coalesce(jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
               'type', l.h_type, 'id', l.h_id, 'eid', l.h_eid, 'amount', l.h_amount, 'at', l.h_at,
               'label', l.h_label, 'vendor_name', l.h_vendor, 'kid', l.h_kid, 'ctr', l.h_ctr))
             order by l.h_at desc, l.h_id desc), '[]'::jsonb)
      into v_history
      from latest l;

    return jsonb_build_object('ok', true, 'wallet_id', r_wallet.id, 'status', r_wallet.status,
                              'balance', v_balance, 'next_expiry', v_next, 'lots', v_lots,
                              'history', v_history, 'server_time_ms', wallet_private.now_ms());
end;
$$;

create or replace function wallet_private.expire_lots(p_wallet uuid default null)
returns int
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_n int;
begin
    -- Lock order: the wallets first (FOR SHARE, like redeem / credit_topup), then their lots.
    perform 1
       from wallet.wallets w
      where w.id in (select l.wallet_id from wallet.lots l
                      where l.status = 'open' and l.remaining > 0 and l.expires_at <= now()
                        and (p_wallet is null or l.wallet_id = p_wallet))
      order by w.id
        for share of w;

    with due as (
        select l.id, l.wallet_id, l.remaining, l.is_test
          from wallet.lots l
         where l.status = 'open' and l.remaining > 0 and l.expires_at <= now()
           and (p_wallet is null or l.wallet_id = p_wallet)
         order by l.wallet_id, l.expires_at, l.created_at, l.id
           for update of l
    ), expired as (
        update wallet.lots l
           set remaining = 0, status = 'expired'
          from due
         where l.id = due.id
        returning due.id, due.wallet_id, due.remaining, due.is_test
    )
    select count(wallet_private.ledger_post('forfeit', x.id, null,
                                            'purse', wallet_private.universal_purse_account(x.wallet_id),
                                            case when x.is_test then 'test_funding' else 'forfeited_revenue' end,
                                            'ravers', x.remaining))::int
      into v_n
      from expired x;
    return v_n;
end;
$$;

create or replace function wallet_private.redeem(
    p_till uuid, p_user uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid int,
    p_amount bigint, p_order_id text, p_signed_ts bigint)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_count   int;
    r_auth    record;
    r_event   record;
    v_wstatus text;
    r_key     record;
    r_pay     record;
    v_balance bigint;
    v_pid     uuid;
    v_new_pid uuid;
    v_code    text;
    v_result  jsonb;
begin
    if p_till is null or p_user is null or p_kid is null or p_ctr is null or p_wid is null
       or p_eid is null or p_amount is null or p_signed_ts is null
       or p_order_id is null or p_order_id !~ '^[A-Za-z0-9_-]{1,64}$'
       or p_kid < 1 or p_ctr < 0 or p_signed_ts < 0 then
        return jsonb_build_object('ok', false, 'status', 'DECLINED', 'code', 'BAD_REQUEST');
    end if;

    -- 1. Rate limit per till per minute (the counter row also serialises a till's redeems).
    insert into wallet_private.till_rate as r (till_id, window_start, count)
    values (p_till, date_trunc('minute', now()), 1)
    on conflict (till_id, window_start) do update set count = r.count + 1
    returning r.count into v_count;
    if v_count = 1 then
        -- First redeem of a new minute for this till: drop its stale windows.
        delete from wallet_private.till_rate r
         where r.till_id = p_till and r.window_start < date_trunc('minute', now()) - interval '10 minutes';
    end if;
    if v_count > wallet_private.cfg_int('redeem_rate_per_min') then
        return wallet_private.redeem_decline(p_till, 'RATE_LIMITED');
    end if;

    -- 2. Till active and user is staff for the till's eid; a non-zero QR event must be the till's event.
    select * into r_auth from wallet_private.till_auth(p_till, p_user);
    if r_auth.o_code is not null then
        return wallet_private.redeem_decline(p_till, r_auth.o_code);
    end if;
    if p_eid <> 0 and p_eid <> r_auth.o_eid then
        return wallet_private.redeem_decline(p_till, 'WRONG_EVENT');
    end if;

    -- 3. Event open and not past ends_at + grace. FOR SHARE serialises with close_event.
    select e.status, e.ends_at into r_event from wallet.events e where e.eid = r_auth.o_eid for share;
    if r_event.status <> 'open' or now() >= r_event.ends_at + wallet_private.grace() then
        return wallet_private.redeem_decline(p_till, 'EVENT_CLOSED');
    end if;

    -- 4. Wallet active (FOR SHARE serialises with freeze; lots are locked after it), key active and
    --    belongs to the wid.
    select w.status into v_wstatus from wallet.wallets w where w.id = p_wid for share;
    if v_wstatus is distinct from 'active' then
        return wallet_private.redeem_decline(p_till, 'WALLET_FROZEN');
    end if;
    select k.wallet_id, k.status into r_key from wallet.device_keys k where k.kid = p_kid;
    if not found or r_key.status <> 'active' or r_key.wallet_id <> p_wid then
        return wallet_private.redeem_decline(p_till, 'WALLET_FROZEN');
    end if;

    -- 5. Amount within max_payment.
    if p_amount < 1 or p_amount > wallet_private.cfg_int('max_payment') then
        return wallet_private.redeem_decline(p_till, 'AMOUNT_MISMATCH');
    end if;

    -- 6. Code already used? Till payments and admin receipts share one (kid, ctr) space: the per-key
    --    lock (also taken by admin_receive) serialises the two checks, and a code an admin took is
    --    CODE_USED here.
    perform pg_advisory_xact_lock(1381388853 /* QR key */, hashtext(p_kid::text));
    if exists (select 1 from wallet.admin_receipts a where a.kid = p_kid and a.ctr = p_ctr) then
        return wallet_private.redeem_decline(p_till, 'CODE_USED');
    end if;
    select p.id, p.till_id, p.order_id, p.amount, p.balance_after, p.status into r_pay
      from wallet.payments p
     where p.kid = p_kid and p.ctr = p_ctr
       for update;
    if found then
        -- A replay is the same signed QR: same till, same order AND the same amount. A (kid, ctr)
        -- stored with another amount is CODE_USED, never "Already paid" for a different sum.
        if r_pay.till_id = p_till and r_pay.order_id = p_order_id and r_pay.amount = p_amount then
            -- A refunded payment must never read as "Already paid".
            if r_pay.status = 'reversed' then
                return wallet_private.redeem_decline(p_till, 'ALREADY_REVERSED');
            end if;
            return jsonb_build_object('ok', true, 'status', 'APPROVED', 'payment_id', r_pay.id,
                                      'amount', r_pay.amount, 'balance', r_pay.balance_after, 'replay', true);
        end if;
        return wallet_private.redeem_decline(p_till, 'CODE_USED');
    end if;

    -- 7. Order already paid at this till? (the unique index covers every status)
    if exists (select 1 from wallet.payments p where p.till_id = p_till and p.order_id = p_order_id) then
        return wallet_private.redeem_decline(p_till, 'ORDER_ALREADY_PAID');
    end if;

    -- 8-10 run in a subtransaction so a lost race rolls back the debit.
    begin
        -- 8. Draw the lots (FIFO by expiry) only if they cover it. The payment id is fixed up front
        --    so lot_spends can reference it.
        v_new_pid := gen_random_uuid();
        begin
            v_balance := wallet_private.consume_lots(p_wid, p_amount, 'payment', v_new_pid);
        exception
            when sqlstate 'RVR02' then
                -- consume_lots' INSUFFICIENT_FUNDS; the till contract's code for it is INSUFFICIENT_BALANCE.
                v_code := 'INSUFFICIENT_BALANCE';
        end;
        if v_code is null then
            -- 9. Insert; a concurrent winner on (kid,ctr) or (till_id,order_id) makes this a no-op.
            insert into wallet.payments (id, kid, ctr, wallet_id, eid, vendor_id, organizer_id, till_id, staff_user,
                                         order_id, amount, mode, signed_ts, balance_after)
            values (v_new_pid, p_kid, p_ctr, p_wid, r_auth.o_eid, r_auth.o_vendor, r_auth.o_organizer, p_till, p_user,
                    p_order_id, p_amount, 'online', p_signed_ts, v_balance)
            on conflict do nothing
            returning id into v_pid;

            if v_pid is null then
                -- Lost the race: re-run steps 6/7 against the committed winner, then undo the debit.
                select p.id, p.till_id, p.order_id, p.amount, p.balance_after, p.status into r_pay
                  from wallet.payments p
                 where p.kid = p_kid and p.ctr = p_ctr;
                if found then
                    if r_pay.till_id is distinct from p_till or r_pay.order_id is distinct from p_order_id
                       or r_pay.amount is distinct from p_amount then
                        v_code := 'CODE_USED';
                    elsif r_pay.status = 'reversed' then
                        v_code := 'ALREADY_REVERSED';
                    else
                        v_result := jsonb_build_object('ok', true, 'status', 'APPROVED', 'payment_id', r_pay.id,
                                                       'amount', r_pay.amount, 'balance', r_pay.balance_after,
                                                       'replay', true);
                    end if;
                elsif exists (select 1 from wallet.payments p where p.till_id = p_till and p.order_id = p_order_id) then
                    v_code := 'ORDER_ALREADY_PAID';
                else
                    raise exception 'redeem: unresolved insert conflict (kid=%, ctr=%)', p_kid, p_ctr;
                end if;
                raise exception using errcode = 'RVR01', message = 'redeem rollback';
            end if;

            -- 10. Ledger: universal purse -amt / organizer_payable +amt, on the till's event.
            perform wallet_private.ledger_post('payment', v_pid, r_auth.o_eid,
                                               'purse', wallet_private.universal_purse_account(p_wid),
                                               'organizer_payable', r_auth.o_organizer::text, p_amount);
            -- The part drawn from test lots is not owed to the organizer.
            perform wallet_private.test_reclass('payment', v_pid, r_auth.o_eid,
                                                'organizer_payable', r_auth.o_organizer::text);
            v_result := jsonb_build_object('ok', true, 'status', 'APPROVED', 'payment_id', v_pid,
                                           'amount', p_amount, 'balance', v_balance, 'replay', false);
        end if;
    exception
        when sqlstate 'RVR01' then
            null; -- debit rolled back; v_code / v_result carry the outcome
    end;

    -- 11. Return.
    if v_code is not null then
        return wallet_private.redeem_decline(p_till, v_code);
    end if;
    return v_result;
end;
$$;

create or replace function wallet_private.reverse_payment(
    p_till uuid, p_user uuid, p_payment uuid, p_pin text, p_reason text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    r_auth       record;
    r_att        record;
    r_uatt       record;
    v_failures   int;
    v_ufailures  int;
    v_sup        uuid;
    r_event      record;
    r_pay        record;
    v_balance    bigint;
    v_rid        uuid;
begin
    if p_till is null or p_user is null or p_payment is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select * into r_auth from wallet_private.till_auth(p_till, p_user);
    if r_auth.o_code is not null then
        return wallet_private.err(r_auth.o_code);
    end if;

    -- PIN lockout state, per till AND per (event, staff user) so that registering fresh tills does
    -- not reset the count. Row locks serialise attempts; lock order is till row, then user row.
    insert into wallet_private.pin_attempts (till_id) values (p_till) on conflict (till_id) do nothing;
    select a.failures, a.locked_until into r_att
      from wallet_private.pin_attempts a where a.till_id = p_till for update;
    insert into wallet_private.pin_user_attempts (eid, user_id) values (r_auth.o_eid, p_user)
    on conflict (eid, user_id) do nothing;
    select a.failures, a.locked_until into r_uatt
      from wallet_private.pin_user_attempts a where a.eid = r_auth.o_eid and a.user_id = p_user for update;
    if (r_att.locked_until is not null and r_att.locked_until > now())
       or (r_uatt.locked_until is not null and r_uatt.locked_until > now()) then
        return wallet_private.err('PIN_LOCKED');
    end if;
    if r_att.locked_until is not null then
        update wallet_private.pin_attempts a set failures = 0, locked_until = null where a.till_id = p_till;
    end if;
    if r_uatt.locked_until is not null then
        update wallet_private.pin_user_attempts a set failures = 0, locked_until = null
         where a.eid = r_auth.o_eid and a.user_id = p_user;
    end if;

    -- The approving PIN must belong to a supervisor/organizer of this event who answers for the
    -- till's organizer (staff.organizer_id, or the organizer of staff.vendor_id), or to an admin.
    if p_pin is not null and length(p_pin) between 1 and 64 then
        select s.user_id into v_sup
          from wallet.staff s
          left join wallet.vendors sv on sv.id = s.vendor_id
         where s.eid = r_auth.o_eid
           and s.role in ('supervisor', 'organizer')
           and s.pin_hash is not null
           and (coalesce(s.organizer_id, sv.organizer_id) = r_auth.o_organizer
                or wallet_private.is_admin(s.user_id))
           and s.pin_hash = extensions.crypt(p_pin, s.pin_hash)
         order by (s.user_id = p_user) desc, s.user_id
         limit 1;
    end if;
    if v_sup is null then
        update wallet_private.pin_attempts a
           set failures = a.failures + 1,
               locked_until = case when a.failures + 1 >= 5 then now() + interval '15 minutes' end
         where a.till_id = p_till
        returning a.failures into v_failures;
        update wallet_private.pin_user_attempts a
           set failures = a.failures + 1,
               locked_until = case when a.failures + 1 >= 5 then now() + interval '15 minutes' end
         where a.eid = r_auth.o_eid and a.user_id = p_user
        returning a.failures into v_ufailures;
        if v_failures >= 5 then
            insert into wallet.alerts (kind, subject, detail)
            values ('pin_locked', p_till::text,
                    jsonb_build_object('scope', 'till', 'till_id', p_till, 'user_id', p_user, 'eid', r_auth.o_eid));
        end if;
        if v_ufailures >= 5 then
            insert into wallet.alerts (kind, subject, detail)
            values ('pin_locked', p_user::text,
                    jsonb_build_object('scope', 'user', 'till_id', p_till, 'user_id', p_user, 'eid', r_auth.o_eid));
        end if;
        if v_failures >= 5 or v_ufailures >= 5 then
            return wallet_private.err('PIN_LOCKED');
        end if;
        return wallet_private.err('PIN_INVALID');
    end if;
    update wallet_private.pin_attempts a set failures = 0, locked_until = null where a.till_id = p_till;
    update wallet_private.pin_user_attempts a set failures = 0, locked_until = null
     where a.eid = r_auth.o_eid and a.user_id = p_user;

    -- Lock order: event (share), payment, then (in restore_lots) wallet (share) and lots.
    select e.status, e.ends_at into r_event from wallet.events e where e.eid = r_auth.o_eid for share;
    select p.id, p.eid, p.wallet_id, p.amount, p.status, p.organizer_id, p.till_id into r_pay
      from wallet.payments p where p.id = p_payment for update;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    -- Only the payee's own tills may refund: same event and same organizer as this till.
    if r_pay.eid <> r_auth.o_eid or r_pay.organizer_id <> r_auth.o_organizer then
        return wallet_private.err('REVERSAL_NOT_ALLOWED');
    end if;
    if r_pay.status = 'reversed' then
        return wallet_private.err('ALREADY_REVERSED');
    end if;
    if r_event.status <> 'open' or now() >= r_event.ends_at + wallet_private.grace() then
        return wallet_private.err('REVERSAL_NOT_ALLOWED');
    end if;

    -- Back into exactly the lots the payment drew from (even an expired one; the next expire_lots
    -- forfeits it). A payment that drew from no lot (made on a per-event purse before the universal
    -- migration) cannot be reversed here.
    v_rid := gen_random_uuid();
    v_balance := wallet_private.restore_lots('payment', r_pay.id, v_rid);
    if v_balance is null then
        return wallet_private.err('REVERSAL_NOT_ALLOWED');
    end if;

    update wallet.payments p set status = 'reversed' where p.id = r_pay.id;
    insert into wallet.reversals (id, payment_id, supervisor_user, reason)
    values (v_rid, r_pay.id, v_sup, left(p_reason, 500));
    perform wallet_private.ledger_post('reversal', v_rid, r_pay.eid,
                                       'organizer_payable', r_pay.organizer_id::text,
                                       'purse', wallet_private.universal_purse_account(r_pay.wallet_id),
                                       r_pay.amount);
    -- Undo the payment's test reclass for the test tokens put back.
    perform wallet_private.test_reclass('reversal', v_rid, r_pay.eid,
                                        'organizer_payable', r_pay.organizer_id::text);
    insert into wallet.alerts (kind, subject, detail)
    values ('payment_reversed', r_pay.id::text,
            jsonb_build_object('payment_id', r_pay.id, 'reversal_id', v_rid, 'amount', r_pay.amount,
                               'till_id', p_till, 'payment_till_id', r_pay.till_id, 'staff_user', p_user,
                               'supervisor_user', v_sup, 'reason', left(p_reason, 500)));

    return jsonb_build_object('ok', true, 'payment_id', r_pay.id, 'status', 'reversed', 'balance', v_balance);
end;
$$;

create or replace function wallet_private.settlement(p_user uuid, p_eid int)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    r_event     record;
    v_admin     boolean;
    v_only_org  uuid;
    v_bps       int;
    v_orgs      jsonb;
    v_totals    jsonb;
    v_forfeited bigint;
begin
    if p_user is null or p_eid is null then
        return wallet_private.err('BAD_REQUEST');
    end if;
    select e.eid, e.platform_fee_bps into r_event from wallet.events e where e.eid = p_eid;
    if not found then
        return wallet_private.err('NOT_FOUND');
    end if;
    v_admin := wallet_private.is_admin(p_user);
    if not v_admin then
        select s.organizer_id into v_only_org
          from wallet.staff s where s.user_id = p_user and s.eid = p_eid and s.role = 'organizer';
        -- A non-admin always sees exactly one organizer; a NULL organizer_id must never mean "all".
        if not found or v_only_org is null then
            return wallet_private.err('FORBIDDEN');
        end if;
    end if;
    v_bps := coalesce(r_event.platform_fee_bps, wallet_private.cfg_int('platform_fee_bps')::int);

    with pay as (
        select p.organizer_id,
               sum(p.amount)::bigint as gross,
               coalesce(sum(p.amount) filter (where p.status = 'reversed'), 0)::bigint as reversed,
               count(*) filter (where p.status = 'posted') as n_posted,
               coalesce(sum(t.amount) filter (where p.status = 'posted'), 0)::bigint as test_funded
          from wallet.payments p
          left join lateral (
                select -sum(s.amount)::bigint as amount
                  from wallet.lot_spends s join wallet.lots l on l.id = s.lot_id
                 where s.kind = 'payment' and s.ref_id = p.id and l.is_test
               ) t on true
         where p.eid = p_eid
         group by p.organizer_id
    ), orgs as (
        select o.id, o.name
          from wallet.organizers o
         where (o.id in (select v.organizer_id from wallet.vendors v where v.eid = p_eid)
                or o.id in (select pay.organizer_id from pay))
           and (v_only_org is null or o.id = v_only_org)
    ), org_rows as (
        select o.id, o.name,
               coalesce(pay.gross, 0) as gross,
               coalesce(pay.reversed, 0) as reversed,
               coalesce(pay.test_funded, 0) as test_funded,
               coalesce(pay.gross, 0) - coalesce(pay.reversed, 0) - coalesce(pay.test_funded, 0) as net,
               coalesce(pay.n_posted, 0) as n_posted
          from orgs o
          left join pay on pay.organizer_id = o.id
    ), calc as (
        select r.*, (r.net * v_bps) / 10000 as fee from org_rows r
    )
    select coalesce(jsonb_agg(jsonb_build_object(
               'organizer_id', c.id, 'name', c.name, 'gross', c.gross, 'reversed', c.reversed,
               'test_funded', c.test_funded, 'net_collected', c.net, 'fee', c.fee, 'payable', c.net - c.fee, 'payments', c.n_posted)
             order by c.name, c.id), '[]'::jsonb),
           jsonb_build_object(
               'gross', coalesce(sum(c.gross), 0)::bigint,
               'reversed', coalesce(sum(c.reversed), 0)::bigint,
               'test_funded', coalesce(sum(c.test_funded), 0)::bigint,
               'net_collected', coalesce(sum(c.net), 0)::bigint,
               'fee', coalesce(sum(c.fee), 0)::bigint,
               'payable', coalesce(sum(c.net - c.fee), 0)::bigint,
               'payments', coalesce(sum(c.n_posted), 0)::bigint)
      into v_orgs, v_totals
      from calc c;

    select coalesce(sum(p.forfeited), 0)::bigint into v_forfeited from wallet.purses p where p.eid = p_eid;

    return jsonb_build_object('ok', true, 'eid', p_eid, 'fee_bps', v_bps, 'organizers', v_orgs,
                              'totals', v_totals, 'forfeited_total', v_forfeited);
end;
$$;

create or replace function wallet_private.charge_tokens(
    p_user uuid, p_amount bigint, p_kind text, p_ref uuid, p_revenue_type text)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_wid     uuid;
    v_wstatus text;
    v_balance bigint;
begin
    if p_user is null or p_amount is null or p_amount <= 0 or p_ref is null
       or p_kind not in ('order', 'ticket') or p_revenue_type not in ('store_revenue', 'ticket_revenue') then
        return wallet_private.err('BAD_REQUEST');
    end if;

    -- FOR SHARE serialises with freeze; lots are locked after it (consume_lots).
    select w.id, w.status into v_wid, v_wstatus from wallet.wallets w where w.user_id = p_user for share;
    if v_wid is null then
        return wallet_private.err('INSUFFICIENT_FUNDS'); -- never loaded tokens
    end if;
    if v_wstatus is distinct from 'active' then
        return wallet_private.err('FROZEN');
    end if;

    perform wallet_private.expire_lots(v_wid);

    begin
        v_balance := wallet_private.consume_lots(v_wid, p_amount, p_kind, p_ref);
    exception
        when sqlstate 'RVR02' then
            return wallet_private.err('INSUFFICIENT_FUNDS');
    end;

    perform wallet_private.ledger_post(p_kind, p_ref, null,
                                       'purse', wallet_private.universal_purse_account(v_wid),
                                       p_revenue_type, 'ravers', p_amount);
    -- The part drawn from test lots is no revenue.
    perform wallet_private.test_reclass(p_kind, p_ref, null, p_revenue_type, 'ravers');
    return jsonb_build_object('ok', true, 'balance', v_balance, 'paid_at', now(), 'replay', false);
end;
$$;

-- ===========================================================================
-- public functions
-- ===========================================================================

-- The signed-in user's role, for the app's admin UI: 'admin' only for a non-anonymous admin with the
-- wallet on. The server re-checks on every admin call.
create function public.wallet_role()
returns text
language sql
stable
security definer
set search_path = ''
as $$
    select case when wallet_private.role_caller_problem(auth.uid()) is null and wallet_private.is_admin(auth.uid())
                then 'admin' else 'user' end;
$$;

create function public.wallet_assign_admin(p_target uuid, p_grant boolean)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_problem text := wallet_private.role_caller_problem(auth.uid());
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    return wallet_private.assign_admin(auth.uid(), p_target, p_grant);
end;
$$;

create function public.wallet_svc_admin_receive(
    p_admin uuid, p_kid bigint, p_ctr bigint, p_wid uuid, p_eid bigint,
    p_amount bigint, p_order_id text, p_signed_ts bigint)
returns jsonb language sql security definer set search_path = ''
as $$ select wallet_private.admin_receive(p_admin, p_kid, p_ctr, p_wid, p_eid, p_amount, p_order_id, p_signed_ts); $$;

create function public.wallet_svc_admin_find_replay(
    p_admin uuid, p_kid bigint, p_ctr bigint, p_order_id text, p_amount bigint)
returns jsonb language sql stable security definer set search_path = ''
as $$ select wallet_private.admin_find_replay(p_admin, p_kid, p_ctr, p_order_id, p_amount); $$;

create function public.wallet_svc_admin_receipts(p_admin uuid)
returns jsonb language sql stable security definer set search_path = ''
as $$ select wallet_private.admin_receipts(p_admin); $$;

-- ===========================================================================
-- Privileges
-- ===========================================================================

revoke all on function wallet_private.test_reclass(text, uuid, int, text, text) from public, anon, authenticated, service_role;
revoke all on function wallet_private.grant_test_tokens(uuid)                    from public, anon, authenticated, service_role;
revoke all on function wallet_private.grant_test_tokens_all()                    from public, anon, authenticated, service_role;
revoke all on function wallet_private.assign_admin(uuid, uuid, boolean)          from public, anon, authenticated, service_role;
revoke all on function wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint)
    from public, anon, authenticated, service_role;
revoke all on function wallet_private.admin_receipts(uuid)                       from public, anon, authenticated, service_role;
revoke all on function wallet_private.admin_find_replay(uuid, bigint, bigint, text, bigint) from public, anon, authenticated, service_role;
revoke all on function wallet_private.role_caller_problem(uuid)                  from public, anon, authenticated, service_role;
revoke all on function wallet_private.grant_test_tokens_on_signup()              from public, anon, authenticated, service_role;
-- test_reclass posts ledger txns for a spend its caller has made: only the definer functions above call it.
grant execute on function wallet_private.grant_test_tokens(uuid)           to service_role;
grant execute on function wallet_private.grant_test_tokens_all()           to service_role;
grant execute on function wallet_private.assign_admin(uuid, uuid, boolean) to service_role;
grant execute on function wallet_private.admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint) to service_role;
grant execute on function wallet_private.admin_receipts(uuid)              to service_role;
grant execute on function wallet_private.admin_find_replay(uuid, bigint, bigint, text, bigint) to service_role;
grant execute on function wallet_private.role_caller_problem(uuid)         to service_role;
-- grant_test_tokens_on_signup runs only as the auth.users trigger.

revoke all on function public.wallet_role()                        from public, anon, authenticated, service_role;
revoke all on function public.wallet_assign_admin(uuid, boolean)   from public, anon, authenticated, service_role;
grant execute on function public.wallet_role()                      to authenticated;
grant execute on function public.wallet_assign_admin(uuid, boolean) to authenticated;

revoke all on function public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint)
    from public, anon, authenticated;
revoke all on function public.wallet_svc_admin_receipts(uuid) from public, anon, authenticated;
revoke all on function public.wallet_svc_admin_find_replay(uuid, bigint, bigint, text, bigint) from public, anon, authenticated;
grant execute on function public.wallet_svc_admin_find_replay(uuid, bigint, bigint, text, bigint) to service_role;
grant execute on function public.wallet_svc_admin_receive(uuid, bigint, bigint, uuid, bigint, bigint, text, bigint) to service_role;
grant execute on function public.wallet_svc_admin_receipts(uuid) to service_role;
