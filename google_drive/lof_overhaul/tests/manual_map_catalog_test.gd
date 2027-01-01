extends Node
const Rules := preload("res://scripts/game_constants.gd")
var failed := false

func _ready() -> void:
	run.call_deferred()

func run() -> void:
	SaveManager.unlocked_maps.assign(["map_cloud"])
	SaveManager.unlocked_modes.assign(["ffa"])
	var menu := preload("res://scenes/main_menu.tscn").instantiate()
	add_child(menu)
	await get_tree().process_frame
	menu._open_mode_select()
	var union := {}
	for mode in Rules.MANUAL_MODES:
		await get_tree().process_frame
		menu._solo_cycle_map()
		var picker: Control = menu._map_picker
		var ids: Array = picker._maps
		var expected := Rules.maps_for_mode(mode)
		var valid: bool = int(menu._solo["mode"]) == mode and ids == expected and not ids.is_empty()
		if valid:
			picker._pick(ids[-1])
			valid = int(menu._solo["map"]) == int(ids[-1])
		else:
			picker._close()
		print("[CATALOG] mode=%d count=%d final_card_selects=%s" % [mode, ids.size(), valid])
		failed = failed or not valid
		for id in ids:
			union[id] = true
		menu._solo_cycle_mode()
	print("[CATALOG] visible=%d expected=%d" % [union.size(), Rules.MAPS.size()])
	get_tree().quit(1 if failed or union.size() != 26 else 0)
