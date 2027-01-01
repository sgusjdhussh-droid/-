extends Node3D
## Offline authoring tool; captures actual map geometry under the compatibility renderer.
## Run via tools/render_map_previews.tscn with a graphics display; outputs thumbnails for the curated active maps.
const Builder := preload("res://scripts/map_builder.gd")
const Scenery := preload("res://scripts/scenery.gd")
const GameConstants := preload("res://scripts/game_constants.gd")
var _cam: Camera3D
func _ready() -> void:
	call_deferred("run_capture")
func run_capture() -> void:
	var world := WorldEnvironment.new()
	var env := Environment.new()
	# Real in-game sky + the shared punchy colour grade, so the picker shows
	# the maps exactly as they render now (blue water world, day sky).
	var sky := Sky.new()
	sky.sky_material = Scenery.build_sky_material()
	sky.radiance_size = Sky.RADIANCE_SIZE_64
	env.background_mode = Environment.BG_SKY
	env.sky = sky
	env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env.ambient_light_color = Color(0.86, 0.93, 1.0)
	env.ambient_light_energy = Scenery.DAY_AMBIENT_MEDIUM
	env.reflected_light_source = Environment.REFLECTION_SOURCE_SKY
	env.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	env.tonemap_exposure = Scenery.COMFORT_EXPOSURE
	env.adjustment_enabled = true
	env.adjustment_brightness = Scenery.COMFORT_BRIGHTNESS
	env.adjustment_contrast = Scenery.COMFORT_CONTRAST
	env.adjustment_saturation = Scenery.COMFORT_SATURATION
	world.environment = env
	add_child(world)
	var light := DirectionalLight3D.new()
	light.rotation_degrees = Vector3(-55, 35, 0)
	light.light_energy = 1.0
	light.light_color = Color(1.0, 0.92, 0.82)
	light.shadow_enabled = true
	light.directional_shadow_max_distance = 415.0
	add_child(light)
	_cam = Camera3D.new()
	_cam.projection = Camera3D.PROJECTION_ORTHOGONAL
	_cam.size = 34.0
	add_child(_cam)
	_cam.current = true
	_cam.look_at_from_position(Vector3(0, 38, 30), Vector3(0, 0, 0), Vector3.UP)
	var ids := range(GameConstants.MAPS.size())
	if OS.get_cmdline_user_args().has("swim-only"):
		ids = [Builder.MAP_SWIM_RUN]
	if OS.get_cmdline_user_args().has("archive-only"):
		ids.assign(GameConstants.RETIRED_MAP_IDS)
	for id in ids:
		var fixture := Node3D.new()
		fixture.set_script(load("res://tests/map_test_fixture.gd"))
		add_child(fixture)
		fixture.process_mode = Node.PROCESS_MODE_DISABLED
		fixture.set("map_id", id)
		var info: Dictionary = Builder.build(id, fixture, true)
		var kind := int(info.get("kind", 0))
		var view_size := float(info.get("cam_radius", 22.0)) * (1.45 if kind == 1 else 1.25)
		if id == Builder.MAP_ISLANDS or id == Builder.MAP_CLOUD:
			view_size = maxf(view_size, 48.0)

		var height := float(info.get("cam_height", 16.0))
		var target: Vector3 = info.get("cam_target", Vector3.ZERO)
		var angle := Vector3(-0.62, 1.18, 0.72).normalized()
		if info.has("race"):
			var length := float(info["race"]["finish_z"])
			target = Vector3(0, 0, length * 0.5)
			angle = Vector3(-0.98, 0.92, 0.28).normalized()
			view_size = length * 0.73 + 16.0
		else:
			view_size *= 1.16
		_cam.size = view_size
		_cam.far = 470.0
		_cam.look_at_from_position(target + angle * maxf(2.1 * height, 2.0 * view_size), target, Vector3.UP)
		for frame in 8:
			await get_tree().process_frame
		await RenderingServer.frame_post_draw
		var image := get_viewport().get_texture().get_image()
		var path := "res://assets/maps/map_%d.png" % id
		var original := Image.load_from_file(path)
		image.resize(original.get_width(), original.get_height(), Image.INTERPOLATE_LANCZOS)
		var err := image.save_png(path)
		print("[THUMB] map=%d size=%s result=%d" % [id, image.get_size(), err])
		fixture.queue_free()
		await get_tree().process_frame
	get_tree().quit()
