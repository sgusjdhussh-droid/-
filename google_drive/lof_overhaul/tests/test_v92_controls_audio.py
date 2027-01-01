from __future__ import annotations

import hashlib
from pathlib import Path
import wave

ROOT = Path(__file__).resolve().parents[1]


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


def test_v92_version_and_restored_cartoon_mobile_art_are_exact():
    # Historical art invariants remain exact while release metadata advances.
    assert 'config/version="9.8.0"' in read("project.godot")
    expected = {
        "dash.png": "9708c1091535191dd720cb0ffffede2d960ee868579226336019f6d64dc1cf68",
        "joystick.png": "b6f089415795c083ef4b1a1a779067c071bc5b8b5ef1c1b55af35aae415314e0",
        "joystick_bg.png": "d35d83c03a16ce79cfb93d6bf0c528830ea395fc829af308698d6b4d47d578e4",
        "grab.png": "e00b4ffa0ff1548fe6e0f16bce54158a744ab3142aab96a6a5db631115d91bf3",
        "jump.png": "c5332b5d666aaf754143a370d1a2119356e9c5d6e94377d84ad1ee30563f8bea",
        "punch.png": "9419a7f5335ff6f5c7d50fb3537e56c5add6ef0c97b675b520b5e224f80a886b",
        "pause_1.png": "24bc0ec6f4677f945ef5dc9f089f5604577661552b38798d85bf410233059a2c",
        "pause_2.png": "5dce6b3494e3ac228ba22724cf7233de0de20ed0d66c36b801144ab8c087b462",
        "music_1.png": "991cbf86f3f1d842b6738a5fbf5cb700f9917bfc2ff768d9bf626241814bd144",
        "music_2.png": "1670b30f7e925c8a946f48e7cbe4b2dcceac332d7c3dc5b55db960d27a28028d",
    }
    art = ROOT / "assets" / "ui" / "gameplay"
    for name, digest in expected.items():
        assert hashlib.sha256((art / name).read_bytes()).hexdigest() == digest, name


def test_each_mobile_control_has_independent_persistent_position_and_scale():
    settings = read("scripts/settings_manager.gd")
    touch = read("scripts/touch_controls.gd")
    for control in ("joy", "jump", "punch", "grab", "dash"):
        for suffix in ("x", "y", "s"):
            assert f'"ctl_{control}_{suffix}"' in settings
        assert f'_ov_center("{control}"' in touch
    assert 'SettingsManager.set_setting("ctl_%s_x" % control_name' in touch
    assert 'SettingsManager.set_setting("ctl_%s_y" % control_name' in touch
    assert "shared group offset" in touch
    assert "_clamp_control_center" in touch and "MobileUX.safe_insets" in touch


def test_gameplay_captures_one_control_and_layout_editing_is_explicit():
    touch = read("scripts/touch_controls.gd")
    editor = read("scripts/controls_editor.gd")
    began = touch.split("func _touch_began", 1)[1].split("\n\nfunc ", 1)[0]
    moved = touch.split("func _touch_moved", 1)[1].split("\n\nfunc ", 1)[0]
    assert "_begin_reposition_candidate" not in began
    assert "_update_reposition_gesture" not in moved
    assert "Gameplay owns the touch until release" in touch
    assert "edit_mode = true" in editor
    assert "_independent_center_for" in touch
    assert "Only this control's two keys are written" in touch
    assert "SettingsManager.save_settings()" in editor


def test_old_audio_files_are_gone_and_original_replacement_manifest_is_valid():
    audio = ROOT / "assets" / "audio"
    assert not (audio / "voice").exists()
    assert not list(audio.rglob("*.mp3"))
    assert not list(audio.rglob("*.ogg"))
    wavs = sorted(audio.rglob("*.wav"))
    assert len(wavs) == 25
    manifest = read("assets/audio/ORIGINAL_AUDIO_MANIFEST.txt")
    assert "No recording, sample pack, speech model" in manifest
    for path in wavs:
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        assert f"{digest}  {path.relative_to(audio).as_posix()}" in manifest


def test_original_audio_formats_and_music_layers_are_mobile_safe_and_aligned():
    audio = ROOT / "assets" / "audio"
    sfx = sorted((audio / "original_sfx").glob("*.wav"))
    assert len(sfx) == 20
    for path in sfx:
        with wave.open(str(path), "rb") as stream:
            assert stream.getnchannels() == 1
            assert stream.getsampwidth() == 2
            assert stream.getframerate() == 44_100
            assert stream.getnframes() > 2_000
    layer_frames = []
    for name in ("music.wav", "music_pulse.wav", "music_chaos.wav"):
        with wave.open(str(audio / name), "rb") as stream:
            assert stream.getnchannels() == 2
            assert stream.getsampwidth() == 2
            assert stream.getframerate() == 22_050
            layer_frames.append(stream.getnframes())
    assert len(set(layer_frames)) == 1
    manager = read("scripts/audio_manager.gd")
    assert 'RECORDED_SFX_DIR := "res://assets/audio/original_sfx/"' in manager
    assert 'for suffix in ["music_pulse", "music_chaos"]' in manager
    assert "_load_loop_stream" in manager and "LOOP_FORWARD" in manager
    assert "_recorded_sfx_play" in manager


def test_original_audio_is_reproducible_from_shipped_generator():
    generator = read("tools/generate_original_audio.py")
    assert "RNG = np.random.default_rng(92026)" in generator
    assert "shutil.rmtree(OUT)" in generator
    assert "make_sfx" in generator and "make_music_layers" in generator and "make_ambience" in generator
