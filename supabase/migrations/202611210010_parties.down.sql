-- Reverses 202611210010_parties.sql: drops the party-posters policies and bucket, the party RPCs and
-- helpers and public.parties. Refuses while a party other than the three seeded ones exists, a seeded party
-- has been saved or had its status changed (updated_by is set), or posters are stored (the old app catalog
-- cannot hold them; nothing a super admin made is thrown away). wallet.events rows and wallet.catalog_prices
-- rows are kept: the seeded ones existed before (or match the sandbox seed) and tickets refer to them.

do $$
begin
    if exists (select 1 from public.parties p
                where p.id not in ('evt-void-frequency', 'evt-bassment-004', 'evt-bassment-005')
                   or p.updated_by is not null) then
        raise exception 'cannot reverse: parties other than the seed exist or a seed party was edited';
    end if;
    if to_regclass('storage.objects') is not null
       and exists (select 1 from storage.objects o where o.bucket_id = 'party-posters') then
        raise exception 'cannot reverse: party posters are stored';
    end if;
end $$;

do $$
begin
    if to_regclass('storage.objects') is not null then
        drop policy if exists party_posters_select on storage.objects;
        drop policy if exists party_posters_insert on storage.objects;
        drop policy if exists party_posters_update on storage.objects;
        drop policy if exists party_posters_delete on storage.objects;
    end if;
    if to_regclass('storage.buckets') is not null then
        delete from storage.buckets b where b.id = 'party-posters';
    end if;
end $$;

drop function if exists public.party_pass_remaining();
drop function if exists public.party_set_status(text, text);
drop function if exists public.party_save(jsonb);
drop table if exists public.parties;
drop function if exists public.is_party_editor();
drop function if exists wallet_private.party_editor();
drop function if exists wallet_private.party_sync(text);
drop function if exists wallet_private.party_sold_problem(text, jsonb, jsonb);
drop function if exists wallet_private.pass_sold(text, text);
drop function if exists wallet_private.party_bad(text, int);
drop function if exists wallet_private.party_problem(jsonb);
drop function if exists wallet_private.party_area_ok(jsonb, jsonb);
drop function if exists wallet_private.party_num(jsonb, numeric, numeric, boolean);
drop function if exists wallet_private.party_str(jsonb, int, int);
