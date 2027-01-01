extends Node

const Director := preload("res://scripts/match_director.gd")
const C := preload("res://scripts/game_constants.gd")
const MobileUX := preload("res://scripts/mobile_ux.gd")

var failures := 0


func check(ok: bool, label: String) -> void:
	if ok:
		print("PASS: ", label)
	else:
		failures += 1
		print("FAIL: ", label)


func _ready() -> void:
	check(Director.adaptive_difficulty(0, 0, 0, 1) == 0, "new player gets learnable bots")
	check(Director.adaptive_difficulty(10, 0, 0, 2) == 0, "struggling player gets assistance")
	check(Director.adaptive_difficulty(20, 11, 1200, 15) == 2, "proven player gets hard bots")
	check(Director.adaptive_difficulty(6, 2, 300, 5) == 1, "normal progression stays medium")

	var modes: Array = []
	for mode in C.MODE_COUNT:
		modes.append(mode)
	var maps := C.active_map_ids()
	for seed in range(1, 101):
		var cfg := Director.build_quick_match(seed, modes, maps, 8, 2, 320, 5)
		var mode := int(cfg.get("mode", -1))
		var map_id := int(cfg.get("map", -1))
		var total := int(cfg.get("bots", 0)) + 1
		var recommended := C.recommended_players_for_map(map_id)
		check(mode >= 0 and mode < C.MODE_COUNT, "seed %d uses a selectable mode" % seed)
		check(C.maps_for_mode(mode).has(map_id), "seed %d map matches mode" % seed)
		check(total >= recommended.x and total <= recommended.y, "seed %d population is valid" % seed)
		check(float(cfg.get("round_time", 0.0)) >= C.MIN_ROUND_TIME and float(cfg.get("round_time", 0.0)) <= C.MAX_ROUND_TIME, "seed %d duration is valid" % seed)
		check(bool(cfg.get("director_generated", false)) and int(cfg.get("director_seed", 0)) == seed, "seed %d is director tagged" % seed)

	var first := Director.build_quick_match(44, [C.MODE_FFA], C.maps_for_mode(C.MODE_FFA), 0, 0, 0, 1)
	check(int(first.get("mode", -1)) == C.MODE_FFA, "first matches teach universal FFA rules")
	check(int(first.get("bots", -1)) == 3, "first match uses a readable four-player field")

	var hide_maps := C.maps_for_mode(C.MODE_HIDE)
	var filtered := Director.build_quick_match(9, [C.MODE_FFA, C.MODE_HIDE], hide_maps, 4, 1, 0, 2)
	check(int(filtered.get("mode", -1)) == C.MODE_HIDE, "director filters unlocked modes without compatible unlocked maps")
	var none := Director.build_quick_match(9, [C.MODE_FFA], hide_maps, 4, 1, 0, 2)
	check(none.is_empty(), "director never bypasses unlocks when no valid pair exists")

	var saved: Dictionary = SettingsManager.settings.duplicate(true)
	var access_keys := ["reduced_motion", "high_contrast_ui", "team_markers", "adaptive_quality"]
	for key in access_keys:
		check(SettingsManager.defaults.has(key) and SettingsManager.defaults[key] is bool, "%s has a migration-safe default" % key)
		SettingsManager.set_setting(key, true, false)
	SettingsManager.save_settings()
	check(FileAccess.file_exists(SettingsManager.SAVE_PATH), "accessibility settings file saves successfully")
	for key in access_keys:
		check(bool(SettingsManager.get_setting(key)), "%s persists to disk" % key)
	check(MobileUX.should_reduce_motion(), "explicit reduced motion reaches shared animation gates")
	check(MobileUX.high_contrast_enabled(), "explicit high contrast reaches shared UI rendering")
	SettingsManager.settings = saved
	SettingsManager.apply_all()
	SettingsManager.save_settings()

	print("AUTONOMOUS_INNOVATIONS_TEST: %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)
