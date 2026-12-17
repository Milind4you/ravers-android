-- Reverses 202612160029_community_moderation.sql. Touches only the objects it created, plus un-hides posts that
-- the report threshold auto-hid (3+ report rows) so reversal does not leave them stuck. Admin hides with fewer
-- than 3 reports stay as they are.
do $$
begin
    if to_regclass('public.community_posts') is not null and to_regclass('public.community_reports') is not null then
        update public.community_posts p set hidden = false
         where p.hidden
           and (select count(*) from public.community_reports r where r.post_id = p.id) >= 3;
    end if;
end
$$;

drop function if exists public.community_report(uuid, text);
drop function if exists public.community_hide(uuid, boolean);
drop function if exists public.community_hidden(text);
drop function if exists public.community_moderator(text);
drop table if exists public.community_reports;
