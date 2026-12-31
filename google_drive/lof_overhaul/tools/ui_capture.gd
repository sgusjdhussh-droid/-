extends Node
## Dev-only screenshot harness used to verify UI layout on a real Godot renderer.
## Every screen is mounted inside an exact-size SubViewport, so
## CAPTURE_SIZE=800x600 exercises the real 800x600 layout instead of scaling the
## 1280x720 canvas. Run from the project folder, for example:
##   CAPTURE_MODE=menu CAPTURE_SIZE=1280x720 CAPTURE_OUT=/tmp/menu.png \
##   /path/to/Godot --path . res://tools/ui_capture.tscn
## This node is never part of the shipped game.

const MAIN_MENU := preload("res://scenes/main_menu.tscn")
const SETTINGS := preload("res://scenes/ui/settings_menu.tscn")
const CUSTOM := preload("res://scenes/ui/customization_menu.tscn")
const SHOP := preload("res://scenes/ui/shop_menu.tscn")
const RESULTS := preload("res://scenes/ui/results_screen.tscn")
const LOBBY := preload("res://scenes/lobby.tscn")
const TUTORIAL := preload("res://scenes/tutorial.tscn")
const ARENA := preload("res://scenes/arena.tscn")
const QUALITY := preload("res://scenes/ui/quality_setup.tscn")
const LOADING := preload("res://scenes/ui/loading_screen.tscn")

var _stage: SubViewport


func _ready() -> void:
	await get_tree().process_frame
	var mode := OS.get_environment("CAPTURE_MODE")
	var lang := OS.get_environment("CAPTURE_LANG")
	var graphics_preset := OS.get_environment("CAPTURE_PRESET")
	var size := Vector2i(1280, 720)
	var raw_size := OS.get_environment("CAPTURE_SIZE")
	if raw_size.contains("x"):
		var parts := raw_size.split("x")
		if parts.size() == 2:
			size = Vector2i(int(parts[0]), int(parts[1]))
	_stage = SubViewport.new()
	_stage.size = size
	_stage.own_world_3d = true
	_stage.render_target_update_mode = SubViewport.UPDATE_ALWAYS
	add_child(_stage)
	if lang != "":
		SettingsManager.set_setting("language", lang, false)
	if graphics_preset != "":
		SettingsManager.apply_preset(int(graphics_preset))
	await _run(mode)
	await get_tree().process_frame
	await get_tree().process_frame
	_save()
	await get_tree().process_frame
	get_tree().quit()


