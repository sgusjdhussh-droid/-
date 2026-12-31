extends Node3D
## Runtime geometry/input correction coverage for the V9.8 playtest pass.

const Builder := preload("res://scripts/map_builder.gd")
const Constants := preload("res://scripts/game_constants.gd")

var failures := 0
var _old_preset: Variant


func _ready() -> void:
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	print("[V98-CORRECTIONS] %s %s" % ["PASS" if ok else "FAIL", label])
	if not ok:
		failures += 1


func _fixture(map_id: int) -> Node3D:
	var arena := Node3D.new()
	arena.set_script(load("res://tests/map_test_fixture.gd"))
	arena.set("map_id", map_id)
	add_child(arena)
	return arena


func _spawn_fixture(map_id: int) -> Node3D:
	var arena := (load("res://tests/spawn_arena_fixture.gd") as GDScript).new() as Node3D
	arena.set("map_id", map_id)
	add_child(arena)
	return arena


func _belongs_to(root: Node, node: Node) -> bool:
	return node == root or root.is_ancestor_of(node)


func _node_or_parent_in_group(node: Node, group_name: StringName, stop: Node) -> bool:
	var current: Node = node
	while current != null and current != stop:
		if current.is_in_group(group_name):
			return true
		current = current.get_parent()
	return false


