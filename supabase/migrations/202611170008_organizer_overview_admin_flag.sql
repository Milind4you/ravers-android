-- Organizer overview: each admin row says whether that person is still a party admin of the party.
--
-- 202611170007's organizer_overview() lists a party's admins plus anyone else who took payments there (a
-- removed party admin, a super admin). The app offered "remove" on every row, so removing someone who had
-- receipts looked like it failed: they stayed listed. Each admin object now carries is_party_admin (a row in
-- wallet.party_admins for that party); the app offers remove only on those and marks the others "Former".
-- Otherwise identical to 202611170007's version; grants unchanged (authenticated only).
--   admins:[{user_id, email, name, total, receipts, last_at, is_party_admin}]
-- Reverse with 202611170008_organizer_overview_admin_flag.down.sql.

create or replace function public.organizer_overview()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_user    uuid := auth.uid();
    v_problem text := wallet_private.role_caller_problem(v_user);
    v_super   boolean;
begin
    if v_problem is not null then
        return wallet_private.err(v_problem);
    end if;
    v_super := wallet_private.is_admin(v_user);
    if not v_super and not exists (select 1 from wallet.party_admins pa where pa.user_id = v_user) then
        return wallet_private.err('NOT_ADMIN');
    end if;

    return jsonb_build_object(
        'ok', true,
        'role', case when v_super then 'super_admin' else 'admin' end,
        'parties', coalesce((
            select jsonb_agg(jsonb_build_object(
                       'eid', e.eid, 'event_ref', e.event_ref, 'name', e.name, 'starts_at', e.starts_at,
                       'status', e.status,
                       'total', (select coalesce(sum(r.amount), 0)::bigint from wallet.admin_receipts r where r.eid = e.eid),
                       'admins', coalesce((
                           select jsonb_agg(jsonb_build_object(
                                      'user_id', a.user_id, 'email', u.email,
                                      'name', nullif(btrim(pr.display_name), ''),
                                      'total', a.total, 'receipts', a.receipts, 'last_at', a.last_at,
                                      'is_party_admin', exists (select 1 from wallet.party_admins pa
                                                                 where pa.eid = e.eid and pa.user_id = a.user_id))
                                  order by a.total desc, u.email, a.user_id)
                             from (select m.user_id,
                                          coalesce(sum(r.amount), 0)::bigint as total,
                                          count(r.id)::int as receipts,
                                          max(r.accepted_at) as last_at
                                     from (select pa.user_id from wallet.party_admins pa where pa.eid = e.eid
                                           union
                                           select r2.admin_user from wallet.admin_receipts r2 where r2.eid = e.eid) m
                                     left join wallet.admin_receipts r on r.eid = e.eid and r.admin_user = m.user_id
                                    group by m.user_id) a
                             left join auth.users u on u.id = a.user_id
                             left join public.profiles pr on pr.id = a.user_id), '[]'::jsonb))
                   order by e.starts_at, e.eid)
              from wallet.events e
             where v_super
                or exists (select 1 from wallet.party_admins pa where pa.eid = e.eid and pa.user_id = v_user)),
            '[]'::jsonb));
end;
$$;

revoke all on function public.organizer_overview() from public, anon, authenticated, service_role;
grant execute on function public.organizer_overview() to authenticated;
