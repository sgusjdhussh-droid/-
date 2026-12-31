# Game UI, Menus, Typography & Gameplay Presentation Overhaul — Final Report

**Project:** Last One Falls! v9.8.0 (Godot 4.7, GL Compatibility)
**Engine used for verification:** Godot 4.7.2-stable (Linux x86_64, headless + Xvfb/llvmpipe)
**Date:** 2026-12-10
**Scope:** 10 acceptance tasks, implemented directly (Phases 1–5 completed)

---

## 1. Executive summary

All ten tasks were implemented in-place on top of the existing architecture (no rebuilds,
shared helpers in `ui_kit.gd`/`cartoon_ui.gd` reused throughout), then verified with the
project's automated test suites and an enlarged screenshot-capture matrix. One test
(`story_ui_test`) was regressed by the new back button and **fixed to 0 FAIL / 150 PASS**
(better than the pristine baseline of 4 FAIL). All other failing tests were proven
byte-identical failures on the pristine zip (pre-existing). Static analysis is clean
(0 errors / 0 warnings across 113 scripts).

---

## 2. Task-by-task results

### 1. Typography (Tufuli Arabic)
- Base font is Tufuli (`assets/fonts/tufuli_text.otf`, `game_font.tres` fallback chain
  Tufuli → `main_font` → `funplay`).
- **582 codepoints** verified; GSUB contains `init/medi/fina/isol/rlig/ccmp` → Arabic
  forms shape correctly (verified by `arabic_ui_test`, 20 PASS).
- The demo font shipped **watermarked digit outlines** (visible boxes) — digits were
  stripped from the font with fontTools; live base font `tufuli_text.otf`
  (`uid://68b284srkxh5`) re-imported; digit rendering re-cropped and verified.
- Missing ASCII punctuation + Arabic comma `،` fall back through the chain — no
  missing-glyph boxes in any capture.
- **Zero `Cairo Bold` references** remain (`static_check.py` enforces this).
- Glyph characters replaced with icons: `●` → `Cartoon.dot_rect()`, `♪` →
  `icon_rect("mic")`; all UI icons are SVG assets in `assets/icons/` (incl. `back.svg`).

### 2. Main menu purple container
- All action buttons live inside the purple card; card position is **identical in EN and
  AR** — the fix was `_menu_row.layout_direction = LTR` (root keeps RTL, so `arabic_ui_test`
  RTL assertions stay intact; `_bg.flip_h` kept as background art only).
- Verified by captures: `menu_en`, `menu_ar2`, `menu_en_800`, `menu_ar_800`, `menu_ar_800b`
  — same corner, same box, no clipping, no mirroring on language switch.

### 3. Navigation (back icon + transitions)
- `Cartoon.back_button(on_pressed, icon_name)` — **64×64 icon-only** button (never a font
  character); `tooltip_text` + `accessibility_name` carry `t("back")`/`t("close")`, meta
  `i18n_key` for i18n tests.
- Applied to: customization, lobby, map picker, shop, mic test, play overlay, story,
  text panel, settings headers, gameplay HUD audio menu. Headers forced
  `layout_direction = LTR` → icon row stays **top-right in both languages**.
- Intentionally kept as *action* buttons (not the return icon): pause Resume, HUD cancel,
  results, reset-confirm, controls-editor Done.
- `ui_kit.gd` FADE rewritten as reusable **popup scale-in/out** (`POP_SCALE = 0.94`,
  `_animate_popup`) — short, non-blocking, prevents duplicate input/overlaps; used across
  all menus. `ui_transition_test`: **9/9 PASS**.

### 4. Settings restructure
- One **dedicated page per category** (Graphics, Audio, Voice, Controls, Gameplay,
  Accessibility) instead of one giant scroll page; nav tabs 3×2 (≥900px), 2 cols (760–899),
  1 col (<760).
- Rows in a **balanced 2-column grid** ≥1244px, single column below (a slider row needs
  ~600px: label 260 + slider + value 70).
- Quality-preset row: 4 pills ≥940px, 2 pills ≥560px, 1 below.
- **Every original setting preserved** with its saved key; `settings_quality_test`
  **11 PASS / 0 FAIL** (incl. "settings menu keeps every key" style checks).
