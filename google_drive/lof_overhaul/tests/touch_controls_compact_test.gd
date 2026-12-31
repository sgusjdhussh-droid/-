extends Node
## Regression coverage for compact touch layouts, queue draining and pause reset.

const TouchControls := preload("res://scripts/touch_controls.gd")
const MobileUX := preload("res://scripts/mobile_ux.gd")

var failures := 0
var _saved := {}


func _ready() -> void:
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	print("[TOUCH-COMPACT] %s %s" % ["PASS" if ok else "FAIL", label])
	if not ok:
		failures += 1


func run_test() -> void:
	var setting_keys := ["controls_swapped", "button_size", "joystick_size"]
	for control_name in ["joy", "jump", "punch", "grab", "dash"]:
		for suffix in ["x", "y", "s"]:
			setting_keys.append("ctl_%s_%s" % [control_name, suffix])
	for key in setting_keys:
		_saved[key] = SettingsManager.get_setting(key)
	SettingsManager.settings["controls_swapped"] = false
	SettingsManager.settings["button_size"] = 1.0
	SettingsManager.settings["joystick_size"] = 1.0

	var controls := TouchControls.new()
	get_tree().root.add_child(controls)
	await get_tree().process_frame
	controls.size = Vector2(640, 360)
	controls._layout()
	check(controls._joy_center.x < controls.size.x * 0.5 and controls._jump_center.x > controls.size.x * 0.5,
		"default layout keeps the joystick left and actions right")
	controls._release_all()
	controls._touch_began(0, controls._joy_center + Vector2(0.0, -controls._joy_radius * 0.6))
	check(controls.get_move_vector().y < -0.9, "pushing joystick up produces original forward axis")

	# Camera and movement are independent; swiping into the stick cannot steal it.
	controls._release_all()
	var free_point := Vector2(controls.size.x * 0.56, controls.size.y * 0.42)
	var home: Vector2 = controls._joy_center
	controls._touch_began(30, free_point)
	controls._touch_moved(30, home, home - free_point)
	check(controls._joy_touch == -1 and controls._cam_touch == 30 and controls.get_move_vector().is_zero_approx(),
		"outside touch stays camera-only even when dragged onto the stick")
	controls._touch_began(31, home)
	controls._touch_moved(31, home + Vector2(200, -100), Vector2(200, -100))
	check(controls._joy_touch == 31 and controls._joy_center == home and controls.get_move_vector().length() > 0.9,
		"inside touch owns a fixed-center stick with bounded travel")
	controls._touch_began(32, controls._jump_center)
	check(controls._jump_touch == 32 and controls._joy_touch == 31, "jump and stick have independent owners")
	controls._touch_ended(32)
	controls._touch_ended(31)
	check(controls.get_move_vector().is_zero_approx(), "stick returns to neutral on release")
	controls._touch_ended(30)

	controls._release_all()
	controls._touch_began(1, controls._punch_center)
	check(controls._punch_touch == 1 and controls._jump_touch == -1,
		"640x360 Punch centre maps to Punch")

	controls._release_all()
	controls._touch_began(2, controls._dash_center)
	check(controls._dash_touch == 2 and controls._punch_touch == -1,
		"640x360 Dash centre maps to Dash")

	# Punch and Grab can be held by different fingers without sharing/resetting
	# charge state. Releasing or consuming one leaves the other untouched.
	controls._release_all()
	controls._touch_began(40, controls._punch_center)
	controls._process(0.30)
	controls._touch_began(41, controls._grab_center)
	controls._process(0.20)
	check(controls._punch_touch == 40 and controls._grab_touch == 41,
		"Punch and Grab keep separate finger owners")
	check(controls._punch_charge_t > controls._grab_charge_t + 0.20,
		"Punch and Grab charge on independent timelines")
	controls._touch_ended(40)
	var grab_charge_before: float = controls._grab_charge_t
	var punch_charge: float = controls.consume_punch_charge()
	check(punch_charge > 0.45 and is_equal_approx(controls._grab_charge_t, grab_charge_before),
		"consuming Punch charge cannot drain or change Grab")
	check(controls._grab_down and controls._grab_touch == 41,
		"releasing Punch does not release Grab like an adjacent piano key")
	controls._touch_ended(41)
	check(controls.consume_grab_charge() > 0.15, "Grab releases its own charge value")

	var dash_diameter: float = controls._btn_radius * controls.BTN_DASH_MULT * 2.0
	check(dash_diameter + 0.01 >= MobileUX.min_touch_size(true, controls.get_viewport()),
		"smallest action keeps the recommended touch diameter")

	controls._release_all()
	controls._punch_queued = true
	controls._grab_queued = true
	check(controls.consume_push(), "combined attack queue reports an action")
	check(not controls._punch_queued and not controls._grab_queued,
		"combined attack cleanup drains both queues")

	controls._jump_pressed_visual = true
	controls._punch_pressed_visual = true
	controls._grab_pressed_visual = true
	controls._dash_pressed_visual = true
	controls._charge_release = 0.8
	controls._punch_charge_release = 0.7
	controls._grab_charge_release = 0.6
	controls._release_all()
	check(not controls._jump_pressed_visual and not controls._punch_pressed_visual
		and not controls._grab_pressed_visual and not controls._dash_pressed_visual,
		"pause/role reset clears every pressed visual")
	check(is_zero_approx(controls._charge_release) and is_zero_approx(controls._punch_charge_release)
		and is_zero_approx(controls._grab_charge_release), "pause/role reset clears every released charge")

	controls._touch_began(10, controls._punch_center)
	controls._touch_began(11, controls._punch_center)
	check(controls._punch_touch == 10, "second finger cannot steal an owned action")
	controls._touch_ended(10)
	check(controls._punch_touch == -1 and not controls._punch_down,
		"owning finger releases the action cleanly")

	# Every complete hit circle has a visible gap from every other action.
	var actions := ["jump", "punch", "grab", "dash"]
	for i in actions.size():
		for j in range(i + 1, actions.size()):
			var a: String = actions[i]
			var b: String = actions[j]
			var distance: float = controls._control_center(a).distance_to(controls._control_center(b))
			var required: float = controls._control_radius(a) + controls._control_radius(b)
			check(distance > required + 0.5, "%s and %s circular hit regions are disjoint" % [a, b])

	# A swipe remains owned by its source and never activates or visually presses
	# the button it crosses. Gameplay also never turns a long press into editing.
	controls._release_all()
	var jump_before: Vector2 = controls._jump_center
	controls._touch_began(20, jump_before)
	controls._touch_moved(20, controls._punch_center, controls._punch_center - jump_before)
	check(controls._jump_touch == 20 and controls._punch_touch == -1,
		"dragging across a neighbour cannot transfer touch ownership")
	check(controls._jump_pressed_visual and not controls._punch_pressed_visual
		and not controls._grab_pressed_visual and not controls._dash_pressed_visual,
		"press feedback belongs only to the owning circular button")
	check(controls._reposition_gestures.is_empty() and controls._jump_center.is_equal_approx(jump_before),
		"gameplay hold/drag cannot accidentally reposition a control")
	controls._touch_ended(20)

	# A point outside both circles is camera space, not a hidden connecting key.
	controls._release_all()
	var gap_point := (controls._jump_center + controls._punch_center) * 0.5
	check(controls._nearest_action_at(gap_point) == &"", "space between buttons triggers no action")
	controls._touch_began(21, gap_point)
	check(controls._jump_touch == -1 and controls._punch_touch == -1,
		"gap touch never presses neighbouring actions")
	controls._touch_ended(21)

	# The explicit editor moves only the selected control and clamps it outside a
	# neighbour instead of pushing that neighbour like connected piano keys.
	controls._release_all()
	var punch_before: Vector2 = controls._punch_center
	controls._store_control_center("jump", punch_before)
	check(controls._punch_center.is_equal_approx(punch_before),
		"editing Jump never moves Punch")
	check(controls._jump_center.distance_to(controls._punch_center)
		>= controls._jump_r + controls._punch_r + 0.5,
		"editor refuses overlapping Jump/Punch targets")

	# Denied feedback is also per-control.
	controls._last_action_pressed = "grab"
	controls.flash_denied("attack")
	check(float(controls._denied_flash["grab"]) > 0.0
		and is_zero_approx(float(controls._denied_flash["punch"])),
		"denied attack flashes only the last touched action")

	# Smoothstep stick response offers a slower precision band before full run.
	var half_stick := controls._stick_vector_from_offset(Vector2(controls._joy_radius * 0.25, 0.0), controls._joy_radius * controls.JOY_TRAVEL)
	check(half_stick.x > 0.0 and half_stick.x < 0.5,
		"joystick has a smooth precision-walk response near centre")

	# Restore clean defaults before exercising the handedness transform.
	for key in _saved:
		SettingsManager.settings[key] = _saved[key]
	SettingsManager.settings["controls_swapped"] = false
	controls._layout()
	SettingsManager.settings["controls_swapped"] = true
	controls._layout()
	check(controls._joy_center.x > controls.size.x * 0.5 and controls._jump_center.x < controls.size.x * 0.5,
		"left-handed layout swaps joystick and actions")
	controls._release_all()
	controls._touch_began(12, controls._jump_center)
	check(controls._jump_touch == 12, "swapped compact Jump centre remains correct")

	for key in _saved:
		SettingsManager.settings[key] = _saved[key]
	SettingsManager.save_settings()
	controls.queue_free()
	print("[TOUCH-COMPACT] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)
