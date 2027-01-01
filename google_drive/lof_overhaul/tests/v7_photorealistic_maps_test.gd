extends Node
## V7 runtime checks for the compact photographic material library.

const Scenery := preload("res://scripts/scenery.gd")
const MapBuilder := preload("res://scripts/map_builder.gd")
const PropsLib := preload("res://scripts/props.gd")

const SURFACES := ["concrete", "stone", "wood", "ceramic", "metal", "rubber", "fabric"]

var failures := 0


func check(ok: bool, label: String) -> void:
	print("[V7] %s %s" % ["PASS" if ok else "FAIL", label])
	if not ok:
		failures += 1


func _ready() -> void:
	var saved: Dictionary = SettingsManager.settings.duplicate(true)
	var all_loaded := true
	var all_compact := true
	var all_normals := true
	for surface in SURFACES:
		var material := Scenery.surface_mat(surface, Color(0.66, 0.58, 0.48), -1.0, 1.5)
		all_loaded = all_loaded and material != null and material.albedo_texture != null
		all_normals = all_normals and material.normal_enabled and material.normal_texture != null
		if material.albedo_texture != null:
			all_compact = all_compact and material.albedo_texture.get_width() <= 512 and material.albedo_texture.get_height() <= 512
		if material.normal_texture != null:
			all_compact = all_compact and material.normal_texture.get_width() <= 512 and material.normal_texture.get_height() <= 512
	check(all_loaded, "all seven generated albedo surfaces load")
	check(all_normals, "all seven surfaces include normal depth")
	check(all_compact, "every texture is capped at 512 px for weak devices")

	SettingsManager.apply_preset(SettingsManager.PRESET_POTATO)
	var potato_floor := Scenery.floor_mat(Color(0.45, 0.52, 0.58), 0.82, 1.5) as StandardMaterial3D
	SettingsManager.apply_preset(SettingsManager.PRESET_HIGH)
	var high_floor := Scenery.floor_mat(Color(0.45, 0.52, 0.58), 0.82, 1.5) as StandardMaterial3D
	check(potato_floor != null and high_floor != null and potato_floor.albedo_texture == high_floor.albedo_texture,
		"POTATO and HIGH share the same optimized photographic appearance")
	check(potato_floor != null and potato_floor.texture_filter == BaseMaterial3D.TEXTURE_FILTER_LINEAR_WITH_MIPMAPS,
		"materials use inexpensive mipmapped filtering")

	var wall_root := Node3D.new()
	add_child(wall_root)
	MapBuilder._wall(wall_root, Vector3(4.0, 2.5, 0.3), Vector3.ZERO, Color(0.62, 0.56, 0.48))
	var wall_mesh := wall_root.find_child("*", true, false) as MeshInstance3D
	var wall_textured := false
	for node in wall_root.find_children("*", "MeshInstance3D", true, false):
		var mi := node as MeshInstance3D
		var material := mi.material_override as StandardMaterial3D
		if material != null and material.albedo_texture != null:
			wall_textured = true
	check(wall_textured, "map walls use the generated concrete material")

	var sofa := PropsLib.build(2)
	add_child(sofa)
	var prop_textured := 0
	for node in sofa.find_children("*", "MeshInstance3D", true, false):
		var mi := node as MeshInstance3D
		var material := mi.material_override as StandardMaterial3D
		if material != null and material.albedo_texture != null:
			prop_textured += 1
	check(prop_textured >= 4, "hide-and-seek furniture uses shared photographic fabric")

	var rubber := Scenery.surface_mat("rubber", Color(0.82, 0.26, 0.32))
	var metal := Scenery.surface_mat("metal", Color(0.82, 0.26, 0.32))
	check(rubber.roughness > metal.roughness and metal.metallic > rubber.metallic,
		"rubber and metal retain distinct physical responses")
	check(Scenery.cache_stats()["mat_cache_size"] < Scenery.RESOURCE_CACHE_LIMIT,
		"shared materials remain inside the bounded weak-device cache")

	sofa.queue_free()
	wall_root.queue_free()
	SettingsManager.settings = saved
	SettingsManager.apply_all()
	SettingsManager.save_settings()
	print("[V7] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)
