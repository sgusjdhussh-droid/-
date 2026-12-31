"""Pure-python generator for the water / ice surfaces and sprites.

The arena is now water-only: the death floor is a bright pool of water and the
rocks around it are pale ice. This script writes those textures without numpy
or Pillow (the other generators in this folder need both, which is not
available on every machine), so the art can always be regenerated:

    python3 tools/generate_ice_textures.py

Outputs (512x512, tileable):
    assets/textures/realistic/water_albedo.png
    assets/textures/realistic/water_normal.png
    assets/textures/realistic/water_emission.png
    assets/textures/realistic/ice_albedo.png
    assets/textures/realistic/ice_normal.png
Sprites (64x64, RGBA):
    assets/textures/realistic/water_bubble.png
    assets/textures/realistic/water_splash.png
"""
import math
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "assets", "textures", "realistic")
N = 512


# ---------------------------------------------------------------------------
# PNG writer (RGBA, 8 bit)

def write_png(path, width, height, pixels):
    raw = bytearray()
    for row in pixels:
        raw.append(0)  # filter: none
        raw.extend(row)
    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))
    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(bytes(raw), 9))
    png += chunk(b"IEND", b"")
    with open(path, "wb") as handle:
        handle.write(png)
    print("wrote", os.path.relpath(path, ROOT))


def clamp01(v):
    return 0.0 if v < 0.0 else (1.0 if v > 1.0 else v)


def smoothstep(edge0, edge1, x):
    if edge1 <= edge0:
        return 0.0 if x < edge0 else 1.0
    t = clamp01((x - edge0) / (edge1 - edge0))
    return t * t * (3.0 - 2.0 * t)


def lerp(a, b, t):
    return a + (b - a) * t


# ---------------------------------------------------------------------------
# Tileable jittered-cell (Worley) field

