from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CONSTANTS = (ROOT / "scripts/game_constants.gd").read_text(encoding="utf-8")
PLAYER = (ROOT / "scripts/player_controller.gd").read_text(encoding="utf-8")
ROUND = (ROOT / "scripts/round_manager.gd").read_text(encoding="utf-8")
POWERUPS = (ROOT / "scripts/powerups.gd").read_text(encoding="utf-8")
GAME = (ROOT / "scripts/game_manager.gd").read_text(encoding="utf-8")
MENU = (ROOT / "scripts/main_menu.gd").read_text(encoding="utf-8")
HUD = (ROOT / "scripts/gameplay_hud.gd").read_text(encoding="utf-8")
ARENA = (ROOT / "scripts/arena.gd").read_text(encoding="utf-8")
SAVE = (ROOT / "scripts/save_manager.gd").read_text(encoding="utf-8")


def test_central_balance_spec_drives_population_scaling():
    for helper in [
        "player_band", "hide_seeker_count", "knockout_target",
        "arena_event_interval", "arena_event_duration",
        "powerup_max_active", "powerup_spawn_window",
        "recommended_players_for_map",
    ]:
        assert f"func {helper}" in CONSTANTS
    assert 'BALANCE_VERSION := "9.4"' in CONSTANTS
    assert "GameConstants.arena_event_interval" in ROUND
    assert "func knockout_target_score" in ROUND and "goal_ko_target" in HUD
    assert "GameConstants.powerup_max_active" in POWERUPS


def test_solo_uses_competitive_rules_and_minimum_opponent():
    start = MENU.split("func _solo_start()", 1)[1].split("\n\n", 1)[0]
    assert "GameManager.start_solo(_solo, false)" in start
    assert "func _solo_start_practice" in MENU and "GameConstants.PRACTICE_DURATION" in MENU
    assert "var minimum_bots := 0 if practice else 1" in GAME
    assert MENU.count("every competitive solo match needs at least one opponent") == 2


def test_bots_have_human_like_information_reaction_and_accuracy():
    assert "_nearest_perceived_hs_role" in PLAYER
    assert "_bot_can_detect_hider" in PLAYER
    assert "_bot_can_perceive" in PLAYER
    assert "BOT_ATTACK_REACTIONS" in PLAYER and "BOT_ATTACK_ACCURACY" in PLAYER
    assert "_bot_attack_pending" in PLAYER and "func _bot_finish_attack" in PLAYER
    assert "Hard seekers continuously route to the nearest live hider" not in PLAYER
    assert "No live seeker position is consulted" in PLAYER


def test_host_authority_covers_combat_and_powerup_awards():
    server_arm = ROUND.split("func _server_arm", 1)[1].split("\n\nfunc _clear_line", 1)[0]
    assert "requested_dir.normalized().dot(flat.normalized())" in server_arm
    assert "_ko_protect_until" in server_arm
    host_collect = POWERUPS.split("func _host_collect", 1)[1].split("\n\n@rpc", 1)[0]
    assert "PICKUP_RADIUS + HOST_PICKUP_LENIENCE" in host_collect
    assert "distance_to(pickup_origin)" in host_collect


def test_map_spawn_and_pacing_are_population_aware():
    assert "group_total := 0" in ARENA
    assert "float(index) * float(list.size()) / float(total)" in ARENA
    assert "_reserve_safe_spawn" in ARENA and "_spawn_volume_is_clear" in ARENA
    assert "_spawn_group_totals" in ROUND
    assert "GameConstants.tile_tremor_count" in ROUND
    assert "GameConstants.player_band(players.size())" in ROUND


def test_progression_keeps_full_stats_but_caps_repeatable_rewards():
    assert "REWARDED_KO_CAP" in SAVE
    assert "REWARDED_DROP_XP_CAP" in SAVE
    assert "REWARDED_GRAB_XP_CAP" in SAVE
    assert "_increment_lifetime_stat(\"drops\", safe_drops)" in SAVE
    assert "COINS_PER_KO * mini(safe_drops, REWARDED_KO_CAP)" in SAVE
