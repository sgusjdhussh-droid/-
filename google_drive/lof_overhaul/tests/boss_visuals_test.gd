extends Node3D
## Focused Phase 2B test: Story-boss visual identities.
##
## Covers:
##  1. all five exact boss ids map to distinct, complete visual profiles,
##  2. Story-only resolution (players, Quick Play/multiplayer flags, wrong ids,
##     wrong boss counts and unknown ids fall back to the normal look),
##  3. every kit references real contender.glb bones and has readable geometry,
##  4. a live character receives the palette + kit before it is shown,
##  5. existing hats still attach, Phase 2A accent/detail stay independent,
##  6. LOW/POTATO keeps the boss silhouette (never culled like remote hats).
##
##   godot --headless --path . res://tests/boss_visuals_test.tscn

const BossIdentity := preload("res://scripts/character/boss_identity.gd")
const BossKits := preload("res://scripts/character/boss_kits.gd")
const CV := preload("res://scripts/character/contender_visuals.gd")
const GameConstants := preload("res://scripts/game_constants.gd")

var failures := 0


func check(ok: bool, label: String) -> void:
	if ok:
		print("[BOSSVIS] PASS  " + label)
	else:
		failures += 1
		print("[BOSSVIS] FAIL  " + label)


func _ready() -> void:
	var watchdog := Timer.new()
	watchdog.wait_time = 90.0
	watchdog.one_shot = true
	watchdog.timeout.connect(_on_watchdog_timeout)
	add_child(watchdog)
	watchdog.start()
	call_deferred("_run")


func _on_watchdog_timeout() -> void:
	failures += 1
	print("[BOSSVIS] FAIL  watchdog timeout")
	get_tree().quit(1)


func _expected() -> Dictionary:
	return {
		"boss_grom": {
			"body": Color(0.82, 0.14, 0.08),
			"accent": Color(1.0, 0.42, 0.10),
			"detail": Color(0.15, 0.14, 0.16),
			"kit": "grom_charger",
		},
		"boss_boinga": {
			"body": Color(0.58, 0.95, 0.22),
			"accent": Color(1.0, 0.84, 0.15),
			"detail": Color(0.12, 0.22, 0.15),
			"kit": "boinga_spring",
		},
		"boss_monitor": {
			"body": Color(0.32, 0.18, 0.66),
			"accent": Color(0.10, 0.88, 1.0),
			"detail": Color(0.09, 0.12, 0.20),
			"kit": "monitor_visor",
		},
		"boss_echo": {
			"body": Color(0.95, 0.30, 0.72),
			"accent": Color(0.12, 0.90, 0.98),
			"detail": Color(0.12, 0.10, 0.16),
			"kit": "echo_split",
		},
		"boss_champion": {
			"body": Color(1.0, 0.82, 0.30),
			"accent": Color(0.45, 0.16, 0.78),
			"detail": Color(0.88, 0.86, 0.80),
			"kit": "champion_royal",
		},
	}


