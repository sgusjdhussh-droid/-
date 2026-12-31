extends Node3D
## Arena-owned pool for one-shot player effects (spark bursts and ability
## shockwave cylinders). Owned by the arena so its lifetime matches the match:
## release callbacks die with the arena, nodes cannot leak across arenas, and
## two arenas loaded at the same time (menu background + match) never share
## pool state. Pools are capped to keep memory bounded on weak phones.

const Scenery := preload("res://scripts/scenery.gd")
const BURST_SHADER := preload("res://assets/shaders/burst_glow.gdshader")
const ABILITY_SHADER := preload("res://assets/shaders/ability_cylinder.gdshader")

const BURST_POOL_CAP := 32
const ABILITY_POOL_CAP := 16

var _burst_pool: Array = []          # Array[CPUParticles3D]
var _ability_pool: Array = []        # Array[Dictionary]
var _burst_shader_cache: ShaderMaterial = null
var _puff_mesh_cache: Mesh = null
var _ability_cyl_cache: CylinderMesh = null
var _ability_ring_cache: Mesh = null
var _geometry_preset := -1


func _effects_allowed() -> bool:
	if SettingsManager == null:
		return false
	if not bool(SettingsManager.get_setting("effects")):
		return false
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	return preset != SettingsManager.PRESET_LOW and preset != SettingsManager.PRESET_POTATO


func _get_burst_material() -> ShaderMaterial:
	if _burst_shader_cache == null:
		var mat := ShaderMaterial.new()
		mat.shader = BURST_SHADER
		mat.set_shader_parameter("glow_color", Color(1, 1, 1, 0.95))
		mat.set_shader_parameter("emission_strength", 6.0)
		mat.set_shader_parameter("pulse_speed", 8.0)
		_burst_shader_cache = mat
	return _burst_shader_cache


## Geometry follows the active graphics preset. Built per arena (and rebuilt
## if the preset changes mid-match) instead of in a static cache that could
## keep low-detail geometry after switching back to a higher preset.
func _ensure_geometry() -> void:
	var preset: int = SettingsManager.PRESET_MEDIUM
	if SettingsManager != null:
		preset = int(SettingsManager.get_setting("graphics_preset"))
	if _geometry_preset == preset and _puff_mesh_cache != null and _ability_cyl_cache != null:
		return
	_geometry_preset = preset
	var segments := Scenery.detail_segments(6)
	var rings := Scenery.detail_rings(3)
	var s := SphereMesh.new()
	s.radius = 0.12
	s.height = 0.24
	s.radial_segments = segments
	s.rings = rings
	# Cheap default material: bursts override it with the glow shader only when
	# effects are allowed. vertex_color_use_as_albedo lets CPUParticles3D.color
	# tint each particle (the shader reads the same COLOR).
	var m := StandardMaterial3D.new()
	m.albedo_color = Color(1, 1, 1, 0.85)
	m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	m.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	m.vertex_color_use_as_albedo = true
	s.material = m
	_puff_mesh_cache = s
	var cyl := CylinderMesh.new()
	cyl.top_radius = 1.0
	cyl.bottom_radius = 1.0
	cyl.height = 1.0
	cyl.radial_segments = 28
	cyl.rings = 1
	_ability_cyl_cache = cyl
	_ability_ring_cache = Scenery.torus(0.90, 1.0, 40, 6)


func _acquire_burst() -> CPUParticles3D:
	while not _burst_pool.is_empty():
		var cand: CPUParticles3D = _burst_pool.pop_back()
		if is_instance_valid(cand):
			cand.set_meta("fx_pooled", false)
			return cand
	return CPUParticles3D.new()


func _release_burst(p: CPUParticles3D) -> void:
	if p == null or not is_instance_valid(p):
		return
	if not bool(p.get_meta("fx_active", false)):
		return
	# Guard against a duplicate/stale timer releasing the same node twice.
	if bool(p.get_meta("fx_pooled", false)):
		return
	p.set_meta("fx_active", false)
	p.set_meta("fx_pooled", true)
	if not is_inside_tree():
		return
	p.emitting = false
	p.visible = false
	if p.get_parent() != self:
		if p.get_parent() != null:
			p.get_parent().remove_child(p)
		add_child(p)
	_burst_pool.append(p)
	while _burst_pool.size() > BURST_POOL_CAP:
		var old: CPUParticles3D = _burst_pool.pop_front()
		if is_instance_valid(old):
			old.queue_free()


