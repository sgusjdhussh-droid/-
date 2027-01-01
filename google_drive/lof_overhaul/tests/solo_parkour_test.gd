extends Node
const TutorialScene := preload("res://scenes/tutorial.tscn")
var failures := 0

func _ready() -> void:
	run.call_deferred()

func check(ok: bool, message: String) -> void:
	print("[SOLO] ", "PASS " if ok else "FAIL ", message)
	if not ok:
		failures += 1

func run() -> void:
	var tutorial = TutorialScene.instantiate()
	add_child(tutorial)
	await get_tree().process_frame
	tutorial._practice_lesson(4)
	check(tutorial.step == 4 and not tutorial._parkour_active, "replay can start at Dash")
	for level in range(3):
		var option: int = tutorial.PARKOUR_STAGE_OPTION + level
		check(tutorial._lesson_menu.item_count > option, "stage %d menu entry exists" % (level + 1))
		tutorial._lesson_menu.select(option)
		tutorial._lesson_menu.item_selected.emit(option)
		check(tutorial._parkour_checkpoint == level * 3, "stage %d starts at its own checkpoint" % (level + 1))
		tutorial.player.respawn(tutorial._parkour_platforms[(level + 1) * 3] + Vector3.UP * 0.35)
		await get_tree().create_timer(0.45).timeout
		check(tutorial._parkour_finished and tutorial._parkour_checkpoint == (level + 1) * 3, "stage %d ends independently" % (level + 1))
		var finish_time: float = tutorial._parkour_attempt_time
		check(is_equal_approx(tutorial._parkour_best_times[option], finish_time), "stage records its own best")
		await get_tree().create_timer(0.1).timeout
		check(finish_time > 0.0 and is_equal_approx(tutorial._parkour_attempt_time, finish_time), "stage result stops the timer")
		tutorial._restart_button.pressed.emit()
		check(not tutorial._parkour_finished and tutorial._parkour_checkpoint == level * 3 and tutorial._lesson_menu.selected == option, "retry keeps stage %d selected and resets progress" % (level + 1))
		check(tutorial._parkour_attempt_time == 0.0 and tutorial._parkour_falls == 0, "retry resets attempt stats")
		check(is_equal_approx(tutorial._parkour_best_times[option], finish_time), "retry keeps the stage best")
		await get_tree().create_timer(finish_time + 0.1).timeout
		tutorial.player.respawn(tutorial._parkour_platforms[(level + 1) * 3] + Vector3.UP * 0.35)
		await get_tree().create_timer(0.45).timeout
		check(tutorial._parkour_finished and not tutorial._parkour_new_record and is_equal_approx(tutorial._parkour_best_times[option], finish_time), "slower finish does not replace best")
	tutorial._practice_lesson(tutorial.PARKOUR_OPTION)
	check(tutorial._parkour_active and tutorial._parkour_platforms.size() == 10, "separate ten-platform course launches")
	for target in [3, 6, 9]:
		var platform: Vector3 = tutorial._parkour_platforms[target]
		tutorial.player.respawn(platform + Vector3.UP * 0.35)
		await get_tree().create_timer(0.4).timeout
		check(tutorial._parkour_checkpoint == target, "standing on checkpoint advances: %s" % target)
		if target < 9:
			tutorial.player.global_position.y = 2.0
			await get_tree().create_timer(0.15).timeout
			check(tutorial.player.global_position.distance_to(platform) < 1.5, "fall respawns at last checkpoint")
			check(tutorial._parkour_falls == int(target / 3.0), "fall counts once")
	check(tutorial._parkour_finished, "last checkpoint completes course")
	tutorial._practice_lesson(0)
	check(not tutorial._parkour_active and tutorial.step == 0, "can leave parkour and replay Move")
	tutorial._practice_lesson(tutorial.TILES_OPTION)
	var tile: StaticBody3D = tutorial._practice_tile
	tile._on_body_entered(tutorial.player)
	check(tile.state == tile.TileState.WARNING, "real falling tile accepts the training player")
	tutorial.player.respawn(tile.global_position + Vector3(3.0, 1.1, 0.0))
	await get_tree().create_timer(0.05).timeout
	check(tutorial._tile_complete, "escaping the warning tile completes this lesson")
	tutorial._practice_lesson(tutorial.TILES_OPTION)
	check(not tutorial._tile_complete and tutorial._practice_tile != tile, "tile drill can be reset independently")
	for kind in 3:
		tutorial._practice_lesson(tutorial.POWER_OPTION + kind)
		tutorial.player.respawn(tutorial.POWER_PICKUP)
		await get_tree().create_timer(0.22).timeout
		check(tutorial._power_stage == 1 and tutorial.player._pu_type == kind, "picked up real power effect: %d" % kind)
		if kind == 1:
			tutorial.player._jump_buffer = 0.18
		else:
			tutorial.player.global_position = tutorial.POWER_GOAL + Vector3.UP * 0.65
		await get_tree().create_timer(0.16).timeout
		check(tutorial._power_stage == 2, "power lesson completes on required action: %d" % kind)
		if kind == 2:
			check(tutorial.player._pu_type == -1 and tutorial.player._knockback.is_zero_approx(), "shield consumed and absorbed real knockback")
	tutorial._practice_lesson(tutorial.POWER_OPTION + 3)
	tutorial.player.respawn(tutorial.POWER_PICKUP)
	await get_tree().create_timer(0.22).timeout
	var fist_bot: Node = tutorial._power_target
	tutorial.player.face_direction(Vector3.BACK)
	tutorial.player._try_attack()
	check(tutorial._power_stage == 1 and tutorial.player._pu_type == 3, "missed punch does not spend Giant Fist")
	tutorial.player.respawn(fist_bot.global_position + Vector3(0, 0.1, 2.1))
	tutorial.player.apply_powerup(3, 12.0)
	tutorial.player.face_direction(Vector3.FORWARD)
	tutorial.player._push_charge = 1.0
	tutorial.player._try_attack()
	check(tutorial._power_stage == 2 and tutorial.player._pu_type == -1 and fist_bot._knockback.length() > 1.0, "valid punch consumes the fist and knocks the target back")
	tutorial._practice_lesson(tutorial.POWER_OPTION + 4)
	tutorial.player.respawn(tutorial.POWER_PICKUP)
	await get_tree().create_timer(0.9).timeout
	check(tutorial._power_stage == 2 and tutorial.player._pu_type == 0, "magnet attracts the second item without walking to it")
	get_tree().quit(1 if failures else 0)
