#!/usr/bin/env python3
"""Live end-to-end probe of Wesal's instant-delivery path.

Chain under test:
    wesal_send_message (INSERT into wesal_messages)
      -> trigger wesal_broadcast_message_ping
      -> realtime.send(...) on topic "nt:<notify_token>"
      -> Supabase Realtime WebSocket -> subscribed client

The script first discovers how the server wants to be talked to (the
serializer version and the message shape), then runs the real chain with
the winning combination and asserts the ping arrives.

Evidence is printed AND emitted as a GitHub annotation (job logs are not
readable from the agent sandbox).
"""

import asyncio
import hashlib
import json
import sys
import time
import urllib.request

import websockets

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


# Exactly what the official client sends (verified live).
JOIN_PAYLOAD = {
    "config": {
        "broadcast": {"ack": False, "self": False},
        "presence": {"key": "", "enabled": False},
        "postgres_changes": [],
        "private": False,
    }
}

# The server answers only the Phoenix v2 serializer.
#
# With vsn=1.0.0 Phoenix uses its legacy V1 JSON serializer, which only
# understands the object format {"topic":…, "event":…}. A v1 client that
# sends the array format gets no answer at all: the socket stays open but
# the channel never joins. The official @supabase/realtime-js client uses
# DEFAULT_VSN = "2.0.0", and so do we.
# See scripts/realtime_handshake_matrix.py, which proved this live.
VSN = "2.0.0"
SHAPE = "array"


async def drain(ws, seconds: float) -> list[str]:
    """Read frames for a while, tolerating silence."""
    out: list[str] = []
    deadline = time.time() + seconds
    while time.time() < deadline:
        try:
            raw = await asyncio.wait_for(ws.recv(), timeout=max(0.2, deadline - time.time()))
        except asyncio.TimeoutError:
            break
        except Exception as exc:  # noqa: BLE001
            note(f"[ws] recv error: {type(exc).__name__}: {exc}")
            break
        text = raw if isinstance(raw, str) else raw.decode("utf-8", "replace")
        note(f"[ws<-] {text}")
        out.append(text)
    return out


def join_ok(frames: list[str], topic: str) -> bool:
    for f in frames:
        try:
            msg = json.loads(f)
        except Exception:
            continue
        if isinstance(msg, list) and len(msg) >= 5 and msg[2] == topic and msg[3] == "phx_reply":
            try:
                return json.loads(json.dumps(msg[4])).get("status") == "ok"
            except Exception:
                return False
        if isinstance(msg, dict) and msg.get("topic") == topic and msg.get("event") == "phx_reply":
            try:
                return json.loads(json.dumps(msg.get("result", {}))).get("status") == "ok"
            except Exception:
                return False
    return False


def build_join(vsn: str, shape: str, topic: str, join_ref: str = "1") -> str:
    if shape == "array":
        return json.dumps([join_ref, join_ref, topic, "phx_join", JOIN_PAYLOAD])
    return json.dumps(
        {
            "topic": topic,
            "event": "phx_join",
            "payload": JOIN_PAYLOAD,
            "ref": "1",
            "join_ref": "1",
        }
    )


async def run() -> None:
    import uuid

    token = uuid.uuid4().hex
    # The channel name is `nt:<token>`; on the wire the topic is prefixed
    # with `realtime:` (that is what the official client sends).
    channel = f"nt:{token}"
    topic = f"realtime:{channel}"
    code = "CI-RT-" + uuid.uuid4().hex[:8].upper()
    room = hashlib.sha256(f"wesal:v1:room:{code}".encode("utf-8")).hexdigest()
    dev_a = "ci_rt_a_" + uuid.uuid4().hex[:8]
    dev_b = "ci_rt_b_" + uuid.uuid4().hex[:8]
    phone = "+2015" + "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
    phone_hash = hashlib.sha256(f"wesal:v3:phone:{phone}".encode()).hexdigest()
    auth_hash = hashlib.sha256(f"wesal:v3:auth:{uuid.uuid4().hex}{uuid.uuid4().hex}".encode()).hexdigest()
    registered = rpc("wesal_register_phone", {
        "p_phone_hash": phone_hash, "p_phone_display": phone, "p_display_name": "CI Realtime",
        "p_account_id": dev_a, "p_auth_token_hash": auth_hash, "p_identity_pub_spki": "R" * 120,
        "p_pin_verifier_hash": None, "p_priv_backup_enc": None,
    })
    assert registered.get("ok") is True, f"register sender failed: {registered}"

    note(f"[setup] room={room[:12]}… token={token[:8]}…")

    r = rpc("wesal_create_room", {"p_room_hash": room, "p_device_id": dev_a, "p_display_name_enc": "enc_a"})
    assert r.get("ok") is True, f"create failed: {r}"
    r = rpc("wesal_join_room", {"p_room_hash": room, "p_device_id": dev_b, "p_display_name_enc": "enc_b"})
    assert r.get("ok") is True, f"join failed: {r}"
    r = rpc("wesal_set_notify_token", {"p_room_hash": room, "p_device_id": dev_b, "p_token": token})
    assert r.get("ok") is True, f"set_notify_token failed: {r}"
    note("[setup] room + notify token ready ✅")

    working = (VSN, SHAPE)
    note(f"[probe] using vsn={working[0]} shape={working[1]}")

    # --- the real topic ------------------------------------------------
    async with websockets.connect(
        f"{WS_BASE}?apikey={ANON_KEY}&vsn={working[0]}",
        open_timeout=20,
        close_timeout=5,
        max_size=8 * 1024 * 1024,
        compression=None,
    ) as ws:
        note("[ws] connected ✅")
        await drain(ws, 1.0)

        raw_join = build_join(working[0], working[1], topic, join_ref="9")
        note(f"[ws->] {raw_join}")
        await ws.send(raw_join)
        frames = await drain(ws, 5.0)
        joined = join_ok(frames, topic)
        note(f"[ws] joined {topic} -> {'OK' if joined else 'NO REPLY'}")
        if not joined:
            emit_annotation("Realtime probe FAILED", "join reply missing\n" + "\n".join(FRAMES[-8:]))
            raise AssertionError("join reply missing")

        # --- send a message, expect a ping ------------------------------
        r = rpc(
            "wesal_send_message",
            {
                "p_room_hash": room,
                "p_device_id": dev_a,
                "p_client_msg_id": "msg_rt_" + uuid.uuid4().hex[:8],
                "p_msg_type": "text",
                "p_payload_enc": "iv_ct",
                "p_presence": True,
                "p_phone_hash": phone_hash,
                "p_auth_token_hash": auth_hash,
            },
        )
        assert r.get("ok") is True, f"send failed: {r}"
        note("[setup] message sent ✅")

        got = False
        deadline = time.time() + 25
        while time.time() < deadline and not got:
            for f in await drain(ws, 3.0):
                if token in f and room in f:
                    got = True

    evidence = "\n".join(FRAMES[-5:])
    if got:
        emit_annotation("Realtime probe OK", "PING RECEIVED\n" + evidence)
        note("REALTIME_PING_OK")
        return
    emit_annotation("Realtime probe FAILED", "NO PING\n" + evidence)
    raise AssertionError("no realtime ping received on the topic")


if __name__ == "__main__":
    try:
        asyncio.run(run())
    except Exception as exc:  # noqa: BLE001
        print(f"REALTIME_PROBE_FAILED: {exc}", flush=True)
        emit_annotation("Realtime probe ERROR", f"{type(exc).__name__}: {exc}\n" + "\n".join(FRAMES[-8:]))
        sys.exit(1)
