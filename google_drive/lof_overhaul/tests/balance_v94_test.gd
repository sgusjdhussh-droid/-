extends Node
## Deterministic V9.4 balance-contract test. It exercises the same pure scaling
## and team/spawn helpers used by both offline and host-authoritative LAN rounds.

const C := preload("res://scripts/game_constants.gd")
const ArenaScript := preload("res://scripts/arena.gd")
const SaveScript := preload("res://scripts/save_manager.gd")

var failures := 0

func check(ok: bool, label: String) -> void:
	if ok:
		print("[BALANCE94] PASS  " + label)
	else:
		failures += 1
		print("[BALANCE94] FAIL  " + label)


func _ready() -> void:
	# Population scaling is bounded and monotonic at all supported lobby sizes.
	check(C.BALANCE_VERSION == "9.4", "central balance version")
	check(C.player_band(2) == 0 and C.player_band(4) == 0, "small population band")
	check(C.player_band(5) == 1 and C.player_band(8) == 1, "medium population band")
	check(C.player_band(9) == 2 and C.player_band(12) == 2, "large population band")
	check(C.hide_seeker_count(2) == 1 and C.hide_seeker_count(4) == 1, "small H&S role ratio")
	check(C.hide_seeker_count(5) == 2 and C.hide_seeker_count(8) == 2 and C.hide_seeker_count(12) == 3, "scaled H&S role ratio")

	var ko_small := C.knockout_target(2, C.KO_DURATION)
	var ko_medium := C.knockout_target(6, C.KO_DURATION)
	var ko_large := C.knockout_target(12, C.KO_DURATION)
	check(ko_small < ko_medium and ko_medium <= ko_large, "KO targets scale with population")
	check(C.knockout_target(6, 60.0) < C.knockout_target(6, 180.0), "KO target respects custom duration")

	var small_start := C.arena_event_interval(4, 0.0, 1.0)
	var large_late := C.arena_event_interval(12, 1.0, 1.0)
	var endgame := C.arena_event_interval(4, 0.5, 0.25)
	check(small_start > large_late, "large lobbies receive moderately faster events")
	check(endgame > C.arena_event_interval(4, 0.5, 1.0), "final survivors receive event breathing room")
	check(C.arena_event_duration(12) < large_late, "events remain accents rather than permanent state")

	check(C.powerup_max_active(2) == 1 and C.powerup_max_active(6) == 2 and C.powerup_max_active(12) == 3, "power-up cap scales 1 to 3")
	check(C.powerup_spawn_window(2).x > C.powerup_spawn_window(12).x, "power-up cadence scales with population")
	check(C.PUNCH_RANGE < C.GRAB_RANGE and C.GRAB_RANGE < 5.0, "combat reach stays readable")
	check(C.DASH_SPEED * C.DASH_TIME < 3.1, "dash displacement stays bounded")
	check(C.GRAB_ESCAPE_PRESSES == 4 and C.GRAB_ESCAPE_MIN_INTERVAL >= 0.08, "grab escape is responsive and spam-resistant")

	# Solo and LAN-equivalent human snapshots use one role allocator.
	var solo_hider: Array = GameManager.make_bot_teams({"mode": C.MODE_HIDE, "bots": 3, "solo_team": 0, "hider_team": 0})
	var solo_seeker: Array = GameManager.make_bot_teams({"mode": C.MODE_HIDE, "bots": 3, "solo_team": 1, "hider_team": 0})
	check(solo_hider.count(1) == 1 and solo_hider.count(0) == 2, "solo hider gets one seeker opponent")
	check(solo_seeker.count(1) == 0 and solo_seeker.count(0) == 3, "solo seeker gets a full hider team")
	var lan_bots: Array = GameManager.make_bot_teams({"mode": C.MODE_HIDE, "bots": 4, "hider_team": 0}, [0, 0, 1, 0])
	check(lan_bots.count(1) == 1 and lan_bots.count(0) == 3, "LAN snapshot fills the target seeker ratio")

	# Authored starts are spread over the full spawn ring at low population.
	var arena := ArenaScript.new()
	var spawns: Array = []
	for i in 12:
		spawns.append(Vector3(float(i), 0.6, 0.0))
	arena.map_info = {"spawns": spawns}
	check(arena.get_spawn_point(0, 0, 2).x == 0.0 and arena.get_spawn_point(1, 0, 2).x == 6.0, "two-player starts use opposite authored slots")
	check(arena.get_spawn_point(3, 0, 4).x == 9.0, "four-player starts use quarter-ring slots")
	arena.free()

	# Every map has a valid advisory range without restricting custom rooms.
	var map_ranges_valid := true
	for map_id in C.MAPS.size():
		var range := C.recommended_players_for_map(map_id)
		map_ranges_valid = map_ranges_valid and range.x >= C.MIN_PLAYERS and range.y <= C.MAX_TOTAL and range.x <= range.y
	check(map_ranges_valid, "all map population recommendations are valid")

	check(SaveScript.REWARDED_KO_CAP == 6 and SaveScript.REWARDED_DROP_XP_CAP == 8 and SaveScript.REWARDED_GRAB_XP_CAP == 6, "repeatable economy rewards are farm-capped")
	print("[BALANCE94] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)
