"""V9 asset generator (numpy + Pillow, no internet needed). Run from the project root:
    python3 tools/generate_v9.py [lava] [basalt] [sky] [ui]
Creates:
  assets/textures/realistic/lava_*.png (1024, tileable), basalt_*.png, lava_bubble.png, lava_ember.png
  assets/sky/moon.png sun.png stars.png clouds_day.png clouds_night.png (higher resolution)
  assets/ui/gameplay/{jump,punch,grab,dash,joystick_bg,joystick,pause_1,pause_2,music_1,music_2}.png
"""
import sys, os, math
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

TEX = 'assets/textures/realistic'
SKY = 'assets/sky'
UI = 'assets/ui/gameplay'


# ----------------------------------------------------------------------------------------------
# helpers

def norm(a):
    a = a - a.min()
    return a / max(float(a.max()), 1e-9)


def smooth(e0, e1, x):
    t = np.clip((x - e0) / (e1 - e0), 0.0, 1.0)
    return t * t * (3 - 2 * t)


def fbm(n, beta=2.0, seed=0, aniso=(1.0, 1.0), nx=None):
    """Tileable noise from a random-phase power-law spectrum."""
    ny = n
    nx = nx or n
    r = np.random.default_rng(seed)
    fy = np.fft.fftfreq(ny)[:, None] * aniso[0]
    fx = np.fft.rfftfreq(nx)[None, :] * aniso[1]
    f = np.sqrt(fx ** 2 + fy ** 2)
    f[0, 0] = 1.0
    amp = 1.0 / f ** (beta / 2.0)
    amp[0, 0] = 0.0
    spec = amp * np.exp(2j * np.pi * r.random((ny, nx // 2 + 1)))
    return norm(np.fft.irfft2(spec, s=(ny, nx))).astype(np.float32)


def voronoi(n, pts, seed):
    r = np.random.default_rng(seed)
    P = r.random((pts, 2)) * n
    y, x = np.mgrid[0:n, 0:n].astype(np.float32)
    f1 = np.full((n, n), 1e9, np.float32)
    f2 = np.full((n, n), 1e9, np.float32)
    for py, px in P:
        best = np.full((n, n), 1e9, np.float32)
        for oy in (-n, 0, n):
            for ox in (-n, 0, n):
                d = (y - (py + oy)) ** 2 + (x - (px + ox)) ** 2
                best = np.minimum(best, d)
        d = np.sqrt(best)
        closer = d < f1
        f2 = np.where(closer, f1, np.minimum(f2, d))
        f1 = np.where(closer, d, f1)
    return f1, f2


def wrap_blur(a, px):
    n = a.shape[0]
    img = Image.fromarray((norm(a) * 255).astype(np.uint8))
    big = Image.new('L', (n * 3, n * 3))
    for i in range(3):
        for j in range(3):
            big.paste(img, (i * n, j * n))
    big = big.filter(ImageFilter.GaussianBlur(px))
    return np.asarray(big.crop((n, n, 2 * n, 2 * n)), np.float32) / 255.0


def normal_map(h, strength):
    gx = (np.roll(h, -1, 1) - np.roll(h, 1, 1)) * 0.5 * strength
    gy = (np.roll(h, -1, 0) - np.roll(h, 1, 0)) * 0.5 * strength
    nz = np.ones_like(h)
    ln = np.sqrt(gx * gx + gy * gy + nz * nz)
    n = np.stack([-gx / ln, -gy / ln, nz / ln], -1)
    return ((n * 0.5 + 0.5) * 255).astype(np.uint8)


def save(arr, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    if arr.dtype != np.uint8:
        arr = (np.clip(arr, 0, 1) * 255).astype(np.uint8)
    Image.fromarray(arr).save(path, optimize=True)
    print('wrote', path, arr.shape)


def ramp(t, stops):
    """Colour ramp. stops = [(pos, (r,g,b)), ...] with r,g,b in 0..1."""
    t = np.clip(t, 0, 1)
    out = np.zeros(t.shape + (3,), np.float32)
    for c in range(3):
        out[..., c] = np.interp(t, [s[0] for s in stops], [s[1][c] for s in stops])
    return out


# ----------------------------------------------------------------------------------------------
# LAVA: dark basalt crust plates drifting on a molten flow. Cracks + molten channels glow.

def make_lava():
    N = 1024
    f1, f2 = voronoi(N, 46, 11)
    edge = (f2 - f1) / 38.0                       # 0 at the plate border, grows into the plate
    big = fbm(N, 2.6, 3)
    mid = fbm(N, 2.0, 4)
    fine = fbm(N, 1.4, 5)
    warp = fbm(N, 3.0, 6)
    # crust coverage: plates are solid in their middle, broken up by noise
    crust_core = smooth(0.18, 0.55, edge + (big - 0.5) * 0.55 + (warp - 0.5) * 0.25)
    # molten river channels (low-frequency worm shapes)
    river = 1.0 - smooth(0.0, 0.10, np.abs(fbm(N, 3.2, 21) - 0.5))
    molten = np.clip(1.0 - crust_core + river * 0.9, 0, 1)
    heat = np.clip(molten * (0.38 + 0.55 * mid) + 0.10 * fine * molten, 0, 1.2)
    # crust surface: dark basalt with lighter weathered streaks
    rock = 0.05 + 0.13 * fine + 0.07 * mid
    rock_col = np.stack([rock * 1.05, rock * 0.92, rock * 0.85], -1)
    hot = ramp(np.clip(heat, 0, 1), [
        (0.0, (0.22, 0.01, 0.0)), (0.35, (0.80, 0.08, 0.0)), (0.65, (1.0, 0.30, 0.0)),
        (0.88, (1.0, 0.55, 0.05)), (1.0, (1.0, 0.80, 0.28))])
    m = (molten ** 0.8)[..., None]
    albedo = rock_col * (1 - m) + hot * m
    # heat glow bleeds slightly into the crust next to cracks
    glow = wrap_blur(molten, 7)[..., None]
    albedo = albedo + np.array([0.35, 0.06, 0.0], np.float32) * glow * (1 - m) * 0.7
    emission = hot * (m ** 1.2) * 1.0 + np.array([0.9, 0.18, 0.0], np.float32) * glow * 0.45
    emission += hot * smooth(0.95, 1.15, heat)[..., None] * 0.35      # white-hot cores
    # height: crust is raised, molten is low and slightly wavy
    height = (1 - molten) * (0.7 + 0.3 * fine) + molten * 0.12 * mid
    height = wrap_blur(height, 1.3)
    save(albedo, f'{TEX}/lava_albedo.png')
    save(emission, f'{TEX}/lava_emission.png')
    save(normal_map(height, 9.0), f'{TEX}/lava_normal.png')

    # rising bubble sprite: glossy molten bubble with a bright rim + hot highlight
    S = 256
    y, x = np.mgrid[0:S, 0:S].astype(np.float32)
    cx = cy = (S - 1) / 2
    r = np.sqrt((x - cx) ** 2 + (y - cy) ** 2) / (S * 0.46)
    body = smooth(1.0, 0.92, r)
    fres = smooth(0.55, 1.0, r) * body
    hl = np.exp(-(((x - S * 0.38) / (S * 0.10)) ** 2 + ((y - S * 0.34) / (S * 0.07)) ** 2))
    col = ramp(np.clip(0.35 + 0.65 * fres, 0, 1), [(0, (0.9, 0.18, 0.0)), (0.5, (1.0, 0.5, 0.05)), (1, (1.0, 0.9, 0.4))])
    col = col + hl[..., None] * np.array([0.9, 0.8, 0.6], np.float32)
    a = body * (0.55 + 0.45 * fres)
    rgba = np.dstack([np.clip(col, 0, 1), a])
    save(rgba, f'{TEX}/lava_bubble.png')
    # ember / spark sprite (soft additive glow)
    r2 = np.sqrt((x - cx) ** 2 + (y - cy) ** 2) / (S * 0.5)
    g = np.exp(-(r2 * 3.2) ** 2) + 0.35 * np.exp(-(r2 * 1.4) ** 2)
    col = ramp(np.clip(g, 0, 1), [(0, (0.6, 0.08, 0.0)), (0.5, (1.0, 0.45, 0.05)), (1, (1.0, 0.92, 0.6))])
    save(np.dstack([col, np.clip(g, 0, 1)]), f'{TEX}/lava_ember.png')


# ----------------------------------------------------------------------------------------------
# BASALT rock for the pillars / formations around the arena (dark, cracked, faint ember veins)

def make_basalt():
    N = 512
    f1, f2 = voronoi(N, 30, 51)
    edge = np.clip((f2 - f1) / 14.0, 0, 1)
    a = fbm(N, 2.4, 52)
    b = fbm(N, 1.5, 53)
    c = fbm(N, 3.0, 54, aniso=(0.25, 1.0))        # vertical streaks like columnar basalt
    v = 0.05 + 0.13 * a + 0.06 * b + 0.06 * c
    v = v * (0.55 + 0.45 * smooth(0.0, 0.8, edge))
    col = np.stack([v * 1.05, v * 0.98, v * 0.92], -1)
    vein = (1 - smooth(0.0, 0.07, np.abs(f2 - f1) / 14.0)) * smooth(0.55, 0.8, fbm(N, 2.2, 55))
    col += vein[..., None] * np.array([0.55, 0.14, 0.02], np.float32)
    save(col, f'{TEX}/basalt_albedo.png')
    h = 0.6 * a + 0.25 * b + 0.15 * smooth(0, 1, edge)
    save(normal_map(h, 7.0), f'{TEX}/basalt_normal.png')


# ----------------------------------------------------------------------------------------------
# SKY

def make_moon():
    S = 2048
    y, x = np.mgrid[0:S, 0:S].astype(np.float32)
    c = (S - 1) / 2
    R = S * 0.139
    dx, dy = (x - c) / R, (y - c) / R
    rr = np.sqrt(dx * dx + dy * dy)
    inside = rr < 1.0
    nz = np.sqrt(np.clip(1 - np.minimum(rr, 1) ** 2, 0, 1))
    rng = np.random.default_rng(99)
    maria = fbm(S, 3.6, 71)
    detail = fbm(S, 1.9, 72)
    fine = fbm(S, 1.2, 73)
    # height field: gentle relief + craters (bowl floor, raised soft rim, central bump for the big ones)
    h = 0.020 * (detail - 0.5) + 0.006 * (fine - 0.5)
    albedo_dark = np.zeros_like(rr)
    for i in range(420):
        ang = rng.random() * 6.2831853
        rad = math.sqrt(rng.random()) * 1.02
        cx_, cy_ = math.cos(ang) * rad, math.sin(ang) * rad
        size = (rng.random() ** 3.0) * 0.17 + 0.010
        d = np.sqrt((dx - cx_) ** 2 + (dy - cy_) ** 2) / size
        bowl = -np.clip(1.0 - d * d, 0, 1) * size * 0.55
        rim = np.exp(-((d - 1.0) / 0.22) ** 2) * size * 0.16
        h = h + bowl + rim
        albedo_dark = np.maximum(albedo_dark, np.clip(1.0 - d, 0, 1) * 0.25)
    h = h.astype(np.float32)
    gx = (np.roll(h, -1, 1) - np.roll(h, 1, 1)) * 0.5 * (S / 2.0)
    gy = (np.roll(h, -1, 0) - np.roll(h, 1, 0)) * 0.5 * (S / 2.0)
    # sphere normal + relief perturbation
    nx = np.where(inside, dx, 0) - gx * 1.1
    ny = np.where(inside, dy, 0) - gy * 1.1
    nzz = nz
    ln = np.sqrt(nx * nx + ny * ny + nzz * nzz) + 1e-6
    nx, ny, nzz = nx / ln, ny / ln, nzz / ln
    L = np.array([-0.62, -0.28, 0.73]); L = L / np.linalg.norm(L)
    lam = np.clip(nx * L[0] + ny * L[1] + nzz * L[2], 0, 1)
    sea = smooth(0.50, 0.64, maria)
    albedo = (0.80 + 0.10 * (detail - 0.5)) * (1 - 0.42 * sea) * (1 - albedo_dark)
    # opposition-style lighting: mostly full with a soft shadowed edge on the right
    shade = lam ** 0.45
    lum = albedo * (0.45 + 0.75 * shade) * (0.84 + 0.16 * nz)
    col = np.stack([lum * 0.98, lum * 1.0, lum * 1.05], -1)
    col[..., 0] += sea * 0.02 * lum
    col = np.clip(col * 1.25, 0, 1)
    halo = np.exp(-np.maximum(rr - 1.0, 0) * 2.2) * 0.55 + np.exp(-np.maximum(rr - 1.0, 0) * 0.5) * 0.12
    halo = halo * smooth(3.4, 1.6, rr) * (rr >= 1.0)
    edge = smooth(1.0, 0.99, rr)
    halo_col = np.array([0.62, 0.75, 1.0], np.float32)
    rgb = col * edge[..., None] + halo_col * (1 - edge[..., None])
    alpha = np.where(rr < 1.0, edge, halo)
    save(np.dstack([np.clip(rgb, 0, 1), np.clip(alpha, 0, 1)]), f'{SKY}/moon.png')


def make_sun():
    S = 1024
    y, x = np.mgrid[0:S, 0:S].astype(np.float32)
    c = (S - 1) / 2
    r = np.sqrt((x - c) ** 2 + (y - c) ** 2) / (S * 0.236)
    core = smooth(1.04, 0.92, r)
    # photosphere limb darkening + soft granulation
    gran = fbm(S, 2.4, 81)
    disc = core * (0.92 + 0.08 * (1 - np.clip(r, 0, 1) ** 2)) * (0.97 + 0.03 * gran)
    glow = np.exp(-np.maximum(r - 1.0, 0) * 1.5) * 0.55 + np.exp(-np.maximum(r - 1.0, 0) * 0.45) * 0.18
    glow = glow * smooth(2.1, 1.0, r) * (r >= 1.0)
    # faint radial rays
    ang = np.arctan2(y - c, x - c)
    rays = (0.55 + 0.45 * np.cos(ang * 12 + 2 * np.cos(ang * 5))) * np.exp(-np.maximum(r - 1.0, 0) * 1.1) * 0.10 * (r >= 1.0)
    i = disc + glow + rays
    col = ramp(np.clip(i, 0, 1.2) / 1.2, [(0, (0, 0, 0)), (0.25, (0.45, 0.25, 0.08)), (0.55, (0.95, 0.66, 0.28)),
                                         (0.85, (1.0, 0.93, 0.7)), (1, (1.0, 0.99, 0.92))])
    save(np.dstack([col, np.ones_like(i)]), f'{SKY}/sun.png')


def make_stars():
    W, H = 4096, 2048
    img = np.zeros((H, W, 3), np.float32)
    rng = np.random.default_rng(5)
    # Milky Way band along a tilted great circle, with dust lanes
    v = np.linspace(0, 1, H)[:, None]
    u = np.linspace(0, 1, W)[None, :]
    theta = v * math.pi
    phi = (u - 0.5) * 2 * math.pi
    dirs = np.stack([np.sin(theta) * np.sin(phi), np.cos(theta) * np.ones_like(phi), np.sin(theta) * np.cos(phi)], -1)
    nrm = np.array([0.35, 0.80, 0.49]); nrm /= np.linalg.norm(nrm)
    lat = dirs @ nrm
    band = np.exp(-(lat / 0.20) ** 2)
    n1 = np.asarray(Image.fromarray((fbm(1024, 2.8, 90, nx=2048) * 255).astype(np.uint8)).resize((W, H), Image.BICUBIC), np.float32) / 255
    n2 = np.asarray(Image.fromarray((fbm(1024, 1.8, 91, nx=2048) * 255).astype(np.uint8)).resize((W, H), Image.BICUBIC), np.float32) / 255
    cloud = band * (0.35 + 0.9 * smooth(0.35, 0.8, n1))
    dust = smooth(0.52, 0.72, n2) * band
    mw = np.clip(cloud - 0.55 * dust, 0, 1)
    img += (mw ** 1.2)[..., None] * np.array([0.20, 0.22, 0.30], np.float32) * 0.9
    img += (np.exp(-(lat / 0.07) ** 2) * smooth(0.4, 0.9, n1))[..., None] * np.array([0.16, 0.13, 0.10], np.float32)

    def star_layer(count, rmin, sigma, bright, band_boost):
        layer = np.zeros((H, W, 3), np.float32)
        for _ in range(count):
            # uniform on the sphere, rejection-biased toward the band
            while True:
                z = rng.uniform(-1, 1); a = rng.uniform(0, 2 * math.pi)
                d = np.array([math.sqrt(1 - z * z) * math.sin(a), z, math.sqrt(1 - z * z) * math.cos(a)])
                p = 1.0 if rng.random() < 0.5 else math.exp(-(float(d @ nrm) / 0.25) ** 2)
                if rng.random() < 0.35 + band_boost * p:
                    break
            px = int(((math.atan2(d[0], d[2]) / (2 * math.pi)) + 0.5) * W) % W
            py = int(math.acos(max(-1.0, min(1.0, d[1]))) / math.pi * (H - 1))
            mag = rng.random() ** 3.0
            b = bright * (0.25 + mag)
            t = rng.random()
            tint = np.array([0.75, 0.85, 1.0]) if t < 0.3 else (np.array([1.0, 0.95, 0.85]) if t < 0.8 else np.array([1.0, 0.78, 0.6]))
            sx = sigma / max(math.sin(math.acos(max(-1.0, min(1.0, d[1])))), 0.12)
            rad = int(max(2, math.ceil(sx * 3)))
            ys = np.arange(py - 3, py + 4); xs = np.arange(px - rad, px + rad + 1)
            yy, xx = np.meshgrid(ys, xs, indexing='ij')
            g = np.exp(-(((yy - py) / sigma) ** 2 + ((xx - px) / sx) ** 2))
            ok = (yy >= 0) & (yy < H)
            xi = xx % W
            for k in range(3):
                layer[yy[ok], xi[ok], k] += (g * b * tint[k])[ok]
        return layer

    img += star_layer(14000, 0, 0.6, 0.85, 0.9)
    img += star_layer(2200, 0, 0.95, 1.2, 0.5)
    img += star_layer(260, 0, 1.4, 1.4, 0.3)
    save(np.clip(img, 0, 1), f'{SKY}/stars.png')


def cloud_layer(seed, cover, size=2048):
    n = size
    a = fbm(n, 3.0, seed)
    b = fbm(n, 2.2, seed + 1)
    c = fbm(n, 1.6, seed + 2)
    d = 0.50 * a + 0.30 * b + 0.20 * c
    dens = smooth(cover, cover + 0.24, d + 0.08 * (c - 0.5))
    dens = np.asarray(Image.fromarray((dens * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(2.2)), np.float32) / 255
    # light from above-left: shade by the density gradient (puffy volume)
    blurred = np.asarray(Image.fromarray((dens * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(10)), np.float32) / 255
    sh = np.roll(np.roll(blurred, 14, 0), 14, 1)
    lit = np.clip(1.0 - (sh - dens) * 1.6, 0.0, 1.0) * 0.35 + 0.65
    body = np.clip(dens ** 0.6, 0, 1)
    shade = lit * (0.82 + 0.18 * (1 - body))
    return dens, shade


def make_clouds():
    dens, shade = cloud_layer(120, 0.46)
    rgb = np.stack([shade, shade * 0.995, shade * 1.0], -1) * np.array([1.0, 1.0, 1.0], np.float32)
    rgb = np.clip(rgb * 1.05, 0, 1)
    save(np.dstack([rgb, np.clip(dens, 0, 1)]), f'{SKY}/clouds_day.png')
    dens, shade = cloud_layer(140, 0.52)
    rgb = np.stack([shade * 0.95, shade * 0.98, shade * 1.0], -1)
    save(np.dstack([np.clip(rgb, 0, 1), np.clip(dens * 0.9, 0, 1)]), f'{SKY}/clouds_night.png')


def make_sky():
    make_moon(); make_sun(); make_stars(); make_clouds()


# ----------------------------------------------------------------------------------------------
# UI: realistic glossy push buttons (chrome bezel + glass dome + embossed glyph)

SS = 2


def grid(S):
    y, x = np.mgrid[0:S, 0:S].astype(np.float32)
    c = (S - 1) / 2
    return x - c, y - c


def over(dst, src_rgb, src_a):
    """Alpha-composite src (rgb float HxWx3, a HxW) over dst RGBA float."""
    a = src_a[..., None]
    da = dst[..., 3:4]
    oa = a + da * (1 - a)
    orgb = (src_rgb * a + dst[..., :3] * da * (1 - a)) / np.maximum(oa, 1e-6)
    dst[..., :3] = orgb
    dst[..., 3:4] = oa


def blur_arr(a, px):
    img = Image.fromarray((np.clip(a, 0, 1) * 255).astype(np.uint8))
    return np.asarray(img.filter(ImageFilter.GaussianBlur(px)), np.float32) / 255.0


def glyph_mask(S, draw_fn):
    """Draw a white glyph on black using unit coordinates (1.0 = bezel radius * 0.83)."""
    big = S * 2
    im = Image.new('L', (big, big), 0)
    d = ImageDraw.Draw(im)
    u = big * 0.46 * 0.83
    ctr = big / 2

    def P(x, y):
        return (ctr + x * u, ctr + y * u)

    draw_fn(d, P, u)
    im = im.filter(ImageFilter.GaussianBlur(u * 0.012))
    im = im.resize((S, S), Image.LANCZOS)
    return np.asarray(im, np.float32) / 255.0


def capsule(d, P, a, b, w, fill=255):
    (x1, y1), (x2, y2) = P(*a), P(*b)
    # width in unit coordinates -> pixels using the distance P(w,0)-P(0,0)
    px = P(w, 0)[0] - P(0, 0)[0]
    d.line([(x1, y1), (x2, y2)], fill=fill, width=int(px))
    for (x, y) in ((x1, y1), (x2, y2)):
        d.ellipse([x - px / 2, y - px / 2, x + px / 2, y + px / 2], fill=fill)


def rrect(d, P, x0, y0, x1, y1, r, fill=255):
    (a, b), (c, e) = P(x0, y0), P(x1, y1)
    d.rounded_rectangle([a, b, c, e], radius=int(P(r, 0)[0] - P(0, 0)[0]), fill=fill)


def g_jump(d, P, u):
    pts = [(0, -0.72), (-0.52, -0.04), (-0.2, -0.04), (-0.2, 0.46), (0.2, 0.46), (0.2, -0.04), (0.52, -0.04)]
    d.polygon([P(*p) for p in pts], fill=255)
    for sgn in (-1, 1):
        capsule(d, P, (sgn * 0.26, 0.64), (sgn * 0.46, 0.72), 0.075)
    capsule(d, P, (-0.1, 0.70), (0.1, 0.70), 0.075)


def g_punch(d, P, u):
    rrect(d, P, -0.44, -0.02, 0.44, 0.50, 0.16)                       # back of the hand
    for i in range(4):                                                  # four curled fingers
        x0 = -0.44 + i * 0.22
        rrect(d, P, x0 + 0.005, -0.40, x0 + 0.215, 0.08, 0.10)
    capsule(d, P, (-0.34, 0.20), (0.26, 0.16), 0.17)                   # thumb across the fingers
    rrect(d, P, -0.34, 0.50, 0.34, 0.68, 0.06)                          # wrist cuff
    for sgn in (-1, 1):                                                 # impact strokes
        capsule(d, P, (sgn * 0.52, -0.58), (sgn * 0.66, -0.74), 0.05)
        capsule(d, P, (sgn * 0.68, -0.34), (sgn * 0.84, -0.40), 0.05)


def g_grab(d, P, u):
    rrect(d, P, -0.34, 0.02, 0.34, 0.56, 0.20)                         # palm
    ang = [-0.42, -0.14, 0.14, 0.42]
    ln = [0.44, 0.58, 0.58, 0.44]
    for a, L in zip(ang, ln):                                           # four fingers fanned
        bx, by = a * 0.55, 0.10
        capsule(d, P, (bx, by), (bx + math.sin(a) * L, by - math.cos(a) * L), 0.15)
    capsule(d, P, (-0.30, 0.32), (-0.62, 0.06), 0.16)                  # thumb
    rrect(d, P, -0.28, 0.54, 0.28, 0.70, 0.06)                          # wrist


def g_dash(d, P, u):
    pts = [(0.14, -0.74), (-0.40, 0.08), (-0.06, 0.08), (-0.20, 0.74), (0.42, -0.16), (0.08, -0.16), (0.34, -0.74)]
    d.polygon([P(*p) for p in pts], fill=255)
    for k, yy in enumerate((-0.35, -0.05, 0.25)):                      # speed streaks
        capsule(d, P, (-0.82 - k * 0.02, yy), (-0.56 - k * 0.02, yy), 0.055)


def g_pause(d, P, u):
    rrect(d, P, -0.40, -0.48, -0.10, 0.48, 0.07)
    rrect(d, P, 0.10, -0.48, 0.40, 0.48, 0.07)


def g_music(d, P, u):
    for hx in (-0.36, 0.30):
        (x, y) = P(hx, 0.42)
        r = u * 0.20
        d.ellipse([x - r * 1.15, y - r * 0.85, x + r * 1.15, y + r * 0.85], fill=255)
    rrect(d, P, -0.19, -0.50, -0.12, 0.42, 0.02)
    rrect(d, P, 0.47, -0.62, 0.54, 0.34, 0.02)
    d.polygon([P(-0.19, -0.52), P(0.54, -0.68), P(0.54, -0.40), P(-0.19, -0.26)], fill=255)


def glossy_button(S, base, glyph_fn, glyph_tint=(1, 1, 1), frame=0, glyph_scale=1.0):
    S2 = S
    dx, dy = grid(S2)
    r = np.sqrt(dx * dx + dy * dy) / (S2 * 0.46)           # 1.0 = outer edge of the bezel
    ang = np.arctan2(dy, dx)
    out = np.zeros((S2, S2, 4), np.float32)
    # soft contact shadow under the button
    sh = blur_arr(smooth(1.02, 0.96, np.sqrt(dx * dx + (dy - S2 * 0.025) ** 2) / (S2 * 0.46)), S2 * 0.018)
    over(out, np.zeros((S2, S2, 3), np.float32), sh * 0.55)
    aa = smooth(1.0, 0.99, r)
    # chrome bezel: conic highlights (bright top-left, dark bottom-right) + fine ring brushing
    lightdir = math.radians(-135)
    cone = 0.5 + 0.5 * np.cos(ang - lightdir)
    ring_t = smooth(0.80, 1.0, r)
    bez = 0.28 + 0.62 * cone ** 1.4
    bez = bez * (0.94 + 0.06 * np.sin(r * 260)) + 0.10 * (1 - ring_t)
    bez_rgb = np.stack([bez * 0.93, bez * 0.96, bez * 1.0], -1)
    over(out, np.clip(bez_rgb, 0, 1), aa * (r >= 0.0))
    # dark groove between bezel and the face
    groove = smooth(0.835, 0.845, r) * smooth(0.87, 0.855, r)
    over(out, np.zeros((S2, S2, 3), np.float32), groove * 0.85)
    # glass dome face
    rf = r / 0.84
    face_a = smooth(1.0, 0.985, rf) * (rf < 1.0)
    base = np.array(base, np.float32)
    lx, ly = -0.35, -0.45
    fx = (dx / (S2 * 0.46 * 0.84)); fy = (dy / (S2 * 0.46 * 0.84))
    lit = np.clip(1.0 - np.sqrt((fx - lx) ** 2 + (fy - ly) ** 2) * 0.72, 0.0, 1.0)
    shade = 0.30 + 0.95 * lit ** 1.1
    face = base[None, None, :] * shade[..., None]
    # deeper colour toward the rim (thick glass) + subtle inner light at the bottom
    face *= (0.72 + 0.28 * (1 - smooth(0.55, 1.0, rf)))[..., None]
    bottom = smooth(0.15, 1.0, fy) * smooth(0.55, 0.95, rf)
    face += base[None, None, :] * bottom[..., None] * 0.55
    over(out, np.clip(face, 0, 1), face_a)
    # inner edge bevel shadow
    over(out, np.zeros((S2, S2, 3), np.float32), smooth(0.86, 1.0, rf) * face_a * 0.38)
    # glyph with soft drop shadow + bevel emboss
    gm = glyph_mask(S2, glyph_fn)
    if glyph_scale != 1.0:
        sz = int(S2 * glyph_scale)
        gimg = Image.fromarray((gm * 255).astype(np.uint8)).resize((sz, sz), Image.LANCZOS)
        canvas = Image.new('L', (S2, S2), 0)
        canvas.paste(gimg, ((S2 - sz) // 2, (S2 - sz) // 2))
        gm = np.asarray(canvas, np.float32) / 255
    drop = np.roll(np.roll(blur_arr(gm, S2 * 0.012), int(S2 * 0.018), 0), int(S2 * 0.008), 1)
    over(out, np.zeros((S2, S2, 3), np.float32), drop * 0.55 * face_a)
    hi = np.roll(np.roll(gm, int(S2 * 0.006), 0), int(S2 * 0.004), 1)
    top_edge = np.clip(gm - hi, 0, 1)
    gl = np.array(glyph_tint, np.float32)
    gcol = gl[None, None, :] * (0.80 + 0.20 * smooth(-0.6, 0.6, -fy))[..., None]
    gcol = np.clip(gcol + top_edge[..., None] * 0.25, 0, 1)
    over(out, gcol, gm * face_a)
    inner_shadow = blur_arr(1 - gm, S2 * 0.006) * gm
    over(out, np.zeros((S2, S2, 3), np.float32), np.clip(inner_shadow, 0, 1) * 0.15 * face_a)
    # specular reflection of a window on the upper half of the glass
    spec_dir = 1.0 if frame == 0 else 1.12
    ell = ((fx + 0.02) / 0.78) ** 2 + ((fy + 0.52) / 0.40) ** 2
    gloss = smooth(1.0, 0.0, ell) * smooth(-0.05, -0.55, fy) * (rf < 0.97)
    over(out, np.ones((S2, S2, 3), np.float32), gloss * 0.30 * spec_dir * face_a)
    # tiny hot specular dot
    dot = np.exp(-(((fx + 0.45) / 0.07) ** 2 + ((fy + 0.62) / 0.05) ** 2))
    over(out, np.ones((S2, S2, 3), np.float32), np.clip(dot, 0, 1) * 0.65 * face_a)
    # fine grain so it does not look vector-flat
    g = (np.random.default_rng(3).standard_normal((S2, S2)).astype(np.float32)) * 0.012
    out[..., :3] = np.clip(out[..., :3] + g[..., None] * (out[..., 3:4] > 0.5), 0, 1)
    return out


def joystick_base(S):
    dx, dy = grid(S)
    r = np.sqrt(dx * dx + dy * dy) / (S * 0.46)
    ang = np.arctan2(dy, dx)
    out = np.zeros((S, S, 4), np.float32)
    sh = blur_arr(smooth(1.02, 0.96, np.sqrt(dx * dx + (dy - S * 0.02) ** 2) / (S * 0.46)), S * 0.02)
    over(out, np.zeros((S, S, 3), np.float32), sh * 0.5)
    aa = smooth(1.0, 0.992, r)
    cone = 0.5 + 0.5 * np.cos(ang - math.radians(-135))
    bez = 0.22 + 0.55 * cone ** 1.3
    over(out, np.clip(np.stack([bez * 0.95, bez * 0.97, bez], -1), 0, 1), aa)
    # knurled grip ring
    teeth = 0.5 + 0.5 * np.cos(ang * 72)
    ring = smooth(0.90, 0.905, r) * smooth(0.985, 0.97, r)
    grip = (0.10 + 0.10 * teeth)[..., None] * np.ones(3, np.float32)
    over(out, grip, ring * aa * 0.95)
    # concave dish
    rf = r / 0.86
    dish_a = smooth(1.0, 0.985, rf) * (rf < 1.0)
    lx, ly = -0.30, -0.38
    fx, fy = dx / (S * 0.46 * 0.86), dy / (S * 0.46 * 0.86)
    lit = np.clip(0.5 + 0.55 * (np.sqrt((fx - lx) ** 2 + (fy - ly) ** 2) - 0.5), 0, 1)   # concave: lit at bottom-right
    base = np.array([0.18, 0.20, 0.26], np.float32)
    dish = base[None, None, :] * (0.55 + 0.9 * lit)[..., None] * (1.0 - 0.45 * smooth(0.0, 0.8, 1 - rf))[..., None]
    over(out, np.clip(dish, 0, 1), dish_a)
    # concentric engraved rings
    for rad in (0.30, 0.52, 0.72):
        over(out, np.ones((S, S, 3), np.float32), np.exp(-((rf - rad) / 0.006) ** 2) * 0.13 * dish_a)
        over(out, np.zeros((S, S, 3), np.float32), np.exp(-((rf - rad - 0.012) / 0.008) ** 2) * 0.30 * dish_a)
    # direction arrows (N, E, S, W)
    big = S * 2
    im = Image.new('L', (big, big), 0)
    d = ImageDraw.Draw(im)
    u = big * 0.46 * 0.86
    c = big / 2
    for a in range(4):
        th = a * math.pi / 2 - math.pi / 2
        tip = (c + math.cos(th) * u * 0.84, c + math.sin(th) * u * 0.84)
        l = (c + math.cos(th) * u * 0.66 + math.cos(th + math.pi / 2) * u * 0.085,
             c + math.sin(th) * u * 0.66 + math.sin(th + math.pi / 2) * u * 0.085)
        rr_ = (c + math.cos(th) * u * 0.66 - math.cos(th + math.pi / 2) * u * 0.085,
               c + math.sin(th) * u * 0.66 - math.sin(th + math.pi / 2) * u * 0.085)
        d.polygon([tip, l, rr_], fill=255)
    im = im.filter(ImageFilter.GaussianBlur(1.2)).resize((S, S), Image.LANCZOS)
    am = np.asarray(im, np.float32) / 255
    over(out, np.zeros((S, S, 3), np.float32), np.roll(am, 3, 0) * 0.5 * dish_a)
    over(out, np.array([0.86, 0.92, 1.0], np.float32)[None, None, :] * np.ones((S, S, 3), np.float32), am * 0.78 * dish_a)
    over(out, np.ones((S, S, 3), np.float32), smooth(0.9, 1.0, rf) * dish_a * 0.0)
    g = (np.random.default_rng(4).standard_normal((S, S)).astype(np.float32)) * 0.012
    out[..., :3] = np.clip(out[..., :3] + g[..., None] * (out[..., 3:4] > 0.5), 0, 1)
    return out


def joystick_knob(S):
    dx, dy = grid(S)
    r = np.sqrt(dx * dx + dy * dy) / (S * 0.46)
    ang = np.arctan2(dy, dx)
    out = np.zeros((S, S, 4), np.float32)
    sh = blur_arr(smooth(1.02, 0.94, np.sqrt(dx * dx + (dy - S * 0.03) ** 2) / (S * 0.46)), S * 0.025)
    over(out, np.zeros((S, S, 3), np.float32), sh * 0.55)
    aa = smooth(1.0, 0.99, r)
    cone = 0.5 + 0.5 * np.cos(ang - math.radians(-135))
    bez = 0.30 + 0.62 * cone ** 1.4
    over(out, np.clip(np.stack([bez * 0.95, bez * 0.97, bez], -1), 0, 1), aa)
    rf = r / 0.84
    fa = smooth(1.0, 0.985, rf) * (rf < 1.0)
    fx, fy = dx / (S * 0.46 * 0.84), dy / (S * 0.46 * 0.84)
    z = np.sqrt(np.clip(1 - np.minimum(rf, 1) ** 2, 0, 1))
    L = np.array([-0.45, -0.55, 0.70]); L /= np.linalg.norm(L)
    lam = np.clip(fx * L[0] + fy * L[1] + z * L[2], 0, 1)
    base = np.array([0.20, 0.55, 0.95], np.float32)
    col = base[None, None, :] * (0.25 + 0.95 * lam ** 1.2)[..., None]
    col += (np.clip(lam, 0, 1) ** 24)[..., None] * 0.85
    for rad in (0.35, 0.62):
        col *= (1 - 0.18 * np.exp(-((rf - rad) / 0.012) ** 2))[..., None]
    over(out, np.clip(col, 0, 1), fa)
    dot = np.exp(-(((fx + 0.36) / 0.10) ** 2 + ((fy + 0.46) / 0.06) ** 2))
    over(out, np.ones((S, S, 3), np.float32), np.clip(dot, 0, 1) * 0.75 * fa)
    return out


def make_ui():
    S = 512
    items = [
        ('jump', (0.10, 0.50, 0.95), g_jump),
        ('punch', (0.88, 0.14, 0.18), g_punch),
        ('grab', (0.96, 0.62, 0.06), g_grab),
        ('dash', (0.55, 0.22, 0.90), g_dash),
    ]
    for name, base, fn in items:
        b = glossy_button(S, base, fn)
        save((np.clip(b, 0, 1) * 255).astype(np.uint8), f'{UI}/{name}.png')
    save((np.clip(joystick_base(S), 0, 1) * 255).astype(np.uint8), f'{UI}/joystick_bg.png')
    save((np.clip(joystick_knob(256), 0, 1) * 255).astype(np.uint8), f'{UI}/joystick.png')
    for i in (0, 1):
        b = glossy_button(256, (0.16, 0.18, 0.24), g_pause, frame=i)
        save((np.clip(b, 0, 1) * 255).astype(np.uint8), f'{UI}/pause_{i + 1}.png')
        b = glossy_button(256, (0.10, 0.62, 0.52), g_music, frame=i)
        save((np.clip(b, 0, 1) * 255).astype(np.uint8), f'{UI}/music_{i + 1}.png')


if __name__ == '__main__':
    which = set(sys.argv[1:]) or {'lava', 'basalt', 'sky', 'ui'}
    if 'lava' in which:
        make_lava()
    if 'basalt' in which:
        make_basalt()
    if 'sky' in which:
        make_sky()
    if 'ui' in which:
        make_ui()
