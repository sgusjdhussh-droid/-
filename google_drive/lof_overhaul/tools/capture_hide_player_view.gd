extends Node
const ArenaScene := preload("res://scenes/arena.tscn")
const Rules := preload("res://scripts/game_constants.gd")

func _ready() -> void:
	run.call_deferred()

func run() -> void:
	var target_dir := OS.get_environment("HIDE_CAPTURE_DIR")
	if target_dir.is_empty():
		target_dir = ProjectSettings.globalize_path("user://hide_player_view")
	DirAccess.make_dir_recursive_absolute(target_dir)
	SettingsManager.settings["graphics_preset"] = SettingsManager.PRESET_MEDIUM
	for id in Rules.maps_for_mode(Rules.MODE_HIDE):
		var cfg: Dictionary = GameManager.default_cfg()
		cfg["mode"] = Rules.MODE_HIDE
		cfg["map"] = id
		cfg["bots"] = 2
		GameManager.solo_cfg = cfg
		var arena := ArenaScene.instantiate()
		add_child(arena)
		await get_tree().create_timer(0.4).timeout
		arena.hud.hide() # Evidence isolates the camera view, not a UI/layout capture.
		var player: Node = arena.round_manager.local_player
		if player == null or get_viewport().get_camera_3d() != player.camera:
			push_error("Local player camera not active: %d" % id)
			get_tree().quit(1)
			return
		# Use an actual room spawn and the unmodified follow camera / collision boom.
		var rooms: Array = arena.map_info["rooms"]
		var pos: Vector3 = rooms[0]["center"]
		var neighbors: Array = arena.map_info["graph"].get(0, [])
		var facing := Vector3.FORWARD
		if not neighbors.is_empty():
			var door: Vector3 = neighbors[0]["door"]
			facing = door - pos
			facing.y = 0.0
			facing = facing.normalized()
		player.respawn(pos)
		player.face_direction(facing)
		player.cam_yaw = atan2(-facing.x, -facing.z)
		player.cam_pitch = -0.20
		await get_tree().create_timer(0.38).timeout
		await RenderingServer.frame_post_draw
		var image := get_viewport().get_texture().get_image()
		var path := target_dir.path_join("hide_%02d.jpg" % id)
		var result := image.save_jpg(path, 0.88)
		if result != OK:
			get_tree().quit(1)
			return
		print("[HIDE-CAMERA] map=%d camera=%s" % [id, player.camera.name])
		arena.queue_free()
		await get_tree().process_frame
	get_tree().quit()
