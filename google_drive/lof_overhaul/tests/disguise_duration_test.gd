extends Node
## Real-match regression for custom Hide-and-Seek duration and the authoritative
## tuned hider disguise chooser.
const Constants := preload("res://scripts/game_constants.gd")
var failures := 0

func check(ok: bool, label: String) -> void:
	if ok:
		print("[DISGUISE] PASS  ", label)
	else:
		failures += 1
		print("[DISGUISE] FAIL  ", label)

func _ready() -> void:
	reparent.call_deferred(get_tree().root)
	await get_tree().process_frame
	await get_tree().process_frame
	get_tree().current_scene = null
	var cfg := GameManager.default_cfg()
	cfg["mode"] = Constants.MODE_HIDE
	cfg["map"] = 5
	cfg["bots"] = 3
	cfg["solo_team"] = 0
	cfg["hider_team"] = 0
	cfg["round_time"] = 77.0
	GameManager.start_solo(cfg, false)
	await get_tree().create_timer(5.0).timeout
	var arena := get_tree().current_scene
	check(arena != null and arena.name == "Arena", "hide match loaded")
	if arena == null:
		get_tree().quit(1)
		return
	var rm: Node = arena.get_node("RoundManager")
	var local: Node = rm.local_player
	check(int(rm.mode) == Constants.MODE_HIDE and int(rm.state) == 2, "real Hide and Seek round is playing")
	check(is_equal_approx(float(rm.round_duration), 77.0), "Hide and Seek honors custom match duration")
	check(local != null and int(local.role) == Constants.HS_ROLE_HIDER, "local player is a living hider")
	check(rm.disguise_cooldown_left(int(local.peer_id)) <= 0.001, "first deliberate disguise choice is immediately available")
	var first := 7
	rm.request_disguise(local, first)
	check(int(rm.hs_props.get(int(local.peer_id), -1)) == first, "host accepts chosen disguise")
	check(rm.disguise_cooldown_left(int(local.peer_id)) > Constants.HS_DISGUISE_COOLDOWN - 1.0, "accepted choice starts the tuned cooldown")
	rm.request_disguise(local, 8)
	check(int(rm.hs_props.get(int(local.peer_id), -1)) == first, "host rejects an early second choice")
	rm.hs_prop_changed_at[int(local.peer_id)] = float(rm.elapsed) - Constants.HS_DISGUISE_COOLDOWN
	rm.request_disguise(local, 8)
	check(int(rm.hs_props.get(int(local.peer_id), -1)) == 8, "host accepts another desired disguise after the cooldown")
	var hud: Node = arena.get("hud")
	check(hud != null and hud._disguise_button != null, "touch and keyboard HUD owns the disguise chooser")
	print("[DISGUISE] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)
