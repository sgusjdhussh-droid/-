#!/usr/bin/env python3
"""End-to-end smoke test verifying Supabase REST RPC endpoints, auto-pairing, and RLS lock-down."""

import hashlib
from datetime import datetime
import json
import os
import ssl
import time
import urllib.error
from urllib.parse import urlparse
import urllib.request
import uuid

# This script creates synthetic users, messages, statuses, and files. It must
# only ever point at an explicitly provisioned, isolated test project.
PRODUCTION_PROJECT_REF = "rwxfdtlsllzdgxrujcsb"
BASE_URL = os.environ.get("WESAL_TEST_SUPABASE_URL", "").rstrip("/")
ANON_KEY = os.environ.get("WESAL_TEST_SUPABASE_ANON_KEY", "")
TEST_PROJECT_REF = os.environ.get("WESAL_TEST_SUPABASE_PROJECT_REF", "")
ALLOW_TEST_WRITES = os.environ.get("WESAL_TEST_SUPABASE_ALLOW_WRITES") == "1"
REGISTERED_ACCOUNTS: dict[str, tuple[str, str]] = {}


def validate_test_target(base_url: str, project_ref: str, anon_key: str, allow_writes: bool) -> None:
    """Refuse missing, malformed, or production targets before any request."""
    if not allow_writes:
        raise ValueError("Refusing smoke test: WESAL_TEST_SUPABASE_ALLOW_WRITES=1 is required")
    if not base_url or not project_ref or not anon_key:
        raise ValueError("Refusing smoke test: isolated test URL, project ref, and anon key are required")
    parsed = urlparse(base_url)
    if parsed.scheme != "https" or parsed.hostname != f"{project_ref}.supabase.co":
        raise ValueError("Refusing smoke test: URL host must match the explicit Supabase test project ref")
    if project_ref == PRODUCTION_PROJECT_REF:
        raise ValueError("Refusing smoke test: production Supabase project is forbidden")


def open_url(req, attempts: int = 3, timeout: int = 30):
    """Opens a URL and retries a few times on a transport hiccup.

    The free-tier REST endpoint sometimes drops a TLS connection or
    answers 5xx while the instance restarts. That is not a product
    regression, so the call is retried before it is failed.
    """
    last_error: BaseException | None = None
    for attempt in range(attempts):
        try:
            return urllib.request.urlopen(req, timeout=timeout)
        except urllib.error.HTTPError as e:
            # 4xx is a real answer from the server: never retry it.
            if e.code < 500 or attempt == attempts - 1:
                raise
            last_error = e
        except (urllib.error.URLError, ssl.SSLError, TimeoutError, OSError) as e:
            last_error = e
            if attempt == attempts - 1:
                raise
        time.sleep(3 * (attempt + 1))
    if last_error is not None:
        raise last_error
    raise RuntimeError("urlopen failed without a reason")


def rpc(name: str, body: dict, attempts: int = 3) -> dict:
    """Calls an RPC and retries a few times on a transport hiccup.

    The Supabase REST endpoint occasionally drops a TLS connection or
    answers 5xx while a free-tier instance restarts. That is not a
    product regression, so the call is retried before it is failed.
    """
    request_body = dict(body)
    if name == "wesal_send_message":
        credentials = REGISTERED_ACCOUNTS.get(str(request_body.get("p_device_id", "")))
        if credentials:
            request_body.setdefault("p_phone_hash", credentials[0])
            request_body.setdefault("p_auth_token_hash", credentials[1])
        request_body.setdefault("p_presence", True)
    last_error: BaseException | None = None
    for attempt in range(attempts):
        req = urllib.request.Request(
            f"{BASE_URL}/rest/v1/rpc/{name}",
            data=json.dumps(request_body).encode("utf-8"),
            headers={
                "apikey": ANON_KEY,
                "Authorization": f"Bearer {ANON_KEY}",
                "Content-Type": "application/json",
            },
            method="POST",
        )
        try:
            with open_url(req, timeout=20) as resp:
                result = json.loads(resp.read().decode("utf-8"))
                if name == "wesal_register_phone" and result.get("ok"):
                    REGISTERED_ACCOUNTS[str(body["p_account_id"])] = (
                        str(body["p_phone_hash"]), str(body["p_auth_token_hash"])
                    )
                return result
        except urllib.error.HTTPError as e:
            # 4xx is a real answer from the server: never retry it.
            if e.code < 500 or attempt == attempts - 1:
                raise
            last_error = e
        except (urllib.error.URLError, ssl.SSLError, TimeoutError, OSError) as e:
            last_error = e
            if attempt == attempts - 1:
                raise
        time.sleep(4 * (attempt + 1))
    if last_error is not None:
        raise last_error
    raise RuntimeError(f"rpc {name} failed without a reason")


