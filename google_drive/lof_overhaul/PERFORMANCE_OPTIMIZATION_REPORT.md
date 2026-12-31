# Performance Optimization Report

**Project:** Last One Falls! (Godot 4.7 project, GL Compatibility)
**Engine used for measurements:** Godot 4.7.2-stable, Linux x86_64, headless
**Date:** 2026-12-15
**Scope:** CPU/allocation/physics work for weak devices and large bot matches. No gameplay, visual, UI, map-taxonomy, spawn, or multiplayer-authority changes.

---

## 1. Executive summary

The optimization round targeted four costs that grow with player count:

1. Invisible bot/remote cameras were running `SpringArm3D` physics every tick.
2. Every body contact scanned the complete player dictionary.
3. Every punch, dash, pickup, landing and splash allocated fresh particle/effect nodes.
4. The loading screen preloaded resources, then dropped its strong references, forcing the first menu/match transitions to load them again.

All four were addressed in-place. The arena now owns a capped effect pool, the host has an O(1) collider-to-peer lookup, bot/remote camera physics is disabled, and the loading screen keeps a bounded core-resource cache. Bot perception/targeting now prunes candidates by distance or score before doing raycasts, without changing which target wins. HIGH-difficulty bot reaction cadence was deliberately left untouched.

**Measured result (controlled A/B, 60 FPS cap, medians of 3 runs):**

- 32 bots / HIGH: physics-process time **0.011 s → 0.007 s** (about **−36%**).
- 32 bots / LOW: physics-process time **0.007 s → 0.006 s** (about **−14%**).
- 16 bots / HIGH and LOW: physics-process time **0.004 s → 0.003 s** (about **−25%**).
- Match entry stayed in the same range (roughly 3.3–3.5 s in the controlled A/B); the small 2–6% differences are within headless run-to-run noise and are not claimed as a speed-up.
- Uncapped headless FPS stayed flat at about 145 FPS because the headless benchmark is not GPU/render-bound. The useful signal is the physics/CPU-time reduction and the allocation reduction; real-device FPS must be measured on a phone.

**Physics engine decision:** Jolt was evaluated before/after and **not adopted**. The 60 FPS medians showed no gain (32 HIGH: 0.007 s on both; 32 LOW: 0.006 s Jolt vs 0.005 s default) and the behavior-test logs were identical. `project.godot` was restored to the default engine and contains no physics override.

**Memory result:** the retained core-resource cache adds **8.28 MB** of measured headless static memory at the loading screen (`64.64 MB` vs `56.36 MB`) and **8.64 MB** peak, while deliberately excluding map thumbnails and realistic surface textures. The arena effect pool costs **1.22 MB** at its idle caps (32 bursts + 16 ability pairs) and did not grow after 480 additional burst cycles. No dangerous memory increase was observed.

**Validation:** parse clean; 10/10 focused Godot tests pass, including a new 15-assertion pool lifecycle test; 16/17 behavior scenes pass. The single failure, `race_rush_traversal_test`, reproduces on the pre-optimization snapshot and on both default and Jolt physics, so it is not a regression from this work.

---

## 2. Measurement method

### 2.1 Baseline

A snapshot of the project was saved as `LOF.zip` before any performance edits. It was extracted to `/tmp/opencode/LOF_base`; the same `tools/perf_bench.tscn` harness was copied into it, and both trees were run on the same host, same Godot binary, same project settings (GL Compatibility, no physics-engine override), and same 10-second sample windows.

This controlled A/B is used for the before/after tables below. It removes the cold-cache/import variance that affected the first historical run. The snapshot was taken at 08:44 and also precedes the final visual-only ability-VFX/cinematic polish additions; the current tree therefore performs slightly more visual work. That makes the physics/allocation savings below a conservative comparison, not an inflated one. Map construction, spawning and gameplay logic are identical between the two trees.

### 2.2 Harness

`tools/perf_bench.tscn` / `tools/perf_bench.gd`:

