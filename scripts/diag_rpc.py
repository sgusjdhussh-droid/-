#!/usr/bin/env python3
"""Diagnostic: call every app-used Supabase RPC + storage exactly like the
Android app does (anon key REST) and report HTTP status + body snippet."""
import hashlib, json, secrets, urllib.error, urllib.request, uuid

BASE = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
ANON = ("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9."
        "eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InJ3eGZkdGxzbGx6ZGd4cnVqY3NiIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTE5MjEyOTgsImV4cCI6MjEwNzQ5NzI5OH0."
        "WHKZXHsKpA9EuizJFTivOHOQKgxETKzotkrmGceMN80")
H = {"apikey": ANON, "Authorization": f"Bearer {ANON}", "Content-Type": "application/json"}

results = []

def call(method, path, body=None, raw=None, extra=None):
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    headers = dict(H)
    if extra: headers.update(extra)
    req = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=25) as r:
            return r.status, r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")
    except Exception as e:
        return -1, f"{type(e).__name__}: {e}"

def rpc(name, body):
    st, txt = call("POST", f"/rest/v1/rpc/{name}", body)
    ok = ""
    try:
        o = json.loads(txt)
        ok = f" ok={o.get('ok')} err={o.get('error')}"
    except Exception:
        pass
    results.append(f"{name}: HTTP {st}{ok} :: {txt[:180]}")
    try:
        return json.loads(txt)
    except Exception:
        return {}

def ph(p): return hashlib.sha256(f"wesal:v3:phone:{p}".encode()).hexdigest()
def th(): return hashlib.sha256(f"wesal:v3:auth:{secrets.token_hex(32)}".encode()).hexdigest()

d = "".join(str(int(c, 16) % 10) for c in uuid.uuid4().hex[:8])
pa, pb = f"+2091{d}", f"+2092{d}"
ha, hb = ph(pa), ph(pb)
ta, tb = th(), th()
aa, ab = "diag_a_" + uuid.uuid4().hex[:8], "diag_b_" + uuid.uuid4().hex[:8]

rpc("wesal_register_phone", {"p_phone_hash": ha, "p_phone_display": pa, "p_display_name": "Diag A", "p_account_id": aa, "p_auth_token_hash": ta, "p_identity_pub_spki": "A"*120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
rpc("wesal_register_phone", {"p_phone_hash": hb, "p_phone_display": pb, "p_display_name": "Diag B", "p_account_id": ab, "p_auth_token_hash": tb, "p_identity_pub_spki": "B"*120, "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
opened = rpc("wesal_open_dm_by_phone", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_target_phone_hash": hb, "p_my_name_enc": "encA", "p_target_name_enc": "encB"})
room = opened.get("room_hash", "")
for t in ("text", "image", "voice", "sticker", "file"):
    rpc("wesal_send_message", {"p_room_hash": room, "p_device_id": aa, "p_client_msg_id": "diag_" + t + "_" + uuid.uuid4().hex[:6], "p_msg_type": t, "p_payload_enc": "iv:ct"})
rpc("wesal_sync", {"p_room_hash": room, "p_device_id": ab, "p_after_rev": 0, "p_mark_read_id": None, "p_is_typing": True, "p_is_recording": False, "p_display_name_enc": "encB", "p_passive": False, "p_limit": 150})
rpc("wesal_sync", {"p_room_hash": room, "p_device_id": ab, "p_after_rev": 0, "p_mark_read_id": None, "p_is_typing": None, "p_is_recording": None, "p_display_name_enc": None, "p_passive": True, "p_limit": 150})
rpc("wesal_check_unread", {"p_rooms": [{"room_hash": room, "after_id": 0}], "p_device_id": ab})
rpc("wesal_list_my_dms", {"p_phone_hash": ha, "p_auth_token_hash": ta})
rpc("wesal_list_my_groups", {"p_phone_hash": ha, "p_auth_token_hash": ta})
rpc("wesal_sync_contacts", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_contact_hashes": [hb]})
rpc("wesal_get_avatars", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_hashes": []})
rpc("wesal_set_avatar", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_avatar_b64": "aGVsbG8="})
rpc("wesal_get_avatars", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_hashes": [ha, hb]})
rpc("wesal_update_profile", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_display_name": "Diag A", "p_about": "hi", "p_pin_verifier_hash": None, "p_priv_backup_enc": None})
rpc("wesal_set_account_privacy", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_is_private": False})
rpc("wesal_set_privacy", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_hide_last_seen": False})
rpc("wesal_list_directory", {"p_phone_hash": ha, "p_auth_token_hash": ta, "p_limit": 50})
rpc("wesal_schedule_message", {"p_room_hash": room, "p_device_id": aa, "p_client_msg_id": "diag_sched_1", "p_msg_type": "text", "p_payload_enc": "iv:ct", "p_send_at_ms": 9999999999999})
rpc("wesal_cancel_scheduled", {"p_room_hash": room, "p_device_id": aa, "p_client_msg_id": "diag_sched_1"})
rpc("wesal_set_away", {"p_device_id": aa, "p_room_hash": room, "p_payload_enc": "iv:away"})
rpc("wesal_away_back", {"p_device_id": aa})
rpc("wesal_away_off", {"p_device_id": aa})
rpc("wesal_clear_chat", {"p_room_hash": room, "p_device_id": aa})

# Storage: upload/download/delete a tiny encrypted-file object like FileStorage
path = f"{room}/{uuid.uuid4()}.enc"
st, txt = call("POST", f"/storage/v1/object/wesal-files/{path}", raw=b"x" * 64, extra={"Content-Type": "application/octet-stream", "x-upsert": "false"})
results.append(f"storage_upload: HTTP {st} :: {txt[:180]}")
st, txt = call("GET", f"/storage/v1/object/wesal-files/{path}")
results.append(f"storage_download: HTTP {st} :: {txt[:80]}")
st, txt = call("DELETE", f"/storage/v1/object/wesal-files/{path}")
results.append(f"storage_delete: HTTP {st} :: {txt[:180]}")

# AI edge function with an empty-ish body
st, txt = call("POST", "/functions/v1/ai-chat", {"messages": [{"role": "user", "content": "ping"}]})
results.append(f"ai_chat_edge: HTTP {st} :: {txt[:180]}")

print("\n".join(results))
with open("/tmp/diag_summary.md", "w") as f:
    f.write("### RPC diagnostic (HTTP status per call)\n```text\n" + "\n".join(results) + "\n```\n")

# rerun after allow_file_message_type migration
