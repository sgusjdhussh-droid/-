-- Wesal — event-driven delivery, 2026-12-09.
--
-- WHY: the app used to keep itself awake. A permanent foreground service
-- polled the server every 10–30 seconds, the home screen polled every 8
-- seconds, and a WorkManager job polled every 15 minutes — all of them
-- asking the same question ("did anything change?") over and over. The
-- Realtime ping already answered that question the instant it mattered;
-- the polling was only the safety net, but it was running as if it were
-- the main road.
--
-- This migration turns the delivery layer into a real event:
--
--   1. ONE account signal instead of one signal per room.
--      The phone registers a single random 128-bit token for its account
--      (`wesal_users.notify_token`) and listens to the single Realtime
--      topic `nt:<token>`. Every message in every room the account
--      belongs to is announced there. The old per-room tokens could not
--      reach a conversation the phone had not discovered yet — the very
--      first message of a brand-new contact — so that one case still
--      needed polling. The account signal covers it.
--
--   2. A push path for a phone that is not running at all.
--      `wesal_push_devices` holds the FCM token of every phone that has
--      one, and the insert trigger hands the room to an edge function
--      that pushes a CONTENT-FREE wake-up. The message itself still
--      travels through the normal encrypted sync, so the push layer
--      cannot eavesdrop on a conversation — exactly like the Realtime
--      ping.
--
--   3. An incremental conversation listing.
--      `wesal_list_my_dms_light` answers "what changed since I last
--      looked?" instead of "give me every conversation, with every
--      encrypted body, every single time". A phone with thirty chats
--      used to download all thirty bodies on every poll; now it gets the
--      two that actually moved, and it only carries the encrypted body
--      when there is something to deliver.
--
-- SECURITY MODEL (unchanged and extended):
--   * Every signal is content-free: a room hash, a revision, nothing more.
--   * The account token is 128 random bits, known only to this phone and
--     to the server; the anon key inside the APK cannot read it.
--   * The push token is registered per account and can be revoked by
--     the phone at any time (`wesal_unregister_push_token`).
--   * The listings are still SECURITY DEFINER functions behind RLS —
--     the anon key still cannot touch a table directly.

-- ══════════════════════════════════════════════════════════════════════
-- 1) The account-level signal token.
-- ══════════════════════════════════════════════════════════════════════

alter table public.wesal_users add column if not exists notify_token text;

comment on column public.wesal_users.notify_token is
  '128-bit random token of this account; the phone listens on nt:<token>. Null means "no realtime signal".';

-- Registers (or replaces) the account signal token of this device.
create or replace function public.wesal_set_account_notify_token(
  p_device_id text,
  p_token text
) returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
begin
  if p_device_id is null or char_length(p_device_id) < 8 or char_length(p_device_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_device_id');
  end if;
  if p_token is null or p_token !~ '^[a-f0-9]{32}$' then
    return jsonb_build_object('ok', false, 'error', 'invalid_token');
  end if;
  update public.wesal_users
  set notify_token = p_token
  where account_id = p_device_id;
  if not found then
    return jsonb_build_object('ok', false, 'error', 'not_found');
  end if;
  return jsonb_build_object('ok', true, 'server_now', now());
end;
$$;

grant execute on function public.wesal_set_account_notify_token(text, text) to anon, authenticated;

-- ══════════════════════════════════════════════════════════════════════
-- 2) The ping now also reaches the account topic.
-- ══════════════════════════════════════════════════════════════════════
--
-- The per-room loop stays exactly as it was, so a client that still
-- knows only the old per-room tokens keeps working. The account loop is
-- the new part: it reaches every member of the room, including the
-- phone that has not opened that conversation yet.

create or replace function public.wesal_broadcast_message_ping() returns trigger
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
declare
  m record;
begin
  -- The old per-room signal (unchanged).
  for m in
    select notify_token
    from public.wesal_members
    where room_hash = new.room_hash
      and device_id <> new.sender_device_id
      and notify_token is not null
  loop
    perform realtime.send(
      payload => jsonb_build_object('room', new.room_hash, 'rev', new.rev),
      event => 'msg',
      topic => 'nt:' || m.notify_token,
      private => false
    );
  end loop;

  -- The account signal: one topic per phone, every room.
  for m in
    select u.notify_token
    from public.wesal_members mem
    join public.wesal_users u on u.account_id = mem.device_id
    where mem.room_hash = new.room_hash
      and mem.device_id <> new.sender_device_id
      and u.notify_token is not null
  loop
    perform realtime.send(
      payload => jsonb_build_object('room', new.room_hash, 'rev', new.rev),
      event => 'msg',
      topic => 'nt:' || m.notify_token,
      private => false
    );
  end loop;

  return null;
