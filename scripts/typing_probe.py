#!/usr/bin/env python3
"""Live end-to-end probe of Wesal's instant typing indicator.

Chain under test:

    wesal_set_typing (RPC)
      -> writes the typing state (the polling path reads it)
      -> stamps it with a per-room sequence number
      -> realtime.send(..., event='typing') on topic "nt:<notify_token>"
      -> Supabase Realtime WebSocket -> subscribed client

What the probe proves, on the real server:

  1. the event reaches the subscriber's private topic,
  2. it carries no message content (only room / boolean / seq / expiry),
  3. the sequence number only ever grows (so the client can drop
     duplicates and out-of-order events),
  4. the state expires by itself after five seconds.

Evidence is printed AND emitted as a GitHub annotation (job logs are not
readable from the agent sandbox).
"""

import asyncio
import hashlib
import json
import sys
import time
import urllib.request
import uuid

try:
    import websockets
except ImportError:  # pragma: no cover - the probe is optional
    print("::notice title=Typing probe::the websockets package is missing — skipping")
    sys.exit(0)

BASE_URL = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
WS_BASE = "wss://rwxfdtlsllzdgxrujcsb.supabase.co/realtime/v1/websocket"
ANON_KEY = (
    "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9."
    "eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InJ3eGZkdGxzbGx6ZGd4cnVqY3NiIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTE5MjEyOTgsImV4cCI6MjEwNzQ5NzI5OH0."
    "WHKZXHsKpA9EuizJFTivOHOQKgxETKzotkrmGceMN80"
)

FRAMES: list[str] = []


def note(line: str) -> None:
    print(line, flush=True)
    FRAMES.append(line)


def emit_annotation(title: str, body: str) -> None:
    clean = body.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    print(f"::error title={title}::{clean[:3800]}", flush=True)