- Instantiates a normal `Arena` through the existing setup path.
- Uses `GameManager.solo_cfg`, the normal `RoundManager` and the normal `MapBuilder.build()` path.
- `BENCH_BOTS` is the **total** player count (1 local + bots). The benchmark deliberately bypasses the shipped `GameConstants.MAX_TOTAL = 12` cap to stress large matches; this does not change the shipped cap.
- `BENCH_PRESET=2` = HIGH, `BENCH_PRESET=0` = LOW.
- 60 FPS cap for the capped runs; `BENCH_FPS_CAP=0` for uncapped runs.
- Samples `Engine.get_frames_per_second()`, `Performance.TIME_PHYSICS_PROCESS`, `Performance.TIME_PROCESS`, entry/spawn timing, bot decisions/searches/hazards, and live/fallen counts.
- Map 0, 300-second round limit, 10-second sample window.
- Capped results: 3 repetitions per configuration. Uncapped results: 2 repetitions per configuration.

Commands:

```bash
# capped
BENCH_BOTS=16 BENCH_PRESET=2 BENCH_SECONDS=10 \
  /path/to/godot --headless --path . res://tools/perf_bench.tscn

# uncapped
BENCH_BOTS=32 BENCH_PRESET=2 BENCH_SECONDS=10 BENCH_FPS_CAP=0 \
  /path/to/godot --headless --path . res://tools/perf_bench.tscn

# sequential build timing for all 26 maps (one at a time, no retention)
BENCH_PRESET=2 BENCH_BUILDS=1 \
  /path/to/godot --headless --path . res://tools/perf_bench.tscn
```

`entry_ms` is the time from arena instantiation until all requested players exist and the round state reaches PLAYING. `spawn_ms` is the time until the requested player count exists. Both include scene construction and the normal first physics frame; they are not a pure map-build time.

### 2.3 Important boundary

These are headless CPU measurements. They do **not** measure GPU frame time, thermal throttling, Android memory pressure, or real touch latency. A flat 145 FPS headless result means the CPU benchmark did not become the limiting factor; it does not mean a phone will render at 145 FPS. The real-device checklist is in section 8.

---

## 3. Before/after results

### 3.1 Capped 60 FPS — medians of 3 runs

| Total players | Preset | Entry ms | Spawn ms | FPS | Physics ms | Process ms |
|---:|---|---:|---:|---:|---:|---:|
| 16 | HIGH | 3337 | 1128 | 60.0 | 0.004 | 0.002 |
| 16 | HIGH | **3405** | **1203** | 60.0 | **0.003** | 0.002 |
| 16 | LOW | 3293 | 1090 | 60.0 | 0.004 | 0.003 |
| 16 | LOW | **3345** | **1141** | 60.0 | **0.003** | **0.002** |
| 32 | HIGH | 3392 | 1193 | 60.0 | 0.011 | 0.005 |
| 32 | HIGH | **3444** | **1253** | 60.0 | **0.007** | 0.005 |
| 32 | LOW | 3318 | 1145 | 60.0 | 0.007 | 0.004 |
| 32 | LOW | **3385** | **1200** | 60.0 | **0.006** | **0.003** |

Rows are baseline then **after** (bold). Physics/process values are Godot's per-frame time monitors, averaged over the sample and then medianed across runs.

**Interpretation:**

- The largest gain is the 32-bot HIGH case: **0.011 s → 0.007 s** physics time per frame (about **−36%**).
- 16-bot matches drop **0.004 s → 0.003 s** (about **−25%**) on both presets.
- 32-bot LOW drops **0.007 s → 0.006 s** (about **−14%**).
- Entry/spawn are within roughly **50–70 ms** of baseline. The after tree was marginally slower in these runs, but the difference is small relative to the 3.3–3.5 s entry time and did not reproduce as a consistent user-visible cost. It is reported rather than hidden.
- FPS is exactly at the 60 cap in both trees, as expected for a capped benchmark.

### 3.2 Uncapped headless — medians of 2 runs

