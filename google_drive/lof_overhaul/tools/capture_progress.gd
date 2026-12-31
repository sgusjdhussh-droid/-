extends Node
const Tutorial := preload("res://scenes/tutorial.tscn")
const Arena := preload("res://scenes/arena.tscn")
const Rules := preload("res://scripts/game_constants.gd")
var folder := OS.get_environment("PROGRESS_CAPTURE_DIR")

func _ready() -> void:
	run.call_deferred()

func capture(label: String, delay := 0.45) -> void:
	await get_tree().create_timer(delay).timeout
	await RenderingServer.frame_post_draw
	var result := get_viewport().get_texture().get_image().save_jpg(folder.path_join(label + ".jpg"), 0.92)
	print("[CAPTURE] ", label, " ", result)

func run() -> void:
	if folder.is_empty():
		folder = ProjectSettings.globalize_path("user://progress_captures")
	DirAccess.make_dir_recursive_absolute(folder)
	if OS.get_cmdline_user_args().has("counters-only"):
		await capture_counters()
		get_tree().quit()
		return
	if OS.get_cmdline_user_args().has("hazards-only"):
		var practice := Tutorial.instantiate()
		add_child(practice)
		await get_tree().process_frame
		practice._practice_lesson(practice.PARKOUR_OPTION)
		var camera := Camera3D.new()
		add_child(camera)
		camera.make_current()
		for i in 3:
			practice._parkour_checkpoint = i * 3
			practice._show_parkour_status()
			var point: Vector3 = practice._parkour_platforms[[1, 4, 9][i]]
			camera.look_at_from_position(point + Vector3(5, 5.9, 6.3), point, Vector3.UP)
			await capture(["stage-1-hurdle", "stage-2-slalom", "stage-3-beam"][i])
		get_tree().quit()
		return
	if OS.get_cmdline_user_args().has("parkour-stage-select"):
		SettingsManager.set_setting("language", "ar", false)
		var practice := Tutorial.instantiate()
		add_child(practice)
		await get_tree().process_frame
		var option: int = practice.PARKOUR_STAGE_OPTION + 1
		practice._lesson_menu.select(option)
		practice._lesson_menu.item_selected.emit(option)
		if OS.get_cmdline_user_args().has("parkour-result"):
			await get_tree().create_timer(0.8).timeout
			practice.player.respawn(practice._parkour_platforms[6] + Vector3.UP * 0.35)
			await capture("parkour-result", 0.8)
		else:
			await capture("parkour-stage-select")
		get_tree().quit()
		return
	if OS.get_cmdline_user_args().has("manual-map-catalog"):
		SettingsManager.set_setting("language", "ar", false)
		var catalog := preload("res://scenes/main_menu.tscn").instantiate()
		add_child(catalog)
		await get_tree().process_frame
		catalog._open_mode_select()
		await capture("choose-map-and-parkour", 0.8)
		for mode in Rules.MANUAL_MODES:
			if mode in [Rules.MODE_HIDE, Rules.MODE_TRAMPOLINE, Rules.MODE_RACE]:
				catalog._solo_cycle_map()
				await capture("mode-%d" % mode)
				catalog._map_picker._close()
				await get_tree().create_timer(0.3).timeout
			catalog._solo_cycle_mode()
		get_tree().quit()
		return
	var menu := preload("res://scenes/main_menu.tscn").instantiate()
	add_child(menu)
	await capture("01-original-logo", 1.5)
	menu.queue_free()
	await get_tree().process_frame
	var settings := preload("res://scenes/ui/settings_menu.tscn").instantiate()
	SettingsManager.set_setting("language", "ar", false)
	add_child(settings)
	await capture("02-arabic-settings")
	settings.queue_free()
	await get_tree().process_frame
	SettingsManager.set_setting("language", "en", false)
	var tutorial := Tutorial.instantiate()
	add_child(tutorial)
	await capture("03-training-controls")
	tutorial._practice_lesson(7)
	await capture("04-falling-tile")
	for i in range(5):
		tutorial._practice_lesson(tutorial.POWER_OPTION + i)
		await capture("05-power-%d" % i)
	tutorial._practice_lesson(tutorial.PARKOUR_OPTION)
	await capture("06-parkour-start")
	tutorial.player.respawn(tutorial._parkour_platforms[8] + Vector3.UP * 0.35)
	await capture("07-parkour-finish")
	tutorial.queue_free()
	await get_tree().process_frame
	for id in [25, 23]:
		var cfg := GameManager.default_cfg()
		cfg.merge({"mode": Rules.MODE_RACE, "map": id, "bots": 0, "round_time": 120.0}, true)
		GameManager.solo_cfg = cfg
		var arena := Arena.instantiate()
		add_child(arena)
		await get_tree().create_timer(3.4).timeout
		var p: Node = arena.round_manager.local_player
		if p != null:
			p.respawn(Vector3(9.5, 0.7, 19.0) if id == 25 else Vector3(2, 0.6, 75.0))
			p.face_direction(Vector3.BACK)
			p.cam_pitch = -0.28
			await capture("08-swim-run" if id == 25 else "09-race-rush")
		arena.queue_free()
		await get_tree().process_frame
	get_tree().quit()

func capture_counters() -> void:
	SettingsManager.set_setting("language", "en", false)
	var tutorial := Tutorial.instantiate()
	add_child(tutorial)
	await get_tree().process_frame
	tutorial._practice_lesson(tutorial.PARKOUR_OPTION)
	tutorial.player.respawn(tutorial._parkour_platforms[8] + Vector3.UP * 0.35)
	await capture("07-parkour-finish")
	tutorial.queue_free()
	await get_tree().process_frame
	var cfg := GameManager.default_cfg()
	cfg.merge({"mode": Rules.MODE_RACE, "map": 23, "bots": 0, "round_time": 120.0}, true)
	GameManager.solo_cfg = cfg
	var arena := Arena.instantiate()
	add_child(arena)
	await get_tree().create_timer(3.4).timeout
	var p: Node = arena.round_manager.local_player
	if p != null:
		p.respawn(Vector3(2, 0.6, 75.0))
		p.face_direction(Vector3.BACK)
		p.cam_pitch = -0.28
		await capture("09-race-rush")
