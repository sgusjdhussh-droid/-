-- Bind each chunked attachment to the authenticated account that started it.
-- Chunks are uploaded before their chat message is committed, so ownership is
-- reserved first and then retained for retries. Readers must be room members.
CREATE TABLE IF NOT EXISTS public.wesal_file_upload_owners (
  room_hash text NOT NULL CHECK (room_hash ~ '^[a-f0-9]{64}$'),
  msg_id text NOT NULL CHECK (msg_id ~ '^[0-9a-fA-F-]{36}$'),
  owner_account_id text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (room_hash, msg_id)
);
ALTER TABLE public.wesal_file_upload_owners ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.wesal_file_upload_owners FROM PUBLIC, anon, authenticated;

-- Preserve already-sent files by deriving their owner from the persisted
-- message row. Unattached orphan chunks stay inaccessible rather than being
-- assigned to an arbitrary account.
INSERT INTO public.wesal_file_upload_owners(room_hash, msg_id, owner_account_id)
SELECT DISTINCT m.room_hash, m.client_msg_id, m.sender_device_id
FROM public.wesal_messages m
JOIN public.wesal_file_chunks c
  ON c.room_hash = m.room_hash AND c.msg_id = m.client_msg_id
WHERE m.client_msg_id ~ '^[0-9a-fA-F-]{36}$'
ON CONFLICT (room_hash, msg_id) DO NOTHING;

REVOKE ALL ON public.wesal_file_chunks FROM PUBLIC, anon, authenticated;

CREATE OR REPLACE FUNCTION public.wesal_file_chunks_rpc(
  p_action text,
  p_room_hash text,
  p_msg_id text,
  p_phone_hash text,
  p_auth_token_hash text,
  p_idx integer DEFAULT NULL,
  p_chunks jsonb DEFAULT NULL
) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
  v_account_id text;
  v_owner text;
  v_data text;
  v_rows jsonb;
BEGIN
  SELECT account_id INTO v_account_id FROM public.wesal_users
  WHERE phone_hash = p_phone_hash AND auth_token_hash = p_auth_token_hash;
  IF v_account_id IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'error', 'unauthorized');
  END IF;
  IF p_room_hash !~ '^[a-f0-9]{64}$' OR p_msg_id !~ '^[0-9a-fA-F-]{36}$' THEN
    RETURN jsonb_build_object('ok', false, 'error', 'invalid_reference');
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.wesal_members
                 WHERE room_hash = p_room_hash AND device_id = v_account_id) THEN
    RETURN jsonb_build_object('ok', false, 'error', 'not_member');
  END IF;

  IF p_action = 'reserve' THEN
    INSERT INTO public.wesal_file_upload_owners(room_hash, msg_id, owner_account_id)
    VALUES (p_room_hash, p_msg_id, v_account_id) ON CONFLICT DO NOTHING;
    SELECT owner_account_id INTO v_owner FROM public.wesal_file_upload_owners
    WHERE room_hash = p_room_hash AND msg_id = p_msg_id;
    IF v_owner IS DISTINCT FROM v_account_id THEN
      RETURN jsonb_build_object('ok', false, 'error', 'unauthorized');
    END IF;
    RETURN jsonb_build_object('ok', true);
  END IF;

  SELECT owner_account_id INTO v_owner FROM public.wesal_file_upload_owners
  WHERE room_hash = p_room_hash AND msg_id = p_msg_id;
  IF v_owner IS NULL THEN
    RETURN jsonb_build_object('ok', false, 'error', 'not_found');
  END IF;

  IF p_action IN ('write', 'delete') AND v_owner IS DISTINCT FROM v_account_id THEN
    RETURN jsonb_build_object('ok', false, 'error', 'unauthorized');
  END IF;

  IF p_action = 'write' THEN
    IF jsonb_typeof(p_chunks) <> 'array' OR jsonb_array_length(p_chunks) < 1
       OR jsonb_array_length(p_chunks) > 4 THEN
      RETURN jsonb_build_object('ok', false, 'error', 'invalid_chunks');
    END IF;
    IF EXISTS (SELECT 1 FROM jsonb_to_recordset(p_chunks) AS c(idx integer, data text)
               WHERE idx < 0 OR idx >= 10000 OR data IS NULL OR length(data) > 1500000) THEN
      RETURN jsonb_build_object('ok', false, 'error', 'invalid_chunks');
    END IF;
    INSERT INTO public.wesal_file_chunks(room_hash, msg_id, idx, data)
    SELECT p_room_hash, p_msg_id, c.idx, c.data
    FROM jsonb_to_recordset(p_chunks) AS c(idx integer, data text)
    ON CONFLICT (room_hash, msg_id, idx) DO UPDATE SET data = EXCLUDED.data;
    RETURN jsonb_build_object('ok', true);
  ELSIF p_action = 'list' THEN
    SELECT COALESCE(jsonb_agg(idx ORDER BY idx), '[]'::jsonb) INTO v_rows
    FROM public.wesal_file_chunks WHERE room_hash = p_room_hash AND msg_id = p_msg_id;
    RETURN jsonb_build_object('ok', true, 'idxs', v_rows);
  ELSIF p_action = 'read' THEN
    SELECT data INTO v_data FROM public.wesal_file_chunks
    WHERE room_hash = p_room_hash AND msg_id = p_msg_id AND idx = p_idx;
    IF NOT FOUND THEN RETURN jsonb_build_object('ok', true, 'found', false); END IF;
    RETURN jsonb_build_object('ok', true, 'found', true, 'data', v_data);
  ELSIF p_action = 'delete' THEN
    DELETE FROM public.wesal_file_chunks WHERE room_hash = p_room_hash AND msg_id = p_msg_id;
    DELETE FROM public.wesal_file_upload_owners WHERE room_hash = p_room_hash AND msg_id = p_msg_id;
    RETURN jsonb_build_object('ok', true);
  END IF;
  RETURN jsonb_build_object('ok', false, 'error', 'invalid_action');
END;
$function$;
REVOKE ALL ON FUNCTION public.wesal_file_chunks_rpc(text,text,text,text,text,integer,jsonb) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.wesal_file_chunks_rpc(text,text,text,text,text,integer,jsonb) TO anon, authenticated;
