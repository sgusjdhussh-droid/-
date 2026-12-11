-- ══════════════════════════════════════════════════════════════════════
-- Wesal — account signals per device, and a secret that proves ownership.
-- 2026-12-10
-- ══════════════════════════════════════════════════════════════════════
--
-- WHAT THIS FIXES
--
-- The v1.121.0 delivery path had two real weaknesses:
--
--  1. THE TOKEN COULD BE STOLEN. `wesal_set_account_notify_token` trusted
--     anybody who knew an `account_id`. The account id is not a secret:
--     it travels to the other side of every conversation inside
--     `wesal_sync`'s `partner.device_id`. So a chat partner could
--     overwrite the account signal token of the other side and
--     (a) receive every "something moved" event of that account — the
--     payloads are content-free, but they still say WHICH conversations
--     are alive and WHEN, and
--     (b) black-hole the real phone: its token is gone, so it hears
--     nothing any more.
--     The fix is simple and does not change how the app works: the
--     caller has to present the account's own secret
--     (`auth_token_hash`), which never leaves the phone.
--
--  2. ONE TOKEN PER ACCOUNT. The token lived in a single column
--     (`wesal_users.notify_token`), so a second phone — for example
--     after recovering the account on a new device — replaced the token
--     of the first one and silenced it. Now every DEVICE has its own
--     row, its own token, and its own topic; two phones on the same
--     account both hear about everything.
--
-- The third fix is about PRESENCE: an automated reply (the AI
-- companion) used to move the human's "last seen" and marked the chat
-- as read, so the partner believed the human was sitting in that
-- conversation. `wesal_send_message` grew a `p_presence` flag for it.
--
-- SECURITY MODEL
--   * The signal token stays 128 random bits, known only to the phone
--     and to the server.
--   * Registering it now needs the account secret, so knowing an
--     account id is not enough to hijack it.
--   * The push token is protected the same way.
--
-- ══════════════════════════════════════════════════════════════════════
-- 1) One signal row per device.
-- ══════════════════════════════════════════════════════════════════════

create table if not exists public.wesal_account_signals (
  account_id text not null,
  device_id text not null,
  token text not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  primary key (account_id, device_id)
);

alter table public.wesal_account_signals enable row level security;

-- The signal table is closed the same way the rest of the schema is
-- closed: the browser key gets NO grant on it at all. The row level
-- security with no policy already hides every row, but a table that is
-- reachable at all is a table that only one missing policy away from
-- being readable.
--
-- The RPCs are SECURITY DEFINER (they run as the owner, so they keep
-- working); the edge functions use the service role, which keeps its
-- own grants.
revoke all on table public.wesal_account_signals from anon, authenticated;

create index if not exists wesal_account_signals_token_idx
  on public.wesal_account_signals (token);

comment on table public.wesal_account_signals is
  'One row per phone: the content-free signal token that phone listens on for its account. Written only through the secured RPC.';

-- ══════════════════════════════════════════════════════════════════════
-- 2) The secured registration.
-- ══════════════════════════════════════════════════════════════════════