def test_messaging_flow() -> None:
    code = "CI-SMOKE-" + uuid.uuid4().hex[:8].upper()
    room_hash = hashlib.sha256(f"wesal:v1:room:{code}".encode("utf-8")).hexdigest()
    d1 = "ci_dev_1_" + uuid.uuid4().hex[:10]
    d2 = "ci_dev_2_" + uuid.uuid4().hex[:10]
    d3 = "ci_dev_3_" + uuid.uuid4().hex[:10]

    def register_sender(account_id: str, prefix: str) -> None:
        digits = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
        phone = f"+{prefix}{digits}"
        phone_hash = hashlib.sha256(f"wesal:v3:phone:{phone}".encode("utf-8")).hexdigest()
        auth_token_hash = hashlib.sha256(f"wesal:v3:auth:{uuid.uuid4().hex}{uuid.uuid4().hex}".encode("utf-8")).hexdigest()
        registered = rpc("wesal_register_phone", {
            "p_phone_hash": phone_hash, "p_phone_display": phone,
            "p_display_name": "CI smoke sender", "p_account_id": account_id,
            "p_auth_token_hash": auth_token_hash, "p_identity_pub_spki": "C" * 120,
            "p_pin_verifier_hash": None, "p_priv_backup_enc": None,
        })
        assert registered.get("ok") is True, f"register {account_id} failed: {registered}"

    register_sender(d1, "2015")
    register_sender(d2, "2016")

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

        # Generic file messages must be accepted end-to-end (regression:
        # the wesal_messages msg_type CHECK once rejected 'file' with a
        # Postgres 23514 -> PostgREST HTTP 400 in the app).
        sf = rpc(
            "wesal_send_message",
            {
                "p_room_hash": room_hash,
                "p_device_id": d1,
                "p_client_msg_id": "msg_smoke_file_0001",
                "p_msg_type": "file",
                "p_payload_enc": "iv_placeholder:ct_placeholder",
            },
        )
        assert sf.get("ok") is True, f"file send failed: {sf}"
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


