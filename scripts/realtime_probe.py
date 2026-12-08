#!/usr/bin/env python3
"""Live end-to-end probe of Wesal's instant-delivery path.

Chain under test:
    wesal_send_message (INSERT into wesal_messages)
      -> trigger wesal_broadcast_message_ping
      -> realtime.send(...) on topic "nt:<notify_token>"
      -> Supabase Realtime WebSocket -> subscribed client

The client here is a raw Phoenix-v2 WebSocket client, so this script also
documents the exact wire format the Android client has to speak: it probes
a few join-payload variants on throwaway topics, uses the one the server
accepts, and then asserts that a real message produces a real ping.

Evidence is printed AND emitted as a GitHub annotation (job logs are not
readable from the agent sandbox).
"""

import base64
import hashlib
import json
import os
import socket
import ssl
import sys
import time
import urllib.request
from urllib.parse import urlparse

BASE_URL = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
WS_URL = "wss://rwxfdtlsllzdgxrujcsb.supabase.co/realtime/v1/websocket?vsn=1.0.0"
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


class WsClient:
    """Minimal Phoenix v2 client over a raw TLS WebSocket."""

    def __init__(self, url: str, apikey: str):
        u = urlparse(url)
        host = u.hostname
        port = u.port or 443
        query = f"{u.query}&apikey={apikey}" if u.query else f"apikey={apikey}"
        path = f"{u.path}?{query}"
        raw = socket.create_connection((host, port), timeout=15)
        ctx = ssl.create_default_context()
        self.sock = ctx.wrap_socket(raw, server_hostname=host)
        self.sock.settimeout(15)
        key = base64.b64encode(os.urandom(16)).decode()
        handshake = (
            f"GET {path} HTTP/1.1\r\n"
            f"Host: {host}\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Key: {key}\r\n"
            "Sec-WebSocket-Version: 13\r\n"
            "\r\n"
        )
        self.sock.sendall(handshake.encode())
        buf = b""
        while b"\r\n\r\n" not in buf:
            chunk = self.sock.recv(4096)
            if not chunk:
                raise RuntimeError("handshake closed")
            buf += chunk
        head, _, rest = buf.partition(b"\r\n\r\n")
        status = head.split(b"\r\n")[0].decode()
        note(f"[ws] handshake: {status}")
        if "101" not in status:
            raise RuntimeError(f"handshake failed: {status} | {head[:300]!r}")
        self.buf = rest

    # --- framing -------------------------------------------------------
    def _read(self, n: int) -> bytes:
        while len(self.buf) < n:
            chunk = self.sock.recv(65536)
            if not chunk:
                raise RuntimeError("socket closed")
            self.buf += chunk
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def recv_frame(self):
        b0, b1 = self._read(2)
        opcode = b0 & 0x0F
        masked = b1 & 0x80
        length = b1 & 0x7F
        if length == 126:
            length = int.from_bytes(self._read(2), "big")
        elif length == 127:
            length = int.from_bytes(self._read(8), "big")
        if masked:
            mask = self._read(4)
            data = bytearray(self._read(length))
            for i in range(len(data)):
                data[i] ^= mask[i % 4]
        else:
            data = self._read(length)
        if opcode == 0x8:
            raise RuntimeError("server closed the websocket")
        if opcode in (0x9, 0xA):
            if opcode == 0x9:
                self.send_frame(0xA, data)
            return self.recv_frame()
        return data.decode("utf-8", "replace")

    def send_frame(self, opcode: int, payload: bytes) -> None:
        header = bytearray()
        header.append(0x80 | opcode)
        mask = os.urandom(4)
        n = len(payload)
        if n < 126:
            header.append(0x80 | n)
        elif n < 65536:
            header.append(0x80 | 126)
            header += n.to_bytes(2, "big")
        else:
            header.append(0x80 | 127)
            header += n.to_bytes(8, "big")
        header += mask
        masked = bytearray(payload)
        for i in range(len(masked)):
            masked[i] ^= mask[i % 4]
        self.sock.sendall(bytes(header) + bytes(masked))

    def send_json(self, obj) -> None:
        self.send_frame(0x1, json.dumps(obj).encode("utf-8"))

    def close(self) -> None:
        try:
            self.sock.close()
        except Exception:
            pass


JOIN_VARIANTS = [
    {
        "config": {
            "broadcast": {"ack": False, "self": False},
            "presence": {"key": ""},
            "postgres_changes": [],
            "private": False,
        },
        "access_token": None,
    },
    {
        "config": {
            "broadcast": {"ack": False, "self": False},
            "presence": {"key": ""},
            "postgres_changes": [],
        },
        "access_token": None,
    },
    {
        "config": {
            "broadcast": {"ack": False, "self": False},
            "presence": {"key": ""},
            "postgres_changes": [],
            "private": False,
        }
    },
]


