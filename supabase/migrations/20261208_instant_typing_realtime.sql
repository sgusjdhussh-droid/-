-- Wesal — instant typing indicator (Realtime), 2026-12-08.
--
-- WHY: until now "the partner is typing" was only a by-product of the
-- polling loop. The app wrote `typing_until` inside `wesal_sync` and the
-- other device read it back on its next poll — 1.8 s while the chat is
-- open, up to 8 s otherwise. The indicator therefore lagged behind the
-- keyboard by seconds, which is exactly when the user is looking at it.
--
-- This adds a server event: the moment a device starts (or stops)
-- typing, the server broadcasts a CONTENT-FREE event on the private
-- Realtime topic of the other member (`nt:<token>`), so the indicator
-- shows up in well under a second.
--
-- SECURITY MODEL:
--   * The event carries no message content — only the room hash (the
--     subscriber is a member of it), a boolean, a sequence number and
--     the expiry. No text, no key, no sender identity.
--   * It is broadcast only in a one-to-one room. In a group the app
--     deliberately does not show who is typing, so announcing it would
--     leak more than the interface is willing to show.
--   * The topic stays the per-device notify token (128 bits, unreadable
--     by the anon key), so only the member's own device can read it.
--   * The typing state is still written to `wesal_members`, so the old
--     polling path keeps working: if the push is lost, the other device
--     sees the indicator on its next poll.
--
-- ORDERING: every event carries a per-room sequence number that only
-- ever grows. The client keeps the last number it saw and drops
-- anything that is not newer — that rejects duplicates and events that
-- arrive out of order. The counter is per room, so the numbers of one
-- conversation say nothing about the activity of another.
--
-- EXPIRY: the state lives for five seconds. The client holds it for the
-- same window and drops it afterwards, so a lost "stopped typing" event
-- cannot leave a ghost indicator on the screen forever.
--
-- COMPATIBILITY: older clients keep sending `p_is_typing` through
-- `wesal_sync`; that path is untouched, so the two versions can talk to
-- each other without either of them going blind.

-- 1) Per-room ordering counter.
create table if not exists public.wesal_typing_counters (
  room_hash text primary key,
  last_seq bigint not null default 0
);

alter table public.wesal_typing_counters enable row level security;

-- No policies on purpose: only the security-definer function below may
-- read or write it. The anon key (the one inside the APK) cannot see it.

-- 2) The RPC: set (or clear) MY typing state in a room I belong to.
create or replace function public.wesal_set_typing(
  p_room_hash text,
  p_device_id text,
  p_is_typing boolean
) returns jsonb
language plpgsql
security definer
set search_path to 'public', 'pg_temp'
as $$
declare
  v_member_count int;
  v_seq bigint;
  v_until timestamptz;
  v_token text;
  v_now timestamptz := now();
begin
  if p_room_hash is null or p_room_hash !~ '^[a-f0-9]{64}$' then
    return jsonb_build_object('ok', false, 'error', 'invalid_room_hash');
  end if;
  if p_device_id is null or char_length(p_device_id) < 8 or char_length(p_device_id) > 128 then
    return jsonb_build_object('ok', false, 'error', 'invalid_device_id');
  end if;
  if p_is_typing is null then
    return jsonb_build_object('ok', false, 'error', 'invalid_state');
  end if;
  if not exists (
    select 1 from public.wesal_members
    where room_hash = p_room_hash and device_id = p_device_id
  ) then
    return jsonb_build_object('ok', false, 'error', 'not_member');
  end if;

  select count(*) into v_member_count
  from public.wesal_members
  where room_hash = p_room_hash;

  -- The state itself. This is what the polling path reads, so the
  -- indicator still shows up when the push never arrives.
  if p_is_typing then
    v_until := v_now + interval '5 seconds';
    update public.wesal_members
    set typing_until = v_until
    where room_hash = p_room_hash and device_id = p_device_id;
  else
    v_until := null;
    update public.wesal_members
    set typing_until = null
    where room_hash = p_room_hash and device_id = p_device_id;
  end if;

  -- The ordering sequence: strictly increasing, per room.
  insert into public.wesal_typing_counters as c (room_hash, last_seq)
  values (p_room_hash, 1)
  on conflict (room_hash) do update
    set last_seq = c.last_seq + 1
  returning c.last_seq into v_seq;

  -- The broadcast: one-to-one rooms only.
  v_token := null;
  if v_member_count = 2 then
    select notify_token into v_token
    from public.wesal_members
    where room_hash = p_room_hash
      and device_id <> p_device_id
      and notify_token is not null
    limit 1;

    if v_token is not null then
      -- The timestamps go out the way Postgres renders them (the very
      -- same shape as `server_now` in `wesal_sync`), so the app parses
      -- them with the code path it already trusts.
      perform realtime.send(
        payload => jsonb_build_object(
          'room', p_room_hash,
          'typing', p_is_typing,
          'seq', v_seq,
          'until', v_until,
          'server_now', v_now
        ),
        event => 'typing',
        topic => 'nt:' || v_token,
        private => false
      );
    end if;
  end if;

  return jsonb_build_object(
    'ok', true,
    'seq', v_seq,
    'broadcasted', (v_token is not null),
    'until', v_until,
    'server_now', v_now
  );
end;
$$;

grant execute on function public.wesal_set_typing(text, text, boolean) to anon, authenticated;
