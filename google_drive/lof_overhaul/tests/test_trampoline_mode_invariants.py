#!/usr/bin/env python3
"""Source invariants for the requested trampoline parkour rules.

These checks are intentionally source-level: they can run without Godot, but
they do not replace the runtime scenes in tests/.  The mode used to award a
timed KO score; the requested rules are now safe recovery + first summit win.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
const = (ROOT / "scripts/game_constants.gd").read_text(encoding="utf-8")
builder = (ROOT / "scripts/map_builder.gd").read_text(encoding="utf-8")
player = (ROOT / "scripts/player_controller.gd").read_text(encoding="utf-8")
round_manager = (ROOT / "scripts/round_manager.gd").read_text(encoding="utf-8")
lobby = (ROOT / "scripts/lobby_manager.gd").read_text(encoding="utf-8")
menu = (ROOT / "scripts/main_menu.gd").read_text(encoding="utf-8")
locale = (ROOT / "scripts/locale.gd").read_text(encoding="utf-8")
hud = (ROOT / "scripts/gameplay_hud.gd").read_text(encoding="utf-8")
voice = (ROOT / "scripts/voice_chat.gd").read_text(encoding="utf-8")


def body(source: str, name: str) -> str:
    match = re.search(r"^func %s\(.*?(?=^func |^@rpc|\Z)" % re.escape(name), source, re.S | re.M)
    return match.group(0) if match else ""


checks = {
    "trampoline mode registered": "const MODE_TRAMPOLINE := 4" in const and "const MODE_COUNT := 5" in const,
    "five trampoline maps registered": all(k in const for k in ["map_bounce_dome", "map_neon_springs", "map_candy_cloud", "map_sky_bounce", "map_pinball_bounce"]),
    "all trampoline maps built": all(k in builder for k in ["MAP_BOUNCE_DOME", "MAP_NEON_SPRINGS", "MAP_CANDY_CLOUD", "MAP_SKY_BOUNCE", "MAP_PINBALL_BOUNCE"]),
    "bounce surface metadata": 'set_meta("bounce_strength"' in builder and 'add_to_group("trampoline_surfaces")' in builder,
    "player bounce is authority-only": "not is_multiplayer_authority()" in player and "MODE_TRAMPOLINE" in player,
    # Combat was not requested to be removed; falls are the part that changes.
    "trampoline keeps existing combat": "or mode == GameConstants.MODE_TRAMPOLINE" in body(round_manager, "are_enemies"),
    "KO is the only respawn score loop": "return mode == GameConstants.MODE_KNOCKOUT" in body(round_manager, "is_respawn_score_mode") and "MODE_TRAMPOLINE" not in body(round_manager, "is_respawn_score_mode"),
    "trampoline has its own safe fall recovery": "func _trampoline_respawn(id: int)" in round_manager and "func _apply_trampoline_respawn" in round_manager and "_rpc_trampoline_respawn" in round_manager,
    "trampoline fall does not enter KO elimination": "mode == GameConstants.MODE_TRAMPOLINE:\n\t\tif state == State.PLAYING and players.has(id):\n\t\t\t_trampoline_respawn(id)" in body(round_manager, "_queue_elimination"),
    "parkour recovery has no fall penalty": "falls[id]" not in body(round_manager, "_trampoline_respawn") and '"falls": 0' in body(round_manager, "_trampoline_build_results"),
    "first summit crossing ends the race": '_end_round("trampoline_finished")' in body(round_manager, "_trampoline_tick") and "trampoline_finished[id] = elapsed" in body(round_manager, "_trampoline_tick"),
    "progress leader is not a winner without finishing": '"finished": trampoline_finished.has(id)' in body(round_manager, "_trampoline_build_results") and '"finished": race_finished.has(id)' in body(round_manager, "_race_build_results") and "not bool(r.get(\"finished\", false))" in body(round_manager, "_apply_end"),
    "trampoline has an explicit finish trigger": '"finish_radius"' in builder and '"finish": summit' in builder and "checker" in builder,
    "trampoline route is longer and has timed obstacles": '"recovery_springs"' in builder and '"timed_hazards"' in builder and "_sweeper(arena" in builder,
    "race and parkour state replicate to clients": "_rpc_race_snapshot" in round_manager and "_apply_race_snapshot" in round_manager and "_race_snapshot()" in round_manager,
    "lobby mode selector includes trampoline": "GameConstants.MANUAL_MODES" in lobby and "GameConstants.MODE_LABEL_KEYS" in lobby,
    "solo selector includes trampoline": "GameConstants.MANUAL_MODES" in menu and "MODE_LABEL_KEYS" in menu,
    "Arabic and English mode/goal labels": locale.count('"mode_trampoline"') == 2 and locale.count('"goal_trampoline"') == 2 and locale.count('"trampoline_go"') == 2,
    "HUD has a parkour board instead of KO scoring": "_refresh_trampoline_board" in hud and "key = \"goal_trampoline\"" in hud,
    "hazard cycle is locked twenty then movable twenty": all(k in const for k in ["HAZARD_LOCK_DURATION := 20.0", "HAZARD_MOVE_DURATION := 20.0"]) and "is_movable_at" in (ROOT / "scripts/obstacles/rotating_hammer.gd").read_text(encoding="utf-8"),
    "wall magnet is optional and strength-adjustable": all(k in (ROOT / "scripts/settings_manager.gd").read_text(encoding="utf-8") for k in ["wall_magnet_enabled", "wall_magnet_strength"]) and "wall_magnet_wish" in player,
    "finished racers still recover instead of falling forever": "if mode == GameConstants.MODE_RACE:\n\t\tif state == State.PLAYING and players.has(id):" in body(round_manager, "_queue_elimination") and "race_finished.has(id)" not in body(round_manager, "_race_respawn"),
    "self monitoring restricted to mic test": "if on and not test_mode" in voice and "if monitor and not test_mode" in voice,
    "raw microphone bus always muted": "AudioServer.set_bus_mute(mic_idx, true)" in voice,
}

failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + " - " + name)
if failed:
    raise SystemExit(1)
print(f"{len(checks)}/{len(checks)} trampoline parkour/audio source invariants passed")
