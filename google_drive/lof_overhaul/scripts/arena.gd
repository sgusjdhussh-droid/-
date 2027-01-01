extends Node3D
## Arena shell: builds the selected map (see map_builder.gd), the sky / light, the HUD and
## wires up the round manager. The map is chosen by the match configuration
## (GameManager.get_match_config()): 5 floating arenas and 2 houses for hide and seek.

const GameConstants := preload("res://scripts/game_constants.gd")
const Scenery := preload("res://scripts/scenery.gd")
const MapBuilder := preload("res://scripts/map_builder.gd")
const TimeOfDayController := preload("res://scripts/time_of_day_controller.gd")
const AmbientAtmosphere := preload("res://scripts/ambient_atmosphere.gd")
const HUDScene := preload("res://scenes/ui/gameplay_hud.tscn")
const CinematicDirector := preload("res://scripts/cinematic_camera_director.gd")
const ArenaEffects := preload("res://scripts/arena_effects.gd")

@onready var round_manager: Node = $RoundManager
@onready var players_root: Node3D = $Players
@onready var obstacles_root: Node3D = $Obstacles
@onready var decor_root: Node3D = $Decor
@onready var overview_camera: Camera3D = $Spectator_Camera

var map_id := 0
var map_info: Dictionary = {}
var hud: CanvasLayer = null
var sun: DirectionalLight3D = null
var env: Environment = null
var time_of_day: Node3D = null
var atmosphere: Node3D = null
var _poof: CPUParticles3D = null
var _splash: CPUParticles3D = null
var _confetti: CPUParticles3D = null
var _spectating := false
var _cine: Node = null
var _overview_target := Vector3.ZERO
var _planned_spawns: Array[Vector3] = []
## Pooled splash effects (see player_controller burst pools): created once,
## hidden when idle, capped so a busy water edge cannot grow them forever.
var _splash_burst_pool: Array = []
var _splash_sprite_pool: Array = []
var _flash_pool: Array = []
var effects: Node3D = null


func _ready() -> void:
	# Arena-scoped pool for player bursts/shockwaves: its lifetime matches this
	# match, so release callbacks survive player removal and arenas never share
	# effect nodes or caches.
	effects = ArenaEffects.new()
	effects.name = "Effects"
	effects.top_level = true
	add_child(effects)
	var cfg: Dictionary = GameManager.get_match_config()
	var mode := int(cfg.get("mode", GameConstants.MODE_FFA))
	map_id = int(cfg.get("map", 0))
	var allowed: Array = GameConstants.maps_for_mode(mode)
	if not allowed.has(map_id):
		map_id = int(allowed[0])
	var shadows := bool(SettingsManager.get_setting("shadows"))
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	time_of_day = TimeOfDayController.new()
	time_of_day.name = "TimeOfDay"
	add_child(time_of_day)
	var scenery: Dictionary = time_of_day.setup(shadows, preset)
	sun = scenery["sun"]
	env = scenery["env"]
	map_info = MapBuilder.build(map_id, self)
	if int(map_info.get("kind", -1)) == 1:
		time_of_day.phase_changed.connect(_apply_indoor_lighting)
		_apply_indoor_lighting(true)
	atmosphere = AmbientAtmosphere.new()
	atmosphere.name = "AmbientAtmosphere"
	add_child(atmosphere)
	atmosphere.setup(map_info)
	if bool(SettingsManager.get_setting("effects")):
		_build_effects()

	hud = HUDScene.instantiate()
	add_child(hud)
	hud.bind(round_manager)
	round_manager.local_player_eliminated.connect(_on_local_eliminated)
	# Generated StaticBody collision is registered on the next physics step. Do
	# not place anybody before support rays can see the completed floor.
	await get_tree().physics_frame
	if not is_inside_tree():
		return
	round_manager.setup(self)
	_overview_target = map_info.get("cam_target", Vector3.ZERO) as Vector3
	overview_camera.global_position = _overview_target + Vector3(0, float(map_info.get("cam_height", 15.0)), float(map_info.get("cam_radius", 24.0)))
	overview_camera.look_at(_overview_target, Vector3.UP)
	# Cinematic follow director drives the spectator/menu camera (player
	# tracking shots instead of a plain rolling orbit around the centre).
	_cine = CinematicDirector.new()
	_cine.name = "CinematicCameraDirector"
	add_child(_cine)
	_cine.call("attach_camera", overview_camera)
	if bool(cfg.get("menu_background", false)):
		_spectating = true
		overview_camera.current = true
	SettingsManager.settings_changed.connect(_on_setting_changed)
	_apply_quality()


