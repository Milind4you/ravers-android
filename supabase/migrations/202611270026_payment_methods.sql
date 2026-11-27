-- 0026 · Saved payment preferences (the checkout's "saved UPI / card" list).
-- Plain words: each person can see, add, change and delete only their own rows. Only a UPI ID or the
-- card's brand, last 4 digits and expiry are kept, never a full card number, CVV or UPI PIN.
create table if not exists public.payment_methods (
    id              text primary key check (length(id) between 1 and 64),
    user_id         uuid not null default auth.uid() references auth.users on delete cascade,
    kind            text not null check (kind in ('upi', 'card')),
    upi_id          text check (upi_id is null or length(upi_id) <= 100),
    cardholder_name text check (cardholder_name is null or length(cardholder_name) <= 80),
    card_brand      text check (card_brand is null or length(card_brand) <= 30),
    card_last_four  text check (card_last_four is null or card_last_four ~ '^[0-9]{4}$'),
    expiry_month    int  check (expiry_month is null or expiry_month between 1 and 12),
    expiry_year     int  check (expiry_year is null or expiry_year between 2000 and 2100),
    created_at      timestamptz not null default now(),
    check ((kind = 'upi' and upi_id is not null) or (kind = 'card' and card_last_four is not null))
);
comment on table public.payment_methods is 'Saved payment preferences per person: UPI ID or card brand + last 4. No full card numbers.';
create index if not exists payment_methods_user_created_idx on public.payment_methods (user_id, created_at desc);

alter table public.payment_methods enable row level security;
revoke all on public.payment_methods from anon, public;
grant select, insert, update, delete on public.payment_methods to authenticated;

create policy payment_methods_select_own on public.payment_methods for select to authenticated
    using (user_id = (select auth.uid()));
create policy payment_methods_insert_own on public.payment_methods for insert to authenticated
    with check (user_id = (select auth.uid()));
create policy payment_methods_update_own on public.payment_methods for update to authenticated
    using (user_id = (select auth.uid())) with check (user_id = (select auth.uid()));
create policy payment_methods_delete_own on public.payment_methods for delete to authenticated
    using (user_id = (select auth.uid()));