def cell_field(cells, seed):
    """Returns (f1, f2, cell_id) grids. f1/f2 are distances in cell units."""
    rng = _Rng(seed)
    jitter = []
    for cy in range(cells):
        for cx in range(cells):
            jitter.append((0.18 + 0.64 * rng.next(), 0.18 + 0.64 * rng.next()))
    f1 = [0.0] * (N * N)
    f2 = [0.0] * (N * N)
    cid = [0] * (N * N)
    span = N / cells
    wrap = N  # one full texture is added/subtracted when a neighbour wraps
    for y in range(N):
        gy = int(y // span)
        base = y * N
        for x in range(N):
            gx = int(x // span)
            best = best2 = 1e9
            best_id = 0
            for oy in (-1, 0, 1):
                uy = gy + oy
                py = uy % cells
                for ox in (-1, 0, 1):
                    ux = gx + ox
                    px = ux % cells
                    jx, jy = jitter[py * cells + px]
                    # Unwrapped feature position: the jitter belongs to the
                    # wrapped cell, so the wrap offset is added back here.
                    fx = (px + jx) * span + (ux - px) * wrap
                    fy = (py + jy) * span + (uy - py) * wrap
                    dx = x - fx
                    dy = y - fy
                    d = math.sqrt(dx * dx + dy * dy)
                    if d < best:
                        best2 = best
                        best = d
                        best_id = py * cells + px
                    elif d < best2:
                        best2 = d
            idx = base + x
            f1[idx] = best / span
            f2[idx] = best2 / span
            cid[idx] = best_id
    return f1, f2, cid


class _Rng:
    """Small deterministic LCG so the art is reproducible everywhere."""

    def __init__(self, seed):
        self.state = (seed * 6364136223846793005 + 1442695040888963407) & ((1 << 64) - 1)

    def next(self):
        self.state = (self.state * 6364136223846793005 + 1442695040888963407) & ((1 << 64) - 1)
        return ((self.state >> 33) & 0xFFFFFFFF) / float(1 << 31)


def value_noise(seed, cells):
    """Tileable smooth value noise in [0,1]."""
    rng = _Rng(seed)
    lattice = [[rng.next() for _ in range(cells)] for _ in range(cells)]
    step = N / cells
    out = [0.0] * (N * N)
    for y in range(N):
        fy = y / step
        iy = int(fy) % cells
        ty = fy - int(fy)
        ty = ty * ty * (3.0 - 2.0 * ty)
        y0 = iy % cells
        y1 = (iy + 1) % cells
        for x in range(N):
            fx = x / step
            ix = int(fx) % cells
            tx = fx - int(fx)
            tx = tx * tx * (3.0 - 2.0 * tx)
            x0 = ix % cells
            x1 = (ix + 1) % cells
            v00 = lattice[y0][x0]
            v10 = lattice[y0][x1]
            v01 = lattice[y1][x0]
            v11 = lattice[y1][x1]
            v = lerp(lerp(v00, v10, tx), lerp(v01, v11, tx), ty)
            out[y * N + x] = v
    return out


def fbm(seed, octaves=3, base_cells=4):
    total = [0.0] * (N * N)
    amp = 1.0
    norm = 0.0
    for o in range(octaves):
        noise = value_noise(seed + o * 17, base_cells * (2 ** o))
        for i in range(N * N):
            total[i] += noise[i] * amp
        norm += amp
        amp *= 0.5
    for i in range(N * N):
        total[i] /= norm
    return total


def normal_map(height):
    """Builds a tangent-space normal map (RGB) from a height grid."""
    rows = []
    for y in range(N):
        row = bytearray()
        ym = (y - 1) % N
        yp = (y + 1) % N
        base = y * N
        for x in range(N):
            xm = (x - 1) % N
            xp = (x + 1) % N
            dx = (height[base + xp] - height[base + xm]) * 6.0
            dy = (height[yp * N + x] - height[ym * N + x]) * 6.0
            length = math.sqrt(dx * dx + dy * dy + 1.0)
            nx = -dx / length
            ny = -dy / length
            nz = 1.0 / length
            row += bytes((int(nx * 0.5 + 0.5) * 255,
                          int(ny * 0.5 + 0.5) * 255,
                          int(nz * 0.5 + 0.5) * 255,
                          255))
        rows.append(row)
    return rows


def write_rgb(path, rows):
    write_png(path, N, N, rows)


# ---------------------------------------------------------------------------
# Water: bright pool with soft ripples and pale caustic streaks.

def build_water():
    f1, f2, _ = cell_field(10, 4242)
    ripple = fbm(91, octaves=3, base_cells=6)
    fine = fbm(17, octaves=2, base_cells=16)
    height = [0.0] * (N * N)
    albedo = []
    emission = []
    for i in range(N * N):
        edge = f2[i] - f1[i]                 # 0 on a cell border
        crack = 1.0 - smoothstep(0.0, 0.22, edge)
        wave = math.sin(ripple[i] * math.pi * 2.0) * 0.5 + 0.5
        height[i] = wave * 0.55 + fine[i] * 0.18 - crack * 0.25
        # Sunlit pool-water palette: still light, but saturated enough that the
        # surface reads as blue water (not white) under the bright sky and at
        # grazing angles, where specular sky reflection washes it out.
        base = 0.45 + 0.35 * wave + 0.12 * fine[i]
        r = 0.22 + 0.38 * base
        g = 0.48 + 0.34 * base
        b = 0.72 + 0.26 * base
        # Slightly deeper blue along the cell borders so the ripple pattern
        # stays visible from gameplay distance.
        shade = 1.0 - crack * 0.16
        r *= shade
        g *= shade
        b *= shade
        streak = smoothstep(0.55, 0.95, wave) * 0.55
        r = min(1.0, r + streak * 0.35)
        g = min(1.0, g + streak * 0.20)
        b = min(1.0, b + streak * 0.10)
        albedo.append((int(clamp01(r) * 255), int(clamp01(g) * 255), int(clamp01(b) * 255), 255))
        e = 0.30 + 0.45 * streak + 0.15 * crack
        emission.append((int(clamp01(e * 0.80) * 255), int(clamp01(e * 0.92) * 255), 255, 255))
    write_rgb(os.path.join(OUT, "water_albedo.png"), _rows(albedo))
    write_rgb(os.path.join(OUT, "water_normal.png"), normal_map(height))
    write_rgb(os.path.join(OUT, "water_emission.png"), _rows(emission))


# ---------------------------------------------------------------------------
# Ice: pale crystalline slabs with bright cracks.

def build_ice():
    f1, f2, cid = cell_field(7, 7331)
    grain = fbm(303, octaves=3, base_cells=8)
    height = [0.0] * (N * N)
    albedo = []
    for i in range(N * N):
        edge = f2[i] - f1[i]
        crack = 1.0 - smoothstep(0.0, 0.14, edge)
        facet = (f1[i] % 1.0) * 0.25
        height[i] = 0.55 - crack * 0.75 + facet * 0.4 + grain[i] * 0.12
        shade = 0.80 + 0.16 * facet + 0.08 * grain[i]
        r = 0.90 * shade
        g = 0.96 * shade
        b = 1.00 * shade
        # Cracks read as bright white lines, like light through frozen water.
        r = lerp(r, 1.0, crack * 0.85)
        g = lerp(g, 1.0, crack * 0.85)
        b = lerp(b, 1.0, crack * 0.70)
        albedo.append((int(clamp01(r) * 255), int(clamp01(g) * 255), int(clamp01(b) * 255), 255))
    write_rgb(os.path.join(OUT, "ice_albedo.png"), _rows(albedo))
    write_rgb(os.path.join(OUT, "ice_normal.png"), normal_map(height))


def _rows(pixels):
    rows = []
    for y in range(N):
        row = bytearray()
        for x in range(N):
            row += bytes(pixels[y * N + x])
        rows.append(row)
    return rows


# ---------------------------------------------------------------------------
# Sprites

def build_bubble(size=64):
    rows = []
    for y in range(size):
        row = bytearray()
        for x in range(size):
            dx = (x + 0.5) / size * 2.0 - 1.0
            dy = (y + 0.5) / size * 2.0 - 1.0
            d = math.sqrt(dx * dx + dy * dy)
            alpha = smoothstep(1.0, 0.82, d)
            rim = smoothstep(0.95, 0.78, d) * smoothstep(0.62, 0.80, d)
            highlight = smoothstep(0.34, 0.0, math.sqrt((dx + 0.34) ** 2 + (dy + 0.36) ** 2))
            r = 0.78 + 0.22 * rim + 0.20 * highlight
            g = 0.92 + 0.08 * rim + 0.08 * highlight
            b = 1.0
            row += bytes((int(clamp01(r) * 255), int(clamp01(g) * 255), int(clamp01(b) * 255),
                          int(clamp01(alpha * (0.35 + 0.45 * rim + 0.35 * highlight)) * 255)))
        rows.append(row)
    write_png(os.path.join(OUT, "water_bubble.png"), size, size, rows)


def build_splash(size=64):
    rows = []
    for y in range(size):
        row = bytearray()
        for x in range(size):
            dx = (x + 0.5) / size * 2.0 - 1.0
            dy = (y + 0.5) / size * 2.0 - 1.0
            d = math.sqrt(dx * dx + dy * dy)
            core = smoothstep(0.85, 0.25, d)
            drop = smoothstep(0.5, 0.0, abs(dx) * 0.8 + abs(dy) * 1.6 - 0.35)
            alpha = clamp01(core * 0.75 + drop * 0.45)
            row += bytes((int(0.72 * 255), int(0.90 * 255), 255, int(alpha * 255)))
        rows.append(row)
    write_png(os.path.join(OUT, "water_splash.png"), size, size, rows)


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    build_water()
    build_ice()
    build_bubble()
    build_splash()
    print("ice + water art regenerated")
