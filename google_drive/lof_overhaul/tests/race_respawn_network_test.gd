extends Node
## Two-process verification that V9.2 preserves the V9.1 race/swim respawn repair.
## Run host and client together; each process exits non-zero on failure.

const PORT := 24653
const GameConstants := preload("res://scripts/game_constants.gd")

var role := "host"
var failures := 0


func _ready() -> void:
	var args := OS.get_cmdline_user_args()
	role = str(args[0]) if not args.is_empty() else "host"
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	print("[RACE-RESPAWN:%s] %s %s" % [role, "PASS" if ok else "FAIL", label])
	if not ok:
		failures += 1


func wait(seconds: float) -> void:
	await get_tree().create_timer(seconds).timeout


func wait_for(predicate: Callable, seconds: float) -> bool:
	var elapsed := 0.0
	while elapsed < seconds:
		if predicate.call():
			return true
		await wait(0.1)
		elapsed += 0.1
	return predicate.call()


func scene_name() -> String:
	return get_tree().current_scene.name if get_tree().current_scene != null else ""


func run_test() -> void:
	var placeholder := Node.new()
	get_tree().root.add_child(placeholder)
	get_tree().current_scene = placeholder
	GameManager.go_to_lobby()
	await wait(0.8)
	if role == "host":
		await run_host()
	else:
		await run_client()
	NetworkManager.leave()
	print("[RACE-RESPAWN:%s] finished with %d failure(s)" % [role, failures])
	get_tree().quit(1 if failures else 0)


func run_host() -> void:
	check(NetworkManager.host_game(PORT) == "", "host created")
	var joined := await wait_for(func(): return NetworkManager.players.size() == 2, 12.0)
	check(joined, "client registered")
	if not joined:
		return
	NetworkManager.cfg["mode"] = GameConstants.MODE_RACE
	NetworkManager.cfg["map"] = 23
	NetworkManager.cfg["round_time"] = 60.0
	NetworkManager.cfg["bots"] = 0
	NetworkManager._broadcast_players()
	var ready := await wait_for(func(): return NetworkManager.can_start(), 10.0)
	check(ready, "client ready")
	if not ready:
		return
	NetworkManager.start_match()
	var loaded := await wait_for(func(): return scene_name() == "Arena", 15.0)
	check(loaded, "race arena loaded")
	if not loaded:
		return
	var rm: Node = get_tree().current_scene.get_node("RoundManager")
	var playing := await wait_for(func(): return rm.state == 2 and rm.players.size() == 2, 10.0)
	check(playing and rm.mode == GameConstants.MODE_RACE, "host race is playing")
	var client_id := 0
	for id in rm.players.keys():
		if int(id) != 1:
			client_id = int(id)
	var respawned := await wait_for(func():
		var puppet: Node = rm.players.get(client_id)
		return client_id != 0 and int(rm.falls.get(client_id, 0)) == 1 and puppet != null and puppet.global_position.y > GameConstants.FALL_Y + 5.0,
		15.0)
	check(respawned, "host sees exactly one fall and the remote player above the kill plane")
	check(rm.state == 2 and bool(rm.alive.get(client_id, false)), "race continues with remote player alive")
	await wait(1.0)


func run_client() -> void:
	await wait(1.0)
	check(NetworkManager.join_game("127.0.0.1", PORT) == "", "join started")
	var joined := await wait_for(func(): return NetworkManager.players.size() == 2 and not NetworkManager.is_busy(), 12.0)
	check(joined, "client registered")
	if not joined:
		return
	NetworkManager.set_ready(true)
	var loaded := await wait_for(func(): return scene_name() == "Arena", 18.0)
	check(loaded, "client race arena loaded")
	if not loaded:
		return
	var rm: Node = get_tree().current_scene.get_node("RoundManager")
	var playing := await wait_for(func(): return rm.state == 2 and rm.local_player != null, 10.0)
	check(playing and rm.mode == GameConstants.MODE_RACE, "client race is playing")
	if not playing:
		return
	var me: Node = rm.local_player
	me.global_position = Vector3(me.global_position.x, GameConstants.FALL_Y - 4.0, me.global_position.z)
	var respawned := await wait_for(func(): return me.global_position.y > GameConstants.FALL_Y + 5.0 and not bool(me.get("_fall_reported")), 15.0)
	check(respawned, "owner receives the host checkpoint transform and clears its fall latch")
	check(me.is_alive and rm.state == 2, "owner is alive and race continues after respawn")
	await wait(1.0)
