-- The AI planner runs in the app since 2026-12-19, so its message counter is gone. The table was empty.
drop function if exists public.planner_take(uuid, integer);
drop function if exists public.planner_give_back(uuid);
drop table if exists public.planner_usage;
