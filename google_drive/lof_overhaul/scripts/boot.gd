extends Control
## Launch router. The project starts here instead of straight into the menu so
## the first run can pick a graphics preset and every launch can warm its core
## resources on the loading screen.
##
## Crash guard: `boot_complete` is written false at the start of every launch
## and only the loading screen sets it true once preloading succeeded. A crash
## during the quality picker or the loading screen therefore leaves it false,
## and the next launch shows the picker again. A normal launch never does.

const QUALITY_SCENE := "res://scenes/ui/quality_setup.tscn"
const LOADING_SCENE := "res://scenes/ui/loading_screen.tscn"


func _ready() -> void:
	call_deferred("_route")


func _route() -> void:
	var chosen := bool(SettingsManager.get_setting("quality_chosen"))
	var previous_boot_ok := bool(SettingsManager.get_setting("boot_complete"))
	# Mark this launch as in progress before any heavy work. The loading screen
	# clears it after the preload succeeds.
	SettingsManager.set_setting("boot_complete", false, true)
	var path := LOADING_SCENE if chosen and previous_boot_ok else QUALITY_SCENE
	var err := get_tree().change_scene_to_file(path)
	if err != OK:
		push_error("Boot: could not open %s (error %d)" % [path, err])
		# Never leave the player on a frozen solid screen.
		get_tree().change_scene_to_file(LOADING_SCENE)
