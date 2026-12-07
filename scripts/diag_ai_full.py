#!/usr/bin/env python3
"""Full live AI battery against the production ai-chat edge function:
text chat + memory, vision on a generated scene, TTS -> transcribe loop,
schedule extraction. Mirrors exactly what the Android app sends."""
import base64, json, os, re, struct, urllib.request, urllib.error, zlib

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
cfg = open(os.path.join(root, "android/app/src/main/java/com/wesal/chat/AppConfig.kt")).read()
ANON = re.search(r'eyJ[A-Za-z0-9_\-\.]+', cfg).group(0)
BASE = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
HDR = {"apikey": ANON, "Authorization": "Bearer " + ANON, "Content-Type": "application/json"}


def ai(body, timeout=70):
    r = urllib.request.Request(BASE + "/functions/v1/ai-chat",
                               data=json.dumps(body).encode(), headers=HDR, method="POST")
    try:
        with urllib.request.urlopen(r, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read() or b"{}")
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read() or b"{}")
        except Exception:
            return e.code, {}
    except Exception as e:
        return -1, {"exc": str(e)}


SYS = "أنت «وصال AI»، صاحب المستخدم المقرّب ومساعده الذكي. اتكلم لهجة مصرية ودودة."

# 1) Text chat: knowledge + dialect
st, j = ai({"messages": [{"role": "system", "content": SYS},
                         {"role": "user", "content": "إيه عاصمة أستراليا؟ وجاوب باختصار"}]})
ans = j.get("answer", "")
print(f"AITEST chat provider={j.get('provider')} ok={'كانبرا' in ans} ans={ans[:90]}")

# 2) Memory across turns
st, j = ai({"messages": [{"role": "system", "content": SYS},
                         {"role": "user", "content": "أنا اسمي خالد وبشتغل مهندس برمجيات"},
                         {"role": "assistant", "content": "أهلاً يا خالد!"},
                         {"role": "user", "content": "أنا اسمي إيه وبشتغل إيه؟"}]})
ans = j.get("answer", "")
print(f"AITEST memory ok={'خالد' in ans and 'مهندس' in ans} ans={ans[:90]}")

# 3) Vision: generated scene (blue sky, green ground, yellow sun)
def chunk(typ, data):
    c = struct.pack(">I", len(data)) + typ + data
    return c + struct.pack(">I", zlib.crc32(typ + data) & 0xffffffff)

W = Hh = 256
rows = []
for y in range(Hh):
    row = b"\x00"
    for x in range(W):
        dx, dy = x - 180, y - 60
        if dx * dx + dy * dy < 35 * 35:
            row += bytes((250, 210, 40))
        elif y < 150:
            row += bytes((80, 160, 255))
        else:
            row += bytes((60, 180, 75))
    rows.append(row)
png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", W, Hh, 8, 2, 0, 0, 0))
       + chunk(b"IDAT", zlib.compress(b"".join(rows))) + chunk(b"IEND", b""))
st, j = ai({"messages": [{"role": "system", "content": SYS},
                         {"role": "user", "content": "صف الصورة دي بدقة: إيه الألوان والأشكال اللي شايفها؟"}],
            "image_b64": base64.b64encode(png).decode(), "image_mime": "image/png"})
ans = j.get("answer", "")
hits = [w for w in ("أزرق", "أخضر", "أصفر", "شمس", "دائر", "سماء", "أرض", "عشب") if w in ans]
print(f"AITEST vision provider={j.get('provider')} hits={hits} ok={len(hits) >= 2} ans={ans[:110]}")

# 4) TTS then transcribe it back (hearing loop)
st, j = ai({"tts_text": "أهلا بيك في تطبيق وصال، أنا صاحبك الذكي"}, timeout=60)
b64 = j.get("audio_b64", "")
wav = base64.b64decode(b64) if b64 else b""
print(f"AITEST tts provider={j.get('provider')} wav_bytes={len(wav)} wav_ok={wav[:4] == b'RIFF'}")
if wav:
    st, j = ai({"transcribe_only": True,
                "messages": [{"role": "user", "content": "حوّل الصوت لنص"}],
                "audio_b64": base64.b64encode(wav).decode(), "audio_mime": "audio/wav"}, timeout=70)
    tr = j.get("transcript", "")
    print(f"AITEST transcribe provider={j.get('provider')} ok={'وصال' in tr} text={tr[:90]}")

# 5) Schedule extraction (same instruction the app builds)
instr = ("المستخدم كتب: «ابعت لأحمد بكرة الصبح قوله الاجتماع اتأجل»\n"
         "لو ده طلب إنه يبعت رسالة لشخص في وقت معين، أعد JSON فقط بالشكل ده من غير أي كلام تاني: "
         "{\"to\":\"PERSON\",\"at\":\"yyyy-MM-dd HH:mm\",\"text\":\"MSG\"}. "
         "«بكرة» يعني اليوم اللي بعد النهاردة، و«الصبح» 9:00. "
         "if not a scheduling request reply with the word NONE only.")
st, j = ai({"messages": [{"role": "user", "content": instr}]})
ans = j.get("answer", "")
m = re.search(r"\{.*\}", ans, re.S)
parsed = {}
try:
    parsed = json.loads(m.group(0)) if m else {}
except Exception:
    pass
print(f"AITEST schedule ok={parsed.get('to') == 'أحمد' and 'اجتماع' in parsed.get('text', '')} parsed={parsed}")
