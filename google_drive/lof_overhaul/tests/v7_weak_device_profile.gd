extends Node
## Reproducible short renderer profile for the shared photorealistic map materials.
## Run with a real display/Xvfb (not --headless), for example:
##   godot --path . res://tests/v7_weak_device_profile.tscn -- potato 14

const WARMUP_SECONDS := 3.0
const SAMPLE_SECONDS := 12.0

var _sampling := false
var _frame_ms: Array[float] = []
var _draw_calls: Array[float] = []
var _objects: Array[float] = []
var _primitives: Array[float] = []


func _ready() -> void:
	process_mode = Node.PROCESS_MODE_ALWAYS
	# Keep the profiler alive while GameManager changes the current scene.
	reparent.call_deferred(get_tree().root)
	await get_tree().process_frame
	await get_tree().process_frame
	var placeholder := Node.new()
	placeholder.name = "V7ProfilePlaceholder"
	get_tree().root.add_child(placeholder)
	get_tree().current_scene = placeholder
	call_deferred("_run")


func _process(delta: float) -> void:
	if not _sampling:
		return
	_frame_ms.append(delta * 1000.0)
	_draw_calls.append(float(Performance.get_monitor(Performance.RENDER_TOTAL_DRAW_CALLS_IN_FRAME)))
	_objects.append(float(Performance.get_monitor(Performance.RENDER_TOTAL_OBJECTS_IN_FRAME)))
	_primitives.append(float(Performance.get_monitor(Performance.RENDER_TOTAL_PRIMITIVES_IN_FRAME)))


func _average(values: Array[float]) -> float:
	if values.is_empty():
		return 0.0
	var total := 0.0
	for value in values:
		total += value
	return total / float(values.size())


func _percentile(values: Array[float], fraction: float) -> float:
	if values.is_empty():
		return 0.0
	var ordered := values.duplicate()
	ordered.sort()
	var index := clampi(int(ceil(fraction * float(ordered.size()))) - 1, 0, ordered.size() - 1)
	return ordered[index]


func _run() -> void:
	var args := OS.get_cmdline_user_args()
	var tier := str(args[0]).to_lower() if args.size() > 0 else "potato"
	var map_id := int(args[1]) if args.size() > 1 else 14
	var preset := SettingsManager.PRESET_POTATO if tier == "potato" else SettingsManager.PRESET_HIGH
	SettingsManager.apply_preset(preset)
	Engine.max_fps = 0
	DisplayServer.window_set_vsync_mode(DisplayServer.VSYNC_DISABLED)

	var cfg: Dictionary = GameManager.default_cfg()
	cfg["map"] = clampi(map_id, 0, 22)
	cfg["bots"] = 3
	GameManager.start_solo(cfg, true)
	await get_tree().create_timer(5.5).timeout
	var arena := get_tree().current_scene
	if arena == null or arena.name != "Arena":
		push_error("[V7PROFILE] Arena did not load")
		get_tree().quit(1)
		return

	await get_tree().create_timer(WARMUP_SECONDS).timeout
	_sampling = true
	await get_tree().create_timer(SAMPLE_SECONDS).timeout
	_sampling = false

	var avg_ms := _average(_frame_ms)
	var p95_ms := _percentile(_frame_ms, 0.95)
	var p99_ms := _percentile(_frame_ms, 0.99)
	var result := {
		"tier": tier,
		"map": map_id,
		"sample_seconds": SAMPLE_SECONDS,
		"frames": _frame_ms.size(),
		"average_fps": 1000.0 / avg_ms if avg_ms > 0.0 else 0.0,
		"average_frame_ms": avg_ms,
		"p95_frame_ms": p95_ms,
		"p99_frame_ms": p99_ms,
		"one_percent_low_fps": 1000.0 / p99_ms if p99_ms > 0.0 else 0.0,
		"average_draw_calls": _average(_draw_calls),
		"average_objects": _average(_objects),
		"average_primitives": _average(_primitives),
		"static_memory_bytes": int(Performance.get_monitor(Performance.MEMORY_STATIC)),
		"video_memory_bytes": int(Performance.get_monitor(Performance.RENDER_VIDEO_MEM_USED)),
		"texture_memory_bytes": int(Performance.get_monitor(Performance.RENDER_TEXTURE_MEM_USED)),
		"buffer_memory_bytes": int(Performance.get_monitor(Performance.RENDER_BUFFER_MEM_USED)),
		"viewport_3d_scale": get_tree().root.scaling_3d_scale,
	}
	print("[V7PROFILE] JSON " + JSON.stringify(result))
	get_tree().quit(0)
