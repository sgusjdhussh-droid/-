extends Node
const UIKit := preload("res://scripts/ui_kit.gd")
var failures := 0

func _ready() -> void:
	run.call_deferred()

func check(ok: bool, label: String) -> void:
	print("[TRANSITION] ", "PASS " if ok else "FAIL ", label)
	if not ok:
		failures += 1

func wait(seconds: float) -> void:
	await get_tree().create_timer(seconds).timeout

func run() -> void:
	process_mode = Node.PROCESS_MODE_ALWAYS
	SettingsManager.settings["reduced_motion"] = false
	var panel := Control.new()
	add_child(panel)
	panel.hide()
	UIKit.show_animated(panel, true)
	check(panel.visible and panel.modulate.a < 1.0, "fade in starts without deferring visibility")
	get_tree().paused = true
	await wait(0.22)
	check(is_equal_approx(panel.modulate.a, 1.0), "fade finishes while the game is paused")
	UIKit.show_animated(panel, false)
	check(panel.mouse_behavior_recursive == Control.MOUSE_BEHAVIOR_DISABLED, "closing overlay releases its pointer hit area immediately")
	UIKit.show_animated(panel, true)
	await wait(0.22)
	check(panel.visible and is_equal_approx(panel.modulate.a, 1.0), "reopening cancels the old hide tween")
	get_tree().paused = false
	UIKit.dismiss_overlay(panel)
	await wait(0.18)
	check(not is_instance_valid(panel), "dismissed overlay gets freed")
	var actions := [0]
	var row := UIKit.toggle_row("Test", false, func(_v: bool) -> void: actions[0] += 1)
	add_child(row)
	var toggle: CheckButton = row.get_node("Toggle")
	toggle.button_pressed = true
	check(actions[0] == 1 and toggle.has_meta(&"switch_position"), "toggle callback stays immediate while knob animates")
	await wait(0.08)
	var position := float(toggle.get_meta(&"switch_position", -1.0))
	check(position > 0.0 and position < 1.0, "knob occupies an intermediate position")
	await wait(0.15)
	check(not toggle.has_theme_icon_override("checked"), "native icon restored after animation")
	SettingsManager.settings["reduced_motion"] = true
	toggle.button_pressed = false
	check(actions[0] == 2 and not toggle.has_meta(&"switch_position"), "reduced motion skips the toggle animation")
	get_tree().quit(1 if failures else 0)