func _run() -> void:
	_check_profiles()
	_check_resolution()
	await _check_kits_and_live_character()
	print("[BOSSVIS] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)


func _check_profiles() -> void:
	var expected := _expected()
	check(BossIdentity.validate().is_empty(), "boss visual table validates")
	check(BossIdentity.count() == expected.size(), "exactly five Story bosses are mapped")
	var bodies := {}
	var accents := {}
	for id in expected:
		var p := BossIdentity.profile(id)
		check(not p.is_empty(), "%s has a visual profile" % id)
		if p.is_empty():
			continue
		var body: Color = p.get("body", Color.BLACK)
		var accent: Color = p.get("accent", Color.BLACK)
		var detail: Color = p.get("detail", Color.BLACK)
		var kit := str(p.get("kit", ""))
		check(body == expected[id]["body"], "%s body colour is pinned" % id)
		check(accent == expected[id]["accent"], "%s accent colour is pinned" % id)
		check(detail == expected[id]["detail"], "%s detail colour is pinned" % id)
		check(kit == str(expected[id]["kit"]), "%s kit id is pinned" % id)
		check(body != GameConstants.get_color(0), "%s body differs from the default player" % id)
		check(accent != GameConstants.DEFAULT_ACCENT_COLOR,
			"%s accent differs from the default toy purple" % id)
		bodies[body.to_html()] = true
		accents[accent.to_html()] = true
	check(bodies.size() == expected.size(), "all five boss bodies are visually distinct")
	check(accents.size() == expected.size(), "all five boss accents are visually distinct")
	check(BossIdentity.has("boss_unknown") == false, "unknown ids are not profiles")
	check(BossIdentity.profile("").is_empty(), "the empty id falls back to the normal look")


func _check_resolution() -> void:
	var expected := _expected()
	for id in expected:
		var story_cfg := {"story": true, "boss": id, "bots": 1}
		var resolved := BossIdentity.resolve_story_boss(id, true, story_cfg)
		check(not resolved.is_empty(), "%s resolves in its Story boss encounter" % id)
		check(str(resolved.get("kit", "")) == str(expected[id]["kit"]),
			"%s resolves to its own kit" % id)
		# Ordinary players never receive a boss profile.
		check(BossIdentity.resolve_story_boss(id, false, story_cfg).is_empty(),
			"%s is never applied to a human player" % id)
		# Quick Play / multiplayer configs have no Story flag.
		check(BossIdentity.resolve_story_boss(id, true,
			{"story": false, "boss": id, "bots": 1}).is_empty(),
			"%s is never applied outside Story mode" % id)
		# A config naming a different boss cannot leak this boss identity.
		check(BossIdentity.resolve_story_boss(id, true,
			{"story": true, "boss": "boss_other", "bots": 1}).is_empty(),
			"%s is rejected when the match names another boss" % id)
		# Story boss encounters use exactly one boss bot.
		check(BossIdentity.resolve_story_boss(id, true,
			{"story": true, "boss": id, "bots": 2}).is_empty(),
			"%s is rejected in a multi-bot match" % id)
	check(BossIdentity.resolve_story_boss("", true,
		{"story": true, "boss": "", "bots": 1}).is_empty(),
		"an empty boss id keeps the normal appearance")
	check(BossIdentity.resolve_story_boss("boss_unknown", true,
		{"story": true, "boss": "boss_unknown", "bots": 1}).is_empty(),
		"an unknown boss id keeps the normal appearance")


func _count_meshes(node: Node) -> int:
	var count := 1 if node is MeshInstance3D else 0
	for child in node.get_children():
		count += _count_meshes(child)
	return count


func _check_kits_and_live_character() -> void:
	var expected := _expected()
	var valid_bones := {}
	for bone in BossKits.BONES:
		valid_bones[bone] = true

	# One live character gives us the real imported skeleton and material stack.
	var visuals := Node3D.new()
	visuals.set_script(CV)
	add_child(visuals)
	await get_tree().process_frame
	var skeleton := visuals.get("skeleton") as Skeleton3D
	check(skeleton != null, "the contender skeleton loads")
	if skeleton != null:
		for bone in valid_bones:
			check(skeleton.find_bone(bone) >= 0, "skeleton contains the %s bone" % bone)

	for id in expected:
		var p := BossIdentity.profile(id)
		var kit := str(p.get("kit", ""))
		var parts := BossKits.build(kit)
		check(parts.size() >= 2, "%s kit spans at least two bones" % id)
		var bone_names := {}
		var meshes := 0
		for part in parts:
			var bone := str(part.get("bone", ""))
			var node := part.get("node") as Node3D
			bone_names[bone] = true
			check(valid_bones.has(bone), "%s kit uses a valid bone (%s)" % [id, bone])
			if skeleton != null:
				check(skeleton.find_bone(bone) >= 0, "%s kit bone exists in the GLB (%s)" % [id, bone])
			check(node != null, "%s kit part has a node" % id)
			if node != null:
				meshes += _count_meshes(node)
		check(meshes >= 4, "%s kit has enough low-poly geometry" % id)
		check(bone_names.size() >= 2, "%s kit is distributed over bones" % id)
		for part in parts:
			var node := part.get("node") as Node3D
			if node != null:
				node.free()

	# Apply the first profile to the live character exactly like the spawn path.
	var p0 := BossIdentity.profile("boss_grom")
	var body: Color = p0.get("body", Color.BLACK)
	var accent: Color = p0.get("accent", Color.BLACK)
	var detail: Color = p0.get("detail", Color.BLACK)
	visuals.call("build", body, detail, accent)
	visuals.call("set_boss_kit", str(p0.get("kit", "")))
	await get_tree().process_frame
	var kit_nodes: Array = visuals.get("boss_kit_nodes")
	check(kit_nodes.size() >= 2, "the live character receives the boss kit")
	for node in kit_nodes:
		var attach := node as BoneAttachment3D
		check(attach != null, "boss kit uses a BoneAttachment3D")
		if attach != null:
			check(attach.bone_name in valid_bones, "boss attachment points at a real bone")
			if skeleton != null:
				check(skeleton.find_bone(attach.bone_name) >= 0,
					"boss attachment resolves in the skeleton (%s)" % attach.bone_name)

	var mats: Array = visuals.get("_recolor_materials")
	check(not mats.is_empty(), "the live character has recolor materials")
	if not mats.is_empty():
		var mat := mats[0] as ShaderMaterial
		check(Color(mat.get_shader_parameter("body_color")) == body,
			"the boss body colour reaches the shader")
		check(Color(mat.get_shader_parameter("accent_color")) == accent,
			"the boss accent colour reaches the shader")
		check(Color(mat.get_shader_parameter("detail_color")) == detail,
			"the boss detail colour reaches the shader")

	# Existing hats keep working, and do not replace the boss kit.
	visuals.call("set_hat", "crown")
	await get_tree().process_frame
	var hats: Array = visuals.get("hat_nodes")
	check(hats.size() == 1, "the existing crown hat still attaches to a boss")
	check((visuals.get("boss_kit_nodes") as Array).size() == kit_nodes.size(),
		"a mounted hat does not remove the boss kit")

	# Phase 2A channels stay independent while the kit is attached.
	var probe_detail := Color(0.11, 0.22, 0.33)
	var probe_accent := Color(0.44, 0.55, 0.66)
	visuals.call("set_detail_color", probe_detail)
	visuals.call("set_accent_color", probe_accent)
	if not mats.is_empty():
		var mat := mats[0] as ShaderMaterial
		check(Color(mat.get_shader_parameter("detail_color")) == probe_detail,
			"detail colour still updates independently")
		check(Color(mat.get_shader_parameter("accent_color")) == probe_accent,
			"accent colour still updates independently")
		check(Color(mat.get_shader_parameter("body_color")) == body,
			"body colour is untouched by detail/accent setters")

	# LOW and POTATO use the same character teardown; the boss silhouette must
	# survive it, unlike the optional remote-player hat culling.
	visuals.call("set_quality", 0)
	await get_tree().process_frame
	var low_nodes: Array = visuals.get("boss_kit_nodes")
	check(low_nodes.size() == kit_nodes.size(), "LOW keeps every boss kit attachment")
	var all_visible := true
	for node in low_nodes:
		if not (node as Node3D).visible:
			all_visible = false
	check(all_visible, "LOW keeps the boss identity visible")
	visuals.call("set_local_character", false)
	visuals.call("set_quality", 0)
	await get_tree().process_frame
	check((visuals.get("boss_kit_nodes") as Array).size() > 0,
		"remote LOW/POTATO keeps the boss identity")

	# A normal character still gets the standard look and no boss kit.
	var normal := Node3D.new()
	normal.set_script(CV)
	add_child(normal)
	await get_tree().process_frame
	var normal_mats: Array = normal.get("_recolor_materials")
	check((normal.get("boss_kit_nodes") as Array).is_empty(),
		"ordinary characters have no boss kit")
	if not normal_mats.is_empty():
		var normal_mat := normal_mats[0] as ShaderMaterial
		check(Color(normal_mat.get_shader_parameter("body_color")) == GameConstants.get_color(0),
			"ordinary characters keep the standard body colour")
		check(Color(normal_mat.get_shader_parameter("accent_color")) == GameConstants.DEFAULT_ACCENT_COLOR,
			"ordinary characters keep the default accent")
	normal.queue_free()

	visuals.queue_free()
	await get_tree().process_frame
