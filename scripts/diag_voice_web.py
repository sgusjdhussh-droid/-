#!/usr/bin/env python3
"""One-off live diag: wesal-voice TTS (3 model voices) + web-search endpoints."""
import base64
import html
import json
import re
import urllib.parse
import urllib.request

BASE = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
smoke = open("scripts/smoke_test_supabase.py").read()
KEY = "".join(re.findall(r'"([A-Za-z0-9_.\-]+)"', smoke.split("ANON_KEY = (")[1].split(")")[0]))
H = {"apikey": KEY, "Authorization": f"Bearer {KEY}", "Content-Type": "application/json"}
UA = {"User-Agent": "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"}


def post_fn(slug, body, timeout=60):
    req = urllib.request.Request(f"{BASE}/functions/v1/{slug}", data=json.dumps(body).encode(), headers=H, method="POST")
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read())


# 1) three real model voices, Egyptian text
sizes = {}
for voice in ("natural", "female", "male"):
    out = post_fn("wesal-voice", {"text": "أهلاً بيك يا صاحبي، أنا صاحبك الذكي في وصال.", "voice": voice})
    raw = base64.b64decode(out.get("audio_b64") or "")
    assert len(raw) > 5000 and raw[:4] == b"RIFF", f"{voice}: bad wav {len(raw)} {out}"
    sizes[voice] = (len(raw), out.get("voice"), out.get("model"))
    print(f"::notice::VOICE_{voice.upper()}_OK bytes={len(raw)} gemini_voice={out.get('voice')} model={out.get('model')}")

# 2) DuckDuckGo HTML search (primary, mirrors the app parser)
q = urllib.parse.quote("سعر الذهب اليوم في مصر")
req = urllib.request.Request(f"https://html.duckduckgo.com/html/?q={q}", headers=UA)
with urllib.request.urlopen(req, timeout=25) as r:
    ddg_html = r.read().decode("utf-8", "ignore")
titles = re.findall(r'class="result__a"[^>]*>(.*?)</a>', ddg_html, re.S)
snips = re.findall(r'class="result__snippet"[^>]*>(.*?)</a>', ddg_html, re.S)
clean = lambda x: html.unescape(re.sub(r"<[^>]+>", "", x)).strip()
print(f"::notice::DDG titles={len(titles)} snippets={len(snips)} first={clean(titles[0])[:60] if titles else '-'}")
assert len(titles) >= 3, "DDG parse failed"

# 3) Bing fallback shape
req = urllib.request.Request(f"https://www.bing.com/search?q={q}&setlang=ar", headers=UA)
with urllib.request.urlopen(req, timeout=25) as r:
    bing_html = r.read().decode("utf-8", "ignore")
blocks = re.findall(r'class="b_algo"', bing_html)
print(f"::notice::BING blocks={len(blocks)}")
assert len(blocks) >= 3, "Bing parse failed"

print("VOICE_WEB_ALL_OK")
