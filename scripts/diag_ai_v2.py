#!/usr/bin/env python3
"""Test: (1) server AI turns an Arabic image description into a detailed
English prompt; (2) AI Horde img2img edits a source image; (3) the edited /
generated result is a valid image different from the source."""
import base64, json, os, re, struct, time, urllib.request, urllib.error, zlib

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
cfg = open(os.path.join(root, "android/app/src/main/java/com/wesal/chat/AppConfig.kt")).read()
ANON = re.search(r'eyJ[A-Za-z0-9_\-\.]+', cfg).group(0)
BASE = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
HH = {"apikey": "0000000000", "Client-Agent": "WesalApp:1.56:android"}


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
            return e.code, {"raw": repr(payload[:150])}
    except Exception as e:
        return -1, {"exc": f"{type(e).__name__}: {e}"}


def is_img(d: bytes) -> bool:
    return d[:2] == b"\xff\xd8" or d[:4] == b"\x89PNG" or (d[:4] == b"RIFF" and d[8:12] == b"WEBP")


# ---------- 1) Arabic -> detailed English image prompt via ai-chat ----------
ar_desc = "قطة برتقالية لابسة نضارة شمس قاعدة على شاطئ البحر وقت الغروب"
instr = ("Convert the following Arabic image description into ONE detailed English prompt for an "
         "image-generation model. Include subject, clothing, setting, lighting, style "
         "(digital art, high detail). Reply with the English prompt ONLY, no quotes, no explanation.\n"
         "Description: " + ar_desc)
st, j = req("POST", BASE + "/functions/v1/ai-chat",
            {"messages": [{"role": "user", "content": instr}]},
            {"apikey": ANON, "Authorization": "Bearer " + ANON}, timeout=60)
enhanced = (j.get("answer") or "").strip() if isinstance(j, dict) else ""
print(f"AI enhance HTTP {st} provider={j.get('provider') if isinstance(j, dict) else '?'}")
print(f"AI enhanced_prompt={enhanced[:180]}")
prompt_ok = len(enhanced) > 25 and "cat" in enhanced.lower()
print(f"AI prompt_ok={prompt_ok}")


def horde_wait(gid, deadline_s=175):
    deadline = time.time() + deadline_s
    while time.time() < deadline:
        time.sleep(5)
        st, j = req("GET", f"https://stablehorde.net/api/v2/generate/check/{gid}", headers=HH, timeout=30)
        if isinstance(j, dict) and j.get("faulted"):
            return False
        if isinstance(j, dict) and j.get("done"):
            return True
    return False


def horde_image(gid):
    st, j = req("GET", f"https://stablehorde.net/api/v2/generate/status/{gid}", headers=HH, timeout=30)
    gens = j.get("generations") if isinstance(j, dict) else None
    img = (gens[0].get("img") or "") if gens else ""
    if img.startswith("http"):
        st2, data = req("GET", img, timeout=60, raw=True)
        return data
    return base64.b64decode(img) if img else b""


# ---------- 2) txt2img from the enhanced prompt ----------
if prompt_ok:
    st, j = req("POST", "https://stablehorde.net/api/v2/generate/async",
                {"prompt": enhanced, "params": {"width": 512, "height": 512, "steps": 20, "n": 1},
                 "models": ["stable_diffusion"], "nsfw": False, "censor_nsfw": True,
                 "trusted_workers": False}, headers=HH, timeout=30)
    gid = j.get("id") if isinstance(j, dict) else None
    if gid and horde_wait(gid):
        data = horde_image(gid)
        print(f"AI txt2img bytes={len(data)} valid={is_img(data)}")
    else:
        print("AI txt2img NOT_DONE")

# ---------- 3) img2img edit: solid blue PNG -> 'red sports car' edit ----------
def solid_png(size, rgb):
    def chunk(typ, data):
        c = struct.pack(">I", len(data)) + typ + data
        return c + struct.pack(">I", zlib.crc32(typ + data) & 0xffffffff)
    ihdr = struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0)
    raw = b"".join(b"\x00" + bytes(rgb) * size for _ in range(size))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr)
            + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


src = solid_png(512, (30, 30, 220))
st, j = req("POST", "https://stablehorde.net/api/v2/generate/async",
            {"prompt": "a shiny red sports car on a Cairo city, photorealistic",
             "params": {"width": 512, "height": 512, "steps": 20, "n": 1,
                        "denoising_strength": 0.75},
             "models": ["stable_diffusion"], "nsfw": False, "censor_nsfw": True,
             "trusted_workers": False,
             "source_image": base64.b64encode(src).decode(),
             "source_processing": "img2img"}, headers=HH, timeout=30)
gid = j.get("id") if isinstance(j, dict) else None
print(f"AI img2img submit HTTP {st} id_ok={bool(gid)} err={str(j)[:120] if not gid else ''}")
if gid and horde_wait(gid):
    data = horde_image(gid)
    print(f"AI img2img bytes={len(data)} valid={is_img(data)} differs_from_source={data != src}")
else:
    print("AI img2img NOT_DONE")
