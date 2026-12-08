-- ══════════════════════════════════════════════════════════════════════
-- Wesal — the statuses belong to the friends, and to nobody else.
-- 2026-12-11
-- ══════════════════════════════════════════════════════════════════════
--
-- WHAT THIS FIXES
--
-- The statuses were wrapped for "every DM partner plus every contact
-- suggestion" — that is, for everybody the phone had ever heard of,
-- accepted friendship or not. Nothing on the server stopped it, so:
--
--   * a status could reach a person who was never a friend, and
--   * the status list could show rows from people who are not friends.
--
-- The friendship table is the only place that knows the truth, so the
-- rule is enforced there — not in the phone:
--
--   1. `wesal_post_status` drops every viewer key that is not for an
--      accepted friend of the owner. The owner always keeps their own
--      key, so your own status stays visible to you.
--   2. `wesal_list_statuses` returns the statuses of accepted friends
--      only (plus your own).
--   3. `wesal_list_friends` is new: it hands the phone the list of
--      accepted friends WITH their public keys, so the app can wrap
--      the key for exactly those people and show exactly their rows —
--      even for a friend it has never opened a chat with.
--
-- Nothing about the encryption changes: a status is still encrypted
-- once and every viewer gets the same key, wrapped for their eyes.
-- The old `wesal_list_directory` / `wesal_sync_contacts` treat "there
-- is a DM" as friendship, which is why they could not be used here:
-- a DM can exist without an accepted request.
--
-- ══════════════════════════════════════════════════════════════════════

-- ──────────────────────────────────────────────────────────────────────
-- 1) The accepted friends — the audience of a status.
-- ──────────────────────────────────────────────────────────────────────

create or replace function public.wesal_list_friends(
  p_phone_hash text,
  p_auth_token_hash text
) returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_me public.wesal_users%rowtype;
  v_out jsonb;
begin
  select * into v_me
    from public.wesal_users
   where phone_hash = p_phone_hash and auth_token_hash = p_auth_token_hash;
  if not found then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;

  return jsonb_build_object(
    'ok', true,
    'friends', coalesce((
      select jsonb_agg(to_jsonb(f) order by f.display_name nulls last)
        from (
          select u.phone_hash,
                 u.phone_display,
                 u.display_name,
                 u.about,
                 u.identity_pub_spki,
                 (not coalesce(u.hide_last_seen, false)
                   and u.last_seen_at > now() - interval '25 seconds') as is_online,
                 case when coalesce(u.hide_last_seen, false) then null
                      else u.last_seen_at end as last_seen_at,
                 (select count(*) from public.wesal_statuses s
                   where s.owner_hash = u.phone_hash
                     and s.expires_at > now()) as active_statuses
            from public.wesal_friend_requests r
            join public.wesal_users u
              on u.phone_hash = case when r.from_hash = p_phone_hash
                                    then r.to_hash else r.from_hash end
           where r.status = 'accepted'
             and (r.from_hash = p_phone_hash or r.to_hash = p_phone_hash)
             and u.phone_hash <> p_phone_hash
             and not exists (
               select 1 from public.wesal_blocks b
                where (b.blocker_hash = p_phone_hash and b.blocked_hash = u.phone_hash)
                   or (b.blocker_hash = u.phone_hash and b.blocked_hash = p_phone_hash)
             )
        ) f
    ), '[]'::jsonb)
  );
end;
$$;

-- ──────────────────────────────────────────────────────────────────────
-- 2) Publishing: only an accepted friend gets a key.
-- ──────────────────────────────────────────────────────────────────────

create or replace function public.wesal_post_status(
  p_phone_hash text,
  p_auth_token_hash text,
  p_payload_enc text,
  p_key_salt text,
  p_expires_hours integer,
  p_keys jsonb
) returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
DECLARE
  v_me public.wesal_users%ROWTYPE;
  v_id bigint;
  v_hours int;
  v_elem jsonb;
  v_viewer text;