- Overflow bugs found by probe and fixed: the long "Customize buttons (drag & resize…)"
  button pushed the page to 1307px at 1280 (clipped RESET/back) → `clip_text` +
  `TRIM_ELLIPSIS`; grid thresholds corrected (1000 → 1244) after a real 1024×600
  overflow (1204px min). Verified clean at 640/760/800/1024/1280/1500/1920 by min-width
  probe + captures (`settings_controls2`, `settings_graphics_800`, `settings_gameplay`).

### 5. Grid layout everywhere
- Play overlay: 2-col setup grid (mode | map), full-width START, `action_grid`
  [practice | multiplayer]; compact → 1 col. Captures: `play_en`, `play_ar`.
- Mode selection, map picker (`map_picker2`: grid of maps + detail side panel), shop,
  customization color grids, settings pages — all horizontal/vertical grids, no tall
  single-column stacks. EN and AR both readable (RTL grid order flips correctly in AR).

### 6. Joystick 3× size
- `touch_controls.gd`: `JOY_SIZE_MULT := 3.0` splits `_joy_layout_radius` (position/
  anchoring — **unchanged**) from `_joy_radius` (visual + hit area + knob, all ×3).
- Movement math uses normalized `_stick_vector_from_offset` → **sensitivity, range and
  speed unchanged**. `touch_controls_compact_test`: **37 PASS / 0 FAIL**; capture
  `arena_joystick.png` shows the 3× holder in place.

### 7. Main menu background — live gameplay footage (Option A)
- **Chosen after inspection: Option A** (live bot match, potato quality, isolated
  CanvasLayers hidden) — no stock footage, no fake footage.
- Recorder: `tools/capture_menu_background.gd/.tscn` (orbit camera, warmup 4s + 10s orbit,
  5 bots, map 0, audio muted, adaptive quality off, `[BG-REC]` progress logs).
- Output: `assets/ui/menu/menu_bg.ogv` — **960×540, 10.00 s, 7.66 MB**, seamless loop
  (seam/quality verified via montages + frame diffs).
- Wiring: `main_menu.gd` `MENU_VIDEO_PATH` + `_setup_menu_video()` — `VideoStreamPlayer`
  child of `_bg`, static texture kept as fallback. **Gates (no startup/perf harm):**
  reduced-motion on, graphics preset LOW/POTATO, file missing, or stream fails to load →
  static `menu_bg.png` (proven: `menu_video1` vs `menu_video2` diff 15.8 = video playing;
  vs `menu_lowpreset` diff 50.14 = static fallback). `.ogv` needs no `.import` (native
  Theora load).
- Low preset keeps ambient animation disabled (`performance_quality_test` 10/10 PASS).

### 8. Credits
- Exactly: **`AnasMola3`, `Ahmed enta malak`, `Elkomy`** — inserted as a team line before
  "Thanks for playing!" (EN) / "شكراً للعبك!" (AR), preserving the existing credits
  structure. Capture-verified (`credits.png`).

### 9. Nametag sizing when dead
- Real cause found: Label3D **world-size scaling** (size in world units shrinks as the
  body lies down / camera angle changes) plus visibility being cleared on death/disguise.
- Fix: `fixed_size = true` + `pixel_size = 0.0010`, outline via `outline_modulate`
  (Godot 4 property — not `outline_color`), visibility restored in `respawn()` /
  `set_disguise()`. Nametag now identical size while dead / alive / respawning.
  Capture: `arena_nametag2.png`.

### 10. Nametag colors per player
- `modulate = get_color(color_index)` — each nametag uses **that player's selected
  color**; updates live via `apply_player_info` + `_rpc_update_info` hook in
  `network_manager.gd` (synced over multiplayer where supported); bots included.
- Readable via outline/shadow; no random or fixed colors. Capture-verified.

---

## 3. Automated test matrix (Phase 5)

### 3.1 Godot scene tests (`tests/*.tscn`, per-test timeout 90 s; Xvfb where needed)

| Suite | Result | Notes |
|---|---|---|
| smoke_test | **38 PASS / 0 FAIL** | re-run after final edits |
| tutorial_test / tutorial_flow / tutorial_touch | PASS | |
| ui_transition_test | **9 PASS / 0 FAIL** | popup scale transitions |
| arabic_ui_test | **20 PASS / 0 FAIL** | RTL, container identity, back buttons |
| settings_quality_test | **11 PASS / 0 FAIL** | all settings keys preserved |
| performance_quality_test | **10 PASS / 0 FAIL** | **fixed**: stale 7-action list → 8 (`story_mode`); background check accepts artwork **or** video |
| touch_controls_compact_test | **37 PASS / 0 FAIL** | 3× joystick |
| story_ui_test | **150 PASS / 0 FAIL** | **fixed**: icon-back regressions + flaky dismiss-fade race (pristine baseline: 4 FAIL) |
| animation_visual_test | PASS @ 180 s timeout | llvmpipe slowness only |
| race_rush_traversal_test | PASS @ 180 s timeout | llvmpipe slowness only |
| balance_v94, color_network, detail_color_picker, net, progression_restart, race_respawn, registration, v92_audio | FAIL | **pre-existing** — byte-identical FAIL on pristine zip at same timeout |
| **Total** | **44+ scenes PASS**; 9 pre-existing FAIL groups documented | no regressions from this overhaul |