func _run(mode: String) -> void:
	match mode:
		"menu":
			_mount(MAIN_MENU.instantiate())
			await _wait(1.6)
		"play":
			var play_menu := MAIN_MENU.instantiate()
			_mount(play_menu)
			await _wait(1.6)
			play_menu._open_mode_select()
			await _wait(1.0)
		"quality":
			_mount(QUALITY.instantiate())
			await _wait(0.7)
		"loading":
			_mount(LOADING.instantiate())
			await _wait(1.8)
		"map_picker":
			var picker_menu := MAIN_MENU.instantiate()
			_mount(picker_menu)
			await _wait(1.6)
			picker_menu._open_mode_select()
			await _wait(0.8)
			picker_menu._solo_cycle_map()
			await _wait(1.0)
		"settings_audio", "settings_controls", "settings_gameplay":
			var p := _mount(SETTINGS.instantiate())
			await _wait(1.2)
			p.call("_jump_to_section", {"settings_audio": 1, "settings_controls": 3, "settings_gameplay": 4}[mode])
			await _wait(0.6)
		"solo":
			var menu := _mount(MAIN_MENU.instantiate())
			await _wait(1.4)
			menu.call("_open_mode_select")
			await _wait(0.3)
		"settings", "settings_sky", "settings_mid", "settings_bottom", "settings_accessibility", "settings_arabic":
			var s := _mount(SETTINGS.instantiate())
			await _wait(0.5)
			var scroll: ScrollContainer = s.get("_settings_scroll")
			if mode == "settings_sky":
				scroll.scroll_vertical = 340
			elif mode == "settings_mid":
				scroll.scroll_vertical = 620
			elif mode == "settings_bottom":
				scroll.scroll_vertical = 9999
			elif mode == "settings_accessibility":
				# Settings is page-based now: jump straight to the category.
				s.call("_jump_to_section", 5)
			await _wait(0.3)
		"custom", "custom_scrolled", "custom_colors", "custom_hats", "custom_progress":
			var c := _mount(CUSTOM.instantiate())
			await _wait(1.0)
			if mode == "custom_colors" or mode == "custom_hats" or mode == "custom_progress":
				var tab_index: int = {"custom_colors": 1, "custom_hats": 2, "custom_progress": 3}[mode]
				(c.get("_custom_show_tab") as Callable).call(tab_index)
				await _wait(0.3)
			if mode == "custom_scrolled":
				var body_scroll: ScrollContainer = c.get("_body_scroll")
				if body_scroll != null and body_scroll.vertical_scroll_mode != ScrollContainer.SCROLL_MODE_DISABLED:
					body_scroll.scroll_vertical = 9999
				var scroll: ScrollContainer = c.get("_right_scroll")
				if scroll != null:
					scroll.scroll_vertical = 9999
				await _wait(0.4)
		"shop":
			_mount(SHOP.instantiate())
			await _wait(0.8)
		"results":
			var r := _mount(RESULTS.instantiate())
			await _wait(0.2)
			r.show_results(_sample_results(), "SURVIVORS WIN!", false)
			await _wait(0.5)
		"results_board":
			var rb := _mount(RESULTS.instantiate())
			await _wait(0.2)
			rb.show_results(_sample_results(), "SURVIVORS WIN!", false)
			await _wait(0.3)
			rb.call("_show_tab", 1)
			await _wait(0.4)
		"results_achievements":
			var ra := _mount(RESULTS.instantiate())
			await _wait(0.2)
			ra.show_results(_sample_results(), "SURVIVORS WIN!", false)
			await _wait(0.3)
			ra.call("_open_rewards")
			await _wait(0.6)
		"results_team":
			var r2 := _mount(RESULTS.instantiate())
			await _wait(0.2)
			r2.show_results(_sample_results(true), "BLUE TEAM WINS!", false)
			await _wait(0.5)
		"lobby":
			_mount(LOBBY.instantiate())
			await _wait(0.8)
		"lobby_manual":
			var lm := _mount(LOBBY.instantiate())
			await _wait(0.6)
			lm.call("_on_manual_toggle")
			await _wait(0.3)
		"lobby_host":
			var l := _mount(LOBBY.instantiate())
			await _wait(0.4)
			NetworkManager.host_game(17177, "Capture Room", 8)
			await _wait(0.8)
		"howto":
			var m := _mount(MAIN_MENU.instantiate())
			await _wait(1.2)
			m.call("_open_text_panel", GameManager.t("how_to_play"), GameManager.t("how_to_text"))
			await _wait(0.3)
		"credits":
			var m2 := _mount(MAIN_MENU.instantiate())
			await _wait(1.2)
			m2.call("_open_credits")
			await _wait(0.3)
		"rewards", "rewards_xp", "rewards_daily", "rewards_weekly", "rewards_lifetime", "rewards_career":
			var rw := _mount(MAIN_MENU.instantiate())
			await _wait(1.2)
			rw.call("_open_rewards")
			await _wait(0.6)
			if mode != "rewards":
				var tab_index: int = {"rewards_xp": 0, "rewards_daily": 1, "rewards_weekly": 2, "rewards_lifetime": 3, "rewards_career": 4}[mode]
				(rw.get("_overlay") as Control).call("_show_tab", tab_index)
				await _wait(0.4)
		"tutorial", "tutorial_press_jump", "tutorial_press_punch", "tutorial_press_grab", "tutorial_press_dash":
			var tutorial := _mount(TUTORIAL.instantiate())
			await _wait(1.4)
			if mode.begins_with("tutorial_press_"):
				var control := tutorial.get("touch_controls") as Control
				var action := mode.trim_prefix("tutorial_press_")
				var center: Vector2 = control.call("_control_center", action)
				control.call("_touch_began", 77, center)
				await _wait(0.12)
		"pause", "audio_menu":
			GameManager.practice_mode = false
			var pcfg := GameManager.default_cfg()
			pcfg["bots"] = 0
			pcfg["mode"] = 0
			pcfg["map"] = 0
			pcfg["round_time"] = 90
			GameManager.solo_cfg = pcfg
			var parc := _mount(ARENA.instantiate())
			await _wait(2.5)
			var phud = parc.get("hud")
			if phud != null:
				phud.call("_toggle_pause", true)
				if mode == "audio_menu":
					await _wait(0.25)
					phud.call("_toggle_audio_menu")
			await _wait(0.6)
		"arena_ffa", "arena_hide":
			GameManager.practice_mode = false
			var cfg := GameManager.default_cfg()
			cfg["bots"] = 5
			cfg["mode"] = 0 if mode == "arena_ffa" else 2
			cfg["map"] = 0 if mode == "arena_ffa" else 6
			if OS.get_environment("CAPTURE_MAP") != "":
				cfg["map"] = int(OS.get_environment("CAPTURE_MAP"))
			cfg["round_time"] = 90
			cfg["bot_teams"] = GameManager.make_bot_teams(cfg)
			GameManager.solo_cfg = cfg
			_mount(ARENA.instantiate())
			await _wait(5.0 if mode == "arena_ffa" else 4.0)
		_:
			push_warning("Unknown CAPTURE_MODE '%s'" % mode)
			_mount(MAIN_MENU.instantiate())
			await _wait(1.0)


func _mount(node: Node) -> Node:
	_stage.add_child(node)
	return node


func _sample_results(teams := false) -> Array:
	var names := ["Player32", "Bot 1", "Bot 3", "Bot 5", "Bot 2", "Bot 4", "A Really Long Name", "Bot 6"]
	var colors := [0, 1, 2, 3, 4, 5, 6, 7]
	var out: Array = []
	for i in names.size():
		var team := i % 2
		out.append({
			"id": 1 + i, "name": names[i], "color": colors[i],
			"rank": (1 if (not teams or team == 0) else 2),
			"points": (3 if not teams else (3 if team == 0 else 0)),
			"falls": 0, "total": 12 * i, "bot": i > 0,
			"stats": {"attacks": 6, "hits": 3, "kos": i}, "team": team,
			"tag": ("BLUE" if team == 0 else "RED") if teams else "",
		})
	return out


func _wait(seconds: float) -> void:
	await get_tree().create_timer(seconds, true).timeout


func _save() -> void:
	var out := OS.get_environment("CAPTURE_OUT")
	if out == "":
		out = "user://capture.png"
	await RenderingServer.frame_post_draw
	var img := _stage.get_texture().get_image()
	if img == null:
		push_error("Capture failed: no viewport image")
		return
	var err := img.save_png(out)
	print("CAPTURE %s -> %s (%dx%d) err=%d" % [OS.get_environment("CAPTURE_MODE"), out, img.get_width(), img.get_height(), err])
