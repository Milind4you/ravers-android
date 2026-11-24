\set ON_ERROR_STOP 1
insert into auth.users(id,email,email_confirmed_at) values
 ('00000000-0000-4000-8000-00000000000a','a@t',now()),('00000000-0000-4000-8000-00000000000b','b@t',now());
insert into public.profiles(id,display_name,email) values
 ('00000000-0000-4000-8000-00000000000a','A','a@t'),('00000000-0000-4000-8000-00000000000b','B','b@t');
insert into public.tickets(user_id,event_id,event,tier,quantity,total,payment_status,status) values
 ('00000000-0000-4000-8000-00000000000a','e','{"id":"e"}','{"price":1}',1,1,'paid','Confirmed'),
 ('00000000-0000-4000-8000-00000000000b','e','{"id":"e"}','{"price":1}',1,1,'paid','Confirmed');
set role authenticated;
do $$
declare a uuid := '00000000-0000-4000-8000-00000000000a'; b uuid := '00000000-0000-4000-8000-00000000000b'; j jsonb; n int;
begin
  perform set_config('request.jwt.claim.sub', b::text, true);
  j := public.confirm_adult(date '1990-05-05'); assert j->>'adult' = 'true', 'b adult '||j;
  perform set_config('request.jwt.claim.sub', a::text, true);
  j := public.my_age_status(); assert j->>'set' = 'false', 'fresh '||j;
  begin perform public.get_partner_candidates(); assert false, 'no age -> refused'; exception when insufficient_privilege then null; end;
  j := public.confirm_adult(current_date + 1); assert j->>'code' = 'INVALID_DATE', 'future '||j;
  j := public.confirm_adult((current_date - interval '17 years')::date); assert j->>'adult' = 'false', 'minor '||j;
  j := public.confirm_adult(date '1995-01-01'); assert j->>'code' = 'ALREADY_SET', 'retry '||j;
  begin perform public.get_partner_candidates(); assert false, 'minor refused'; exception when insufficient_privilege then null; end;
  begin insert into public.profile_age values (a, '1990-01-01'); assert false, 'direct write'; exception when insufficient_privilege then null; end;
end $$;
reset role;
update public.profile_age set birth_date = '1995-01-01' where user_id = '00000000-0000-4000-8000-00000000000a';
set role authenticated;
do $$
declare a uuid := '00000000-0000-4000-8000-00000000000a'; b uuid := '00000000-0000-4000-8000-00000000000b'; j jsonb; n int;
begin
  perform set_config('request.jwt.claim.sub', a::text, true);
  select count(*) into n from public.get_partner_candidates(); assert n = 1, 'b visible '||n;
  assert (select (c->>'age')::int from public.get_partner_candidates() c) >= 36, 'real age';
  perform public.record_partner_swipe(b, 'like');
  perform set_config('request.jwt.claim.sub', b::text, true);
  perform public.record_partner_swipe(a, 'like');
  select count(*) into n from public.get_partner_matches(); assert n = 1, 'matched';
  j := public.report_partner(a, 'harassment', '  rude  '); assert j->>'ok' = 'true', 'report '||j;
  j := public.report_partner(a, 'spam');
  j := public.report_partner(a, 'bogus'); assert j->>'code' = 'INVALID_REASON', 'reason '||j;
  select count(*) into n from public.get_partner_matches(); assert n = 0, 'match ended';
  perform set_config('request.jwt.claim.sub', a::text, true);
  select count(*) into n from public.get_partner_matches(); assert n = 0, 'ended for a too';
  begin perform public.record_partner_swipe(b, 'like'); assert false, 'blocked swipe'; exception when insufficient_privilege then null; end;
  begin perform count(*) from public.partner_reports; assert false, 'reports hidden'; exception when insufficient_privilege then null; end;
end $$;
reset role;
select count(*) = 1 and min(details) = 'rude' as one_trimmed_report from public.partner_reports;
