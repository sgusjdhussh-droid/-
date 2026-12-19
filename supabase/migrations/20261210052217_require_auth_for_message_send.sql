-- Revoke the unauthenticated RPC that trusted a caller-supplied device ID.
-- The authenticated overload validates the account token and binds it to the
-- account ID before delegating to the existing message validation logic.
CREATE OR REPLACE FUNCTION public.wesal_send_message(
  p_room_hash text,
  p_device_id text,
  p_client_msg_id text,
  p_msg_type text,
  p_payload_enc text,
  p_presence boolean,
  p_phone_hash text,
  p_auth_token_hash text
) RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
  v_account_id text;
BEGIN
  SELECT u.account_id INTO v_account_id
  FROM public.wesal_users u
  WHERE u.phone_hash = p_phone_hash
    AND u.auth_token_hash = p_auth_token_hash;

  IF NOT FOUND OR v_account_id IS DISTINCT FROM p_device_id THEN
    RETURN jsonb_build_object('ok', false, 'error', 'unauthorized');
  END IF;

  RETURN public.wesal_send_message(
    p_room_hash, p_device_id, p_client_msg_id,
    p_msg_type, p_payload_enc, p_presence
  );
END;
$function$;

REVOKE ALL ON FUNCTION public.wesal_send_message(text, text, text, text, text, boolean)
  FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.wesal_send_message(text, text, text, text, text, boolean, text, text)
  FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.wesal_send_message(text, text, text, text, text, boolean, text, text)
  TO anon, authenticated;
