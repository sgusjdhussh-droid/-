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
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return json.loads(r.read())
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "ignore")[:300]
        print(f"::notice::HTTP_{e.code} {slug}: {detail}")
        raise


# 1) three real model voices, Egyptian text
sizes = {}
voice_failures = []
for voice in ("natural", "female", "male"):
    try:
        out = post_fn("wesal-voice", {"text": "أهلاً بيك يا صاحبي، أنا صاحبك الذكي في وصال.", "voice": voice})
        raw = base64.b64decode(out.get("audio_b64") or "")
        is_audio = raw[:4] == b"RIFF" or raw[:3] == b"ID3" or (len(raw) > 2 and raw[0] == 0xFF and (raw[1] & 0xE0) == 0xE0)
        assert len(raw) > 3000 and is_audio, f"{voice}: bad audio {len(raw)} {str(out)[:200]}"
        sizes[voice] = (len(raw), out.get("voice"), out.get("model"))
        print(f"::notice::VOICE_{voice.upper()}_OK bytes={len(raw)} gemini_voice={out.get('voice')} model={out.get('model')}")
    except Exception as e:
        voice_failures.append(voice)
        print(f"::notice::VOICE_{voice.upper()}_FAIL {type(e).__name__}: {str(e)[:200]}")

# 2) DuckDuckGo HTML search (primary, mirrors the app parser)
q = urllib.parse.quote("سعر الذهب اليوم في مصر")
req = urllib.request.Request(f"https://html.duckduckgo.com/html/?q={q}", headers=UA)
try:
    with urllib.request.urlopen(req, timeout=25) as r:
        ddg_html = r.read().decode("utf-8", "ignore")
except Exception as e:
    print(f"::notice::DDG_FETCH_FAIL {type(e).__name__}: {str(e)[:160]}")
    ddg_html = ""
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

assert not voice_failures, f"voices failed: {voice_failures}"
print("VOICE_WEB_ALL_OK")
