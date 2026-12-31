extends Node3D
## Owns the arena sky and key light. The world has one bright daytime sky:
## the night variant and its setting were removed.

signal phase_changed(is_day: bool)

const Scenery := preload("res://scripts/scenery.gd")

var env: Environment = null
var sun: DirectionalLight3D = null
var world_environment: WorldEnvironment = null
var is_day := true

var _graphics_preset := SettingsManager.PRESET_MEDIUM
var _shadows := true


func setup(shadows: bool, graphics_preset: int) -> Dictionary:
	_shadows = shadows
	_graphics_preset = graphics_preset
	var built := Scenery.build_environment(self, _shadows, _graphics_preset)
	world_environment = built["world_env"]
	env = built["env"]
	sun = built["sun"]
	if not SettingsManager.settings_changed.is_connected(_on_setting_changed):
		SettingsManager.settings_changed.connect(_on_setting_changed)
	return built


func set_graphics_preset(value: int) -> void:
	_graphics_preset = value
	_apply_phase()


func set_shadows(value: bool) -> void:
	_shadows = value
	if sun != null:
		sun.shadow_enabled = value


func _apply_phase() -> void:
	if env == null or sun == null:
		return
	Scenery.configure_environment(env, _graphics_preset)
	Scenery.configure_key_light(sun, _graphics_preset, _shadows)
	env.fog_light_color = Color(0.74, 0.88, 1.0)
	phase_changed.emit(true)


func _on_setting_changed(key: String, value: Variant) -> void:
	match key:
		"graphics_preset":
			set_graphics_preset(int(value))
		"shadows":
			set_shadows(bool(value))
