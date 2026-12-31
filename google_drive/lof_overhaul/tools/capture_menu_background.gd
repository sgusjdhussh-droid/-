extends Node
## Records the main-menu background: a seamless 360-degree orbit over a LIVE bot
## match — real gameplay footage (Option B), never stock or fake video.
##
## Run from the project folder (windowed rendering required for the 3D match):
##   xvfb-run -a -s "-screen 0 1280x720x24" godot --path . --resolution 1280x720 \
##     --fixed-fps 30 --write-movie /abs/path/assets/ui/menu/menu_bg.ogv \
##     res://tools/capture_menu_background.tscn
##
## The script quits when the orbit completes so the movie writer finalises the
## file. All HUD canvas layers are hidden; only the 3D world is recorded.

const ARENA := preload("res://scenes/arena.tscn")

const WARMUP_SECONDS := 4.0     # match countdown + a moment of real fighting
const ORBIT_SECONDS := 60.0     # one slow full lap every 60 s -> seamless loop
const ORBIT_RADIUS := 26.0
const ORBIT_HEIGHT := 10.0
const ORBIT_TARGET := Vector3(0.0, 2.0, 0.0)
const ORBIT_FOV := 65.0


func _ready() -> void:
	# Silent recording: no audio work while capturing, smaller output file.
	AudioServer.set_bus_mute(0, true)
	# Stable footage: never let runtime resolution scaling shift mid-orbit.
	SettingsManager.set_setting("adaptive_quality", false, false)
	GameManager.practice_mode = false
	var cfg := GameManager.default_cfg()
	cfg["bots"] = 5
	cfg["mode"] = 0
	cfg["map"] = 0
	cfg["round_time"] = 600
	cfg["bot_teams"] = GameManager.make_bot_teams(cfg)
	GameManager.solo_cfg = cfg
	var arena := ARENA.instantiate()
	add_child(arena)

	# The orbit camera exists from frame 0 so the local player camera can never
	# appear in the recording (not even for a moment).
	var cam := Camera3D.new()
	cam.fov = ORBIT_FOV
	add_child(cam)
	cam.current = true
	# Round countdown/GO starts ~WARMUP_SECONDS in; the loop simply keeps
	# orbiting through it, so the whole file is one continuous lap.
	get_tree().create_timer(WARMUP_SECONDS)

	var steps := int(ORBIT_SECONDS * 30.0)
	for i in steps:
		var ang := TAU * float(i) / float(steps)
		cam.position = ORBIT_TARGET + Vector3(cos(ang) * ORBIT_RADIUS, ORBIT_HEIGHT, sin(ang) * ORBIT_RADIUS)
		cam.look_at(ORBIT_TARGET)
		# Re-assert every frame: round events like GO try to claim the camera.
		cam.current = true
		# Hide HUD/announce layers every frame so late-created toasts (GO,
		# tips) never leak into the footage.
		_hide_canvas_layers()
		if i % 60 == 0:
			print("[BG-REC] orbit step %d/%d" % [i, steps])
		await get_tree().process_frame
	print("[BG-REC] orbit complete, finalising movie")
	get_tree().quit()


func _hide_canvas_layers() -> void:
	for n in get_tree().root.find_children("*", "CanvasLayer", true, false):
		if n is CanvasLayer:
			n.visible = false
