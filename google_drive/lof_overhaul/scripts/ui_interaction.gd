extends RefCounted
## A short visual-only swipe of light, with zero pointer hit area.
static var _shader: Shader

static func shine(control: Control) -> void:
	if not control.is_inside_tree() or not control.is_visible_in_tree() or bool(SettingsManager.get_setting("reduced_motion")):
		return
	var existing := control.get_node_or_null("InteractionShine")
	if existing != null:
		existing.queue_free()
		existing.name = "FinishedShine"
	if _shader == null:
		_shader = Shader.new()
		_shader.code = """shader_type canvas_item;
uniform float travel = -0.3;
void fragment() {
	float band = 1.0 - smoothstep(0.02, 0.12, abs(UV.x + UV.y * 0.38 - travel));
	float inset = smoothstep(0.0, 0.07, UV.x) * (1.0 - smoothstep(0.93, 1.0, UV.x));
	float upper = (1.0 - smoothstep(0.10, 0.31, UV.y)) * smoothstep(0.0, 0.12, UV.y);
	COLOR = vec4(1.0, 1.0, 1.0, band * inset * upper * 0.31);
}"""
	var rect := ColorRect.new()
	rect.name = "InteractionShine"
	rect.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var mat := ShaderMaterial.new()
	mat.shader = _shader
	rect.material = mat
	control.add_child(rect)
	rect.set_anchors_and_offsets_preset(Control.PRESET_FULL_RECT)
	var tween := rect.create_tween()
	tween.tween_method(func(value: float) -> void: mat.set_shader_parameter("travel", value), -0.25, 1.45, 0.23)
	tween.tween_callback(rect.queue_free)