| Total players | Preset | Entry ms | Spawn ms | FPS | Physics ms | Process ms |
|---:|---|---:|---:|---:|---:|---:|
| 16 | HIGH | 3322 | 1148 | 144.9 | 0.004 | 0.003 |
| 16 | HIGH | **3350** | **1176** | 144.9 | 0.004 | 0.003 |
| 16 | LOW | 3298 | 1109 | 144.9 | 0.003 | 0.002 |
| 16 | LOW | **3315** | **1136** | 144.9 | 0.003 | 0.002 |
| 32 | HIGH | 3375 | 1222 | 144.8 | 0.011 | 0.003 |
| 32 | HIGH | **3390** | **1240** | 144.6 | **0.007** | 0.005 |
| 32 | LOW | 3304 | 1152 | 144.7 | 0.008 | 0.003 |
| 32 | LOW | **3343** | **1194** | 144.9 | **0.006** | 0.003 |

Uncapped FPS is flat because the headless main loop reaches its process-frame ceiling; the physics-time reduction is still visible at 32 bots. On a device where rendering or CPU is the bottleneck, the reduced physics and allocation work should translate into fewer dropped frames, but that claim requires manual testing.

### 3.3 Historical cold-cache baseline (context only)

The first baseline run captured immediately before the performance edits produced slower entry numbers because caches/imports were cold and the run conditions differed:

| Total | Preset | Entry ms | Spawn ms | Physics ms | Process ms |
|---:|---|---:|---:|---:|---:|
| 16 | HIGH | 4156 | 1956 | 0.011 | 0.008 |
| 32 | HIGH | 4235 | 1999 | 0.020 | 0.009 |
| 16 | LOW | 3956 | 1788 | 0.008 | 0.006 |
| 32 | LOW | 4374 | 2178 | 0.015 | 0.010 |

Repeated warm runs after the edits were around 3.4 s entry, but the controlled A/B above shows that most of that difference is warm-cache variance, not an optimization. Do not compare the cold historical numbers directly against the warm after numbers.

### 3.4 Map construction

`MapBuilder.build()` was not changed for this round. Sequential build timing for all 26 maps, one host at a time, no map retention:

| Tree | Preset | Total ms |
|---|---|---:|
| Pre-optimization snapshot | HIGH | 515 |
| After | HIGH | 526 |
| Pre-optimization snapshot | LOW | 430 |
| After | LOW | 390 |

The variation is run noise. Maps are still built only when needed, are never converted to `.tscn`, and are never all retained or all prebuilt.

---

## 4. Changes applied

