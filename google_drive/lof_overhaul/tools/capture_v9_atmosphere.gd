extends Node
## Release evidence capture: real Tile Rush arena with V9.1 atmosphere enabled.

func _ready() -> void:
	call_deferred("_start")


func _start() -> void:
	var placeholder := Node.new()
	get_tree().root.add_child(placeholder)
	get_tree().current_scene = placeholder
	SettingsManager.apply_preset(SettingsManager.PRESET_HIGH)
	SettingsManager.set_setting("effects", true, false)
	var cfg := GameManager.default_cfg()
	cfg["map"] = 2
	cfg["bots"] = 3
	GameManager.start_solo(cfg, false)
	await get_tree().create_timer(4.0).timeout
	var arena := get_tree().current_scene
	if arena == null or arena.name != "Arena" or arena.get_node_or_null("AmbientAtmosphere") == null:
		push_error("V9 atmosphere capture could not load the arena")
		get_tree().quit(1)
		return
	await RenderingServer.frame_post_draw
	var image := get_viewport().get_texture().get_image()
	var output := OS.get_environment("V9_CAPTURE")
	if output == "":
		output = ProjectSettings.globalize_path("user://v9_tile_rush_atmosphere.png")
	var err := image.save_png(output)
	print("[V9 CAPTURE] %s result=%d size=%s" % [output, err, image.get_size()])
	get_tree().quit(0 if err == OK else 1)