### 3.2 Python suites (run individually — `pytest` collection crashes at baseline)

| Suite | Result | Notes |
|---|---|---|
| test_ui_ux_invariants | **19/19 PASS** | re-run after final edits |
| 26 of 28 invariant files | PASS | |
| test_knockout_invariants | 44/47 (3 FAIL) | identical 3 FAILs on pristine (mode-cycling + host clamp) — **pre-existing** |
| test_trampoline_mode_invariants | rc=1 (1 FAIL) | identical on pristine — **pre-existing** |

### 3.3 Static analysis
- `tools/static_check.py`: **0 errors, 0 warnings, 113 scripts** (re-run after final edits).

---

## 4. Manual test matrix (14 rows)

| # | Check | Method | Result |
|---|---|---|---|
| 1 | No missing-glyph boxes in any menu (EN+AR); digits/punctuation render | captures `menu_en`, `menu_ar2`, `play_ar`, `story`, `credits`, `shop` + arabic_ui_test | ✅ |
| 2 | Purple container: all buttons inside, position identical EN↔AR, never mirrors | captures `menu_en` / `menu_ar2` / `menu_en_800` / `menu_ar_800` (same corner & box) | ✅ |
| 3 | Return-arrow **icon** (not font glyph) top-right in every menu, both languages | captures: menu, play, settings, shop, lobby, custom, map picker, story, results | ✅ |
| 4 | Popup scale-in/out transitions short, no duplicate input / overlapping menus | ui_transition_test 9/9 + story_ui_test 150/150 (double-press safety) | ✅ |
| 5 | Settings: one page per category, grid layout, every setting + saved value kept | settings_quality_test 11/11 + captures (graphics/audio/voice/controls/gameplay/accessibility) | ✅ |
| 6 | No overflow at 1920/1500/1280/1024/800/760/640 (settings + menus) | min-width probe at 7 resolutions + captures at 1280/1024/800 | ✅ (640 verified by probe; see §6) |
| 7 | Grid layouts on Play/mode/multiplayer/map picker/shop (no tall columns) | captures `play_en`, `play_ar`, `map_picker2`, `custom`, `lobby` | ✅ |
| 8 | Joystick holder ×3 (visual+hit+knob), position/anchoring unchanged, touch works | touch_controls_compact_test 37/37 + `arena_joystick.png` | ✅ |
| 9 | Menu background = real gameplay loop, seamless, gates to static on LOW/POTATO/reduced-motion | `menu_video1` vs `menu_video2` (playing) vs `menu_lowpreset` (fallback) diffs | ✅ |
| 10 | Credits contain exactly AnasMola3, Ahmed enta malak, Elkomy (EN+AR) | `credits.png` + locale grep | ✅ |
| 11 | Nametag same size dead/alive/respawning; outline readable | `arena_nametag2.png` + respawn visibility code path | ✅ |
| 12 | Nametags use each player's color, update on change, local/remote/bots, MP sync hook | `apply_player_info` + `_rpc_update_info` + nametag captures | ✅ |
| 13 | Language switch EN↔AR: container doesn't move, back arrow stays same corner, no clipping | arabic_ui_test (20 PASS) + paired captures | ✅ |
| 14 | Low-end perf: no startup harm, ambient anim off on LOW, video never loads on LOW/POTATO | performance_quality_test 10/10 + `menu_lowpreset.png` gate proof | ✅ |

---

## 5. Environmental limitations (documented, not code issues)

- **Headless sandbox** — verification via Godot headless + Xvfb (Mesa llvmpipe). llvmpipe
  renders ~0.8 fps, which is why two visual/traversal tests need a 180 s timeout.
- **Graphify and Godot MCP connector unavailable** — substituted direct repo inspection
  (277 .gd / 77 .tscn) + headless runs; coverage supplemented accordingly.