| Area | Change | Files |
|---|---|---|
| Bot/remote cameras | Disabled `SpringArm3D` and camera-pivot physics for non-local bodies. Their transforms are still set directly; the local player keeps the normal camera. This removes one wasted collision raycast per invisible bot/remote camera per physics tick. | `scripts/player_controller.gd` |
| Body-contact lookup | Added `_peer_by_instance` (instance id → peer id) and `peer_id_for_node()`. `_report_body_contacts()` now performs an O(1) lookup instead of scanning every player for each collision. Entries are erased on player removal. | `scripts/round_manager.gd`, `scripts/player_controller.gd` |
| Arena effect ownership | Added `ArenaEffects` (`Effects` node under each arena). Bursts and ability cylinders are now pooled per arena, not per player. Release callbacks belong to the arena, so they survive elimination/removal of the caster. Pools are capped at 32 bursts and 16 ability items. Partial pooled items are freed safely. Geometry/material caches are per arena and rebuilt when the preset changes. | `scripts/arena_effects.gd`, `scripts/arena.gd`, `scripts/player_controller.gd` |
| Splash/flash effects | Hazard splash particles, splash sprites and light flashes use capped pools. The flash tween metadata is checked with `has_meta("tw")` before `get_meta`, fixing the `The object does not have any 'meta' values with the key 'tw'` crash seen in the race traversal test. | `scripts/arena.gd` |
| Nameplates | The shared player-card texture and font are cached once instead of being loaded for every body. | `scripts/player_controller.gd` |
| Bot perception | Distance-first pruning in `_nearest_perceived_hs_role`, `_hs_try_catch_nearby`, `_nearest_enemy`, `_try_catch` and `_find_arm_target`; LOS/facing checks now happen only for candidates that can still win. Selection order and tie behavior are unchanged. | `scripts/player_controller.gd` |
| Hide-and-seek detection | Distance is checked against the maximum detection radius before the LOS raycast; the final result is identical. | `scripts/player_controller.gd` |
| Bot network sync | Bots near the host's local player keep 20 Hz; mid-distance bots use ~11 Hz and far bots ~7 Hz. The existing exponential interpolation hides the wider gap. Humans and host authority are unchanged. | `scripts/player_controller.gd` |
| Resource retention | `GameManager` keeps strong references to the preloaded core set with a soft cap of 160 entries. The loading screen retains scenes, shaders, menu/gameplay UI art and icons; map thumbnails and realistic surface textures are deliberately excluded. `go_to_scene()` uses a cached `PackedScene` when available. | `scripts/game_manager.gd`, `scripts/loading_screen.gd` |
| Shader/UI preload | Loading screen now includes `.gdshader` files and gameplay UI art in its request list, so the first match does not compile/load them at an unpredictable point. | `scripts/loading_screen.gd` |
| Pool regression test | Added `tests/arena_effects_pool_test.tscn` with 15 assertions: caster removal, reuse, partial-item cleanup, per-arena isolation, caps, effects-disabled behavior. | `tests/arena_effects_pool_test.gd`, `tests/arena_effects_pool_test.tscn` |
| Benchmark harness | Added the reproducible dev-only benchmark. | `tools/perf_bench.gd`, `tools/perf_bench.tscn` |

### Behavior preservation notes

- HIGH bot AI remains unsliced; only LOW/POTATO and MEDIUM at 12+ players use the pre-existing time-slicing behavior. HIGH slicing was tried and reverted because it changed reaction/attack/jump cadence.
- Map construction and deterministic spawn selection remain on the existing `MapBuilder.build()` path. No map was converted, prebuilt globally, or retained as a ready arena.
- The host remains authoritative for collisions, catches, grabs, race respawns and round end.
- Shader parameters, effect colors, lifetimes, camera feel and UI layout were not changed by this round. Pooling reuses the same nodes/geometry.
- The shipped 12-player cap is untouched. The 16/32-player benchmarks are development stress tests.

---

## 5. Rejected or deliberately not applied

| Candidate | Decision and reason |
|---|---|
| HIGH bot-AI time slicing | **Rejected / reverted.** It changed reaction, attack and jump cadence on HIGH. HIGH returns `0.0` interval; LOW/POTATO/MEDIUM crowded behavior is preserved. |
| Prebuild/snapshot the selected map | **Rejected.** Low gain, extra adoption/packaging risk, and it would keep more than one map path alive. `map_build_host.gd` was deleted; normal `MapBuilder.build()` is retained. |
| Strong-cache all map thumbnails | **Rejected.** 26 PNGs = 5.25 MB on disk, about 12.85 MB decoded RGBA. The picker loads them on demand; no global strong cache. |
| Strong-cache all realistic surface textures | **Rejected.** 2.31 MB on disk, about 27.03 MB decoded RGBA. Loading-screen retention excludes this root. |
| Bundle all bot syncs into one packet | **Rejected.** It risks interpolation/protocol compatibility. Distance-based sync intervals were used instead. |
| WorkerThreadPool for bot AI | **Rejected unless AI can be proven pure-math and SceneTree-free.** The current AI touches nodes, groups and scene queries; moving it to workers would be unsafe. |
| Static cross-arena effect pool | **Rejected.** Release callbacks must not outlive the arena/player; pools are arena-owned. The new test covers sibling-arena isolation and caster removal. |
| MultiMesh for characters | **Rejected.** Character nodes need per-player animation, collision, authority and accessory state; MultiMesh would change the architecture and behavior. |
| GDExtension/C++ rewrite | **Rejected.** Out of scope and adds build/export risk. |
| Jolt physics adoption | **Not adopted.** No measurable gain; 32 LOW was slightly worse (0.006 s vs 0.005 s). Behavior logs matched, but without a benefit the engine switch is unnecessary risk. `project.godot` remains on the default engine. |
| Retaining all loaded loading-screen resources | **Rejected.** The retained set is bounded to 118 core files and excludes the two large texture groups; the cache cap is 160 entries. |
| Additional gameplay/visual changes | **Rejected.** This round is limited to behavior-preserving CPU/allocation work. |

