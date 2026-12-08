-- ══════════════════════════════════════════════════════════════════════
-- Wesal — the status lives 12 hours, and the server takes it away.
-- 2026-12-12
-- ══════════════════════════════════════════════════════════════════════
--
-- WHAT THIS FIXES
--
-- The phone used to ask the user "how long should this status live?"
-- and the server kept the row for whatever the user picked (12, 24 or
-- 48 hours). The user does not want that question, and the honest
-- answer is that the CLEANUP was never the server's job:
--
--   * `wesal_list_statuses` deleted the expired rows, but ONLY when
--     somebody happened to open the status tab. A status nobody looked
--     at could stay in the table forever.
--   * the wrapped keys of an expired status stayed in the database too.
--
-- THE RULE NOW
--
--   1. A status lives exactly 12 hours. The phone does not ask, and
--      the server does not accept a different length.
--   2. The SERVER removes the expired statuses by itself (pg_cron, every
--      hour) — the rows and their wrapped keys together.
--   3. The reading rule still hides an expired status instantly, even
--      between two cron runs, so nothing ever shows up late.
--
-- The user never sees any of this: no dialog, no countdown, no timer.
-- A status is there, and then it is gone.
--
-- ══════════════════════════════════════════════════════════════════════

-- ──────────────────────────────────────────────────────────────────────
-- 1) The cleanup function: the rows AND the keys go together.
-- ──────────────────────────────────────────────────────────────────────

create or replace function public.wesal_purge_expired_statuses()
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $body$
declare
  v_rows integer;
  v_keys integer;
begin
  delete from public.wesal_status_keys k
   using public.wesal_statuses s
    where k.status_id = s.id
      and s.expires_at < now();
  get diagnostics v_keys = row_count;

  delete from public.wesal_statuses
   where expires_at < now();
  get diagnostics v_rows = row_count;

  return jsonb_build_object('ok', true, 'statuses_removed', v_rows, 'keys_removed', v_keys);
end;
$body$;

-- ──────────────────────────────────────────────────────────────────────
-- 2) Publishing: 12 hours, always.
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
as $body$
DECLARE
  v_me public.wesal_users%ROWTYPE;
  v_id bigint;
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
  IF p_keys IS NULL OR jsonb_typeof(p_keys) <> 'array' OR jsonb_array_length(p_keys) > 300 THEN
    RETURN jsonb_build_object('ok',false,'error','invalid_keys');
  END IF;

  -- THE RULE: a status lives 12 hours. The length is not the user's
  -- choice — `p_expires_hours` is kept only so the older phones keep
  -- working, and its value is ignored on purpose.
  INSERT INTO public.wesal_statuses (owner_hash, payload_enc, key_salt, expires_at)
  VALUES (p_phone_hash, p_payload_enc, p_key_salt, now() + interval '12 hours')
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

  RETURN jsonb_build_object('ok', true, 'id', v_id, 'expires_hours', 12);
END;
$body$;

-- ──────────────────────────────────────────────────────────────────────
-- 3) The cron job: the server cleans up by itself, every hour.
-- ──────────────────────────────────────────────────────────────────────

do $do$
begin
  if not exists (select 1 from pg_extension where extname = 'pg_cron') then
    raise notice 'pg_cron is not available — the expired statuses are still hidden on read.';
    return;
  end if;

  -- The old job (if a previous run created it) goes first, so the
  -- schedule is never doubled.
  if exists (select 1 from cron.job where jobname = 'wesal-purge-expired-statuses') then
    perform cron.unschedule('wesal-purge-expired-statuses');
  end if;

  perform cron.schedule(
    'wesal-purge-expired-statuses',
    '7 * * * *',
    'select public.wesal_purge_expired_statuses()'
  );
exception when others then
  raise notice 'could not schedule the status cleanup: %', sqlerrm;
end;
$do$;

-- ──────────────────────────────────────────────────────────────────────
-- 4) The rights for everybody who calls them.
-- ──────────────────────────────────────────────────────────────────────

grant execute on function public.wesal_purge_expired_statuses() to service_role;
revoke execute on function public.wesal_purge_expired_statuses() from anon, authenticated;

grant execute on function public.wesal_post_status(text, text, text, text, integer, jsonb) to anon, authenticated, service_role;

-- ──────────────────────────────────────────────────────────────────────
-- 5) The statuses that are already too old go now — the cron job does
--    not have to wait for its first run.
-- ──────────────────────────────────────────────────────────────────────

select public.wesal_purge_expired_statuses();