end;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- 3) The push path: device tokens, credentials, and the wake-up.
-- ══════════════════════════════════════════════════════════════════════

create table if not exists public.wesal_push_devices (
  device_id text primary key,
  fcm_token text not null,
  platform text not null default 'android',
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.wesal_push_devices enable row level security;

create index if not exists wesal_push_devices_token_idx
  on public.wesal_push_devices (fcm_token);

comment on table public.wesal_push_devices is
  'One row per phone that registered a Firebase Cloud Messaging token. Read only by the push edge function (service role).';

-- The settings of the push channel. They are written once, by the
-- project owner, and read only by the push edge function:
--   * `push_key`        — the shared secret between the database and the
--                         edge function (so nobody else can make it push),
--   * `service_account` — the Firebase service-account JSON of the app.
create table if not exists public.wesal_push_settings (
  name text primary key,
  value text not null,
  updated_at timestamptz not null default now()
);

alter table public.wesal_push_settings enable row level security;

-- The two push tables are closed the same way the rest of the schema
-- is closed: the browser key gets NO grant on them at all. The row
-- level security with no policy already hides every row, but a table
-- that is reachable at all is a table that only one missing policy
-- away from being readable — and the REST API answers a direct read
-- with "200 and an empty list" instead of refusing it.
--
-- The RPCs are SECURITY DEFINER (they run as the owner, so they keep
-- working) and the push edge function uses the service role (which
-- keeps its own grants).
revoke all on table public.wesal_push_devices from anon, authenticated;
revoke all on table public.wesal_push_settings from anon, authenticated;

-- The shared secret between the database and the push edge function.
insert into public.wesal_push_settings (name, value)
values ('push_key', encode(gen_random_bytes(24), 'hex'))
on conflict (name) do nothing;

-- Registers the push token of this device.
create or replace function public.wesal_register_push_token(
  p_device_id text,
  p_token text
) returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
begin
  if p_device_id is null or char_length(p_device_id) < 8 or char_length(p_device_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_device_id');
  end if;
  if p_token is null or char_length(p_token) < 16 or char_length(p_token) > 512 then
    return jsonb_build_object('ok', false, 'error', 'invalid_token');
  end if;
  insert into public.wesal_push_devices (device_id, fcm_token, updated_at)
  values (p_device_id, p_token, now())
  on conflict (device_id) do update
    set fcm_token = excluded.fcm_token,
        updated_at = now();
  return jsonb_build_object('ok', true, 'server_now', now());
end;
$$;

grant execute on function public.wesal_register_push_token(text, text) to anon, authenticated;

-- Forgets the push token of this device (the user turned push off, or
-- the phone was wiped).
create or replace function public.wesal_unregister_push_token(
  p_device_id text
) returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
begin
  if p_device_id is null or char_length(p_device_id) < 8 or char_length(p_device_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_device_id');
  end if;
  delete from public.wesal_push_devices where device_id = p_device_id;
  return jsonb_build_object('ok', true, 'server_now', now());
end;
$$;

grant execute on function public.wesal_unregister_push_token(text) to anon, authenticated;

-- Hands a fresh message to the push edge function.
--
-- The trigger only fires when there is somebody to push to: if no phone
-- has registered a push token the whole thing is a cheap "is the table
-- empty" check and the insert costs the same as before. The HTTP call
-- itself is queued by pg_net and leaves the database AFTER the
-- transaction commits, so the message is never delayed by the push.
create or replace function public.wesal_enqueue_push() returns trigger
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
declare
  v_targets int;
  v_key text;
begin
  if new.msg_type in ('call_ping', 'call_signal') then
    return null;
  end if;

  select count(*) into v_targets
  from public.wesal_push_devices d
  where exists (
    select 1
    from public.wesal_members m
    where m.room_hash = new.room_hash
      and m.device_id = d.device_id
      and m.device_id <> new.sender_device_id
  );

  if v_targets = 0 then
    return null;
  end if;

  select value into v_key
  from public.wesal_push_settings
  where name = 'push_key'
  limit 1;

  perform net.http_post(
    url := 'https://rwxfdtlsllzdgxrujcsb.supabase.co/functions/v1/wesal-push',
    headers := jsonb_build_object(
      'Content-Type', 'application/json',
      'x-wesal-push-key', coalesce(v_key, '')
    ),
    body := jsonb_build_object(
      'room', new.room_hash,
      'message_id', new.id,
      'sender', new.sender_device_id
    )
  );

  return null;
end;
$$;

drop trigger if exists wesal_enqueue_push_trg on public.wesal_messages;
create trigger wesal_enqueue_push_trg
after insert on public.wesal_messages
for each row execute function public.wesal_enqueue_push();

-- ══════════════════════════════════════════════════════════════════════
-- 4) The incremental conversation listing.
-- ══════════════════════════════════════════════════════════════════════
--
-- `p_known` is what the phone already has: { room_hash: last_message_id }.
-- `p_full` asks for the whole list anyway (the phone does that when it
-- opens, and when the signal socket reconnects).
--
-- The encrypted body of the latest message is only carried when the
-- conversation has something unread — that is the only moment the app
-- needs the text (for the notification and the preview). For every
-- other conversation the phone keeps the preview it already has, so
-- nothing is lost and the answer gets much smaller.

create or replace function public.wesal_list_my_dms_light(
  p_phone_hash text,
  p_auth_token_hash text,
  p_known jsonb default '{}'::jsonb,
  p_full boolean default false
) returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
declare
  v_me public.wesal_users%rowtype;
  v_dms jsonb;
begin
  select * into v_me
  from public.wesal_users
  where phone_hash = p_phone_hash and auth_token_hash = p_auth_token_hash;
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
        'i_blocked', exists(select 1 from public.wesal_blocks b where b.blocker_hash = p_phone_hash and b.blocked_hash = p.phone_hash),
        'blocked_me', exists(select 1 from public.wesal_blocks b where b.blocker_hash = p_phone_hash and b.blocked_hash = p_phone_hash),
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
          'id', lm.id,
          'msg_type', lm.msg_type,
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
      select m.*
      from public.wesal_messages m
      where m.room_hash = d.room_hash
        and m.id > r.cleared_before_id
        and m.msg_type not in ('call_ping', 'call_signal')
      order by m.id desc
      limit 1
    ) lm on true
    where d.user_a_hash = p_phone_hash or d.user_b_hash = p_phone_hash
  ) sub
  where p_full
     or coalesce(sub.unread, 0) > 0
     or coalesce(sub.latest_id, 0) > coalesce((p_known ->> (sub.row_obj ->> 'room_hash'))::bigint, 0)
     or (sub.latest_id is null and not (p_known ? (sub.row_obj ->> 'room_hash')));

  return jsonb_build_object('ok', true, 'dms', v_dms, 'server_now', now());
