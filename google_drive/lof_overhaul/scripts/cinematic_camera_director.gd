extends Node
## Cinematic follow camera for spectator mode and the main-menu live
## background. Instead of a plain rolling orbit around the map centre, it
## follows individual players: a focus player is picked from the densest
## action, then a sequence of shots (low chase, side dolly, crane, close
## orbit, wide hero) tracks them with damped blends between shots and a
## velocity lead so the look target anticipates movement. Shots and focus
## switches are timed, everything is smoothed (no hard cuts), and reduced
## motion collapses it to one calm wide following shot.
##
## The owner (Arena) passes the live player list every frame; this node only
## ever moves its registered Camera3D.

const MobileUX := preload("res://scripts/mobile_ux.gd")

const SHOT_CHASE := 0
const SHOT_DOLLY := 1
const SHOT_CRANE := 2
const SHOT_CLOSE := 3
const SHOT_WIDE := 4
const SHOT_COUNT := 5

const FOCUS_MIN_TIME := 7.0
const FOCUS_MAX_TIME := 12.0
const SHOT_MIN_TIME := 4.5
const SHOT_MAX_TIME := 7.5

var _camera: Camera3D = null
var _base_fov := 60.0
var _focus: Node3D = null
var _focus_elapsed := 0.0
var _focus_duration := 9.0
var _shot := SHOT_CHASE
var _shot_elapsed := 0.0
var _shot_duration := 6.0
var _orbit_theta := 0.0
var _smooth_pos := Vector3.ZERO
var _smooth_look := Vector3.ZERO
var _initialized := false
var _time := 0.0
var _rng := RandomNumberGenerator.new()


func _ready() -> void:
	_rng.randomize()


## Register the camera to drive. Its current transform seeds the smoothing so
## the first cinematic frame blends instead of snapping.
func attach_camera(camera: Camera3D) -> void:
	_camera = camera
	if camera != null:
		_base_fov = camera.fov
		reset(true)


## Restart the shot/focus cycle, blending from wherever the camera is now.
func reset(keep_position := false) -> void:
	_focus = null
	_focus_elapsed = 0.0
	_shot = SHOT_CHASE
	_shot_elapsed = 0.0
	_shot_duration = _rng.randf_range(SHOT_MIN_TIME, SHOT_MAX_TIME)
	_focus_duration = _rng.randf_range(FOCUS_MIN_TIME, FOCUS_MAX_TIME)
	if _camera != null and keep_position:
		_smooth_pos = _camera.global_position
		_smooth_look = _camera.global_transform.origin - _camera.global_transform.basis.z * 6.0
		_initialized = true
	elif not keep_position:
		_initialized = false


## Advance the cinematic shot. `players` is the arena's live player list,
## `fallback_target` is used when nobody is alive (empty arena between
## rounds), and `indoor` clamps distances for hide-and-seek interiors.
func update_cinematic(delta: float, players: Array, fallback_target: Vector3, indoor: bool) -> void:
	if _camera == null or not is_instance_valid(_camera) or delta <= 0.0:
		return
	_time += delta
	var reduced := MobileUX.should_reduce_motion()
	var alive: Array[Node3D] = []
	for p in players:
		var n := p as Node3D
		if n != null and is_instance_valid(n) and n.visible and bool(n.get("is_alive")):
			alive.append(n)

	_update_focus(delta, alive, reduced)
	_update_shot(delta, reduced)

	var desired_pos: Vector3
	var desired_look: Vector3
	var desired_fov := _base_fov
	if _focus != null and is_instance_valid(_focus):
		var base := _focus.global_position
		var vel := Vector3.ZERO
		if _focus is CharacterBody3D:
			vel = (_focus as CharacterBody3D).velocity
		vel.y = 0.0
		var facing := _facing_of(_focus, vel)
		var side := Vector3(-facing.z, 0.0, facing.x)
		desired_look = base + Vector3.UP * 1.25 + vel * 0.30
		# Cap the velocity lead so a launched player does not whip the camera.
		var lead := desired_look - (base + Vector3.UP * 1.25)
		if lead.length() > 2.2:
			desired_look = base + Vector3.UP * 1.25 + lead.normalized() * 2.2
		var dist_scale := 0.55 if indoor else 1.0
		match _shot:
			SHOT_CHASE:
				desired_pos = base - facing * (8.5 * dist_scale) + side * 1.6 + Vector3.UP * 2.3
				desired_fov = _base_fov + 4.0
			SHOT_DOLLY:
				var drift := sin(_shot_elapsed * 0.55) * 2.2
				desired_pos = base + side * (7.5 * dist_scale) + facing * drift + Vector3.UP * 2.9
				desired_fov = _base_fov
			SHOT_CRANE:
				var rise := 4.5 + sin(_shot_elapsed * 0.45) * 2.4
				desired_pos = base - facing * (6.0 * dist_scale) + side * (6.5 * dist_scale) + Vector3.UP * rise
				desired_fov = _base_fov + 2.0
			SHOT_CLOSE:
				if not reduced:
					_orbit_theta += delta * 0.22
				desired_pos = base + Vector3(sin(_orbit_theta), 0.0, cos(_orbit_theta)) * (5.5 * dist_scale) + Vector3.UP * 1.9
				desired_fov = _base_fov - 3.0
			SHOT_WIDE:
				if not reduced:
					_orbit_theta += delta * 0.07
				desired_pos = base + Vector3(sin(_orbit_theta), 0.0, cos(_orbit_theta)) * (12.5 * dist_scale) + Vector3.UP * 6.5
				desired_fov = _base_fov + 6.0
		if indoor:
			desired_pos.y = minf(desired_pos.y, base.y + 3.4)
	else:
		# Nobody alive: slow crane around the map framing target.
		_orbit_theta += delta * (0.05 if reduced else 0.11)
		desired_pos = fallback_target + Vector3(sin(_orbit_theta), 0.0, cos(_orbit_theta)) * 22.0 + Vector3.UP * (11.0 + sin(_time * 0.16) * 2.0)
		desired_look = fallback_target + Vector3.UP * 0.5
		desired_fov = _base_fov + 6.0

	if not _initialized:
		_smooth_pos = desired_pos
		_smooth_look = desired_look
		_initialized = true
	var pos_rate := 2.6 if _shot_elapsed < 0.9 else 4.2
	var look_rate := 5.5
	_smooth_pos = _smooth_pos.lerp(desired_pos, 1.0 - exp(-pos_rate * delta))
	_smooth_look = _smooth_look.lerp(desired_look, 1.0 - exp(-look_rate * delta))
	_camera.global_position = _smooth_pos
	if reduced:
		_camera.fov = lerpf(_camera.fov, _base_fov + 6.0, 1.0 - exp(-2.0 * delta))
	else:
		_camera.fov = lerpf(_camera.fov, desired_fov, 1.0 - exp(-2.0 * delta))
	var to_look := _smooth_look - _smooth_pos
	if to_look.length_squared() > 0.0001 and absf(to_look.normalized().dot(Vector3.UP)) < 0.98:
		_camera.look_at(_smooth_look, Vector3.UP)


