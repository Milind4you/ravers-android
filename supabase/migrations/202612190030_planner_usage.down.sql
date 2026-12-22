-- Reverses 202612190030_planner_usage.sql.
drop function if exists public.planner_take(uuid, integer);
drop function if exists public.planner_give_back(uuid);
drop table if exists public.planner_usage;