end;
$$;

grant execute on function public.wesal_list_my_dms_light(text, text, jsonb, boolean) to anon, authenticated;

-- ══════════════════════════════════════════════════════════════════════
-- 5) The read receipt becomes an event too.
-- ══════════════════════════════════════════════════════════════════════
--
-- The tick under a message ("seen") used to be a by-product of the
-- polling: the sender asked the server every 1.8 seconds and found out
-- that the other side had read the message. With the polling gone, that
-- would have become a 20-second wait, so the server announces it now:
-- the moment a read marker moves forward, the other member gets a
-- CONTENT-FREE signal (the room and the message id — no text, no key).
--
-- The state itself still lives in `wesal_members.last_read_msg_id`, so
-- the old path keeps working: if the signal is lost, the tick shows up
-- on the next sync.

create or replace function public.wesal_sync(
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
returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
DECLARE
  v_room public.wesal_rooms%ROWTYPE;
  v_partner JSONB;
  v_messages JSONB;
  v_max_rev BIGINT;
  v_member_count INT;
  v_safe_limit INT;
  v_read_before BIGINT := 0;
  v_read_after BIGINT := 0;
  notify_row RECORD;
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM public.wesal_members
    WHERE room_hash = p_room_hash AND device_id = p_device_id
  ) THEN
    RETURN jsonb_build_object('ok', false, 'error', 'not_member');
  END IF;

  SELECT * INTO v_room
  FROM public.wesal_rooms
  WHERE room_hash = p_room_hash;

  IF NOT p_passive THEN
    SELECT last_read_msg_id INTO v_read_before
    FROM public.wesal_members
    WHERE room_hash = p_room_hash AND device_id = p_device_id;

    UPDATE public.wesal_members
    SET last_seen_at = now(),
        typing_until = CASE
          WHEN p_is_typing IS TRUE THEN now() + interval '5 seconds'
          WHEN p_is_typing IS FALSE THEN NULL
          ELSE typing_until
        END,
        recording_until = CASE
          WHEN p_is_recording IS TRUE THEN now() + interval '5 seconds'
          WHEN p_is_recording IS FALSE THEN NULL
          ELSE recording_until
        END,
        last_read_msg_id = CASE
          WHEN p_mark_read_id IS NOT NULL THEN GREATEST(last_read_msg_id, p_mark_read_id)
          ELSE last_read_msg_id
        END,
        display_name_enc = CASE
          WHEN p_display_name_enc IS NOT NULL AND char_length(p_display_name_enc) BETWEEN 1 AND 1024
            THEN p_display_name_enc
          ELSE display_name_enc
        END
    WHERE room_hash = p_room_hash AND device_id = p_device_id;

    SELECT last_read_msg_id INTO v_read_after
    FROM public.wesal_members
    WHERE room_hash = p_room_hash AND device_id = p_device_id;

    -- The other side reads something: tell it, so the tick under the
    -- message appears right away instead of on the next safety net.
    -- CONTENT-FREE: only the room goes out.
    -- The record variable is deliberately NOT called "m": this function
    -- also uses "m" as a table alias, and plpgsql would then read the
    -- alias as a field of the (not yet assigned) record.
    IF v_read_after > v_read_before THEN
      FOR notify_row IN
        SELECT u.notify_token
        FROM public.wesal_members mem
        JOIN public.wesal_users u ON u.account_id = mem.device_id
        WHERE mem.room_hash = p_room_hash
          AND mem.device_id <> p_device_id
          AND u.notify_token IS NOT NULL
      LOOP
        PERFORM realtime.send(
          payload => jsonb_build_object('room', p_room_hash, 'read', v_read_after),
          event => 'read',
          topic => 'nt:' || notify_row.notify_token,
          private => false
        );
      END LOOP;
    END IF;
  END IF;

  SELECT count(*) INTO v_member_count
  FROM public.wesal_members
  WHERE room_hash = p_room_hash;

  SELECT jsonb_build_object(
    'device_id', m.device_id,
    'display_name_enc', m.display_name_enc,
    'last_seen_at', CASE WHEN COALESCE(pu.hide_last_seen, false) THEN NULL ELSE m.last_seen_at END,
    'is_online', (NOT COALESCE(pu.hide_last_seen, false)) AND (m.last_seen_at > now() - interval '12 seconds'),
    'is_typing', (m.typing_until IS NOT NULL AND m.typing_until > now()),
    'is_recording', (m.recording_until IS NOT NULL AND m.recording_until > now()),
    'last_read_msg_id', m.last_read_msg_id
  )
  INTO v_partner
  FROM public.wesal_members m
  LEFT JOIN public.wesal_users pu ON pu.account_id = m.device_id
  WHERE m.room_hash = p_room_hash AND m.device_id <> p_device_id
  LIMIT 1;

  v_safe_limit := LEAST(GREATEST(COALESCE(p_limit, 150), 1), 250);

  IF COALESCE(p_after_rev, 0) = 0 THEN
    WITH latest AS (
      SELECT id, rev, client_msg_id, sender_device_id, msg_type, payload_enc, reactions, is_deleted, created_at
      FROM public.wesal_messages
      WHERE room_hash = p_room_hash
      ORDER BY id DESC
      LIMIT v_safe_limit
    )
    SELECT
      COALESCE(jsonb_agg(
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
        ) ORDER BY id ASC
      ), '[]'::jsonb),
      COALESCE(MAX(rev), 0)
    INTO v_messages, v_max_rev
    FROM latest;
  ELSE
    WITH delta AS (
      SELECT id, rev, client_msg_id, sender_device_id, msg_type, payload_enc, reactions, is_deleted, created_at
      FROM public.wesal_messages
      WHERE room_hash = p_room_hash AND rev > p_after_rev
      ORDER BY rev ASC
      LIMIT v_safe_limit
    )
    SELECT
      COALESCE(jsonb_agg(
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
        ) ORDER BY id ASC
      ), '[]'::jsonb),
      COALESCE(MAX(rev), p_after_rev)
    INTO v_messages, v_max_rev
    FROM delta;
  END IF;

  RETURN jsonb_build_object(
    'ok', true,
    'member_count', v_member_count,
    'cleared_before_id', v_room.cleared_before_id,
    'partner', v_partner,
    'messages', v_messages,
    'max_rev', v_max_rev,
    'server_now', now()
  );
END;
$$;

grant execute on function public.wesal_sync(text, text, bigint, bigint, boolean, text, boolean, integer, boolean) to anon, authenticated;