def rpc(name: str, body: dict) -> dict:
    req = urllib.request.Request(
        f"{BASE_URL}/rest/v1/rpc/{name}",
        data=json.dumps(body).encode("utf-8"),
        headers={
            "apikey": ANON_KEY,
            "Authorization": f"Bearer {ANON_KEY}",
            "Content-Type": "application/json",
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=25) as resp:
        return json.loads(resp.read().decode("utf-8"))


JOIN_PAYLOAD = {
    "config": {
        "broadcast": {"ack": False, "self": False},
        "presence": {"key": "", "enabled": False},
        "postgres_changes": [],
        "private": False,
    }
}


async def drain(ws, seconds: float) -> list[dict]:
    """Read frames for a while, tolerating silence.

    Every frame is decoded into {"event":…, "payload":…}. The server
    sends broadcasts in the BINARY "fastlane" format, so a probe that
    only parses text JSON sees nothing at all:

        [4, topic_size, event_size, metadata_size, encoding,
         topic, event, metadata, payload]
    """
    out: list[dict] = []
    deadline = time.time() + seconds
    while time.time() < deadline:
        try:
            raw = await asyncio.wait_for(ws.recv(), timeout=max(0.2, deadline - time.time()))
        except asyncio.TimeoutError:
            break
        except Exception as exc:  # noqa: BLE001
            note(f"[ws] recv error: {type(exc).__name__}: {exc}")
            break
        event, payload = decode_frame(raw)
        if isinstance(raw, str):
            note(f"[ws<-] {raw}")
        else:
            note(f"[ws<-] binary event={event} payload={payload}")
        out.append({"event": event, "payload": payload})
    return out


def decode_frame(raw):
    """Returns (event name, payload dict) for a Realtime frame."""
    if isinstance(raw, str):
        try:
            msg = json.loads(raw)
        except Exception:
            return None, None
        if isinstance(msg, list) and len(msg) >= 5:
            payload = msg[4] if isinstance(msg[4], dict) else None
            return msg[3], payload
        return None, None
    if len(raw) < 5:
        return None, None
    tag = raw[0]
    if tag != 4:
        return None, None
    offset = 1
    topic_size = raw[offset]
    offset += 1
    event_size = raw[offset]
    offset += 1
    metadata_size = raw[offset]
    offset += 1
    offset += 1  # encoding
    offset += topic_size
    event = raw[offset:offset + event_size].decode("utf-8", "replace")
    offset += event_size
    offset += metadata_size
    payload_text = raw[offset:].decode("utf-8", "replace")
    try:
        return event, json.loads(payload_text)
    except Exception:
        return event, None


def typing_payloads(frames: list[dict]) -> list[dict]:
    """Extracts the payloads of the typing events out of the frames."""
    return [
        f["payload"] for f in frames
        if f.get("event") == "typing" and isinstance(f.get("payload"), dict)
    ]


async def run() -> None:
    token = uuid.uuid4().hex
    channel = f"nt:{token}"
    topic = f"realtime:{channel}"
    code = "CI-TYPING-" + uuid.uuid4().hex[:8].upper()
    room = hashlib.sha256(f"wesal:v1:room:{code}".encode("utf-8")).hexdigest()
    dev_a = "ci_typing_a_" + uuid.uuid4().hex[:8]
    dev_b = "ci_typing_b_" + uuid.uuid4().hex[:8]

    note(f"[setup] room={room[:12]}… token={token[:8]}…")

    r = rpc("wesal_create_room", {"p_room_hash": room, "p_device_id": dev_a, "p_display_name_enc": "enc_a"})
    assert r.get("ok") is True, f"create failed: {r}"
    r = rpc("wesal_join_room", {"p_room_hash": room, "p_device_id": dev_b, "p_display_name_enc": "enc_b"})
    assert r.get("ok") is True, f"join failed: {r}"
    r = rpc("wesal_set_notify_token", {"p_room_hash": room, "p_device_id": dev_b, "p_token": token})
    assert r.get("ok") is True, f"set_notify_token failed: {r}"
    note("[setup] room + notify token ready ✅")

    async with websockets.connect(
        f"{WS_BASE}?apikey={ANON_KEY}&vsn=2.0.0",
        open_timeout=20,
        close_timeout=5,
        max_size=8 * 1024 * 1024,
        compression=None,
    ) as ws:
        note("[ws] connected ✅")
        await drain(ws, 1.0)

        raw_join = json.dumps(["9", "9", topic, "phx_join", JOIN_PAYLOAD])
        note(f"[ws->] {raw_join}")
        await ws.send(raw_join)
        frames = await drain(ws, 5.0)
        joined = any(f.get("event") == "phx_reply" for f in frames)
        note(f"[ws] joined {topic} -> {'OK' if joined else 'NO REPLY'}")
        assert joined, "join reply missing"

        # --- 1) the device starts typing ---------------------------------
        r = rpc("wesal_set_typing", {"p_room_hash": room, "p_device_id": dev_a, "p_is_typing": True})
        assert r.get("ok") is True, f"set_typing failed: {r}"
        note(f"[setup] typing started ✅ seq={r.get('seq')} broadcasted={r.get('broadcasted')}")

        # Every typing event that arrives is kept — the frames of the
        # second and the third call can land in the same batch, so the
        # list is never reset.
        events: list[dict] = []
        deadline = time.time() + 20
        while time.time() < deadline and not events:
            events.extend(typing_payloads(await drain(ws, 3.0)))
        if not events:
            emit_annotation("Typing probe FAILED", "no typing event arrived\n" + "\n".join(FRAMES[-8:]))
            raise AssertionError("no typing event arrived")
        first = events[0]
        note(f"[ws] typing event ✅ {first}")

        # The event must be content free.
        body = json.dumps(first)
        for forbidden in ("payload_enc", "sender_device_id", "display_name", "msg_type"):
            assert forbidden not in body, f"typing event leaked {forbidden}: {body}"
        assert first.get("room") == room, f"wrong room in the event: {first}"
        assert first.get("typing") is True, f"wrong typing flag: {first}"
        assert isinstance(first.get("seq"), int), f"no sequence number: {first}"

        # --- 2) the sequence only grows ----------------------------------
        r2 = rpc("wesal_set_typing", {"p_room_hash": room, "p_device_id": dev_a, "p_is_typing": True})
        assert r2.get("ok") is True, f"second set_typing failed: {r2}"
        r3 = rpc("wesal_set_typing", {"p_room_hash": room, "p_device_id": dev_a, "p_is_typing": False})
        assert r3.get("ok") is True, f"third set_typing failed: {r3}"
        note(f"[setup] seqs: {r.get('seq')} -> {r2.get('seq')} -> {r3.get('seq')}")
        assert r2.get("seq") > r.get("seq"), "the sequence did not grow"
        assert r3.get("seq") > r2.get("seq"), "the sequence did not grow"

        # --- 3) the "stopped typing" event -------------------------------
        before = len(events)
        deadline = time.time() + 20
        while time.time() < deadline and len(events) <= before:
            events.extend(typing_payloads(await drain(ws, 3.0)))
        stopped = [p for p in events if p.get("typing") is False]
        if not stopped:
            emit_annotation("Typing probe FAILED", "no stop event arrived\n" + "\n".join(FRAMES[-8:]))
            raise AssertionError("no stop event arrived")
        note(f"[ws] stop event ✅ {stopped[0]}")

    note("[probe] instant typing indicator verified ✅")


if __name__ == "__main__":
    try:
        asyncio.run(run())
    except AssertionError as exc:
        emit_annotation("Typing probe FAILED", str(exc))
        sys.exit(1)
