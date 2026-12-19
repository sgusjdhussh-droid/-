-- Wesal — instant delivery (Realtime ping), 2026-12-05.
--
-- WHY: until now a message was picked up by the client's polling loop
-- (1.8 s while a chat is open, 4.5–8 s otherwise). This adds a server-side
-- push that says "there is something new in this room" so the app can sync
-- immediately (< 1 s) instead of waiting for the next poll.
--
-- SECURITY MODEL:
--   * Each device owns a random `notify_token` per room. Only that device
--     and this database ever know it.
--   * The server broadcasts on the topic `nt:<token>`. Realtime topics are
--     plain strings, so the token IS the capability: 128 bits of entropy,
--     unreadable by the anon key (RLS blocks direct table reads) and never
--     sent over the wire in a chat payload.
--   * The broadcast payload carries NO content — just the room hash (the
--     subscriber is a member of that room) and the message revision. The
--     real message still travels through the normal encrypted sync.
--   * Delivery failures can never break a send: realtime.send() swallows
--     its own errors and only logs a warning, and the app keeps polling as
--     a fallback.

-- 1) Per-member notification token.
alter table public.wesal_members
  add column if not exists notify_token text;

-- 2) RPC: set (or rotate) MY OWN token for a room I belong to.
--    Membership is checked, so a caller can never touch someone else's row.
create or replace function public.wesal_set_notify_token(
  p_room_hash text,
  p_device_id text,
  p_token text
) returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
begin
  if p_room_hash is null or p_room_hash !~ '^[a-f0-9]{64}$' then
    return jsonb_build_object('ok', false, 'error', 'invalid_room_hash');
  end if;
  if p_device_id is null or char_length(p_device_id) < 8 or char_length(p_device_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_device_id');
  end if;
  if p_token is null or p_token !~ '^[a-f0-9]{32}$' then
    return jsonb_build_object('ok', false, 'error', 'invalid_token');
  end if;
  if not exists (
    select 1 from public.wesal_members
    where room_hash = p_room_hash and device_id = p_device_id
  ) then
    return jsonb_build_object('ok', false, 'error', 'not_member');
  end if;

  update public.wesal_members
  set notify_token = p_token
  where room_hash = p_room_hash and device_id = p_device_id;

  return jsonb_build_object('ok', true, 'server_now', now());
end;
$$;

-- 3) Trigger: ping every OTHER member of the room on their private topic.
create or replace function public.wesal_broadcast_message_ping()
returns trigger
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
declare
  m record;
begin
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
  return null;
end;
$$;

drop trigger if exists wesal_message_ping_trigger on public.wesal_messages;
create trigger wesal_message_ping_trigger
after insert on public.wesal_messages
for each row execute function public.wesal_broadcast_message_ping();

-- 4) Realtime reads the `realtime.messages` table through the WAL; the
--    daily partition for today is created the first time a client connects
--    over WebSocket. Nothing to do here, but the grant below lets the
--    anon role (the key inside the APK) receive public broadcasts.
grant usage on schema realtime to anon;
grant select on realtime.messages to anon;