BEGIN
  SELECT * INTO v_me FROM public.wesal_users WHERE phone_hash=p_phone_hash AND auth_token_hash=p_auth_token_hash;
  IF NOT FOUND THEN RETURN jsonb_build_object('ok',false,'error','unauthorized'); END IF;
  IF p_payload_enc IS NULL OR char_length(p_payload_enc) < 8 OR char_length(p_payload_enc) > 12000000 THEN
    RETURN jsonb_build_object('ok',false,'error','invalid_payload');
  END IF;
  IF p_key_salt IS NULL OR char_length(p_key_salt) < 4 OR char_length(p_key_salt) > 128 THEN
    RETURN jsonb_build_object('ok',false,'error','invalid_payload');
  END IF;
  v_hours := CASE WHEN p_expires_hours IN (12,24,48) THEN p_expires_hours ELSE 24 END;
  IF p_keys IS NULL OR jsonb_typeof(p_keys) <> 'array' OR jsonb_array_length(p_keys) > 300 THEN
    RETURN jsonb_build_object('ok',false,'error','invalid_keys');
  END IF;

  INSERT INTO public.wesal_statuses (owner_hash, payload_enc, key_salt, expires_at)
  VALUES (p_phone_hash, p_payload_enc, p_key_salt, now() + make_interval(hours => v_hours))
  RETURNING id INTO v_id;

  FOR v_elem IN SELECT * FROM jsonb_array_elements(p_keys) LOOP
    IF (v_elem->>'viewer_hash') IS NOT NULL AND (v_elem->>'wrapped_key_enc') IS NOT NULL THEN
      v_viewer := v_elem->>'viewer_hash';
      -- THE RULE: a key goes to the owner themself, or to an accepted
      -- friend — to nobody else. A blocked pair gets nothing, and a
      -- pending request is not a friendship yet.
      IF v_viewer = p_phone_hash OR EXISTS (
            SELECT 1 FROM public.wesal_friend_requests r
             WHERE r.status = 'accepted'
               AND ( (r.from_hash = p_phone_hash AND r.to_hash = v_viewer)
                  OR (r.to_hash = p_phone_hash AND r.from_hash = v_viewer) )
          ) THEN
        IF NOT EXISTS (
             SELECT 1 FROM public.wesal_blocks b
              WHERE (b.blocker_hash = p_phone_hash AND b.blocked_hash = v_viewer)
                 OR (b.blocker_hash = v_viewer AND b.blocked_hash = p_phone_hash)
           ) THEN
          INSERT INTO public.wesal_status_keys (status_id, viewer_hash, wrapped_key_enc)
          VALUES (v_id, v_viewer, v_elem->>'wrapped_key_enc')
          ON CONFLICT (status_id, viewer_hash) DO NOTHING;
        END IF;
      END IF;
    END IF;
  END LOOP;

  DELETE FROM public.wesal_statuses WHERE expires_at < now() - interval '1 day';
  RETURN jsonb_build_object('ok', true, 'id', v_id, 'expires_hours', v_hours);
END;
$$;

-- ──────────────────────────────────────────────────────────────────────
-- 3) Reading: the statuses of the accepted friends, and your own.
-- ──────────────────────────────────────────────────────────────────────

create or replace function public.wesal_list_statuses(
  p_phone_hash text,
  p_auth_token_hash text
) returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare v_me public.wesal_users%rowtype; v_out jsonb;
begin
  select * into v_me from public.wesal_users where phone_hash=p_phone_hash and auth_token_hash=p_auth_token_hash;
  if not found then return jsonb_build_object('ok',false,'error','unauthorized'); end if;
  delete from public.wesal_statuses where expires_at < now();
  select coalesce(jsonb_agg(row_obj order by created_at desc), '[]'::jsonb) into v_out
  from (
    select s.created_at,
      jsonb_build_object(
        'id', s.id, 'owner_hash', s.owner_hash, 'owner_name', u.display_name,
        'owner_phone_display', u.phone_display, 'owner_pub_spki', u.identity_pub_spki,
        'owner_avatar_ver', u.avatar_ver,
        'payload_enc', s.payload_enc, 'key_salt', s.key_salt,
        'wrapped_key_enc', k.wrapped_key_enc, 'mine', (s.owner_hash = p_phone_hash),
        'created_at', s.created_at, 'expires_at', s.expires_at
      ) as row_obj
    from public.wesal_statuses s
    join public.wesal_users u on u.phone_hash = s.owner_hash
    join public.wesal_status_keys k on k.status_id = s.id and k.viewer_hash = p_phone_hash
    where s.expires_at > now()
      -- THE RULE: your own statuses, and the statuses of the people who
      -- are actually your friends. A status that was wrapped for you
      -- before the friendship was accepted is not shown.
      and (
        s.owner_hash = p_phone_hash
        or exists (
          select 1 from public.wesal_friend_requests r
           where r.status = 'accepted'
             and ( (r.from_hash = p_phone_hash AND r.to_hash = s.owner_hash)
                OR (r.to_hash = p_phone_hash AND r.from_hash = s.owner_hash) )
        )
      )
      and not exists (
        select 1 from public.wesal_blocks b
         where (b.blocker_hash = p_phone_hash AND b.blocked_hash = s.owner_hash)
            OR (b.blocker_hash = s.owner_hash AND b.blocked_hash = p_phone_hash)
      )
  ) sub;
  return jsonb_build_object('ok', true, 'statuses', coalesce(v_out, '[]'::jsonb), 'server_now', now());
end;
$$;

-- ──────────────────────────────────────────────────────────────────────
-- 4) The keys that were wrapped before the rule existed.
--
-- The statuses published by the old builds carried keys for people who
-- were not friends. The read rule above already hides them, but the
-- wrapped keys themselves are removed too, so a stranger's phone does
-- not keep a key it must never use.
-- ──────────────────────────────────────────────────────────────────────

delete from public.wesal_status_keys k
 using public.wesal_statuses s
  where k.status_id = s.id
    and not (
      k.viewer_hash = s.owner_hash
      or exists (
        select 1 from public.wesal_friend_requests r
         where r.status = 'accepted'
           and ( (r.from_hash = s.owner_hash AND r.to_hash = k.viewer_hash)
              OR (r.to_hash = s.owner_hash AND r.from_hash = k.viewer_hash) )
      )
    );

-- ──────────────────────────────────────────────────────────────────────
-- 5) The same rights for everybody who calls them.
-- ──────────────────────────────────────────────────────────────────────

grant execute on function public.wesal_list_friends(text, text) to anon, authenticated, service_role;
grant execute on function public.wesal_post_status(text, text, text, text, integer, jsonb) to anon, authenticated, service_role;
grant execute on function public.wesal_list_statuses(text, text) to anon, authenticated, service_role;
