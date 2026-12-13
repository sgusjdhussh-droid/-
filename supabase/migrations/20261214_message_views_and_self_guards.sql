-- 20261214 — who looked, and who may not like their own things
--
-- Two truths the app could not say before:
--
--  1. "شُوهدت" — the number of people who actually opened a message.
--     The chat knew "delivered" and "read" from the partner's
--     `last_read_msg_id`, but there was no way to say how many people
--     in a group opened a picture, and no way to say WHO opened it.
--     The views live in their own table so that the counter is a
--     real count of real people (one row per viewer per message) and
--     not a guess carried around by the client.
--
--  2. The self-guard.
--     A message could be reacted to by the person who sent it, and a
--     status could be liked by its owner. Both are nonsense: you are
--     not "reacting" to yourself, and you are not a fan of your own
--     photo. Now the server refuses it, so a hacked or old client
--     cannot do it either.
--
-- Everything here is additive. The old function names keep working
-- with the same arguments and the same answer shape, plus one new
-- error code (`own_message`, `self_reaction`, `own_status`).

-- ---------------------------------------------------------------------
-- 1. The views table.
-- ---------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.wesal_message_views (
  room_hash        text   NOT NULL,
  message_id       bigint NOT NULL,
  viewer_device_id text   NOT NULL,
  created_at       timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (message_id, viewer_device_id)
);

CREATE INDEX IF NOT EXISTS idx_wesal_message_views_room
  ON public.wesal_message_views (room_hash, message_id);

ALTER TABLE public.wesal_message_views ENABLE ROW LEVEL SECURITY;

-- No policies on purpose: the table is reached only through the
-- SECURITY DEFINER functions below, which check membership first.
-- (The same rule the other `wesal_*` tables follow.)

-- ---------------------------------------------------------------------
-- 2. Record one view. The sender of a message never "views" it.
-- ---------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.wesal_message_view(
  p_room_hash  text,
  p_device_id  text,
  p_message_id bigint
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_msg     public.wesal_messages%rowtype;
  v_views   int;
  v_viewers jsonb;
begin
  IF NOT EXISTS (
    SELECT 1 FROM public.wesal_members
    WHERE room_hash = p_room_hash AND device_id = p_device_id
  ) THEN
    RETURN jsonb_build_object('ok', false, 'error', 'not_member');
  END IF;

  SELECT * INTO v_msg
  FROM public.wesal_messages
  WHERE id = p_message_id AND room_hash = p_room_hash AND is_deleted = false;

  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'error', 'message_not_found');
  END IF;

  -- A view is somebody ELSE opening the message. Your own message is
  -- not a view of itself.
  IF v_msg.sender_device_id = p_device_id THEN
    RETURN jsonb_build_object('ok', false, 'error', 'own_message');
  END IF;

  INSERT INTO public.wesal_message_views (room_hash, message_id, viewer_device_id)
  VALUES (p_room_hash, p_message_id, p_device_id)
  ON CONFLICT (message_id, viewer_device_id) DO NOTHING;

  SELECT count(*) INTO v_views
  FROM public.wesal_message_views WHERE room_hash = p_room_hash AND message_id = p_message_id;

  SELECT COALESCE(jsonb_agg(t.viewer_device_id ORDER BY t.created_at), '[]'::jsonb)
  INTO v_viewers
  FROM public.wesal_message_views t WHERE t.room_hash = p_room_hash AND t.message_id = p_message_id;

  RETURN jsonb_build_object(
    'ok', true,
    'message_id', p_message_id,
    'views', v_views,
    'viewers', v_viewers
  );
END;
$function$;

