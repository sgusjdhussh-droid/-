-- 20261213 — the truth about presence and about blocking
--
-- Two things the app could not say before:
--
--  1. "آخر ظهور" (last seen)
--     The presence of the other side came from ONE row: the member row
--     of that person INSIDE that conversation. That row only exists
--     after the first message the person ever sends in that room. So a
--     brand-new conversation had NO presence at all and the app kept
--     saying "لسه بيتصل بالخادم…" (still connecting to the server) —
--     forever, because no amount of waiting creates the row.
--
--     The account row (`wesal_users.last_seen_at`) always knows when
--     the person was last seen, so it is the fallback — and the newer
--     of the two wins, so a person who is active in another chat is
--     shown as active here too.
--
--  2. Who blocked whom
--     `wesal_send_message` answered a single, flat "blocked". The user
--     could not tell whether THEY blocked the other side (and simply
--     forgot) or the other side blocked THEM — two completely
--     different situations that need two completely different answers.
--     The server now says which side did it: `blocked_by_me` and
--     `blocked_by_them`.
--
-- Everything here is additive: the old error code and the old field
-- names keep working, so an older app in the wild is not broken.

-- ---------------------------------------------------------------------
-- 1. The presence of the other side, and the direction of a block.
-- ---------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.wesal_send_message(
  p_room_hash text,
  p_device_id text,
  p_client_msg_id text,
  p_msg_type text,
  p_payload_enc text,
  p_presence boolean DEFAULT true
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_msg public.wesal_messages%rowtype;
  v_dm public.wesal_dms%rowtype;
  v_partner public.wesal_users%rowtype;
  v_partner_role smallint;
  v_group public.wesal_groups%rowtype;
  v_my_hash text;
begin
  if not exists (select 1 from public.wesal_members where room_hash = p_room_hash and device_id = p_device_id) then
    return jsonb_build_object('ok', false, 'error', 'not_member');
  end if;

  if p_msg_type not in ('text', 'image', 'voice', 'sticker', 'file', 'location', 'call_ping', 'call_signal', 'music') then
    return jsonb_build_object('ok', false, 'error', 'invalid_type');
  end if;

  if p_payload_enc is null or char_length(p_payload_enc) = 0 or char_length(p_payload_enc) > 700000 then
    return jsonb_build_object('ok', false, 'error', 'payload_too_large');
  end if;

  -- Who am I? (by phone hash, so the two sides of a DM can be told
  -- apart). The account id is the device id of the account.
  select u.phone_hash into v_my_hash
  from public.wesal_users u
  where u.account_id = p_device_id;

  select * into v_group from public.wesal_groups where room_hash = p_room_hash;
  if found and exists (select 1 from public.wesal_members where room_hash = p_room_hash and device_id = p_device_id and muted_until is not null and muted_until > now()) then
    return jsonb_build_object('ok', false, 'error', 'muted');
  end if;

  if found and coalesce(v_group.admins_only, false) then
    if not (v_group.creator_hash = v_my_hash or exists (select 1 from public.wesal_members where room_hash = p_room_hash and device_id = p_device_id and coalesce(is_admin, false))) then
      return jsonb_build_object('ok', false, 'error', 'admins_only');
    end if;
  end if;

  select * into v_dm from public.wesal_dms where room_hash = p_room_hash;
  if found then
    -- The DIRECTION of the block.
    --
    -- "blocked" on its own told the user nothing: they could not tell
    -- a block THEY set from a block they ran INTO. The two need two
    -- different answers, so the server now names the side.
    if v_my_hash is not null and v_my_hash = v_dm.user_a_hash then
      if exists (select 1 from public.wesal_blocks where blocker_hash = v_dm.user_a_hash and blocked_hash = v_dm.user_b_hash) then
        return jsonb_build_object('ok', false, 'error', 'blocked_by_me');
      end if;
      if exists (select 1 from public.wesal_blocks where blocker_hash = v_dm.user_b_hash and blocked_hash = v_dm.user_a_hash) then
        return jsonb_build_object('ok', false, 'error', 'blocked_by_them');
      end if;
    elsif v_my_hash is not null and v_my_hash = v_dm.user_b_hash then
      if exists (select 1 from public.wesal_blocks where blocker_hash = v_dm.user_b_hash and blocked_hash = v_dm.user_a_hash) then
        return jsonb_build_object('ok', false, 'error', 'blocked_by_me');
      end if;
      if exists (select 1 from public.wesal_blocks where blocker_hash = v_dm.user_a_hash and blocked_hash = v_dm.user_b_hash) then
        return jsonb_build_object('ok', false, 'error', 'blocked_by_them');
      end if;
    else
      -- The account of the sender is not in the DM (a very old row):
      -- keep the old, flat answer.
      if exists (select 1 from public.wesal_blocks where (blocker_hash = v_dm.user_a_hash and blocked_hash = v_dm.user_b_hash) or (blocker_hash = v_dm.user_b_hash and blocked_hash = v_dm.user_a_hash)) then
        return jsonb_build_object('ok', false, 'error', 'blocked');
      end if;
    end if;

    select u.* into v_partner from public.wesal_users u
    where u.phone_hash in (v_dm.user_a_hash, v_dm.user_b_hash) and u.account_id <> p_device_id limit 1;
    if found then
      v_partner_role := case when v_partner.phone_hash = v_dm.user_a_hash then 1 else 2 end;
      insert into public.wesal_members (room_hash, device_id, display_name_enc, role)
      values (p_room_hash, v_partner.account_id, '', v_partner_role)
      on conflict (room_hash, device_id) do nothing;
    end if;
  end if;

  insert into public.wesal_messages (room_hash, client_msg_id, sender_device_id, msg_type, payload_enc)
  values (p_room_hash, p_client_msg_id, p_device_id, p_msg_type, p_payload_enc)
  on conflict (room_hash, sender_device_id, client_msg_id) do nothing;

  select * into v_msg from public.wesal_messages
  where room_hash = p_room_hash and sender_device_id = p_device_id and client_msg_id = p_client_msg_id;

  if p_msg_type not in ('call_ping', 'call_signal') then
    if coalesce(p_presence, true) then
      update public.wesal_members
      set last_seen_at = now(), typing_until = null, last_read_msg_id = greatest(last_read_msg_id, v_msg.id)
      where room_hash = p_room_hash and device_id = p_device_id;
      update public.wesal_users set last_seen_at = now() where account_id = p_device_id;
    end if;
    update public.wesal_rooms set updated_at = now() where room_hash = p_room_hash;
  end if;

  return jsonb_build_object('ok', true, 'message', jsonb_build_object('id', v_msg.id, 'rev', v_msg.rev, 'client_msg_id', v_msg.client_msg_id, 'sender_device_id', v_msg.sender_device_id, 'msg_type', v_msg.msg_type, 'payload_enc', v_msg.payload_enc, 'reactions', v_msg.reactions, 'is_deleted', v_msg.is_deleted, 'created_at', v_msg.created_at), 'server_now', now());
end;
$function$;

-- ---------------------------------------------------------------------
-- 2. The presence of the other side.
-- ---------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.wesal_sync(
  p_room_hash text,
  p_device_id text,
  p_after_rev bigint DEFAULT 0,
  p_mark_read_id bigint DEFAULT NULL::bigint,
  p_is_typing boolean DEFAULT NULL::boolean,
  p_display_name_enc text DEFAULT NULL::text,
  p_passive boolean DEFAULT false,
  p_limit integer DEFAULT 150,
  p_is_recording boolean DEFAULT NULL::boolean
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_room public.wesal_rooms%rowtype;
  v_partner jsonb;
  v_messages jsonb;
  v_max_rev bigint;
  v_member_count int;
  v_safe_limit int;
  v_read_before bigint := 0;
  v_read_after bigint := 0;
  v_my_hash text;
  notify_row record;
begin
  if not exists (
    select 1 from public.wesal_members
    where room_hash = p_room_hash and device_id = p_device_id
  ) then
    return jsonb_build_object('ok', false, 'error', 'not_member');
  end if;

  select * into v_room
  from public.wesal_rooms
  where room_hash = p_room_hash;

  select u.phone_hash into v_my_hash
  from public.wesal_users u
  where u.account_id = p_device_id;

  if not p_passive then
    select last_read_msg_id into v_read_before
    from public.wesal_members
    where room_hash = p_room_hash and device_id = p_device_id;

    update public.wesal_members
    set last_seen_at = now(),
        typing_until = case
          when p_is_typing is true then now() + interval '5 seconds'
          when p_is_typing is false then null
          else typing_until
        end,
        recording_until = case
          when p_is_recording is true then now() + interval '5 seconds'
          when p_is_recording is false then null
          else recording_until
        end,
        last_read_msg_id = case
          when p_mark_read_id is not null then greatest(last_read_msg_id, p_mark_read_id)
          else last_read_msg_id
        end,
        display_name_enc = case
          when p_display_name_enc is not null and char_length(p_display_name_enc) between 1 and 1024
            then p_display_name_enc
          else display_name_enc
        end
    where room_hash = p_room_hash and device_id = p_device_id;

    select last_read_msg_id into v_read_after
    from public.wesal_members
    where room_hash = p_room_hash and device_id = p_device_id;

    if v_read_after > v_read_before then
      for notify_row in
        select s.token
        from public.wesal_members mem
        join public.wesal_account_signals s on s.account_id = mem.device_id
        where mem.room_hash = p_room_hash
          and mem.device_id <> p_device_id
      loop
        perform realtime.send(
          payload => jsonb_build_object('room', p_room_hash, 'read', v_read_after),
          event => 'read',
          topic => 'nt:' || notify_row.token,
          private => false
        );
      end loop;
    end if;
  end if;

  select count(*) into v_member_count
  from public.wesal_members
  where room_hash = p_room_hash;

  -- The presence of the other side.
  --
  -- The member row of the partner only exists AFTER the first message
  -- that person sends in this room. Without the fallback below, a
  -- brand-new conversation had no presence at all and the app kept
  -- saying "still connecting to the server" — no amount of waiting
  -- creates the missing row.
  --
  -- The account row always knows when the person was last seen, so it
  -- is the fallback, and the NEWER of the two wins: a person who is
  -- active in another conversation is active here as well.
  select jsonb_build_object(
    'device_id', coalesce(m.device_id, pu.account_id),
    'display_name_enc', coalesce(m.display_name_enc, ''),
    'last_seen_at', case
      when coalesce(pu.hide_last_seen, false) then null
      else greatest(coalesce(m.last_seen_at, pu.last_seen_at), pu.last_seen_at)
    end,
    -- The app must be able to tell "the other side hid their last
    -- seen" from "there is no last seen yet". Without the flag it
    -- showed the same thing for both — and sometimes showed a made-up
    -- "just now".
    'last_seen_hidden', coalesce(pu.hide_last_seen, false),
    'has_last_seen', (pu.last_seen_at is not null),
    'is_online', (not coalesce(pu.hide_last_seen, false))
      and (greatest(coalesce(m.last_seen_at, pu.last_seen_at), pu.last_seen_at) > now() - interval '25 seconds'),
    'is_typing', (m.typing_until is not null and m.typing_until > now()),
    'is_recording', (m.recording_until is not null and m.recording_until > now()),
    'last_read_msg_id', coalesce(m.last_read_msg_id, 0)
  )
  into v_partner
  from public.wesal_members m
  left join public.wesal_users pu on pu.account_id = m.device_id
  where m.room_hash = p_room_hash and m.device_id <> p_device_id
  limit 1;

  -- The fallback for a one-to-one room whose partner has not written
  -- in it yet: the ACCOUNT row knows the truth about the person.
  if v_partner is null then
    select jsonb_build_object(
      'device_id', pu.account_id,
      'display_name_enc', '',
      'last_seen_at', case
        when coalesce(pu.hide_last_seen, false) then null
        else pu.last_seen_at
      end,
      'last_seen_hidden', coalesce(pu.hide_last_seen, false),
      'has_last_seen', (pu.last_seen_at is not null),
      'is_online', (not coalesce(pu.hide_last_seen, false))
        and (pu.last_seen_at > now() - interval '25 seconds'),
      'is_typing', false,
      'is_recording', false,
      'last_read_msg_id', 0
    )
    into v_partner
    from public.wesal_dms d
    join public.wesal_users pu
      on pu.phone_hash = case
        when d.user_a_hash = v_my_hash then d.user_b_hash
        else d.user_a_hash
      end
    where d.room_hash = p_room_hash
    limit 1;
  end if;

  v_safe_limit := least(greatest(coalesce(p_limit, 150), 1), 250);

  if coalesce(p_after_rev, 0) = 0 then
    with latest as (
      select id, rev, client_msg_id, sender_device_id, msg_type, payload_enc, reactions, is_deleted, created_at
      from public.wesal_messages
      where room_hash = p_room_hash
      order by id desc
      limit v_safe_limit
    )
    select
      coalesce(jsonb_agg(
        jsonb_build_object(
          'id', id,
          'rev', rev,
          'client_msg_id', client_msg_id,
          'sender_device_id', sender_device_id,
          'msg_type', msg_type,
          'payload_enc', payload_enc,
          'reactions', reactions,
          'is_deleted', is_deleted,
          'created_at', created_at
        ) order by id asc
      ), '[]'::jsonb),
      coalesce(max(rev), 0)
    into v_messages, v_max_rev
    from latest;
  else
    with delta as (
      select id, rev, client_msg_id, sender_device_id, msg_type, payload_enc, reactions, is_deleted, created_at
      from public.wesal_messages
      where room_hash = p_room_hash and rev > p_after_rev
      order by rev asc
      limit v_safe_limit
    )
    select
      coalesce(jsonb_agg(
        jsonb_build_object(
          'id', id,
          'rev', rev,
          'client_msg_id', client_msg_id,
          'sender_device_id', sender_device_id,
          'msg_type', msg_type,
          'payload_enc', payload_enc,
          'reactions', reactions,
          'is_deleted', is_deleted,
          'created_at', created_at
        ) order by id asc
      ), '[]'::jsonb),
      coalesce(max(rev), p_after_rev)
    into v_messages, v_max_rev
    from delta;
  end if;

  return jsonb_build_object(
    'ok', true,
    'member_count', v_member_count,
    'cleared_before_id', v_room.cleared_before_id,
    'partner', v_partner,
    'messages', v_messages,
    'max_rev', v_max_rev,
    'server_now', now()
  );
end;
$function$;


-- ---------------------------------------------------------------------
-- 3. The list of conversations.
-- ---------------------------------------------------------------------
--
-- The list has to say the same thing as the chat: whether the last
-- seen is hidden, and whether there is one at all. Without the two
-- extra fields the app could only guess, and it guessed wrong.

CREATE OR REPLACE FUNCTION public.wesal_list_my_dms(p_phone_hash text, p_auth_token_hash text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare v_me public.wesal_users%rowtype; v_dms jsonb;
begin
  select * into v_me from public.wesal_users where phone_hash = p_phone_hash and auth_token_hash = p_auth_token_hash;
  if not found then return jsonb_build_object('ok', false, 'error', 'unauthorized'); end if;
  update public.wesal_users set last_seen_at = now() where phone_hash = p_phone_hash;
  select coalesce(jsonb_agg(row_obj order by sort_ts desc), '[]'::jsonb) into v_dms
  from (
    select coalesce(lm.created_at, d.created_at) as sort_ts,
      jsonb_build_object(
        'room_hash', d.room_hash,
        'partner_phone_hash', p.phone_hash,
        'partner_phone_display', p.phone_display,
        'partner_name', p.display_name,
        'partner_about', p.about,
        'partner_pub_spki', p.identity_pub_spki,
        'partner_avatar_ver', p.avatar_ver,
        'partner_is_online', (not coalesce(p.hide_last_seen, false)) and (greatest(p.last_seen_at, coalesce(pm.last_seen_at, p.last_seen_at)) > now() - interval '25 seconds'),
        'partner_last_seen', case when coalesce(p.hide_last_seen, false) then null else greatest(p.last_seen_at, coalesce(pm.last_seen_at, p.last_seen_at)) end,
        'partner_last_seen_hidden', coalesce(p.hide_last_seen, false),
        'partner_has_last_seen', (p.last_seen_at is not null),
        'i_blocked', exists(select 1 from public.wesal_blocks b where b.blocker_hash = p_phone_hash and b.blocked_hash = p.phone_hash),
        'blocked_me', exists(select 1 from public.wesal_blocks b where b.blocker_hash = p.phone_hash and b.blocked_hash = p.phone_hash),
        'my_last_read_id', mym.last_read_msg_id,
        'unread_count', (select count(*)::int from public.wesal_messages m where m.room_hash = d.room_hash and m.id > greatest(mym.last_read_msg_id, r.cleared_before_id) and m.sender_device_id <> v_me.account_id and m.is_deleted = false and m.msg_type not in ('call_ping', 'call_signal')),
        'latest_message', case when lm.id is null then null else jsonb_build_object('id', lm.id, 'msg_type', lm.msg_type, 'payload_enc', case when lm.is_deleted then null else lm.payload_enc end, 'is_deleted', lm.is_deleted, 'sender_device_id', lm.sender_device_id, 'created_at', lm.created_at) end
      ) as row_obj
    from public.wesal_dms d
    join public.wesal_rooms r on r.room_hash = d.room_hash
    join public.wesal_members mym on mym.room_hash = d.room_hash and mym.device_id = v_me.account_id
    join public.wesal_users p on p.phone_hash = case when d.user_a_hash = p_phone_hash then d.user_b_hash else d.user_a_hash end
    left join public.wesal_members pm on pm.room_hash = d.room_hash and pm.device_id = p.account_id
    left join lateral (select m.* from public.wesal_messages m where m.room_hash = d.room_hash and m.id > r.cleared_before_id and m.msg_type not in ('call_ping', 'call_signal') order by m.id desc limit 1) lm on true
    where d.user_a_hash = p_phone_hash or d.user_b_hash = p_phone_hash
  ) sub;
  return jsonb_build_object('ok', true, 'dms', v_dms, 'server_now', now());
end;
$function$;

CREATE OR REPLACE FUNCTION public.wesal_list_my_dms_light(p_phone_hash text, p_auth_token_hash text, p_known jsonb DEFAULT '{}'::jsonb, p_full boolean DEFAULT false)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
declare
  v_me public.wesal_users%rowtype;
  v_dms jsonb;
begin
  select * into v_me from public.wesal_users where phone_hash = p_phone_hash and auth_token_hash = p_auth_token_hash;
  if not found then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;

  update public.wesal_users set last_seen_at = now() where phone_hash = p_phone_hash;

  select coalesce(jsonb_agg(row_obj order by sort_ts desc), '[]'::jsonb)
  into v_dms
  from (
    select
      coalesce(lm.created_at, d.created_at) as sort_ts,
      lm.id as latest_id,
      (
        select count(*)::int
        from public.wesal_messages m
        where m.room_hash = d.room_hash
          and m.id > greatest(mym.last_read_msg_id, r.cleared_before_id)
          and m.sender_device_id <> v_me.account_id
          and m.is_deleted = false
          and m.msg_type not in ('call_ping', 'call_signal')
      ) as unread,
      jsonb_build_object(
        'room_hash', d.room_hash,
        'partner_phone_hash', p.phone_hash,
        'partner_phone_display', p.phone_display,
        'partner_name', p.display_name,
        'partner_about', p.about,
        'partner_pub_spki', p.identity_pub_spki,
        'partner_avatar_ver', p.avatar_ver,
        'partner_is_online', (not coalesce(p.hide_last_seen, false)) and (greatest(p.last_seen_at, coalesce(pm.last_seen_at, p.last_seen_at)) > now() - interval '25 seconds'),
        'partner_last_seen', case when coalesce(p.hide_last_seen, false) then null else greatest(p.last_seen_at, coalesce(pm.last_seen_at, p.last_seen_at)) end,
        'partner_last_seen_hidden', coalesce(p.hide_last_seen, false),
        'partner_has_last_seen', (p.last_seen_at is not null),
        'i_blocked', exists(select 1 from public.wesal_blocks b where b.blocker_hash = p_phone_hash and b.blocked_hash = p.phone_hash),
        'blocked_me', exists(select 1 from public.wesal_blocks b where b.blocker_hash = p.phone_hash and b.blocked_hash = p.phone_hash),
        'my_last_read_id', mym.last_read_msg_id,
        'unread_count', (
          select count(*)::int
          from public.wesal_messages m
          where m.room_hash = d.room_hash
            and m.id > greatest(mym.last_read_msg_id, r.cleared_before_id)
            and m.sender_device_id <> v_me.account_id
            and m.is_deleted = false
            and m.msg_type not in ('call_ping', 'call_signal')
        ),
        'latest_message', case when lm.id is null then null else jsonb_build_object(
          'id', lm.id, 'msg_type', lm.msg_type,
          'payload_enc', case
            when lm.is_deleted then null
            when p_full then lm.payload_enc
            when (
              select count(*)::int
              from public.wesal_messages m2
              where m2.room_hash = d.room_hash
                and m2.id > greatest(mym.last_read_msg_id, r.cleared_before_id)
                and m2.sender_device_id <> v_me.account_id
                and m2.is_deleted = false
                and m2.msg_type not in ('call_ping', 'call_signal')
            ) > 0 then lm.payload_enc
            else null
          end,
          'is_deleted', lm.is_deleted,
          'sender_device_id', lm.sender_device_id,
          'created_at', lm.created_at
        ) end
      ) as row_obj
    from public.wesal_dms d
    join public.wesal_rooms r on r.room_hash = d.room_hash
    join public.wesal_members mym on mym.room_hash = d.room_hash and mym.device_id = v_me.account_id
    join public.wesal_users p on p.phone_hash = case when d.user_a_hash = p_phone_hash then d.user_b_hash else d.user_a_hash end
    left join public.wesal_members pm on pm.room_hash = d.room_hash and pm.device_id = p.account_id
    left join lateral (
      select m.* from public.wesal_messages m
      where m.room_hash = d.room_hash and m.id > r.cleared_before_id and m.msg_type not in ('call_ping', 'call_signal')
      order by m.id desc limit 1
    ) lm on true
    where d.user_a_hash = p_phone_hash or d.user_b_hash = p_phone_hash
  ) sub
  where p_full
     or coalesce(sub.unread, 0) > 0
     or coalesce(sub.latest_id, 0) > coalesce((p_known ->> (sub.row_obj ->> 'room_hash'))::bigint, 0)
     or (sub.latest_id is null and not (p_known ? (sub.row_obj ->> 'room_hash')));

  return jsonb_build_object('ok', true, 'dms', v_dms, 'server_now', now());
end;
$function$;


-- ---------------------------------------------------------------------
-- 4. Looking a number up, and opening a chat with it.
-- ---------------------------------------------------------------------
--
-- The same two things as above:
--
--  * opening a chat with somebody who blocked me says WHO blocked
--    ("blocked_by_them"), not a flat "blocked";
--
--  * the lookup answers the truth about the last seen: the hidden
--    flag and whether there is one at all.

CREATE OR REPLACE FUNCTION public.wesal_open_dm_by_phone(
  p_phone_hash text,
  p_auth_token_hash text,
  p_target_phone_hash text,
  p_my_name_enc text,
  p_target_name_enc text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
  v_me public.wesal_users%ROWTYPE;
  v_target public.wesal_users%ROWTYPE;
  v_a TEXT;
  v_b TEXT;
  v_dm_hash TEXT;
  v_i_blocked BOOLEAN;
  v_blocked_me BOOLEAN;
  v_is_friend BOOLEAN;
  v_role_me SMALLINT;
  v_role_target SMALLINT;
BEGIN
  SELECT * INTO v_me FROM public.wesal_users WHERE phone_hash = p_phone_hash AND auth_token_hash = p_auth_token_hash;
  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'error', 'unauthorized');
  END IF;

  IF p_target_phone_hash = p_phone_hash THEN
    RETURN jsonb_build_object('ok', false, 'error', 'self_phone');
  END IF;

  SELECT * INTO v_target FROM public.wesal_users WHERE phone_hash = p_target_phone_hash;
  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'error', 'user_not_found');
  END IF;

  SELECT EXISTS(SELECT 1 FROM public.wesal_blocks WHERE blocker_hash = p_phone_hash AND blocked_hash = p_target_phone_hash) INTO v_i_blocked;
  SELECT EXISTS(SELECT 1 FROM public.wesal_blocks WHERE blocker_hash = p_target_phone_hash AND blocked_hash = p_phone_hash) INTO v_blocked_me;
  IF v_blocked_me THEN
    RETURN jsonb_build_object('ok', false, 'error', 'blocked_by_them');
  END IF;

  v_a := LEAST(p_phone_hash, p_target_phone_hash);
  v_b := GREATEST(p_phone_hash, p_target_phone_hash);
  v_dm_hash := encode(sha256(convert_to('wesal:v3:dm:' || v_a || ':' || v_b, 'UTF8')), 'hex');

  SELECT EXISTS(SELECT 1 FROM public.wesal_friend_requests
    WHERE status = 'accepted'
      AND ((from_hash = p_phone_hash AND to_hash = p_target_phone_hash)
        OR (from_hash = p_target_phone_hash AND to_hash = p_phone_hash))) INTO v_is_friend;

  IF v_target.is_private AND NOT v_is_friend THEN
    IF NOT EXISTS(SELECT 1 FROM public.wesal_dms WHERE room_hash = v_dm_hash) THEN
      RETURN jsonb_build_object('ok', false, 'error', 'private_account');
    END IF;
  END IF;

  IF p_phone_hash = v_a THEN
    v_role_me := 1; v_role_target := 2;
  ELSE
    v_role_me := 2; v_role_target := 1;
  END IF;

  INSERT INTO public.wesal_rooms (room_hash) VALUES (v_dm_hash) ON CONFLICT (room_hash) DO NOTHING;
  INSERT INTO public.wesal_dms (room_hash, user_a_hash, user_b_hash, created_by_hash)
    VALUES (v_dm_hash, v_a, v_b, p_phone_hash) ON CONFLICT (room_hash) DO NOTHING;
  INSERT INTO public.wesal_members (room_hash, device_id, display_name_enc, role)
    VALUES (v_dm_hash, v_me.account_id, p_my_name_enc, v_role_me),
           (v_dm_hash, v_target.account_id, p_target_name_enc, v_role_target)
    ON CONFLICT (room_hash, device_id) DO UPDATE SET display_name_enc = EXCLUDED.display_name_enc;

  UPDATE public.wesal_users SET last_seen_at = now() WHERE phone_hash = p_phone_hash;

  RETURN jsonb_build_object(
    'ok', true,
    'room_hash', v_dm_hash,
    'partner', jsonb_build_object(
      'phone_hash', v_target.phone_hash,
      'phone_display', v_target.phone_display,
      'display_name', v_target.display_name,
      'about', v_target.about,
      'identity_pub_spki', v_target.identity_pub_spki,
      'is_online', (NOT COALESCE(v_target.hide_last_seen, false) AND v_target.last_seen_at > now() - interval '25 seconds'),
      'last_seen_at', CASE WHEN COALESCE(v_target.hide_last_seen, false) THEN NULL ELSE v_target.last_seen_at END,
      'last_seen_hidden', COALESCE(v_target.hide_last_seen, false),
      'has_last_seen', (v_target.last_seen_at IS NOT NULL),
      'i_blocked', v_i_blocked,
      'blocked_me', v_blocked_me,
      'is_private', v_target.is_private,
      'is_friend', v_is_friend
    )
  );
END;
$function$;

CREATE OR REPLACE FUNCTION public.wesal_lookup_phone(p_phone_hash text, p_auth_token_hash text, p_target_phone_hash text)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
  v_me public.wesal_users%ROWTYPE;
  v_target public.wesal_users%ROWTYPE;
  v_a TEXT;
  v_b TEXT;
  v_dm_hash TEXT;
  v_i_blocked BOOLEAN;
  v_blocked_me BOOLEAN;
  v_is_friend BOOLEAN;
BEGIN
  SELECT * INTO v_me FROM public.wesal_users WHERE phone_hash = p_phone_hash AND auth_token_hash = p_auth_token_hash;
  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'error', 'unauthorized');
  END IF;

  IF p_target_phone_hash = p_phone_hash THEN
    RETURN jsonb_build_object('ok', false, 'error', 'self_phone');
  END IF;

  SELECT * INTO v_target FROM public.wesal_users WHERE phone_hash = p_target_phone_hash;
  IF NOT FOUND THEN
    RETURN jsonb_build_object('ok', false, 'error', 'user_not_found');
  END IF;

  v_a := LEAST(p_phone_hash, p_target_phone_hash);
  v_b := GREATEST(p_phone_hash, p_target_phone_hash);
  v_dm_hash := encode(sha256(convert_to('wesal:v3:dm:' || v_a || ':' || v_b, 'UTF8')), 'hex');

  v_is_friend := EXISTS(SELECT 1 FROM public.wesal_dms WHERE user_a_hash = v_a AND user_b_hash = v_b)
    OR EXISTS(SELECT 1 FROM public.wesal_friend_requests r WHERE r.status = 'accepted' AND ((r.from_hash = p_phone_hash AND r.to_hash = p_target_phone_hash) OR (r.from_hash = p_target_phone_hash AND r.to_hash = p_phone_hash)));

  IF COALESCE(v_target.hidden_mode, false) AND NOT v_is_friend THEN
    RETURN jsonb_build_object('ok', false, 'error', 'user_not_found');
  END IF;

  SELECT EXISTS(SELECT 1 FROM public.wesal_blocks WHERE blocker_hash = p_phone_hash AND blocked_hash = p_target_phone_hash) INTO v_i_blocked;
  SELECT EXISTS(SELECT 1 FROM public.wesal_blocks WHERE blocker_hash = p_target_phone_hash AND blocked_hash = p_phone_hash) INTO v_blocked_me;

  RETURN jsonb_build_object(
    'ok', true,
    'room_hash', v_dm_hash,
    'user', jsonb_build_object(
      'phone_hash', v_target.phone_hash,
      'phone_display', v_target.phone_display,
      'display_name', v_target.display_name,
      'about', v_target.about,
      'identity_pub_spki', v_target.identity_pub_spki,
      'is_online', (NOT COALESCE(v_target.hide_last_seen, false) AND v_target.last_seen_at > now() - interval '25 seconds'),
      'last_seen_at', CASE WHEN COALESCE(v_target.hide_last_seen, false) THEN NULL ELSE v_target.last_seen_at END,
      'last_seen_hidden', COALESCE(v_target.hide_last_seen, false),
      'has_last_seen', (v_target.last_seen_at IS NOT NULL),
      'i_blocked', v_i_blocked,
      'blocked_me', v_blocked_me
    )
  );
END;
$function$;