---

## 6. Memory analysis and caps

### 6.1 Loading-screen retention (measured headless)

| Tree | Static MB after preload | Peak MB | Cache entries | Resource objects |
|---|---:|---:|---:|---:|
| Pre-optimization snapshot | 56.36 | 80.11 | not available | 132 |
| After | 64.64 | 88.75 | 118 | 230 |

Measured increase: **+8.28 MB static**, **+8.64 MB peak**, **+98 resource objects**. This is the cost of keeping the core set strongly referenced so the first menu/match transition does not reload it. It is not a per-match leak; the cache is bounded at 160 entries and is populated once per launch.

### 6.2 What is and is not retained

| Group | Files | Disk | Decoded RGBA estimate | Retained? |
|---|---:|---:|---:|---|
| Scenes (`.tscn`) + shaders | 18 + 10 | ~0.03 MB | small | Yes |
| Main-menu UI art | 6 | 2.14 MB | 12.61 MB | Yes |
| Gameplay UI art | 13 | 0.46 MB | 5.07 MB | Yes |
| Icons (`.svg`) | 71 | 0.10 MB | vector; rasterized on use | Yes |
| Core retained total | **118** | **2.72 MB** | ~17.7 MB upper bound before GPU compression | **Yes** |
| Map thumbnails | 26 | 5.25 MB | 12.85 MB | **No** |
| Realistic surface textures | 29 | 2.31 MB | 27.03 MB | **No** |

The decoded-RGBA figures are worst-case estimates, not a claim that every texture is simultaneously resident as uncompressed RGBA. The measured static-memory delta is 8.28 MB; GPU/VRAM behavior must be checked on a real phone.

The map picker still loads thumbnails on demand and keeps its own small per-picker cache; it is not a global strong cache and is discarded with the picker. No more than one ready map/arena is retained by the normal game path.

### 6.3 Arena effect pool

A saturated standalone pool measured:

- **32 burst particles + 16 ability items** (tube + ring each) = 64 pooled child nodes.
- **+1.22 MB** headless static memory versus the empty pool.
- After **480 additional burst cycles**, the pool remained at 32/16 and the extra static-memory delta was **0.00 MB**.

Pools are per arena; at most two arenas can be alive in normal menu-background + match usage, so the idle cap is about **2.4 MB** across two arenas, plus any transiently active effects. Active effects are bounded by their short lifetimes and action rate, not by the idle pool cap. A 32-bot stress match can therefore have more than 32 burst nodes alive at once; that is expected and still far below per-hit allocation churn.

Other bounded caches:

- `RESOURCE_CACHE_SOFT_CAP = 160` in `game_manager.gd`.
- Nameplate texture/font: one shared copy.
- Arena geometry: one sphere mesh, one cylinder mesh, one torus mesh, one burst shader material, one ability shader material per arena.
- Splash pools: 8 burst particles, 8 sprite particles, 6 light flashes.
- No all-map/all-thumbnail retention.

---

## 7. Physics engine comparison (Jolt vs default)

Jolt was temporarily enabled in `project.godot`:

```ini
[physics]
3d/physics_engine="Jolt Physics"
```

`ClassDB.class_exists("JoltPhysicsServer3D")` was `true` with that setting and `false` without it, confirming the Jolt server was available while enabled. The setting was removed afterward; final `project.godot` matches the pre-Jolt backup exactly.

