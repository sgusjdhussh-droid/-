#!/usr/bin/env python3
"""Create the original V9.2 game-audio set without external recordings.

All samples are synthesized deterministically from equations/noise seeded below.
Running this file replaces assets/audio with the same source WAV files.
"""
from __future__ import annotations

import hashlib
import math
import shutil
import wave
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "assets" / "audio"
SFX_RATE = 44_100
LOOP_RATE = 22_050
RNG = np.random.default_rng(92026)


def envelope(n: int, attack: float = 0.02, release: float = 0.12, power: float = 1.5) -> np.ndarray:
    x = np.linspace(0.0, 1.0, n, endpoint=False)
    a = np.minimum(1.0, x / max(attack, 1e-5))
    r = np.minimum(1.0, (1.0 - x) / max(release, 1e-5))
    return a * np.power(np.maximum(r, 0.0), power)


def sweep(duration: float, f0: float, f1: float, amp: float = 1.0, phase: float = 0.0, rate: int = SFX_RATE) -> np.ndarray:
    n = int(duration * rate)
    f = np.linspace(f0, f1, n, endpoint=False)
    ph = phase + 2.0 * np.pi * np.cumsum(f) / rate
    return np.sin(ph) * amp


def filtered_noise(duration: float, cutoff: float = 0.08, rate: int = SFX_RATE) -> np.ndarray:
    n = int(duration * rate)
    raw = RNG.uniform(-1.0, 1.0, n)
    out = np.empty(n, dtype=np.float64)
    value = 0.0
    for i, sample in enumerate(raw):
        value += (sample - value) * cutoff
        out[i] = value
    peak = np.max(np.abs(out)) or 1.0
    return out / peak


def mix(duration: float, parts: list[tuple[float, np.ndarray]], rate: int = SFX_RATE) -> np.ndarray:
    out = np.zeros(int(duration * rate), dtype=np.float64)
    for start, data in parts:
        begin = int(start * rate)
        end = min(len(out), begin + len(data))
        if end > begin:
            out[begin:end] += data[: end - begin]
    return out


def soften(data: np.ndarray, drive: float = 1.2) -> np.ndarray:
    data = np.tanh(data * drive)
    peak = float(np.max(np.abs(data))) if data.size else 1.0
    return data * (0.72 / max(peak, 1e-9))


def write_wav(path: Path, samples: np.ndarray, rate: int) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    if samples.ndim == 1:
        samples = samples[:, None]
    pcm = np.round(np.clip(samples, -1.0, 1.0) * 32767.0).astype("<i2")
    with wave.open(str(path), "wb") as handle:
        handle.setnchannels(samples.shape[1])
        handle.setsampwidth(2)
        handle.setframerate(rate)
        handle.writeframes(pcm.tobytes())


