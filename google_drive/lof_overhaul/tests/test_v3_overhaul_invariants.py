from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
read = lambda rel: (ROOT / rel).read_text(encoding="utf-8")


def test_every_mode_uses_validated_custom_duration():
    constants = read("scripts/game_constants.gd")
    network = read("scripts/network_manager.gd")
    round_manager = read("scripts/round_manager.gd")
    main_menu = read("scripts/main_menu.gd")
    lobby = read("scripts/lobby_manager.gd")
    assert "MIN_ROUND_TIME := 30.0" in constants
    assert "MAX_ROUND_TIME := 900.0" in constants
    duration_case = network.split('"round_time":', 1)[1].split('"team_count":', 1)[0]
    assert "MODE_HIDE" not in duration_case
    assert "MIN_ROUND_TIME" in duration_case and "MAX_ROUND_TIME" in duration_case
    setup = round_manager.split("func setup(", 1)[1].split("func _build_teams", 1)[0]
    assert "default_round_time(mode)" in setup
    duration_assignment = setup.split("# round_time is authoritative", 1)[1].split("remaining =", 1)[0]
    assert "if mode == GameConstants.MODE_HIDE" not in duration_assignment
    assert "_solo_time_btn" in main_menu and "_solo_cycle_time" in main_menu
    assert "_time_minus" in lobby and "_time_plus" in lobby and "_change_round_time" in lobby


def test_hider_disguise_choice_is_host_authoritative_and_rate_limited():
    constants = read("scripts/game_constants.gd")
    rounds = read("scripts/round_manager.gd")
    hud = read("scripts/gameplay_hud.gd")
    assert "HS_DISGUISE_COOLDOWN := 22.0" in constants
    for token in [
        "func request_disguise", "_rpc_request_disguise", "get_remote_sender_id()",
        "func _server_choose_disguise", "disguise_cooldown_left", "PropsLib.PROP_COUNT",
        "_rpc_hs_prop_changed", "hs_prop_changed_at",
    ]:
        assert token in rounds
    validation = rounds.split("func _server_choose_disguise", 1)[1].split("func _apply_hs_prop", 1)[0]
    assert "HS_ROLE_HIDER" in validation and "alive.get" in validation
    assert "state != State.PLAYING" in validation and "disguise_cooldown_left" in validation
    assert "_open_disguise_chooser" in hud and "PropsLib.NAME_KEYS" in hud
    assert "round_manager.request_disguise" in hud


def test_map_picker_supports_search_size_filter_and_filtered_random():
    picker = read("scripts/map_picker.gd")
    for token in ["_search_edit", "_size_filter", "func _apply_filters", "_visible_maps", "map_search"]:
        assert token in picker
    random_block = picker.split("func _on_random_pressed", 1)[1].split("func _pick", 1)[0]
    assert "_visible_maps" in random_block


def test_classic_visuals_use_seam_free_authored_geometry_not_cloud_puffs():
    scenery = read("scripts/scenery.gd")
    builder = read("scripts/map_builder.gd")
    assert "static func annulus" in scenery and "SurfaceTool.new()" in scenery
    assert "Scenery.annulus(r_in, r_out" in builder
    assert "Scenery.annulus(mid - width" in builder
    sky_block = builder.split("static func _sky_decor", 1)[1].split("static func _balloons", 1)[0]
    assert "build_cloud_field" not in sky_block and "build_cloud_sea" not in sky_block
    assert "build_atmospheric_horizon" in sky_block
    assert "cylinder(0.0," not in builder, "classic scenery must not use pointed cone primitives"
    assert "SignalBeacon" in builder and "ArchitecturalHorizon" in scenery


def test_hide_map_barriers_publish_alignment_contract_and_engine_regression():
    builder = read("scripts/map_builder.gd")
    assert builder.count('add_to_group("solid_barriers")') >= 2
    assert builder.count('set_meta("barrier_size"') >= 2
    test = read("tests/barrier_collision_test.gd")
    assert "PhysicsRayQueryParameters3D.create" in test
    assert "collision aligns with authored dimensions" in test
    assert (ROOT / "tests/barrier_collision_test.tscn").exists()
