-- Proposed security hardening for status reactions and social metadata.
-- Review-only: NOT applied to Supabase Production/Staging.
--
-- The public list RPC already enforces accepted friendship, mutual block
-- exclusion, and a viewer-specific wrapped key. These two SECURITY DEFINER
-- RPCs must apply the same audience rule, otherwise authenticated clients can
-- probe arbitrary status IDs or create events against non-friend statuses.

CREATE OR REPLACE FUNCTION public.wesal_status_event(
  p_phone_hash text,
  p_auth_token_hash text,
  p_status_id bigint,
  p_kind text
) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_me public.wesal_users%rowtype;
  v_owner text;
  v_liked boolean := false;
  v_views int;
  v_likes int;
begin
  select * into v_me
    from public.wesal_users
   where phone_hash = p_phone_hash and auth_token_hash = p_auth_token_hash;
  if not found then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;
  if p_status_id is null or p_kind is null or p_kind not in ('view', 'like') then
    return jsonb_build_object('ok', false, 'error', 'bad_kind');
  end if;

  select s.owner_hash into v_owner
    from public.wesal_statuses s
   where s.id = p_status_id and s.expires_at > now();
  if v_owner is null then
    return jsonb_build_object('ok', false, 'error', 'not_found');
  end if;

  -- Match wesal_list_statuses: self, or accepted friend with a wrapped
  -- viewer key, and never if either account has blocked the other.
  if v_owner <> p_phone_hash and (
       not exists (
         select 1 from public.wesal_status_keys k
          where k.status_id = p_status_id and k.viewer_hash = p_phone_hash
       )
       or not exists (
         select 1 from public.wesal_friend_requests r
          where r.status = 'accepted'
            and ((r.from_hash = p_phone_hash and r.to_hash = v_owner)
              or (r.to_hash = p_phone_hash and r.from_hash = v_owner))
       )
       or exists (
         select 1 from public.wesal_blocks b
          where (b.blocker_hash = p_phone_hash and b.blocked_hash = v_owner)
             or (b.blocker_hash = v_owner and b.blocked_hash = p_phone_hash)
       )
     ) then
    return jsonb_build_object('ok', false, 'error', 'not_found');
  end if;

  if p_kind = 'view' then
    if v_owner <> p_phone_hash then
      insert into public.wesal_status_events(status_id, actor_hash, kind)
      values (p_status_id, p_phone_hash, 'view') on conflict do nothing;
    end if;
  else
    if v_owner = p_phone_hash then
      select count(*) into v_views from public.wesal_status_events
       where status_id = p_status_id and kind = 'view';
      select count(*) into v_likes from public.wesal_status_events
       where status_id = p_status_id and kind = 'like';
      return jsonb_build_object('ok', false, 'error', 'own_status',
                                'views', v_views, 'likes', v_likes, 'mine', true);
    end if;
    if exists (select 1 from public.wesal_status_events
                where status_id = p_status_id and actor_hash = p_phone_hash and kind = 'like') then
      delete from public.wesal_status_events
       where status_id = p_status_id and actor_hash = p_phone_hash and kind = 'like';
      v_liked := false;
    else
      insert into public.wesal_status_events(status_id, actor_hash, kind)
      values (p_status_id, p_phone_hash, 'like') on conflict do nothing;
      v_liked := true;
    end if;
  end if;

  select count(*) into v_views from public.wesal_status_events
   where status_id = p_status_id and kind = 'view';
  select count(*) into v_likes from public.wesal_status_events
   where status_id = p_status_id and kind = 'like';
  return jsonb_build_object('ok', true, 'liked', v_liked, 'views', v_views,
                            'likes', v_likes, 'mine', v_owner = p_phone_hash);
end;
$function$;

CREATE OR REPLACE FUNCTION public.wesal_status_social(
  p_phone_hash text,
  p_auth_token_hash text,
  p_status_ids bigint[]
) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_me public.wesal_users%rowtype;
  v_items jsonb;
begin
  select * into v_me
    from public.wesal_users
   where phone_hash = p_phone_hash and auth_token_hash = p_auth_token_hash;
  if not found then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;
  if coalesce(cardinality(p_status_ids), 0) > 500 then
    return jsonb_build_object('ok', false, 'error', 'too_many_statuses');
  end if;

  select coalesce(jsonb_agg(to_jsonb(x)), '[]'::jsonb) into v_items
    from (
      select s.id as status_id,
             (s.owner_hash = p_phone_hash) as mine,
             (select count(*) from public.wesal_status_events e
               where e.status_id = s.id and e.kind = 'view') as views,
             (select count(*) from public.wesal_status_events e
               where e.status_id = s.id and e.kind = 'like') as likes,
             exists (select 1 from public.wesal_status_events e
                      where e.status_id = s.id and e.kind = 'like'
                        and e.actor_hash = p_phone_hash) as liked_by_me,
             case when s.owner_hash = p_phone_hash then coalesce((
               select jsonb_agg(jsonb_build_object('phone_hash', e.actor_hash,
                         'display_name', coalesce(u.display_name, ''), 'at', e.created_at)
                                order by e.created_at desc)
                 from public.wesal_status_events e
                 left join public.wesal_users u on u.phone_hash = e.actor_hash
                where e.status_id = s.id and e.kind = 'view'
             ), '[]'::jsonb) else '[]'::jsonb end as viewers,
             case when s.owner_hash = p_phone_hash then coalesce((
               select jsonb_agg(jsonb_build_object('phone_hash', e.actor_hash,
                         'display_name', coalesce(u.display_name, ''), 'at', e.created_at)
                                order by e.created_at desc)
                 from public.wesal_status_events e
                 left join public.wesal_users u on u.phone_hash = e.actor_hash
                where e.status_id = s.id and e.kind = 'like'
             ), '[]'::jsonb) else '[]'::jsonb end as likers
        from public.wesal_statuses s
       where s.id = any(coalesce(p_status_ids, array[]::bigint[]))
         and s.expires_at > now()
         and (
           s.owner_hash = p_phone_hash
           or (
             exists (select 1 from public.wesal_status_keys k
                      where k.status_id = s.id and k.viewer_hash = p_phone_hash)
             and exists (select 1 from public.wesal_friend_requests r
                          where r.status = 'accepted'
                            and ((r.from_hash = p_phone_hash and r.to_hash = s.owner_hash)
                              or (r.to_hash = p_phone_hash and r.from_hash = s.owner_hash)))
             and not exists (select 1 from public.wesal_blocks b
                              where (b.blocker_hash = p_phone_hash and b.blocked_hash = s.owner_hash)
                                 or (b.blocker_hash = s.owner_hash and b.blocked_hash = p_phone_hash))
           )
         )
    ) x;
  return jsonb_build_object('ok', true, 'items', v_items);
end;
$function$;

-- Preserve the RPC's existing callable roles/ACL; deployment review must
-- compare pg_proc ACLs before applying because this is SECURITY DEFINER code.