func _process(delta: float) -> void:
	if _spectating and _cine != null and is_instance_valid(_cine):
		var roster: Array = []
		if round_manager != null and round_manager.has_method("get"):
			var table: Dictionary = round_manager.get("players")
			roster.assign(table.values())
		if roster.is_empty():
			roster.assign(players_root.get_children())
		_cine.call("update_cinematic", delta, roster, _overview_target, is_house())


## Clear reservations before one initial population is placed. Respawns do not
## use this plan and therefore cannot disturb the deterministic opening layout.
func reset_spawn_plan() -> void:
	_planned_spawns.clear()


## Spawn point for the n-th player. Houses have two groups: 0 = hiders, 1 =
## seekers. When a lobby is larger than the authored list, interpolate around
## the whole route/ring instead of wrapping two players onto the same point.
func get_spawn_point(index: int, group := 0, group_total := 0) -> Vector3:
	var list: Array = map_info.get("spawns", [])
	if map_info.has("spawn_groups"):
		var groups: Array = map_info["spawn_groups"]
		list = groups[clampi(group, 0, groups.size() - 1)]
	if list.is_empty():
		return _reserve_safe_spawn(Vector3.ZERO, group_total > 0)
	var candidate := interpolate_spawn(list, index, group_total)
	return _reserve_safe_spawn(candidate, group_total > 0)


static func interpolate_spawn(list: Array, index: int, group_total: int) -> Vector3:
	if list.is_empty():
		return Vector3.ZERO
	if group_total <= 0:
		return list[index % list.size()]
	var total := maxi(1, group_total)
	var scaled := float(index) * float(list.size()) / float(total)
	var first := posmod(int(floor(scaled)), list.size())
	var next := (first + 1) % list.size()
	var candidate: Vector3 = list[first]
	if group_total > list.size():
		candidate = candidate.lerp(list[next], scaled - floor(scaled))
	return candidate


func _reserve_safe_spawn(candidate: Vector3, reserve: bool) -> Vector3:
	var attempts: Array[Vector3] = [candidate]
	if is_house():
		# Indoor recovery must stay in the candidate's own room. Scaling toward
		# world origin used to walk through partition walls and could eventually
		# return (0, 0, 0), which is a wall intersection in several houses. A local
		# 4x4 lattice gives crowded seeker teams enough separated, clear roots while
		# remaining well inside the room boundary.
		var nearest_center := candidate
		var nearest_distance := INF
		for room_value in map_info.get("rooms", []):
			var room: Dictionary = room_value
			var center: Vector3 = room.get("center", candidate)
			var distance := Vector2(candidate.x - center.x, candidate.z - center.z).length_squared()
			if distance < nearest_distance:
				nearest_distance = distance
				nearest_center = center
		var spacing := maxf(GameConstants.SPAWN_MIN_SEPARATION + 0.12,
			minf(float(map_info.get("room_width", 8.0)), float(map_info.get("room_depth", 8.0))) * 0.18)
		for row in 4:
			for col in 4:
				attempts.append(Vector3(nearest_center.x + (float(col) - 1.5) * spacing,
					candidate.y, nearest_center.z + (float(row) - 1.5) * spacing))
	else:
		for scale in [0.82, 0.64, 0.48, 0.32, 0.16, 0.0]:
			attempts.append(Vector3(candidate.x * float(scale), candidate.y, candidate.z * float(scale)))
		var angle0 := atan2(candidate.z, candidate.x)
		for ring in [2.2, 3.5, 4.8, 6.1]:
			for step in 12:
				var a := angle0 + float(step) * TAU / 12.0
				attempts.append(Vector3(cos(a) * float(ring), candidate.y, sin(a) * float(ring)))
	var fallback := candidate
	var has_clear_fallback := false
	for raw in attempts:
		var projected := _project_to_stable_support(raw)
		if projected == Vector3.INF:
			continue
		# Never remember an obstructed point as fallback. Separation may be relaxed
		# only after every attempt, but support, room collision and hazards may not.
		if not _spawn_volume_is_clear(projected) or _spawn_overlaps_hazard(projected):
			continue
		if not has_clear_fallback:
			fallback = projected
			has_clear_fallback = true
		if not _spawn_is_separated(projected):
			continue
		if reserve:
			_planned_spawns.append(projected)
		return projected
	fallback.y = maxf(fallback.y, GameConstants.SPAWN_SUPPORT_CLEARANCE)
	if reserve:
		_planned_spawns.append(fallback)
	return fallback


