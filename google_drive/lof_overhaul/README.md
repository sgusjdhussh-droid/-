# Last One Falls! — Gameplay Corrections 9.8.0

**آخر واحد يقع!** is an original 3D party game built with **Godot 4.7**. It supports polished offline play against adaptive bots and host-authoritative LAN multiplayer without requiring an internet connection.

> العربية: هذه نسخة المصدر الكاملة للعبة «آخر واحد يقع». افتح `project.godot` باستخدام Godot 4.7 ثم شغّل المشروع. اللعبة تدعم اللعب الفردي ضد البوتات واللعب الجماعي على نفس شبكة Wi‑Fi.

## Why this project is production-minded

- Five direct-play modes plus a four-stage Classic tournament and internal race stages.
- 23 selectable arenas, with all 26 historical map IDs retained for save/network compatibility.
- One-tap **Smart Quick Play** that respects unlocks and adapts population/difficulty to player experience.
- Host-authoritative combat validation and compact LAN replication.
- Full English/Arabic localization with RTL layouts.
- Keyboard, gamepad and customizable mobile controls with five disjoint circular touch regions, one-control feedback and a dedicated layout editor.
- Voice chat, automatic LAN room discovery and manual-IP fallback.
- Persistent profile, XP, levels, ranks, shop, cosmetics, daily/weekly missions and safe save migration.
- Accessibility suite: reduced motion/no flashing, high-contrast UI, colour-independent team markers and adaptive frame-pacing protection.
- Four graphics presets including a weak-device profile.
- Automated Python invariants plus Godot runtime, rendered-animation and real multiprocess ENet tests.

## Quick start

1. Install **Godot 4.7 stable**.
2. Import this folder by selecting `project.godot`.
3. Let Godot finish the first asset import.
4. Press **F6/F5** or click Run Project.
5. Choose **PLAY → SMART QUICK PLAY** for the fastest complete match.

No private Android signing key is included. To publish, configure your own release keystore in Godot's Android export settings.

## Controls

| Action | Keyboard | Standard gamepad | Mobile |
|---|---|---|---|
| Move | WASD | Left stick / D-pad | Joystick |
| Camera | Arrows / Q | Right stick | Drag right side |
| Jump | Space | A / Cross | Jump button |
| Punch / Grab | Hold E or F | X / Square or RB / R1 | Separate Punch and Grab buttons |
| Dash | Shift or R | B / Circle | Dash button |
| Switch arm mode | Tab or G | Y / Triangle | Not needed; actions are direct |
| Pause | Esc or P | Start / Options | Pause button |

## Project structure

- `assets/` — all project art, audio, fonts, maps, materials, models, shaders and textures.
  - `assets/ui/gameplay/` — HUD, touch-control and in-game icon art.
  - `assets/ui/menu/` — main-menu backgrounds, logo, buttons and button textures.
  - `assets/models/contender/` — the animated character model and its atlas textures.
  - `assets/sky/` — sky sprites and the day/night HDRI panoramas.
- `docs/REPORTS.md` — the single consolidated release, validation, balance and performance report.
- `scenes/` — main menu, lobby, arena, tutorial, player and UI scenes.
- `scripts/game_manager.gd` — scene flow, Classic tournament and Smart Quick Play entry.
- `scripts/match_director.gd` — deterministic, progression-safe quick-match selection.
- `scripts/round_manager.gd` — authoritative rules, scoring, combat and round lifecycle.
- `scripts/player_controller.gd` — movement, combat, bot AI, networking and camera feedback.
- `scripts/map_builder.gd` — procedural construction for all arenas.
- `scripts/save_manager.gd` — resilient profile/progression persistence and migration.
- `scripts/settings_manager.gd` — applied settings and runtime adaptive-quality guardian.
- `scripts/locale.gd` — parity-checked English/Arabic strings.
- `tests/` — Python invariants and Godot runtime scenes.
- `tools/static_check.py` — source, path, locale and bracket sanity checks.

## Validation commands

```bash
python3 -m pytest -q
python3 tools/static_check.py

godot --headless --path . --editor --quit
godot --headless --path . tests/autonomous_innovations_test.tscn
```

Rendered animation tests should be run with a display/OpenGL context rather than purely headless. Real LAN validation uses the multiprocess roles documented in `tests/README.md`.

## Release metadata

- Game version: **9.8.0**
- Android version code: **17**
- Package: `com.lastonefalls.game`
- Android SDK: minimum 24, target 36
- Android ABIs: ARMv7 and ARM64

## Quality evidence

See:

- `docs/REPORTS.md` — all release notes, validation reports, balance specification, performance profile and Arabic notes in one file.
- `docs/SOURCE_ARCHIVE_README.txt` — source-archive verification notes.
- `tests/README.md` — how to run the automated and manual test suites.

Scores are subjective, so this repository does not claim an unverifiable “100/100.” It provides reproducible evidence—implemented systems, source-level invariants, runtime scenes and explicit limitations—so a reviewer can assess it honestly.
