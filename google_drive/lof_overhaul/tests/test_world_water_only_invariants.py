"""Invariants for the water-and-ice world.

The game is water only: there is no lava, no nuclear pool and no night sky.
This test guards the removal so a future change cannot quietly bring the
volcanic art or the moonlit sky back.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
read = lambda rel: (ROOT / rel).read_text(encoding="utf-8")


def _script_files():
    for folder in ("scripts", "scenes", "tools"):
        for path in (ROOT / folder).rglob("*"):
            if path.suffix in (".gd", ".tscn", ".gdshader"):
                yield path


def test_no_lava_or_toxic_assets_remain():
    textures = ROOT / "assets" / "textures" / "realistic"
    names = {p.name for p in textures.glob("*.png")}
    assert not any(n.startswith("lava") for n in names), names
    assert not any(n.startswith("toxic") for n in names), names
    assert not any(n.startswith("basalt") for n in names), names
    assert "water_albedo.png" in names
    assert "ice_albedo.png" in names
    assert "water_bubble.png" in names
    assert "water_splash.png" in names


def test_no_script_mentions_lava_or_toxic():
    for path in _script_files():
        text = path.read_text(encoding="utf-8").lower()
        assert "lava" not in text, path
        assert "toxic" not in text, path
        assert "nuclear" not in text, path


def test_only_one_sky_and_no_night_option():
    settings = read("scripts/settings_manager.gd")
    assert "sky_mode" not in settings
    assert "SKY_MODE" not in settings
    assert "sanitize_sky_mode" not in settings
    menu = read("scripts/settings_menu.gd")
    assert "sky_mode" not in menu
    assert "sky_night" not in menu
    locale = read("scripts/locale.gd")
    assert "sky_night" not in locale
    assert "sky_mode_note" not in locale


def test_no_night_sky_assets():
    sky = ROOT / "assets" / "sky"
    names = {p.name for p in sky.iterdir()}
    assert "puresky_night_1k.hdr" not in names
    assert "moon.png" not in names
    assert "clouds_night.png" not in names
    assert "preview_night.webp" not in names
    assert "puresky_day_1k.hdr" in names


def test_water_floor_is_the_only_death_floor():
    scenery = read("scripts/scenery.gd")
    assert "build_water_floor" in scenery
    assert "build_hazard_floor" not in scenery
    assert "_water_particles" in scenery
    assert "_ice_pillars" in scenery
    builder = read("scripts/map_builder.gd")
    assert "build_water_floor" in builder
    assert "HAZARD_BY_MAP" not in builder
    assert "hazard_kind_for" not in builder


def main() -> int:
    failures = 0
    for name, func in sorted(globals().items()):
        if name.startswith("test_") and callable(func):
            try:
                func()
                print("PASS:", name.replace("test_", ""))
            except AssertionError as exc:
                failures += 1
                print("FAIL:", name.replace("test_", ""), "->", exc)
    print("%d/6 checks passed" % (6 - failures))
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