func run_test() -> void:
	_old_preset = SettingsManager.settings["graphics_preset"]
	SettingsManager.settings["graphics_preset"] = SettingsManager.PRESET_LOW
	await _check_hide_rooms_and_spawns()
	await _check_trampoline_routes()
	await _check_unified_level_floor()
	SettingsManager.settings["graphics_preset"] = _old_preset
	print("[V98-CORRECTIONS] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)


func _check_hide_rooms_and_spawns() -> void:
	for map_id in Constants.maps_for_mode(Constants.MODE_HIDE):
		var arena := _spawn_fixture(map_id)
		var info: Dictionary = Builder.build(map_id, arena)
		arena.set("map_info", info)
		await get_tree().physics_frame
		await get_tree().physics_frame
		var room_ids := {}
		var identity_rooms := 0
		for room_value in info.get("rooms", []):
			var room: Dictionary = room_value
			if String(room.get("type", "")) == "corridor":
				continue
			identity_rooms += 1
			check(room.has("identity") and room.has("identity_color"),
				"hide map %d room carries colour identity" % map_id)
			room_ids[int(room.get("identity", -1))] = true
		check(room_ids.size() == identity_rooms,
			"hide map %d room identity codes are unique" % map_id)

		var landmarks := 0
		for node in get_tree().get_nodes_in_group("trampoline_mountain_goal"):
			# This group should never leak into hide maps; explicit no-op keeps the
			# scene-tree query scoped while exercising group cleanup between maps.
			if _belongs_to(arena, node):
				check(false, "hide map %d contains trampoline goal" % map_id)
		for node in arena.find_children("RoomLandmark*", "Node3D", true, false):
			if _belongs_to(arena, node):
				landmarks += 1
		check(landmarks >= identity_rooms,
			"hide map %d gives every room a block landmark" % map_id)

		var clear_spawns := 0
		var groups: Array = info.get("spawn_groups", [])
		for spawn_group in groups:
			for spawn_value in spawn_group:
				var spawn: Vector3 = spawn_value
				var query := PhysicsRayQueryParameters3D.create(
					arena.to_global(spawn + Vector3.UP * 0.75),
					arena.to_global(Vector3(spawn.x, -4.0, spawn.z)), Constants.LAYER_WORLD)
				query.collide_with_areas = false
				var hit := get_world_3d().direct_space_state.intersect_ray(query)
				var safe := not hit.is_empty()
				if safe:
					var collider: Node = hit["collider"] as Node
					var local_hit: Vector3 = arena.to_local(hit["position"] as Vector3)
					safe = not _node_or_parent_in_group(collider, &"spawn_blocking_overhead", arena)
					safe = safe and local_hit.y < 1.0
				if safe:
					clear_spawns += 1
		check(clear_spawns == groups[0].size() + groups[1].size(),
			"hide map %d authored spawns resolve to indoor floor, never roof" % map_id)

		# Exercise Arena.get_spawn_point() itself, including projection, capsule
		# clearance and opening reservations. Every returned root must remain under
		# the ceiling and inside one of the authored room cells.
		arena.call("reset_spawn_plan")
		var projected_inside := 0
		var projected_total := 0
		var room_w := float(info.get("room_width", 8.0))
		var room_d := float(info.get("room_depth", 8.0))
		for group_index in groups.size():
			var group: Array = groups[group_index]
			for i in group.size():
				projected_total += 1
				var projected: Vector3 = arena.call("get_spawn_point", i, group_index, group.size())
				var inside_room := false
				for room_value in info.get("rooms", []):
					var room: Dictionary = room_value
					var center: Vector3 = room["center"]
					if absf(projected.x - center.x) <= room_w * 0.5 - 0.25 \
							and absf(projected.z - center.z) <= room_d * 0.5 - 0.25:
						inside_room = true
						break
				if projected.y < 1.0 and inside_room:
					projected_inside += 1
		check(projected_inside == projected_total,
			"hide map %d safe-spawn projector keeps every player inside rooms" % map_id)
		arena.queue_free()
		await get_tree().process_frame


func _check_trampoline_routes() -> void:
	for map_id in Constants.maps_for_mode(Constants.MODE_TRAMPOLINE):
		var arena := _fixture(map_id)
		var info: Dictionary = Builder.build(map_id, arena)
		await get_tree().physics_frame
		var features: Array = info.get("route_features", [])
		for feature in ["bounce_gaps", "combat_pads", "climb", "slide", "mountain_goal"]:
			check(features.has(feature), "trampoline map %d has %s" % [map_id, feature])
		check((info.get("parkour_route", []) as Array).size() >= 12,
			"trampoline map %d exposes a long spaced route" % map_id)
		var parkour_nodes := 0
		for node in get_tree().get_nodes_in_group("trampoline_parkour"):
			if _belongs_to(arena, node):
				parkour_nodes += 1
		check(parkour_nodes >= 10, "trampoline map %d has climb/slide/mountain collision" % map_id)
		var springs := 0
		for node in get_tree().get_nodes_in_group("trampoline_surfaces"):
			if _belongs_to(arena, node):
				springs += 1
		check(springs >= 8, "trampoline map %d has spaced combat bounce pads" % map_id)
		var slide := arena.find_child("MountainSlide", true, false) as Node3D
		check(slide != null and absf(slide.rotation.x) > 0.25,
			"trampoline map %d slide has real sloped collision" % map_id)
		var summit: Vector3 = info.get("mountain_goal", Vector3.ZERO)
		check(summit.z > 65.0 and summit.y > 8.0,
			"trampoline map %d mountain summit is a real destination" % map_id)
		var exposed_ledges := 0
		for i in 3:
			var ledge := arena.find_child("MountainLedge%d" % i, true, false) as Node3D
			if ledge == null:
				continue
			var radial := Vector2(ledge.position.x, ledge.position.z - (summit.z - 0.8)).length()
			var blocking_radius := 7.0 if ledge.position.y < 6.2 else 4.7
			if radial > blocking_radius:
				exposed_ledges += 1
		check(exposed_ledges == 3, "trampoline map %d mountain ledges are not buried in collision" % map_id)
		arena.queue_free()
		await get_tree().process_frame

	# Parkour construction is exclusive to kind-2 maps.
	var normal := _fixture(Builder.MAP_CLOUD)
	Builder.build(Builder.MAP_CLOUD, normal)
	var leaked := 0
	for node in get_tree().get_nodes_in_group("trampoline_parkour"):
		if _belongs_to(normal, node):
			leaked += 1
	check(leaked == 0, "normal arena contains no trampoline parkour")
	normal.queue_free()
	await get_tree().process_frame


func _check_unified_level_floor() -> void:
	var arena := _fixture(Builder.MAP_CLOUD)
	Builder.build(Builder.MAP_CLOUD, arena)
	var tier_count := 0
	var shape_count := 0
	var level := true
	for tier in arena.obstacles_root.get_children():
		if not String(tier.name).begins_with("FloorTier"):
			continue
		tier_count += 1
		for child in tier.get_children():
			if not child is CollisionShape3D:
				continue
			shape_count += 1
			var top := 999.0
			if child.shape is BoxShape3D:
				top = child.position.y + (child.shape as BoxShape3D).size.y * 0.5
			elif child.shape is CylinderShape3D:
				top = child.position.y + (child.shape as CylinderShape3D).height * 0.5
			if not is_equal_approx(top, 0.0):
				level = false
	check(tier_count >= 3 and shape_count > tier_count,
		"normal arena retains coherent shrink tiers")
	check(level, "every shrinking floor collision section shares exact level y=0")
	arena.queue_free()
	await get_tree().process_frame