def drain(ws: WsClient, seconds: float) -> list[str]:
    """Read frames for a while, tolerating silence."""
    out: list[str] = []
    end = time.time() + seconds
    while time.time() < end:
        try:
            ws.sock.settimeout(max(0.5, end - time.time()))
            raw = ws.recv_frame()
        except (socket.timeout, TimeoutError):
            break
        except RuntimeError as exc:
            note(f"[ws] {exc}")
            break
        note(f"[ws<-] {raw}")
        out.append(raw)
    return out


def main() -> None:
    import uuid

    token = uuid.uuid4().hex
    topic = f"nt:{token}"
    code = "CI-RT-" + uuid.uuid4().hex[:8].upper()
    room = hashlib.sha256(f"wesal:v1:room:{code}".encode("utf-8")).hexdigest()
    dev_a = "ci_rt_a_" + uuid.uuid4().hex[:8]
    dev_b = "ci_rt_b_" + uuid.uuid4().hex[:8]

    note(f"[setup] room={room[:12]}… token={token[:8]}…")

    r = rpc("wesal_create_room", {"p_room_hash": room, "p_device_id": dev_a, "p_display_name_enc": "enc_a"})
    assert r.get("ok") is True, f"create failed: {r}"
    r = rpc("wesal_join_room", {"p_room_hash": room, "p_device_id": dev_b, "p_display_name_enc": "enc_b"})
    assert r.get("ok") is True, f"join failed: {r}"
    r = rpc("wesal_set_notify_token", {"p_room_hash": room, "p_device_id": dev_b, "p_token": token})
    assert r.get("ok") is True, f"set_notify_token failed: {r}"
    note("[setup] room + notify token ready ✅")

    ws = WsClient(WS_URL, ANON_KEY)
    drain(ws, 1.5)  # whatever the server greets us with

    # --- discover the join format on throwaway topics ------------------
    working = None
    for i, payload in enumerate(JOIN_VARIANTS):
        probe_topic = f"probe:{uuid.uuid4().hex}"
        ws.send_json(["1", str(i + 1), probe_topic, "phx_join", payload])
        frames = drain(ws, 4.0)
        ok = False
        for f in frames:
            try:
                msg = json.loads(f)
            except Exception:
                continue
            if isinstance(msg, list) and len(msg) >= 4 and msg[3] == "phx_reply":
                try:
                    ok = json.loads(json.dumps(msg[4])).get("status") == "ok"
                except Exception:
                    ok = False
        note(f"[join] variant {i} -> {'OK' if ok else 'no ok-reply'}")
        if ok and working is None:
            working = payload
            break
    if working is None:
        ws.close()
        emit_annotation("Realtime probe FAILED", "no join variant accepted\n" + "\n".join(FRAMES[-6:]))
        raise AssertionError("no join variant accepted")

    # --- the real topic ------------------------------------------------
    ws.send_json(["9", "9", topic, "phx_join", working])
    joined = False
    deadline = time.time() + 20
    while time.time() < deadline and not joined:
        frames = drain(ws, 3.0)
        for f in frames:
            try:
                msg = json.loads(f)
            except Exception:
                continue
            if isinstance(msg, list) and len(msg) >= 5 and msg[2] == topic and msg[3] == "phx_reply":
                joined = True
        if frames:
            joined = joined or any(topic in f for f in frames)
    note(f"[ws] joined {topic} -> {'OK' if joined else 'NO REPLY'}")
    if not joined:
        ws.close()
        emit_annotation("Realtime probe FAILED", f"join reply missing\n" + "\n".join(FRAMES[-6:]))
        raise AssertionError("join reply missing")

    # --- send a message, expect a ping --------------------------------
    r = rpc(
        "wesal_send_message",
        {
            "p_room_hash": room,
            "p_device_id": dev_a,
            "p_client_msg_id": "msg_rt_" + uuid.uuid4().hex[:8],
            "p_msg_type": "text",
            "p_payload_enc": "iv_ct",
        },
    )
    assert r.get("ok") is True, f"send failed: {r}"
    note("[setup] message sent ✅")

    got = False
    deadline = time.time() + 25
    while time.time() < deadline and not got:
        for f in drain(ws, 3.0):
            if token in f and room in f:
                got = True
    ws.close()
    evidence = "\n".join(FRAMES[-5:])
    if got:
        emit_annotation("Realtime probe OK", "PING RECEIVED\n" + evidence)
        note(f"REALTIME_PING_OK topic={topic[:14]}…")
        return
    emit_annotation("Realtime probe FAILED", "NO PING\n" + evidence)
    raise AssertionError("no realtime ping received on the topic")


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:  # noqa: BLE001
        print(f"REALTIME_PROBE_FAILED: {exc}", flush=True)
        emit_annotation("Realtime probe ERROR", f"{exc}\n" + "\n".join(FRAMES[-6:]))
        sys.exit(1)
