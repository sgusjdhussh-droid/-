#!/usr/bin/env python3
"""Live end-to-end probe of Wesal's instant-delivery path.

Chain under test:
    wesal_send_message (INSERT into wesal_messages)
      -> trigger wesal_broadcast_message_ping
      -> realtime.send(...) on topic "nt:<notify_token>"
      -> Supabase Realtime WebSocket -> subscribed client

The client side here is a raw Phoenix-v2 WebSocket client, so the probe
also documents the exact wire format the Android client must speak.

Prints every frame it receives (that is the protocol documentation) and
exits non-zero if the ping never arrives.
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
            "Sec-WebSocket-Version: 13\r\n\r\n"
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
        print(f"[ws] handshake: {status}")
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
        if opcode == 0x9:  # ping -> pong
            self.send_frame(0xA, data)
            return self.recv_frame()
        if opcode == 0xA:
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


FRAMES: list[str] = []


def note(line: str) -> None:
    print(line)
    FRAMES.append(line)


def emit_annotation(title: str, body: str) -> None:
    """GitHub annotations are the only CI output this sandbox can read."""
    clean = body.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    print(f"::error title={title}::{clean[:3800]}")


def main() -> None:
    import uuid

    token = uuid.uuid4().hex  # the "notify token" of the receiving device
    topic = f"nt:{token}"
    code = "CI-RT-" + uuid.uuid4().hex[:8].upper()
    room = hashlib.sha256(f"wesal:v1:room:{code}".encode("utf-8")).hexdigest()
    dev_a = "ci_rt_a_" + uuid.uuid4().hex[:8]
    dev_b = "ci_rt_b_" + uuid.uuid4().hex[:8]

    print(f"[setup] room={room[:12]}… token={token[:8]}…")

    # 1) The room exists and device B (the receiver) is a member.
    r = rpc("wesal_create_room", {"p_room_hash": room, "p_device_id": dev_a, "p_display_name_enc": "enc_a"})
    assert r.get("ok") is True, f"create failed: {r}"
    r = rpc("wesal_join_room", {"p_room_hash": room, "p_device_id": dev_b, "p_display_name_enc": "enc_b"})
    assert r.get("ok") is True, f"join failed: {r}"

    # 2) The receiver registers its private notification token.
    r = rpc("wesal_set_notify_token", {"p_room_hash": room, "p_device_id": dev_b, "p_token": token})
    assert r.get("ok") is True, f"set_notify_token failed: {r}"
    print("[setup] notify token registered ✅")

    # 3) Connect and subscribe BEFORE the message (the realtime service
    #    creates today's partition when a client connects).
    ws = WsClient(WS_URL, ANON_KEY)
    join = ["1", "1", topic, "phx_join", {"config": {"broadcast": {"ack": False, "self": False}, "presence": {"key": ""}, "postgres_changes": []}, "access_token": None}]
    ws.send_json(join)
    deadline = time.time() + 25
    joined = False
    while time.time() < deadline and not joined:
        raw = ws.recv_frame()
        note(f"[ws<-] {raw}")
        try:
            msg = json.loads(raw)
            if isinstance(msg, list) and len(msg) >= 4 and msg[3] == "phx_reply":
                joined = True
        except Exception:
            pass
    assert joined, "no phx_reply for phx_join"
    print("[ws] joined ✅")

    # 4) A message is sent — the trigger must ping our topic.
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
    print("[setup] message sent ✅")

    # 5) The ping must arrive on the socket.
    got = False
    deadline = time.time() + 25
    while time.time() < deadline:
        raw = ws.recv_frame()
        note(f"[ws<-] {raw}")
        if token in raw and room in raw:
            got = True
            break
    ws.close()
    evidence = "\n".join(FRAMES[-4:])
    if got:
        emit_annotation("Realtime probe OK", f"PING RECEIVED\n{evidence}")
        print(f"REALTIME_PING_OK topic={topic[:14]}… room={room[:12]}…")
        return
    emit_annotation("Realtime probe FAILED", f"NO PING\n{evidence}")
    raise AssertionError("no realtime ping received on the topic")


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:  # noqa: BLE001
        print(f"REALTIME_PROBE_FAILED: {exc}")
        emit_annotation("Realtime probe ERROR", f"{exc}\n" + "\n".join(FRAMES[-4:]))
        sys.exit(1)
