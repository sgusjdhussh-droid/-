-- Keep the compact account-owned image payload for existing clients while
-- recording its reproducible source URL for the avatar creator.
ALTER TABLE public.wesal_users ADD COLUMN IF NOT EXISTS avatar_url text;

DROP FUNCTION IF EXISTS public.wesal_set_avatar(text, text, text);
CREATE OR REPLACE FUNCTION public.wesal_set_avatar(
  p_phone_hash text,
  p_auth_token_hash text,
  p_avatar_b64 text,
  p_avatar_url text
) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_me public.wesal_users%rowtype; v_ver bigint;
BEGIN
  SELECT * INTO v_me FROM public.wesal_users
  WHERE phone_hash = p_phone_hash AND auth_token_hash = p_auth_token_hash;
  IF NOT FOUND THEN RETURN jsonb_build_object('ok', false, 'error', 'unauthorized'); END IF;
  IF p_avatar_b64 IS NOT NULL AND char_length(p_avatar_b64) > 130000 THEN
    RETURN jsonb_build_object('ok', false, 'error', 'avatar_too_big');
  END IF;
  IF p_avatar_url IS NOT NULL AND p_avatar_url !~ '^https://api\.dicebear\.com/11\.x/(lorelei|notionists|open-peeps|pixel-art|thumbs|shapes|glass|rings|identicon)/png\?seed=[a-f0-9-]{36}&size=256$' THEN
    RETURN jsonb_build_object('ok', false, 'error', 'invalid_avatar_url');
  END IF;
  UPDATE public.wesal_users
  SET avatar_b64 = nullif(p_avatar_b64, ''),
      avatar_url = nullif(p_avatar_url, ''),
      avatar_ver = avatar_ver + 1
  WHERE phone_hash = p_phone_hash
  RETURNING avatar_ver INTO v_ver;
  RETURN jsonb_build_object('ok', true, 'avatar_ver', v_ver, 'avatar_url', nullif(p_avatar_url, ''));
END;
$function$;
REVOKE ALL ON FUNCTION public.wesal_set_avatar(text, text, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.wesal_set_avatar(text, text, text, text) TO anon, authenticated;

-- Keep the old app RPC signature working during rollout; it simply leaves
-- the source URL empty while preserving the existing base64 avatar behavior.
CREATE OR REPLACE FUNCTION public.wesal_set_avatar(
  p_phone_hash text, p_auth_token_hash text, p_avatar_b64 text
) RETURNS jsonb
LANGUAGE sql SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
  SELECT public.wesal_set_avatar(p_phone_hash, p_auth_token_hash, p_avatar_b64, NULL::text);
$function$;
REVOKE ALL ON FUNCTION public.wesal_set_avatar(text, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.wesal_set_avatar(text, text, text) TO anon, authenticated;

CREATE OR REPLACE FUNCTION public.wesal_get_avatars(p_phone_hash text, p_auth_token_hash text, p_hashes text[])
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_me public.wesal_users%rowtype;
BEGIN
  SELECT * INTO v_me FROM public.wesal_users
  WHERE phone_hash = p_phone_hash AND auth_token_hash = p_auth_token_hash;
  IF NOT FOUND THEN RETURN jsonb_build_object('ok', false, 'error', 'unauthorized'); END IF;
  RETURN jsonb_build_object('ok', true, 'avatars', COALESCE((
    SELECT jsonb_agg(jsonb_build_object(
      'phone_hash', u.phone_hash, 'avatar_ver', u.avatar_ver,
      'avatar_b64', u.avatar_b64, 'avatar_url', u.avatar_url
    )) FROM public.wesal_users u
    WHERE u.phone_hash = ANY(p_hashes) AND u.avatar_b64 IS NOT NULL
  ), '[]'::jsonb));
END;
$function$;
REVOKE ALL ON FUNCTION public.wesal_get_avatars(text, text, text[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.wesal_get_avatars(text, text, text[]) TO anon, authenticated;