## One-shot spark / dust burst that stays in the world (not parented to the moving player); pooled, never allocated per hit.
func spawn_burst(pos: Vector3, color: Color, amount: int, speed: float, dir := Vector3.UP) -> void:
	if not is_inside_tree():
		return
	_ensure_geometry()
	var p := _acquire_burst()
	p.one_shot = true
	p.emitting = false
	var calm := SettingsManager != null and bool(SettingsManager.get_setting("reduced_motion"))
	p.amount = maxi(1, int(amount * (0.5 if calm else 2.0)))
	p.lifetime = 0.6
	p.explosiveness = 1.0
	p.mesh = _puff_mesh_cache
	p.direction = dir
	p.spread = 180.0 if dir == Vector3.UP else 38.0
	p.initial_velocity_min = speed * 0.6
	p.initial_velocity_max = speed * 1.4
	p.gravity = Vector3(0, -9.0, 0)
	p.scale_amount_min = 0.5
	p.scale_amount_max = 1.1
	# CPUParticles3D color is exposed as COLOR in the burst_glow shader, so the
	# burst tint comes through here (albedo = glow_color * COLOR.rgb).
	p.color = color
	if _effects_allowed():
		# Cached shader material: allocated once per arena, never per burst/frame.
		# Without effects (or on LOW), the mesh keeps its cheap vertex-colour material.
		p.material_override = _get_burst_material()
	else:
		p.material_override = null
	if p.get_parent() != self:
		if p.get_parent() != null:
			p.get_parent().remove_child(p)
		add_child(p)
	p.set_meta("fx_active", true)
	p.set_meta("fx_pooled", false)
	p.visible = true
	p.global_position = pos
	p.restart()
	get_tree().create_timer(1.1).timeout.connect(_release_burst.bind(p))


func _new_ability_item() -> Dictionary:
	_ensure_geometry()
	var tube := MeshInstance3D.new()
	tube.name = "AbilityCylinder"
	tube.mesh = _ability_cyl_cache
	tube.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	tube.visible = false
	var sm := ShaderMaterial.new()
	sm.shader = ABILITY_SHADER
	sm.set_shader_parameter("fade", 1.0)
	sm.set_shader_parameter("energy", 1.8)
	var um := StandardMaterial3D.new()
	um.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	um.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	um.cull_mode = BaseMaterial3D.CULL_DISABLED
	var ring := MeshInstance3D.new()
	ring.name = "AbilityRing"
	ring.mesh = _ability_ring_cache
	ring.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	ring.visible = false
	var ring_mat := StandardMaterial3D.new()
	ring_mat.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	ring_mat.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	return {"tube": tube, "ring": ring, "shader_mat": sm, "flat_mat": um, "ring_mat": ring_mat, "tween": null, "active": false}


func _acquire_ability_item() -> Dictionary:
	_ensure_geometry()
	while not _ability_pool.is_empty():
		var item: Dictionary = _ability_pool.pop_back()
		var tube_v: Variant = item.get("tube")
		var ring_v: Variant = item.get("ring")
		var tube_ok := tube_v != null and tube_v is Object and is_instance_valid(tube_v)
		var ring_ok := ring_v != null and ring_v is Object and is_instance_valid(ring_v)
		if not tube_ok or not ring_ok:
			# Partial item: free whichever half survived so nothing leaks.
			if tube_ok:
				(tube_v as Node).queue_free()
			if ring_ok:
				(ring_v as Node).queue_free()
			continue
		var tube: MeshInstance3D = tube_v
		var ring: MeshInstance3D = ring_v
		if tube.get_parent() != self:
			if tube.get_parent() != null:
				tube.get_parent().remove_child(tube)
			add_child(tube)
		if ring.get_parent() != self:
			if ring.get_parent() != null:
				ring.get_parent().remove_child(ring)
			add_child(ring)
		tube.mesh = _ability_cyl_cache
		ring.mesh = _ability_ring_cache
		item["active"] = false
		return item
	var fresh := _new_ability_item()
	add_child(fresh["tube"])
	add_child(fresh["ring"])
	return fresh


