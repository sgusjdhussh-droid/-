#!/usr/bin/env python3
"""E2E file-format test, byte-identical to the Android app:
AES-256-GCM (12B IV prefix) -> 256KB base64 chunks in wesal_file_chunks
-> ordered download -> decrypt -> assert identical + format still valid.
"""
import base64, io, json, os, re, struct, urllib.request, urllib.error, uuid, zipfile, zlib

try:
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
except ImportError:
    AESGCM = None

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
cfg = open(os.path.join(root, "android/app/src/main/java/com/wesal/chat/AppConfig.kt")).read()
ANON = re.search(r'eyJ[A-Za-z0-9_\-\.]+', cfg).group(0)
BASE = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
H = {"apikey": ANON, "Authorization": "Bearer " + ANON, "Content-Type": "application/json"}


def req(method, url, body=None, headers=None, timeout=60):
    data = json.dumps(body).encode() if body is not None else None
    r = urllib.request.Request(url, data=data, method=method, headers=headers or H)
    try:
        with urllib.request.urlopen(r, timeout=timeout) as resp:
            payload = resp.read()
            return resp.status, json.loads(payload) if payload else {}
    except urllib.error.HTTPError as e:
        return e.code, {"raw": repr(e.read()[:150])}
    except Exception as e:
        return -1, {"exc": str(e)}


def tiny_png() -> bytes:
    def chunk(typ, data):
        c = struct.pack(">I", len(data)) + typ + data
        return c + struct.pack(">I", zlib.crc32(typ + data) & 0xffffffff)
    ihdr = struct.pack(">IIBBBBB", 4, 4, 8, 2, 0, 0, 0)
    raw = b"".join(b"\x00" + b"\xff\x00\x00" * 4 for _ in range(4))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr)
            + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


def make_zip(members: dict) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name, content in members.items():
            z.writestr(name, content)
    return buf.getvalue()


FILES = {
    "note.txt": "أهلا بيك في وصال 📎\nملف تجريبي\n".encode("utf-8"),
    "data.csv": "name,age\nAhmed,30\nSara,25\n".encode(),
    "data.json": json.dumps({"app": "wesal", "ok": True}).encode(),
    "doc.pdf": (b"%PDF-1.4\n1 0 obj<</Type/Catalog>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n"),
    "pic.png": tiny_png(),
    "pic.jpg": base64.b64decode(
        "/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////"
        "2wBDAf//////////////////////////////////////////////////////////////////////////////////////wAARCAABAAEDASIAAhEBAxEB/8QAFAABAAAAAAAAAAAAAAAAAAAACf/EABQQAQAAAAAAAAAAAAAAAAAAAAD/xAAUAQEAAAAAAAAAAAAAAAAAAAAA/8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAAwDAQACEQMRAD8AvwEf/9k="),
    "anim.gif": base64.b64decode(
        "R0lGODlhAQABAIAAAP///wAAACH5BAEAAAAALAAAAAABAAEAAAICRAEAOw=="),
    "archive.zip": make_zip({"hello.txt": "inside zip"}),
    "doc.docx": make_zip({
        "[Content_Types].xml": '<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>',
        "word/document.xml": '<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Test</w:t></w:r></w:p></w:body></w:document>',
    }),
    "sheet.xlsx": make_zip({
        "[Content_Types].xml": '<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>',
        "xl/workbook.xml": '<?xml version="1.0"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"/>',
    }),
    "song.mp3": b"ID3\x04\x00\x00\x00\x00\x00\x21" + b"\x00" * 64 + b"\xff\xfb\x90\x64" + b"\x00" * 200,
    "clip.mp4": (struct.pack(">I", 24) + b"ftypisom" + struct.pack(">I", 0)
                 + b"isomiso2" + struct.pack(">I", 8) + b"free" + os.urandom(512)),
    "app.apk": make_zip({"AndroidManifest.xml": b"fake", "classes.dex": b"dex\n"}),
    "big.bin": os.urandom(900_000),
}


def valid_after_roundtrip(name: str, data: bytes) -> bool:
    if name.endswith(".png"):
        return data[:8] == b"\x89PNG\r\n\x1a\n"
    if name.endswith(".jpg"):
        return data[:2] == b"\xff\xd8" and data[-2:] == b"\xff\xd9"
    if name.endswith(".gif"):
        return data[:6] in (b"GIF89a", b"GIF87a")
    if name.endswith(".pdf"):
        return data.startswith(b"%PDF")
    if name.endswith((".zip", ".docx", ".xlsx", ".apk")):
        return zipfile.is_zipfile(io.BytesIO(data))
    if name.endswith(".mp3"):
        return data[:3] == b"ID3" or data[:2] == b"\xff\xfb"
    if name.endswith(".mp4"):
        return data[4:8] == b"ftyp"
    return len(data) > 0


room = "d" * 64
_fails = []
for name, plain in FILES.items():
    if AESGCM is None:
        print(f"FMT {name} SKIP no-cryptography-lib")
        continue
    key = os.urandom(32)
    iv = os.urandom(12)
    enc = iv + AESGCM(key).encrypt(iv, plain, None)  # app format: IV prefix + ct+tag
    msg = str(uuid.uuid4())
    CH = 256 * 1024
    rows = [{"room_hash": room, "msg_id": msg, "idx": i // CH,
             "data": base64.b64encode(enc[i:i + CH]).decode()} for i in range(0, len(enc), CH)]
    ok = True
    for k in range(0, len(rows), 4):
        st, _ = req("POST", BASE + "/rest/v1/wesal_file_chunks", rows[k:k + 4],
                    {**H, "Prefer": "resolution=merge-duplicates"})
        if st not in (200, 201):
            ok = False
    q = f"?room_hash=eq.{room}&msg_id=eq.{msg}&select=data&order=idx.asc"
    st, got_rows = req("GET", BASE + "/rest/v1/wesal_file_chunks" + q)
    try:
        blob = b"".join(base64.b64decode(r["data"]) for r in got_rows)
        dec = AESGCM(key).decrypt(blob[:12], blob[12:], None)
        good = ok and dec == plain and valid_after_roundtrip(name, dec)
        if not good: _fails.append(name)
        print(f"FMT {name} bytes={len(plain)} chunks={len(rows)} identical={dec == plain} opens={valid_after_roundtrip(name, dec)} ok={good}")
    except Exception as e:
        _fails.append(name)
        print(f"FMT {name} FAIL {type(e).__name__}: {e}")
    req("DELETE", BASE + "/rest/v1/wesal_file_chunks" + q)
print(f"FMT SUMMARY total={len(FILES)} failed={_fails} all_ok={not _fails}")
