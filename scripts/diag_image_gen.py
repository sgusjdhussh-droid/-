#!/usr/bin/env python3
import urllib.request, urllib.parse

prompt = urllib.parse.quote("a cute cat wearing sunglasses on the beach at sunset, digital art")
for model in ("flux", "turbo"):
    url = f"https://image.pollinations.ai/prompt/{prompt}?width=1024&height=1024&seed=42&nologo=true&model={model}"
    req = urllib.request.Request(url, headers={"User-Agent": "WesalApp Android", "Accept": "image/*"})
    try:
        with urllib.request.urlopen(req, timeout=90) as r:
            data = r.read()
            magic = data[:4].hex()
            is_img = data[:2] == b"\xff\xd8" or data[:4] == b"\x89PNG"
            print(f"{model}: HTTP {r.status} bytes={len(data)} magic={magic} image={is_img} ctype={r.headers.get_content_type()}")
    except Exception as e:
        print(f"{model}: ERROR {type(e).__name__}: {e}")