func _release_ability_item(item: Dictionary) -> void:
	if not bool(item.get("active", false)):
		return
	item["active"] = false
	item["tween"] = null
	var tube_v: Variant = item.get("tube")
	var ring_v: Variant = item.get("ring")
	var tube_ok := tube_v != null and tube_v is Object and is_instance_valid(tube_v)
	var ring_ok := ring_v != null and ring_v is Object and is_instance_valid(ring_v)
	if not tube_ok or not ring_ok:
		if tube_ok:
			(tube_v as Node).queue_free()
		if ring_ok:
			(ring_v as Node).queue_free()
		return
	(tube_v as MeshInstance3D).visible = false
	(ring_v as MeshInstance3D).visible = false
	_ability_pool.append(item)
	while _ability_pool.size() > ABILITY_POOL_CAP:
		var old_item: Dictionary = _ability_pool.pop_front()
		var old_tube_v: Variant = old_item.get("tube")
		if old_tube_v != null and old_tube_v is Object and is_instance_valid(old_tube_v):
			(old_tube_v as Node).queue_free()
		var old_ring_v: Variant = old_item.get("ring")
		if old_ring_v != null and old_ring_v is Object and is_instance_valid(old_ring_v):
			(old_ring_v as Node).queue_free()


func spawn_ability_cylinder(pos: Vector3, color: Color, radius := 1.8, height := 2.4, duration := 0.55) -> void:
	if SettingsManager == null or not bool(SettingsManager.get_setting("effects")):
		return
	if not is_inside_tree():
		return
	var item := _acquire_ability_item()
	var tube: MeshInstance3D = item["tube"]
	var ring: MeshInstance3D = item["ring"]
	var shader_mat: ShaderMaterial = item["shader_mat"]
	var flat_mat: StandardMaterial3D = item["flat_mat"]
	var ring_mat: StandardMaterial3D = item["ring_mat"]
	var old_tw: Variant = item.get("tween")
	if old_tw != null and old_tw is Tween and (old_tw as Tween).is_valid():
		(old_tw as Tween).kill()
	item["active"] = true
	if _effects_allowed():
		shader_mat.set_shader_parameter("glow_color", Color(color.r, color.g, color.b, 0.85))
		shader_mat.set_shader_parameter("fade", 1.0)
		shader_mat.set_shader_parameter("energy", 1.8)
		tube.material_override = shader_mat
	else:
		flat_mat.albedo_color = Color(color.r, color.g, color.b, 0.5)
		tube.material_override = flat_mat
	ring_mat.albedo_color = Color(color.r, color.g, color.b, 0.75)
	tube.visible = true
	ring.visible = true
	tube.global_position = pos + Vector3.UP * height * 0.5
	tube.scale = Vector3(0.35, height * 0.35, 0.35)
	ring.global_position = pos + Vector3.UP * 0.08
	ring.scale = Vector3(0.35, 0.35, 0.35)
	var tw := tube.create_tween()
	item["tween"] = tw
	tw.set_parallel(true)
	tw.tween_property(tube, "scale", Vector3(radius, height, radius), duration).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_OUT)
	tw.tween_property(ring, "scale", Vector3(radius, radius, radius), duration).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_OUT)
	if _effects_allowed():
		tw.tween_property(shader_mat, "shader_parameter/fade", 0.0, duration).set_trans(Tween.TRANS_QUAD).set_ease(Tween.EASE_IN)
	else:
		tw.tween_property(flat_mat, "albedo_color:a", 0.0, duration)
	tw.tween_property(ring_mat, "albedo_color:a", 0.0, duration)
	tw.chain()
	tw.tween_callback(_release_ability_item.bind(item))
	# Cool rising sparks spiral flavour around the cylinder shell, scaled by
	# quality (none on POTATO, few on LOW, full burst on MEDIUM/HIGH).
	var preset := int(SettingsManager.get_setting("graphics_preset")) if SettingsManager != null else SettingsManager.PRESET_HIGH
	var p_amount := 0
	if preset == SettingsManager.PRESET_HIGH:
		p_amount = 22
	elif preset == SettingsManager.PRESET_MEDIUM:
		p_amount = 14
	elif preset == SettingsManager.PRESET_LOW:
		p_amount = 6
	if p_amount > 0:
		spawn_burst(pos + Vector3.UP * height * 0.45, Color(color.r, color.g, color.b, 0.95), p_amount, 2.2, Vector3.UP)