### 7.1 60 FPS medians (3 runs)

| Total | Preset | Engine | Entry ms | Spawn ms | Physics ms | Process ms |
|---:|---|---|---:|---:|---:|---:|
| 16 | HIGH | Default | 3378 | 1176 | 0.003 | 0.003 |
| 16 | HIGH | Jolt | 3380 | 1179 | 0.003 | 0.002 |
| 16 | LOW | Default | 3347 | 1137 | 0.003 | 0.002 |
| 16 | LOW | Jolt | 3341 | 1138 | 0.003 | 0.002 |
| 32 | HIGH | Default | 3425 | 1232 | 0.007 | 0.006 |
| 32 | HIGH | Jolt | 3427 | 1220 | 0.007 | 0.004 |
| 32 | LOW | Default | 3426 | 1253 | 0.005 | 0.004 |
| 32 | LOW | Jolt | 3372 | 1186 | 0.006 | 0.003 |

### 7.2 Behavior comparison

The 17-scene behavior runner was executed under both engines. For the 16 passing scenes, normalized logs were identical. `race_rush_traversal_test` failed under both engines in the same way. Jolt did not visibly change behavior in this suite, but it also did not provide a performance benefit.

**Decision:** keep the default engine. Revisit Jolt only if a real-device profile shows a clear physics bottleneck and a device-specific reason to switch.

---

## 8. Validation

### 8.1 Parse and static checks

- Headless editor parse: **clean** (`--headless --editor --quit`, no script/parse errors).
- `tools/static_check.py`: 1 known false positive, `scripts/scenery.gd: missing res://assets/textures/realistic/water_`, because the checker does not understand the dynamically concatenated texture-prefix path (`water_` + `albedo/normal/...`). No new script errors.
- No physics override in the final `project.godot`.

### 8.2 Focused Godot tests (default engine)

| Test | Result |
|---|---|
| `settings_quality_test` | 0 failures |
| `arabic_ui_test` | 0 failures |
| `progression_v2_test` | 0 failures |
| `performance_quality_test` | 0 failures |
| `v4_system_test` | 0 failures |
| `potato_quality_test` | 0 failures |
| `shader_compile_test` | all shaders compiled |
| `command_rules_test` | 0 failures |
| `sudden_death_test` | 0 failures |
| `arena_effects_pool_test` | 15 PASS / 0 failures |

### 8.3 Behavior suite

16 of 17 scenes pass: barrier collision, grab/carry, KO, modes, parkour traversal, swim traversal, solo parkour, sudden death, command rules, baby difficulty, balance v94, gameplay corrections v98, map coverage, smoke, progression round, tutorial.

`race_rush_traversal_test` fails on the current tree, on the pre-optimization snapshot, and under both default and Jolt physics. The failure is a reset before the first checkpoint (around z ≈ 35, `jumps=0`, `checkpoint=-1`), not a performance-edit-specific failure. It is documented as pre-existing for this round rather than hidden.

### 8.4 Python invariants

- 26 of 28 direct `tests/test_*.py` scripts pass.
- `test_knockout_invariants.py`: 44/47, known pre-existing mode-selector assertions.
- `test_trampoline_mode_invariants.py`: one known stale solo-selector assertion.
- No new failures introduced by the performance edits.

### 8.5 Visual review

Xvfb/llvmpipe captures of the menu, settings, map picker and a 5-bot arena were reviewed after the polish round and again with the pooled-effect code. No clipping, overlap, missing UI, or visible effect regressions were found. llvmpipe rendering is not representative of phone GPU performance and was not used for FPS claims.

---

## 9. Real-phone testing checklist

The following cannot be concluded from this Linux headless environment and must be measured on the target devices.

### Performance