func _project_to_stable_support(candidate: Vector3) -> Vector3:
	var world := get_world_3d()
	if world == null:
		return Vector3(candidate.x, maxf(candidate.y, GameConstants.SPAWN_SUPPORT_CLEARANCE), candidate.z)
	# Probe from just above the authored root, never from above the building.
	# The old +8 m ray entered sealed hide-and-seek rooms through their roof and
	# selected the ceiling as the first "floor", placing players on top. Authored
	# roots are about 0.6 m above their intended support, so 0.75 m leaves ample
	# tolerance while remaining safely below every 5 m ceiling.
	var local_from := Vector3(candidate.x, candidate.y + 0.75, candidate.z)
	var from := to_global(local_from)
	var to := to_global(Vector3(candidate.x, GameConstants.FALL_Y + 1.0, candidate.z))
	var query := PhysicsRayQueryParameters3D.create(from, to, GameConstants.LAYER_WORLD)
	query.collide_with_areas = false
	var hit := world.direct_space_state.intersect_ray(query)
	if hit.is_empty():
		return Vector3.INF
	var support: Object = hit.get("collider")
	if support is Node and not _support_is_stable(support as Node):
		return Vector3.INF
	var point: Vector3 = hit["position"]
	# A final height contract protects future indoor maps even if their ceiling
	# changes: support may be below an authored root, never materially above it.
	var local_point := to_local(point)
	if local_point.y > candidate.y + 0.20:
		return Vector3.INF
	local_point.y += GameConstants.SPAWN_SUPPORT_CLEARANCE
	return local_point


func _support_is_stable(support: Node) -> bool:
	var node: Node = support
	while node != null and node != self:
		if node.is_in_group("arena_crumble_tiles") or node.is_in_group("obstacles") or node.is_in_group("spawn_hazards") or node.is_in_group("spawn_blocking_overhead"):
			return false
		node = node.get_parent()
	return true


func _spawn_volume_is_clear(candidate: Vector3) -> bool:
	var world := get_world_3d()
	if world == null:
		return true
	var capsule := CapsuleShape3D.new()
	capsule.radius = 0.42
	capsule.height = 1.9
	var query := PhysicsShapeQueryParameters3D.new()
	query.shape = capsule
	query.transform = Transform3D(Basis.IDENTITY, candidate + Vector3.UP * 0.95)
	query.collision_mask = GameConstants.LAYER_WORLD
	query.collide_with_areas = false
	return world.direct_space_state.intersect_shape(query, 1).is_empty()


func _spawn_is_separated(candidate: Vector3) -> bool:
	for other in _planned_spawns:
		if Vector2(candidate.x - other.x, candidate.z - other.z).length() < GameConstants.SPAWN_MIN_SEPARATION:
			return false
	return true