def make_sfx() -> dict[str, np.ndarray]:
    e = envelope
    sounds: dict[str, np.ndarray] = {}

    x = sweep(0.09, 560, 330, 0.65) * e(int(0.09 * SFX_RATE), 0.035, 0.45, 2.3)
    x += filtered_noise(0.09, 0.13) * e(len(x), 0.02, 0.6, 2.8) * 0.12
    sounds["click_1"] = x
    sounds["click_2"] = sweep(0.075, 470, 290, 0.6) * e(int(0.075 * SFX_RATE), 0.04, 0.5, 2.5)

    x = sweep(0.25, 255, 620, 0.62) * e(int(0.25 * SFX_RATE), 0.08, 0.28, 1.45)
    x += sweep(0.25, 510, 1240, 0.12) * e(len(x), 0.1, 0.32, 1.8)
    sounds["jump_1"] = x

    x = filtered_noise(0.27, 0.055) * e(int(0.27 * SFX_RATE), 0.025, 0.38, 2.0) * 0.28
    x += sweep(0.27, 145, 62, 0.75) * e(len(x), 0.045, 0.4, 1.9)
    sounds["land_1"] = x

    airy = filtered_noise(0.34, 0.025) * e(int(0.34 * SFX_RATE), 0.35, 0.3, 1.4) * 0.24
    bump = mix(0.34, [(0.1, sweep(0.22, 245, 105, 0.72) * e(int(0.22 * SFX_RATE), 0.05, 0.45, 1.8))])
    sounds["push_1"] = airy + bump

    x = filtered_noise(0.34, 0.09) * e(int(0.34 * SFX_RATE), 0.02, 0.42, 2.2) * 0.30
    x += sweep(0.34, 185, 58, 0.82) * e(len(x), 0.035, 0.42, 1.7)
    sounds["hit_1"] = x
    x = filtered_noise(0.31, 0.07) * e(int(0.31 * SFX_RATE), 0.025, 0.38, 2.0) * 0.26
    x += sweep(0.31, 160, 52, 0.8) * e(len(x), 0.035, 0.45, 1.55)
    sounds["hit_2"] = x

    x = sweep(0.68, 690, 185, 0.58) * e(int(0.68 * SFX_RATE), 0.12, 0.18, 1.15)
    x += sweep(0.68, 345, 92, 0.28) * e(len(x), 0.12, 0.18, 1.2)
    sounds["fall_1"] = x

    for variant, (f0, f1) in enumerate(((480, 210), (420, 165)), 1):
        x = filtered_noise(0.35, 0.16) * e(int(0.35 * SFX_RATE), 0.02, 0.38, 2.4) * 0.38
        tone = sweep(0.22, f0, f1, 0.28) * e(int(0.22 * SFX_RATE), 0.04, 0.42, 2.0)
        x[:len(tone)] += tone
        sounds[f"crack_{variant}"] = x

    for i, note in enumerate((440.0, 523.25, 659.25), 1):
        x = sweep(0.2, note, note, 0.58) * e(int(0.2 * SFX_RATE), 0.07, 0.32, 1.7)
        x += sweep(0.2, note * 2, note * 2, 0.11) * e(len(x), 0.09, 0.35, 2.0)
        sounds[f"countdown_{i}"] = x

    x = np.zeros(int(0.58 * SFX_RATE))
    for start, freq in ((0.0, 659.25), (0.12, 783.99), (0.24, 987.77)):
        note = sweep(0.32, freq, freq, 0.42) * e(int(0.32 * SFX_RATE), 0.06, 0.34, 1.5)
        x[int(start * SFX_RATE): int(start * SFX_RATE) + len(note)] += note
    sounds["go_1"] = x

    x = np.zeros(int(1.08 * SFX_RATE))
    for i in range(3):
        for offset, freq in ((0.0, 466.16), (0.17, 587.33)):
            note = sweep(0.16, freq, freq, 0.38) * e(int(0.16 * SFX_RATE), 0.1, 0.38, 1.6)
            begin = int((i * 0.34 + offset) * SFX_RATE)
            x[begin:begin+len(note)] += note
    sounds["alarm_1"] = x

    x = np.zeros(int(0.38 * SFX_RATE))
    for start, freq in ((0.0, 659.25), (0.08, 880.0), (0.16, 987.77)):
        note = sweep(0.22, freq, freq, 0.34) * e(int(0.22 * SFX_RATE), 0.06, 0.36, 1.8)
        begin = int(start * SFX_RATE)
        x[begin:begin+len(note)] += note
    sounds["pickup_1"] = x

    x = np.zeros(int(1.55 * SFX_RATE))
    for i, freq in enumerate((523.25, 659.25, 783.99, 1046.5, 783.99, 1046.5)):
        note = sweep(0.48, freq, freq, 0.34) * e(int(0.48 * SFX_RATE), 0.07, 0.32, 1.4)
        begin = int(i * 0.17 * SFX_RATE)
        x[begin: begin + len(note)] += note
    pad_env = e(int(0.8 * SFX_RATE), 0.15, 0.2, 1.0)
    for freq in (261.63, 329.63, 392.0):
        pad = sweep(0.8, freq, freq, 0.12) * pad_env
        begin = int(0.72 * SFX_RATE)
        x[begin: begin + len(pad)] += pad
    sounds["victory_1"] = x

    for name, f0 in (("footstep_a_1", 112.0), ("footstep_b_1", 126.0)):
        x = filtered_noise(0.13, 0.045) * e(int(0.13 * SFX_RATE), 0.025, 0.5, 2.8) * 0.21
        x += sweep(0.13, f0, f0 * 0.53, 0.55) * e(len(x), 0.03, 0.48, 2.3)
        sounds[name] = x

    x = filtered_noise(0.46, 0.018) * e(int(0.46 * SFX_RATE), 0.45, 0.28, 1.3) * 0.62
    x += sweep(0.46, 185, 95, 0.15) * e(len(x), 0.42, 0.3, 1.5)
    sounds["whoosh_1"] = x
    return {name: soften(data) for name, data in sounds.items()}


