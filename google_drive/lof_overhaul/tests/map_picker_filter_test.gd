extends Node
const Picker := preload("res://scripts/map_picker.gd")
const Constants := preload("res://scripts/game_constants.gd")
var failures := 0

func check(ok: bool, label: String) -> void:
	if ok:
		print("[MAP-FILTER] PASS  ", label)
	else:
		failures += 1
		print("[MAP-FILTER] FAIL  ", label)

func _ready() -> void:
	SettingsManager.settings["language"] = "en"
	# This scene tests catalog search/filter behavior, not progression locks.
	SaveManager.unlocked_maps.clear()
	for map_info in Constants.MAPS:
		SaveManager.unlocked_maps.append(str(map_info["key"]))
	var picker := Picker.new()
	picker.setup(Constants.maps_for_mode(Constants.MODE_FFA), 0)
	add_child(picker)
	await get_tree().process_frame
	await get_tree().process_frame
	var total := Constants.maps_for_mode(Constants.MODE_FFA).size()
	check(picker._tiles.size() == total, "all Classic maps are available initially")
	picker._search_edit.text = "ring"
	picker._search_edit.text_changed.emit("ring")
	await get_tree().process_frame
	check(picker._visible_maps.has(1) and picker._visible_maps.has(19), "localized search finds both ring maps")
	print("[MAP-FILTER] sizes tiles=", picker._tiles.size(), " visible=", picker._visible_maps.size(), " total=", total)
	check(picker._tiles.size() == picker._visible_maps.size() and picker._tiles.size() < total, "grid rebuilds only matching cards")
	picker._search_edit.text = ""
	picker._search_edit.text_changed.emit("")
	picker._size_filter.select(1) # item id 1 = small
	picker._size_filter.item_selected.emit(1)
	await get_tree().process_frame
	var all_small := not picker._visible_maps.is_empty()
	for id in picker._visible_maps:
		all_small = all_small and str(Constants.MAPS[int(id)]["size_key"]) == "size_small"
	check(all_small, "size category limits the large catalog")
	check(picker._count_label.text.contains("/"), "filtered result count remains visible")
	print("[MAP-FILTER] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)
