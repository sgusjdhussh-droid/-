extends Node3D
## Focused headless test for the Phase 2A character colour pipeline.
##
## Checks:
##  1. The neutral atlas really contains bright desaturated shell pixels and
##     separate purple accent pixels (the masks the shader relies on).
##  2. Every recolor material samples the neutral atlas, not the GLB's baked
##     yellow atlas.
##  3. All 10 body presets reach body_color and stay distinct.
##  4. Detail (screws/gaps), accent (gloves/boots) and body colours no longer
##     overwrite each other.
##  5. The defaults preserve Sunny Yellow + classic metal + toy purple.
##  6. HIGH / MEDIUM / LOW / POTATO keep the neutral atlas and body colour.
##
##   godot --headless --path . res://tests/character_color_pipeline_test.tscn

const CV := preload("res://scripts/character/contender_visuals.gd")
const GameConstants := preload("res://scripts/game_constants.gd")
const NEUTRAL_PATH := "res://assets/models/contender/contender_atlas.png"
const MODEL_PATH := "res://assets/models/contender/contender.glb"

var failures := 0


func check(ok: bool, label: String) -> void:
	if ok:
		print("[COLORPIPE] PASS  " + label)
	else:
		failures += 1
		print("[COLORPIPE] FAIL  " + label)


func _ready() -> void:
	# Safety net: a runtime error before quit must not leave a headless run alive.
	var watchdog := Timer.new()
	watchdog.wait_time = 90.0
	watchdog.one_shot = true
	watchdog.timeout.connect(_on_watchdog_timeout)
	add_child(watchdog)
	watchdog.start()
	call_deferred("_run")


func _on_watchdog_timeout() -> void:
	failures += 1
	print("[COLORPIPE] FAIL  watchdog timeout")
	get_tree().quit(1)


func _run() -> void:
	var saved: Dictionary = SettingsManager.settings.duplicate(true)
	_check_atlas()
	_check_shader_source()
	await _check_materials()
	SettingsManager.settings = saved
	SettingsManager.apply_all()
	SettingsManager.save_settings()
	print("[COLORPIPE] finished with %d failure(s)" % failures)
	get_tree().quit(1 if failures else 0)


## Source-level asset check: the neutral atlas must still have the shell and
## the purple accent islands on the same UV layout as the coloured source.
func _check_atlas() -> void:
	var img := Image.load_from_file(ProjectSettings.globalize_path(NEUTRAL_PATH))
	check(img != null, "neutral atlas loads from disk")
	if img == null:
		return
	var w := img.get_width()
	var h := img.get_height()
	var neutral := 0
	var accent := 0
	var sampled := 0
	# Sample every second pixel; the atlas is 512x512 and this keeps the test fast.
	for y in range(0, h, 2):
		for x in range(0, w, 2):
			var c := img.get_pixel(x, y)
			var maxc := maxf(c.r, maxf(c.g, c.b))
			var minc := minf(c.r, minf(c.g, c.b))
			var sat := (maxc - minc) / maxf(maxc, 0.0001)
			sampled += 1
			if maxc > 0.72 and sat < 0.08:
				neutral += 1
			if c.b - c.g > 0.14 and c.r - c.g > 0.05 and sat > 0.30:
				accent += 1
	check(float(neutral) / float(sampled) > 0.20,
		"bright neutral shell pixels cover more than 20% of the atlas")
	check(float(accent) / float(sampled) > 0.02,
		"purple accent pixels are present in the atlas")
	check(neutral > accent * 3, "shell is the dominant tintable region")


## Guards the exact pipeline pieces that future edits must not silently undo.
## This is the merged Design + Story contract: the Design paint/eye-mask shader
## keeps its neutral shell mask, paint texture and eye protection, while the
## Story accent channel is layered on top. accent_strength defaults to 0.0 so
## ordinary contenders keep the Design look (accent islands follow detail_color);
## only Story bosses switch accent_strength to 1.0 to get their authored accent.
func _check_shader_source() -> void:
	var code: String = CV.RECOLOR_SHADER
	check("uniform vec4 accent_color : source_color" in code,
		"recolor shader has a separate accent_color uniform")
	check("uniform float accent_strength = 0.0;" in code,
		"recolor shader has an accent strength defaulting off for Design contenders")
	check("uniform vec4 detail_color : source_color" in code,
		"recolor shader keeps detail_color for screws/gaps")
	check("vec3 accent_tint = accent_color.rgb * (0.62 + 0.38 * shade);" in code
		and "vec3 accent_base = mix(detail, accent_tint, clamp(accent_strength, 0.0, 1.0));" in code
		and "albedo = mix(albedo, accent_base, clamp(accent * detail_strength, 0.0, 1.0));" in code,
		"accent islands blend detail_color with accent_color via accent_strength")
	check("float shade = clamp(luminance / 0.92, 0.15, 1.15);" in code
		and "vec3 recolored = body_color.rgb * (0.45 + 0.75 * shade);" in code,
		"body tint uses the neutral atlas luminance as shading")
	check("smoothstep(0.84, 0.98, maxc)" in code
		and "* (1.0 - smoothstep(0.06, 0.18, saturation));" in code,
		"body mask matches the neutral atlas shell range")
	check("uniform sampler2D paint_texture : source_color, filter_linear_mipmap;" in code
		and "if (use_paint_texture) {" in code
		and "paint = texture(paint_texture, UV);" in code,
		"accent mask reads the shared-layout paint texture")
	check("float eye_mask = smoothstep(0.195, 0.205, UV.x)" in code
		and "albedo = mix(albedo, source.rgb, eye_mask);" in code,
		"eye islands keep their authored colour")


