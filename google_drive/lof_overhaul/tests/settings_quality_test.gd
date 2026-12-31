extends Node
const Scenery := preload("res://scripts/scenery.gd")
var failures := 0
func check(ok: bool, label: String) -> void:
	if not ok:
		failures += 1
		print("[QUALITY] FAIL ", label)
	else:
		print("[QUALITY] PASS ", label)
func _ready() -> void:
	var saved: Dictionary = SettingsManager.settings.duplicate(true)
	SettingsManager.apply_preset(SettingsManager.PRESET_HIGH)
	check(get_tree().root.msaa_3d == Viewport.MSAA_4X, "high preset applies 4x MSAA immediately")
	SettingsManager.apply_preset(SettingsManager.PRESET_LOW)
	check(get_tree().root.msaa_3d == Viewport.MSAA_DISABLED, "low preset disables MSAA")
	check(is_equal_approx(get_tree().root.scaling_3d_scale, 0.65), "low preset renders at 65 percent per dimension")
	check(not bool(SettingsManager.get_setting("shadows")) and not bool(SettingsManager.get_setting("effects")), "low preset disables shadows and effects")
	SettingsManager.apply_preset(SettingsManager.PRESET_MEDIUM)
	check(is_equal_approx(get_tree().root.scaling_3d_scale, 0.85), "medium preset renders at 85 percent")
	check(get_tree().root.msaa_3d == Viewport.MSAA_2X, "medium preset uses 2x MSAA")
	var env := Environment.new()
	Scenery.configure_environment(env, SettingsManager.PRESET_MEDIUM)
	check(env.sky.sky_material is ShaderMaterial and env.sky.radiance_size == Sky.RADIANCE_SIZE_64,
		"medium preset uses the optimized dual-image sky")
	Scenery.configure_environment(env, SettingsManager.PRESET_HIGH)
	check(env.sky.sky_material is ShaderMaterial and env.sky.radiance_size == Sky.RADIANCE_SIZE_128,
		"high preset uses the same sky appearance at higher radiance resolution")
	check(env.tonemap_exposure <= 0.92 and env.adjustment_brightness <= 0.96
		and env.adjustment_saturation >= 1.08 and env.adjustment_saturation <= 1.16
		and env.adjustment_contrast >= 1.06 and env.adjustment_contrast <= 1.11,
		"high preset uses the punchy bounded colour grade (contrast and saturation up, brightness down)")
	check((env.sky.sky_material as ShaderMaterial).get_shader_parameter("use_images") > 0.5,
		"dual sky uses imported sun, cloud and star imagery")
	var holder := Node3D.new()
	add_child(holder)
	var built := Scenery.build_environment(holder, true, SettingsManager.PRESET_HIGH)
	var high_env: Environment = built["env"]
	check(high_env.glow_intensity <= 0.081 and high_env.glow_bloom <= 0.021 and high_env.glow_hdr_threshold >= 1.399,
		"high preset keeps glow subtle for eye comfort")
	holder.queue_free()
	# Onboarding flags survive "RESET TO DEFAULTS" so the quality picker cannot
	# return for a player who already chose a preset.
	SettingsManager.set_setting("quality_chosen", true, false)
	SettingsManager.set_setting("boot_complete", true, false)
	SettingsManager.set_setting("menu_map", 3, false)
	SettingsManager.reset_to_defaults()
	check(bool(SettingsManager.get_setting("quality_chosen")) and bool(SettingsManager.get_setting("boot_complete")),
		"reset keeps the onboarding and crash-guard flags")
	check(int(SettingsManager.get_setting("menu_map")) == 0, "reset restores the default menu map")
	SettingsManager.settings = saved
	SettingsManager.apply_all()
	SettingsManager.save_settings()
	print("[QUALITY] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)
