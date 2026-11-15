-- DJ applications: an artist asks to be showcased on RAVERS.IN and booked for parties.
-- One application per user. Users read and edit their own while it is pending; only staff
-- (service role / dashboard) move it to reviewing, approved or declined.
create table public.dj_applications (
    id            uuid primary key default gen_random_uuid(),
    user_id       uuid not null unique references auth.users (id) on delete cascade,
    artist_name   text not null check (char_length(btrim(artist_name)) between 2 and 60),
    city          text not null check (char_length(btrim(city)) between 2 and 60),
    genres        text[] not null check (cardinality(genres) between 1 and 6),
    years_playing int  check (years_playing between 0 and 60),
    mix_url       text not null check (char_length(mix_url) <= 300 and mix_url ~* '^https?://[^\s]+$'),
    instagram     text check (instagram is null or char_length(instagram) <= 60),
    bio           text check (bio is null or char_length(bio) <= 600),
    status        text not null default 'pending' check (status in ('pending', 'reviewing', 'approved', 'declined')),
    created_at    timestamptz not null default now(),
    updated_at    timestamptz not null default now()
);

alter table public.dj_applications enable row level security;

create policy dj_applications_select_own on public.dj_applications
    for select to authenticated using (user_id = (select auth.uid()));

create policy dj_applications_insert_own on public.dj_applications
    for insert to authenticated with check (user_id = (select auth.uid()) and status = 'pending');

create policy dj_applications_update_own_pending on public.dj_applications
    for update to authenticated
    using (user_id = (select auth.uid()) and status = 'pending')
    with check (user_id = (select auth.uid()) and status = 'pending');

create policy dj_applications_delete_own_pending on public.dj_applications
    for delete to authenticated using (user_id = (select auth.uid()) and status = 'pending');

create or replace function public.dj_applications_touch() returns trigger
language plpgsql set search_path = '' as $$
begin
    new.updated_at := now();
    return new;
end $$;

create trigger dj_applications_touch before update on public.dj_applications
    for each row execute function public.dj_applications_touch();

grant select, insert, update, delete on public.dj_applications to authenticated;
