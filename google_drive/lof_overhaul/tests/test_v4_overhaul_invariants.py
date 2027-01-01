from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
read = lambda rel: (ROOT / rel).read_text(encoding="utf-8")


def test_currency_chrome_is_removed_from_general_interface():
    main = read("scripts/main_menu.gd")
    results = read("scripts/results_screen.gd")
    custom = read("scripts/customization_menu.gd")
    assert "CoinBadge" not in main
    assert "CoinPreview" not in main
    assert "ShopButton" not in main
    assert "SaveManager.coins" not in main
    assert "coins_earned" not in results and "SaveManager.coins" not in results
    assert "CustomizationWallet" in custom and "CoinBadge.new" in custom


def test_missions_are_persistent_claimable_and_localized():
    save = read("scripts/save_manager.gd")
    custom = read("scripts/customization_menu.gd")
    locale = read("scripts/locale.gd")
    for token in [
        "MISSION_DEFS", "mission_progress", "claimed_missions", "progress_",
        "func claim_mission", "mission_is_complete", "total_kos",
    ]:
        assert token in save
    claim = save.split("func claim_mission", 1)[1].split("func _mission_definition", 1)[0]
    assert "mission_is_claimed" in claim and "mission_is_complete" in claim
    assert "add_coins" in claim and "save_profile" in claim
    rewards = read("scripts/rewards_menu.gd")
    assert "MissionsBox" in rewards and "_claim_mission" in rewards and "ProgressBar" in rewards
    assert "_claim_mission" not in custom and "MissionsBox" not in custom
    for key in ["missions_title", "mission_play_3", "mission_ko_5", "mission_claim", "mission_claimed"]:
        assert locale.count(f'"{key}"') == 2


def test_bot_difficulty_is_configured_validated_replicated_and_spawned():
    game = read("scripts/game_manager.gd")
    network = read("scripts/network_manager.gd")
    main = read("scripts/main_menu.gd")
    lobby = read("scripts/lobby_manager.gd")
    rounds = read("scripts/round_manager.gd")
    player = read("scripts/player_controller.gd")
    assert "BOT_DIFFICULTY_EASY" in game and "BOT_DIFFICULTY_HARD" in game
    assert '"bot_difficulty": BOT_DIFFICULTY_MEDIUM' in game
    assert '"bot_difficulty":' in network and "sanitize_bot_difficulty" in network
    rpc_cfg = network.split("func _rpc_cfg", 1)[1].split("func _rpc_start_match", 1)[0]
    assert "sanitize_bot_difficulty" in rpc_cfg
    assert "_solo_difficulty_btn" in main and "_solo_cycle_difficulty" in main
    assert "_difficulty_btn" in lobby and "_cycle_bot_difficulty" in lobby
    assert "bot_difficulty if bot" in rounds
    assert "difficulty := GameManager.BOT_DIFFICULTY_MEDIUM" in player


def test_hard_bots_scale_all_major_decision_channels_and_hide_seek_skill():
    player = read("scripts/player_controller.gd")
    for token in [
        "BOT_TARGET_SCAN_INTERVALS", "BOT_HAZARD_INTERVALS", "BOT_MOVE_SCALES",
        "BOT_HS_SCAN_INTERVALS", "_bot_attack_reaction", "tracked_position",
        "_best_hide_room", "_safest_hide_spot", "_nearest_hs_role",
        "disguise_cooldown_left", "request_disguise", "MapBuilder.plan_path",
    ]:
        assert token in player
    hard = "GameManager.BOT_DIFFICULTY_HARD"
    assert player.count(hard) >= 6
    assert "_nearest_perceived_hs_role" in player and "_bot_can_detect_hider" in player
    assert "catch_chance: float = float([0.35, 0.72, 0.94]" in player
    assert "charge_min: float = float([0.18, 0.36, 0.62]" in player
    assert "BOT_ATTACK_REACTIONS" in player and "BOT_ATTACK_ACCURACY" in player


def test_hide_rooms_use_muted_identity_bands_nonwhite_furniture_and_local_lights():
    builder = read("scripts/map_builder.gd")
    props = read("scripts/props.gd")
    assert "_add_room_color_band" in builder
    assert builder.count("_add_room_color_band(") >= 3
    assert "LocalLampLight" in builder and "OmniLight3D.new()" in builder
    assert "omni_range = minf(rw, rd) * 0.48" in builder
    assert "if not _is_low_quality()" in builder.split("func _build_lamp", 1)[1]
    assert "room_width" in builder and "room_depth" in builder
    for token in ["CERAMIC", "CERAMIC_INNER", "APPLIANCE", "LINEN", "PILLOW"]:
        assert token in props
    # The formerly white bathroom/appliance literals must not return.
    for bright in ["Color(0.97, 0.97, 1.0)", "Color(0.96, 0.97, 1.0)", "Color(0.95, 0.96, 1.0)"]:
        assert bright not in props


def test_v4_runtime_regression_scene_exists():
    assert (ROOT / "tests/v4_system_test.gd").exists()
    assert (ROOT / "tests/v4_system_test.tscn").exists()