func _spawn_overlaps_hazard(candidate: Vector3) -> bool:
	for hazard in get_tree().get_nodes_in_group("spawn_hazards"):
		if not hazard is Node3D or not is_instance_valid(hazard):
			continue
		var radius := float(hazard.get_meta("spawn_clearance", GameConstants.SPAWN_HAZARD_CLEARANCE))
		var hp := (hazard as Node3D).global_position
		if Vector2(candidate.x - hp.x, candidate.z - hp.z).length() < radius:
			return true
	return false


func get_spawn_facing(spawn: Vector3) -> Vector3:
	var race: Dictionary = map_info.get("race", {})
	var waypoints: Array = race.get("waypoints", [])
	if waypoints.is_empty():
		var parkour: Dictionary = map_info.get("trampoline", {})
		waypoints = parkour.get("waypoints", [])
	# Start facing the first objective ahead, not always waypoint zero: the
	# trampoline route starts at the hub and players spawn around that hub.
	for waypoint in waypoints:
		var direction: Vector3 = (waypoint as Vector3) - spawn
		direction.y = 0.0
		if direction.length_squared() > 0.001 and float(waypoint.z) > spawn.z + 1.0:
			return direction.normalized()
	if not waypoints.is_empty():
		var direction: Vector3 = (waypoints[waypoints.size() - 1] as Vector3) - spawn
		direction.y = 0.0
		if direction.length_squared() > 0.001:
			return direction.normalized()
	var inward := Vector3(-spawn.x, 0.0, -spawn.z)
	return inward.normalized() if inward.length_squared() > 0.001 else Vector3(0, 0, -1)


func is_house() -> bool:
	return int(map_info.get("kind", 0)) == 1


func is_trampoline_arena() -> bool:
	return int(map_info.get("kind", 0)) == 2


# ---------------------------------------------------------------------------
# Effects

func _build_effects() -> void:
	_poof = _make_burst(18, 0.7, Color(1, 1, 1), 2.0, 5.0)
	add_child(_poof)
	_splash = _make_burst(40, 1.0, Color(0.35, 0.7, 1.0), 1.5, 4.5)
	_splash.gravity = Vector3(0, -9, 0)
	add_child(_splash)

	_confetti = CPUParticles3D.new()
	_confetti.emitting = false
	_confetti.one_shot = true
	_confetti.amount = 12 if bool(SettingsManager.get_setting("reduced_motion")) else 60
	_confetti.lifetime = 2.2
	_confetti.explosiveness = 0.9
	_confetti.spread = 70.0
	_confetti.direction = Vector3(0, 1, 0)
	_confetti.initial_velocity_min = 5.0
	_confetti.initial_velocity_max = 9.0
	_confetti.gravity = Vector3(0, -4, 0)
	_confetti.scale_amount_min = 0.5
	_confetti.scale_amount_max = 1.0
	_confetti.angular_velocity_min = -360.0
	_confetti.angular_velocity_max = 360.0
	var cm := BoxMesh.new()
	cm.size = Vector3(0.18, 0.04, 0.12)
	var cmat := StandardMaterial3D.new()
	cmat.vertex_color_use_as_albedo = true
	cmat.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	cm.material = cmat
	_confetti.mesh = cm
	var grad := Gradient.new()
	grad.set_color(0, Color(1.0, 0.85, 0.12))
	grad.set_color(1, Color(0.2, 0.85, 0.95))
	grad.add_point(0.33, Color(1.0, 0.42, 0.72))
	grad.add_point(0.66, Color(0.45, 0.9, 0.3))
	_confetti.color_initial_ramp = grad
	add_child(_confetti)


