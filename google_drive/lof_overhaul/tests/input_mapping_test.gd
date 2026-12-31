extends Node
## Verifies that gameplay controls are reachable from keyboard, touch and a standard gamepad.

const PlayerController := preload("res://scripts/player_controller.gd")

var failures := 0


func _ready() -> void:
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	print("[INPUT-MAP] %s %s" % ["PASS" if ok else "FAIL", label])
	if not ok:
		failures += 1


func has_key(action: String) -> bool:
	for event in InputMap.action_get_events(action):
		if event is InputEventKey:
			return true
	return false


func has_button(action: String, button: int) -> bool:
	for event in InputMap.action_get_events(action):
		if event is InputEventJoypadButton and event.button_index == button:
			return true
	return false


func has_axis(action: String, axis: int, sign_value: float) -> bool:
	for event in InputMap.action_get_events(action):
		if event is InputEventJoypadMotion and event.axis == axis and signf(event.axis_value) == signf(sign_value):
			return true
	return false


func run_test() -> void:
	for action in ["move_left", "move_right", "move_forward", "move_back", "jump", "push", "dash", "arm_mode", "pause"]:
		check(InputMap.has_action(action) and has_key(action), "%s keeps a keyboard binding" % action)
	check(has_button("jump", 0), "gamepad A/Cross jumps")
	check(has_button("push", 2) and has_button("push", 10), "gamepad X/Square and RB/R1 attack")
	check(has_button("dash", 1), "gamepad B/Circle dashes")
	check(has_button("arm_mode", 3), "gamepad Y/Triangle switches arm mode")
	check(has_button("pause", 6), "gamepad Start/Options pauses")
	check(has_axis("move_left", 0, -1.0) and has_axis("move_right", 0, 1.0), "left stick X moves")
	check(has_axis("move_forward", 1, -1.0) and has_axis("move_back", 1, 1.0), "left stick Y moves")
	check(has_axis("cam_left", 2, -1.0) and has_axis("cam_right", 2, 1.0), "right stick X controls camera")
	check(has_axis("cam_up", 3, -1.0) and has_axis("cam_down", 3, 1.0), "right stick Y controls camera")
	var touch_up := PlayerController.touch_vector_to_move_input(Vector2(0.0, -1.0))
	var touch_down := PlayerController.touch_vector_to_move_input(Vector2(0.0, 1.0))
	check(touch_up.y < 0.0 and touch_down.y > 0.0, "touch joystick keeps original Y direction (up is forward)")
	check(not bool(SettingsManager.defaults["controls_swapped"]), "default touch layout keeps joystick on the left")
	print("[INPUT-MAP] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)
