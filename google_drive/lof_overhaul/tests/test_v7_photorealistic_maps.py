from pathlib import Path
import struct

ROOT = Path(__file__).resolve().parents[1]
TEXTURES = ROOT / "assets/textures/realistic"
SURFACES = ("concrete", "stone", "wood", "ceramic", "metal", "rubber", "fabric")


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


def png_size(path: Path) -> tuple[int, int]:
    data = path.read_bytes()[:24]
    assert data[:8] == b"\x89PNG\r\n\x1a\n"
    return struct.unpack(">II", data[16:24])


def test_seven_compact_photo_surface_pairs_are_present():
    total = 0
    for surface in SURFACES:
        for kind in ("albedo", "normal"):
            path = TEXTURES / f"{surface}_{kind}.png"
            assert path.exists() and path.stat().st_size > 4_000
            assert png_size(path) == (512, 512)
            total += path.stat().st_size
    assert total < 5_000_000


def test_texture_imports_are_vram_compressed_mipped_and_bounded():
    for surface in SURFACES:
        for kind in ("albedo", "normal"):
            src = (TEXTURES / f"{surface}_{kind}.png.import").read_text(encoding="utf-8")
            assert "compress/mode=2" in src
            assert "mipmaps/generate=true" in src
            assert "process/size_limit=512" in src
            if kind == "normal":
                assert "compress/normal_map=1" in src


def test_all_quality_tiers_share_the_same_material_library():
    scenery = read("scripts/scenery.gd")
    floor_body = scenery.split("static func floor_mat(", 1)[1].split("\nstatic func ", 1)[0]
    surface_body = scenery.split("static func surface_mat(", 1)[1].split("\nstatic func ", 1)[0]
    assert "_low_quality()" not in floor_body
    assert "_low_quality()" not in surface_body
    assert 'm.texture_filter = BaseMaterial3D.TEXTURE_FILTER_LINEAR_WITH_MIPMAPS' in surface_body
    assert "normal_enabled = true" in surface_body
    assert "uv1_scale" in surface_body


def test_every_retained_map_family_uses_photographic_surfaces_with_safe_legacy_ids():
    maps = read("scripts/map_builder.gd")
    assert "static func _map_mat(" in maps
    assert 'Scenery.surface_mat("stone"' in maps
    assert 'Scenery.surface_mat("wood"' not in maps or "floor_surface" in maps
    assert 'Scenery.surface_mat(floor_surface' in maps
    assert 'Scenery.surface_mat("fabric"' in maps
    assert 'Scenery.surface_mat("rubber"' in maps
    assert 'Scenery.surface_mat("metal"' in maps
    # Catalog IDs remain stable while three confusing floor variants are retired
    # from selection without deleting assets or breaking old saves.
    constants = read("scripts/game_constants.gd")
    assert maps.count("const MAP_") == 26
    assert "const RETIRED_MAP_IDS: Array[int] = [2, 18, 24]" in constants
    assert "if not GameConstants.map_is_active(map_id):" in maps
    assert "CollisionShape3D.new()" in maps and "_batch_meshes(arena)" in maps


def test_props_and_obstacles_use_shared_realistic_materials():
    props = read("scripts/props.gd")
    assert "Scenery.prop_mat" in props
    assert '"fabric"' in props and '"ceramic"' in props
    for rel in (
        "scripts/obstacles/rotating_hammer.gd",
        "scripts/obstacles/moving_platform.gd",
        "scripts/obstacles/bumper.gd",
        "scripts/obstacles/floor_zone.gd",
    ):
        assert "Scenery.surface_mat" in read(rel)