func _make_burst(amount: int, lifetime: float, color: Color, vmin: float, vmax: float) -> CPUParticles3D:
	var p := CPUParticles3D.new()
	p.emitting = false
	p.one_shot = true
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	if preset == SettingsManager.PRESET_POTATO:
		p.amount = maxi(1, int(amount / 4))
	elif preset == SettingsManager.PRESET_LOW:
		p.amount = maxi(1, int(amount / 2))
	else:
		p.amount = amount
	if bool(SettingsManager.get_setting("reduced_motion")):
		p.amount = maxi(1, int(p.amount * 0.5))
	p.lifetime = lifetime
	p.explosiveness = 1.0
	p.spread = 180.0
	p.initial_velocity_min = vmin
	p.initial_velocity_max = vmax
	p.gravity = Vector3(0, -2, 0)
	p.scale_amount_min = 0.6
	p.scale_amount_max = 1.4
	var pm := SphereMesh.new()
	pm.radius = 0.16
	pm.height = 0.32
	pm.radial_segments = Scenery.detail_segments(8)
	pm.rings = Scenery.detail_rings(4)
	pm.material = Scenery.mat(color, 1.0, true)
	p.mesh = pm
	return p


# ---------------------------------------------------------------------------
# Effects API (used by round_manager)

## Water splash where a fallen player hits the pool.
func spawn_hazard_burst(pos: Vector3) -> void:
	if not bool(SettingsManager.get_setting("effects")):
		return
	var burst: CPUParticles3D = null
	while not _splash_burst_pool.is_empty():
		var cand: CPUParticles3D = _splash_burst_pool.pop_back()
		if is_instance_valid(cand):
			burst = cand
			break
	if burst == null:
		burst = _make_burst(34, 1.1, Color(0.72, 0.92, 1.0), 4.0, 9.0)
		add_child(burst)
	burst.gravity = Vector3(0, -9.0, 0)
	burst.visible = true
	burst.global_position = Vector3(pos.x, GameConstants.FALL_Y - 0.2, pos.z)
	burst.restart()
	get_tree().create_timer(1.6).timeout.connect(Callable(self, "_release_splash").bind(burst, _splash_burst_pool))
	_spawn_hazard_sprites(Vector3(pos.x, GameConstants.FALL_Y - 0.1, pos.z))


func _release_splash(p: CPUParticles3D, pool: Array) -> void:
	if p == null or not is_instance_valid(p):
		return
	p.emitting = false
	p.visible = false
	pool.append(p)
	while pool.size() > 8:
		var old: CPUParticles3D = pool.pop_front()
		if is_instance_valid(old):
			old.queue_free()


## Bright splash sprites + a short light flash where someone touches the water.
func _spawn_hazard_sprites(at: Vector3) -> void:
	var p: CPUParticles3D = null
	while not _splash_sprite_pool.is_empty():
		var cand: CPUParticles3D = _splash_sprite_pool.pop_back()
		if is_instance_valid(cand):
			p = cand
			break
	if p == null:
		var quad := QuadMesh.new()
		quad.size = Vector2(1.0, 1.0)
		var tex_root := "res://assets/textures/realistic/"
		quad.material = Scenery.sprite_particle_mat(tex_root + "water_splash.png", false)
		var fade := Gradient.new()
		fade.set_color(0, Color(1, 1, 1, 1))
		fade.set_color(1, Color(1, 1, 1, 0))
		p = CPUParticles3D.new()
		p.emitting = false
		p.one_shot = true
		p.explosiveness = 1.0
		p.amount = 36
		p.lifetime = 1.3
		p.mesh = quad
		p.direction = Vector3.UP
		p.spread = 55.0
		p.initial_velocity_min = 5.0
		p.initial_velocity_max = 13.0
		p.gravity = Vector3(0, -12.0, 0)
		p.scale_amount_min = 0.8
		p.scale_amount_max = 2.2
		p.color_ramp = fade
		add_child(p)
	p.color = Color(0.82, 0.95, 1.0)
	p.visible = true
	p.global_position = at
	p.restart()
	get_tree().create_timer(1.8).timeout.connect(Callable(self, "_release_splash").bind(p, _splash_sprite_pool))
	var flash: OmniLight3D = null
	while not _flash_pool.is_empty():
		var fcand: OmniLight3D = _flash_pool.pop_back()
		if is_instance_valid(fcand):
			flash = fcand
			break
	if flash == null:
		flash = OmniLight3D.new()
		flash.light_color = Color(0.55, 0.80, 1.0)
		flash.omni_range = 14.0
		add_child(flash)
	var old_tw_v: Variant = flash.get_meta("tw") if flash.has_meta("tw") else null
	if old_tw_v != null and old_tw_v is Tween and (old_tw_v as Tween).is_valid():
		(old_tw_v as Tween).kill()
	flash.visible = true
	flash.light_energy = 4.0
	flash.global_position = at + Vector3(0, 2.0, 0)
	var tw := create_tween()
	flash.set_meta("tw", tw)
	tw.tween_property(flash, "light_energy", 0.0, 0.5)
	tw.tween_callback(Callable(self, "_release_flash").bind(flash))


