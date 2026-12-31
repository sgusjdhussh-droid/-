extends Node3D
## Release-evidence renderer for the V9.8 gameplay correction pass.

const Builder := preload("res://scripts/map_builder.gd")

var camera: Camera3D
var current_map: Node3D
var output_dir := ""


func _ready() -> void:
	call_deferred("run_capture")


func run_capture() -> void:
	SettingsManager.settings["graphics_preset"] = SettingsManager.PRESET_HIGH
	output_dir = OS.get_environment("V98_CAPTURE_DIR")
	if output_dir == "":
		output_dir = ProjectSettings.globalize_path("user://v98_corrections")
	DirAccess.make_dir_recursive_absolute(output_dir)
	var world := WorldEnvironment.new()
	var env := Environment.new()
	env.background_mode = Environment.BG_COLOR
	env.background_color = Color(0.075, 0.12, 0.20)
	env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env.ambient_light_color = Color(0.88, 0.91, 1.0)
	env.ambient_light_energy = 0.92
	env.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	world.environment = env
	add_child(world)
	var key := DirectionalLight3D.new()
	key.rotation_degrees = Vector3(-52, -28, 0)
	key.light_energy = 1.25
	key.shadow_enabled = true
	add_child(key)
	camera = Camera3D.new()
	camera.fov = 60.0
	camera.current = true
	add_child(camera)

	await capture_map(Builder.MAP_BOUNCE_DOME, "trampoline_mountain_route.png",
		Vector3(36, 31, -23), Vector3(0, 4.0, 42.0), false, 72.0)
	await capture_map(Builder.MAP_VILLA, "hide_room_identities.png",
		Vector3(0, 4.72, 0), Vector3(0, 0, 0), true, 43.0)
	await capture_map(Builder.MAP_CLOUD, "unified_level_arena.png",
		Vector3(18, 19, 19), Vector3(0, 0.2, 0), false, 60.0)
	get_tree().quit(0)


func capture_map(map_id: int, file_name: String, camera_pos: Vector3, target: Vector3,
		orthogonal: bool, view_size: float) -> void:
	if current_map != null:
		current_map.queue_free()
		await get_tree().process_frame
	current_map = Node3D.new()
	current_map.set_script(load("res://tests/map_test_fixture.gd"))
	current_map.set("map_id", map_id)
	add_child(current_map)
	Builder.build(map_id, current_map)
	# Validation images isolate authored gameplay geometry from the huge animated
	# hazard horizon so floor seams, room codes and route spacing remain legible.
	current_map.decor_root.visible = false
	camera.projection = Camera3D.PROJECTION_ORTHOGONAL if orthogonal else Camera3D.PROJECTION_PERSPECTIVE
	camera.size = view_size
	camera.fov = view_size
	camera.global_position = camera_pos
	camera.look_at(target, Vector3(0, 0, -1) if orthogonal else Vector3.UP)
	for frame in 10:
		await get_tree().process_frame
	await RenderingServer.frame_post_draw
	var image := get_viewport().get_texture().get_image()
	var error := image.save_png(output_dir.path_join(file_name))
	print("[V98-CAPTURE] map=%d file=%s size=%s result=%d" % [map_id, file_name, str(image.get_size()), error])
