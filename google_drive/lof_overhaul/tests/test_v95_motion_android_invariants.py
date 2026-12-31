from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PROJECT = (ROOT / "project.godot").read_text()
EXPORT = (ROOT / "export_presets.cfg").read_text()
PLAYER = (ROOT / "scripts/player_controller.gd").read_text()
ANIMATOR = (ROOT / "scripts/character/contender_animator.gd").read_text()
VISUALS = (ROOT / "scripts/character/contender_visuals.gd").read_text()
ROUND = (ROOT / "scripts/round_manager.gd").read_text()
CONSTANTS = (ROOT / "scripts/game_constants.gd").read_text()


def test_v95_android_metadata_and_architectures():
    # V9.5 motion/Android guarantees are inherited by the V9.6 release.
    assert 'config/version="9.8.0"' in PROJECT
    assert 'version/code=17' in EXPORT
    assert 'version/name="9.8.0"' in EXPORT
    assert 'package/unique_name="com.lastonefalls.game"' in EXPORT
    assert 'architectures/armeabi-v7a=true' in EXPORT
    assert 'architectures/arm64-v8a=true' in EXPORT
    assert 'package/show_as_launcher_app=true' in EXPORT


def test_dedicated_swim_and_shoulder_dash_states_exist():
    assert 'st = &"swim_dash" if in_dash else &"swim"' in ANIMATOR
    assert 'st = &"air_dash"' in ANIMATOR
    assert 'if grounded and in_dash:' in ANIMATOR
    assert 'Alternating hip-driven flutter kick' in ANIMATOR
    assert 'Stable trailing legs for the shoulder lunge' in ANIMATOR


def test_dash_keeps_full_gravity_and_motion_bits_replicate():
    gravity_line = 'velocity.y = maxf(velocity.y - gravity * gravity_scale * fall_mult * delta, -max_fall_speed)'
    assert gravity_line in PLAYER
    assert '0.25 if _dash_timer' not in PLAYER
    assert 'dash_bit | (water_bit << 1)' in VISUALS
    assert '_net_dash = (anim & 1) != 0' in VISUALS
    assert '_net_water = ((anim >> 1) & 1) != 0' in VISUALS


def test_body_contact_is_host_validated_and_medium_strength():
    for token in [
        'BODY_BUMP_RANGE', 'BODY_BUMP_HEIGHT', 'BODY_BUMP_MIN_SPEED',
        'BODY_BUMP_MIN_APPROACH', 'BODY_BUMP_FORCE', 'BODY_BUMP_COOLDOWN',
        'BODY_BUMP_STUN',
    ]:
        assert token in CONSTANTS
    assert '@rpc("any_peer", "call_remote", "reliable")\nfunc _rpc_request_body_bump' in ROUND
    assert 'func _server_body_bump' in ROUND
    assert 'if not _clear_line(a, b):' in ROUND
    assert 'motion.dot(direction) < GameConstants.BODY_BUMP_MIN_APPROACH' in ROUND
    assert 'func apply_body_bump' in PLAYER


def test_noncombat_stages_reject_arms_and_body_shoves():
    assert 'func is_combat_allowed() -> bool:' in ROUND
    assert 'mode != GameConstants.MODE_HIDE and mode != GameConstants.MODE_RACE' in ROUND
    assert 'not is_combat_allowed()' in ROUND
    assert 'not round_manager.is_combat_allowed()' in PLAYER
    assert '_try_catch() # Hide keeps its non-damaging catch/hug interaction.' in PLAYER
