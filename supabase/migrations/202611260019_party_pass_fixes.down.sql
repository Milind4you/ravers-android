-- Undo 0019: restore 0018's party_save and drop the helper.
create or replace function public.party_save(p jsonb)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_actor   uuid := wallet_private.party_actor();
    v_super   boolean;
    v_problem jsonb;
    v_id      text;
    v_pass    uuid;
    v_granter uuid;
    v_eid     int;
    r         public.parties%rowtype;
begin
    if v_actor is null then
        return wallet_private.err('NOT_ADMIN');
    end if;
    v_super := wallet_private.is_admin(v_actor);
    -- Callers who could never save anything are refused before validation says anything about the input.
    if not v_super and not wallet_private.has_party_pass(v_actor)
       and not exists (select 1 from wallet.party_admins pa where pa.user_id = v_actor) then
        return wallet_private.err('NOT_ADMIN');
    end if;
    v_problem := wallet_private.party_problem(p);
    if v_problem is not null then
        return v_problem;
    end if;
    v_id := p->>'id';

    select * into r from public.parties pt where pt.id = v_id for update;
    if coalesce(p->'is_new', 'false'::jsonb) = 'true'::jsonb then
        if found then
            -- A retry of a create that already went through (double tap, lost reply): answer it as saved.
            if r.created_by = v_actor and wallet_private.can_edit_party(v_actor, v_id) and r.status <> 'cancelled' then
                return jsonb_build_object('ok', true, 'id', v_id, 'status', r.status);
            end if;
            return wallet_private.party_bad('id');
        end if;
        if exists (select 1 from wallet.events e where e.event_ref = v_id) then
            return wallet_private.party_bad('id');
        end if;
        if not v_super then
            select pp.id, pp.granted_by into v_pass, v_granter
              from wallet.party_passes pp
             where pp.user_id = v_actor and pp.used_at is null and pp.revoked_at is null
               for update;
            if v_pass is null then
                return wallet_private.err('NO_PASS');
            end if;
        end if;
    else
        if not found then
            return wallet_private.party_bad('id');
        end if;
        if not wallet_private.can_edit_party(v_actor, v_id) then
            return wallet_private.err('NOT_ADMIN');
        end if;
    end if;
    if r.status = 'cancelled' then
        return wallet_private.party_bad('status');
    end if;

    v_problem := wallet_private.party_sold_problem(v_id, r.passes, p->'passes');
    if v_problem is not null then
        return v_problem;
    end if;

    if r.id is null then
        insert into public.parties (id, name, venue, city, address, starts_at, ends_at, genres, about, about_title,
                                    poster_path, lineup, passes, venue_plan, status, created_by, updated_by)
        values (v_id, btrim(p->>'name'), btrim(p->>'venue'), btrim(p->>'city'), nullif(btrim(p->>'address'), ''),
                (p->>'starts_at')::timestamptz, (p->>'ends_at')::timestamptz,
                coalesce(array(select btrim(g) from jsonb_array_elements_text(coalesce(p->'genres', '[]'::jsonb)) g), '{}'),
                nullif(btrim(p->>'about'), ''), nullif(btrim(p->>'about_title'), ''), nullif(p->>'poster_path', ''),
                coalesce(nullif(p->'lineup', 'null'::jsonb), '[]'::jsonb), p->'passes',
                nullif(p->'venue_plan', 'null'::jsonb), 'draft', v_actor, v_actor);
        if v_pass is not null then
            -- Use the pass: the party gets its (open) events row now so the holder can be its party admin.
            update wallet.party_passes pp set used_at = now(), used_party = v_id where pp.id = v_pass;
            perform wallet_private.party_sync(v_id);
            select e.eid into strict v_eid from wallet.events e where e.event_ref = v_id;
            insert into wallet.party_admins (eid, user_id, added_by) values (v_eid, v_actor, v_granter)
            on conflict (eid, user_id) do nothing;
        end if;
    else
        update public.parties pt
           set name = btrim(p->>'name'), venue = btrim(p->>'venue'), city = btrim(p->>'city'),
               address = nullif(btrim(p->>'address'), ''),
               starts_at = (p->>'starts_at')::timestamptz, ends_at = (p->>'ends_at')::timestamptz,
               genres = coalesce(array(select btrim(g) from jsonb_array_elements_text(coalesce(p->'genres', '[]'::jsonb)) g), '{}'),
               about = nullif(btrim(p->>'about'), ''), about_title = nullif(btrim(p->>'about_title'), ''),
               poster_path = nullif(p->>'poster_path', ''),
               lineup = coalesce(nullif(p->'lineup', 'null'::jsonb), '[]'::jsonb), passes = p->'passes',
               venue_plan = nullif(p->'venue_plan', 'null'::jsonb),
               updated_by = v_actor, updated_at = now()
         where pt.id = v_id;
        if r.status = 'published' or exists (select 1 from wallet.events e where e.event_ref = v_id) then
            perform wallet_private.party_sync(v_id);
        end if;
    end if;

    return jsonb_build_object('ok', true, 'id', v_id, 'status', coalesce(r.status, 'draft'));
end;
$$;

drop function wallet_private.recent_pass_party(uuid, text);
