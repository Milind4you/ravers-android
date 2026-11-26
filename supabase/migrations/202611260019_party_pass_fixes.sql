-- Party pass fixes (review of 202611260018).
--
-- * A create ("is_new") of an id that is already a party was answered ok whenever the caller had created it
--   and could edit it, so a super admin (or an organizer with a second pass) re-using a name got "Saved" and
--   the next save overwrote the old party. Now only an organizer's retry of the party their own pass made in
--   the last 10 minutes counts (and it is saved as an update, keeping edits made between the taps); any other
--   taken id is BAD_REQUEST (field id) again, as before 0018.
-- * The same create from two devices: the one that waited on the pass lock got NO_PASS; it is now answered ok.
-- * Becoming party admin through a pass is logged in wallet.admin_role_log ('party_add', actor = target).
-- Reverse with 202611260019_party_pass_fixes.down.sql.

-- Whether p_user's pass made party p_id in the last 10 minutes.
create function wallet_private.recent_pass_party(p_user uuid, p_id text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (select 1 from wallet.party_passes pp
                    where pp.user_id = p_user and pp.used_party = p_id and pp.used_at > now() - interval '10 minutes');
$$;
revoke all on function wallet_private.recent_pass_party(uuid, text) from public, anon, authenticated, service_role;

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
    v_retry   boolean := false;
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
            -- A retry of an organizer's create that already went through (double tap, lost reply): saved as an
            -- update of that party. Only for the party the caller's pass made in the last 10 minutes; any other
            -- taken id (super admins included) is refused as before.
            if not v_super and wallet_private.can_edit_party(v_actor, v_id)
               and wallet_private.recent_pass_party(v_actor, v_id) then
                v_retry := true;
            else
                return wallet_private.party_bad('id');
            end if;
        end if;
        if not v_retry and exists (select 1 from wallet.events e where e.event_ref = v_id) then
            return wallet_private.party_bad('id');
        end if;
        if not v_super and not v_retry then
            select pp.id, pp.granted_by into v_pass, v_granter
              from wallet.party_passes pp
             where pp.user_id = v_actor and pp.used_at is null and pp.revoked_at is null
               for update;
            if v_pass is null then
                -- The same create from another device won the pass while this one waited on its lock.
                if wallet_private.recent_pass_party(v_actor, v_id) then
                    return jsonb_build_object('ok', true, 'id', v_id, 'status', 'draft');
                end if;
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
            if found then
                insert into wallet.admin_role_log (actor, target, action) values (v_actor, v_actor, 'party_add');
            end if;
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
