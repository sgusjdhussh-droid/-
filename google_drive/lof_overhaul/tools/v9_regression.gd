extends Node
## Focused V9.2 construction/spawn/atmosphere regression. Runs under Godot.

const GC := preload("res://scripts/game_constants.gd")
const Builder := preload("res://scripts/map_builder.gd")
const TileScript := preload("res://scripts/obstacles/falling_tile.gd")
const Atmosphere := preload("res://scripts/ambient_atmosphere.gd")

var checks := 0
var failures: Array[String] = []


func _ready() -> void:
	call_deferred("run")


func require(ok: bool, message: String) -> void:
	checks += 1
	if not ok:
		failures.append(message)
		push_error("[V9 CHECK] " + message)


func run() -> void:
	var expected_active: Array = range(GC.MAPS.size())
	require(GC.active_map_ids() == expected_active, "exact-duplicate audit must retain all 26 distinct maps")
	for retired in GC.RETIRED_MAP_IDS:
		require(not GC.map_is_active(retired), "retired map %d must be disabled" % retired)
		for mode in GC.MODE_COUNT:
			require(not GC.maps_for_mode(mode).has(retired), "retired map %d leaked into mode %d" % [retired, mode])

	var race_maps: Array = GC.maps_for_mode(GC.MODE_RACE)
	require(race_maps == [23, 25], "race mode must retain both race/swim maps")
	require(GC.maps_for_mode(GC.MODE_TRAMPOLINE) == [7, 8, 9, 10, 11], "all tuned trampoline variants must remain selectable")

	for id in expected_active:
		var fixture := Node3D.new()
		fixture.set_script(load("res://tests/map_test_fixture.gd"))
		add_child(fixture)
		fixture.process_mode = Node.PROCESS_MODE_DISABLED
		fixture.set("map_id", id)
		var info: Dictionary = Builder.build(id, fixture)
		var spawns: Array = info.get("spawns", [])
		require(spawns.size() >= 2, "map %d needs at least two valid spawns" % id)
		for i in spawns.size():
			var p: Vector3 = spawns[i]
			require(p.y > GC.FALL_Y + 5.0, "map %d spawn %d is too close to kill plane" % [id, i])
			require(p.is_finite(), "map %d spawn %d is not finite" % [id, i])
		if id in [2, 18, 24]:
			var tiles := fixture.get_tree().get_nodes_in_group("obstacles")
			var tile_count := 0
			for tile in tiles:
				if fixture.is_ancestor_of(tile) and tile.get_script() == TileScript:
					tile_count += 1
					if id == 2:
						require(not bool(tile.get("can_fall")), "Tile Rush tile must be static")
					else:
						require(bool(tile.get("can_fall")), "map %d must keep its distinct crumble mechanic" % id)
			if id == 2:
				require(tile_count >= 70, "Tile Rush tiled layout must remain intact")
			elif id == 18:
				require(tile_count == 25, "Mini Tiles must retain its compact 5x5 layout")
			else:
				require(tile_count == 49, "Vanish Floor must retain its Classic 7x7 layout")
		fixture.free()

	require(ResourceLoader.exists("res://assets/audio/ambience/wind_loop.wav"), "wind ambience missing")
	require(ResourceLoader.exists("res://assets/audio/ambience/bubbles_loop.wav"), "bubble ambience missing")
	var atm := Atmosphere.new()
	add_child(atm)
	atm.setup({"kind": 0, "cam_radius": 24.0}, 1)
	require(atm.get_node_or_null("AirCurrentWisps") != null, "wind visual system missing")
	require(atm.get_node_or_null("AmbientBubbles") != null, "bubble visual system missing")
	atm.free()

	if failures.is_empty():
		print("[V9 REGRESSION] PASS: %d checks" % checks)
		get_tree().quit(0)
	else:
		print("[V9 REGRESSION] FAIL: %d/%d checks: %s" % [failures.size(), checks, failures])
		get_tree().quit(1)
