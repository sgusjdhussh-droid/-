from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


def section(text: str, start: str, end: str) -> str:
    return text.split(start, 1)[1].split(end, 1)[0]


def test_v98_release_metadata_and_android_identity():
    assert 'config/version="9.8.0"' in read("project.godot")
    export = read("export_presets.cfg")
    assert "version/code=17" in export
    assert 'version/name="9.8.0"' in export
    assert 'package/unique_name="com.lastonefalls.game"' in export
    assert "architectures/armeabi-v7a=true" in export
    assert "architectures/arm64-v8a=true" in export


def test_touch_movement_is_not_side_gated_and_camera_uses_second_free_finger():
    touch = read("scripts/touch_controls.gd")
    began = section(touch, "func _touch_began", "\n\nfunc _touch_moved")
    assert "Movement-first ownership" in began
    assert "if _joy_touch == -1:" in began
    assert "_is_joystick_side(pos)" not in began
    assert "elif _cam_touch == -1:" in began
    side = section(touch, "func _is_joystick_side", "\n\n## Smoothstep")
    assert "return true" in side
    assert "0.45" not in side


def test_punch_and_grab_own_separate_touch_charge_channels():
    touch = read("scripts/touch_controls.gd")
    player = read("scripts/player_controller.gd")
    for marker in (
        "_punch_charge_t", "_grab_charge_t",
        "_punch_charge_release", "_grab_charge_release",
        "func consume_punch_charge()", "func consume_grab_charge()",
    ):
        assert marker in touch
    ended = section(touch, "func _touch_ended", "\n\nfunc _is_joystick_side")
    assert "_punch_charge_release = clampf(_punch_charge_t" in ended
    assert "_grab_charge_release = clampf(_grab_charge_t" in ended
    assert "_charge_release = clampf(_charge_t" not in ended
    assert "_push_charge = touch_controls.consume_punch_charge()" in player
    assert "_push_charge = touch_controls.consume_grab_charge()" in player


def test_indoor_spawn_probe_cannot_select_a_roof():
    arena = read("scripts/arena.gd")
    projector = section(arena, "func _project_to_stable_support", "\n\nfunc _support_is_stable")
    assert "candidate.y + 0.75" in projector
    assert "candidate.y + 8.0" not in projector
    assert "local_point.y > candidate.y + 0.20" in projector
    assert 'node.is_in_group("spawn_blocking_overhead")' in arena
    builder = read("scripts/map_builder.gd")
    ceiling = section(builder, "static func _build_ceiling", "\n\n## Ceiling lamp")
    assert 'add_to_group("spawn_blocking_overhead")' in ceiling


def test_every_hide_room_gets_a_colour_identity_and_block_code():
    builder = read("scripts/map_builder.gd")
    assert "const ROOM_IDENTITY_COLORS :=" in builder
    assert "static func _add_room_identity_pattern" in builder
    assert 'holder.name = "RoomLandmark%d" % room_index' in builder
    assert 'holder.set_meta("pattern_kind"' in builder
    house = section(builder, "static func _build_house", "\n\n## Room-specific upper-wall bands")
    assert "_room_identity_color(ri, style, fcol)" in house
    assert "_add_room_identity_pattern(house" in house
    assert '"identity_color": identity' in house
    school = section(builder, "static func _build_school", "\n\nstatic func _build_house")
    assert "_add_room_identity_pattern(school" in school


def test_trampoline_maps_exclusively_build_combat_parkour_to_a_mountain():
    builder = read("scripts/map_builder.gd")
    trampoline = section(builder, "static func _build_trampoline", "\n## School:")
    for marker in (
        '"bounce_gaps"', '"combat_pads"', '"climb"', '"slide"',
        '"mountain_goal"', '"MountainSlide"', '"SummitTrampoline"',
        '"parkour_route": route', 'add_to_group("trampoline_mountain_goal")',
    ):
        assert marker in trampoline
    build_dispatch = section(builder, "static func build", "\n\n# ---------------------------------------------------------------------------\n# Shared helpers")
    assert build_dispatch.count("_build_trampoline(arena") == 5
    assert "_make_parkour_block" not in build_dispatch
    assert "_make_mountain_stage" not in build_dispatch


def test_shrinking_normal_floors_are_level_coherent_surfaces():
    builder = read("scripts/map_builder.gd")
    disc = section(builder, "static func _tiered_disc", "\n\n## `drops` false")
    box = section(builder, "static func _tiered_box", "\n\nstatic func _slab_shape")
    assert "_checker_tiles(" not in disc
    assert "var plate: Color = color" in disc
    assert "Scenery.annulus(r_in, r_out, 1.0" in disc
    assert "Vector3(0, -0.5, 0)" in disc
    assert "_quarter_plates(" not in box
    assert "var plate: Color = color" in box
    assert "top_color" not in box
    assert "0.14" not in box
