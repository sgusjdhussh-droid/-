extends Node
const TutorialScene := preload("res://scenes/tutorial.tscn")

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
	var tutorial := TutorialScene.instantiate()
	add_child(tutorial)
	await get_tree().process_frame
	tutorial._practice_lesson(tutorial.PARKOUR_OPTION)
	var p: Node = tutorial.player
	var route: Array[Vector3] = tutorial._parkour_platforms
	for i in 90:
		await get_tree().physics_frame
		if p.is_on_floor():
			break
	var landed := 0
	for target in range(1, route.size()):
		var goal := route[target]
		if target in [2, 5, 7]:
			goal.x -= 0.35
		var airborne := false
		for frame in 100:
			var pos: Vector3 = p.global_position
			var vel: Vector3 = p.velocity
			var delta := Vector2(goal.x - pos.x, goal.z - pos.z)
			steer(((delta - Vector2(vel.x, vel.z) * 0.095) * 1.65).limit_length())
			if frame == 4:
				Input.action_press("jump")
			elif frame == 6:
				Input.action_release("jump")
			await get_tree().physics_frame
			if not p.is_on_floor():
				airborne = true
			if airborne and p.is_on_floor() and absf(p.global_position.y - goal.y) < 0.16 and Vector2(p.global_position.x - goal.x, p.global_position.z - goal.z).length() < 1.15:
				landed += 1
				break
		print("[PARKOUR] target=%d landed=%d position=%s checkpoint=%d" % [target, landed, p.global_position, tutorial._parkour_checkpoint])
		if landed != target:
			break
	steer(Vector2.ZERO)
	Input.action_release("jump")
	await get_tree().physics_frame
	var finished: bool = landed == route.size() - 1 and tutorial._parkour_finished
	var hazards_ok := true
	for hazard: Area3D in tutorial._parkour_hazards:
		var origin := hazard.global_transform
		await get_tree().physics_frame
		await get_tree().physics_frame
		var moving := not origin.is_equal_approx(hazard.global_transform)
		tutorial._parkour_hit_cooldown = 0.0
		p.respawn(hazard.global_position - Vector3.UP * 0.42)
		for i in 12:
			await get_tree().physics_frame
			if tutorial._parkour_hit_cooldown > 0.0:
				break
		var hit: bool = tutorial._parkour_hit_cooldown > 0.0
		print("[HAZARD] %s moved=%s applied_knockback=%s" % [hazard.name, moving, hit])
		hazards_ok = hazards_ok and moving and hit
	get_tree().quit(0 if finished and hazards_ok and tutorial._parkour_hazards.size() == 3 else 1)
