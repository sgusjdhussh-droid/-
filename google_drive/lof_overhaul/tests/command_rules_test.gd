extends Node
## Command validation: invalid grabs are rejected, no self grab, no double grab, one throw per command.
const GameConstants := preload("res://scripts/game_constants.gd")
var _fails := 0

func _ready() -> void:
	call_deferred("_start")

func _check(ok: bool, msg: String) -> void:
	print("[RULES] %s  %s" % ["PASS" if ok else "FAIL", msg])
	if not ok:
		_fails += 1

func _start() -> void:
	var ph := Node.new()
	get_tree().root.add_child(ph)
	get_tree().current_scene = ph
	GameManager.start_practice()
	await get_tree().create_timer(4.0).timeout
	var rm: Node = get_tree().current_scene.get_node_or_null("RoundManager")
	var ids: Array = rm.players.keys()
	var a = rm.players[rm.local_player.peer_id]
	var b = null
	var c = null
	for id in ids:
		var o = rm.players[id]
		if o != a:
			if b == null:
				b = o
			elif c == null:
				c = o
	# Practice bots may have started a grab during the four-second scene warm-up.
	# Isolate this command-validation scenario before asserting dictionary size.
	for aid in rm._grabs.keys().duplicate():
		rm._release_grab(int(aid))
	rm._grabs.clear()
	for o in rm.players.values():
		o.process_mode = Node.PROCESS_MODE_DISABLED
	# The local authority is driven explicitly by this test; keep visuals alive.
	a.process_mode = Node.PROCESS_MODE_INHERIT
	a.global_position = Vector3(0, 1, 0)
	b.global_position = Vector3(1.25, 1, 0)
	c.global_position = Vector3(-1.25, 1, 0)
	a.facing_yaw = -PI * 0.5
	a.visuals.rotation.y = a.facing_yaw
	rm._last_push_time.clear()
	rm._server_arm(a.peer_id, GameConstants.ARM_MODE_GRAB, a.peer_id, Vector3.RIGHT, 0.5)
	_check(not rm._grabs.has(a.peer_id), "grabbing yourself is rejected")

	# Adversarial LAN-style payload: the claimed target is close, but the submitted
	# attack vector points away from it. The host must consume the attempt without
	# accepting a forged/out-of-cone hit.
	var cone_hits0: int = int(rm.stats[a.peer_id]["hits"])
	rm._last_push_time.clear()
	rm._server_arm(a.peer_id, GameConstants.ARM_MODE_PUNCH, b.peer_id, Vector3.LEFT, 1.0)
	_check(int(rm.stats[a.peer_id]["hits"]) == cone_hits0, "forged out-of-cone attack vector is rejected")

	# Medium body contact is host-authoritative. A legal, approaching collision
	# moves the target and produces a short reaction; slow/forged/repeated or
	# non-combat-stage requests are rejected.
	a.velocity = Vector3(6.0, 0.0, 0.0)
	b.velocity = Vector3.ZERO
	b._knockback = Vector3.ZERO
	rm._last_body_bump_time.clear()
	rm._server_body_bump(a.peer_id, b.peer_id)
	var bump_once: float = Vector2(b._knockback.x, b._knockback.z).length()
	_check(bump_once >= GameConstants.BODY_BUMP_FORCE * 0.9, "legal body contact applies medium displacement")
	_check(float(b._stun) >= GameConstants.BODY_BUMP_STUN, "body contact triggers a visible short reaction")
	rm._server_body_bump(a.peer_id, b.peer_id)
	_check(is_equal_approx(Vector2(b._knockback.x, b._knockback.z).length(), bump_once), "pair cooldown rejects repeated body-contact spam")
	b._knockback = Vector3.ZERO
	rm._last_body_bump_time.clear()
	a.velocity = Vector3(0.3, 0.0, 0.0)
	rm._server_body_bump(a.peer_id, b.peer_id)
	_check(b._knockback.length() < 0.01, "forged slow body-contact request is rejected")

	var old_mode: int = int(rm.mode)
	var old_a_team: int = int(rm.team_of.get(a.peer_id, 0))
	var old_b_team: int = int(rm.team_of.get(b.peer_id, 0))
	a.velocity = Vector3(6.0, 0.0, 0.0)
	b._knockback = Vector3.ZERO
	rm.mode = GameConstants.MODE_RACE
	rm._last_body_bump_time.clear()
	rm._server_body_bump(a.peer_id, b.peer_id)
	_check(b._knockback.length() < 0.01, "Race/Swim rejects body shoves")
	var race_hits: int = int(rm.stats[a.peer_id]["hits"])
	rm._last_push_time.clear()
	rm._server_arm(a.peer_id, GameConstants.ARM_MODE_PUNCH, b.peer_id, Vector3.RIGHT, 1.0)
	_check(int(rm.stats[a.peer_id]["hits"]) == race_hits, "Race/Swim rejects arm combat")
	rm.mode = GameConstants.MODE_HIDE
	rm._last_push_time.clear()
	rm._server_arm(a.peer_id, GameConstants.ARM_MODE_PUNCH, b.peer_id, Vector3.RIGHT, 1.0)
	_check(int(rm.stats[a.peer_id]["hits"]) == race_hits, "Hide rejects arm combat")
	rm.mode = GameConstants.MODE_TEAMS
	rm.team_of[a.peer_id] = 0
	rm.team_of[b.peer_id] = 0
	rm._last_body_bump_time.clear()
	rm._server_body_bump(a.peer_id, b.peer_id)
	_check(b._knockback.length() < 0.01, "friendly teammates cannot body-shove each other")
	rm.mode = old_mode
	rm.team_of[a.peer_id] = old_a_team
	rm.team_of[b.peer_id] = old_b_team

	# Local and replicated animation bits select explicit grounded Dash,
	# stable air Dash, swim and swim-Dash states. Clear the intentional transient
	# body-contact reaction tested above before asserting locomotion state names.
	var animator: ContenderAnimator = a.visuals.animator
	animator._hit_amt = 0.0
	animator._freeze_until_ms = 0
	animator._shoulder_until_ms = 0
	# Earlier combat assertions may leave a one-frame action/recovery overlay.
	# Clear every higher-priority pose before testing locomotion names so this
	# contract is deterministic even on a very fast headless frame schedule.
	animator._act = &""
	animator._tumbling = false
	animator._recover_t = 0.0
	animator.in_held_by = 0
	animator.in_holding = 0
	animator.in_celebrating = false
	animator.in_grounded = true
	animator.in_water = false
	animator.in_dash = true
	animator.update(0.08)
	_check(animator.state == &"dash", "ground Dash uses the dedicated shoulder-lunge state")
	animator.in_grounded = false
	animator.update(0.08)
	_check(animator.state == &"air_dash", "air Dash keeps a dedicated stable silhouette")
	animator.in_water = true
	animator.in_dash = false
	animator.update(0.08)
	_check(animator.state == &"swim", "water movement uses the dedicated swim state")
	animator.in_dash = true
	animator.update(0.08)
	_check(animator.state == &"swim_dash", "water Dash uses the dedicated swim-Dash state")
	a._dash_timer = 0.1
	a.in_water = 1
	var anim_word: int = a.visuals.get_net_anim()
	b.visuals.apply_net_anim(anim_word)
	_check(bool(b.visuals._net_dash) and bool(b.visuals._net_water), "LAN animation word replicates Dash and water bits")
	a._dash_timer = 0.0
	a.in_water = 0
	animator.in_dash = false
	animator.in_water = false

	b.global_position = Vector3(14, 1, 0)
	rm._last_push_time.clear()
	rm._server_arm(a.peer_id, GameConstants.ARM_MODE_GRAB, b.peer_id, Vector3.RIGHT, 0.5)
	_check(not rm._grabs.has(a.peer_id), "grab from an invalid distance is rejected")

	# A remote pickup RPC ultimately reaches this same host-only distance gate.
	# Keep a far item alive after a forged request, then prove a legal near pickup
	# still succeeds so the rejection cannot be a fixture false positive.
	var pu: Node = rm.powerups
	var far_pickup_id := 9001
	pu._add_item(far_pickup_id, 0, a.global_position + Vector3(20.0, 0.6, 0.0))
	pu._host_collect(far_pickup_id, a.peer_id)
	_check(pu._items.has(far_pickup_id), "remote pickup request outside host distance is rejected")
	pu._remove_item(far_pickup_id)
	var near_pickup_id := 9002
	pu._add_item(near_pickup_id, 0, a.global_position + Vector3(0.0, 0.6, 0.0))
	pu._host_collect(near_pickup_id, a.peer_id)
	_check(not pu._items.has(near_pickup_id), "host accepts a pickup inside the legal distance")
	a.clear_powerup()

	b.global_position = Vector3(1.25, 1, 0)
	rm._last_push_time.clear()
	rm._server_arm(a.peer_id, GameConstants.ARM_MODE_GRAB, b.peer_id, Vector3.RIGHT, 0.5)
	_check(rm._grabs.has(a.peer_id), "valid grab accepted")
	rm._last_push_time.clear()
	rm._server_arm(a.peer_id, GameConstants.ARM_MODE_GRAB, c.peer_id, Vector3.LEFT, 0.5)
	_check(rm._grabs.size() == 1 and int(rm._grabs[a.peer_id]["target"]) == b.peer_id, "repeated grab press does not grab a second player")
	rm._last_push_time.clear()
	rm._server_arm(c.peer_id, GameConstants.ARM_MODE_GRAB, b.peer_id, Vector3.RIGHT, 0.5)
	_check(not rm._grabs.has(c.peer_id), "a third player cannot grab someone already held")
	# RoundManager already advances grabs every physics frame; do not double-tick
	# the timer here (V9.4 intentionally shortened the carry window).
	for i in 80:
		await get_tree().physics_frame
	var hits0: int = int(rm.stats[a.peer_id]["hits"])
	rm._last_push_time.clear()
	rm._server_arm(a.peer_id, GameConstants.ARM_MODE_PUNCH, b.peer_id, Vector3.RIGHT, 0.7)
	rm._last_push_time.clear()
	rm._server_arm(a.peer_id, GameConstants.ARM_MODE_PUNCH, b.peer_id, Vector3.RIGHT, 0.7)
	for i in 90:
		await get_tree().physics_frame
	_check(not rm._grabs.has(a.peer_id), "throw released the target")
	_check(int(rm.stats[a.peer_id]["hits"]) - hits0 == 1, "double throw command releases/impulses exactly once (hits +%d)" % (int(rm.stats[a.peer_id]["hits"]) - hits0))
	print("[RULES] finished with %d failure(s)" % _fails)
	get_tree().quit(1 if _fails > 0 else 0)
