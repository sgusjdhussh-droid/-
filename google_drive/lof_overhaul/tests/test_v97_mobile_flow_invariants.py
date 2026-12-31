from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


def test_v97_release_metadata_and_android_identity():
    project = read("project.godot")
    export = read("export_presets.cfg")
    assert 'config/version="9.8.0"' in project
    assert "version/code=17" in export
    assert 'version/name="9.8.0"' in export
    assert 'package/unique_name="com.lastonefalls.game"' in export
    assert "architectures/armeabi-v7a=true" in export
    assert "architectures/arm64-v8a=true" in export


def test_mobile_actions_use_disjoint_circular_hit_regions():
    touch = read("scripts/touch_controls.gd")
    for marker in (
        "ACTION_GAP_DP",
        "HIT_RADIUS_SCALE := 1.0",
        "_independent_center_for",
        "_control_radius(control_name)",
        "distance + 0.01 >= required",
    ):
        assert marker in touch
    nearest = touch.split("func _nearest_action_at", 1)[1].split("\n\nfunc ", 1)[0]
    assert nearest.count("HIT_RADIUS_SCALE") == 4
    assert "* 1.2" not in nearest
    layout = touch.split("func _layout", 1)[1].split("\n\n# ---", 1)[0]
    assert 'Vector2(inward_x, bottom_y)' in layout
    assert 'Vector2(outward_x, upper_out_y)' in layout
    assert 'Vector2(inward_x, upper_in_y)' in layout


def test_pressed_denied_and_cooldown_feedback_are_per_button():
    touch = read("scripts/touch_controls.gd")
    for name in ("jump", "punch", "grab", "dash"):
        assert f'_last_action_pressed = "{name}"' in touch
        assert f'_draw_action_button("{name}"' in touch
    assert '_denied_flash := {"jump": 0.0, "punch": 0.0, "grab": 0.0, "dash": 0.0}' in touch
    assert "Denied input flashes only the last touched control" in touch
    assert "Cooldown is an outer progress ring" in touch
    assert "draw_arc(draw_rect.get_center(), ring_r" in touch
    # Gameplay no longer changes control layout; the explicit editor still can.
    began = touch.split("func _touch_began", 1)[1].split("\n\nfunc ", 1)[0]
    moved = touch.split("func _touch_moved", 1)[1].split("\n\nfunc ", 1)[0]
    assert "_begin_reposition_candidate" not in began
    assert "_update_reposition_gesture" not in moved
    assert "ControlsEditor.open" in read("scripts/settings_menu.gd")


def test_mobile_movement_has_precision_response_and_updated_guidance():
    touch = read("scripts/touch_controls.gd")
    locale = read("scripts/locale.gd")
    player = read("scripts/player_controller.gd")
    response = touch.split("func _stick_vector_from_offset", 1)[1].split("\n\nfunc ", 1)[0]
    assert "strength * strength * (3.0 - 2.0 * strength)" in response
    assert 'get_setting("joystick_sensitivity")' in response
    assert "In a match, each circular button has its own separate touch area." in locale
    assert "أثناء اللعب لكل زر دائري منطقة لمس منفصلة" in locale
    assert "Settings > Edit controls" in locale
    assert "name_plate.fixed_size = true" in player
    assert "name_plate.pixel_size = 0.0028" in player


def test_hazard_grade_and_pillars_are_colour_coded_without_collision_changes():
    scenery = read("scripts/scenery.gd")
    assert "COMFORT_SATURATION := 1.15" in scenery
    assert "COMFORT_CONTRAST := 1.10" in scenery
    pillars = scenery.split("static func _hazard_pillars", 1)[1].split("\n\n##", 1)[0]
    assert 'surface_mat("stone", tint.lightened(0.10)' in pillars
    assert "var cap_col" in pillars and "var cap_mat" in pillars
    assert pillars.count("torus(") >= 2
    assert "CollisionShape3D" not in pillars
    hazard = scenery.split("static func build_hazard_floor", 1)[1].split("\n\n##", 1)[0]
    assert '"emit": 1.35' in hazard
    assert "glow.light_energy = 1.45" in hazard
