"""V8 procedural texture + sky generator (numpy + Pillow). Run from the project root:
    python3 tools/generate_textures.py
All surface maps are 512x512 and tileable (periodic noise). Writes albedo/normal (and emission)
PNGs to assets/textures/realistic and sky images to assets/sky.
These are procedural, not photographs: no image-generation model or internet is needed."""
import numpy as np
from PIL import Image, ImageFilter
import os, math

OUT = 'assets/textures/realistic'
SKY = 'assets/sky'
N = 512
rng = np.random.default_rng(7)


def norm(a):
    a = a - a.min()
    return a / max(a.max(), 1e-9)


def fbm(n=N, beta=2.0, seed=0, aniso=(1.0, 1.0)):
    """Tileable noise from a random-phase power-law spectrum. aniso stretches features."""
    r = np.random.default_rng(seed)
    fy = np.fft.fftfreq(n)[:, None] * aniso[0]
    fx = np.fft.rfftfreq(n)[None, :] * aniso[1]
    f = np.sqrt(fx ** 2 + fy ** 2)
    f[0, 0] = 1.0
    amp = 1.0 / f ** (beta / 2.0)
    amp[0, 0] = 0.0
    spec = amp * np.exp(2j * np.pi * r.random((n, n // 2 + 1)))
    return norm(np.fft.irfft2(spec, s=(n, n)))


def voronoi(n=N, pts=40, seed=0):
    """Periodic Worley noise. Returns F1, F2 (in cell units) and the id of the nearest point."""
    r = np.random.default_rng(seed)
    P = r.random((pts, 2)) * n
    y, x = np.mgrid[0:n, 0:n].astype(np.float32)
    f1 = np.full((n, n), 1e9, np.float32)
    f2 = np.full((n, n), 1e9, np.float32)
    ids = np.zeros((n, n), np.int32)
    for i, (py, px) in enumerate(P):
        best = np.full((n, n), 1e9, np.float32)
        for oy in (-n, 0, n):
            for ox in (-n, 0, n):
                d = (y - (py + oy)) ** 2 + (x - (px + ox)) ** 2
                best = np.minimum(best, d)
        d = np.sqrt(best)
        closer = d < f1
        f2 = np.where(closer, f1, np.minimum(f2, d))
        ids = np.where(closer, i, ids)
        f1 = np.where(closer, d, f1)
    return f1, f2, ids


def blur(a, px):
    img = Image.fromarray((norm(a) * 255).astype(np.uint8))
    # wrap-safe blur: tile 3x3, blur, crop the centre
    big = Image.new('L', (a.shape[1] * 3, a.shape[0] * 3))
    for i in range(3):
        for j in range(3):
            big.paste(img, (i * a.shape[1], j * a.shape[0]))
    big = big.filter(ImageFilter.GaussianBlur(px))
    c = big.crop((a.shape[1], a.shape[0], 2 * a.shape[1], 2 * a.shape[0]))
    return np.asarray(c, np.float32) / 255.0


def normal_map(h, strength=3.0):
    dx = (np.roll(h, -1, 1) - np.roll(h, 1, 1)) * strength
    dy = (np.roll(h, -1, 0) - np.roll(h, 1, 0)) * strength
    nz = np.ones_like(h)
    ln = np.sqrt(dx * dx + dy * dy + nz * nz)
    nrm = np.stack([-dx / ln, -dy / ln, nz / ln], -1)
    return ((nrm * 0.5 + 0.5) * 255).astype(np.uint8)


def save(name, rgb, nrm=None, emis=None):
    Image.fromarray(np.clip(rgb * 255, 0, 255).astype(np.uint8)).save(f'{OUT}/{name}_albedo.png')
    if nrm is not None:
        Image.fromarray(nrm).save(f'{OUT}/{name}_normal.png')
    if emis is not None:
        Image.fromarray(np.clip(emis * 255, 0, 255).astype(np.uint8)).save(f'{OUT}/{name}_emission.png')


def lerp3(a, b, t):
    t = t[..., None]
    return np.array(a) * (1 - t) + np.array(b) * t


def scratches(n=N, count=70, seed=3):
    r = np.random.default_rng(seed)
    img = Image.new('L', (n, n), 0)
    from PIL import ImageDraw
    d = ImageDraw.Draw(img)
    for _ in range(count):
        x, y = r.integers(0, n, 2)
        a = r.normal(0, 0.25)
        L = r.integers(20, 140)
        for ox in (-n, 0, n):
            for oy in (-n, 0, n):
                d.line([(x + ox, y + oy), (x + ox + math.cos(a) * L, y + oy + math.sin(a) * L)], fill=int(r.integers(80, 255)), width=1)
    return np.asarray(img, np.float32) / 255.0


# ---------------------------------------------------------------- surfaces
def make_concrete():
    base = fbm(beta=2.4, seed=1)
    fine = fbm(beta=1.0, seed=2)
    pores = (fbm(beta=0.6, seed=3) > 0.93).astype(np.float32)
    pores = blur(pores, 0.8)
    stain = fbm(beta=3.2, seed=4)
    h = base * 0.5 + fine * 0.35 - pores * 0.6
    col = lerp3((0.45, 0.44, 0.42), (0.68, 0.66, 0.62), norm(base * 0.6 + fine * 0.4))
    col *= (1.0 - 0.22 * stain[..., None]) * (1.0 - 0.35 * pores[..., None])
    save('concrete', col, normal_map(h, 4.0))


def make_stone():
    f1, f2, ids = voronoi(pts=46, seed=11)
    edge = np.clip((f2 - f1) / 7.0, 0, 1)                      # 0 at grout, 1 inside the cobble
    dome = np.clip(f1 / 40.0, 0, 1)
    r = np.random.default_rng(5)
    tint = r.random((46, 1))
    cell = (tint[ids] - 0.5) * 0.22 + np.array([0.48, 0.45, 0.40])
    grain = fbm(beta=1.6, seed=12)
    col = cell * (0.8 + 0.4 * grain[..., None]) * (0.35 + 0.65 * edge[..., None])
    moss = fbm(beta=3.0, seed=13)
    col = col * (1 - 0.25 * (moss[..., None] > 0.62)) + np.array([0.05, 0.1, 0.02]) * (moss[..., None] > 0.62) * 0.4
    h = edge * (1.0 - dome * 0.4) * 0.8 + grain * 0.12
    save('stone', col, normal_map(blur(h, 0.8), 6.0))


def make_wood():
    n = N
    planks = 8
    h = np.zeros((n, n), np.float32)
    col = np.zeros((n, n, 3), np.float32)
    ph = n // planks
    r = np.random.default_rng(21)
    grain_noise = fbm(beta=2.2, seed=22, aniso=(8.0, 0.6))
    ring = fbm(beta=2.8, seed=23, aniso=(5.0, 0.8))
    for p in range(planks):
        y0, y1 = p * ph, (p + 1) * ph
        tone = r.uniform(0.85, 1.1)
        shift = r.uniform(0, 1)
        g = np.sin((ring[y0:y1] * 16 + shift * 6) * np.pi) * 0.5 + 0.5
        base = np.array([0.55, 0.36, 0.18]) * tone
        dark = np.array([0.32, 0.19, 0.08]) * tone
        seg = lerp3(base, dark, np.clip(g * 0.6 + grain_noise[y0:y1] * 0.5, 0, 1))
        col[y0:y1] = seg
        h[y0:y1] = g * 0.3 + grain_noise[y0:y1] * 0.2
        h[y0:y0 + 3] -= 0.8
        col[y0:y0 + 3] *= 0.25
        # butt joint + nails
        jx = int(r.integers(60, n - 60))
        h[y0:y1, jx:jx + 2] -= 0.8
        col[y0:y1, jx:jx + 2] *= 0.3
        for nx in (jx - 40, jx + 44):
            ny = y0 + ph // 2
            col[ny - 2:ny + 2, nx - 2:nx + 2] = (0.22, 0.22, 0.24)
    save('wood', np.clip(col, 0, 1), normal_map(blur(h, 0.7), 3.5))


def make_ceramic():
    n = N
    tiles = 4
    ts = n // tiles
    h = np.ones((n, n), np.float32)
    r = np.random.default_rng(31)
    col = np.zeros((n, n, 3), np.float32)
    mott = fbm(beta=2.8, seed=32)
    for ty in range(tiles):
        for tx in range(tiles):
            tone = r.uniform(0.9, 1.08)
            col[ty * ts:(ty + 1) * ts, tx * ts:(tx + 1) * ts] = np.array([0.78, 0.8, 0.82]) * tone
    grout = np.zeros((n, n), np.float32)
    g = 5
    for i in range(tiles):
        grout[i * ts - g:i * ts + g, :] = 1
        grout[:, i * ts - g:i * ts + g] = 1
    grout = blur(grout, 1.2)
    crack = (fbm(beta=1.8, seed=33) > 0.985).astype(np.float32)
    crack = blur(crack, 0.7)
    col = col * (0.92 + 0.12 * mott[..., None])
    col = col * (1 - grout[..., None]) + np.array([0.3, 0.3, 0.29]) * grout[..., None]
    col *= 1 - 0.5 * crack[..., None]
    h = 1 - grout * 0.9 - crack * 0.3 + mott * 0.05
    save('ceramic', col, normal_map(h, 5.0))


def make_metal():
    brushed = fbm(beta=1.2, seed=41, aniso=(0.04, 1.0))
    fine = fbm(beta=0.8, seed=42, aniso=(0.05, 1.0))
    scr = scratches(seed=43)
    rust = fbm(beta=3.2, seed=44)
    rust_m = np.clip((rust - 0.58) * 4.0, 0, 1)
    col = lerp3((0.40, 0.42, 0.45), (0.62, 0.64, 0.67), norm(brushed * 0.5 + fine * 0.5))
    col = col + scr[..., None] * 0.22
    col = col * (1 - rust_m[..., None]) + lerp3((0.45, 0.2, 0.08), (0.28, 0.12, 0.05), fbm(beta=1.6, seed=45)) * rust_m[..., None]
    h = brushed * 0.25 + fine * 0.15 + scr * 0.2 + rust_m * 0.3
    save('metal', col, normal_map(h, 3.0))


def make_rubber():
    grain = fbm(beta=0.9, seed=51)
    low = fbm(beta=2.5, seed=52)
    n = N
    y, x = np.mgrid[0:n, 0:n].astype(np.float32)
    cell = 32.0
    cy = (y % cell) - cell / 2
    cx = ((x + (np.floor(y / cell) % 2) * cell / 2) % cell) - cell / 2
    stud = np.clip(1 - np.sqrt(cx * cx + cy * cy) / 11.0, 0, 1)
    h = stud * 0.7 + grain * 0.15
    col = lerp3((0.07, 0.07, 0.08), (0.17, 0.17, 0.19), norm(grain * 0.6 + low * 0.4))
    col = col * (0.8 + 0.4 * stud[..., None])
    save('rubber', col, normal_map(h, 4.0))


def make_fabric():
    n = N
    y, x = np.mgrid[0:n, 0:n].astype(np.float32)
    period = 16.0
    wx = np.sin(x / period * 2 * np.pi) * 0.5 + 0.5
    wy = np.sin(y / period * 2 * np.pi) * 0.5 + 0.5
    over = (((x // (period / 2)).astype(int) + (y // (period / 2)).astype(int)) % 2).astype(np.float32)
    weave = over * wx + (1 - over) * wy
    fib = fbm(beta=1.0, seed=61)
    h = weave * 0.6 + fib * 0.15
    col = lerp3((0.55, 0.55, 0.6), (0.85, 0.85, 0.88), weave * 0.7 + fib * 0.3)
    save('fabric', col, normal_map(h, 4.5))


def make_hazard():
    n = N
    y, x = np.mgrid[0:n, 0:n].astype(np.float32)
    stripe = ((x + y) / 64.0 % 1.0) < 0.5
    stripe = blur(stripe.astype(np.float32), 1.0)
    chip = fbm(beta=2.0, seed=71)
    wear = np.clip((chip - 0.62) * 5.0, 0, 1) + scratches(seed=72) * 0.5
    wear = np.clip(wear, 0, 1)
    yellow = np.array([0.95, 0.74, 0.08])
    black = np.array([0.08, 0.08, 0.09])
    paint = black * (1 - stripe[..., None]) + yellow * stripe[..., None]
    steel = lerp3((0.45, 0.46, 0.48), (0.65, 0.66, 0.68), fbm(beta=1.2, seed=73, aniso=(0.05, 1.0)))
    grime = fbm(beta=3.0, seed=74)
    col = paint * (1 - wear[..., None]) + steel * wear[..., None]
    col *= (0.85 + 0.2 * (1 - grime[..., None]))
    h = stripe * 0.2 - wear * 0.25 + chip * 0.1
    save('hazard', col, normal_map(blur(h, 0.6), 4.0))


def make_spikes():
    brushed = fbm(beta=1.4, seed=81, aniso=(0.06, 1.0))
    scr = scratches(count=110, seed=82)
    rust = np.clip((fbm(beta=3.0, seed=83) - 0.5) * 3.0, 0, 1)
    col = lerp3((0.30, 0.31, 0.34), (0.58, 0.59, 0.63), brushed)
    col += scr[..., None] * 0.28
    col = col * (1 - rust[..., None] * 0.8) + np.array([0.5, 0.18, 0.06]) * rust[..., None] * 0.8
    save('spikes', col, normal_map(brushed * 0.3 + scr * 0.25 + rust * 0.3, 3.0))


def make_belt():
    n = N
    y, x = np.mgrid[0:n, 0:n].astype(np.float32)
    period = 64.0
    u = (x % period) / period - 0.5
    v = (y % period) / period
    chevron = np.abs(u) * 1.0 + v
    ridge = (chevron % 1.0) < 0.28
    ridge = blur(ridge.astype(np.float32), 1.0)
    grain = fbm(beta=1.0, seed=91)
    h = ridge * 0.8 + grain * 0.1
    col = lerp3((0.09, 0.09, 0.1), (0.2, 0.2, 0.22), ridge * 0.7 + grain * 0.3)
    col[..., 0] += ridge * 0.05
    save('belt', col, normal_map(h, 5.0))


def make_lava():
    f1, f2, ids = voronoi(pts=34, seed=101)
    crack = 1 - np.clip((f2 - f1) / 9.0, 0, 1)                  # 1 on the cell borders
    warp = fbm(beta=2.4, seed=102)
    flow = fbm(beta=2.8, seed=103)
    glow = np.clip(crack * 1.2 + (flow - 0.55) * 1.1, 0, 1) ** 1.3
    crust = lerp3((0.06, 0.045, 0.04), (0.17, 0.12, 0.1), fbm(beta=1.6, seed=104))
    hot = lerp3((1.0, 0.25, 0.02), (1.0, 0.85, 0.25), np.clip(glow * 1.2, 0, 1))
    col = crust * (1 - glow[..., None]) + hot * glow[..., None]
    emis = hot * (glow[..., None] ** 1.2)
    h = (1 - crack) * 0.6 + warp * 0.2
    save('lava', col, normal_map(blur(h, 0.8), 5.0), emis)


def make_water():
    f1, f2, ids = voronoi(pts=70, seed=111)
    caustic = np.clip(1 - (f2 - f1) / 6.0, 0, 1) ** 2
    caustic = blur(caustic, 1.6) * 0.55
    waves = fbm(beta=2.6, seed=112)
    deep = lerp3((0.02, 0.18, 0.34), (0.05, 0.42, 0.62), waves)
    col = deep + caustic[..., None] * np.array([0.18, 0.4, 0.45])
    h = waves * 0.7 + fbm(beta=1.4, seed=113) * 0.3
    save('water', np.clip(col, 0, 1), normal_map(h, 6.0), caustic[..., None] * np.array([0.2, 0.5, 0.55]))


def make_toxic():
    warp = fbm(beta=2.6, seed=121)
    swirl = fbm(beta=2.2, seed=122)
    y, x = np.mgrid[0:N, 0:N].astype(np.float32)
    f1, f2, ids = voronoi(pts=55, seed=123)
    bubble = np.clip(1 - f1 / 14.0, 0, 1) ** 2
    ring = np.clip(1 - np.abs(f1 - 11.0) / 2.0, 0, 1)
    glow = np.clip(swirl * 1.3 - 0.25 + bubble * 0.5, 0, 1)
    dark = np.array([0.03, 0.12, 0.04])
    bright = np.array([0.45, 1.0, 0.1])
    col = dark * (1 - glow[..., None]) + bright * glow[..., None]
    col += ring[..., None] * np.array([0.3, 0.55, 0.1])
    emis = bright * (glow[..., None] ** 1.5) * 0.95 + ring[..., None] * np.array([0.3, 0.7, 0.1]) * 0.6
    h = swirl * 0.4 + bubble * 0.6
    save('toxic', np.clip(col, 0, 1), normal_map(blur(h, 0.8), 5.0), np.clip(emis, 0, 1))


# ---------------------------------------------------------------- sky images
def sun_image(size=1024):
    y, x = np.mgrid[0:size, 0:size].astype(np.float32)
    p = np.stack([(x / size - 0.5) * 4, (y / size - 0.5) * 4], -1)    # -2..2, the shader maps 4 units to the picture
    r = np.sqrt(p[..., 0] ** 2 + p[..., 1] ** 2)
    ang = np.arctan2(p[..., 1], p[..., 0])
    disc = np.clip((1.0 - r) / 0.035, 0, 1)
    surface = fbm(size, beta=2.6, seed=211)                              # faint granulation on the disc
    corona = np.exp(-np.clip(r - 0.9, 0, None) * 2.6) * 0.9
    glow = np.exp(-r * 1.3) * 0.55
    spikes = (0.5 + 0.5 * np.cos(ang * 14 + fbm(size, beta=3.0, seed=212) * 6)) * np.exp(-r * 1.9) * 0.28
    streak = (np.exp(-np.abs(p[..., 1]) * 7.0) + np.exp(-np.abs(p[..., 0]) * 7.0)) * np.exp(-r * 1.4) * 0.22
    inten = np.clip(disc * (0.93 + 0.07 * surface) + corona * (r > 0.9) + glow + spikes + streak, 0, 1.6)
    k = np.clip(r, 0, 1.6)
    rgb = np.stack([np.ones_like(r), 0.95 - 0.16 * k, 0.78 - 0.42 * k], -1) * inten[..., None]
    rgb = np.where(disc[..., None] > 0.6, np.array([1.0, 0.985, 0.92]) * (0.96 + 0.04 * surface[..., None]), rgb)
    a = np.clip(inten, 0, 1)
    Image.fromarray((np.dstack([np.clip(rgb, 0, 1), a]) * 255).astype(np.uint8), 'RGBA').save(f'{SKY}/sun.png')


def moon_image(size=1024):
    y, x = np.mgrid[0:size, 0:size].astype(np.float32)
    px, py = (x / size - 0.5) * 4, (y / size - 0.5) * 4
    r = np.sqrt(px ** 2 + py ** 2)
    R = 0.62
    disc = np.clip((R - r) / 0.006, 0, 1)
    # large dark maria (smooth, low frequency) over bright cratered highlands
    maria_n = fbm(size, beta=3.6, seed=221)
    maria = np.clip((maria_n - 0.44) * 4.0, 0, 1)
    maria = blur(maria, 6.0)
    detail = fbm(size, beta=2.0, seed=222)
    fine = fbm(size, beta=1.0, seed=223)
    # many craters: bowl shadow on one side, bright rim, central peak for the big ones
    rr = np.random.default_rng(224)
    crat = np.zeros((size, size), np.float32)
    rays = np.zeros((size, size), np.float32)
    inv = size / 4.0
    for i in range(260):
        big = i < 14
        cr = rr.uniform(0.07, 0.15) if big else (rr.uniform(0.02, 0.06) if i < 140 else rr.uniform(0.006, 0.02))
        cx, cy = rr.uniform(-0.58, 0.58, 2)
        if cx * cx + cy * cy > (R * 0.99) ** 2:
            continue
        x0 = int(max(0, (cx - cr * 1.6 + 2) * inv)); x1 = int(min(size, (cx + cr * 1.6 + 2) * inv))
        y0 = int(max(0, (cy - cr * 1.6 + 2) * inv)); y1 = int(min(size, (cy + cr * 1.6 + 2) * inv))
        if x1 <= x0 or y1 <= y0:
            continue
        dx = px[y0:y1, x0:x1] - cx
        dy = py[y0:y1, x0:x1] - cy
        d = np.sqrt(dx * dx + dy * dy) / cr
        bowl = np.clip(1 - d, 0, 1) ** 0.7
        light = (dx + dy) / (cr * 1.5)                                    # light from the upper left
        crat[y0:y1, x0:x1] += -bowl * 0.09 + bowl * light * 0.08
        rim = np.clip(1 - np.abs(d - 1.0) / 0.12, 0, 1)
        crat[y0:y1, x0:x1] += rim * (0.035 + 0.03 * np.clip(-light, -1, 1))
        if big:
            crat[y0:y1, x0:x1] += np.clip(1 - d / 0.12, 0, 1) * 0.12     # central peak
            ang = np.arctan2(dy, dx)
            rays[y0:y1, x0:x1] += np.clip(np.cos(ang * 9) , 0, 1) * np.exp(-d * 0.6) * 0.07 * (d > 1.0)
    base = 0.82 + (detail - 0.5) * 0.18 + (fine - 0.5) * 0.07
    shade = base - maria * 0.36 + crat + rays
    limb = np.clip(1.0 - (r / R) ** 8 * 0.10, 0, 1)
    shade = np.clip(shade * limb, 0, 1)
    tone = np.stack([shade * 0.97, shade * 0.975, shade * 1.0], -1)
    tone[..., 2] += maria * 0.02                                         # maria slightly bluish
    halo = np.exp(-np.clip(r - R, 0, None) * 4.2) * 0.38 * (r > R)
    halo2 = np.exp(-np.clip(r - R, 0, None) * 1.3) * 0.12 * (r > R)
    glow = np.stack([np.ones_like(r) * 0.72, np.ones_like(r) * 0.82, np.ones_like(r)], -1)
    col = tone * disc[..., None] + glow * (halo + halo2)[..., None]
    a = np.clip(disc + halo + halo2, 0, 1)
    Image.fromarray((np.dstack([np.clip(col, 0, 1), a]) * 255).astype(np.uint8), 'RGBA').save(f'{SKY}/moon.png')


def clouds_image(name, size=2048, seed=301, cover=0.5):
    big = fbm(size, beta=3.4, seed=seed)
    mid = fbm(size, beta=2.4, seed=seed + 1)
    fine = fbm(size, beta=1.5, seed=seed + 2)
    d = big * 0.62 + mid * 0.27 + fine * 0.11
    thr = 0.60 - (cover - 0.5) * 0.6
    a = np.clip((d - thr) / 0.15, 0, 1)
    a = a * a * (3 - 2 * a)
    # self shadowing: density relative to a lit-side offset copy -> bright sunlit tops, soft grey bellies
    off = np.roll(np.roll(d, 14, 0), 10, 1)
    shade = np.clip(0.88 + (d - off) * 4.2, 0.50, 1.0)
    rim = np.clip(1.0 - a * 1.6, 0, 1) * 0.12                              # silver lining on thin edges
    lum = np.clip(shade + rim, 0, 1)
    rgb = np.stack([lum, lum * 0.995, np.clip(lum * 1.03 + 0.01, 0, 1)], -1)
    Image.fromarray((np.dstack([rgb, a]) * 255).astype(np.uint8), 'RGBA').save(f'{SKY}/{name}.png')


def stars_image(w=4096, h=2048):
    r = np.random.default_rng(401)
    img = np.zeros((h, w, 3), np.float32)
    y, x = np.mgrid[0:h, 0:w].astype(np.float32)
    # Milky Way: a tilted band with a warm bright core, cool arms and dark dust lanes
    centre = 0.5 + 0.13 * np.sin(x / w * 2 * np.pi + 0.6)
    dist = (y / h - centre)
    band = np.exp(-(dist ** 2) / 0.0042)
    core = np.exp(-(((x / w) - 0.38) ** 2) / 0.02) * np.exp(-(dist ** 2) / 0.003)
    dust = np.asarray(Image.fromarray((fbm(1024, beta=2.4, seed=402) * 255).astype(np.uint8)).resize((w, h), Image.BICUBIC), np.float32) / 255
    lanes = np.asarray(Image.fromarray((fbm(1024, beta=3.2, seed=403) * 255).astype(np.uint8)).resize((w, h), Image.BICUBIC), np.float32) / 255
    mw = band * (0.22 + dust * 0.7) * (1.0 - np.clip((lanes - 0.55) * 2.2, 0, 0.85))
    img += np.stack([mw * 0.50, mw * 0.56, mw * 0.78], -1) * 0.62
    img += np.stack([core * 0.55, core * 0.42, core * 0.28], -1) * (0.4 + dust[..., None] * 0 + 0.0)[..., 0:1] if False else 0
    img += np.stack([core * 0.30, core * 0.22, core * 0.14], -1) * (0.5 + dust[..., None] * 0.5)
    # faint glow field of unresolved stars
    haze = np.asarray(Image.fromarray((fbm(2048, beta=1.4, seed=404) * 255).astype(np.uint8)).resize((w, h), Image.BICUBIC), np.float32) / 255
    img += np.stack([haze, haze, haze * 1.1], -1) * 0.035 * (0.4 + band[..., None])
    count = 17000
    sx = r.integers(0, w, count)
    lat = np.arccos(1 - 2 * r.random(count))
    sy = np.clip((lat / np.pi * h).astype(int), 0, h - 1)
    mag = r.random(count) ** 4.2
    temp = r.random(count)
    stretch = 1.0 / np.maximum(np.sin(lat), 0.12)                     # equirect: widen stars near the poles
    for i in range(count):
        t = temp[i]
        c = np.array([0.75 + 0.25 * t, 0.85 + 0.1 * (1 - abs(t - 0.5) * 2), 1.0 - 0.3 * t]) * (0.28 + 0.9 * mag[i])
        rad = 0.9 if mag[i] < 0.35 else (1.5 if mag[i] < 0.8 else 2.6)
        hw = int(min(rad * stretch[i], 14)) + 1
        hh = int(rad) + 1
        ys = np.arange(max(sy[i] - hh, 0), min(sy[i] + hh + 1, h))
        xs = np.arange(sx[i] - hw, sx[i] + hw + 1) % w
        yy, xx = np.meshgrid(ys - sy[i], np.arange(-hw, hw + 1), indexing='ij')
        g = np.exp(-((yy / max(rad * 0.6, 0.5)) ** 2 + (xx / max(rad * stretch[i] * 0.6, 0.5)) ** 2))
        img[np.ix_(ys, xs)] += g[..., None] * c
        if mag[i] > 0.85:                                              # diffraction spikes on the brightest stars
            for k in range(1, 7):
                v = np.exp(-k * 0.5) * 0.6
                for dyy, dxx in ((k, 0), (-k, 0), (0, k), (0, -k)):
                    yy2 = sy[i] + dyy
                    xx2 = (sx[i] + dxx) % w
                    if 0 <= yy2 < h:
                        img[yy2, xx2] += c * v
    Image.fromarray((np.clip(img, 0, 1) * 255).astype(np.uint8)).save(f'{SKY}/stars.png')


def make_foliage():
    f1, f2, ids = voronoi(pts=140, seed=131)
    leaf = np.clip(f1 / 20.0, 0, 1)
    vein = np.clip(1 - np.abs(((f2 - f1) / 6.0)), 0, 1) * 0.35
    r = np.random.default_rng(132)
    tone = r.random((140, 1))
    shade = fbm(beta=2.2, seed=133)
    green = np.array([0.16, 0.36, 0.12])
    light = np.array([0.38, 0.62, 0.2])
    col = lerp3(green, light, np.clip(tone[ids][..., 0] * 0.6 + (1 - leaf) * 0.5 + (shade - 0.5) * 0.4, 0, 1))
    col *= (0.7 + 0.5 * (1 - np.clip((f2 - f1) / 7.0, 0, 1))[..., None] * 0 + 0.0) if False else 1.0
    col *= (0.55 + 0.5 * np.clip((f2 - f1) / 7.0, 0, 1))[..., None]           # dark gaps between leaves
    col += vein[..., None] * np.array([0.06, 0.1, 0.03])
    h = (1 - leaf) * 0.7 + np.clip((f2 - f1) / 7.0, 0, 1) * 0.3
    save('foliage', np.clip(col, 0, 1), normal_map(blur(h, 0.7), 5.0))


def sheet():
    names = ['concrete', 'stone', 'wood', 'ceramic', 'metal', 'rubber', 'fabric', 'hazard', 'spikes', 'belt', 'lava', 'water', 'toxic', 'foliage']
    S = 170
    sh = Image.new('RGB', (S * 5, S * 3), (20, 20, 30))
    for i, nme in enumerate(names):
        e = f'{OUT}/{nme}_emission.png'
        im = Image.open(f'{OUT}/{nme}_albedo.png').convert('RGB')
        if os.path.exists(e):
            ee = Image.open(e).convert('RGB')
            im = Image.blend(im, Image.fromarray(np.clip(np.asarray(im, np.float32) + np.asarray(ee, np.float32) * 0.9, 0, 255).astype(np.uint8)), 1.0)
        sh.paste(im.resize((S, S)), ((i % 5) * S, (i // 5) * S))
    sh.save('/tmp/tex_new_sheet.png')


if __name__ == '__main__':
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(SKY, exist_ok=True)
    for fn in (make_concrete, make_stone, make_wood, make_ceramic, make_metal, make_rubber, make_fabric,
               make_hazard, make_spikes, make_belt, make_lava, make_water, make_toxic, make_foliage):
        fn()
        print('ok', fn.__name__)
    sun_image()
    moon_image()
    clouds_image("clouds_day", seed=301, cover=0.64)
    clouds_image("clouds_night", seed=311, cover=0.52)
    stars_image()
    print('sky ok')
    sheet()
