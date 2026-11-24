-- Reverses 202611240015. Fails if a deleted account left orders, tickets or token rows with no user
-- (those can't go back to NOT NULL); delete or reassign them first.

begin;

alter table public.orders drop constraint orders_user_id_fkey,
    add constraint orders_user_id_fkey foreign key (user_id) references auth.users(id) on delete cascade;
alter table public.orders alter column user_id set not null;

alter table public.tickets drop constraint tickets_user_id_fkey,
    add constraint tickets_user_id_fkey foreign key (user_id) references auth.users(id) on delete cascade;
alter table public.tickets alter column user_id set not null;

do $$
declare
    r record;
begin
    for r in select * from (values
        ('token_account_ledger',     'token_account_ledger_user_id_fkey',          'user_id',      true),
        ('token_admin_audit',        'token_admin_audit_actor_id_fkey',            'actor_id',     false),
        ('token_payment_intents',    'token_payment_intents_sender_id_fkey',       'sender_id',    true),
        ('token_payment_intents',    'token_payment_intents_recipient_id_fkey',    'recipient_id', false),
        ('token_purchases',          'token_purchases_user_id_fkey',               'user_id',      true),
        ('token_receiver_approvals', 'token_receiver_approvals_approved_by_fkey',  'approved_by',  false),
        ('token_topups',             'token_topups_reviewed_by_fkey',              'reviewed_by',  false),
        ('token_topups',             'token_topups_user_id_fkey',                  'user_id',      true)
    ) as t(tbl, con, col, required) loop
        if exists (select 1 from pg_constraint c where c.conname = r.con
                   and c.conrelid = to_regclass('public.' || r.tbl)) then
            execute format('alter table public.%I drop constraint %I, add constraint %I foreign key (%I) '
                           'references auth.users(id)', r.tbl, r.con, r.con, r.col);
            if r.required then
                execute format('alter table public.%I alter column %I set not null', r.tbl, r.col);
            end if;
        end if;
    end loop;
    if to_regclass('public.token_payment_intents') is not null then
        alter table public.token_payment_intents drop constraint if exists token_payment_intents_check,
            add constraint token_payment_intents_check check (sender_id is distinct from recipient_id);
    end if;
end;
$$;

commit;