def add_note(track: np.ndarray, start: float, duration: float, freq: float, amp: float, rate: int = LOOP_RATE) -> None:
    begin = int(start * rate)
    n = min(int(duration * rate), len(track) - begin)
    if n <= 0:
        return
    t = np.arange(n) / rate
    env = envelope(n, 0.08, 0.25, 1.2)
    track[begin:begin+n] += (np.sin(2*np.pi*freq*t) + 0.18*np.sin(4*np.pi*freq*t)) * env * amp


def make_music_layers() -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    eighth = 0.3
    length = 9.6
    n = int(length * LOOP_RATE)
    base = np.zeros(n)
    pulse = np.zeros(n)
    chaos = np.zeros(n)
    midi = lambda m: 440.0 * 2.0 ** ((m - 69) / 12.0)
    melody = (
        (74, 75, 78, 75, 74, None, 70, None),
        (69, 70, 74, 75, 78, None, 75, None),
        (79, 78, 75, 74, 75, 78, 79, None),
        (78, 75, 74, 70, 69, 70, 74, None),
    )
    bass_notes = (38, 38, 43, 45)
    for bar in range(4):
        t0 = bar * 2.4
        add_note(base, t0, 2.35, midi(bass_notes[bar]), 0.12)
        add_note(base, t0, 2.35, midi(50), 0.035)
        for beat in range(8):
            at = t0 + beat * eighth
            if beat in (0, 4):
                kick = sweep(0.2, 145, 54, 0.42, rate=LOOP_RATE) * envelope(int(0.2*LOOP_RATE), 0.03, 0.45, 1.9)
                base[int(at*LOOP_RATE):int(at*LOOP_RATE)+len(kick)] += kick
            if beat in (1, 3, 6):
                hat = filtered_noise(0.055, 0.11, LOOP_RATE) * envelope(int(0.055*LOOP_RATE), 0.03, 0.65, 2.8) * 0.055
                base[int(at*LOOP_RATE):int(at*LOOP_RATE)+len(hat)] += hat
            note = melody[bar][beat]
            if note is not None:
                add_note(base, at, 0.46, midi(note), 0.16)
            add_note(pulse, at, 0.16, midi(bass_notes[bar] + 12), 0.14)
            hat = filtered_noise(0.045, 0.15, LOOP_RATE) * envelope(int(0.045*LOOP_RATE), 0.02, 0.7, 3.0) * 0.07
            pulse[int(at*LOOP_RATE):int(at*LOOP_RATE)+len(hat)] += hat
            for half in (0.0, eighth * 0.5):
                at2 = at + half
                hat2 = filtered_noise(0.035, 0.18, LOOP_RATE) * envelope(int(0.035*LOOP_RATE), 0.02, 0.75, 3.0) * 0.06
                chaos[int(at2*LOOP_RATE):int(at2*LOOP_RATE)+len(hat2)] += hat2
            if beat % 2 == 0:
                kick2 = sweep(0.16, 125, 48, 0.32, rate=LOOP_RATE) * envelope(int(0.16*LOOP_RATE), 0.03, 0.5, 1.8)
                chaos[int(at*LOOP_RATE):int(at*LOOP_RATE)+len(kick2)] += kick2
    for i in range(16):
        at = 7.2 + i * 0.13
        if at + 0.12 >= length:
            break
        add_note(chaos, at, 0.12, 1500.0 if i % 2 == 0 else 1880.0, 0.06)
    # The loop boundaries are already at zero except sustained tails; short crossfades make them seamless.
    fade = int(0.08 * LOOP_RATE)
    for track in (base, pulse, chaos):
        track[:fade] *= np.linspace(0.0, 1.0, fade)
        track[-fade:] *= np.linspace(1.0, 0.0, fade)
    return tuple(soften(track, 1.05) for track in (base, pulse, chaos))


