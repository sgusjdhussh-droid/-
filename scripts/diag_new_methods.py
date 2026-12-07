#!/usr/bin/env python3
"""Live diagnostics: (1) ai-image edge function, (2) DB chunk file roundtrip."""
import base64, json, os, re, urllib.request, uuid

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
cfg = open(os.path.join(root, "android/app/src/main/java/com/wesal/chat/AppConfig.kt")).read()
key = re.search(r'eyJ[A-Za-z0-9_\-\.]+', cfg).group(0)
BASE = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
H = {"apikey": key, "Authorization": "Bearer " + key, "Content-Type": "application/json"}


def call(method, url, body=None, headers=None, timeout=120):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers=headers or H)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()


# 1) Image generation via Gemini on our own server function
st, raw = call("POST", BASE + "/functions/v1/ai-image",
               {"prompt": "a cute orange cat wearing sunglasses on the beach at sunset, digital art"})
print(f"ai-image HTTP {st}")
try:
    j = json.loads(raw)
    b64 = j.get("image_b64", "")
    data = base64.b64decode(b64) if b64 else b""
    is_img = data[:2] == b"\xff\xd8" or data[:4] == b"\x89PNG" or data[:4] == b"RIFF"
    print(f"ai-image provider={j.get('provider')} mime={j.get('image_mime')} bytes={len(data)} image={is_img} err={str(j.get('error'))[:80]} details={str(j.get('details'))[:200]}")
except Exception as e:
    print(f"ai-image parse error {e}: {raw[:200]!r}")

# 2) File chunks roundtrip through Postgres REST (no Storage involved)
room = "a" * 64
msg = str(uuid.uuid4())
blob = os.urandom(700_000)  # ~3 chunks of 256KB
CH = 256 * 1024
rows = [{"room_hash": room, "msg_id": msg, "idx": i // CH,
         "data": base64.b64encode(blob[i:i + CH]).decode()} for i in range(0, len(blob), CH)]
st, raw = call("POST", BASE + "/rest/v1/wesal_file_chunks", rows,
               {**H, "Prefer": "resolution=merge-duplicates"})
print(f"chunks insert HTTP {st} rows={len(rows)} resp={raw[:120]!r}")
q = f"?room_hash=eq.{room}&msg_id=eq.{msg}&select=data&order=idx.asc"
st, raw = call("GET", BASE + "/rest/v1/wesal_file_chunks" + q)
try:
    got = b"".join(base64.b64decode(r["data"]) for r in json.loads(raw))
    print(f"chunks read HTTP {st} bytes={len(got)} identical={got == blob}")
except Exception as e:
    print(f"chunks read error {e}: {raw[:200]!r}")
st, raw = call("DELETE", BASE + "/rest/v1/wesal_file_chunks" + f"?room_hash=eq.{room}&msg_id=eq.{msg}")
print(f"chunks delete HTTP {st}")
