#!/usr/bin/env python3
"""Handshake matrix: find the exact upgrade the Realtime server answers.

The official `websockets` client gets a `phx_reply`; the hand-written
client never does. This tries the plausible differences one by one:
query-parameter order, the documented `log_level` parameter, a
User-Agent, an ALPN `http/1.1` offer, the serializer version and the
topic prefix.
"""

import base64
import hashlib
import json
import os
import socket
import ssl
import sys
import time
import urllib.parse

BASE_URL = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
WS_HOST = "rwxfdtlsllzdgxrujcsb.supabase.co"
WS_PATH = "/realtime/v1/websocket"
ANON_KEY = (
    "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9."
    "eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InJ3eGZkdGxzbGx6ZGd4cnVqY3NiIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTE5MjEyOTgsImV4cCI6MjEwNzQ5NzI5OH0."
    "WHKZXHsKpA9EuizJFTivOHOQKgxETKzotkrmGceMN80"
)

JOIN_PAYLOAD = {
    "config": {
        "broadcast": {"ack": False, "self": False},
        "presence": {"key": "", "enabled": False},
        "postgres_changes": [],
        "private": False,
    }
}

RESULTS: list[str] = []


def note(line: str) -> None:
    print(line, flush=True)
    RESULTS.append(line)


class RawWs:
    def __init__(self, query: str, user_agent: str | None, alpn: list[str] | None):
        raw = socket.create_connection((WS_HOST, 443), timeout=20)
        ctx = ssl.create_default_context()
        if alpn:
            ctx.set_alpn_protocols(alpn)
        self.sock = ctx.wrap_socket(raw, server_hostname=WS_HOST)
        self.sock.settimeout(20)
        self.alpn = self.sock.selected_alpn_protocol()
        key = base64.b64encode(os.urandom(16)).decode()
        lines = [
            f"GET {WS_PATH}?{query} HTTP/1.1",
            f"Host: {WS_HOST}",
            "Upgrade: websocket",
            "Connection: Upgrade",
            f"Sec-WebSocket-Key: {key}",
            "Sec-WebSocket-Version: 13",
        ]
        if user_agent:
            lines.append(f"User-Agent: {user_agent}")
        lines.append("")
        lines.append("")
        self.sock.sendall("\r\n".join(lines).encode())
        buf = b""
        while b"\r\n\r\n" not in buf:
            chunk = self.sock.recv(4096)
            if not chunk:
                raise RuntimeError("closed during handshake")
            buf += chunk
        head, _, rest = buf.partition(b"\r\n\r\n")
        status = head.split(b"\r\n")[0].decode()
        if "101" not in status:
            raise RuntimeError(f"no upgrade: {status} | {head[:200]!r}")
        self.buf = rest

    def _read(self, n: int) -> bytes:
        while len(self.buf) < n:
            chunk = self.sock.recv(65536)
            if not chunk:
                raise RuntimeError("closed")
            self.buf += chunk
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def recv_frame(self) -> tuple[int, bytes]:
        b0, b1 = self._read(2)
        opcode = b0 & 0x0F
        length = b1 & 0x7F
        if length == 126:
            length = int.from_bytes(self._read(2), "big")
        elif length == 127:
            length = int.from_bytes(self._read(8), "big")
        masked = b1 & 0x80
        if masked:
            mask = self._read(4)
            data = bytearray(self._read(length))
            for i in range(len(data)):
                data[i] ^= mask[i % 4]
            data = bytes(data)
        else:
            data = self._read(length)
        return opcode, data

    def send_frame(self, opcode: int, payload: bytes) -> None:
        header = bytearray([0x80 | opcode])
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


def try_variant(name: str, query: str, user_agent: str | None, alpn: list[str] | None,
                topic_prefix: str, vsn_in_query: str) -> bool:
    import uuid

    token = uuid.uuid4().hex
    topic = f"{topic_prefix}nt:{token}"
    try:
        ws = RawWs(query, user_agent, alpn)
    except Exception as exc:  # noqa: BLE001
        note(f"[{name}] handshake failed: {exc}")
        return False
    try:
        ws.send_json(["1", "1", topic, "phx_join", JOIN_PAYLOAD])
        deadline = time.time() + 6
        got = ""
        while time.time() < deadline and not got:
            try:
                ws.sock.settimeout(max(0.5, deadline - time.time()))
                opcode, data = ws.recv_frame()
            except (socket.timeout, TimeoutError):
                break
            except RuntimeError as exc:
                note(f"[{name}] closed: {exc}")
                break
            text = data.decode("utf-8", "replace")
            note(f"[{name}] <- opcode={opcode} {text[:200]}")
            if "phx_reply" in text:
                got = text
        note(f"[{name}] alpn={ws.alpn} -> {'REPLY' if got else 'NO REPLY'}")
        return bool(got)
    finally:
        ws.close()


def main() -> None:
    key = ANON_KEY
    variants = [
        ("A vsn-first, no UA, no ALPN", f"vsn=1.0.0&apikey={key}", None, None, "realtime:", "1.0.0"),
        ("B apikey-first, no UA, no ALPN", f"apikey={key}&vsn=1.0.0", None, None, "realtime:", "1.0.0"),
        ("C documented URL + UA", f"apikey={key}&log_level=info&vsn=1.0.0",
         "Mozilla/5.0 (Linux; Android 14) Wesal/1.105.0", None, "realtime:", "1.0.0"),
        ("D apikey-first + ALPN http/1.1", f"apikey={key}&vsn=1.0.0", None, ["http/1.1"], "realtime:", "1.0.0"),
        ("E documented URL + UA + ALPN", f"apikey={key}&log_level=info&vsn=1.0.0",
         "Mozilla/5.0 (Linux; Android 14) Wesal/1.105.0", ["http/1.1"], "realtime:", "1.0.0"),
        ("F vsn=2.0.0 + ALPN", f"apikey={key}&vsn=2.0.0", None, ["http/1.1"], "realtime:", "2.0.0"),
        ("G no realtime: prefix", f"apikey={key}&vsn=1.0.0", None, ["http/1.1"], "", "1.0.0"),
        ("H vsn=1.0.0 last, ALPN, Origin", f"apikey={key}&vsn=1.0.0",
         "Mozilla/5.0 (Linux; Android 14) Wesal/1.105.0", ["http/1.1"], "realtime:", "1.0.0"),
    ]
    winners = []
    for name, query, ua, alpn, prefix, _vsn in variants:
        if try_variant(name, query, ua, alpn, prefix, _vsn):
            winners.append(name)
            break
    note(f"[matrix] winners: {winners}")
    body = "\n".join(RESULTS[-40:]).replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    print(f"::notice title=Handshake matrix::{body[:3800]}", flush=True)
    if not winners:
        print("::error title=Handshake matrix::no variant answered", flush=True)
        sys.exit(1)
    print(f"HANDSHAKE_VARIANT={winners[0]}", flush=True)


if __name__ == "__main__":
    main()
