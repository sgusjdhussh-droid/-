# اتنسيت — MUSlim · Short vertical film (9:16)

**الملف النهائي:** `videos/Etnaset_9x16_1080p30.mp4`

| Spec | Value |
|---|---|
| Resolution | 1080 × 1920 (9:16) |
| Frame rate | 30 fps |
| Codec | H.264 High, BT.709, yuv420p, faststart |
| Audio | AAC 320 kbps / 48 kHz stereo |
| Length | 61.97 s |
| Loudness | peak −1.6 dB, mean −14.8 dB (identical to source) |

## Audio

`google_drive/PTT-20261210-WA0241_vocal_studio.mp3` (320 kbps, 61.95 s) is muxed
**as-is** — no time-stretch, no pitch shift, no extra music, no added sound FX.
Only re-encode is to AAC for the MP4 container.

Beat grid detected with librosa: **152 BPM → bar = 1.5789 s**.
Every cut lands on a bar line (t = 0, 3.16, 4.74, 6.32, …).

## Edit structure (23 shots, 0.9 s crossfades)

| Bars | Time | Still | Beat |
|---|---|---|---|
| 0–2 | 0.0–3.2 | Crescent moon | cold open, fade-in |
| 2–3 | 3.2–4.7 | Empty gas station | «ما بقتش عارف أعمل إيه» |
| 3–4 | 4.7–6.3 | Lone walker, night street | verse 1 |
| 4–6 | 6.3–9.5 | Her, on the bus | «سايبه وعارف روحي فيه» |
| 6–8 | 9.5–12.6 | Bridge at dusk | «كل شيء إلا الفراق» |
| 8–10 | 12.6–15.8 | Empty crossing | «عمري ما إتخيلت…» |
| 10–12 | 15.8–18.9 | City from above | **chorus 1** «وإتنسيت» |
| 12–14 | 18.9–22.1 | Tunnel tracks → under the bridge | chorus tail |
| 14–16 | 22.1–25.3 | Village in the mist | verse 2 «طال الغياب» |
| 16–18 | 25.3–28.4 | Cold sea | «ومش تحت طوعي» |
| 18–20 | 28.4–31.6 | Lone figure on platform | «قلبي إتقسم نصين» |
| 20–22 | 31.6–34.7 | Stars over the mountain | «هخسر مرتين» |
| 22–24 | 34.7–37.9 | Her again | memory |
| 24–26 | 37.9–41.1 | The crossing | **chorus 2** «وإتنسيت» |
| 26–28 | 41.1–44.2 | Neon side-street | chorus tail |
| 28–30 | 44.2–47.4 | Empty gas station | «من البداية ما حبتنيش» |
| 30–32 | 47.4–50.5 | Bridge | «إمشي وما ترميلي السلام» |
| 32–34 | 50.5–53.7 | Rain on the street | final chorus |
| 34–36 | 53.7–56.8 | The walker, far away | fade of the song |
| 36–38 | 56.8–59.9 | Sea | outro |
| 37–end | 58.4–62.0 | Moon | fade to black |

## Look

* Dark-blue night grade: cool shadows (`colorbalance` +`bs`, −`rs`), desaturated
  80 %, gamma 0.94, contrast 1.06, gentle blue channel lift.
* Night vignette (`angle=PI/4.6`) and very fine temporal grain (`noise=alls=3`).
* Slow Ken-Burns zoom 1.00→1.12 with smoothstep easing plus a sub-pixel float
  drift, so nothing ever feels static or mechanical.
* No text, no logos, no watermarks, no AI-generated frames — photographic
  stills only.

## Sources (all real photography, free licences)

| File | Source |
|---|---|
| S01 moon | Unsplash (via SleepyCatHey/CozyPixels, `ign_unsplash10`) |
| S02 gas station | Unsplash (via dharmx/walls, `dreamcore/a_gas_station_at_night`) |
| S03 rain + cones | Unsplash (via dharmx/walls, `apocalypse/a_building_with_traffic_cones_and_cars_in_the_rain`) |
| S04 izakaya | Unsplash (via SleepyCatHey/CozyPixels, `ign_unsplash21`, 7952×5304) |
| S05 her on the bus | Unsplash (via dharmx/walls, `girl/a_woman_sitting_in_a_bus`) |
| S06 bridge | Unsplash (via SleepyCatHey/CozyPixels, `ign_unsplash31`) |
| S07 Shibuya | Unsplash (via SleepyCatHey/CozyPixels, `ign_unsplash20`) |
| S08 vending street | Unsplash (via SleepyCatHey/CozyPixels, `ign_unsplash23`) |
| S09 empty crossing | Unsplash (via SleepyCatHey/CozyPixels, `ign_unsplash24`) |
| S10 misty village | Unsplash (via SleepyCatHey/CozyPixels, `ign_unsplash28`) |
| S11 sea | Unsplash (via SleepyCatHey/CozyPixels, `ign_unsplash32`) |
| S12 tunnel | Unsplash (via dharmx/walls, `architecture/a_train_tracks_in_a_tunnel`, 3840×2400) |
| S13 city aerial | Unsplash (via SleepyCatHey/CozyPixels, `ign_unsplash8`) |
| S14 platform figure | Unsplash (via dharmx/walls, `architecture/people_walking_on_a_platform`, 4000×2660) |
| S15 stars | Unsplash (via SleepyCatHey/CozyPixels, `ign_unsplash13`) |
| S16 neon side-street | Unsplash (via dharmx/walls, `architecture/a_narrow_street_with_shops_and_signs`, 4579×2616) |
| S17 lone walker | Unsplash (via dharmx/walls, `chillop/a_person_standing_on_a_street_at_night`, 3550×2367) |
| S18 skyline window | Unsplash (via dharmx/walls, `monochrome/a_city_skyline_seen_through_a_window`, 4032×3024) |
| S19 under the bridge | Unsplash (via dharmx/walls, `apocalypse/a_street_with_a_bridge_and_people_sitting_on_it`) |

Unsplash photos are covered by the Unsplash License (free for commercial use,
no attribution required). Pre-cropped 1350×2400 masters kept in
`work/final_shots/`.

## Re-render

```bash
python3 work/render.py --test   # 14 s preview
python3 work/render.py          # full render → work/out/
```

Requires `ffmpeg` with `libx264` (the binary used here lives under
`/tmp/venv/.../imageio_ffmpeg/binaries/`; change `FF` in the script if your
`ffmpeg` is elsewhere).

## Notes

* `google_drive/VID-20261210-WA0083.mp4` and `batman_egyptian_dub.mp4` are
  animated/cartoon clips — excluded per the brief (no AI/cartoon imagery).
* The user's own photo/video gallery was empty, so real stock photography was
  used instead; any personal footage can be dropped in by replacing files in
  `work/final_shots/` and re-running the script.
