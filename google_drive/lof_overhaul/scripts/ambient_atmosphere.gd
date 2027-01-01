extends Node3D
## Lightweight arena atmosphere: slow wind streaks, a few floating bubbles or
## embers, and quiet seamless wind/boil loops. This is decorative only; gameplay
## wind remains confined to the dedicated Wind Tunnel map.

const GameConstants := preload("res://scripts/game_constants.gd")
const Scenery := preload("res://scripts/scenery.gd")

var _outdoor := true
var _radius := 24.0
var _wind: CPUParticles3D
var _motes: CPUParticles3D
var _wind_audio: AudioStreamPlayer
var _bubble_audio: AudioStreamPlayer
var _clock := 0.0


func setup(map_info: Dictionary) -> void:
	_outdoor = int(map_info.get("kind", 0)) != 1
	_radius = clampf(float(map_info.get("cam_radius", 24.0)) * 0.72, 12.0, 42.0)
	_build_visuals()
	apply_quality()


func _process(delta: float) -> void:
	_clock += delta
	if _wind != null:
		# The changing yaw makes the air feel alive without applying force to players.
		_wind.rotation.y = sin(_clock * 0.075) * 0.32
	if _wind_audio != null:
		_wind_audio.volume_db = -30.0 + sin(_clock * 0.19) * 1.8


func _build_visuals() -> void:
	_wind = CPUParticles3D.new()
	_wind.name = "AirCurrentWisps"
	_wind.lifetime = 5.5
	_wind.preprocess = 5.5
	_wind.emission_shape = CPUParticles3D.EMISSION_SHAPE_BOX
	_wind.emission_box_extents = Vector3(_radius, 5.5, _radius)
	_wind.position.y = 6.0
	_wind.direction = Vector3(1.0, 0.05, 0.22).normalized()
	_wind.spread = 16.0
	_wind.initial_velocity_min = 3.2
	_wind.initial_velocity_max = 6.5
	_wind.gravity = Vector3(0.0, 0.04, 0.0)
	_wind.scale_amount_min = 0.6
	_wind.scale_amount_max = 1.7
	var wind_quad := QuadMesh.new()
	wind_quad.size = Vector2(1.8, 0.055)
	var wind_mat := StandardMaterial3D.new()
	wind_mat.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
	wind_mat.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
	wind_mat.blend_mode = BaseMaterial3D.BLEND_MODE_ADD
	wind_mat.billboard_mode = BaseMaterial3D.BILLBOARD_ENABLED
	wind_mat.billboard_keep_scale = true
	wind_mat.cull_mode = BaseMaterial3D.CULL_DISABLED
	wind_mat.vertex_color_use_as_albedo = true
	wind_mat.albedo_color = Color(0.72, 0.88, 1.0, 0.13)
	wind_quad.material = wind_mat
	_wind.mesh = wind_quad
	add_child(_wind)

	_motes = CPUParticles3D.new()
	_motes.name = "AmbientBubbles"
	_motes.lifetime = 6.0
	_motes.preprocess = 6.0
	_motes.emission_shape = CPUParticles3D.EMISSION_SHAPE_BOX
	_motes.emission_box_extents = Vector3(minf(_radius, 30.0), 2.5, minf(_radius, 30.0))
	_motes.position.y = 1.5 if _outdoor else 2.2
	_motes.direction = Vector3.UP
	_motes.spread = 34.0
	_motes.initial_velocity_min = 0.15
	_motes.initial_velocity_max = 0.75
	_motes.gravity = Vector3(0.08, 0.08, 0.03)
	_motes.scale_amount_min = 0.16
	_motes.scale_amount_max = 0.48
	var mote_quad := QuadMesh.new()
	mote_quad.size = Vector2(0.5, 0.5)
	var tex := "res://assets/textures/realistic/water_bubble.png"
	var mote_mat := Scenery.sprite_particle_mat(tex, false)
	mote_mat.albedo_color = Color(0.75, 0.93, 1.0, 0.42)
	mote_quad.material = mote_mat
	_motes.mesh = mote_quad
	add_child(_motes)


func apply_quality() -> void:
	if _wind == null or _motes == null:
		return
	var effects := bool(SettingsManager.get_setting("effects"))
	var preset := int(SettingsManager.get_setting("graphics_preset"))
	var potato := preset == SettingsManager.PRESET_POTATO
	_wind.emitting = effects and _outdoor and not potato
	_motes.emitting = effects and not potato
	if preset == SettingsManager.PRESET_HIGH:
		_wind.amount = 18
		_motes.amount = 20 if _outdoor else 8
	elif preset == SettingsManager.PRESET_MEDIUM:
		_wind.amount = 12
		_motes.amount = 13 if _outdoor else 6
	else:
		_wind.amount = 6
		_motes.amount = 7 if _outdoor else 4
