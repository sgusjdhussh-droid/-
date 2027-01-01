extends "res://scripts/arena.gd"
## Minimal Arena shell used to exercise the real safe-spawn projector without
## starting a match, HUD, atmosphere, networking or cameras.

func _init() -> void:
	var rm := Node.new()
	rm.name = "RoundManager"
	add_child(rm)
	var players := Node3D.new()
	players.name = "Players"
	add_child(players)
	var obstacles := Node3D.new()
	obstacles.name = "Obstacles"
	add_child(obstacles)
	var decor := Node3D.new()
	decor.name = "Decor"
	add_child(decor)
	var camera := Camera3D.new()
	camera.name = "Spectator_Camera"
	add_child(camera)


func _ready() -> void:
	# Intentionally bypass Arena._ready(); the test assigns map_info directly.
	pass