def make_ambience() -> tuple[np.ndarray, np.ndarray]:
    duration = 6.0
    n = int(duration * LOOP_RATE)
    t = np.arange(n) / LOOP_RATE
    # Integer-cycle partials guarantee matching endpoints.
    wind = np.zeros(n)
    for cycles, amp, phase in ((3, .18, .2), (7, .12, 1.1), (13, .07, 2.0), (29, .035, .7), (53, .018, 2.7)):
        wind += np.sin(2*np.pi*cycles*t/duration + phase) * amp
    wind += filtered_noise(duration, 0.006, LOOP_RATE) * 0.11
    wind *= 0.55 + 0.2*np.sin(2*np.pi*2*t/duration)

    bubbles = np.zeros(n)
    for i, at in enumerate(np.linspace(0.25, 5.5, 18)):
        dur = 0.10 + (i % 4) * 0.025
        chirp = sweep(dur, 260 + (i % 5)*70, 520 + (i % 5)*110, 0.18, rate=LOOP_RATE)
        chirp *= envelope(len(chirp), 0.12, 0.34, 1.7)
        begin = int(at * LOOP_RATE)
        bubbles[begin:begin+len(chirp)] += chirp
    bubbles += wind * 0.10
    fade = int(0.12 * LOOP_RATE)
    for track in (wind, bubbles):
        track[:fade] *= np.linspace(0.0, 1.0, fade)
        track[-fade:] *= np.linspace(1.0, 0.0, fade)
    # Gentle stereo width without phase tricks that collapse badly on phones.
    wind_st = np.column_stack((wind, np.roll(wind, 311)))
    bubble_st = np.column_stack((bubbles, np.roll(bubbles, 173)))
    return soften(wind_st, 0.9) * 0.62, soften(bubble_st, 0.9) * 0.62


def main() -> None:
    if OUT.exists():
        shutil.rmtree(OUT)
    (OUT / "original_sfx").mkdir(parents=True)
    for name, samples in make_sfx().items():
        write_wav(OUT / "original_sfx" / f"{name}.wav", samples, SFX_RATE)
    base, pulse, chaos = make_music_layers()
    for name, samples in (("music", base), ("music_pulse", pulse), ("music_chaos", chaos)):
        stereo = np.column_stack((samples, np.roll(samples, 37)))
        write_wav(OUT / f"{name}.wav", stereo, LOOP_RATE)
    wind, bubbles = make_ambience()
    write_wav(OUT / "ambience" / "wind_loop.wav", wind, LOOP_RATE)
    write_wav(OUT / "ambience" / "bubbles_loop.wav", bubbles, LOOP_RATE)

    wavs = sorted(OUT.rglob("*.wav"))
    manifest = [
        "LAST ONE FALLS V9.2 — ORIGINAL AUDIO MANIFEST",
        "",
        "All WAV files in this directory were synthesized from scratch for this project",
        "by tools/generate_original_audio.py. No recording, sample pack, speech model,",
        "stock music, or pre-existing game audio was used.",
        "",
        "Format: original effects 44.1 kHz mono; music/ambience 22.05 kHz stereo, 16-bit PCM.",
        "License: project-owned original assets; distributed as part of Last One Falls.",
        "",
        "SHA-256:",
    ]
    for path in wavs:
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        manifest.append(f"{digest}  {path.relative_to(OUT).as_posix()}")
    (OUT / "ORIGINAL_AUDIO_MANIFEST.txt").write_text("\n".join(manifest) + "\n", encoding="utf-8")
    print(f"Wrote {len(wavs)} original WAV files to {OUT}")


if __name__ == "__main__":
    main()