- [ ] Run a 12-player (shipped cap) offline bot match on the weakest supported phone for at least 5 minutes.
- [ ] Repeat on a mid-range phone and a tablet; record FPS, frame-time percentiles, thermal state and battery.
- [ ] Test HIGH, MEDIUM, LOW and POTATO presets; test render scale 0.5/0.65/0.85/1.0.
- [ ] Measure first-match entry, menu → match and match → results transitions, including shader compilation hitches.
- [ ] Confirm no progressive FPS decay across several consecutive matches.
- [ ] Optionally repeat the 16/32-bot benchmark on a development build to stress AI/physics beyond the shipped cap.

### Memory

- [ ] Capture Android memory (PSS/GPU) after launch, after the loading screen, after the first match, and after 5 matches.
- [ ] Confirm map thumbnails and realistic textures are not permanently resident when the map picker/scenery is closed.
- [ ] Confirm the app does not approach the device's low-memory killer threshold on 2–3 GB phones.
- [ ] Verify no orphaned effect nodes accumulate after eliminations, respawns, race resets and arena exits.

### Effects and gameplay

- [ ] Confirm punches, dashes, pickups, landings, splashes and ability cylinders look identical to the pre-optimization build.
- [ ] Confirm no effect appears at the old caster position after a player is eliminated or respawned.
- [ ] Confirm splash/flash effects do not remain visible or duplicate after repeated water falls.
- [ ] Confirm two arenas loaded at once (menu background + match) never share effect state.
- [ ] Confirm HIGH bot reaction/attack/jump timing is unchanged; LOW/POTATO remain smooth.

### Multiplayer

- [ ] Host + one client on LAN, 12 bots, verify host authority, catches, grabs, throws, race checkpoints and results.
- [ ] Verify distant bot interpolation looks smooth at the reduced sync rate; watch for rubber-banding or teleporting.
- [ ] Test packet loss/latency and a client joining/leaving mid-round.
- [ ] Confirm deterministic spawns and bot distribution are unchanged across host/client.

### UI and localization

- [ ] Arabic RTL on phone and tablet: menus, HUD, map picker, settings, results, no clipping or overlap.
- [ ] English long strings on narrow screens; settings padding and text fitting.
- [ ] Touch controls, safe areas, rotation and pause/resume.

---

## 10. Final state and reproducibility

**Final physics engine:** default (no `[physics]` section in `project.godot`).
**Final performance work:** applied as listed in section 4; rejected items are not present.
**Shipped cap:** `GameConstants.MAX_TOTAL = 12`; 32-bot numbers are stress-test only.
**Map path:** one normal `MapBuilder.build()` per match; no map conversion or global map retention.
**Test artifact:** `tests/arena_effects_pool_test.tscn` is a dev test and is not part of the shipped gameplay flow.

Reproduce the main measurements:

```bash
GODOT=/path/to/Godot_v4.7.2-stable_linux.x86_64

# parse
timeout 180 "$GODOT" --headless --editor --quit --path .

# focused tests
for t in settings_quality_test arabic_ui_test progression_v2_test \
         performance_quality_test v4_system_test potato_quality_test \
         shader_compile_test command_rules_test sudden_death_test \
         arena_effects_pool_test; do
  timeout 120 "$GODOT" --headless --path . "res://tests/$t.tscn"
done

# capped benchmark
for total in 16 32; do
  for preset in 2 0; do
    BENCH_BOTS=$total BENCH_PRESET=$preset BENCH_SECONDS=10 \
      "$GODOT" --headless --path . res://tools/perf_bench.tscn
  done
done
```

### Limitations

- No physical Android device was available for this report.
- Headless FPS is not a phone FPS prediction; the report claims physics/CPU-time and memory-allocation improvements, not measured phone frame-rate gains.
- The 32-bot runs intentionally exceed the shipped 12-player cap.
- `race_rush_traversal_test` and the two Python invariant failures are pre-existing and documented above.
- The controlled baseline snapshot predates a few visual-only polish additions; it is still a valid CPU comparison because map construction, spawn selection and gameplay logic are unchanged, and the current tree does more VFX work rather than less.
- Jolt was tested and rejected on measured benefit; it is not enabled in the shipped project.
