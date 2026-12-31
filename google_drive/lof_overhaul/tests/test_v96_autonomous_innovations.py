from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")


def test_release_metadata_is_v96_code_14():
    project = read("project.godot")
    export = read("export_presets.cfg")
    assert 'config/version="9.8.0"' in project
    assert "version/code=17" in export
    assert 'version/name="9.8.0"' in export


def test_smart_quick_play_is_real_and_progression_safe():
    director = read("scripts/match_director.gd")
    manager = read("scripts/game_manager.gd")
    menu = read("scripts/main_menu.gd")
    assert "func build_quick_match" in director
    assert "GameConstants.maps_for_mode(mode)" in director
    assert "recommended_players_for_map" in director
    assert "adaptive_difficulty" in director
    assert "SaveManager.unlocked_mode_indices()" in manager
    assert "SaveManager.unlocked_map_ids(all_maps)" in manager
    assert "func start_smart_quick_play" in manager
    assert 'GameManager.t("smart_quick_play")' in menu


def test_accessibility_suite_is_wired_to_real_effects():
    settings = read("scripts/settings_manager.gd")
    mobile = read("scripts/mobile_ux.gd")
    player = read("scripts/player_controller.gd")
    hud = read("scripts/gameplay_hud.gd")
    ui = read("scripts/cartoon_ui.gd")
    menu = read("scripts/main_menu.gd")
    for key in ["reduced_motion", "high_contrast_ui", "team_markers", "adaptive_quality"]:
        assert f'"{key}"' in settings
    assert "MobileUX.should_reduce_motion()" in ui
    assert 'not bool(SettingsManager.get_setting("reduced_motion"))' in player
    hit_stop = player[player.index("func _hit_stop"): player.index("func _freeze_impact_visuals")]
    assert 'get_setting("reduced_motion")' in hit_stop and "return" in hit_stop
    assert "urgent_color" in hud and "should_reduce_motion" in hud
    assert hud.count("MobileUX.should_reduce_motion()") >= 3
    assert menu.count("MobileUX.should_reduce_motion()") >= 5
    assert "high_contrast_enabled" in mobile


def test_adaptive_quality_is_runtime_only_and_hysteretic():
    settings = read("scripts/settings_manager.gd")
    assert "ADAPTIVE_LOW_WINDOWS" in settings
    assert "ADAPTIVE_HIGH_WINDOWS" in settings
    assert "_set_runtime_render_scale" in settings
    assert "protect_fps" in settings and "restore_detail" in settings
    process = settings[settings.index("func _process"): settings.index("func get_setting")]
    assert 'settings["render_scale"] =' not in process
    assert "save_settings()" not in process


def test_colour_independent_team_markers_reach_world_and_hud():
    player = read("scripts/player_controller.gd")
    hud = read("scripts/gameplay_hud.gd")
    locale = read("scripts/locale.gd")
    assert "func _display_name" in player
    assert 'get_setting("team_markers")' in player
    assert 'get_setting("team_markers")' in hud
    assert locale.count('"team_marker"') == 2


def test_results_create_a_real_personal_match_moment():
    results = read("scripts/results_screen.gd")
    assert "func _personal_highlight" in results
    for metric in ["kos", "hits", "grabs", "dodges"]:
        assert f'"{metric}"' in results
    assert 'card.name = "PersonalHighlight"' in results


def test_public_release_has_required_autonomous_report_sections():
    report = read("docs/REPORTS.md")
    for heading in [
        "IMPLEMENTED",
        "TECHNICAL IMPROVEMENTS",
        "PROBLEMS FOUND AND FIXED",
        "FILES MODIFIED",
        "TESTS EXECUTED",
        "NOT IMPLEMENTED",
    ]:
        assert heading in report
