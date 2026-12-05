#!/usr/bin/env python3
"""End-to-end smoke test verifying Supabase REST RPC endpoints, auto-pairing, and RLS lock-down."""

import hashlib
import json
import urllib.error
import urllib.request
import uuid

BASE_URL = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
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
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))


def test_messaging_flow() -> None:
    code = "CI-SMOKE-" + uuid.uuid4().hex[:8].upper()
    room_hash = hashlib.sha256(f"wesal:v1:room:{code}".encode("utf-8")).hexdigest()
    d1 = "ci_dev_1_" + uuid.uuid4().hex[:10]
    d2 = "ci_dev_2_" + uuid.uuid4().hex[:10]
    d3 = "ci_dev_3_" + uuid.uuid4().hex[:10]

    try:
        r = rpc("wesal_create_room", {"p_room_hash": room_hash, "p_device_id": d1, "p_display_name_enc": "enc_alice"})
        assert r.get("ok") is True and r.get("role") == 1, f"create failed: {r}"

        r = rpc("wesal_join_room", {"p_room_hash": room_hash, "p_device_id": d2, "p_display_name_enc": "enc_bob"})
        assert r.get("ok") is True and r.get("role") == 2, f"join2 failed: {r}"

        r = rpc("wesal_join_room", {"p_room_hash": room_hash, "p_device_id": d3, "p_display_name_enc": "enc_intruder"})
        assert r.get("ok") is False and r.get("error") == "room_full", f"join3 should fail: {r}"

        s = rpc(
            "wesal_send_message",
            {
                "p_room_hash": room_hash,
                "p_device_id": d1,
                "p_client_msg_id": "msg_smoke_0001",
                "p_msg_type": "text",
                "p_payload_enc": "iv_placeholder:ct_placeholder",
            },
        )
        assert s.get("ok") is True, f"send failed: {s}"
        msg_id = s["message"]["id"]
        msg_rev = s["message"]["rev"]

        un = rpc("wesal_check_unread", {"p_rooms": [{"room_hash": room_hash, "after_id": 0}], "p_device_id": d2})
        assert un.get("ok") is True and un["rooms"][0]["unread_count"] == 1, f"unread failed: {un}"

        sy = rpc(
            "wesal_sync",
            {
                "p_room_hash": room_hash,
                "p_device_id": d2,
                "p_after_rev": 0,
                "p_mark_read_id": msg_id,
                "p_is_typing": True,
            },
        )
        assert sy.get("ok") is True and len(sy["messages"]) == 1, f"sync failed: {sy}"

        rx = rpc("wesal_react_message", {"p_room_hash": room_hash, "p_device_id": d2, "p_message_id": msg_id, "p_emoji": "❤️"})
        assert rx.get("ok") is True, f"react failed: {rx}"

        delta = rpc("wesal_sync", {"p_room_hash": room_hash, "p_device_id": d1, "p_after_rev": msg_rev})
        assert delta.get("ok") is True and len(delta["messages"]) == 1, f"delta failed: {delta}"
        assert delta["partner"]["is_typing"] is True, f"typing missing: {delta}"
        assert delta["partner"]["last_read_msg_id"] == msg_id, f"read receipt missing: {delta}"

        dm = rpc("wesal_delete_message", {"p_room_hash": room_hash, "p_device_id": d1, "p_message_id": msg_id})
        assert dm.get("ok") is True, f"delete failed: {dm}"
        print("SUPABASE_MESSAGING_RPC_OK")
    finally:
        rpc("wesal_leave_room", {"p_room_hash": room_hash, "p_device_id": d1})
        rpc("wesal_leave_room", {"p_room_hash": room_hash, "p_device_id": d2})


def test_auto_pairing_flow() -> None:
    d1 = "ci_pair_1_" + uuid.uuid4().hex[:10]
    d2 = "ci_pair_2_" + uuid.uuid4().hex[:10]
    d3 = "ci_pair_3_" + uuid.uuid4().hex[:10]
    pub1 = "M" * 120
    pub2 = "N" * 120
    room_hash = hashlib.sha256(("ci-ecdh-" + uuid.uuid4().hex).encode("utf-8")).hexdigest()
    pin = str(100000 + (int(uuid.uuid4().hex[:6], 16) % 899999))  # 6-digit isolated CI pin

    try:
        # Host & join via PIN (isolated so we never collide with a real user waiting in the live lobby)
        r1 = rpc("wesal_pair_auto_heartbeat", {"p_device_id": d1, "p_name": "CI_Host", "p_pub_spki": pub1, "p_auto_knock": False, "p_pin_code": pin})
        assert r1.get("ok") is True and r1.get("mode") == "waiting", r1

        r2 = rpc("wesal_pair_join_pin", {"p_pin_code": pin, "p_guest_device_id": d2, "p_guest_name": "CI_Guest", "p_guest_pub_spki": pub2})
        assert r2.get("ok") is True and r2.get("host_name") == "CI_Host", r2

        r3 = rpc("wesal_pair_auto_heartbeat", {"p_device_id": d1, "p_name": "CI_Host", "p_pub_spki": pub1, "p_auto_knock": False, "p_pin_code": pin})
        assert r3.get("ok") is True and r3.get("mode") == "incoming_knock" and r3.get("guest_pub_spki") == pub2, r3
        pair_id = r3["pair_id"]

        r4 = rpc("wesal_pair_approve", {"p_pair_id": pair_id, "p_host_device_id": d1, "p_room_hash": room_hash, "p_host_name_enc": "enc_h", "p_guest_name_enc": "enc_g"})
        assert r4.get("ok") is True, r4

        # 3rd intruder MUST be blocked immediately after approve
        rj = rpc("wesal_join_room", {"p_room_hash": room_hash, "p_device_id": d3, "p_display_name_enc": "enc_bad"})
        assert rj.get("ok") is False and rj.get("error") == "room_full", rj

        r5 = rpc("wesal_pair_auto_heartbeat", {"p_device_id": d2, "p_name": "CI_Guest", "p_pub_spki": pub2, "p_auto_knock": False})
        assert r5.get("ok") is True and r5.get("mode") == "approved_guest" and r5.get("room_hash") == room_hash and r5.get("host_pub_spki") == pub1, r5

        rc = rpc("wesal_pair_consume", {"p_pair_id": pair_id, "p_guest_device_id": d2})
        assert rc.get("ok") is True, rc
        print("SUPABASE_AUTO_PAIRING_RPC_OK")
    finally:
        rpc("wesal_pair_cancel", {"p_device_id": d1})
        rpc("wesal_pair_cancel", {"p_device_id": d2})
        rpc("wesal_leave_room", {"p_room_hash": room_hash, "p_device_id": d1})
        rpc("wesal_leave_room", {"p_room_hash": room_hash, "p_device_id": d2})


def test_rls_blocked() -> None:
    for table in ("wesal_rooms", "wesal_members", "wesal_messages", "wesal_pair_sessions"):
        req = urllib.request.Request(
            f"{BASE_URL}/rest/v1/{table}?select=*",
            headers={"apikey": ANON_KEY, "Authorization": f"Bearer {ANON_KEY}"},
        )
        try:
            urllib.request.urlopen(req, timeout=10)
            raise AssertionError(f"Direct SELECT on {table} should be blocked!")
        except urllib.error.HTTPError as exc:
            assert exc.code in (401, 403), f"Expected 401/403 on {table}, got {exc.code}"
    print("RLS_BLOCKED_DIRECT_TABLE_ACCESS_OK")


def main() -> None:
    test_messaging_flow()
    test_auto_pairing_flow()
    test_rls_blocked()


if __name__ == "__main__":
    main()