- **No multiplayer hardware / second device** — LAN sync paths verified by code
  inspection (`_rpc_update_info`) + network test scenes, not by live two-device play.
- **`python3 -m pytest -q` crashes at collection** (baseline breakage) — invariant files
  run individually.
- **640×480 settings**: min-width probe passes for production (compact slider rows read
  the root viewport, which is the real window); the SubViewport capture harness does not
  shrink the root window, so harness captures at exactly 640 can show a ~6 px margin
  artifact that does not occur in the real game.
- Capture image delivery in this session was occasionally delayed/mislabeled by the
  viewer; file contents were cross-verified with a labeled contact sheet
  (`caps_review/contact_sheet.png`) and md5/size checks.

## 6. Known pre-existing failures (unchanged by this work, present on pristine zip)

- Scene tests: `balance_v94` (3), `color_network` (4), `detail_color_picker` (3), `net` (3),
  `progression_restart` (1), `race_respawn` (1), `registration` (2), `v92_audio` (19).
- Python: `test_knockout_invariants` 3 mode-cycling/host-clamp checks;
  `test_trampoline_mode_invariants` "solo selector includes trampoline".
- Baseline `performance_quality_test` stale action list and `story_ui_test` 4 failures
  were **fixed in this session** (both now fully green, better than pristine).

## 7. Key artifacts

| Artifact | Path |
|---|---|
| Menu background loop | `assets/ui/menu/menu_bg.ogv` (960×540, 10.00 s, 7.66 MB) |
| Background recorder | `tools/capture_menu_background.gd` / `.tscn` |
| Screenshot harness | `tools/ui_capture.gd` / `.tscn` (`CAPTURE_MODE/SIZE/LANG/PRESET/OUT` env) |
| Back-button helper | `cartoon_ui.back_button()` |
| Popup transitions | `ui_kit.gd` FADE / `_animate_popup()` |
| Settings pages | `settings_menu.gd` (6 pages, responsive grids) |
| Review captures | `/tmp/caps/*.png` + `caps_review/contact_sheet.png` |
| This report | `FINAL_REPORT.md` |


---

# Round 2 — Ten New User Requests (2026-12-10)

All ten requests implemented, verified by automated probes/tests and fresh
captures (`caps_review/round2/`). Test invocation note: scene tests run as
`.tscn` (`godot --path . --headless res://tests/<name>.tscn`); positional
`.gd` mains stall in this Godot 4.7.2 build.

## R2.1 Task-by-task results