func _update_focus(delta: float, alive: Array[Node3D], reduced: bool) -> void:
	_focus_elapsed += delta
	if _focus != null and is_instance_valid(_focus) and alive.has(_focus) and _focus_elapsed < _focus_duration:
		return
	_focus = _pick_focus(alive, reduced)
	_focus_elapsed = 0.0
	_focus_duration = _rng.randf_range(FOCUS_MIN_TIME, FOCUS_MAX_TIME) * (1.6 if reduced else 1.0)
	if _focus != null:
		# Start close-orbit math from the camera's current bearing so a focus
		# switch never swings the shot around the world.
		var to_cam := _camera.global_position - _focus.global_position
		_orbit_theta = atan2(to_cam.x, to_cam.z)


## The player worth watching: most neighbours nearby (the brawl), moving
## fast, with a little randomness among the top candidates.
func _pick_focus(alive: Array[Node3D], reduced: bool) -> Node3D:
	if alive.is_empty():
		return null
	if reduced:
		return alive[_rng.randi_range(0, alive.size() - 1)]
	var scored: Array = []
	for p in alive:
		var neighbours := 0
		for q in alive:
			if q != p and p.global_position.distance_squared_to(q.global_position) < 49.0:
				neighbours += 1
		var speed := 0.0
		if p is CharacterBody3D:
			speed = Vector2((p as CharacterBody3D).velocity.x, (p as CharacterBody3D).velocity.z).length()
		scored.append([neighbours * 2.0 + clampf(speed * 0.15, 0.0, 1.5) + _rng.randf() * 0.8, p])
	scored.sort_custom(func(a: Array, b: Array) -> bool: return float(a[0]) > float(b[0]))
	var pool := mini(scored.size(), 3)
	return scored[_rng.randi_range(0, pool - 1)][1] as Node3D


func _update_shot(delta: float, reduced: bool) -> void:
	_shot_elapsed += delta
	if reduced:
		_shot = SHOT_WIDE
		return
	if _shot_elapsed >= _shot_duration:
		_shot_elapsed = 0.0
		_shot_duration = _rng.randf_range(SHOT_MIN_TIME, SHOT_MAX_TIME)
		_shot = _rng.randi_range(0, SHOT_COUNT - 1)
		var to_cam := Vector3.ZERO
		if _focus != null and is_instance_valid(_focus) and _camera != null:
			to_cam = _camera.global_position - _focus.global_position
			_orbit_theta = atan2(to_cam.x, to_cam.z)


func _facing_of(player: Node3D, vel: Vector3) -> Vector3:
	var yaw_val: Variant = player.get("facing_yaw")
	if yaw_val != null:
		var f := Vector3(-sin(float(yaw_val)), 0.0, -cos(float(yaw_val)))
		if f.length_squared() > 0.0001:
			return f.normalized()
	if vel.length_squared() > 0.04:
		return vel.normalized()
	var basis_z := player.global_transform.basis.z
	basis_z.y = 0.0
	if basis_z.length_squared() > 0.0001:
		return -basis_z.normalized()
	return Vector3.FORWARD
