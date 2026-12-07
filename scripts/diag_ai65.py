#!/usr/bin/env python3
"""One-off live diag for the v1.65 'big AI': free chat, link-giving, TTS voice."""
import base64
import json
import re
import urllib.request

BASE = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
smoke = open("scripts/smoke_test_supabase.py").read()
KEY = "".join(re.findall(r'"([A-Za-z0-9_.\-]+)"', smoke.split("ANON_KEY = (")[1].split(")")[0]))
H = {"apikey": KEY, "Authorization": f"Bearer {KEY}", "Content-Type": "application/json"}

SYSTEM = (
    "أنت نموذج ذكاء اصطناعي كبير ومتعدد القدرات، جاوب على أي سؤال بأقصى دقة، "
    "وبنفس لغة المستخدم ولهجته. لو إجابتك محتاجة مصادر اديله روابط كاملة حقيقية (https://...)."
)


def post(body, timeout=60):
    req = urllib.request.Request(
        f"{BASE}/functions/v1/ai-chat",
        data=json.dumps(body).encode(),
        headers=H,
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read())


def chat(text):
    out = post({"messages": [
        {"role": "system", "content": SYSTEM},
        {"role": "user", "content": text},
    ]})
    ans = (out.get("answer") or "").strip()
    assert ans, f"empty answer: {out}"
    return ans, out.get("provider", "?")


# 1) free big-model behaviour: reasoning + code, in Egyptian dialect
ans, prov = chat("بالمصري كده: لو معايا ٣ صناديق في كل صندوق ٤ أكياس في كل كيس ٥ بلية، معايا كام بلية؟ وبعدين اكتبلي دالة بايثون تجمع ليستة أرقام.")
assert "60" in ans.replace("٦٠", "60"), ans[:200]
assert "def " in ans or "sum(" in ans, ans[:200]
print(f"::notice::CHAT_OK provider={prov} len={len(ans)}")

# 2) it gives real links when sources matter
ans, prov = chat("عايز أتعلم برمجة بايثون من مصادر رسمية، اديني روابط.")
links = re.findall(r"https://[^\s)\"']+", ans)
assert links, ans[:300]
print(f"::notice::LINKS_OK provider={prov} links={links[:3]}")

# 3) link-reading contract: content pasted by the app is used, not hallucinated
ans, prov = chat(
    "اقرا ده وجاوب: [محتوى الرابط] شركة وصال أعلنت إن إصدار 1.65 نزل يوم 7 ديسمبر وفيه ويدجت جديد. سؤالي: إصدار كام نزل وإيه الجديد؟"
)
assert "1.65" in ans and ("ويدجت" in ans or "widget" in ans.lower()), ans[:300]
print(f"::notice::LINKREAD_OK provider={prov}")

# 4) model voice for calls (TTS)
try:
    out = post({"tts_text": "أهلاً بيك في وصال، أنا صاحبك الذكي."}, timeout=45)
    b64 = out.get("audio_b64") or ""
    raw = base64.b64decode(b64) if b64 else b""
    print(f"::notice::TTS_DEBUG keys={list(out.keys())} b64len={len(b64)} rawlen={len(raw)} head={raw[:4]!r} err={str(out.get('error', ''))[:120]} details={str(out.get('details', ''))[:220]}")
    assert len(raw) > 5000 and raw[:4] == b"RIFF", f"tts bad: {len(raw)}"
    print(f"::notice::TTS_OK bytes={len(raw)} model={out.get('model', '?')}")
except Exception as e:
    print(f"::notice::TTS_EXC {type(e).__name__}: {str(e)[:220]}")
    raise

print("AI65_ALL_OK")
