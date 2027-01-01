extends Node

const ArenaScene := preload("res://scenes/arena.tscn")
const Rules := preload("res://scripts/game_constants.gd")

func _ready() -> void:
	run.call_deferred()

func steer(x: float, z: float) -> void:
	for action in ["move_left", "move_right", "move_forward", "move_back"]:
		Input.action_release(action)
	if absf(x) > 0.03:
		Input.action_press("move_right" if x > 0.0 else "move_left", absf(x))
	if absf(z) > 0.03:
		Input.action_press("move_back" if z > 0.0 else "move_forward", absf(z))

func run() -> void:
	var cfg := GameManager.default_cfg()
	cfg.merge({"mode": Rules.MODE_RACE, "map": 25, "bots": 0, "round_time": 120.0}, true)
	GameManager.solo_cfg = cfg
	var platform_run := OS.get_cmdline_user_args().has("platforms")
	var edges: Array[float] = [10.4]
	var arena := ArenaScene.instantiate()
	add_child(arena)
	if platform_run:
		for node in arena.get_children():
			if str(node.name).begins_with("Swim_Route_Platform_") or (str(node.name).begins_with("Swim_Step_") and node.position.x > 0.0):
				var shape := node.get_child(0) as CollisionShape3D
				var box := shape.shape as BoxShape3D
				edges.append(node.position.z + box.size.z * 0.5 - 0.38)
		edges.sort()
	var rm: Node = arena.round_manager
	for i in 120:
		if rm.local_player != null:
			break
		await get_tree().physics_frame
	var p: Node = rm.local_player
	if p == null:
		get_tree().quit(1)
		return
	for i in 240:
		if int(rm.state) == 2:
			break
		await get_tree().physics_frame
	var start: Vector3 = p.global_position
	var edge_index := 0
	var jumps := 0
	var zones := {}
	var max_z := start.z
	var reset := false
	var last_z := start.z
	for i in 4800:
		if not rm.race_finished.is_empty():
			break
		var pos: Vector3 = p.global_position
		# Avoid existing obstacles; the central swim channel remains open.
		var lane := 4.9 if pos.z < 70.0 or pos.z > 119.0 else 0.0
		if platform_run:
			lane = 9.7
			Input.action_release("jump")
			if p.is_on_floor() and edge_index < edges.size() and pos.z >= edges[edge_index]:
				Input.action_press("jump")
				jumps += 1
				edge_index += 1
		var dx := lane - pos.x
		p.cam_yaw = 0.0
		steer(clampf(dx * 0.65, -1.0, 1.0), 0.18 if absf(dx) > 4.0 else 1.0)
		if int(p.in_water) > 0:
			zones[clampi(int((pos.z - 11.0) / 40.0), 0, 3)] = true
		reset = reset or pos.z < last_z - 8.0
		last_z = pos.z
		max_z = maxf(pos.z, max_z)
		await get_tree().physics_frame
	steer(0.0, 0.0)
	Input.action_release("jump")
	var ok: bool = start.z < 11.0 and zones.size() == 4 and not reset and not rm.race_finished.is_empty()
	if platform_run:
		ok = zones.is_empty() and jumps >= 20 and not reset and not rm.race_finished.is_empty()
	print("[SWIM-TRAVERSAL] start=%s final=%s max_z=%.2f zones=%s reset=%s jumps=%d finish=%s" % [start, p.global_position, max_z, zones.keys(), reset, jumps, rm.race_finished])
	get_tree().quit(0 if ok else 1)
