-- Account deletion that works for everyone and keeps the money trail (Play account-deletion policy,
-- GST record keeping).
--
-- Before: delete_my_account() deleted auth.users, which
--   * FAILED for anyone with a legacy Rave Token row (token_topups / token_account_ledger /
--     token_payment_intents / token_purchases reference auth.users with NO ACTION), and
--   * DELETED every order and ticket (ON DELETE CASCADE), losing payment records the business
--     must keep.
-- After: those references become ON DELETE SET NULL. Deleting the account removes the person
-- (profile, photos, preferences, age, Partner and chat data cascade as before); orders, tickets and
-- token records stay, with no user attached. The order's delivery address is kept for the invoice.
--
-- Reverse with 202611240015_account_deletion_keeps_records.down.sql (only while no orphaned rows exist).

begin;

alter table public.orders alter column user_id drop not null;
alter table public.orders drop constraint orders_user_id_fkey,
    add constraint orders_user_id_fkey foreign key (user_id) references auth.users(id) on delete set null;

alter table public.tickets alter column user_id drop not null;
alter table public.tickets drop constraint tickets_user_id_fkey,
    add constraint tickets_user_id_fkey foreign key (user_id) references auth.users(id) on delete set null;

-- Legacy Rave Token tables (from the iOS app). Skipped where a table doesn't exist.
do $$
declare
    r record;
begin
    for r in select * from (values
        ('token_account_ledger',     'token_account_ledger_user_id_fkey',          'user_id'),
        ('token_admin_audit',        'token_admin_audit_actor_id_fkey',            'actor_id'),
        ('token_payment_intents',    'token_payment_intents_sender_id_fkey',       'sender_id'),
        ('token_payment_intents',    'token_payment_intents_recipient_id_fkey',    'recipient_id'),
        ('token_purchases',          'token_purchases_user_id_fkey',               'user_id'),
        ('token_receiver_approvals', 'token_receiver_approvals_approved_by_fkey',  'approved_by'),
        ('token_topups',             'token_topups_reviewed_by_fkey',              'reviewed_by'),
        ('token_topups',             'token_topups_user_id_fkey',                  'user_id')
    ) as t(tbl, con, col) loop
        if exists (select 1 from pg_constraint c where c.conname = r.con
                   and c.conrelid = to_regclass('public.' || r.tbl)) then
            execute format('alter table public.%I alter column %I drop not null', r.tbl, r.col);
            execute format('alter table public.%I drop constraint %I, add constraint %I foreign key (%I) '
                           'references auth.users(id) on delete set null', r.tbl, r.con, r.con, r.col);
        end if;
    end loop;
    -- Both people of a token payment may be deleted: two nulls must not break the "not to yourself" rule.
    if exists (select 1 from pg_constraint c where c.conname = 'token_payment_intents_check'
               and c.conrelid = to_regclass('public.token_payment_intents')) then
        alter table public.token_payment_intents drop constraint token_payment_intents_check,
            add constraint token_payment_intents_check
                check (sender_id is null or recipient_id is null or sender_id <> recipient_id);
    end if;
end;
$$;

commit;