-- ---------------------------------------------------------------------
-- 3. Record every incoming message in one page in one round trip.
-- ---------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.wesal_message_view_many(
  p_room_hash   text,
  p_device_id   text,
  p_message_ids bigint[]
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
  v_items jsonb;
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM public.wesal_members
    WHERE room_hash = p_room_hash AND device_id = p_device_id
  ) THEN
    RETURN jsonb_build_object('ok', false, 'error', 'not_member');
  END IF;

  INSERT INTO public.wesal_message_views (room_hash, message_id, viewer_device_id)
  SELECT p_room_hash, m.id, p_device_id
  FROM public.wesal_messages m
  WHERE m.room_hash = p_room_hash
    AND m.id = ANY(COALESCE(p_message_ids, ARRAY[]::bigint[]))
    AND m.is_deleted = false
    AND m.sender_device_id <> p_device_id
  ON CONFLICT (message_id, viewer_device_id) DO NOTHING;

  SELECT COALESCE(jsonb_agg(row_to_json(t) ORDER BY t.message_id), '[]'::jsonb)
  INTO v_items
  FROM (
    SELECT m.id AS message_id,
      (SELECT count(*) FROM public.wesal_message_views v
       WHERE v.room_hash = p_room_hash AND v.message_id = m.id) AS views
    FROM public.wesal_messages m
    WHERE m.room_hash = p_room_hash
      AND m.id = ANY(COALESCE(p_message_ids, ARRAY[]::bigint[]))
      AND m.is_deleted = false
  ) t;

  RETURN jsonb_build_object('ok', true, 'items', v_items);
END;
$function$;

-- ---------------------------------------------------------------------
-- 4. The counters of many messages at once (the chat screen asks for
--    the whole visible page in one round trip). IDs and view rows are
--    both constrained to the room, not trusted from the caller.
-- ---------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.wesal_message_views(
  p_room_hash    text,
  p_device_id    text,
  p_message_ids  bigint[]
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_items jsonb;
begin
  IF NOT EXISTS (
    SELECT 1 FROM public.wesal_members
    WHERE room_hash = p_room_hash AND device_id = p_device_id
  ) THEN
    RETURN jsonb_build_object('ok', false, 'error', 'not_member');
  END IF;

  SELECT COALESCE(jsonb_agg(row_to_json(t) ORDER BY t.message_id), '[]'::jsonb)
  INTO v_items
  FROM (
    SELECT
      v.message_id,
      (SELECT count(*) FROM public.wesal_message_views c WHERE c.room_hash = p_room_hash AND c.message_id = v.message_id) AS views,
      COALESCE(
        (SELECT jsonb_agg(c.viewer_device_id ORDER BY c.created_at)
         FROM public.wesal_message_views c WHERE c.room_hash = p_room_hash AND c.message_id = v.message_id),
        '[]'::jsonb
      ) AS viewers
    FROM (
      SELECT m.id AS message_id
      FROM public.wesal_messages m
      WHERE m.room_hash = p_room_hash
        AND m.id = ANY(COALESCE(p_message_ids, ARRAY[]::bigint[]))
        AND m.is_deleted = false
    ) v
  ) t;

  RETURN jsonb_build_object('ok', true, 'items', v_items);
END;
$function$;

-- ---------------------------------------------------------------------
-- 5. The self-guard on reactions.
--    You may take your reaction back, but you may not put one on.
-- ---------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.wesal_react_message(
  p_room_hash  text,
  p_device_id  text,
  p_message_id bigint,
  p_emoji      text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
  v_reactions JSONB;
  v_current TEXT;
  v_new_rev BIGINT;
  v_sender TEXT;
  v_is_removal boolean;
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM public.wesal_members
    WHERE room_hash = p_room_hash AND device_id = p_device_id
  ) THEN
    RETURN jsonb_build_object('ok', false, 'error', 'not_member');
  END IF;

  IF p_emoji IS NOT NULL AND char_length(p_emoji) > 16 THEN
    RETURN jsonb_build_object('ok', false, 'error', 'invalid_emoji');
  END IF;

  SELECT reactions, sender_device_id INTO v_reactions, v_sender
  FROM public.wesal_messages
  WHERE id = p_message_id AND room_hash = p_room_hash AND is_deleted = false
  FOR UPDATE;

  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'error', 'message_not_found');
  END IF;

  v_current := v_reactions ->> p_device_id;

  -- The two ways out of a reaction: an empty emoji, or the SAME emoji
  -- that is already there (that is a toggle-off). Anything else is a
  -- NEW reaction.
  --
  -- The NULL checks matter: `v_current = p_emoji` is NULL (not FALSE)
  -- when there is no reaction yet, and `NOT NULL` is NULL too, so a
  -- naive guard would silently let the first self-reaction through.
  v_is_removal := (p_emoji IS NULL OR p_emoji = '')
                OR (v_current IS NOT NULL AND v_current = p_emoji);

  -- Reacting to your own message is not a reaction. Taking an old one
  -- back is still allowed, so nobody is stuck with a reaction they
  -- cannot remove.
  IF v_sender = p_device_id AND NOT v_is_removal THEN
    RETURN jsonb_build_object('ok', false, 'error', 'self_reaction');
  END IF;

  IF v_is_removal THEN
    v_reactions := v_reactions - p_device_id;
  ELSE
    v_reactions := jsonb_set(COALESCE(v_reactions, '{}'::jsonb), ARRAY[p_device_id], to_jsonb(p_emoji), true);
  END IF;

  UPDATE public.wesal_messages
  SET reactions = v_reactions,
      rev = nextval('public.wesal_event_seq'),
      updated_at = now()
  WHERE id = p_message_id AND room_hash = p_room_hash
  RETURNING rev INTO v_new_rev;

  RETURN jsonb_build_object('ok', true, 'reactions', v_reactions, 'rev', v_new_rev);