func _release_flash(flash: OmniLight3D) -> void:
	if flash == null or not is_instance_valid(flash):
		return
	flash.visible = false
	_flash_pool.append(flash)
	while _flash_pool.size() > 6:
		var old: OmniLight3D = _flash_pool.pop_front()
		if is_instance_valid(old):
			old.queue_free()


func spawn_poof(pos: Vector3) -> void:
	if _poof == null or not bool(SettingsManager.get_setting("effects")):
		return
	_poof.global_position = pos
	_poof.restart()


func spawn_splash(pos: Vector3) -> void:
	if _splash == null or not bool(SettingsManager.get_setting("effects")):
		return
	_splash.global_position = pos
	_splash.restart()


func celebrate_at(pos: Vector3) -> void:
	if _confetti == null or not bool(SettingsManager.get_setting("effects")):
		return
	_confetti.global_position = pos + Vector3(0, 1.5, 0)
	_confetti.restart()


# ---------------------------------------------------------------------------
# Spectator + quality

func _on_local_eliminated() -> void:
	_spectating = true
	overview_camera.current = true
	if _cine != null and is_instance_valid(_cine):
		# Blend from the player's own camera into the first tracking shot.
		_cine.call("reset", true)


func _on_setting_changed(key: String, _value: Variant) -> void:
	if key == "effects" and bool(SettingsManager.get_setting("effects")) and _poof == null:
		_build_effects() # Create once if effects are enabled mid-round.
	if key in ["shadows", "effects", "graphics_preset", "render_scale", "msaa"]:
		_apply_quality()


func _apply_quality() -> void:
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	if atmosphere != null and atmosphere.has_method("apply_quality"):
		atmosphere.apply_quality()
	if sun != null:
		sun.shadow_enabled = bool(SettingsManager.get_setting("shadows"))
		sun.light_energy = Scenery.key_light_energy(preset)
	if env != null:
		var effects := bool(SettingsManager.get_setting("effects"))
		env.adjustment_enabled = preset != SettingsManager.PRESET_POTATO
		env.fog_enabled = effects and preset == SettingsManager.PRESET_HIGH and int(map_info.get("kind", -1)) != 1
		env.glow_enabled = effects and preset == SettingsManager.PRESET_HIGH and int(map_info.get("kind", -1)) != 1
		if env.glow_enabled:
			env.glow_intensity = Scenery.HIGH_GLOW_INTENSITY
			env.glow_bloom = Scenery.HIGH_GLOW_BLOOM
			env.glow_hdr_threshold = Scenery.HIGH_GLOW_THRESHOLD
	if int(map_info.get("kind", -1)) == 1 and time_of_day != null:
		_apply_indoor_lighting(true)


## A sealed room should not depend on outdoor skylight penetrating its roof.
## Retain the local lamp pools and the geometry; set a controlled interior fill.
func _apply_indoor_lighting(is_day: bool) -> void:
	if env == null or int(map_info.get("kind", -1)) != 1:
		return
	env.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	env.ambient_light_color = Color("#fff1df")
	env.ambient_light_energy = 0.71
	env.fog_enabled = false
	env.glow_enabled = false
	if sun != null:
		sun.light_energy = 0.36