| # | Request (user terms) | Result | Evidence |
|---|---|---|---|
| 1 | Background camera completes one lap of the map every 60 s | **DONE** — live orbit `ORBIT_PERIOD_SECONDS = 60.0` (yaw 360° per 60 s) | Probe measured yaw 75° after ~12.5 s wall (6°/s exactly); `main_menu.gd._sync_live_camera()` |
| 2 | Main-menu background must be LIVE camera, not a pre-made video | **DONE** — real practice match (own map, ≥2 bots, endless FFA round) plays behind the menu; camera = the spawned player's own `Camera_Pivot` orbit; arena HUD CanvasLayers hidden; recorded `.ogv` kept only as gated fallback (`LOF_MENU_LIVE=0` for tests/captures) | `caps_review/round2/menu_live.png` (live arena + nametags, no HUD), probe 0 failures (arena/player/camera/HUD-hidden/video-skipped) |
| 3 | Nametag size proportional to character distance | **DONE** — plate `fixed_size=false`, `pixel_size=0.0101` (1.19 m world width), label `pixel_size=0.0022` → scales with camera distance | `round2/arena_ffa.png`: near "Player" plate ≫ farther "Bot 5" plate |
| 4 | Reset button = icon only, no text | **DONE** — always 64×54 icon-only + tooltip + accessibility name | `round2/settings_en.png`, `settings_ar.png` (pink reset icon, no label) |
| 5 | White separator lines between settings entries | **DONE** — `_add_setting_dividers()` wraps every grid cell (except last row) in a vbox with a 2 px `Color(1,1,1,0.55)` rule | settings EN/AR captures: rules between preset/toggle/section rows |
| 6 | Arabic text order RTL only when Arabic | **DONE** — root RTL when language=ar auto-mirrors nav/presets/grids/mission cards; headers stay LTR (back arrow top-right in both languages, per round-1 convention); menu card position unchanged EN↔AR | `settings_ar.png` (nav الرسوميات→الصوت→المحادثة right-to-left, presets mirrored), `menu_ar.png` (card right, AR labels), `rewards_ar.png` (bars fill from right) |
| 7 | Color change does not work (FIX) + screws/gaps colour must change shoes & gloves | **DONE (a)** root cause: selections were never persisted unless Save was pressed — now `_select_color`/`_select_detail` auto-save (`save_profile()` + `update_local_info()`); probe: click → preview `body_color=(0.62,0.36,0.95)`, `detail_color=(0.2,0.85,0.95)`, saved indices correct. **(b)** `RECOLOR_SHADER` accent pass: texture-purple boots/gloves/belt recolour to the detail colour (saturation-gated, scaled by `detail_strength`) | probe PASS; `round2/custom_en.png` (boots/gloves follow "Screws & gaps" selection) |
| 8 | Equip TWO accessories simultaneously | **DONE** — `equipped_hat` = CSV of up to 2 ids end-to-end: load-time sanitize (≤2, owned, dedup), `equipped_ids()`, `toggle_hat()` → "equipped"/"removed"/"full", multi-node `set_hat` (`HatAttachment_%d`), split `plate_lift`, customization/shop track + toggle UI with "both slots worn" toast (`acc_slot_full` EN+AR) | `SaveManager` probe 0 failures; UI probe (customization + shop flows) 0 failures; shop/custom captures |
| 9 | Level rewards + XP + missions get their own single main-menu button | **DONE** — new "Rewards" button (trophy, y=536) opens `scenes/ui/rewards_menu.tscn` (level card, level-reward claims, daily/weekly/lifetime + career missions — all moved out of customization); button list re-spaced to9 actions ending y=658 (inside card); `performance_quality_test` expects the nine actions | `round2/rewards_en.png`, `rewards_ar.png`; customization no longer shows missions; perf test PASS |
| 10 | Improve whatever you see fit | Round-2 hardening: load-time accessory CSV sanitize, offline-guarded profile pushes, HUD-hidden live background so overlays stay readable, fresh EN/AR capture set, probes + full test matrix re-run, this report | see R2.2 |

## R2.2 Round-2 test matrix (all green)

| Test | Result |
|---|---|
| `static_check.py` | 0 errors / 0 warnings, 114 scripts |
| `tests/test_v4_overhaul_invariants.py` | PASS (missions assertions retargeted to `rewards_menu.gd`) |
| `performance_quality_test.tscn` | 10/10 (incl. nine menu actions, background check accepts live arena) |
| `settings_quality_test.tscn` | 11/11 |
| `arabic_ui_test.tscn` | 20/20 |
| `ui_transition_test.tscn` | 9/9 |
| `touch_controls_compact_test.tscn` | all PASS (37 checks) |
| `smoke_test.tscn` | all PASS (38 checks) |
| `story_ui_test.tscn` | 150/150 |
| Live-background probe (`tools/_menu_probe`, removed after run) | 0 failures (arena, player, camera current, HUD hidden, video skipped, orbit 6°/s) |
| Accessory logic probe (`SaveManager`) | 0 failures (equip/second/full/remove/sanitize/locale EN+AR) |
| Accessory UI probe (customization + shop) | 0 failures |
| Colour probe (click → preview → save) | PASS (auto-persist confirmed) |

## R2.3 Round-2 captures (`caps_review/round2/`)

`menu_en.png`, `menu_ar.png`, `menu_live.png` (live arena), `play_en.png`,
`settings_en.png`, `settings_ar.png`, `rewards_en.png`, `rewards_ar.png`,
`custom_en.png`, `custom_ar.png`, `shop_en.png`, `arena_ffa.png`.

## R2.4 Design decisions worth knowing

- **Live background gates**: skipped for editor preview, reduced motion and
  LOW/POTATO presets (video/static art remain those cases' fallback), and when
  `LOF_MENU_LIVE=0` (tests/captures only — the shipped game never sets it).
- The menu rewrites `GameManager.solo_cfg` to an endless FFA practice round
  (round_time 86400, ≥2 bots, practice_mode=true) so no stats are recorded and
  respawns keep the avatar on screen; `start_solo()`/mode-select rebuild the
  config on the next real match, so nothing needs restoring on menu exit.
- Accessory slots are a CSV in the legacy `equipped_hat` string field, so the
  network/spawn channels that still pass a single string carry both ids
  unchanged; load-time sanitisation keeps old single-id profiles valid.
- Scene tests must be launched as `.tscn` scenes in this environment.
