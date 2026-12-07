#!/usr/bin/env python3
"""Final self-verification of v1.53.1 methods, exactly as the app uses them:
1) AI Horde async image generation (submit -> poll -> download).
2) File chunks roundtrip: 3 MB blob, 256KB chunks, POSTed in batches of 4.
"""
import base64, json, os, re, time, urllib.request, urllib.error, uuid

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
cfg = open(os.path.join(root, "android/app/src/main/java/com/wesal/chat/AppConfig.kt")).read()
ANON = re.search(r'eyJ[A-Za-z0-9_\-\.]+', cfg).group(0)
BASE = "https://rwxfdtlsllzdgxrujcsb.supabase.co"


def req(method, url, body=None, headers=None, timeout=60, raw=False):
    data = json.dumps(body).encode() if body is not None else None
    h = {"User-Agent": "WesalVerify/1.0", "Content-Type": "application/json"}
    if headers:
        h.update(headers)
    r = urllib.request.Request(url, data=data, method=method, headers=h)
    try:
        with urllib.request.urlopen(r, timeout=timeout) as resp:
            payload = resp.read()
            return resp.status, payload if raw else json.loads(payload or b"{}")
    except urllib.error.HTTPError as e:
        payload = e.read()
        try:
            return e.code, payload if raw else json.loads(payload or b"{}")
        except Exception:
            return e.code, {"raw": repr(payload[:150])}
    except Exception as e:
        return -1, {"exc": f"{type(e).__name__}: {e}"}


def is_img(d: bytes) -> bool:
    return d[:2] == b"\xff\xd8" or d[:4] == b"\x89PNG" or (d[:4] == b"RIFF" and d[8:12] == b"WEBP")


results = []

# ---- 1) Horde image generation, app-identical flow ----
HH = {"apikey": "0000000000", "Client-Agent": "WesalApp:1.53:android"}
st, j = req("POST", "https://stablehorde.net/api/v2/generate/async",
            {"prompt": "a red sports car in Cairo city at night, neon lights, digital art",
             "params": {"width": 512, "height": 512, "steps": 20, "n": 1},
             "models": ["stable_diffusion"], "nsfw": False, "censor_nsfw": True,
             "trusted_workers": False}, headers=HH, timeout=30)
gid = j.get("id") if isinstance(j, dict) else None
results.append(f"VERIFY horde_submit HTTP {st} id_ok={bool(gid)}")
done = False
if gid:
    deadline = time.time() + 175
    while time.time() < deadline:
        time.sleep(5)
        st, j = req("GET", f"https://stablehorde.net/api/v2/generate/check/{gid}", headers=HH, timeout=30)
        if isinstance(j, dict) and j.get("faulted"):
            break
        if isinstance(j, dict) and j.get("done"):
            done = True
            break
if done:
    st, j = req("GET", f"https://stablehorde.net/api/v2/generate/status/{gid}", headers=HH, timeout=30)
    gens = j.get("generations") if isinstance(j, dict) else None
    img = (gens[0].get("img") or "") if gens else ""
    try:
        if img.startswith("http"):
            st2, data = req("GET", img, timeout=60, raw=True)
        else:
            data = base64.b64decode(img)
        results.append(f"VERIFY horde_image bytes={len(data)} valid_image={is_img(data)}")
    except Exception as e:
        results.append(f"VERIFY horde_image error={type(e).__name__}: {e}")
else:
    results.append("VERIFY horde_image NOT_DONE_IN_175S")

# ---- 2) Chunk roundtrip 3MB in batches of 4 (app-identical) ----
H = {"apikey": ANON, "Authorization": "Bearer " + ANON, "Content-Type": "application/json"}
room = "c" * 64
msg = str(uuid.uuid4())
blob = os.urandom(3 * 1024 * 1024)
CH = 256 * 1024
rows = [{"room_hash": room, "msg_id": msg, "idx": i // CH,
         "data": base64.b64encode(blob[i:i + CH]).decode()} for i in range(0, len(blob), CH)]
ok = True
for k in range(0, len(rows), 4):
    st, _ = req("POST", BASE + "/rest/v1/wesal_file_chunks", rows[k:k + 4],
                {**H, "Prefer": "resolution=merge-duplicates"}, timeout=60)
    if st not in (200, 201):
        ok = False
        results.append(f"VERIFY chunks batch_at={k} HTTP {st}")
        break
q = f"?room_hash=eq.{room}&msg_id=eq.{msg}&select=data&order=idx.asc"
st, got_rows = req("GET", BASE + "/rest/v1/wesal_file_chunks" + q, headers=H, timeout=60)
try:
    got = b"".join(base64.b64decode(r["data"]) for r in got_rows)
    results.append(f"VERIFY chunks_3mb upload_ok={ok} rows={len(got_rows)} identical={got == blob}")
except Exception as e:
    results.append(f"VERIFY chunks read error={type(e).__name__}: {e}")
st, _ = req("DELETE", BASE + "/rest/v1/wesal_file_chunks" + q, headers=H, timeout=30)
results.append(f"VERIFY chunks cleanup HTTP {st}")

for line in results:
    print(line)
