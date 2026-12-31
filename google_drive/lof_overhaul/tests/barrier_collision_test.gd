extends Node3D
## Regression for the non-negotiable hide-and-seek barrier contract:
## every wall/furniture barrier has enabled world-layer collision, its collision
## dimensions exactly match the authored dimensions, and a ray crossing its
## thinnest axis is stopped by physics.
const Builder = preload("res://scripts/map_builder.gd")
const Constants = preload("res://scripts/game_constants.gd")
var failures := 0

func _ready() -> void:
	call_deferred("run_test")

func check(ok: bool, msg: String) -> void:
	if not ok:
		failures += 1
		print("[BARRIERS] FAIL ", msg)

func run_test() -> void:
	for map_id in Constants.maps_for_mode(Constants.MODE_HIDE):
		var arena := Node3D.new()
		arena.set_script(load("res://tests/map_test_fixture.gd"))
		add_child(arena)
		Builder.build(int(map_id), arena)
		await get_tree().physics_frame
		await get_tree().physics_frame
		var barriers: Array[Node] = []
		_collect_barriers(arena, barriers)
		check(barriers.size() >= 12, "map %d exposes its solid barriers" % int(map_id))
		for node in barriers:
			_check_barrier(node as StaticBody3D, int(map_id))
		arena.queue_free()
		await get_tree().physics_frame
	print("[BARRIERS] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)

func _collect_barriers(node: Node, out: Array[Node]) -> void:
	if node.is_in_group("solid_barriers"):
		out.append(node)
	for child in node.get_children():
		_collect_barriers(child, out)

func _check_barrier(body: StaticBody3D, map_id: int) -> void:
	check(body != null, "map %d barrier is StaticBody3D" % map_id)
	if body == null:
		return
	check((body.collision_layer & Constants.LAYER_WORLD) != 0, "map %d %s is on WORLD" % [map_id, body.name])
	var shape_node: CollisionShape3D = null
	for child in body.get_children():
		if child is CollisionShape3D:
			shape_node = child
			break
	check(shape_node != null and not shape_node.disabled, "map %d %s has enabled collision" % [map_id, body.name])
	if shape_node == null or not (shape_node.shape is BoxShape3D):
		return
	var expected: Vector3 = body.get_meta("barrier_size", Vector3.ZERO)
	var actual: Vector3 = (shape_node.shape as BoxShape3D).size
	check(expected.distance_to(actual) < 0.001, "map %d %s collision aligns with authored dimensions" % [map_id, body.name])
	check(minf(actual.x, actual.z) >= 0.14 and actual.y >= 0.40, "map %d %s has no penetrable paper-thin gap" % [map_id, body.name])
	# Cross the local thinnest horizontal axis. A correctly registered barrier
	# must be the first physics result somewhere on this segment.
	var local_axis := Vector3.RIGHT if actual.x <= actual.z else Vector3.FORWARD
	var axis := (body.global_basis * local_axis).normalized()
	var center := shape_node.global_position
	var span := (actual.x if actual.x <= actual.z else actual.z) * 0.5 + 0.8
	var query := PhysicsRayQueryParameters3D.create(center - axis * span, center + axis * span, Constants.LAYER_WORLD)
	var hit := get_world_3d().direct_space_state.intersect_ray(query)
	check(not hit.is_empty(), "map %d %s blocks a crossing ray" % [map_id, body.name])
