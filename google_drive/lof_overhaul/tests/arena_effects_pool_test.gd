extends Node
## Lifecycle checks for the arena-owned effect pools (scripts/arena_effects.gd):
## release survives caster removal, pools do not cross arenas, partial items are
## cleaned up, caps hold, and disabled effects never allocate an ability item.
const ArenaEffects := preload("res://scripts/arena_effects.gd")

var failures := 0


func _ready() -> void:
	reparent.call_deferred(get_tree().root)
	await get_tree().process_frame
	var placeholder := Node.new()
	get_tree().root.add_child(placeholder)
	get_tree().current_scene = placeholder
	call_deferred("run_test")


func check(ok: bool, label: String) -> void:
	if ok:
		print("[FX-POOL] PASS ", label)
	else:
		failures += 1
		print("[FX-POOL] FAIL ", label)


func run_test() -> void:
	var saved: Dictionary = SettingsManager.settings.duplicate(true)
	SettingsManager.apply_preset(SettingsManager.PRESET_HIGH)
	var a = ArenaEffects.new()
	add_child(a)
	var b = ArenaEffects.new()
	add_child(b)

	# Burst is released by the arena (not its caster) and reused.
	var caster := Node3D.new()
	add_child(caster)
	a.spawn_burst(Vector3.ZERO, Color.WHITE, 4, 3.0)
	check(a.get_child_count() == 1, "burst spawns one node under its arena")
	caster.free()
	await get_tree().create_timer(1.3).timeout
	var bursts: Array = a.get("_burst_pool")
	check(bursts.size() == 1 and a.get_child_count() == 1, "burst returns to pool after caster is freed")
	var first_id: int = (bursts[0] as Node).get_instance_id()
	a.spawn_burst(Vector3.ZERO, Color.WHITE, 4, 3.0)
	check(bursts.is_empty() and a.get_child_count() == 1 and a.get_child(0).get_instance_id() == first_id,
		"burst node is reused instead of allocated")
	await get_tree().create_timer(1.3).timeout

	# Ability item is pooled, reused, and partial items are discarded safely.
	a.spawn_ability_cylinder(Vector3.ZERO, Color.CYAN, 1.5, 2.0, 0.15)
	check(a.get_child_count() == 3, "ability spawn adds tube and ring under the arena")
	await get_tree().create_timer(0.6).timeout
	var abilities: Array = a.get("_ability_pool")
	check(abilities.size() == 1, "ability item returns to pool")
	var tube_id: int = (abilities[0]["tube"] as Node).get_instance_id()
	a.spawn_ability_cylinder(Vector3.ZERO, Color.CYAN, 1.5, 2.0, 0.15)
	check(abilities.is_empty(), "ability item is acquired from pool")
	await get_tree().create_timer(0.6).timeout
	check(abilities.size() == 1 and ((abilities[0]["tube"] as Node).get_instance_id() == tube_id),
		"ability tube is reused instead of allocated")
	# Break the ring half of the pooled item: next acquire must discard/free the tube and build fresh.
	var broken: Dictionary = abilities[0]
	var old_tube: Node = broken["tube"]
	(broken["ring"] as Node).free()
	a.spawn_ability_cylinder(Vector3.ZERO, Color.CYAN, 1.5, 2.0, 0.15)
	check(old_tube.is_queued_for_deletion(), "partial pooled item frees its surviving half")
	await get_tree().process_frame
	check(a.get_child_count() == 3, "partial pooled item is replaced by a fresh pair")
	await get_tree().create_timer(0.6).timeout

	# Independent pools per arena; freeing one arena leaves the other usable.
	b.spawn_burst(Vector3.ZERO, Color.WHITE, 4, 3.0)
	var burst_a: Array = a.get("_burst_pool")
	check(b.get_child_count() == 1 and burst_a.size() == 1, "arenas keep independent burst pools")
	a.free()
	await get_tree().create_timer(1.3).timeout
	var burst_b: Array = b.get("_burst_pool")
	check(burst_b.size() == 1, "other arena's burst still releases after sibling arena is freed")

	# Caps stay bounded.
	for i in 40:
		b.spawn_burst(Vector3(i, 0, 0), Color.WHITE, 4, 3.0)
	await get_tree().create_timer(1.3).timeout
	await get_tree().process_frame
	check(burst_b.size() <= 32, "burst pool respects its cap")
	for i in 22:
		b.spawn_ability_cylinder(Vector3(i, 0, 0), Color.CYAN, 1.0, 1.0, 0.05)
	await get_tree().create_timer(0.4).timeout
	await get_tree().process_frame
	var ability_b: Array = b.get("_ability_pool")
	check(ability_b.size() <= 16, "ability pool respects its cap")

	# Disabled effects never allocate an ability item, but bursts still use the cheap path.
	SettingsManager.set_setting("effects", false, false)
	var before_ability: int = b.get_child_count()
	var before_pool: int = ability_b.size()
	b.spawn_ability_cylinder(Vector3.ZERO, Color.CYAN, 1.0, 1.0, 0.1)
	check(b.get_child_count() == before_ability and ability_b.size() == before_pool,
		"ability spawn is guarded when effects are off")
	var before_burst_pool: int = burst_b.size()
	b.spawn_burst(Vector3.ZERO, Color.WHITE, 2, 2.0)
	check(burst_b.size() == before_burst_pool - 1, "plain burst still plays cheaply with effects off")

	b.free()
	SettingsManager.settings = saved
	SettingsManager.apply_all()
	SettingsManager.save_settings()
	print("[FX-POOL] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)