func _check_materials() -> void:
	var neutral: Texture2D = load(NEUTRAL_PATH)
	var visuals := Node3D.new()
	visuals.set_script(CV)
	add_child(visuals)
	visuals.call("build", GameConstants.get_color(0))
	await get_tree().process_frame

	var mats: Array = visuals.get("_recolor_materials")
	check(mats.size() > 0, "recolor materials are built")
	if mats.is_empty():
		visuals.queue_free()
		return

	var neutral_ok := true
	var default_accent_ok := true
	var default_detail_ok := true
	var default_strength_ok := true
	for mat in mats:
		if (mat.get_shader_parameter("albedo_texture") as Texture2D) != neutral:
			neutral_ok = false
		if Color(mat.get_shader_parameter("accent_color")) != GameConstants.DEFAULT_ACCENT_COLOR:
			default_accent_ok = false
		if Color(mat.get_shader_parameter("detail_color")) != GameConstants.DEFAULT_DETAIL_COLOR:
			default_detail_ok = false
		if absf(float(mat.get_shader_parameter("accent_strength"))) > 0.0001:
			default_strength_ok = false
	check(neutral_ok, "every recolor material samples the neutral atlas")
	check(default_accent_ok, "default accent is the toy purple")
	check(default_detail_ok, "default detail is the classic metal")
	check(default_strength_ok, "ordinary contenders keep accent_strength at 0 (Design look)")

	# The GLB source material is still the baked yellow atlas; the runtime
	# override is what makes the tint possible (nothing destroys the GLB).
	var model: Node = load(MODEL_PATH).instantiate()
	var source_tex: Texture2D = null
	for node in model.find_children("*", "MeshInstance3D", true, false):
		var mi := node as MeshInstance3D
		if mi.mesh != null and mi.mesh.get_surface_count() > 0:
			var sm := mi.get_active_material(0) as StandardMaterial3D
			if sm != null:
				source_tex = sm.albedo_texture
				break
	check(source_tex != null and source_tex != neutral,
		"the GLB keeps its baked atlas and is overridden at runtime")
	model.queue_free()

	# All existing presets reach the shader and remain distinct.
	var seen := {}
	var presets_ok := true
	for i in GameConstants.color_count():
		var col := GameConstants.get_color(i)
		visuals.call("set_color", col)
		for mat in mats:
			if Color(mat.get_shader_parameter("body_color")) != col:
				presets_ok = false
		seen[col.to_html()] = true
	check(presets_ok, "set_color drives body_color for every preset")
	check(seen.size() == GameConstants.color_count(),
		"all %d body presets stay distinct" % GameConstants.color_count())

	# Body, detail and accent must be independent channels now.
	visuals.call("set_color", GameConstants.get_color(0))
	var detail_probe := Color(0.11, 0.22, 0.33)
	var accent_probe := Color(0.44, 0.55, 0.66)
	visuals.call("set_detail_color", detail_probe)
	visuals.call("set_accent_color", accent_probe)
	var separation_ok := true
	for mat in mats:
		if Color(mat.get_shader_parameter("detail_color")) != detail_probe:
			separation_ok = false
		if Color(mat.get_shader_parameter("accent_color")) != accent_probe:
			separation_ok = false
		if Color(mat.get_shader_parameter("body_color")) != GameConstants.get_color(0):
			separation_ok = false
	check(separation_ok, "detail, accent and body colours stay independent")

	# Saved profiles with no accent key keep the classic default.
	check(GameConstants.get_color(0) == Color(1.0, 0.85, 0.12),
		"preset 0 remains Sunny Yellow")
	check(GameConstants.get_detail_color(-1) == GameConstants.DEFAULT_DETAIL_COLOR,
		"detail index -1 remains classic metal")
	check(GameConstants.DEFAULT_ACCENT_COLOR.b > GameConstants.DEFAULT_ACCENT_COLOR.r
		and GameConstants.DEFAULT_ACCENT_COLOR.r > GameConstants.DEFAULT_ACCENT_COLOR.g
		and GameConstants.DEFAULT_ACCENT_COLOR.b > 0.30,
		"default accent is a recognisable purple")

	# Quality tiers only change the outline/animation policy, never the tint input.
	for preset in [SettingsManager.PRESET_HIGH, SettingsManager.PRESET_MEDIUM,
			SettingsManager.PRESET_LOW, SettingsManager.PRESET_POTATO]:
		SettingsManager.apply_preset(preset)
		await get_tree().process_frame
		visuals.call("set_quality", visuals.call("_quality_from_settings"))
		await get_tree().process_frame
		var tier_ok := true
		for mat in mats:
			if (mat.get_shader_parameter("albedo_texture") as Texture2D) != neutral:
				tier_ok = false
			if Color(mat.get_shader_parameter("body_color")) != GameConstants.get_color(0):
				tier_ok = false
			if Color(mat.get_shader_parameter("accent_color")) != accent_probe:
				tier_ok = false
		check(tier_ok, "quality preset %d keeps the neutral atlas and colours" % preset)

	visuals.queue_free()
	await get_tree().process_frame
