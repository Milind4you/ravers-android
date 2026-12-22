-- Reverses 202612190031_drop_planner_usage.sql.
-- AI party planner (2026-12-19): how many planner messages each person sent per day (India time).
-- ADDITIVE ONLY: one new table and two functions, all reachable by the service role only.

create table if not exists public.planner_usage (
    user_id uuid not null references auth.users (id) on delete cascade,
    day     date not null,
    used    integer not null default 0 check (used >= 0),
    primary key (user_id, day)
);
alter table public.planner_usage enable row level security;
revoke all on public.planner_usage from anon, authenticated;

-- Counts one message. Returns the messages left today, or -1 when the limit was already reached.
create or replace function public.planner_take(p_user uuid, p_limit integer)
returns integer
language plpgsql security definer set search_path = ''
as $$
declare
    v_used integer;
begin
    insert into public.planner_usage as u (user_id, day, used)
        values (p_user, (now() at time zone 'Asia/Kolkata')::date, 1)
    on conflict (user_id, day) do update set used = u.used + 1 where u.used < p_limit
    returning u.used into v_used;
    if v_used is null or v_used > p_limit then
        return -1;
    end if;
    return p_limit - v_used;
end;
$$;

-- Gives one message back when the AI could not answer.
create or replace function public.planner_give_back(p_user uuid)
returns void
language sql security definer set search_path = ''
as $$
    update public.planner_usage set used = greatest(used - 1, 0)
     where user_id = p_user and day = (now() at time zone 'Asia/Kolkata')::date;
$$;

revoke all on function public.planner_take(uuid, integer) from public, anon, authenticated;
revoke all on function public.planner_give_back(uuid) from public, anon, authenticated;
grant execute on function public.planner_take(uuid, integer) to service_role;
grant execute on function public.planner_give_back(uuid) to service_role;
