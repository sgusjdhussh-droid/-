extends Node
const ArenaScene := preload("res://scenes/arena.tscn")
const Rules := preload("res://scripts/game_constants.gd")

var actual_jumps := 0

func _ready() -> void:
	run.call_deferred()

func steer(v: Vector2) -> void:
	for action in ["move_left", "move_right", "move_forward", "move_back"]:
		Input.action_release(action)
	if absf(v.x) > 0.02:
		Input.action_press("move_right" if v.x > 0 else "move_left", absf(v.x))
	if absf(v.y) > 0.02:
		Input.action_press("move_back" if v.y > 0 else "move_forward", absf(v.y))

func run() -> void:
	var cfg := GameManager.default_cfg()
	cfg.merge({"mode": Rules.MODE_RACE, "map": 23, "bots": 0, "round_time": 120.0}, true)
	GameManager.solo_cfg = cfg
	var arena := ArenaScene.instantiate()
	add_child(arena)
	var rm: Node = arena.round_manager
	for i in 360:
		if rm.local_player != null and int(rm.state) == 2:
			break
		await get_tree().physics_frame
	var p: Node = rm.local_player
	if p == null or int(rm.state) != 2:
		get_tree().quit(1)
		return
	p.jump_performed.connect(func():
		if p.global_position.z > 76.0:
			actual_jumps += 1
	)
	var start: Vector3 = p.global_position
	var jumped := 0
	var pause_frames := 0
	var water := false
	var reset := false
	var prev_z := start.z
	var takeoffs := [77.5, 86.05, 93.55, 101.05, 108.55, 116.05, 123.55, 131.05]
	for frame in 5500:
		if not rm.race_finished.is_empty():
			break
		var pos: Vector3 = p.global_position
		reset = reset or pos.z < prev_z - 6.0
		prev_z = pos.z
		var lane := -6.0 if pos.z < 48.0 else -2.0
		var jump := false
		if int(p.in_water) > 0:
			water = true
			jump = pos.z > 65.0
		if pos.z >= 70.0 and jumped < takeoffs.size() and pos.z >= float(takeoffs[jumped]) and p.is_on_floor():
			jump = true
			jumped += 1
		if pos.z > 70.0:
			lane = (1.72 if jumped % 2 == 1 else -1.72) if jumped < 8 else 5.8
		var dx := lane - pos.x
		p.cam_yaw = 0.0
		# Wait on solid ground for the hammer on the next platform to swing clear.
		if jumped == 5 and pos.z > 114.0 and pause_frames < 50:
			pause_frames += 1
			steer(Vector2.ZERO)
			await get_tree().physics_frame
			continue
		steer(Vector2(clampf(dx * 1.2, -1.0, 1.0), 0.38 if absf(dx) > 3.7 and pos.z < 12.0 else 1.0).limit_length())
		if jump:
			Input.action_press("jump")
		else:
			Input.action_release("jump")
		await get_tree().physics_frame
	steer(Vector2.ZERO)
	Input.action_release("jump")
	var checkpoint: int = rm.race_cp.get(1, -1)
	var ok: bool = water and jumped == takeoffs.size() and actual_jumps == jumped and checkpoint == 2 and not reset and not rm.race_finished.is_empty()
	print("[RACE-RUSH] start=%s last=%s jumps=%d checkpoint=%d water=%s reset=%s finish=%s" % [start, p.global_position, actual_jumps, checkpoint, water, reset, rm.race_finished])
	get_tree().quit(0 if ok else 1)