-- Registers (or replaces) the signal token of ONE device of the account.
--
-- `p_auth_token_hash` is the account's own secret: the same value the
-- phone already sends to the listing RPCs. It never leaves the device,
-- so it is the proof that the caller really is that account.
--
-- `p_device_id` is the INSTALL id, not the account id: two phones of the
-- same account get two rows, two tokens and two topics.
create or replace function public.wesal_set_account_signal(
  p_account_id text,
  p_device_id text,
  p_token text,
  p_auth_token_hash text
) returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
begin
  if p_account_id is null or char_length(p_account_id) < 8 or char_length(p_account_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_account_id');
  end if;
  if p_device_id is null or char_length(p_device_id) < 8 or char_length(p_device_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_device_id');
  end if;
  if p_token is null or p_token !~ '^[a-f0-9]{32}$' then
    return jsonb_build_object('ok', false, 'error', 'invalid_token');
  end if;
  if p_auth_token_hash is null or p_auth_token_hash !~ '^[a-f0-9]{64}$' then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;

  -- The proof. Without it, anybody who knows an account id could
  -- register a token of their own and listen to that account.
  if not exists (
    select 1
    from public.wesal_users
    where account_id = p_account_id
      and auth_token_hash = p_auth_token_hash
  ) then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;

  insert into public.wesal_account_signals (account_id, device_id, token, updated_at)
  values (p_account_id, p_device_id, p_token, now())
  on conflict (account_id, device_id) do update
    set token = excluded.token,
        updated_at = now();

  -- The row of an older version of the app carried the account id as
  -- the device id. The phone keeps its token, so the old row would
  -- announce every message TWICE: it goes away here.
  delete from public.wesal_account_signals
  where account_id = p_account_id
    and device_id <> p_device_id
    and token = p_token;

  -- The rows of the phones that have not been seen for a month are
  -- dead weight: every message of the account would be announced on
  -- their topics for nothing.
  delete from public.wesal_account_signals
  where account_id = p_account_id
    and updated_at < now() - interval '30 days';

  return jsonb_build_object('ok', true, 'server_now', now());
end;
$$;

grant execute on function public.wesal_set_account_signal(text, text, text, text) to anon, authenticated;

-- Forgets the signal of one device (the phone was wiped, or the user
-- turned the delivery off).
create or replace function public.wesal_unregister_account_signal(
  p_account_id text,
  p_device_id text,
  p_auth_token_hash text
) returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
begin
  if p_account_id is null or char_length(p_account_id) < 8 or char_length(p_account_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_account_id');
  end if;
  if p_device_id is null or char_length(p_device_id) < 8 or char_length(p_device_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_device_id');
  end if;
  if p_auth_token_hash is null or p_auth_token_hash !~ '^[a-f0-9]{64}$' then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;

  if not exists (
    select 1
    from public.wesal_users
    where account_id = p_account_id
      and auth_token_hash = p_auth_token_hash
  ) then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;

  delete from public.wesal_account_signals
  where account_id = p_account_id and device_id = p_device_id;

  return jsonb_build_object('ok', true, 'server_now', now());
end;
$$;

grant execute on function public.wesal_unregister_account_signal(text, text, text) to anon, authenticated;

-- The old, unsafe registration is gone: it trusted anybody who knew an
-- account id. v1.121.0 clients that still call it simply get an error
-- and fall back to the per-room signal, which still works.
drop function if exists public.wesal_set_account_notify_token(text, text);

-- ══════════════════════════════════════════════════════════════════════
-- 3) The push devices get the account id — and the same secret.
-- ══════════════════════════════════════════════════════════════════════

alter table public.wesal_push_devices
  add column if not exists account_id text;

update public.wesal_push_devices
set account_id = device_id
where account_id is null;

create index if not exists wesal_push_devices_account_idx
  on public.wesal_push_devices (account_id);

comment on column public.wesal_push_devices.account_id is
  'The account this phone belongs to. The wake-up goes to every phone of every member of the room.';

-- Registers the push token of one device.
create or replace function public.wesal_register_push_token(
  p_account_id text,
  p_device_id text,
  p_token text,
  p_auth_token_hash text
) returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
begin
  if p_account_id is null or char_length(p_account_id) < 8 or char_length(p_account_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_account_id');
  end if;
  if p_device_id is null or char_length(p_device_id) < 8 or char_length(p_device_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_device_id');
  end if;
  if p_token is null or char_length(p_token) < 16 or char_length(p_token) > 512 then
    return jsonb_build_object('ok', false, 'error', 'invalid_token');
  end if;
  if p_auth_token_hash is null or p_auth_token_hash !~ '^[a-f0-9]{64}$' then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;

  if not exists (
    select 1
    from public.wesal_users
    where account_id = p_account_id
      and auth_token_hash = p_auth_token_hash
  ) then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;

  insert into public.wesal_push_devices (device_id, account_id, fcm_token, updated_at)
  values (p_device_id, p_account_id, p_token, now())
  on conflict (device_id) do update
    set account_id = excluded.account_id,
        fcm_token = excluded.fcm_token,
        updated_at = now();

  -- The row of an older version of the app carried the account id as
  -- the device id. The phone keeps its FCM token, so the old row would
  -- wake the SAME phone twice: it goes away here.
  delete from public.wesal_push_devices
  where account_id = p_account_id
    and device_id <> p_device_id
    and fcm_token = p_token;

  return jsonb_build_object('ok', true, 'server_now', now());
end;
$$;

grant execute on function public.wesal_register_push_token(text, text, text, text) to anon, authenticated;

-- Forgets the push token of one device.
create or replace function public.wesal_unregister_push_token(
  p_account_id text,
  p_device_id text,
  p_auth_token_hash text
) returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
begin
  if p_account_id is null or char_length(p_account_id) < 8 or char_length(p_account_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_account_id');
  end if;
  if p_device_id is null or char_length(p_device_id) < 8 or char_length(p_device_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_device_id');
  end if;
  if p_auth_token_hash is null or p_auth_token_hash !~ '^[a-f0-9]{64}$' then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;

  if not exists (
    select 1
    from public.wesal_users
    where account_id = p_account_id
      and auth_token_hash = p_auth_token_hash
  ) then
    return jsonb_build_object('ok', false, 'error', 'unauthorized');
  end if;

  delete from public.wesal_push_devices where device_id = p_device_id;

  return jsonb_build_object('ok', true, 'server_now', now());
end;
$$;

grant execute on function public.wesal_unregister_push_token(text, text, text) to anon, authenticated;

-- The old, unprotected registrations are gone: knowing a device id was
-- enough to overwrite somebody else's push token.
drop function if exists public.wesal_register_push_token(text, text);
drop function if exists public.wesal_unregister_push_token(text);

-- ══════════════════════════════════════════════════════════════════════
-- 3b) A takeover cuts the signal of the old phone.
-- ══════════════════════════════════════════════════════════════════════
--
-- The secret of the account only changes when the account is taken
-- over from another phone (the PIN recovery in `wesal_register_phone`).
-- The phone that owned the old secret is not in charge any more, so its
-- signal is cut: a lost or stolen phone must not keep listening to the
-- conversations of the account.
--
-- The new phone registers its own signal right after the recovery (the
-- app refreshes the delivery as soon as the registration succeeds).

create or replace function public.wesal_on_account_secret_changed() returns trigger
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
begin
  if new.auth_token_hash is distinct from old.auth_token_hash then
    delete from public.wesal_account_signals where account_id = old.account_id;
  end if;
  return null;
end;
$$;

drop trigger if exists wesal_users_secret_changed on public.wesal_users;

create trigger wesal_users_secret_changed
after update of auth_token_hash on public.wesal_users
for each row execute function public.wesal_on_account_secret_changed();

-- ══════════════════════════════════════════════════════════════════════
-- 4) The message ping reaches EVERY device of the partner.
-- ══════════════════════════════════════════════════════════════════════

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

  -- The account signal: one topic per PHONE, every room. A second
  -- phone on the same account has its own row, so both hear it.
  for m in
    select s.token
    from public.wesal_members mem
    join public.wesal_account_signals s on s.account_id = mem.device_id
    where mem.room_hash = new.room_hash
      and mem.device_id <> new.sender_device_id
  loop
    perform realtime.send(
      payload => jsonb_build_object('room', new.room_hash, 'rev', new.rev),
      event => 'msg',
      topic => 'nt:' || m.token,
      private => false
    );
  end loop;

  return null;
end;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- 5) The read receipt reaches EVERY device of the partner.
-- ══════════════════════════════════════════════════════════════════════

create or replace function public.wesal_sync(
  p_room_hash text,
  p_device_id text,
  p_after_rev bigint default 0,
  p_mark_read_id bigint default null,
  p_is_typing boolean default null,
  p_display_name_enc text default null,
  p_passive boolean default false,
  p_limit integer default 150,
  p_is_recording boolean default null
)
returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
declare
  v_room public.wesal_rooms%rowtype;
  v_partner jsonb;
  v_messages jsonb;
  v_max_rev bigint;
  v_member_count int;
  v_safe_limit int;
  v_read_before bigint := 0;
  v_read_after bigint := 0;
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

    -- The other side reads something: tell it, so the tick under the
    -- message appears right away instead of on the next safety net.
    -- CONTENT-FREE: only the room goes out.
    -- The record variable is deliberately NOT called "m": this function
    -- also uses "m" as a table alias, and plpgsql would then read the
    -- alias as a field of the (not yet assigned) record.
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

  select jsonb_build_object(
    'device_id', m.device_id,
    'display_name_enc', m.display_name_enc,
    'last_seen_at', case when coalesce(pu.hide_last_seen, false) then null else m.last_seen_at end,
    'is_online', (not coalesce(pu.hide_last_seen, false)) and (m.last_seen_at > now() - interval '12 seconds'),
    'is_typing', (m.typing_until is not null and m.typing_until > now()),
    'is_recording', (m.recording_until is not null and m.recording_until > now()),
    'last_read_msg_id', m.last_read_msg_id
  )
  into v_partner
  from public.wesal_members m
  left join public.wesal_users pu on pu.account_id = m.device_id
  where m.room_hash = p_room_hash and m.device_id <> p_device_id
  limit 1;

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
$$;

-- ══════════════════════════════════════════════════════════════════════
-- 6) An automated reply must not fake the human's presence.
-- ══════════════════════════════════════════════════════════════════════
--
-- The AI companion answers in the background, in conversations the human
-- is not looking at. The send RPC used to move the sender's
-- "last seen", cleared the typing flag and — worst of all — moved the
-- sender's READ MARKER to the AI message. The partner then believed
-- the human is online in that chat and has read everything.
--
-- `p_presence = false` says: this message is real, but it is not the
-- human. The message itself is stored and delivered exactly as before.

drop function if exists public.wesal_send_message(text, text, text, text, text);

create or replace function public.wesal_send_message(
  p_room_hash text,
  p_device_id text,
  p_client_msg_id text,
  p_msg_type text,
  p_payload_enc text,
  p_presence boolean default true
)
returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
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

  select * into v_group from public.wesal_groups where room_hash = p_room_hash;
  if found and exists (select 1 from public.wesal_members where room_hash = p_room_hash and device_id = p_device_id and muted_until is not null and muted_until > now()) then
    return jsonb_build_object('ok', false, 'error', 'muted');
  end if;

  if found and coalesce(v_group.admins_only, false) then
    select phone_hash into v_my_hash from public.wesal_users where account_id = p_device_id;
    if not (v_group.creator_hash = v_my_hash or exists (select 1 from public.wesal_members where room_hash = p_room_hash and device_id = p_device_id and coalesce(is_admin, false))) then
      return jsonb_build_object('ok', false, 'error', 'admins_only');
    end if;
  end if;

  select * into v_dm from public.wesal_dms where room_hash = p_room_hash;
  if found then
    if exists (select 1 from public.wesal_blocks where (blocker_hash = v_dm.user_a_hash and blocked_hash = v_dm.user_b_hash) or (blocker_hash = v_dm.user_b_hash and blocked_hash = v_dm.user_a_hash)) then
      return jsonb_build_object('ok', false, 'error', 'blocked');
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

  -- Call traffic (pings + signals) must not bump read markers, room
  -- ordering, or presence. Music is a normal message: it does bump.
  if p_msg_type not in ('call_ping', 'call_signal') then
    -- An automated reply (the AI companion) is a REAL message, but it
    -- is not the human: it must not claim that the human is online,
    -- must not move the human's "last seen", and must not mark the
    -- chat as read. Otherwise a companion that answers in the
    -- background would make the partner believe the human is sitting
    -- in that chat and has read everything.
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
$$;

grant execute on function public.wesal_send_message(text, text, text, text, text, boolean) to anon, authenticated;

-- ══════════════════════════════════════════════════════════════════════
-- 7) The push wake-up finds the phones by their account.
-- ══════════════════════════════════════════════════════════════════════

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

  -- The wake-up goes to every PHONE of every other member: the member
  -- rows carry the account id, the push rows carry the account id of
  -- the phone they belong to.
  select count(*) into v_targets
  from public.wesal_push_devices d
  where exists (
    select 1
    from public.wesal_members m
    where m.room_hash = new.room_hash
      and m.device_id = d.account_id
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

-- ══════════════════════════════════════════════════════════════════════
-- 8) The old single-token column is gone for good.
-- ══════════════════════════════════════════════════════════════════════
--
-- It held ONE token for the whole account, which is exactly the bug
-- this migration fixes. Nothing reads it any more.

alter table public.wesal_users drop column if exists notify_token;
