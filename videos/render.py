#!/usr/bin/env python3
"""
Etnaset (اتنسيت) — vertical 9:16 short.
Beat grid 152 BPM  ->  bar = 1.578947 s.
Cuts land on bars, 0.9 s crossfades, eased Ken-Burns zoom,
dark blue night grade + vignette + fine grain.
Audio = original vocal_studio.mp3, untouched (no tempo/pitch change).
"""
import os, subprocess, sys

FF = "/tmp/venv/lib/python3.11/site-packages/imageio_ffmpeg/binaries/ffmpeg-linux-x86_64-v9.0.2"
ROOT = "/home/user/-"
OUT = os.path.join(ROOT, "work/out")
os.makedirs(OUT, exist_ok=True)
AUDIO = os.path.join(ROOT, "google_drive/PTT-20261210-WA0241_vocal_studio.mp3")
SHOTS = os.path.join(ROOT, "work/final_shots")
FPS, W, H = 30, 1080, 1920
XF = 0.9
E = 61.95
BAR = 60.0 / 152.0 * 4

# (still, start bar, zoom dir, drift x, drift y, extra drift amplitude)
PLAN = [
    ("S01.jpg",  0,  "in",   0,  10, 2),   # moon — cold intro
    ("S02.jpg",  2,  "out",  0,   0, 2),   # empty gas station
    ("S17.jpg",  3,  "in",   5,   0, 3),   # lone walker in the night
    ("S05.jpg",  4,  "in",  -6,  -6, 2),   # her, on the bus  (verse 1)
    ("S06.jpg",  6,  "out",  0,   0, 2),   # bridge at dusk
    ("S09.jpg",  8,  "in",   0,   8, 3),   # empty crossing
    ("S13.jpg", 10,  "out",  0,   0, 3),   # city from above  (chorus 1)
    ("S12.jpg", 11,  "in",   0,   6, 2),   # tunnel tracks
    ("S19.jpg", 12,  "out",  0,   0, 2),   # under the bridge
    ("S16.jpg", 13,  "in",  -6,   0, 3),   # neon side-street
    ("S10.jpg", 14,  "out",  0,   0, 2),   # village in the mist
    ("S11.jpg", 16,  "in",   0,   0, 2),   # cold sea
    ("S14.jpg", 18,  "in",   4,   0, 2),   # lone figure on the platform
    ("S15.jpg", 20,  "out",  0,   0, 2),   # stars over the mountain
    ("S05.jpg", 22,  "in",  -5,  -4, 2),   # her again (verse 2)
    ("S09.jpg", 24,  "in",   0,   6, 3),   # the crossing
    ("S16.jpg", 26,  "out",  4,   0, 2),   # neon street
    ("S02.jpg", 28,  "out",  0,   0, 2),   # empty gas station (chorus 2)
    ("S06.jpg", 30,  "in",   0,   4, 2),   # bridge
    ("S03.jpg", 32,  "out", -4,   0, 2),   # rain on the street
    ("S17.jpg", 34,  "in",   4,   0, 2),   # the walker, far away
    ("S11.jpg", 36,  "out",  0,   0, 1),   # sea
    ("S01.jpg", 37,  "out",  0,   0, 1),   # back to the moon
]

GRADE = (
    "scale=in_range=full:out_range=tv,"
    "colorbalance=rs=-0.05:gs=-0.012:bs=0.10:rm=-0.035:bm=0.075:rh=-0.02:bh=0.05,"
    "eq=gamma=0.94:contrast=1.06:saturation=0.80:brightness=-0.02,"
    "colorchannelmixer=rr=0.93:gg=0.98:bb=1.05,"
    "vignette=angle=PI/4.6,"
    "noise=alls=3:allf=t,"
    "format=yuv420p"
)


def zoom_expr(mode, dx, dy, amp, frames):
    d = max(frames - 1, 1)
    p = f"(on/{d})"
    e = f"({p}*{p}*(3-2*{p}))"          # smoothstep
    z = f"1+0.12*{e}" if mode == "in" else f"1.12-0.12*{e}"
    sx = f"{amp}*sin(on/41)" if amp else "0"
    sy = f"{amp}*0.6*cos(on/53)" if amp else "0"
    x = f"iw/2-(iw/zoom/2)+({dx})*({e}-0.5)+({sx})"
    y = f"ih/2-(ih/zoom/2)+({dy})*({e}-0.5)+({sy})"
    return f"zoompan=z='{z}':x='{x}':y='{y}':d={frames}:s={W}x{H}:fps={FPS}"


def build():
    n = len(PLAN)
    starts = [b * BAR for _, b, _, _, _, _ in PLAN]
    inputs, fg = [], []
    for i, (f, b, mode, dx, dy, amp) in enumerate(PLAN):
        p = os.path.join(SHOTS, f)
        if not os.path.exists(p):
            sys.exit("missing " + p)
        inputs += ["-i", p]
        dur = (starts[i + 1] - starts[i] + XF) if i < n - 1 else (E - starts[i] + 0.2)
        frames = max(2, int(round(dur * FPS)))
        fg.append(f"[{i}:v]{zoom_expr(mode, dx, dy, amp, frames)},{GRADE},setsar=1[v{i}]")
    cur = "v0"
    for i in range(1, n):
        fg.append(f"[{cur}][v{i}]xfade=transition=fade:duration={XF}:offset={starts[i]:.4f}[x{i}]")
        cur = f"x{i}"
    fg.append(f"[{cur}]fade=t=in:st=0:d=1.4,fade=t=out:st={E-1.9:.2f}:d=1.9[vout]")
    return inputs, ";\n".join(fg), n


def main():
    test = "--test" in sys.argv
    inputs, graph, n = build()
    open(os.path.join(OUT, "graph.txt"), "w").write(graph)
    base = [FF, "-hide_banner", "-loglevel", "warning", "-y"] + inputs
    if test:
        cmd = base + ["-filter_complex", graph, "-map", "[vout]", "-t", "14",
                      "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
                      "-pix_fmt", "yuv420p", os.path.join(OUT, "test.mp4")]
    else:
        cmd = base + ["-i", AUDIO, "-filter_complex", graph,
                      "-map", "[vout]", "-map", f"{n}:a",
                      "-c:v", "libx264", "-preset", "slow", "-crf", "20",
                      "-profile:v", "high", "-level", "4.2", "-pix_fmt", "yuv420p",
                      "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-color_range", "tv", "-x264-params", "aq-mode=3",
                      "-r", str(FPS), "-g", "60",
                      "-c:a", "aac", "-b:a", "320k", "-ar", "48000",
                      "-t", f"{E}", "-movflags", "+faststart",
                      os.path.join(OUT, "Etnaset_9x16_1080p30.mp4")]
    print("shorts:", n, "| graph chars:", len(graph))
    r = subprocess.run(cmd)
    print("ffmpeg exit", r.returncode)
    return r.returncode


if __name__ == "__main__":
    sys.exit(main())