END;
$function$;

-- ---------------------------------------------------------------------
-- 6. The self-guard on status likes: the owner cannot like their own
--    status, and any old row like that is cleaned away.
-- ---------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.wesal_status_event(
  p_phone_hash     text,
  p_auth_token_hash text,
  p_status_id      bigint,
  p_kind           text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_me public.wesal_users%rowtype;
  v_owner text;
  v_liked boolean := false;
  v_views int; v_likes int;
begin
  select * into v_me from public.wesal_users where phone_hash=p_phone_hash and auth_token_hash=p_auth_token_hash;
  if not found then return jsonb_build_object('ok',false,'error','unauthorized'); end if;
  if p_kind not in ('view','like') then return jsonb_build_object('ok',false,'error','bad_kind'); end if;
  select owner_hash into v_owner from public.wesal_statuses where id=p_status_id and expires_at > now();
  if v_owner is null then return jsonb_build_object('ok',false,'error','not_found'); end if;
  if p_kind='view' then
    if v_owner <> p_phone_hash then
      insert into public.wesal_status_events(status_id,actor_hash,kind) values (p_status_id,p_phone_hash,'view') on conflict do nothing;
    end if;
  else
    -- The owner of a status is not one of its fans.
    if v_owner = p_phone_hash then
      delete from public.wesal_status_events
      where status_id = p_status_id and actor_hash = p_phone_hash and kind = 'like';
      select count(*) into v_views from public.wesal_status_events where status_id=p_status_id and kind='view';
      select count(*) into v_likes from public.wesal_status_events where status_id=p_status_id and kind='like';
      return jsonb_build_object('ok',false,'error','own_status','views',v_views,'likes',v_likes,'mine',true);
    end if;
    if exists(select 1 from public.wesal_status_events where status_id=p_status_id and actor_hash=p_phone_hash and kind='like') then
      delete from public.wesal_status_events where status_id=p_status_id and actor_hash=p_phone_hash and kind='like';
      v_liked := false;
    else
      insert into public.wesal_status_events(status_id,actor_hash,kind) values (p_status_id,p_phone_hash,'like') on conflict do nothing;
      v_liked := true;
    end if;
  end if;
  select count(*) into v_views from public.wesal_status_events where status_id=p_status_id and kind='view';
  select count(*) into v_likes from public.wesal_status_events where status_id=p_status_id and kind='like';
  return jsonb_build_object('ok',true,'liked',v_liked,'views',v_views,'likes',v_likes,'mine', v_owner=p_phone_hash);
end
$function$;

-- ---------------------------------------------------------------------
-- 7. The old owner-like rows (from before the guard) are removed, so
--    the counts the app shows are honest from the first request.
-- ---------------------------------------------------------------------

DELETE FROM public.wesal_status_events e
USING public.wesal_statuses s
WHERE e.status_id = s.id AND e.kind = 'like' AND e.actor_hash = s.owner_hash;