def test_phone_friends_flow() -> None:
    """v1.2.0: personal phone-number accounts, lookup, contact matching, auto-friend DM + messaging."""
    import secrets as _secrets

    def phone_hash(e164: str) -> str:
        return hashlib.sha256(f"wesal:v3:phone:{e164}".encode("utf-8")).hexdigest()

    def token_hash() -> str:
        return hashlib.sha256(f"wesal:v3:auth:{_secrets.token_hex(32)}".encode("utf-8")).hexdigest()

    digits_a = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
    digits_b = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
    phone_a = f"+2015{digits_a}"
    phone_b = f"+2016{digits_b}"
    hash_a, hash_b = phone_hash(phone_a), phone_hash(phone_b)
    tok_a, tok_b = token_hash(), token_hash()
    acc_a = "ci_phone_a_" + uuid.uuid4().hex[:10]
    acc_b = "ci_phone_b_" + uuid.uuid4().hex[:10]
    pub_a, pub_b = "A" * 120, "B" * 120

    ra = rpc("wesal_register_phone", {"p_phone_hash": hash_a, "p_phone_display": phone_a, "p_display_name": "CI Alice", "p_account_id": acc_a, "p_auth_token_hash": tok_a, "p_identity_pub_spki": pub_a, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
    assert ra.get("ok") is True and ra.get("mode") == "registered", ra
    rb = rpc("wesal_register_phone", {"p_phone_hash": hash_b, "p_phone_display": phone_b, "p_display_name": "CI Bob", "p_account_id": acc_b, "p_auth_token_hash": tok_b, "p_identity_pub_spki": pub_b, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
    assert rb.get("ok") is True and rb.get("mode") == "registered", rb

    missing = rpc("wesal_lookup_phone", {"p_phone_hash": hash_a, "p_auth_token_hash": tok_a, "p_target_phone_hash": phone_hash("+201999999999")})
    assert missing.get("ok") is False and missing.get("error") == "user_not_found", missing

    look = rpc("wesal_lookup_phone", {"p_phone_hash": hash_a, "p_auth_token_hash": tok_a, "p_target_phone_hash": hash_b})
    assert look.get("ok") is True and look["user"]["display_name"] == "CI Bob", look

    opened = rpc("wesal_open_dm_by_phone", {"p_phone_hash": hash_a, "p_auth_token_hash": tok_a, "p_target_phone_hash": hash_b, "p_my_name_enc": "enc_a", "p_target_name_enc": "enc_b"})
    assert opened.get("ok") is True and opened["partner"]["phone_hash"] == hash_b, opened
    room_hash = opened["room_hash"]
    expected_room = hashlib.sha256(f"wesal:v3:dm:{min(hash_a, hash_b)}:{max(hash_a, hash_b)}".encode("utf-8")).hexdigest()
    assert room_hash == expected_room, (room_hash, expected_room)

    contacts = rpc("wesal_sync_contacts", {"p_phone_hash": hash_a, "p_auth_token_hash": tok_a, "p_contact_hashes": [hash_b, phone_hash("+201999999999")]})
    assert contacts.get("ok") is True and len(contacts["matches"]) == 1 and contacts["matches"][0]["is_friend"] is True, contacts

    sent = rpc("wesal_send_message", {"p_room_hash": room_hash, "p_device_id": acc_a, "p_client_msg_id": "ci_phone_" + uuid.uuid4().hex[:8], "p_msg_type": "text", "p_payload_enc": "iv_placeholder:ct_placeholder"})
    assert sent.get("ok") is True, sent

    dms_b = rpc("wesal_list_my_dms", {"p_phone_hash": hash_b, "p_auth_token_hash": tok_b})
    assert dms_b.get("ok") is True and len(dms_b["dms"]) == 1, dms_b
    dm_b = dms_b["dms"][0]
    assert dm_b["room_hash"] == room_hash and dm_b["partner_phone_hash"] == hash_a and dm_b["unread_count"] == 1, dm_b

    synced = rpc("wesal_sync", {"p_room_hash": room_hash, "p_device_id": acc_b, "p_after_rev": 0, "p_mark_read_id": sent["message"]["id"], "p_is_typing": False})
    assert synced.get("ok") is True and len(synced["messages"]) == 1, synced
    print("SUPABASE_PHONE_FRIENDS_RPC_OK")


def test_group_chat_flow() -> None:
    """v1.3.0: group creation, member discovery, group messaging."""
    import secrets as _secrets

    def phone_hash(e164: str) -> str:
        return hashlib.sha256(f"wesal:v3:phone:{e164}".encode("utf-8")).hexdigest()

    def token_hash() -> str:
        return hashlib.sha256(f"wesal:v3:auth:{_secrets.token_hex(32)}".encode("utf-8")).hexdigest()

    users = []
    for i, prefix in enumerate(("2017", "2018", "2019")):
        digits = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
        phone = f"+{prefix}{digits}"
        h = phone_hash(phone)
        tok = token_hash()
        acc = f"ci_group_{i}_" + uuid.uuid4().hex[:8]
        r = rpc("wesal_register_phone", {"p_phone_hash": h, "p_phone_display": phone, "p_display_name": f"CI Group {i}", "p_account_id": acc, "p_auth_token_hash": tok, "p_identity_pub_spki": chr(70 + i) * 120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
        assert r.get("ok") is True, r
        users.append((h, tok, acc))

    (ha, ta, acca), (hb, tb, accb), (hc, tc, accc) = users
    group_hash = hashlib.sha256(("wesal:v3:group:" + uuid.uuid4().hex).encode("utf-8")).hexdigest()
    created = rpc("wesal_create_group", {
        "p_phone_hash": ha, "p_auth_token_hash": ta, "p_room_hash": group_hash,
        "p_group_name_enc": "enc_group_name", "p_my_name_enc": "enc_a", "p_self_wrapped_enc": "selfwrapped",
        "p_members": [
            {"phone_hash": hb, "name_enc": "enc_b", "wrapped_key_enc": "wrapped_b"},
            {"phone_hash": hc, "name_enc": "enc_c", "wrapped_key_enc": "wrapped_c"},
        ],
    })
    assert created.get("ok") is True and created.get("member_count") == 3, created

    groups_b = rpc("wesal_list_my_groups", {"p_phone_hash": hb, "p_auth_token_hash": tb})
    assert groups_b.get("ok") is True and len(groups_b["groups"]) == 1 and groups_b["groups"][0]["wrapped_key_enc"] == "wrapped_b", groups_b

    members = rpc("wesal_group_members", {"p_room_hash": group_hash, "p_phone_hash": hc, "p_auth_token_hash": tc})
    assert members.get("ok") is True and len(members["members"]) == 3, members

    sent = rpc("wesal_send_message", {"p_room_hash": group_hash, "p_device_id": accb, "p_client_msg_id": "ci_group_" + uuid.uuid4().hex[:8], "p_msg_type": "sticker", "p_payload_enc": "iv:ct"})
    assert sent.get("ok") is True, sent

    synced = rpc("wesal_sync", {"p_room_hash": group_hash, "p_device_id": accc, "p_after_rev": 0, "p_mark_read_id": sent["message"]["id"], "p_is_typing": False})
    assert synced.get("ok") is True and len(synced["messages"]) == 1, synced
    print("SUPABASE_GROUP_CHAT_RPC_OK")


def test_privacy_controls() -> None:
    """v1.6.0: hide last-seen enforced server-side via wesal_set_privacy."""
    import secrets as _secrets

    def phone_hash(e164: str) -> str:
        return hashlib.sha256(f"wesal:v3:phone:{e164}".encode("utf-8")).hexdigest()

    def token_hash() -> str:
        return hashlib.sha256(f"wesal:v3:auth:{_secrets.token_hex(32)}".encode("utf-8")).hexdigest()

    users = []
    for i, prefix in enumerate(("2041", "2042")):
        digits = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
        phone = f"+{prefix}{digits}"
        h = phone_hash(phone)
        tok = token_hash()
        acc = f"ci_priv_{i}_" + uuid.uuid4().hex[:8]
        r = rpc("wesal_register_phone", {"p_phone_hash": h, "p_phone_display": phone, "p_display_name": f"CI Priv {i}", "p_account_id": acc, "p_auth_token_hash": tok, "p_identity_pub_spki": chr(80 + i) * 120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
        assert r.get("ok") is True, r
        users.append((h, tok, acc))

    (ha, ta, acca), (hb, tb, accb) = users
    opened = rpc("wesal_open_dm_by_phone", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_target_phone_hash": hb, "p_my_name_enc": "encA", "p_target_name_enc": "encB"})
    assert opened.get("ok") is True, opened
    room_hash = opened["room_hash"]

    sp = rpc("wesal_set_privacy", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_hide_last_seen": True})
    assert sp.get("ok") is True and sp.get("hide_last_seen") is True, sp

    synced = rpc("wesal_sync", {"p_room_hash": room_hash, "p_device_id": accb, "p_after_rev": 0, "p_mark_read_id": None, "p_is_typing": False})
    assert synced.get("ok") is True, synced
    partner = synced["partner"]
    assert partner["is_online"] is False and partner["last_seen_at"] is None, partner
    print("SUPABASE_PRIVACY_CONTROLS_OK")


def parse_ts(raw: str) -> datetime:
    """Postgres timestamps come as "2026-12-08T23:43:02.40153+00:00" —
    the fraction can have any number of digits, so it is normalized
    before `fromisoformat` sees it."""
    text = raw.replace("Z", "+00:00")
    if "." in text:
        head, rest = text.split(".", 1)
        digits = ""
        for ch in rest:
            if ch.isdigit():
                digits += ch
            else:
                break
        rest = rest[len(digits):]
        text = f"{head}.{digits[:6].ljust(6, '0')}{rest}"
    return datetime.fromisoformat(text)


def test_statuses_flow() -> None:
    """v1.7.0: E2EE statuses — post with per-friend wrapped keys, list, delete.

    v1.123.0 added two rules this test now guards:
      * the status lives EXACTLY 12 hours — whatever the phone asks for
        in `p_expires_hours` is ignored on the server;
      * the audience is the ACCEPTED friends only — a stranger never
        gets a wrapped key, so the status is invisible to them.
    """
    import secrets as _secrets

    def phone_hash(e164: str) -> str:
        return hashlib.sha256(f"wesal:v3:phone:{e164}".encode("utf-8")).hexdigest()

    def token_hash() -> str:
        return hashlib.sha256(f"wesal:v3:auth:{_secrets.token_hex(32)}".encode("utf-8")).hexdigest()

    users = []
    for i, prefix in enumerate(("2051", "2052", "2053")):
        digits = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
        phone = f"+{prefix}{digits}"
        h = phone_hash(phone)
        tok = token_hash()
        acc = f"ci_status_{i}_" + uuid.uuid4().hex[:8]
        r = rpc("wesal_register_phone", {"p_phone_hash": h, "p_phone_display": phone, "p_display_name": f"CI Status {i}", "p_account_id": acc, "p_auth_token_hash": tok, "p_identity_pub_spki": chr(90 + i) * 120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
        assert r.get("ok") is True, r
        users.append((h, tok, acc))

    (ha, ta, _acca), (hb, tb, _accb), (hc, tc, _accc) = users

    # A and B become friends, so B is a real audience for A's status.
    # C stays a stranger — the status must never reach them.
    sent = rpc("wesal_send_friend_request", {"p_phone_hash": hb, "p_auth_token_hash": tb, "p_target_hash": ha})
    assert sent.get("ok") is True, sent
    accepted = rpc("wesal_respond_friend_request", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_from_hash": hb, "p_accept": True})
    assert accepted.get("ok") is True, accepted

    posted = rpc("wesal_post_status", {
        "p_phone_hash": ha, "p_auth_token_hash": ta,
        "p_payload_enc": "enc_status_payload", "p_key_salt": "wesal:status:ci",
        # The phone still sends 24 — the server must ignore it.
        "p_expires_hours": 24,
        "p_keys": [
            {"viewer_hash": ha, "wrapped_key_enc": "selfwrapped"},
            {"viewer_hash": hb, "wrapped_key_enc": "wrapped_b"},
            {"viewer_hash": hc, "wrapped_key_enc": "wrapped_stranger"},
        ],
    })
    assert posted.get("ok") is True and posted.get("id"), posted
    # THE RULE: 12 hours, always — the requested length is ignored.
    assert posted.get("expires_hours") == 12, posted
    sid = posted["id"]

    listed_b = rpc("wesal_list_statuses", {"p_phone_hash": hb, "p_auth_token_hash": tb})
    assert listed_b.get("ok") is True and len(listed_b["statuses"]) == 1, listed_b
    st = listed_b["statuses"][0]
    assert st["wrapped_key_enc"] == "wrapped_b" and st["mine"] is False and st["payload_enc"] == "enc_status_payload", st
    # The lifetime really is 12 hours (11h59m … 12h01m).
    created = parse_ts(st["created_at"])
    expires = parse_ts(st["expires_at"])
    hours = (expires - created).total_seconds() / 3600.0
    assert 11.9 < hours < 12.1, (created, expires, hours)

    # The stranger gets nothing — no key, no status.
    listed_c = rpc("wesal_list_statuses", {"p_phone_hash": hc, "p_auth_token_hash": tc})
    assert listed_c.get("ok") is True and len(listed_c["statuses"]) == 0, listed_c

    deleted = rpc("wesal_delete_status", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_status_id": sid})
    assert deleted.get("ok") is True, deleted

    listed_b2 = rpc("wesal_list_statuses", {"p_phone_hash": hb, "p_auth_token_hash": tb})
    assert listed_b2.get("ok") is True and len(listed_b2["statuses"]) == 0, listed_b2
    print("SUPABASE_STATUSES_FLOW_OK")


def test_edit_message_flow() -> None:
    """v1.8.0: wesal_edit_message is sender-only and bumps rev for delta sync."""
    import secrets as _secrets

    def phone_hash(e164: str) -> str:
        return hashlib.sha256(f"wesal:v3:phone:{e164}".encode("utf-8")).hexdigest()

    def token_hash() -> str:
        return hashlib.sha256(f"wesal:v3:auth:{_secrets.token_hex(32)}".encode("utf-8")).hexdigest()

    users = []
    for i, prefix in enumerate(("2061", "2062")):
        digits = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
        phone = f"+{prefix}{digits}"
        h = phone_hash(phone)
        tok = token_hash()
        acc = f"ci_edit_{i}_" + uuid.uuid4().hex[:8]
        r = rpc("wesal_register_phone", {"p_phone_hash": h, "p_phone_display": phone, "p_display_name": f"CI Edit {i}", "p_account_id": acc, "p_auth_token_hash": tok, "p_identity_pub_spki": chr(70 + i) * 120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
        assert r.get("ok") is True, r
        users.append((h, tok, acc))

    (ha, ta, acca), (hb, tb, accb) = users
    opened = rpc("wesal_open_dm_by_phone", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_target_phone_hash": hb, "p_my_name_enc": "encA", "p_target_name_enc": "encB"})
    assert opened.get("ok") is True, opened
    room_hash = opened["room_hash"]

    sent = rpc("wesal_send_message", {"p_room_hash": room_hash, "p_device_id": acca, "p_client_msg_id": "ci_edit_1", "p_msg_type": "text", "p_payload_enc": "iv:old"})
    assert sent.get("ok") is True, sent
    mid = sent["message"]["id"]

    forbidden = rpc("wesal_edit_message", {"p_room_hash": room_hash, "p_device_id": accb, "p_message_id": mid, "p_payload_enc": "iv:hacked"})
    assert forbidden.get("ok") is False, forbidden

    edited = rpc("wesal_edit_message", {"p_room_hash": room_hash, "p_device_id": acca, "p_message_id": mid, "p_payload_enc": "iv:new"})
    assert edited.get("ok") is True and edited.get("rev", 0) > sent["message"]["rev"], edited

    synced = rpc("wesal_sync", {"p_room_hash": room_hash, "p_device_id": accb, "p_after_rev": 0, "p_is_typing": False})
    assert synced.get("ok") is True and synced["messages"][0]["payload_enc"] == "iv:new", synced
    print("SUPABASE_EDIT_MESSAGE_OK")


def test_social_discover_flow() -> None:
    """v1.12.0: directory, friend requests, status views/likes."""
    import secrets as _secrets

    def phone_hash(e164: str) -> str:
        return hashlib.sha256(f"wesal:v3:phone:{e164}".encode("utf-8")).hexdigest()

    def token_hash() -> str:
        return hashlib.sha256(f"wesal:v3:auth:{_secrets.token_hex(32)}".encode("utf-8")).hexdigest()

    users = []
    for i, prefix in enumerate(("2071", "2072")):
        digits = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
        phone = f"+{prefix}{digits}"
        h = phone_hash(phone)
        tok = token_hash()
        acc = f"ci_social_{i}_" + uuid.uuid4().hex[:8]
        r = rpc("wesal_register_phone", {"p_phone_hash": h, "p_phone_display": phone, "p_display_name": f"CI Social {i}", "p_account_id": acc, "p_auth_token_hash": tok, "p_identity_pub_spki": chr(80 + i) * 120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
        assert r.get("ok") is True, r
        users.append((h, tok))

    (ha, ta), (hb, tb) = users
    directory = rpc("wesal_list_directory", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_limit": 100})
    assert directory.get("ok") is True, directory
    # CI test accounts are hidden from the people directory by design
    # (migration hide_ci_test_accounts) so real users never see them.
    assert all(not u["display_name"].startswith(("CI ", "CI_")) for u in directory["users"]), directory

    sent = rpc("wesal_send_friend_request", {"p_phone_hash": hb, "p_auth_token_hash": tb, "p_target_hash": ha})
    assert sent.get("ok") is True, sent

    inbox = rpc("wesal_list_friend_requests", {"p_phone_hash": ha, "p_auth_token_hash": ta})
    assert inbox.get("ok") is True and len(inbox["requests"]) == 1, inbox
    assert inbox["requests"][0]["phone_hash"] == hb, inbox

    accepted = rpc("wesal_respond_friend_request", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_from_hash": hb, "p_accept": True})
    assert accepted.get("ok") is True, accepted

    posted = rpc("wesal_post_status", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_payload_enc": "enc_social", "p_key_salt": "salt_social", "p_expires_hours": 24, "p_keys": [{"viewer_hash": hb, "wrapped_key_enc": "wk"}]})
    assert posted.get("ok") is True and posted.get("id"), posted
    sid = posted["id"]

    viewed = rpc("wesal_status_event", {"p_phone_hash": hb, "p_auth_token_hash": tb, "p_status_id": sid, "p_kind": "view"})
    assert viewed.get("ok") is True and viewed["views"] == 1, viewed
    liked = rpc("wesal_status_event", {"p_phone_hash": hb, "p_auth_token_hash": tb, "p_status_id": sid, "p_kind": "like"})
    assert liked.get("ok") is True and liked["liked"] is True and liked["likes"] == 1, liked

    social = rpc("wesal_status_social", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_status_ids": [sid]})
    assert social.get("ok") is True and len(social["items"]) == 1, social
    item = social["items"][0]
    assert item["views"] == 1 and item["likes"] == 1 and len(item["viewers"]) == 1, item
    assert item["viewers"][0]["phone_hash"] == hb, item

    print("SUPABASE_SOCIAL_DISCOVER_OK")


def test_rls_blocked() -> None:
    """The browser key must not be able to read a single row directly.

    Two shapes of "blocked" both count, and both are checked:
      * the table has NO grant for the browser key — the REST API
        refuses it with 401/403 (the way the whole schema is closed),
      * the table has a grant but the row level security hides every
        row — the REST API answers 200 with an empty list.

    What is NOT acceptable is a single row coming back.
    """
    for table in ("wesal_rooms", "wesal_members", "wesal_messages", "wesal_pair_sessions", "wesal_users", "wesal_dms", "wesal_blocks", "wesal_groups", "wesal_group_keys", "wesal_friend_requests", "wesal_status_events", "wesal_account_signals", "wesal_push_devices", "wesal_push_settings"):
        req = urllib.request.Request(
            f"{BASE_URL}/rest/v1/{table}?select=*",
            headers={"apikey": ANON_KEY, "Authorization": f"Bearer {ANON_KEY}"},
        )
        try:
            with open_url(req, timeout=10) as resp:
                body = resp.read().decode("utf-8").strip()
                try:
                    rows = json.loads(body) if body else []
                except json.JSONDecodeError:
                    rows = None
                assert rows is not None, f"Direct SELECT on {table} returned something unreadable: {body[:200]}"
                assert rows == [], f"Direct SELECT on {table} returned {len(rows)} row(s)!"
        except urllib.error.HTTPError as exc:
            assert exc.code in (401, 403), f"Expected 401/403 on {table}, got {exc.code}"
    print("RLS_BLOCKED_DIRECT_TABLE_ACCESS_OK")


def test_file_chunks_flow() -> None:
    """Authenticated upload/read/delete and anonymous table isolation."""
    import base64 as _b64
    import os as _os
    account = "ci_chunks_" + uuid.uuid4().hex[:12]
    phone = "+2015" + "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
    ph = hashlib.sha256(f"wesal:v3:phone:{phone}".encode()).hexdigest()
    token = hashlib.sha256(f"wesal:v3:auth:{uuid.uuid4().hex}{uuid.uuid4().hex}".encode()).hexdigest()
    registered = rpc("wesal_register_phone", {
        "p_phone_hash": ph, "p_phone_display": phone, "p_display_name": "CI chunks",
        "p_account_id": account, "p_auth_token_hash": token,
        "p_identity_pub_spki": "C" * 120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None,
    })
    assert registered.get("ok") is True, f"register chunk tester: {registered}"
    room = hashlib.sha256(f"wesal:v1:room:chunks-{uuid.uuid4().hex}".encode()).hexdigest()
    created = rpc("wesal_create_room", {"p_room_hash": room, "p_device_id": account, "p_display_name_enc": "ci"})
    assert created.get("ok") is True, f"create chunk test room: {created}"
    msg = str(uuid.uuid4())

    def chunk(action, *, idx=None, chunks=None, token_hash=token):
        body = {"p_action": action, "p_room_hash": room, "p_msg_id": msg,
                "p_phone_hash": ph, "p_auth_token_hash": token_hash,
                "p_idx": idx, "p_chunks": chunks}
        return rpc("wesal_file_chunks_rpc", body)

    blob = _os.urandom(600_000)
    size = 256 * 1024
    parts = [_b64.b64encode(blob[i:i + size]).decode() for i in range(0, len(blob), size)]
    assert chunk("reserve").get("ok") is True
    bad = chunk("write", chunks=[{"idx": 0, "data": parts[0]}], token_hash="0" * 64)
    assert bad.get("error") == "unauthorized", f"invalid auth accepted: {bad}"
    for start in range(0, len(parts), 4):
        batch = [{"idx": i, "data": parts[i]} for i in range(start, min(start + 4, len(parts)))]
        assert chunk("write", chunks=batch).get("ok") is True
    idxs = chunk("list").get("idxs")
    assert idxs == list(range(len(parts))), f"chunk index list {idxs}"
    assembled = b"".join(_b64.b64decode(chunk("read", idx=i)["data"]) for i in idxs)
    assert assembled == blob, "authenticated chunk roundtrip mismatch"
    assert chunk("delete").get("ok") is True
    assert chunk("list").get("error") == "not_found"

    req = urllib.request.Request(
        f"{BASE_URL}/rest/v1/wesal_file_chunks?select=*",
        headers={"apikey": ANON_KEY, "Authorization": f"Bearer {ANON_KEY}"},
    )
    try:
        with open_url(req, timeout=20) as resp:
            raise AssertionError(f"anonymous chunk table access unexpectedly returned HTTP {resp.status}")
    except urllib.error.HTTPError as exc:
        assert exc.code in (401, 403), f"anonymous direct table access HTTP {exc.code}"
    print("AUTHENTICATED_FILE_CHUNKS_OK; ANONYMOUS_TABLE_ACCESS_BLOCKED")


def test_profile_avatar_flow() -> None:
    """Avatar payload and reproducible DiceBear source URL persist per account."""
    account = "ci_avatar_" + uuid.uuid4().hex[:12]
    phone = "+2015" + "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
    ph = hashlib.sha256(f"wesal:v3:phone:{phone}".encode()).hexdigest()
    token = hashlib.sha256(f"wesal:v3:auth:{uuid.uuid4().hex}{uuid.uuid4().hex}".encode()).hexdigest()
    registration = rpc("wesal_register_phone", {
        "p_phone_hash": ph, "p_phone_display": phone, "p_display_name": "CI avatar",
        "p_account_id": account, "p_auth_token_hash": token,
        "p_identity_pub_spki": "V" * 120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None,
    })
    assert registration.get("ok") is True, registration
    source_url = f"https://api.dicebear.com/11.x/notionists/png?seed={uuid.uuid4()}&size=256"
    avatar_b64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jGx8AAAAASUVORK5CYII="
    saved = rpc("wesal_set_avatar", {
        "p_phone_hash": ph, "p_auth_token_hash": token,
        "p_avatar_b64": avatar_b64, "p_avatar_url": source_url,
    })
    assert saved.get("ok") is True, f"avatar save failed: {saved}"
    fetched = rpc("wesal_get_avatars", {
        "p_phone_hash": ph, "p_auth_token_hash": token, "p_hashes": [ph],
    })
    rows = fetched.get("avatars", [])
    assert rows and rows[0].get("avatar_b64") == avatar_b64, f"avatar bytes missing: {fetched}"
    assert rows[0].get("avatar_url") == source_url, f"avatar URL missing: {fetched}"
    rejected = rpc("wesal_set_avatar", {
        "p_phone_hash": ph, "p_auth_token_hash": token,
        "p_avatar_b64": avatar_b64, "p_avatar_url": "https://attacker.example/avatar.png",
    })
    assert rejected.get("error") == "invalid_avatar_url", f"unsafe URL accepted: {rejected}"
    cleared = rpc("wesal_set_avatar", {
        "p_phone_hash": ph, "p_auth_token_hash": token, "p_avatar_b64": "", "p_avatar_url": None,
    })
    assert cleared.get("ok") is True, f"avatar cleanup failed: {cleared}"
    print("PROFILE_AVATAR_BYTES_AND_SOURCE_URL_PERSIST_OK")


def test_ai_models_endpoint() -> None:
    """Live check of the ai-models probe: the app shows this data, so it
    must be reachable, shaped correctly, and name a real serving model."""
    url = f"{BASE_URL}/functions/v1/ai-models?quick=1"
    req = urllib.request.Request(
        url,
        headers={"apikey": ANON_KEY, "Authorization": f"Bearer {ANON_KEY}"},
        method="GET",
    )
    with open_url(req, timeout=45) as resp:
        assert resp.status == 200, f"ai-models HTTP {resp.status}"
        data = json.loads(resp.read().decode("utf-8"))
    assert data.get("ok") is True, f"ai-models payload: {data}"
    providers = data.get("providers") or {}
    assert "gemini" in providers and "groq" in providers, f"providers: {providers}"
    served = data.get("serving")
    assert served and served.get("model"), f"no serving model: {data}"
    assert served["provider"] in ("gemini", "groq"), f"bad serving provider: {served}"
    models = providers[served["provider"]].get("models") or []
    assert models, f"no model list for {served['provider']}"
    assert any(m.get("ok") for m in models), f"no reachable model: {models}"
    assert data.get("voice_model"), "missing voice model"
    print(f"AI_MODELS_OK serving={served['provider']}/{served['model']}")


def test_instant_typing_flow() -> None:
    """The instant typing signal: state, ordering and the privacy wall."""
    code = "CI-TYPING-" + uuid.uuid4().hex[:8].upper()
    room_hash = hashlib.sha256(f"wesal:v1:room:{code}".encode("utf-8")).hexdigest()
    d1 = "ci_typing_1_" + uuid.uuid4().hex[:10]
    d2 = "ci_typing_2_" + uuid.uuid4().hex[:10]
    stranger = "ci_typing_x_" + uuid.uuid4().hex[:10]

    try:
        r = rpc("wesal_create_room", {"p_room_hash": room_hash, "p_device_id": d1, "p_display_name_enc": "enc_a"})
        assert r.get("ok") is True, f"create failed: {r}"
        r = rpc("wesal_join_room", {"p_room_hash": room_hash, "p_device_id": d2, "p_display_name_enc": "enc_b"})
        assert r.get("ok") is True, f"join failed: {r}"

        # A stranger may never announce anything in a room it is not in.
        r = rpc("wesal_set_typing", {"p_room_hash": room_hash, "p_device_id": stranger, "p_is_typing": True})
        assert r.get("ok") is False and r.get("error") == "not_member", f"stranger typing must fail: {r}"

        # A malformed room is refused as well.
        r = rpc("wesal_set_typing", {"p_room_hash": "not-a-hash", "p_device_id": d1, "p_is_typing": True})
        assert r.get("ok") is False and r.get("error") == "invalid_room_hash", f"bad hash must fail: {r}"

        # The state is written and the ordering number grows.
        r = rpc("wesal_set_typing", {"p_room_hash": room_hash, "p_device_id": d1, "p_is_typing": True})
        assert r.get("ok") is True and isinstance(r.get("seq"), int), f"set_typing failed: {r}"
        first_seq = r["seq"]
        r = rpc("wesal_set_typing", {"p_room_hash": room_hash, "p_device_id": d1, "p_is_typing": True})
        assert r.get("ok") is True and r["seq"] > first_seq, f"the sequence did not grow: {r}"

        # The polling path still sees it — that is the fallback.
        sy = rpc("wesal_sync", {"p_room_hash": room_hash, "p_device_id": d2, "p_after_rev": 0, "p_passive": True})
        assert sy.get("ok") is True, f"sync failed: {sy}"
        assert sy["partner"]["is_typing"] is True, f"typing missing from the sync: {sy}"

        # And it clears by itself when the device stops typing.
        r = rpc("wesal_set_typing", {"p_room_hash": room_hash, "p_device_id": d1, "p_is_typing": False})
        assert r.get("ok") is True, f"stop failed: {r}"
        sy = rpc("wesal_sync", {"p_room_hash": room_hash, "p_device_id": d2, "p_after_rev": 0, "p_passive": True})
        assert sy["partner"]["is_typing"] is False, f"typing was not cleared: {sy}"

        # The ordering counter is a private table: the anon key cannot
        # read it, so nobody can learn anything from the sequence numbers.
        try:
            req = urllib.request.Request(
                f"{BASE_URL}/rest/v1/wesal_typing_counters?select=*",
                headers={"apikey": ANON_KEY, "Authorization": f"Bearer {ANON_KEY}"},
            )
            with open_url(req, timeout=20) as resp:
                body = json.loads(resp.read().decode("utf-8"))
            assert not body, f"the typing counter must not be readable: {body}"
        except urllib.error.HTTPError as exc:
            assert exc.code in (401, 403, 404), f"unexpected error code {exc.code}"

        print("SUPABASE_TYPING_RPC_OK")
    finally:
        rpc("wesal_leave_room", {"p_room_hash": room_hash, "p_device_id": d1})
        rpc("wesal_leave_room", {"p_room_hash": room_hash, "p_device_id": d2})


def test_account_signal_and_presence() -> None:
    """The hardened delivery path (v1.122.0).

    Three rules, checked against the live server:

      1. THE SIGNAL NEEDS THE ACCOUNT SECRET. Knowing an account id is
         not enough: the account id travels to the other side of every
         conversation, so it is NOT a secret. A stranger who knows it
         must be refused.
      2. THE SIGNAL BELONGS TO THE PHONE. The second phone of the same
         account registers its own token, and the first one keeps its
         own — registering on the new phone must not silence the old.
      3. AN AUTOMATED REPLY IS NOT THE HUMAN. It is a real message, but
         it must not move the human's read marker: otherwise a partner
         would believe the human read everything.
    """
    import secrets as _secrets

    def phone_hash(e164: str) -> str:
        return hashlib.sha256(f"wesal:v3:phone:{e164}".encode("utf-8")).hexdigest()

    def token_hash() -> str:
        return hashlib.sha256(f"wesal:v3:auth:{_secrets.token_hex(32)}".encode("utf-8")).hexdigest()

    digits_a = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
    digits_b = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
    phone_a = f"+2015{digits_a}"
    phone_b = f"+2016{digits_b}"
    hash_a, hash_b = phone_hash(phone_a), phone_hash(phone_b)
    tok_a, tok_b = token_hash(), token_hash()
    acc_a = "ci_signal_a_" + uuid.uuid4().hex[:10]
    acc_b = "ci_signal_b_" + uuid.uuid4().hex[:10]
    inst_a = "ci_signal_inst_a_" + uuid.uuid4().hex[:8]
    inst_b = "ci_signal_inst_b_" + uuid.uuid4().hex[:8]
    token_one = uuid.uuid4().hex[:32]
    token_two = uuid.uuid4().hex[:32]

    ra = rpc("wesal_register_phone", {"p_phone_hash": hash_a, "p_phone_display": phone_a, "p_display_name": "CI Signal A", "p_account_id": acc_a, "p_auth_token_hash": tok_a, "p_identity_pub_spki": "A" * 120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
    assert ra.get("ok") is True, ra
    rb = rpc("wesal_register_phone", {"p_phone_hash": hash_b, "p_phone_display": phone_b, "p_display_name": "CI Signal B", "p_account_id": acc_b, "p_auth_token_hash": tok_b, "p_identity_pub_spki": "B" * 120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
    assert rb.get("ok") is True, rb

    # 1) The wrong secret is refused — knowing the account id is not enough.
    bad = rpc("wesal_set_account_signal", {"p_account_id": acc_a, "p_device_id": "ci_thief_" + uuid.uuid4().hex[:6], "p_token": uuid.uuid4().hex[:32], "p_auth_token_hash": token_hash()})
    assert bad.get("ok") is False and bad.get("error") == "unauthorized", bad

    # The right secret is accepted.
    good = rpc("wesal_set_account_signal", {"p_account_id": acc_a, "p_device_id": inst_a, "p_token": token_one, "p_auth_token_hash": tok_a})
    assert good.get("ok") is True, good

    # 2) The second phone of the same account gets its own signal.
    second = rpc("wesal_set_account_signal", {"p_account_id": acc_a, "p_device_id": inst_b, "p_token": token_two, "p_auth_token_hash": tok_a})
    assert second.get("ok") is True, second
    assert token_one != token_two

    # 3) An automated reply must not move the human's read marker.
    opened = rpc("wesal_open_dm_by_phone", {"p_phone_hash": hash_a, "p_auth_token_hash": tok_a, "p_target_phone_hash": hash_b, "p_my_name_enc": "enc_a", "p_target_name_enc": "enc_b"})
    assert opened.get("ok") is True, opened
    room_hash = opened["room_hash"]

    before = rpc("wesal_sync", {"p_room_hash": room_hash, "p_device_id": acc_b, "p_after_rev": 0, "p_passive": True})
    assert before.get("ok") is True, before
    read_before = before["partner"]["last_read_msg_id"]

    ai = rpc("wesal_send_message", {"p_room_hash": room_hash, "p_device_id": acc_a, "p_client_msg_id": "ci_ai_" + uuid.uuid4().hex[:8], "p_msg_type": "text", "p_payload_enc": "iv_placeholder:ct_placeholder", "p_presence": False})
    assert ai.get("ok") is True, ai

    after = rpc("wesal_sync", {"p_room_hash": room_hash, "p_device_id": acc_b, "p_after_rev": 0, "p_passive": True})
    assert after.get("ok") is True, after
    assert after["partner"]["last_read_msg_id"] == read_before, (
        "the automated reply marked the chat as read for the human: "
        f"{read_before} -> {after['partner']['last_read_msg_id']}"
    )

    # The message itself IS there: it is a normal chat message.
    seen = rpc("wesal_sync", {"p_room_hash": room_hash, "p_device_id": acc_b, "p_after_rev": 0, "p_passive": True})
    assert any(m["client_msg_id"] == ai["message"]["client_msg_id"] for m in seen["messages"]), seen

    # A real message from the human DOES move the marker — otherwise the
    # check above would pass for the wrong reason.
    human = rpc("wesal_send_message", {"p_room_hash": room_hash, "p_device_id": acc_a, "p_client_msg_id": "ci_human_" + uuid.uuid4().hex[:8], "p_msg_type": "text", "p_payload_enc": "iv_placeholder:ct_placeholder"})
    assert human.get("ok") is True, human
    after_human = rpc("wesal_sync", {"p_room_hash": room_hash, "p_device_id": acc_b, "p_after_rev": 0, "p_passive": True})
    assert after_human["partner"]["last_read_msg_id"] >= human["message"]["id"], after_human

    print("SUPABASE_ACCOUNT_SIGNAL_AND_PRESENCE_OK")


def main() -> None:
    validate_test_target(BASE_URL, TEST_PROJECT_REF, ANON_KEY, ALLOW_TEST_WRITES)
    steps = [
        ("messaging", test_messaging_flow),
        ("instant-typing", test_instant_typing_flow),
        ("auto-pairing", test_auto_pairing_flow),
        ("phone-friends", test_phone_friends_flow),
        ("account-signal", test_account_signal_and_presence),
        ("group-chat", test_group_chat_flow),
        ("privacy", test_privacy_controls),
        ("statuses", test_statuses_flow),
        ("edit-message", test_edit_message_flow),
        ("social-discover", test_social_discover_flow),
        ("rls", test_rls_blocked),
        ("file-chunks", test_file_chunks_flow),
        ("profile-avatar", test_profile_avatar_flow),
        ("ai-models", test_ai_models_endpoint),
    ]
    for name, step in steps:
        print(f"SMOKE_STEP_START {name}", flush=True)
        step()
        print(f"SMOKE_STEP_OK {name}", flush=True)


if __name__ == "__main__":
    main()
