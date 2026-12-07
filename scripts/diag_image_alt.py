#!/usr/bin/env python3
"""Try alternative free image-generation providers (no Pollinations, no Gemini)."""
import base64, json, time, urllib.request, urllib.error

PROMPT = "a cute orange cat wearing sunglasses on the beach at sunset, digital art"


def req(method, url, body=None, headers=None, timeout=60, raw=False):
    data = json.dumps(body).encode() if body is not None else None
    h = {"User-Agent": "WesalDiag/1.0", "Content-Type": "application/json"}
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
            return e.code, {"raw": repr(payload[:200])}
    except Exception as e:
        return -1, {"exc": f"{type(e).__name__}: {e}"}


def is_img(data: bytes) -> bool:
    return data[:2] == b"\xff\xd8" or data[:4] == b"\x89PNG" or (data[:4] == b"RIFF" and data[8:12] == b"WEBP")


# --- A) Craiyon v3 ---
st, j = req("POST", "https://api.craiyon.com/v3", {"prompt": PROMPT}, timeout=180)
imgs = j.get("images") if isinstance(j, dict) else None
if imgs:
    data = base64.b64decode(imgs[0])
    print(f"craiyon: HTTP {st} bytes={len(data)} image={is_img(data)}")
else:
    print(f"craiyon: HTTP {st} resp={str(j)[:200]}")

# --- B) HuggingFace Space FLUX.1-schnell (Gradio queue) ---
st, j = req("POST", "https://black-forest-labs-flux-1-schnell.hf.space/gradio_api/queue/join",
            {"data": [PROMPT, 0, True, 1024, 1024, 4]}, timeout=30)
event = j.get("event_id") if isinstance(j, dict) else None
print(f"hf-space join: HTTP {st} event={event} resp={str(j)[:160]}")
if event:
    url = f"https://black-forest-labs-flux-1-schnell.hf.space/gradio_api/queue/data?session_hash={event}"
    try:
        r = urllib.request.Request(url, headers={"User-Agent": "WesalDiag/1.0"})
        with urllib.request.urlopen(r, timeout=180) as resp:
            found = None
            for line in resp:
                line = line.decode("utf-8", "ignore").strip()
                if line.startswith("data:"):
                    try:
                        payload = json.loads(line[5:])
                    except Exception:
                        continue
                    if payload.get("msg") == "process_completed":
                        out = (payload.get("output") or {}).get("data") or []
                        if out and isinstance(out[0], dict):
                            found = out[0].get("url") or out[0].get("path")
                        break
            print(f"hf-space completed file={str(found)[:120]}")
            if found:
                if found.startswith("/"):
                    found = "https://black-forest-labs-flux-1-schnell.hf.space/gradio_api/file=" + found
                st2, data = req("GET", found, timeout=60, raw=True)
                print(f"hf-space download: HTTP {st2} bytes={len(data) if isinstance(data,bytes) else 0} image={is_img(data) if isinstance(data,bytes) else False}")
    except Exception as e:
        print(f"hf-space stream error: {type(e).__name__}: {e}")

# --- C) AI Horde (anonymous) ---
st, j = req("POST", "https://stablehorde.net/api/v2/generate/async",
            {"prompt": PROMPT, "params": {"width": 512, "height": 512, "steps": 20, "n": 1},
             "models": ["stable_diffusion"], "nsfw": False, "trusted_workers": False},
            headers={"apikey": "0000000000"}, timeout=30)
gid = j.get("id") if isinstance(j, dict) else None
print(f"horde submit: HTTP {st} id={gid} resp={str(j)[:160]}")
if gid:
    deadline = time.time() + 420
    done = False
    while time.time() < deadline:
        time.sleep(10)
        st, j = req("GET", f"https://stablehorde.net/api/v2/generate/check/{gid}",
                    headers={"apikey": "0000000000"}, timeout=30)
        if isinstance(j, dict) and j.get("done"):
            done = True
            break
        print(f"horde check: done=False wait={j.get('wait_time') if isinstance(j,dict) else '?'} queue={j.get('queue_position') if isinstance(j,dict) else '?'}")
    print(f"horde done={done}")
    if done:
        st, j = req("GET", f"https://stablehorde.net/api/v2/generate/status/{gid}",
                    headers={"apikey": "0000000000"}, timeout=30)
        gens = j.get("generations") if isinstance(j, dict) else None
        if gens:
            img = gens[0].get("img", "") or ""
            print(f"SUMMARY horde_img_kind={'url' if img.startswith('http') else 'b64'} horde_img_head={img[:40]} horde_model={gens[0].get('model')}")
            try:
                if img.startswith("http"):
                    st3, data = req("GET", img, timeout=60, raw=True)
                else:
                    data = base64.b64decode(img)
                print(f"SUMMARY horde_image_bytes={len(data)} horde_image_ok={is_img(data)}")
            except Exception as e:
                print(f"SUMMARY horde_decode_error={type(e).__name__}: {e}")
        else:
            print(f"SUMMARY horde_status_resp={str(j)[:150]}")
